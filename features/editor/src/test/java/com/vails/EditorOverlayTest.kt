package com.vails

import com.vails.contract.EditorTier
import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test

class EditorOverlayTest {
    private fun graph(state: EditState) =
        VideoRender.args(state, "in", "out", "top.png", null, null, true, 1000).let { it[it.indexOf("-filter_complex") + 1] }

    @Test fun plainOverlayStaysCornerInset() {
        val s = EditState(overlay = "o")
        assertFalse(s.overlayFullFrame)
        assertTrue(graph(s).contains("overlay=W-w-16:H-h-16"))
    }

    @Test fun blendAndMaskReachVideoRender() {
        for (mode in listOf("multiply", "screen")) {
            val g = graph(EditState(overlay = "o", blend = mode))
            assertTrue(g.contains("scale2ref") && g.contains("blend=all_mode=$mode[v]"))
        }
        val masked = graph(EditState(overlay = "o", mask = "circle"))
        assertTrue(masked.contains("overlay=0:0[v]"))
        // Opasitas sudah ada di PNG; jangan diterapkan dua kali.
        assertFalse(masked.contains("colorchannelmixer=aa="))
    }

    @Test fun blendWithoutOverlayIsIgnored() = assertFalse(EditState(blend = "screen").overlayFullFrame)

    @Test fun frameSizeFollowsRotationCropAndProfile() {
        assertEquals(1080 to 1920, VideoRender.frameSize(EditState(rotation = 90), 1920 to 1080, 0))
        assertEquals(1080 to 1080, VideoRender.frameSize(EditState(crop = "1:1"), 1920 to 1080, 0))
        assertEquals(1280 to 720, VideoRender.frameSize(EditState(), 1920 to 1080, 720))
        assertEquals(640 to 480, VideoRender.frameSize(EditState(), 641 to 481, 720))
    }

    @Test fun exportProfileSurvivesSaveAndOldProjectsDefault() {
        val p = EditorProject("content://a", EditorTier.STUDIO, EditState(), "web")
        assertEquals(p, EditorProject.decode(p.encode()))
        val old = p.encode().replace("\"profile\":\"web\",", "").replace(",\"profile\":\"web\"", "")
        assertEquals("standard", EditorProject.decode(old).profile)
    }
}
