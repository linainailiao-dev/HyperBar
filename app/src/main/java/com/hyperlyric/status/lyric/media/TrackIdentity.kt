package com.hyperlyric.status.lyric.media

import com.hyperlyric.status.lyric.model.TrackMetadata

/** A lookup key changes as a player fills in fields. This alone must not tear down playback. */
internal object TrackIdentity {
    fun continues(previous: TrackMetadata?, next: TrackMetadata): Boolean =
        previous != null && previous.packageName == next.packageName &&
            previous.title.isNotBlank() && previous.title.equals(next.title, ignoreCase = true) &&
            compatible(previous.artist, next.artist) && compatible(previous.album, next.album) &&
            (previous.durationMs <= 0L || next.durationMs <= 0L || previous.durationMs == next.durationMs)

    private fun compatible(old: String, next: String) =
        old.isBlank() || next.isBlank() || old.equals(next, ignoreCase = true)

    fun resolve(previous: TrackMetadata?, next: TrackMetadata): TrackMetadata {
        if (previous == null || !continues(previous, next)) return next
        if (previous == next) return previous
        return next.copy(
            artist = next.artist.ifBlank { previous.artist },
            album = next.album.ifBlank { previous.album },
            durationMs = next.durationMs.takeIf { it > 0L } ?: previous.durationMs
        )
    }
}
