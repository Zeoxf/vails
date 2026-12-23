package com.vails

import com.vails.features.editor.CanvasFit
import com.vails.features.editor.DockSpec
import com.vails.features.editor.TimelineLayer
import com.vails.features.editor.EditState
import com.vails.features.editor.EffectCatalog
import com.vails.features.editor.Filters
import com.vails.features.editor.PreviewClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorDockTest {
    @Test fun simpleToolsAndExport() {
        assertEquals(listOf("Filter", "Adjust", "Efek", "Trim"), DockSpec.TOOLS)
        assertEquals("Ekspor", DockSpec.EXPORT)
    }

    @Test fun timelineLaneFromTouch() {
        assertNull(TimelineLayer.at(10f, 160f))
        assertEquals(TimelineLayer.VIDEO, TimelineLayer.at(50f, 160f))
        assertEquals(TimelineLayer.AUDIO, TimelineLayer.at(150f, 160f))
        assertNull(TimelineLayer.at(160f, 160f))
        assertNull(TimelineLayer.at(50f, 0f))
    }

    @Test fun recentEffectsNewestFirstWithoutDuplicates() {
        val history = listOf("mono", "glow", "grain", "hue", "glow").fold("", EffectCatalog::remember)
        assertEquals(listOf("glow", "hue", "grain", "mono"), EffectCatalog.recent(history).map { it.id })
        assertEquals("sepia,glow,hue,grain", EffectCatalog.remember(history, "sepia"))
        assertEquals(emptyList<String>(), EffectCatalog.recent("tidak_ada").map { it.id })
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
