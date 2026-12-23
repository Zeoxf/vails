package com.vails

import com.vails.features.editor.FxStack
import com.vails.features.editor.KitSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class EditorKitTest {
    @Test fun gridFitsScreenWidth() {
        assertEquals(3, KitSpec.columns(320, 96, 3))
        assertEquals(2, KitSpec.columns(240, 96, 3))
        assertEquals(5, KitSpec.columns(320, 60, 5))
        assertEquals(1, KitSpec.columns(0, 96, 3))
    }

    @Test fun everyEffectHasItsOwnParameterScale() {
        FxStack.TYPES.keys.forEach { type ->
            val p = FxStack.param(type)
            assertNotEquals(type, "Kekuatan", p.label)
            assertNotEquals(type, p.format(0f), p.format(1f))
        }
        assertEquals("1.0% sisi", FxStack.param(FxStack.BLUR).format(.5f))
        assertEquals("0°", FxStack.param("hue").format(.5f))
    }
}
