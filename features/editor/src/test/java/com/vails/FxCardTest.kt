package com.vails

import com.vails.features.editor.FxPanel
import org.junit.Assert.assertEquals
import org.junit.Test

class FxCardTest {
    @Test fun expandedCardStaysInRange() {
        assertEquals(1, FxPanel.expanded(1, 3))
        assertEquals(2, FxPanel.expanded(-1, 3))
        assertEquals(0, FxPanel.expanded(5, 1))
    }
}
