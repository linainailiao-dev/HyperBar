package com.hyperlyric.status.combinedstatus.hook

import android.view.View
import com.hyperlyric.status.common.hook.HookBridge
import com.hyperlyric.status.common.systemui.DarkAreaResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryTintResolverTest {

    // Exact HyperOS 4 single-tone resources from SystemUI resources.arsc
    private val hyperLightIcon = 0xFFFFFFFF.toInt() // light_mode_icon_color_single_tone (white icons on dark bg)
    private val hyperDarkIcon = 0xBF000000.toInt()  // dark_mode_icon_color_single_tone (dark icons on light bg)
    private val opaqueBlack = 0xFF000000.toInt()
    private val opaqueWhite = 0xFFFFFFFF.toInt()

    private object CollectionDispatcher {
        @JvmStatic fun isInAreas(areas: Collection<*>, view: View?) = view != null || areas.isEmpty()
    }

    private object ArrayDispatcher {
        @JvmStatic fun isInAreas(areas: ArrayList<*>, view: View?) = view != null || areas.isEmpty()
    }

    private object ListDispatcher {
        @JvmStatic fun isInAreas(areas: List<*>, view: View?) = view != null || areas.isEmpty()
        @JvmStatic fun getTint(areas: List<*>, view: View?, tint: Int) = if (isInAreas(areas, view)) tint else -1
    }

    @Test fun darkAreaLookupSharesPositiveAndNegativeBridgeCaches() {
        val dispatchers = listOf(CollectionDispatcher::class.java, ArrayDispatcher::class.java, ListDispatcher::class.java)
        fun checkSignatures() {
            for (dispatcher in dispatchers) {
                val method = requireNotNull(DarkAreaResolver.find(dispatcher, "isInAreas"))
                assertEquals(false, method.invoke(null, arrayListOf(1), null))
                assertEquals(true, method.invoke(null, arrayListOf<Int>(), null))
            }
            val getTint = requireNotNull(DarkAreaResolver.find(ListDispatcher::class.java, "getTint", Integer.TYPE))
            assertEquals(42, getTint.invoke(null, arrayListOf<Int>(), null, 42))
            assertNull(DarkAreaResolver.find(ListDispatcher::class.java, "missing"))
        }
        checkSignatures()
        val scans = HookBridge.methodScans.get()
        checkSignatures()
        assertEquals(scans, HookBridge.methodScans.get())
    }

    @Test fun stableFramesReuseSampleWhileMovesCallbacksAndFadesResampleImmediately() {
        var reads = 0
        var tint = opaqueWhite
        val cache = BatteryTintCache { reads++; tint }
        fun frame(dirty: Boolean = false, x: Int = 100, alpha: Float = 1f, shared: Int = 0) =
            cache.sample(dirty, x, 4, 60, 60, alpha, shared)

        repeat(120) { assertEquals(opaqueWhite, frame(dirty = it % 30 == 0)) }
        assertEquals(4, reads)
        tint = opaqueBlack
        assertEquals(opaqueBlack, frame(x = 101))
        repeat(12) {
            tint += 0x00010101
            assertEquals(tint, frame(x = 101))
        }
        assertEquals(17, reads)
        repeat(30) { frame(x = 101) }
        assertEquals(18, reads)
        frame(x = 101, alpha = .5f)
        frame(x = 101, alpha = .5f, shared = hyperDarkIcon)
        assertEquals(20, reads)
        tint = opaqueWhite
        assertEquals(opaqueWhite, frame(dirty = true, x = 101, alpha = .5f, shared = hyperDarkIcon))
    }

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
