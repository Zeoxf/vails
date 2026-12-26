package com.vails

import com.vails.core.update.UpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateChecker.isNewer("v1.5.0", "1.4.67"))
        assertTrue(UpdateChecker.isNewer("1.4.100", "1.4.67"))
        assertFalse(UpdateChecker.isNewer("1.4.67", "1.4.67"))
        assertFalse(UpdateChecker.isNewer("1.4", "1.4.1"))
        assertFalse(UpdateChecker.isNewer("v1.4.1-import", "1.4.0"))
    }
}
