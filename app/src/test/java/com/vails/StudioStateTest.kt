package com.vails

import com.vails.contract.EditorCapabilities
import com.vails.features.editor.studio.*
import org.junit.Assert.*
import org.junit.Test

class StudioStateTest {
    @Test fun stateRoundTripAndFallback() {
        val s = StudioState(StudioSection.AUDIO, InspectorSize.EXPANDED)
        assertEquals(s, StudioState.decode(s.encode()))
        assertEquals(StudioState(), StudioState.decode("x/y"))
        assertEquals(StudioState(), StudioState.decode(null))
    }

    @Test fun sizesStepWithinBoundsAndSectionsAreGated() {
        assertEquals(InspectorSize.EXPANDED, InspectorSize.EXPANDED.step(true))
        assertEquals(InspectorSize.COLLAPSED, InspectorSize.EXPANDED.cycle())
        assertEquals(5, StudioState().sections(EditorCapabilities.resolve()).size)
    }

    @Test fun dragSnapsToNearestSize() {
        assertEquals(InspectorSize.COLLAPSED, InspectorSize.nearest(-.2f))
        assertEquals(InspectorSize.INTERMEDIATE, InspectorSize.nearest(.3f))
        assertEquals(InspectorSize.EXPANDED, InspectorSize.nearest(.9f))
    }
}
