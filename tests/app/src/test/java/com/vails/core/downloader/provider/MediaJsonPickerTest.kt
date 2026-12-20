package com.vails.core.downloader.provider

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaJsonPickerTest {
    private val origin = "https://www.tikwm.com"

    private val tikwm = JSONObject(
        """{"code":0,"data":{"play":"https://cdn.example.com/play.mp4","hdplay":"https://cdn.example.com/hd.mp4",
        "wmplay":"https://cdn.example.com/wm.mp4","cover":"https://cdn.example.com/c.jpg",
        "music":"https://cdn.example.com/m.mp3","author":{"avatar":"https://cdn.example.com/av.jpg"}}}"""
    )

    @Test fun ordersHdThenPlayThenWatermark() {
        val all = MediaJsonPicker.pickAll(tikwm, origin, audioOnly = false)
        assertEquals(listOf("https://cdn.example.com/hd.mp4", "https://cdn.example.com/play.mp4", "https://cdn.example.com/wm.mp4"), all)
    }

    @Test fun audioOnlyPicksMusic() {
        assertEquals(listOf("https://cdn.example.com/m.mp3"), MediaJsonPicker.pickAll(tikwm, origin, audioOnly = true))
    }

    @Test fun relativePathUsesOrigin() {
        val j = JSONObject("""{"data":{"play":"/video/play.mp4"}}""")
        assertEquals("https://www.tikwm.com/video/play.mp4", MediaJsonPicker.pick(j, origin, false)?.url)
    }

    @Test fun slideshowFallsBackToFirstImage() {
        val j = JSONObject("""{"data":{"images":["https://x.example.com/1.jpg","https://x.example.com/2.jpg"]}}""")
        val m = MediaJsonPicker.pick(j, origin, false)!!
        assertEquals("https://x.example.com/1.jpg", m.url)
        assertTrue(m.note!!.contains("slideshow"))
    }

    @Test fun nothingFound() {
        assertNull(MediaJsonPicker.pick(JSONObject("""{"msg":"error"}"""), origin, false))
    }
}
