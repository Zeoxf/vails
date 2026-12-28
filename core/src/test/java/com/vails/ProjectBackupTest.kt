package com.vails

import com.vails.core.ui.ProjectBackup
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectBackupTest {
    @Test
    fun allowsOnlyProjectFiles() {
        assertTrue(ProjectBackup.isAllowed("editor_12.json"))
        assertTrue(ProjectBackup.isAllowed("art/last.vailsart"))
        assertFalse(ProjectBackup.isAllowed("art/.."))
        assertFalse(ProjectBackup.isAllowed("../x.jpg"))
        assertFalse(ProjectBackup.isAllowed("modules/editor.apk"))
    }
}
