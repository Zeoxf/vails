package com.vails

import com.vails.core.update.UpdateChecker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckerTest {
    @Test
    fun skipsDraftAndPrerelease() {
        val json = """[{"tag_name":"v1.5.3","body":null},{"tag_name":"v1.5.4","draft":true},{"tag_name":"v1.6.0","prerelease":true}]"""
        assertTrue(UpdateChecker.parseReleases(json)!!.map { it.version } == listOf("1.5.3"))
        assertTrue(UpdateChecker.parseReleases("rusak") == null)
    }

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateChecker.isNewer("v1.5.0", "1.4.67"))
        assertTrue(UpdateChecker.isNewer("1.4.100", "1.4.67"))
        assertFalse(UpdateChecker.isNewer("1.4.67", "1.4.67"))
        assertFalse(UpdateChecker.isNewer("1.4", "1.4.1"))
        assertFalse(UpdateChecker.isNewer("v1.4.1-import", "1.4.0"))
    }
}
