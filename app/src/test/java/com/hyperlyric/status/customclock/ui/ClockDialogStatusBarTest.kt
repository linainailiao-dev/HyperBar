package com.hyperlyric.status.customclock.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockDialogStatusBarTest {
    @Test
    fun dateAndTimeSheetsEachOverrideAndReleaseTheirOwnLightTheme() {
        repeat(2) {
            val changes = mutableListOf<Boolean>()
            val close = useCanvasStatusIcons(darkIcons = true) { changes.add(it) }
            assertEquals(listOf(false), changes)
            close()
            assertEquals(listOf(false, true), changes)
        }
    }

    @Test
    fun nightThemeDoesNotGetAnUnnecessaryReset() {
        val changes = mutableListOf<Boolean>()
        val close = useCanvasStatusIcons(darkIcons = false) { changes.add(it) }
        close()
        assertTrue(changes.isEmpty())
    }

    @Test
    fun closingNestedPickerDoesNotChangeSheetAppearance() {
        var sheetDark = true
        var pickerDark = true
        val closeSheet = useCanvasStatusIcons(sheetDark) { sheetDark = it }
        val closePicker = useCanvasStatusIcons(pickerDark) { pickerDark = it }
        assertEquals(false, sheetDark)
        assertEquals(false, pickerDark)
        closePicker()
        assertTrue(pickerDark)
        assertEquals(false, sheetDark)
        closeSheet()
        assertTrue(sheetDark)
    }
}
