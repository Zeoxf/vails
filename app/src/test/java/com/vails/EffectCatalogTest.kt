package com.vails

import com.vails.features.editor.EditState
import com.vails.features.editor.EffectCatalog
import org.junit.Assert.*
import org.junit.Test

class EffectCatalogTest {
    private fun effect(id: String) = EffectCatalog.ALL.first { it.id == id }

    @Test fun applyAndRemove() {
        val on = effect("sepia").toggle(EditState())
        assertEquals("sepia", on.filter)
        assertEquals(EditState(), effect("sepia").toggle(on))
    }

    @Test fun plannedEffectChangesNothing() {
        assertFalse(effect("transition").available)
        assertEquals(EditState(), effect("transition").toggle(EditState()))
    }

    @Test fun stackFollowsRenderOrder() {
        val s = effect("mono").toggle(effect("vignette").toggle(EditState()))
        assertEquals(listOf("mono", "vignette"), EffectCatalog.stack(s).map { it.id })
    }

    @Test fun favoritesComeFirst() {
        assertEquals("vignette", EffectCatalog.sorted(setOf("vignette")).first().id)
    }
}
