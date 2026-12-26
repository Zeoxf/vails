package com.vails

import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test

class EditorCommitPlanTest {
    @Test fun failedProjectLoadKeepsActiveEditAndHistory() {
        val engine = EditorEngine()
        engine.apply(EditState(filter = "mono"))
        assertFalse(engine.restore(EditState(filter = "sepia")) { false })
        assertEquals("mono", engine.state.filter)
        assertTrue(engine.canUndo)
    }

    @Test fun successfulProjectLoadReplacesStateAndHistory() {
        val engine = EditorEngine()
        engine.apply(EditState(filter = "mono"))
        assertTrue(engine.restore(EditState(filter = "sepia")) { true })
        assertEquals("sepia", engine.state.filter)
        assertFalse(engine.canUndo)
    }

    @Test fun exportPlanNeverDropsEdits() {
        val mix = EditState(track2 = "content://music")
        assertEquals(ExportPlan.MIX_AUDIO, mix.exportPlan(true, false, false))
        assertEquals(ExportPlan.RENDER_VIDEO, mix.exportPlan(true, true, false))
        assertEquals(ExportPlan.RENDER_VIDEO, EditState().exportPlan(true, true, true))
        assertEquals(ExportPlan.TRIM, EditState().exportPlan(true, false, false))
        assertEquals(ExportPlan.PHOTO, mix.exportPlan(false, false, false))
    }

    @Test fun trimNeverInverts() {
        val s = EditState(inMs = 2000, outMs = 5000)
        assertEquals(4900L, s.withIn(9000, 10_000).inMs)
        assertEquals(2100L, s.withOut(0, 10_000).outMs)
        assertEquals(10_000L, s.withOut(20_000, 10_000).outMs)
    }
}
