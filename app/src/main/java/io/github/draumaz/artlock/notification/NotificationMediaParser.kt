package io.github.draumaz.artlock.notification

import android.app.Notification
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Bundle
import io.github.draumaz.artlock.data.model.TrackInfo

class NotificationMediaParser {

    fun parse(notification: Notification, packageName: String, mediaController: MediaController): TrackInfo? {
        val extras = notification.extras ?: return null

        var title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        var artist = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        var album = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty().ifBlank { null }

        var bitmap = extractBitmapFromExtras(extras)

        val isPlaying: Boolean
        try {
            val metadata = mediaController.metadata
            val playbackState = mediaController.playbackState

            if (playbackState != null) {
                isPlaying = (playbackState.state == PlaybackState.STATE_PLAYING || playbackState.state == PlaybackState.STATE_BUFFERING)
            } else return null

            if (metadata != null) {
                album = metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim()?.ifBlank { null } ?: album
                // Session artwork is usually higher resolution than the notification icon; keep the largest
                bitmap = listOfNotNull(
                    metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART),
                    metadata.getBitmap(MediaMetadata.METADATA_KEY_ART),
                    bitmap
                ).maxByOrNull { it.width * it.height }
                title = metadata.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()?.ifBlank { null } ?: title
                artist = metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()?.ifBlank { null } ?: artist
            }
        } catch (_: Exception) {
            return null
        }

        if (title.isBlank() || artist.isBlank()) return null

        return TrackInfo(
            title = title,
            artist = artist,
            album = album,
            packageName = packageName,
            isPlaying = isPlaying,
            staticArtworkBitmap = bitmap
        )
    }

    @Suppress("DEPRECATION")
    private fun extractBitmapFromExtras(extras: Bundle): Bitmap? {
        return try {
            // Read untyped: apps may put an Icon here instead of a Bitmap
            val obj = extras.get(Notification.EXTRA_LARGE_ICON_BIG) ?: extras.get(Notification.EXTRA_LARGE_ICON)

            // An Icon is skipped; the media session's metadata usually has the artwork anyway
            obj as? Bitmap
        } catch (_: Exception) {
            null
        }
    }
}