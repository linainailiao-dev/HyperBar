package com.hyperlyric.status.statusbarorder.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StatusBarOrderPlannerTest {

    @Test
    fun classifyRightSlotMapsKnownSlotsAndFallback() {
        assertEquals(StatusBarItem.NETWORK_SPEED, StatusBarOrderPlanner.classifyRightSlot("network_speed", null))
        assertEquals(StatusBarItem.MOBILE_SIGNAL, StatusBarOrderPlanner.classifyRightSlot("mobile", null))
        assertEquals(StatusBarItem.MOBILE_SIGNAL, StatusBarOrderPlanner.classifyRightSlot("no_sim", null))
        assertEquals(StatusBarItem.MOBILE_SIGNAL, StatusBarOrderPlanner.classifyRightSlot(null, "ModernStatusBarMobileView"))
        assertEquals(StatusBarItem.WIFI, StatusBarOrderPlanner.classifyRightSlot("wifi", null))
        assertEquals(StatusBarItem.STATUS_ICONS, StatusBarOrderPlanner.classifyRightSlot("vpn", "StatusBarIconView"))
    }

    @Test
    fun fastPathPermutationsAndRestoreSnapshotOrder() {
        val leftBlocks = listOf(null, StatusBarItem.CLOCK, StatusBarItem.CLOCK, StatusBarItem.NOTIFICATIONS)
        val leftPerm = StatusBarOrderPlanner.computeLeftPermutation(
            leftBlocks,
            listOf(StatusBarItem.NOTIFICATIONS, StatusBarItem.CLOCK)
        )
        assertArrayEquals(intArrayOf(0, 3, 1, 2), leftPerm)
        assertNull(
            StatusBarOrderPlanner.computeLeftPermutation(
                leftBlocks,
                listOf(StatusBarItem.CLOCK, StatusBarItem.NOTIFICATIONS)
            )
        )

        val rightBlocks = listOf(
            StatusBarItem.STATUS_ICONS,
            StatusBarItem.MOBILE_SIGNAL,
            StatusBarItem.MOBILE_SIGNAL,
            StatusBarItem.WIFI
        )
        val rightPerm = StatusBarOrderPlanner.computeRightIconPermutation(
            rightBlocks,
            listOf(
                StatusBarItem.WIFI,
                StatusBarItem.NETWORK_SPEED,
                StatusBarItem.STATUS_ICONS,
                StatusBarItem.MOBILE_SIGNAL
            )
        )
        assertArrayEquals(intArrayOf(3, 0, 1, 2), rightPerm)

        val a = Any()
        val b = Any()
        val c = Any()
        val d = Any()
        val current = arrayOf<Any?>(c, a, d)
        val saved = arrayOf<Any?>(a, b, c)
        val scratch = arrayOfNulls<Any?>(4)
        assertTrue(StatusBarOrderPlanner.restoreSnapshotOrder(current, 3, saved, scratch))
        assertTrue(current[0] === a && current[1] === c && current[2] === d)

        // Left permutation is a self-inverse when toggling back to default.
        val backPerm = StatusBarOrderPlanner.computeLeftPermutation(
            leftPerm!!.map { leftBlocks[it] },
            StatusBarOrderConfig.DEFAULT_LEFT
        )!!
        assertEquals(leftBlocks, backPerm.map { leftBlocks[leftPerm[it]] })
    }

    @Test
    fun batterySwapGuardsAndShiftCalculations() {
        assertFalse(StatusBarOrderPlanner.shouldSwapBatterySpace(true, false, "NONE", 50, batteryIsLast = true))
        assertFalse(StatusBarOrderPlanner.shouldSwapBatterySpace(false, false, "NONE", 50, batteryIsLast = false))
        assertFalse(StatusBarOrderPlanner.shouldSwapBatterySpace(true, true, "NONE", 50, batteryIsLast = false))
        assertFalse(StatusBarOrderPlanner.shouldSwapBatterySpace(true, false, "START_SHOW_PRIVACY", 50, batteryIsLast = false))
        assertTrue(StatusBarOrderPlanner.shouldSwapBatterySpace(true, false, "NONE", 50, batteryIsLast = false))

        val ltr = StatusBarOrderPlanner.computeBatteryShift(
            isRtl = false, containerWidth = 300, paddingStart = 0, paddingEnd = 0,
            statusLeft = 0, batteryWidth = 60, afterMinLeft = 180, afterMaxRight = 240, hasVisibleAfter = true
        )
        assertEquals(BatteryShiftResult(afterIconOffsetPx = 60, batteryTargetLeftPx = 180), ltr)

        val rtl = StatusBarOrderPlanner.computeBatteryShift(
            isRtl = true, containerWidth = 300, paddingStart = 0, paddingEnd = 0,
            statusLeft = 60, batteryWidth = 60, afterMinLeft = 0, afterMaxRight = 80, hasVisibleAfter = true
        )
        assertEquals(BatteryShiftResult(afterIconOffsetPx = -60, batteryTargetLeftPx = 80), rtl)

        assertEquals(40, StatusBarOrderPlanner.computeNotifAreaMaxWidth(200, 10, 10, 140))
        assertEquals(0, StatusBarOrderPlanner.computeNotifAreaMaxWidth(200, 10, 10, 220))
    }

    @Test
    fun computeZoneBoundsRespectsCutoutIslandAndReserves() {
        val bounds = StatusBarOrderPlanner.computeZoneBounds(
            totalWidth = 1000,
            paddingLeft = 20,
            paddingRight = 20,
            hasCutout = true,
            cutoutLeft = 470,
            cutoutRight = 530,
            islandShowing = true,
            islandLeft = 360,
            islandRight = 640,
            islandGapPx = 10,
            leadingLeftReservePx = 30,
            trailingRightReservePx = 15
        )
        assertEquals(ZoneBounds(leftStart = 50, leftEnd = 350, rightStart = 650, rightEnd = 965), bounds)

        val noCutout = StatusBarOrderPlanner.computeZoneBounds(
            totalWidth = 1000,
            paddingLeft = 0,
            paddingRight = 0,
            hasCutout = false,
            cutoutLeft = 0,
            cutoutRight = 0,
            islandShowing = false,
            islandLeft = 0,
            islandRight = 0,
            islandGapPx = 0,
            leadingLeftReservePx = 0,
            trailingRightReservePx = 0
        )
        assertEquals(ZoneBounds(0, 500, 500, 1000), noCutout)
    }

    @Test
    fun planDualZoneLayoutLtrPacksOutwardAndShrinksFlexibleThenDropsLowestPriority() {
        val bounds = ZoneBounds(leftStart = 10, leftEnd = 210, rightStart = 300, rightEnd = 420)
        val leftPieces = listOf(
            LayoutPieceInput(id = 0, item = StatusBarItem.CLOCK, width = 80),
            LayoutPieceInput(id = 1, item = StatusBarItem.NOTIFICATIONS, width = 160, gapStart = 10, flexible = true, minWidth = 40)
        )
        // Right zone width = 120; battery(50) + signal(30) + vpn(30) + speed(30) = 140 > 120 -> drop STATUS_ICONS (prio 10).
        val rightPieces = listOf(
            LayoutPieceInput(id = 2, item = StatusBarItem.NETWORK_SPEED, width = 30),
            LayoutPieceInput(id = 3, item = StatusBarItem.STATUS_ICONS, width = 30),
            LayoutPieceInput(id = 4, item = StatusBarItem.MOBILE_SIGNAL, width = 30),
            LayoutPieceInput(id = 5, item = StatusBarItem.BATTERY, width = 50)
        )
        val byId = StatusBarOrderPlanner.planDualZoneLayout(
            isRtl = false,
            bounds = bounds,
            leftPieces = leftPieces,
            rightPieces = rightPieces
        ).associateBy { it.id }

        assertEquals(10, byId.getValue(0).targetLeftPx)
        assertTrue(byId.getValue(0).visible)
        assertEquals(100, byId.getValue(1).targetLeftPx)
        assertEquals(110, byId.getValue(1).allocatedWidthPx)
        assertTrue(byId.getValue(1).visible)

        assertFalse(byId.getValue(3).visible)
        assertEquals(370, byId.getValue(5).targetLeftPx)
        assertEquals(340, byId.getValue(4).targetLeftPx)
        assertEquals(310, byId.getValue(2).targetLeftPx)
    }

    @Test
    fun planDualZoneLayoutRtlMirrorsLogicalStartToPhysicalRight() {
        val bounds = ZoneBounds(leftStart = 0, leftEnd = 200, rightStart = 300, rightEnd = 500)
        val leftPieces = listOf(
            LayoutPieceInput(id = 0, item = StatusBarItem.CLOCK, width = 60),
            LayoutPieceInput(id = 1, item = StatusBarItem.WIFI, width = 40)
        )
        val rightPieces = listOf(
            LayoutPieceInput(id = 2, item = StatusBarItem.BATTERY, width = 50)
        )
        val byId = StatusBarOrderPlanner.planDualZoneLayout(
            isRtl = true,
            bounds = bounds,
            leftPieces = leftPieces,
            rightPieces = rightPieces
        ).associateBy { it.id }

        assertEquals(440, byId.getValue(0).targetLeftPx)
        assertEquals(400, byId.getValue(1).targetLeftPx)
        assertEquals(0, byId.getValue(2).targetLeftPx)
    }

    @Test
    fun planSingleEndZoneLayoutAlignsToTrailingEdge() {
        val pieces = listOf(
            LayoutPieceInput(id = 0, item = StatusBarItem.NETWORK_TYPE, width = 20),
            LayoutPieceInput(id = 1, item = StatusBarItem.BATTERY, width = 50, gapStart = 10)
        )
        val ltr = StatusBarOrderPlanner.planSingleEndZoneLayout(false, 0, 200, pieces).associateBy { it.id }
        assertEquals(150, ltr.getValue(1).targetLeftPx)
        assertEquals(120, ltr.getValue(0).targetLeftPx)

        val rtl = StatusBarOrderPlanner.planSingleEndZoneLayout(true, 0, 200, pieces).associateBy { it.id }
        assertEquals(10, rtl.getValue(1).targetLeftPx)
        assertEquals(60, rtl.getValue(0).targetLeftPx)
    }

    @Test
    fun controlCenterMirrorMatchesDesktopSignalWithoutChangingExpandedHeader() {
        val planner = StatusBarOrderPlanner
        val phone = listOf(
            LayoutPieceInput(1, StatusBarItem.MOBILE_SIGNAL, 46),
            LayoutPieceInput(2, StatusBarItem.CLOCK, 96, gapStart = 8),
            LayoutPieceInput(3, StatusBarItem.WIFI, 38, gapStart = 8),
            LayoutPieceInput(4, StatusBarItem.BATTERY, 68, gapStart = 8)
        )
        val left = listOf(LayoutPieceInput(0, StatusBarItem.NOTIFICATIONS, 60))
        val outputs = planner.planDualZoneLayout(false, ZoneBounds(0, 480, 600, 1080), left, phone)
        val slot = requireNotNull(planner.mirrorClockSlot(
            false, phone.map { it.item }, 780, 300, left.size, 2, outputs, defaultGapPx = 5
        ))
        assertEquals(862, outputs[2].targetLeftPx)
        assertEquals(8, slot.innerGapPx)
        val icons = phone.filterNot { it.item == StatusBarItem.CLOCK }
        // The unmodified expanded header packs the signal into the phone clock's [862,958).
        val normal = planner.planSingleEndZoneLayout(false, 0, 300, icons)
        assertEquals(912, normal.first().targetLeftPx + 780)
        val mirror = planner.planSingleEndZoneLayout(false, 0, 300, icons, slot)
        assertEquals(listOf(808, 966, 1012), mirror.map { it.targetLeftPx + 780 })
        assertEquals(outputs.filter { it.id != 0 && it.id != 2 }.map { it.targetLeftPx },
            mirror.map { it.targetLeftPx + 780 })
        assertEquals(normal, planner.planSingleEndZoneLayout(false, 0, 300, icons, null))
    }

    @Test
    fun controlCenterMirrorEndClockExtendsBeyondNarrowHostWithoutDroppingIcons() {
        val icons = listOf(
            LayoutPieceInput(0, StatusBarItem.NETWORK_TYPE, 20),
            LayoutPieceInput(1, StatusBarItem.MOBILE_SIGNAL, 40, gapStart = 4),
            LayoutPieceInput(2, StatusBarItem.BATTERY, 48, gapStart = 8)
        )
        val slot = MirrorClockSlot(10, 80, 8, false, icons.map { it.item } + StatusBarItem.CLOCK)
        val mirror = StatusBarOrderPlanner.planSingleEndZoneLayout(false, 0, 120, icons, slot, containerWidthPx = 130)
        assertTrue(mirror.all { it.visible })
        assertEquals(listOf(-88, -64, -16), mirror.map { it.targetLeftPx })
        assertEquals(32, mirror.last().targetLeftPx + mirror.last().allocatedWidthPx)
    }

    @Test
    fun controlCenterMirrorRtlUsesPhysicalLeftEdgeAndDoesNotMoveOuterIcons() {
        val planner = StatusBarOrderPlanner
        val icons = listOf(
            LayoutPieceInput(0, StatusBarItem.MOBILE_SIGNAL, 46),
            LayoutPieceInput(1, StatusBarItem.CLOCK, 96, gapStart = 8),
            LayoutPieceInput(2, StatusBarItem.WIFI, 38, gapStart = 8),
            LayoutPieceInput(3, StatusBarItem.BATTERY, 68, gapStart = 8)
        )
        val outputs = planner.planDualZoneLayout(true, ZoneBounds(20, 480, 600, 1080), emptyList(), icons)
        val slot = requireNotNull(planner.mirrorClockSlot(true, icons.map { it.item }, 20, 300, 0, 1, outputs, 8))
        val pieces = icons.filterNot { it.item == StatusBarItem.CLOCK }
        val mirror = planner.planSingleEndZoneLayout(true, 0, 180, pieces, slot)
        assertEquals(outputs.filter { it.id != 1 }.map { it.targetLeftPx }, mirror.map { it.targetLeftPx + 20 })
        assertTrue(mirror.all { it.visible })
        assertEquals(planner.planSingleEndZoneLayout(false, 0, 180, pieces),
            planner.planSingleEndZoneLayout(false, 0, 180, pieces, slot))
    }

    @Test
    fun controlCenterMirrorIgnoresAbsentLeftAndOverflowedClock() {
        val planner = StatusBarOrderPlanner
        val order = listOf(StatusBarItem.MOBILE_SIGNAL, StatusBarItem.CLOCK)
        val outputs = listOf(LayoutPieceOutput(0, 16, true, 90), LayoutPieceOutput(1, 0, false, 0))
        // No real clock id when lyrics or an island replace the clock.
        assertNull(planner.mirrorClockSlot(false, order, 600, 200, 0, -1, outputs, 8))
        assertNull(planner.mirrorClockSlot(false, order, 600, 200, 1, 0, outputs, 8))
        assertNull(planner.mirrorClockSlot(false, order, 600, 200, 0, 1, outputs, 8))
        assertNull(planner.mirrorClockSlot(false, order.dropLast(1), 600, 200, 0, 0, outputs, 8))
    }

    @Test
    fun controlCenterMirrorInvalidatesOnLockDisableOrderOrDirectionChange() {
        val config = StatusBarOrderConfig(enabled = true).moveItemTo(StatusBarItem.CLOCK, BarSide.RIGHT, 2)
        val slot = MirrorClockSlot(80, 90, 8, false, config.rightOrder)
        assertTrue(slot.matches(0, config, false))
        for (state in listOf(-1, 1, 2)) assertFalse(slot.matches(state, config, false))
        assertFalse(slot.matches(0, config.copy(enabled = false), false))
        assertFalse(slot.matches(0, config.moveItemTo(StatusBarItem.CLOCK, BarSide.LEFT, 0), false))
        assertFalse(slot.matches(0, config.moveItemTo(StatusBarItem.CLOCK, BarSide.RIGHT, 0), false))
        assertFalse(slot.matches(0, config, true))
    }

    @Test
    fun controlCenterMirrorWiderOrMissingOuterGroupCannotOverlapClock() {
        val planner = StatusBarOrderPlanner
        val icons = listOf(
            LayoutPieceInput(0, StatusBarItem.MOBILE_SIGNAL, 42),
            LayoutPieceInput(1, StatusBarItem.BATTERY, 80, gapStart = 8)
        )
        val slot = MirrorClockSlot(60, 86, 8, false,
            listOf(StatusBarItem.MOBILE_SIGNAL, StatusBarItem.CLOCK, StatusBarItem.BATTERY))
        // A larger battery style will not fit in the outer 60 px; keep both pieces together.
        val wider = planner.planSingleEndZoneLayout(false, 0, 200, icons, slot)
        assertEquals(listOf(-84, -34), wider.map { it.targetLeftPx })
        val missing = planner.planSingleEndZoneLayout(false, 0, 200, icons.take(1), slot)
        assertEquals(4, missing.single().targetLeftPx)
    }

    @Test
    fun resolveDropTargetHandlesWithinCrossAndEmptyBoxes() {
        val leftTop = 0f
        val leftBottom = 200f
        val rightTop = 240f
        val rightBottom = 600f

        // Empty left box receives drop at index 0.
        assertEquals(
            DropTarget(BarSide.LEFT, 0),
            StatusBarOrderPlanner.resolveDropTarget(
                pointerY = 100f,
                leftZoneTop = leftTop,
                leftZoneBottom = leftBottom,
                rightZoneTop = rightTop,
                rightZoneBottom = rightBottom,
                currentSide = BarSide.RIGHT,
                leftOtherMidpointsY = emptyList(),
                rightOtherMidpointsY = listOf(300f, 380f, 460f)
            )
        )

        // Gap midpoint is 220f: above -> LEFT end, at/below -> RIGHT start.
        assertEquals(
            DropTarget(BarSide.LEFT, 1),
            StatusBarOrderPlanner.resolveDropTarget(
                pointerY = 215f,
                leftZoneTop = leftTop,
                leftZoneBottom = leftBottom,
                rightZoneTop = rightTop,
                rightZoneBottom = rightBottom,
                currentSide = BarSide.RIGHT,
                leftOtherMidpointsY = listOf(90f),
                rightOtherMidpointsY = listOf(300f, 380f)
            )
        )
        assertEquals(
            DropTarget(BarSide.RIGHT, 0),
            StatusBarOrderPlanner.resolveDropTarget(
                pointerY = 225f,
                leftZoneTop = leftTop,
                leftZoneBottom = leftBottom,
                rightZoneTop = rightTop,
                rightZoneBottom = rightBottom,
                currentSide = BarSide.LEFT,
                leftOtherMidpointsY = listOf(90f),
                rightOtherMidpointsY = listOf(300f, 380f)
            )
        )

        // Middle insertion in right box.
        assertEquals(
            DropTarget(BarSide.RIGHT, 2),
            StatusBarOrderPlanner.resolveDropTarget(
                pointerY = 410f,
                leftZoneTop = leftTop,
                leftZoneBottom = leftBottom,
                rightZoneTop = rightTop,
                rightZoneBottom = rightBottom,
                currentSide = BarSide.RIGHT,
                leftOtherMidpointsY = listOf(90f),
                rightOtherMidpointsY = listOf(300f, 380f, 460f)
            )
        )
    }

    @Test
    fun computeFlipStartOffsetPreservesFlightAcrossLayoutResets() {
        // First unified frame captures native layout + Folme translationX.
        assertEquals(
            660f,
            StatusBarOrderPlanner.computeFlipStartOffset(
                currentLayoutLeftPx = 600,
                currentTranslationX = 180f,
                lastPlacedLeftPx = null,
                animatingTargetLeftPx = null,
                newTargetLeftPx = 120
            )!!,
            0.01f
        )

        // Parent onLayout reset view.left to 600 while animating toward 120: keep flight running.
        assertNull(
            StatusBarOrderPlanner.computeFlipStartOffset(
                currentLayoutLeftPx = 600,
                currentTranslationX = 650f,
                lastPlacedLeftPx = 120,
                animatingTargetLeftPx = 120,
                newTargetLeftPx = 120
            )
        )

        // Parent onLayout reset view.left to 600 AND user dragged to new target 220 mid-flight.
        assertEquals(
            550f,
            StatusBarOrderPlanner.computeFlipStartOffset(
                currentLayoutLeftPx = 600,
                currentTranslationX = 650f,
                lastPlacedLeftPx = 120,
                animatingTargetLeftPx = 120,
                newTargetLeftPx = 220
            )!!,
            0.01f
        )

        // Resting in unified mode at 120 when parent onLayout reset left to 600, moving to 220.
        assertEquals(
            -100f,
            StatusBarOrderPlanner.computeFlipStartOffset(
                currentLayoutLeftPx = 600,
                currentTranslationX = 0f,
                lastPlacedLeftPx = 120,
                animatingTargetLeftPx = null,
                newTargetLeftPx = 220
            )!!,
            0.01f
        )
    }

    @Test
    fun invisibleClockPlaceholderKeepsSlotWhenRoomFitsAndDropsBeforeVisibleItems() {
        val rightBounds = ZoneBounds(leftStart = 0, leftEnd = 400, rightStart = 500, rightEnd = 900)
        val rightPieces = listOf(
            LayoutPieceInput(id = 0, item = StatusBarItem.NETWORK_TYPE, width = 40),
            LayoutPieceInput(id = 1, item = StatusBarItem.CLOCK, width = 80, gapStart = 8, isPlaceholder = true),
            LayoutPieceInput(id = 2, item = StatusBarItem.BATTERY, width = 60, gapStart = 8)
        )
        // Plenty of room (e.g. notification shade expanded): placeholder stays at the exact clock slot.
        val fits = StatusBarOrderPlanner.planDualZoneLayout(false, rightBounds, emptyList(), rightPieces)
            .associateBy { it.id }
        assertTrue(fits.getValue(1).visible)
        assertEquals(840, fits.getValue(2).targetLeftPx)
        assertEquals(752, fits.getValue(1).targetLeftPx)
        assertEquals(704, fits.getValue(0).targetLeftPx)

        // Tight right zone: invisible placeholder drops before lower-priority visible NETWORK_TYPE.
        val tightRight = ZoneBounds(leftStart = 0, leftEnd = 400, rightStart = 770, rightEnd = 900)
        val droppedRight = StatusBarOrderPlanner.planDualZoneLayout(false, tightRight, emptyList(), rightPieces)
            .associateBy { it.id }
        assertFalse(droppedRight.getValue(1).visible)
        assertTrue(droppedRight.getValue(0).visible)
        assertEquals(840, droppedRight.getValue(2).targetLeftPx)
        assertEquals(792, droppedRight.getValue(0).targetLeftPx)

        // Tight left zone: invisible placeholder drops before shrinking flexible notifications.
        val tightLeft = ZoneBounds(leftStart = 0, leftEnd = 100, rightStart = 500, rightEnd = 900)
        val leftPieces = listOf(
            LayoutPieceInput(id = 0, item = StatusBarItem.NOTIFICATIONS, width = 60, flexible = true, minWidth = 20),
            LayoutPieceInput(id = 1, item = StatusBarItem.CLOCK, width = 80, gapStart = 10, isPlaceholder = true)
        )
        val droppedLeft = StatusBarOrderPlanner.planDualZoneLayout(false, tightLeft, leftPieces, emptyList())
            .associateBy { it.id }
        assertFalse(droppedLeft.getValue(1).visible)
        assertTrue(droppedLeft.getValue(0).visible)
        assertEquals(60, droppedLeft.getValue(0).allocatedWidthPx)
        assertEquals(0, droppedLeft.getValue(0).targetLeftPx)
    }

    @Test
    fun hiddenClockHeldAsNormalPieceKeepsSlotAndEvictsLowerPriorityIcons() {
        // Shade expanded: MiuiClock INVISIBLE but held as a normal (non-placeholder) piece.
        val tightRight = ZoneBounds(leftStart = 0, leftEnd = 400, rightStart = 740, rightEnd = 900)
        val pieces = listOf(
            LayoutPieceInput(id = 0, item = StatusBarItem.STATUS_ICONS, width = 40),
            LayoutPieceInput(id = 1, item = StatusBarItem.CLOCK, width = 80, gapStart = 8),
            LayoutPieceInput(id = 2, item = StatusBarItem.BATTERY, width = 60, gapStart = 8)
        )
        val out = StatusBarOrderPlanner.planDualZoneLayout(false, tightRight, emptyList(), pieces)
            .associateBy { it.id }
        assertTrue(out.getValue(1).visible)
        assertFalse(out.getValue(0).visible)
        assertEquals(840, out.getValue(2).targetLeftPx)
        assertEquals(752, out.getValue(1).targetLeftPx)
    }

    @Test
    fun anchoredClockScreenXAndShadeHeaderTranslationXGuardStaleStates() {
        // Right-side clock at contents X=800; strips transient ancestor translationX (-16f).
        assertEquals(
            816,
            StatusBarOrderPlanner.resolveAnchoredClockScreenX(
                contentsScreenLeftPx = 0,
                contentsAncestorTranslationX = -16f,
                contentsWidthPx = 1220,
                anchorTargetLeftPx = 800,
                anchorContentsWidthPx = 1220,
                anchorSideMatches = true
            )
        )
        // Reject stale anchor after side change, rotation width change, or missing/zero width.
        assertNull(
            StatusBarOrderPlanner.resolveAnchoredClockScreenX(0, 0f, 1220, 800, 1220, anchorSideMatches = false)
        )
        assertNull(
            StatusBarOrderPlanner.resolveAnchoredClockScreenX(0, 0f, 2600, 800, 1220, anchorSideMatches = true)
        )
        assertNull(
            StatusBarOrderPlanner.resolveAnchoredClockScreenX(0, 0f, 1220, null, 1220, anchorSideMatches = true)
        )
        assertNull(
            StatusBarOrderPlanner.resolveAnchoredClockScreenX(0, 0f, 0, 800, 0, anchorSideMatches = true)
        )

        // Frame-0 (progress = 0) and midpoint (progress = 0.5) apply full / half offset in portrait.
        assertEquals(
            730f,
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, 0f, isPortrait = true, isSwitching = false)!!,
            0.01f
        )
        assertEquals(
            365f,
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, 0.5f, isPortrait = true, isSwitching = false)!!,
            0.01f
        )
        // Never overwrite in landscape, during shade/control-center switching, or outside [0, 1).
        assertNull(
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, 0f, isPortrait = false, isSwitching = false)
        )
        assertNull(
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, 0.5f, isPortrait = true, isSwitching = true)
        )
        assertNull(
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, 1f, isPortrait = true, isSwitching = false)
        )
        assertNull(
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, -0.05f, isPortrait = true, isSwitching = false)
        )
        assertNull(
            StatusBarOrderPlanner.computeShadeHeaderClockTranslationX(730, Float.NaN, isPortrait = true, isSwitching = false)
        )
    }
}
