package com.vails

import com.vails.contract.EditorTier
import com.vails.features.editor.CanvasFit
import com.vails.features.editor.DockSpec
import com.vails.features.editor.EditState
import com.vails.features.editor.Filters
import com.vails.features.editor.PreviewClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorDockTest {
    @Test fun tierTabsAreAdditive() {
        assertEquals(DockSpec.TOOLS, DockSpec.tabs(setOf(EditorTier.SIMPLE)).map { it.label })
        assertEquals(DockSpec.TOOLS + listOf("Timeline", "Studio"),
            DockSpec.tabs(EditorTier.values().toSet()).map { it.label })
    }

    @Test fun onlyOneTabIsSelected() {
        val tabs = DockSpec.tabs(EditorTier.values().toSet())
        for (tier in EditorTier.values()) assertEquals(1, tabs.count { DockSpec.selected(it, tier, 1) })
        assertFalse(DockSpec.selected(tabs[1], EditorTier.STUDIO, 1))
        assertTrue(DockSpec.selected(tabs[1], EditorTier.SIMPLE, 1))
    }

    @Test fun panelNeverTallerThanCanvas() {
        assertEquals(176, DockSpec.panelHeight(328, 176, 176))
        assertEquals(84, DockSpec.panelHeight(0, 168, 176))
        assertEquals(0, DockSpec.panelHeight(-10, 0, 176))
    }

    @Test fun canvasBoundsKeepRatio() {
        assertEquals(CanvasFit.Box(0f, 50f, 200f, 150f), CanvasFit.bounds(400, 200, 200, 200))
        assertNull(CanvasFit.bounds(0, 0, 200, 200))
    }

    @Test fun clockLabel() {
        assertEquals("00:00 / 00:00", PreviewClock.label(5_000, 0))
        assertEquals("00:05 / 01:05", PreviewClock.label(5_000, 65_000))
    }

    @Test fun everyFilterChangesTheMatrixExceptOriginal() {
        val original = EditState().matrix().toList()
        Filters.ALL.forEach { (id, _) -> assertEquals(id == "none", EditState(filter = id).matrix().toList() == original) }
    }
}
