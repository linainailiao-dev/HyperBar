package com.hyperlyric.status.combinedstatus.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryTintResolverTest {

    // Exact HyperOS 4 single-tone resources from SystemUI resources.arsc
    private val hyperLightIcon = 0xFFFFFFFF.toInt() // light_mode_icon_color_single_tone (white icons on dark bg)
    private val hyperDarkIcon = 0xBF000000.toInt()  // dark_mode_icon_color_single_tone (dark icons on light bg)
    private val opaqueBlack = 0xFF000000.toInt()
    private val opaqueWhite = 0xFFFFFFFF.toInt()

    @Test
    fun hyperOsControlCenterWhiteIconsResolveToWhiteEvenWhenHomeBarIsBlack() {
        // CcStatusBarIcons.updateHeaderColor$1 with expanded_status_bar_darkmode=false:
        // darkIntensity=0f -> mDark=1 -> mLightColor (#FFFFFFFF)
        val color = resolveBatteryNativeTint(
            useTint = false,
            darkState = 1,
            lightColor = hyperLightIcon,
            darkColor = hyperDarkIcon,
            tintColor = hyperLightIcon,
            darkIntensity = 0f,
            inDarkArea = true,
            percentTextColor = hyperLightIcon
        )
        assertEquals(opaqueWhite, color)
    }

    @Test
    fun hyperOsLightBackgroundDarkIconsResolveToOpaqueBlack() {
        // Light app or light Control Center theme: darkIntensity=1f -> mDark=2 -> mDarkColor (#BF000000)
        val color = resolveBatteryNativeTint(
            useTint = false,
            darkState = 2,
            lightColor = hyperLightIcon,
            darkColor = hyperDarkIcon,
            tintColor = hyperDarkIcon,
            darkIntensity = 1f,
            inDarkArea = true,
            percentTextColor = hyperDarkIcon
        )
        assertEquals(opaqueBlack, color)
    }

    @Test
    fun useTintModeRespectsDarkAreasForSplitBackgrounds() {
        val inside = resolveBatteryNativeTint(
            useTint = true,
            darkState = 0,
            lightColor = hyperLightIcon,
            darkColor = hyperDarkIcon,
            tintColor = hyperDarkIcon,
            darkIntensity = 1f,
            inDarkArea = true,
            percentTextColor = hyperDarkIcon
        )
        assertEquals(opaqueBlack, inside)

        val outside = resolveBatteryNativeTint(
            useTint = true,
            darkState = 0,
            lightColor = hyperLightIcon,
            darkColor = hyperDarkIcon,
            tintColor = hyperDarkIcon,
            darkIntensity = 1f,
            inDarkArea = false,
            percentTextColor = hyperLightIcon
        )
        assertEquals(opaqueWhite, outside)
    }

    @Test
    fun darkStateZeroDerivesFromIntensityAndAreasWhenColorsPopulated() {
        val darkIcons = resolveBatteryNativeTint(
            useTint = false,
            darkState = 0,
            lightColor = hyperLightIcon,
            darkColor = hyperDarkIcon,
            tintColor = 0,
            darkIntensity = 1f,
            inDarkArea = true,
            percentTextColor = 0
        )
        assertEquals(opaqueBlack, darkIcons)

        val lightIcons = resolveBatteryNativeTint(
            useTint = false,
            darkState = 0,
            lightColor = hyperLightIcon,
            darkColor = hyperDarkIcon,
            tintColor = 0,
            darkIntensity = 1f,
            inDarkArea = false,
            percentTextColor = 0
        )
        assertEquals(opaqueWhite, lightIcons)
    }

    @Test
    fun uninitializedBatteryReturnsNullInsteadOfStaleXmlDefault() {
        val color = resolveBatteryNativeTint(
            useTint = false,
            darkState = 0,
            lightColor = 0,
            darkColor = 0,
            tintColor = 0,
            darkIntensity = 0f,
            inDarkArea = true,
            percentTextColor = opaqueBlack // XML default before first onDarkChangedInternal
        )
        assertNull(color)
    }

    @Test
    fun fallsBackToPercentTextColorAndNormalizesSemiTransparentThemeColors() {
        val fallback = resolveBatteryNativeTint(
            useTint = false,
            darkState = 1,
            lightColor = 0,
            darkColor = 0,
            tintColor = 0,
            darkIntensity = 0f,
            inDarkArea = true,
            percentTextColor = 0xE6FFFFFF.toInt()
        )
        assertEquals(opaqueWhite, fallback)

        assertEquals(opaqueBlack, normalizeOpaqueTint(0x66000000))
        assertNull(normalizeOpaqueTint(0x00000000))
        assertNull(normalizeOpaqueTint(0x10FFFFFF))
    }
}
