package com.vails

import com.vails.contract.EditorTier
import com.vails.features.editor.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FxParamsTest {
    private val blend = FxParams.BLEND
    private fun roundTrip(fx: Fx) = EditorProject.decode(
        EditorProject("u", EditorTier.SIMPLE, EditState(fx = listOf(fx)), "standard").encode()).state.fx.single()

    @Test fun defaultsAndClamp() {
        assertEquals(1f, Fx("blur").blendAt(0), 0f)
        assertEquals(0f, Fx("blur").with(blend, -3f, 0).blendAt(0), 0f)
    }
    @Test fun oldProjectShapeUnchanged() {
        val old = Fx("blur", .4f)
        assertEquals(old, roundTrip(old))
        assertEquals("gblur=sigma=4.000", FxStack.ffmpeg("blur", .4f, 500, "t"))
    }
    @Test fun valueAndKeysSurviveSave() {
        val fx = Fx("blur").keyAll(0).keyAll(1000).with(blend, .2f, 1000)
        assertEquals(fx, roundTrip(fx))
        assertEquals(.6f, fx.blendAt(500), .011f)
        assertTrue(!fx.clearKeys(500).animated)
    }
    @Test fun previewMix() {
        val src = IntArray(64) { if (it % 8 < 4) -0x1000000 else -1 }
        val none = src.copyOf().also { PixelFx.apply("blur", it, 8, 8, 1f, 0f) }
        assertArrayEquals(src, none)
    }
    @Test fun ffmpegMix() = assertTrue(FxStack.ffmpeg("blur", .5f, 500, "t", .25f)!!.endsWith("all_opacity=0.750"))
}
