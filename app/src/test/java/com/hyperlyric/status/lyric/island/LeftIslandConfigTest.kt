package com.hyperlyric.status.lyric.island

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeftIslandConfigTest {
    @Test
    fun leftIslandConfig_defaultsAndStyleMappingWorkCleanly() {
        val def = LeftIslandConfig()
        assertFalse(def.enabled)
        assertEquals(LeftIslandStyle.PURE_BLACK, def.style)
        assertTrue(def.takeoverNativeMusicIsland)
        assertTrue(def.showAlbumCover)
        assertFalse(def.squareAlbumCover)
        assertTrue(def.showAudioWave)
        assertEquals(28f, def.heightDp, 0.01f)

        assertEquals(
            LeftIslandStyle.ALBUM_GLOW,
            LeftIslandStyle.fromId("album_glow")
        )
        assertEquals(
            LeftIslandStyle.FROSTED_DARK,
            LeftIslandStyle.fromId("frosted_dark")
        )
        assertEquals(
            LeftIslandStyle.PURE_BLACK,
            LeftIslandStyle.fromId("unknown")
        )
        assertEquals(
            LeftIslandClickAction.OPEN_MUSIC_APP,
            def.clickAction
        )
        assertEquals(
            LeftIslandClickAction.OPEN_CONTROL_CENTER,
            LeftIslandClickAction.fromId("open_control_center")
        )
        assertEquals(
            LeftIslandClickAction.OPEN_MUSIC_APP,
            LeftIslandClickAction.fromId("unknown")
        )
    }
}
