package io.github.draumaz.artlock.notification

import android.app.Notification
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.graphics.scale
import androidx.core.os.BundleCompat
import io.github.draumaz.artlock.App
import io.github.draumaz.artlock.data.local.StaticArtworkStorage
import io.github.draumaz.artlock.data.model.ArtworkSource
import io.github.draumaz.artlock.data.model.LookupResult
import io.github.draumaz.artlock.data.model.TrackInfo
import io.github.draumaz.artlock.data.model.WallpaperContent
import io.github.draumaz.artlock.data.model.WallpaperContentType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

class MusicNotificationListenerService : NotificationListenerService() {

    // Runs on the main thread, like the NotificationListenerService callbacks, so the state below is
    // only ever touched from one thread. Blocking work (disk, network) switches dispatcher inside.
    private val serviceScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> Log.e(TAG, "Artwork resolution failed", e) }
    )
    private val parser by lazy { NotificationMediaParser() }
    private val artworkStorage by lazy { StaticArtworkStorage(applicationContext) }
    private val app get() = application as App

    private var resolutionJob: Job? = null
    private var settings: PlaybackSettings? = null
    private var connected = false
    private var synchronizing = false
    private var current: Playback? = null
    private val sessions = mutableMapOf<String, Session>()
    private val playing = PlayingSessions<Session>()

    private inner class Session(var notification: StatusBarNotification, val controller: MediaController) :
        MediaController.Callback() {
        var track: TrackInfo? = null

        fun refresh() {
            val key = notification.key
            if (sessions[key] !== this) return
            val next = runCatching {
                parser.parse(notification.notification, notification.packageName, controller)
            }.getOrNull()?.takeIf { it.isPlaying }
            track = next
            playing.update(key, if (next != null) this else null)
            select()
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) = refresh()
        override fun onPlaybackStateChanged(state: PlaybackState?) = refresh()
        override fun onSessionDestroyed() {
            if (sessions[notification.key] === this) remove(notification.key)
        }
    }

    companion object {
        private const val TAG = "MusicNotification"
        private const val MIN_ARTWORK_COLORS = 16
        private const val COLOR_SAMPLE_SIZE = 24
    }

    override fun onCreate() {
        super.onCreate()
        serviceScope.launch {
            app.wallpaperStateStore.playbackSettings.collect {
                val old = settings
                settings = it
                if (connected) {
                    if (old?.packages != it.packages) synchronizeSessions() else select()
                }
            }
        }
    }

    override fun onListenerConnected() {
        connected = true
        if (settings != null) synchronizeSessions()
    }

    private fun synchronizeSessions() {
        val active = try {
            activeNotifications.orEmpty().sortedBy { it.postTime }
        } catch (_: SecurityException) {
            emptyList()
        }
        val packages = settings?.packages ?: return
        val keys = active.filter { it.packageName in packages }.map { it.key }.toSet()
        sessions.keys.toList().filterNot(keys::contains).forEach { detach(it) }
        synchronizing = true
        try {
            active.forEach { attach(it) }
        } finally {
            synchronizing = false
        }
        select()
    }

    private fun detach(key: String) {
        playing.update(key, null)
        sessions.remove(key)?.let { it.controller.unregisterCallback(it) }
    }

    private fun remove(key: String) {
        if (key !in sessions) return
        detach(key)
        select()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) = remove(sbn.key)

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (connected) attach(sbn)
    }

    private fun attach(sbn: StatusBarNotification) {
        if (sbn.packageName !in (settings?.packages ?: return)) return
        val token = runCatching {
            BundleCompat.getParcelable(sbn.notification.extras, Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        }.getOrNull() ?: return remove(sbn.key)
        val previous = sessions[sbn.key]
        if (previous?.controller?.sessionToken == token) {
            previous.notification = sbn
            previous.refresh()
            return
        }
        val controller = runCatching { MediaController(this, token) }.getOrNull() ?: return remove(sbn.key)
        detach(sbn.key)
        val session = Session(sbn, controller)
        sessions[sbn.key] = session
        controller.registerCallback(session)
        session.refresh()
    }

    private fun select() {
        if (synchronizing) return
        val config = settings ?: return
        val session = playing.active
        val track = session?.track
        if (session == null || track == null) {
            if (current == null && resolutionJob != null) return
            current = null
            resolutionJob?.cancel()
            resolutionJob = serviceScope.launch { app.wallpaperStateStore.save(WallpaperContent()) }
            return
        }
        val key = TrackKey(session.notification.key, session.controller.sessionToken,
            track.packageName, track.title, track.artist, track.album)
        val bitmap = track.staticArtworkBitmap
        val placeholder = bitmap?.looksLikePlaceholder() == true
        val quality = if (bitmap == null || placeholder) 0 else minOf(bitmap.width, bitmap.height)
        val next = Playback(key, quality, config.online)
        if (!next.replaces(current)) return
        current = next
        resolutionJob?.cancel()
        resolutionJob = serviceScope.launch {
            try {
                val local = if (quality > 0) getSystemContent(track) else trackContent(track)
                suspend fun publish(content: WallpaperContent) {
                    currentCoroutineContext().ensureActive()
                    app.wallpaperStateStore.save(content.copy(
                        systemArtworkSize = bitmap?.let { "${it.width}×${it.height}" },
                        systemArtworkPlaceholder = placeholder
                    ))
                }
                publish(local)
                next.lookupIfAllowed(settings) {
                    currentCoroutineContext().ensureActive()
                    resolveRemoteContent(track)?.let { publish(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (current == next) current = null
                Log.w(TAG, "Could not update wallpaper", e)
            }
        }
    }

    override fun onListenerDisconnected() {
        connected = false
        sessions.keys.toList().forEach(::detach)
        select()
    }

    override fun onDestroy() {
        sessions.keys.toList().forEach(::detach)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun Bitmap.looksLikePlaceholder(): Boolean = try {
        val sample = scale(COLOR_SAMPLE_SIZE, COLOR_SAMPLE_SIZE)
        val pixels = IntArray(COLOR_SAMPLE_SIZE * COLOR_SAMPLE_SIZE)
        sample.getPixels(pixels, 0, COLOR_SAMPLE_SIZE, 0, 0, COLOR_SAMPLE_SIZE, COLOR_SAMPLE_SIZE)
        if (sample !== this) sample.recycle()
        // Keep the top 4 bits of each RGB channel
        pixels.mapTo(HashSet()) { (it shr 4) and 0x0F0F0F }.size < MIN_ARTWORK_COLORS
    } catch (_: Exception) {
        // e.g. hardware bitmaps can't be read back; assume it's real artwork
        false
    }

    private suspend fun resolveRemoteContent(trackInfo: TrackInfo): WallpaperContent? {
        val result = app.artworkRepository.resolveArtwork(trackInfo) as? LookupResult.StaticHighRes ?: return null
        val path = artworkStorage.downloadAndSave(result.imageUrl) ?: return null
        return trackContent(trackInfo).copy(
            contentType = WallpaperContentType.STATIC,
            staticImagePath = path,
            artworkSource = ArtworkSource.ITUNES
        )
    }

    /** Content for the track using the artwork the music app supplied, if any could be saved. */
    private suspend fun getSystemContent(trackInfo: TrackInfo): WallpaperContent {
        val path = trackInfo.staticArtworkBitmap?.let { artworkStorage.save(it) }
        return if (path != null) {
            trackContent(trackInfo).copy(
                contentType = WallpaperContentType.STATIC,
                staticImagePath = path,
                artworkSource = ArtworkSource.SYSTEM
            )
        } else {
            trackContent(trackInfo)
        }
    }

    private fun trackContent(trackInfo: TrackInfo) = WallpaperContent(
        trackTitle = trackInfo.title,
        trackArtist = trackInfo.artist,
        trackAlbum = trackInfo.album,
        sourcePackage = trackInfo.packageName,
        updatedAt = System.currentTimeMillis()
    )
}
