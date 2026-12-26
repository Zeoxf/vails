package com.vails

import com.vails.features.editor.EffectCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectSearchTest {
    private val items = EffectCatalog.library(emptyList())

    @Test fun blankQueryKeepsAll() = assertEquals(items, EffectCatalog.search(items, "   "))

    @Test fun matchesEveryWordIgnoringCase() {
        val found = EffectCatalog.search(items, "BLUR gauss")
        assertTrue(found.isNotEmpty())
        assertTrue(found.all { it.label.contains("Gaussian", ignoreCase = true) })
    }

    @Test fun unknownWordFindsNothing() = assertTrue(EffectCatalog.search(items, "zzzz").isEmpty())
}
