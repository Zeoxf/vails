package com.vails

import com.vails.features.editor.PreviewClock
import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewClockTest {
    @Test fun formatsMinutesAndSeconds() {
        assertEquals("00:00", PreviewClock.format(-5))
        assertEquals("01:05", PreviewClock.format(65_900))
    }
}
