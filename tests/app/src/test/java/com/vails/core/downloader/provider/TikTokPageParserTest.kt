package com.vails.core.downloader.provider

import org.junit.Assert.*
import org.junit.Test

class TikTokPageParserTest {

    private fun page(json: String, id: String = "__UNIVERSAL_DATA_FOR_REHYDRATION__") =
        "<html><head></head><body><script id=\"$id\" type=\"application/json\">$json</script></body></html>"

    private val video = """{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"statusCode":0,"itemInfo":{"itemStruct":{
        "id":"7123456789012345678",
        "video":{"playAddr":"https://v16-webapp.tiktok.com/video/tos/play.mp4","downloadAddr":"https://v16-webapp.tiktok.com/video/tos/dl.mp4",
          "bitrateInfo":[
            {"Bitrate":500000,"PlayAddr":{"UrlList":["https://v16.tiktokcdn.com/low.mp4"]}},
            {"Bitrate":1500000,"PlayAddr":{"UrlList":["https://v16.tiktokcdn.com/high.mp4","http://insecure.example.com/x.mp4"]}}]},
        "music":{"playUrl":"https://sf16.tiktokcdn.com/music.mp3"}}}}}}"""

    @Test fun video_prefersHighestBitrate_thenPlayThenDownload_httpsOnly() {
        val p = TikTokPageParser.parse(page(video))!!
        assertEquals("7123456789012345678", p.id)
        assertEquals(
            listOf(
                "https://v16.tiktokcdn.com/high.mp4", "https://v16.tiktokcdn.com/low.mp4",
                "https://v16-webapp.tiktok.com/video/tos/play.mp4", "https://v16-webapp.tiktok.com/video/tos/dl.mp4",
            ),
            p.videoUrls,
        )
        assertEquals("https://sf16.tiktokcdn.com/music.mp3", p.audioUrl)
        assertNull(p.statusMessage())
    }

    @Test fun photoPost_readsImages() {
        val json = """{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"statusCode":0,"itemInfo":{"itemStruct":{"id":"7000000000000000001",
            "imagePost":{"images":[{"imageURL":{"urlList":["https://p16.tiktokcdn.com/a.jpeg"]}},{"imageURL":{"urlList":["https://p16.tiktokcdn.com/b.jpeg"]}}]}}}}}}"""
        val p = TikTokPageParser.parse(page(json))!!
        assertTrue(p.videoUrls.isEmpty())
        assertEquals(listOf("https://p16.tiktokcdn.com/a.jpeg", "https://p16.tiktokcdn.com/b.jpeg"), p.imageUrls)
    }

    @Test fun unavailable_statusCodesGiveReadableReason() {
        val json = """{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"statusCode":10204,"statusMsg":"item doesn't exist"}}}"""
        val p = TikTokPageParser.parse(page(json))!!
        assertTrue(p.videoUrls.isEmpty())
        assertTrue(p.statusMessage()!!.contains("dihapus"))
        val priv = TikTokPageParser.parse(page("""{"__DEFAULT_SCOPE__":{"webapp.video-detail":{"statusCode":10222}}}"""))!!
        assertTrue(priv.statusMessage()!!.contains("privat"))
    }

    @Test fun legacySigiState() {
        val json = """{"ItemModule":{"7111":{"id":"7111","video":{"playAddr":"https://v.tiktokcdn.com/x.mp4"}}}}"""
        val p = TikTokPageParser.parse(page(json, "SIGI_STATE"))!!
        assertEquals(listOf("https://v.tiktokcdn.com/x.mp4"), p.videoUrls)
    }

    @Test fun garbageOrMissing_returnsNull() {
        assertNull(TikTokPageParser.parse("<html>captcha</html>"))
        assertNull(TikTokPageParser.parse(page("{not json")))
        assertNull(TikTokPageParser.parse(page("""{"__DEFAULT_SCOPE__":{}}""")))
    }
}
