package com.hyperlyric.status.lyric.media

import com.hyperlyric.status.lyric.island.LeftIslandConfig
import com.hyperlyric.status.lyric.island.LeftIslandStyle
import com.hyperlyric.status.lyric.model.LyricConfig
import org.junit.Assert.*
import org.junit.Test

class ArtworkGateTest {
    @Test fun artworkNeedsEnabledIslandWithCoverOrAlbumGlow() {
        val island = LeftIslandConfig(enabled = true, style = LeftIslandStyle.PURE_BLACK, showAlbumCover = false)
        val plain = LyricConfig(enabled = true, leftIsland = island)
        assertFalse(plain.needsArtwork)
        assertTrue(plain.copy(leftIsland = island.copy(showAlbumCover = true)).needsArtwork)
        val glow = plain.copy(leftIsland = island.copy(style = LeftIslandStyle.ALBUM_GLOW))
        assertTrue(glow.needsArtwork)
        assertFalse(glow.copy(enabled = false).needsArtwork)
        assertFalse(glow.copy(leftIsland = glow.leftIsland.copy(enabled = false)).needsArtwork)
    }

    @Test fun carTitlesAndRepeatedMetadataDecodeOnlyOncePerSong() {
        val gate = ArtworkGate()
        var reads = 0
        val published = mutableListOf<String?>()
        fun update(hasKey: Boolean) = gate.update(hasKey, { reads++; "cover" }, { error("unexpected icon") }) {
            published.add(it)
        }
        update(true)
        assertEquals(0, reads)
        gate.enabled = true
        update(true)
        repeat(40) { update(it % 2 == 0) }
        assertEquals(1, reads)
        gate.reset()
        update(true)
        assertEquals(2, reads)
        assertEquals(listOf("cover", "cover"), published)
    }

    @Test fun lateCoverReplacesFallbackOnceAndReenableStartsFresh() {
        val gate = ArtworkGate()
        val published = mutableListOf<String?>()
        fun update(hasKey: Boolean) = gate.update(hasKey, { "cover" }, { "icon" }) { published.add(it) }
        gate.enabled = true
        repeat(2) { update(false) }
        repeat(2) { update(true) }
        gate.enabled = false
        update(false)
        gate.enabled = true
        update(true)
        assertEquals(listOf("icon", "cover", "cover"), published)
    }

    @Test fun invalidEmbeddedBitmapDoesNotBlockLateRealCover() {
        val gate = ArtworkGate().apply { enabled = true }
        val published = mutableListOf<String?>()
        var reads = 0
        var fallbackLoads = 0
        fun update(thumb: String?) = gate.update(true, { reads++; thumb }, { fallbackLoads++; "icon" }) {
            published.add(it)
        }
        repeat(3) { update(null) } // present key, failed read or crop
        assertEquals(listOf("icon"), published)
        update("cover")
        repeat(20) { update("duplicate") }
        assertEquals(4, reads)
        assertEquals(1, fallbackLoads)
        assertEquals(listOf("icon", "cover"), published)
    }
}
