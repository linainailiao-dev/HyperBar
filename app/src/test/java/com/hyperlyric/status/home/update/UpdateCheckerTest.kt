package com.hyperlyric.status.home.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun updateChecker_comparesSemanticVersionsAccurately() {
        assertEquals("1.2.1", UpdateChecker.normalizeVersion("v1.2.1"))
        assertEquals("2.0.0", UpdateChecker.normalizeVersion("V2.0.0-beta1"))

        assertTrue(UpdateChecker.isNewerVersion("v1.2.1", "1.2.0"))
        assertTrue(UpdateChecker.isNewerVersion("v1.10.0", "1.2.9"))
        assertTrue(UpdateChecker.isNewerVersion("2.0", "1.9.9"))
        assertFalse(UpdateChecker.isNewerVersion("v1.2.0", "1.2.0"))
        assertFalse(UpdateChecker.isNewerVersion("v1.1.9", "1.2.0"))
        assertFalse(UpdateChecker.isNewerVersion("1.2.0", "1.2.1"))
    }

    @Test
    fun updateChecker_treatsStableReleaseAsNewerThanSameNumberPrerelease() {
        assertTrue(UpdateChecker.isNewerVersion("v1.2.6", "1.2.6Beta"))
        assertTrue(UpdateChecker.isNewerVersion("v1.2.6", "1.2.6-beta1"))
        assertTrue(UpdateChecker.isNewerVersion("v1.2.6-rc1", "1.2.6Beta"))
        assertTrue(UpdateChecker.isNewerVersion("v1.2.6Beta2", "1.2.6Beta1"))
        assertTrue(UpdateChecker.isNewerVersion("v1.2.6Beta2", "1.2.6Beta"))
        assertTrue(UpdateChecker.isNewerVersion("v1.2.7", "1.2.6Beta"))
        assertFalse(UpdateChecker.isNewerVersion("v1.2.6Beta", "1.2.6"))
        assertFalse(UpdateChecker.isNewerVersion("v1.2.6Beta", "1.2.6Beta"))
        assertFalse(UpdateChecker.isNewerVersion("v1.2.6-alpha2", "1.2.6Beta1"))
    }
}
