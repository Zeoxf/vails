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
        assertEquals("format=gbrp,gblur=sigma=4.000", FxStack.ffmpeg("blur", .4f, 500, "t"))
    }
    @Test fun valueAndKeysSurviveSave() {
        val fx = Fx("blur").key(blend, 0).key(blend, 1000).with(blend, .2f, 1000)
        assertEquals(fx, roundTrip(fx))
        assertEquals(.6f, fx.blendAt(500), .011f)
        assertTrue(!fx.unkey(blend, 500).animated)
    }
    @Test fun previewMix() {
        val src = IntArray(64) { if (it % 8 < 4) -0x1000000 else -1 }
        val none = src.copyOf().also { PixelFx.apply("blur", it, 8, 8, 1f, 0f) }
        assertArrayEquals(src, none)
    }
    @Test fun ffmpegMix() = assertTrue(FxStack.ffmpeg("blur", .5f, 500, "t", .25f)!!.endsWith("all_opacity=0.750"))

    private fun load(fxJson: String): Fx {
        val base = org.json.JSONObject(EditorProject("u", EditorTier.SIMPLE, EditState(), "standard").encode())
        base.put("fx", org.json.JSONArray("[$fxJson]"))
        return EditorProject.decode(base.toString()).state.fx.single()
    }
    @Test fun legacyFourElementEntryLoads() {
        val fx = load("""["blur",0.4,true,[[0,0.2,false],[1000,0.8,true]]]""")
        assertTrue(fx.params.isEmpty())
        assertEquals(.5f, fx.amountAt(500), .001f)
        assertEquals(1f, fx.blendAt(500), 0f)
    }
    @Test fun badValueClampedUnknownIdKept() {
        val fx = load("""["blur",0.4,true,[],{"blend":{"v":9},"future":{"v":3,"k":[[0,1,false]]}}]""")
        assertEquals(1f, fx.blendAt(0), 0f)
        assertEquals(3f, fx.params.getValue("future").value, 0f)
        assertTrue(!fx.animated)
        assertEquals(fx, roundTrip(fx))
    }
    @Test fun keyframesAreIndependent() {
        val radius = FxParams.primary("blur")
        val fx = Fx("blur").key(radius, 0)
        assertEquals(1, fx.keysOf(radius).size)
        assertTrue(fx.keysOf(blend).isEmpty())
        assertTrue(fx.key(blend, 0).unkey(radius, 0).keysOf(blend).size == 1)
    }
    @Test fun renderGraphCarriesBlend() {
        val state = EditState(fx = listOf(Fx("blur").with(blend, .3f, 0)))
        val node = RenderGraph.build(state, 0).filterIsInstance<RenderNode.Effect>().single()
        assertEquals(.3f, node.blend, .001f)
    }
    @Test fun animatedBlendReachesExport() {
        val fx = Fx("blur").key(blend, 0).key(blend, 1000).with(blend, 0f, 1000)
        val chain = VideoRender.videoFilter(EditState(fx = listOf(fx)), null, lengthMs = 1000)
        assertTrue("all_opacity=" in chain && "enable=" in chain)
    }
    /** Nilai acuan dari FFmpeg: gblur=sigma=1 pada kotak putih 2x2 di bingkai 8x8, baris ke-4. */
    @Test fun previewBlurMatchesFfmpeg() {
        val px = IntArray(64) { if (it % 8 in 3..4 && it / 8 in 3..4) -1 else -0x1000000 }
        PixelFx.blur(px, 8, 8, 1f)
        val expected = intArrayOf(3, 10, 37, 137, 137, 37, 10, 3)
        expected.forEachIndexed { x, v -> assertEquals(v.toFloat(), (px[24 + x] and 255).toFloat(), 1f) }
        assertTrue(px.all { it ushr 24 == 255 })
    }
    @Test fun glowRadiusKeepsOldDefaultAndExports() {
        val glow = Fx("glow")
        assertEquals(FxStack.ffmpeg("glow", .5f, 500, "t"), FxStack.ffmpeg("glow", .5f, 500, "t", radius = glow.radiusAt(0)))
        val wide = glow.with(FxParams.GLOW_RADIUS, 1f, 0)
        assertEquals(wide, roundTrip(wide))
        assertTrue("sigma=15.000" in FxStack.ffmpeg("glow", .5f, 500, "t", radius = wide.radiusAt(0))!!)
    }
    /** Tanpa batas 255, geq membungkus nilai terang menjadi gelap saat ekspor. */
    @Test fun flareExportClampsBrightPixels() =
        assertEquals(3, FxStack.ffmpeg("flare", 1f, 500, "t")!!.split("min(").size - 1 - 3)
    @Test fun newBlendAndFlareSize() {
        assertEquals("hue=h=90.000", FxStack.ffmpeg("hue", .75f, 500, "t"))
        assertTrue("all_opacity=0.500" in FxStack.ffmpeg("lens", .7f, 500, "t", .5f)!!)
        val small = Fx("flare").with(FxParams.FLARE_SIZE, .2f, 0)
        assertEquals(small, roundTrip(small))
        assertTrue("pow(0.060*min" in FxStack.ffmpeg("flare", 1f, 500, "t", radius = small.radiusAt(0))!!)
    }
}
