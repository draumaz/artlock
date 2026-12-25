package io.github.draumaz.artlock

import io.github.draumaz.artlock.data.model.ItunesTrack
import io.github.draumaz.artlock.data.model.WallpaperContent
import io.github.draumaz.artlock.data.model.WallpaperContentType
import io.github.draumaz.artlock.data.repository.ArtworkRepositoryImpl.Companion.pickBestMatch
import io.github.draumaz.artlock.notification.Playback
import io.github.draumaz.artlock.notification.TrackKey
import io.github.draumaz.artlock.notification.PlaybackSettings
import io.github.draumaz.artlock.notification.PlayingSessions
import io.github.draumaz.artlock.notification.lookupIfAllowed
import kotlinx.coroutines.runBlocking
import io.github.draumaz.artlock.wallpaper.artPath
import io.github.draumaz.artlock.wallpaper.fallbackPath
import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    private val key = TrackKey("media", "session", "player", "song", "artist", "album")
    private val playing = Playback(key, quality = 0, online = true)

    @Test fun onlinePreferenceAppliesToFirstTrackAndInFlightChanges() {
        val offline = playing.copy(online = false)
        assertFalse(offline.needsLookup)
        assertTrue(offline.replaces(playing))
        assertTrue(playing.replaces(offline))
        assertTrue(playing.needsLookup)
    }

    @Test fun lowResolutionAndLateArt() {
        assertTrue(playing.copy(quality = 599).needsLookup)
        val good = playing.copy(quality = 600)
        assertFalse(good.needsLookup)
        assertTrue(good.replaces(playing))
        assertFalse(playing.replaces(good))
        assertFalse(good.replaces(good))
    }

    @Test fun identityIncludesAlbumPlayerAndSession() {
        listOf(key.copy(album = "live"), key.copy(packageName = "other"),
            key.copy(session = "new"), key.copy(notification = "new")).forEach {
            assertTrue(playing.copy(key = it).replaces(playing))
        }
    }

    @Test fun pausedAndRemovedSessionsDoNotInterruptAnotherPlayer() {
        val players = PlayingSessions<String>()
        players.update("a", "song")
        players.update("b", "other")
        players.update("a", "refreshed")
        players.update("chat", null)
        assertEquals("other", players.active)
        players.update("b", null)
        assertEquals("refreshed", players.active)
        players.update("a", null)
        assertNull(players.active)
    }

    @Test fun noRequestsBeforeSettingsOrAfterOptOut() = runBlocking {
        var calls = 0
        val allowed = PlaybackSettings(setOf("player"), online = true)
        playing.lookupIfAllowed(null) { calls++ }
        playing.lookupIfAllowed(allowed.copy(online = false)) { calls++ }
        playing.lookupIfAllowed(allowed.copy(packages = emptySet())) { calls++ }
        playing.copy(online = false).lookupIfAllowed(allowed) { calls++ }
        assertEquals(0, calls)
        playing.lookupIfAllowed(allowed) { calls++ }
        assertEquals(1, calls)
    }

    @Test fun legacyIdleSnapshotUsesLatestBackground() {
        val idle = WallpaperContent(contentType = WallpaperContentType.STATIC, staticImagePath = "old")
        assertNull(idle.artPath())
        assertEquals("old", idle.copy(trackTitle = "song").artPath())
        assertNull(idle.copy(trackTitle = "song", contentType = WallpaperContentType.NONE).artPath())
    }

    @Test fun failedCoverFallsBackOnce() {
        assertEquals("background", fallbackPath("background", "cover"))
        assertNull(fallbackPath("background", "background"))
        assertNull(fallbackPath(null, "cover"))
    }

    @Test fun matchingTitleOutranksDifferentSongOnSameAlbum() {
        val tracks = listOf(ItunesTrack("artist", "other", "wrong", "album"),
            ItunesTrack("artist", "song (Explicit)", "right", "album"))
        assertEquals("right", pickBestMatch(tracks, "artist", "album", "song")?.artworkUrl100)
    }
}
