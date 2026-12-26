package com.vails

import com.vails.contract.EditorTier
import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test

class EffectStackTest {
    private val two = FxStack.add(FxStack.add(EditState(), FxStack.BLUR), FxStack.SHARPEN)

    @Test fun reorderDuplicateRemove() {
        assertEquals(listOf("sharpen", "blur"), FxStack.move(two, 1, -1).fx.map { it.type })
        assertEquals(two, FxStack.move(two, 0, -1))
        assertEquals(3, FxStack.duplicate(two, 0).fx.size)
        assertEquals(listOf("sharpen"), FxStack.remove(two, 0).fx.map { it.type })
    }

    @Test fun disabledEffectNeedsNoRender() {
        val off = two.copy(fx = two.fx.map { it.copy(on = false) })
        assertTrue(two.needsRender)
        assertFalse(off.needsRender)
        assertFalse(VideoRender.videoFilter(off, null).contains("gblur"))
    }

    @Test fun filterFollowsStackOrder() {
        val f = VideoRender.videoFilter(FxStack.move(two, 1, -1), null)
        assertTrue(f.indexOf("unsharp") in 0 until f.indexOf("gblur"))
    }

    @Test fun everyEffectHasPreviewAndExport() {
        FxStack.TYPES.keys.forEach { type ->
            val source = IntArray(32 * 32) { 0xFF000000.toInt() or (if (it % 32 < 16) 0x204060 else 0xC08040) + (it % 7) * 0x030303 }
            val out = source.copyOf().also { PixelFx.apply(type, it, 32, 32, .9f) }
            assertFalse(type, source.contentEquals(out))
            assertNotNull(type, FxStack.ffmpeg(type, .9f, 720, "t"))
        }
    }

    @Test fun glowLabelsStayUnique() {
        val twice = FxStack.add(FxStack.add(EditState(), "glow"), "glow")
        val f = VideoRender.videoFilter(twice, null)
        assertTrue("[fx0a]" in f && "[fx1a]" in f)
    }

    @Test fun keyframesInterpolate() {
        val fx = Fx(FxStack.BLUR, keys = listOf(Keyframe(0, 0f), Keyframe(1000, 1f)))
        assertEquals(.5f, fx.amountAt(500), .001f)
    }

    @Test fun projectKeepsStack() {
        val state = two.copy(fx = two.fx + Fx(FxStack.BLUR, .2f, false, listOf(Keyframe(5, .4f, true))))
        val saved = EditorProject("u", EditorTier.STUDIO, state).encode()
        assertEquals(state.fx, EditorProject.decode(saved).state.fx)
    }

    @Test fun kernelsKeepFlatImageAndSoftenEdge() {
        val flat = IntArray(64) { 0xFF336699.toInt() }
        val a = flat.copyOf().also { PixelFx.blur(it, 8, 8, 2f) }
        val b = flat.copyOf().also { PixelFx.sharpen(it, 8, 8, 1f) }
        assertArrayEquals(flat, a)
        assertArrayEquals(flat, b)
        val edge = IntArray(64) { if (it % 8 < 4) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        PixelFx.blur(edge, 8, 8, 2f)
        assertTrue((edge[3] and 255) in 1..254)
    }
}
