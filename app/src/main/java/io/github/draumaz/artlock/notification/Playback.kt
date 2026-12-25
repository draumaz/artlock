package io.github.draumaz.artlock.notification

internal data class PlaybackSettings(val packages: Set<String>, val online: Boolean)

internal data class TrackKey(
    val notification: String,
    val session: Any,
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String?
)

internal data class Playback(val key: TrackKey, val quality: Int, val online: Boolean) {
    fun replaces(previous: Playback?): Boolean =
        previous == null || key != previous.key || online != previous.online ||
            (previous.quality < 600 && quality > previous.quality)

    val needsLookup get() = online && quality < 600
}

// Insertion order records starts and resumes. Metadata refreshes retain their place.
internal class PlayingSessions<T : Any> {
    private val playing = linkedMapOf<String, T>()

    val active get() = playing.values.lastOrNull()

    fun update(key: String, session: T?) {
        if (session == null) playing.remove(key) else playing[key] = session
    }
}

internal suspend fun Playback.lookupIfAllowed(settings: PlaybackSettings?, lookup: suspend () -> Unit) {
    if (needsLookup && settings?.online == true && key.packageName in settings.packages) lookup()
}
