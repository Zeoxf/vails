package com.vails.core.downloader.provider

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupSlideshowAndDefaultsTest {

    @Test fun slideshow_tikwmShape_picksPhotosNotMusic() {
        val json = JSONObject("""{"code":0,"data":{"play":"https://www.tikwm.com/video/music/1.mp3","music":"https://x/1.mp3",
            "images":["https://p/a.jpeg","https://p/b.jpeg"]}}""")
        val all = MediaJsonPicker.pickAll(json, "https://www.tikwm.com", false)
        assertEquals(listOf("https://p/a.jpeg", "https://p/b.jpeg"), BackupEndpointProvider.slideshowPhotos(json, all, false))
    }

    @Test fun slideshow_notUsedForRealVideoOrAudioOnly() {
        val json = JSONObject("""{"data":{"play":"https://x/v.mp4","images":["https://p/a.jpeg"]}}""")
        val all = MediaJsonPicker.pickAll(json, "https://x", false)
        assertTrue(BackupEndpointProvider.slideshowPhotos(json, all, false).isEmpty())
        assertTrue(BackupEndpointProvider.slideshowPhotos(json, emptyList(), true).isEmpty())
    }

    @Test fun defaults_parseWithoutErrors_andIncludeTikTokChain() {
        val p = EndpointSpec.parse(EndpointSpec.DEFAULT_LINES)
        assertTrue(p.errors.isEmpty())
        val tiktok = p.specs.filter { it.appliesTo("tiktok") }
        assertTrue(tiktok.first().post && tiktok.first().label().contains("tikwm"))
        assertTrue(tiktok.size >= 5)
    }

    @Test fun legacyDefaults_differFromNew_soOldInstallsUpgrade() {
        assertNotEquals(EndpointSpec.DEFAULT_LINES, EndpointSpec.LEGACY_DEFAULT_LINES)
        assertTrue(EndpointSpec.DEFAULT_LINES.startsWith(EndpointSpec.LEGACY_DEFAULT_LINES.lineSequence().first()))
    }
}
