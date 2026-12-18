package com.hyperlyric.status.lyric.media

import com.hyperlyric.status.lyric.island.LeftIslandStyle
import com.hyperlyric.status.lyric.model.LyricConfig

internal val LyricConfig.needsArtwork: Boolean
    get() = enabled && leftIsland.enabled &&
        (leftIsland.showAlbumCover || leftIsland.style == LeftIslandStyle.ALBUM_GLOW)

/** One app icon, then at most one embedded cover per canonical song, not per raw title. */
internal class ArtworkGate {
    var enabled = false
        set(value) {
            field = value
            if (!value) reset()
        }
    private var attempted = false
    private var embedded = false

    fun reset() {
        attempted = false
        embedded = false
    }

    /** A key only authorizes a read. Commit a cover only after a usable thumbnail exists. */
    internal inline fun <T : Any> update(
        hasBitmapKey: Boolean,
        thumbnail: () -> T?,
        fallback: () -> T?,
        publish: (T?) -> Unit
    ) {
        if (!enabled || embedded || (attempted && !hasBitmapKey)) return
        val cover = if (hasBitmapKey) thumbnail() else null
        if (cover == null && attempted) return // keep the previous fallback without reloading it
        attempted = true
        embedded = cover != null
        publish(cover ?: fallback())
    }
}
