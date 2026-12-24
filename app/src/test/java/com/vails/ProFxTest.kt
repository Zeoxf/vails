package com.vails

import com.vails.contract.EditorTier
import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test

class ProFxTest {
    private val source = IntArray(64 * 48) { -0x1000000 or ((it % 64) * 4 shl 16) or ((it / 64) * 5 shl 8) or (it % 97) }
    private fun render(id: String, values: Map<String, Float>) =
        source.copyOf().also { PixelFx.apply(id, it, 64, 48, 1f, values = values) }

    @Test fun everyParameterChangesTheImage() = ProFx.DEFS.forEach { (id, d) ->
        val base = d.params.associate { it.id to it.default }.toMutableMap()
        d.params.forEach { p ->
            val other = if (p.default != p.max) p.max else p.min
            assertFalse("$id.${p.id}", render(id, base).contentEquals(render(id, base + (p.id to other))))
        }
    }
    @Test fun valuesSurviveSave() = ProFx.DEFS.forEach { (id, d) ->
        val fx = d.params.fold(Fx(id)) { fx, p -> fx.with(p, p.max, 0) }
        val saved = EditorProject("v", EditorTier.SIMPLE, EditState(fx = listOf(fx)), "standard").encode()
        assertEquals(id, fx, EditorProject.decode(saved).state.fx.single())
    }
    @Test fun colorKeepsEveryBit() {
        val p = ProFx.DEFS.getValue("grid").params.first { it.type == ParamType.COLOR }
        assertEquals(0x123457.toFloat(), p.clean(0x123457.toFloat()), 0f)
    }
}
