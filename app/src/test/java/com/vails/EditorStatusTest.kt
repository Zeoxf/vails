package com.vails

import com.vails.features.editor.EditorStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class EditorStatusTest {
    @Test fun emptyEditorLine() {
        assertEquals("Siap · 0.0 dtk · 0 keyframe · 2.5 GB bebas", EditorStatus.line("Siap", 0, 0, 2_500_000_000))
    }
}
