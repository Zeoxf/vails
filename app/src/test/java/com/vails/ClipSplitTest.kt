package com.vails

import com.vails.contract.EditorTier
import com.vails.features.editor.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ClipSplitTest {
    private val cut = EditState().splitAt(4000, 10_000, "v")!!

    @Test fun splitMainKeepsPositions() {
        assertEquals(4000L, cut.outMs)
        assertEquals(listOf(Clip("v", 10_000, 4000, 10_000)), cut.clips)
    }
    @Test fun splitAppendedClip() {
        val twice = cut.splitAt(7000, 10_000, "v")!!
        assertEquals(listOf(4000L to 7000L, 7000L to 10_000L), twice.clips.map { it.inMs to it.outMs })
    }
    @Test fun edgesAndLimitRefused() {
        assertNull(EditState().splitAt(50, 10_000, "v"))
        assertNull(cut.splitAt(4000, 10_000, "v"))
        assertNull(EditState(clips = List(MAX_CLIPS) { Clip("v", 1000) }).splitAt(500, 10_000, "v"))
    }
    @Test fun playbackCoversEveryFile() {
        val state = cut.copy(clips = cut.clips + Clip("other", 1000))
        assertEquals(listOf(PlaySegment(0, 0, 4000, "v"), PlaySegment(4000, 4000, 10_000, "v"), PlaySegment(10_000, 0, 1000, "other")),
            state.playSegments("v", 4000))
    }
    @Test fun splitSurvivesSave() = assertEquals(cut,
        EditorProject.decode(EditorProject("v", EditorTier.TIMELINE, cut, "standard").encode()).state)
    @Test fun exportConcatenates() {
        val clips = listOf(VideoRender.ClipInput("in", 4000, 10_000, true))
        val args = VideoRender.args(cut, "in", "out", null, null, null, true, 10_000, clips = clips)
        assertEquals(true, args.any { "concat=n=2" in it })
    }
}
