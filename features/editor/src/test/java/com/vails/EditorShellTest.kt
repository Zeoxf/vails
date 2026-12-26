package com.vails

import com.vails.features.editor.Space
import com.vails.features.editor.TimelineLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorShellTest {
    @Test fun rulerDensityFollowsWidth() {
        assertEquals(2, TimelineLayer.ticks(100f))
        assertEquals(4, TimelineLayer.ticks(280f))
        assertEquals(8, TimelineLayer.ticks(900f))
    }
    @Test fun spacingFollowsGrid() = assertTrue(listOf(Space.ONE, Space.TOUCH).all { it % 8 == 0 })
    @Test fun thumbnailTimesStayInsideRange() =
        assertEquals(listOf(1250L, 1750L), TimelineLayer.times(1000, 2000, 2))
}
