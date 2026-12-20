package com.vails.core.downloader

import org.junit.Assert.*
import org.junit.Test

class UrlClassifierTest {

    @Test fun extractUrl_fromChatText() {
        assertEquals("https://vt.tiktok.com/ZS123/", UrlClassifier.extractUrl("lihat ini https://vt.tiktok.com/ZS123/ 🔥"))
        assertEquals("https://vt.tiktok.com/ZS123", UrlClassifier.extractUrl("vt.tiktok.com/ZS123"))
        assertEquals("https://example.com/a.zip", UrlClassifier.extractUrl("http://example.com/a.zip"))
        assertNull(UrlClassifier.extractUrl("tidak ada tautan"))
    }

    @Test fun clean_removesTrackingButKeepsFunctionalParams() {
        assertEquals(
            "https://www.tiktok.com/@u/video/7123456789012345678",
            UrlClassifier.clean("https://www.tiktok.com/@u/video/7123456789012345678?_r=1&_t=abc&is_copy_url=1"),
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc123XYZ_9",
            UrlClassifier.clean("https://www.youtube.com/watch?v=abc123XYZ_9&si=zzz&utm_source=x"),
        )
    }

    @Test fun classify_kinds() {
        assertTrue(UrlClassifier.classify("https://www.tiktok.com/@u/video/7123456789012345678") is UrlKind.TikTok)
        assertTrue(UrlClassifier.classify("https://vt.tiktok.com/ZS123/") is UrlKind.TikTok)
        assertEquals(UrlKind.DirectOrGitHub(true), UrlClassifier.classify("https://github.com/o/r/releases/latest"))
        assertEquals(UrlKind.DirectOrGitHub(false), UrlClassifier.classify("https://example.com/files/a.zip"))
        assertEquals(UrlKind.SocialConfigurable("Instagram"), UrlClassifier.classify("https://www.instagram.com/reel/xyz/"))
        assertEquals(UrlKind.SocialConfigurable("Pinterest"), UrlClassifier.classify("https://id.pinterest.com/pin/1234567890123/"))
        assertTrue(UrlClassifier.classify("http://example.com/a") is UrlKind.Unsupported)
    }

    @Test fun shortlinkDetection() {
        assertTrue(UrlClassifier.isTikTokShortlink("https://vt.tiktok.com/ZS123/"))
        assertTrue(UrlClassifier.isTikTokShortlink("https://vm.tiktok.com/ZS123/"))
        assertTrue(UrlClassifier.isTikTokShortlink("https://www.tiktok.com/t/ZT123/"))
        assertFalse(UrlClassifier.isTikTokShortlink("https://www.tiktok.com/@u/video/7123456789012345678"))
    }

    @Test fun tiktokVideoId() {
        assertEquals("7123456789012345678", UrlClassifier.tiktokVideoId("https://www.tiktok.com/@u/video/7123456789012345678"))
        assertEquals("7123456789012345678", UrlClassifier.tiktokVideoId("https://www.tiktok.com/@u/photo/7123456789012345678"))
        assertNull(UrlClassifier.tiktokVideoId("https://vt.tiktok.com/ZS123/"))
    }

    @Test fun canonicalize_youtube() {
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=30", UrlClassifier.canonicalize("https://youtu.be/dQw4w9WgXcQ?t=30"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", UrlClassifier.canonicalize("https://www.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", UrlClassifier.canonicalize("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("https://example.com/x", UrlClassifier.canonicalize("https://example.com/x"))
    }

    @Test fun prepare_expandsShortlink() {
        val r = UrlClassifier.prepare("https://vt.tiktok.com/ZS1/") { "https://www.tiktok.com/@a/video/7123456789012345678?_r=1" }
        assertTrue(r.wasShortlink)
        assertEquals("https://www.tiktok.com/@a/video/7123456789012345678", r.url)
        assertTrue(r.kind is UrlKind.TikTok)
    }

    @Test fun prepare_expandFailureKeepsShortlink() {
        val r = UrlClassifier.prepare("https://vt.tiktok.com/ZS1/") { null }
        assertTrue(r.wasShortlink)
        assertEquals("https://vt.tiktok.com/ZS1/", r.url)
    }
}
