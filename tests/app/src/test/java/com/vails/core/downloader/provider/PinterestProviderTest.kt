package com.vails.core.downloader.provider

import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.exec.HttpTransport
import org.junit.Assert.*
import org.junit.Test

class PinterestProviderTest {
    private val p = PinterestProvider(HttpTransport())
    private val opts = ProviderOptions(DownloadTarget.MEDIA)

    @Test fun handlesOnlySinglePins() {
        assertNull(p.cannotHandleReason("https://www.pinterest.com/pin/1234567890123/", opts))
        assertNull(p.cannotHandleReason("https://id.pinterest.com/pin/1234567890123/", opts))
        assertNull(p.cannotHandleReason("https://pin.it/abc123", opts))
        assertNotNull(p.cannotHandleReason("https://www.pinterest.com/someuser/board/", opts))
        assertNotNull(p.cannotHandleReason("https://example.com/pin/1234567890123/", opts))
        assertNotNull(p.cannotHandleReason("https://www.pinterest.com/pin/1234567890123/", ProviderOptions(DownloadTarget.ARCHIVE)))
    }

    @Test fun upgradesImageToOriginals() {
        assertEquals("https://i.pinimg.com/originals/ab/cd/ef.jpg", p.upgradeToOriginal("https://i.pinimg.com/736x/ab/cd/ef.jpg"))
        assertEquals("https://i.pinimg.com/originals/ab/cd/ef.jpg", p.upgradeToOriginal("https://i.pinimg.com/236x/ab/cd/ef.jpg"))
    }

    @Test fun metaContentBothAttributeOrders() {
        assertEquals("https://a.example.com/1.jpg", p.metaContent("""<meta property="og:image" content="https://a.example.com/1.jpg">""", "og:image"))
        assertEquals("https://a.example.com/2.jpg", p.metaContent("""<meta content="https://a.example.com/2.jpg" property="og:image"/>""", "og:image"))
        assertNull(p.metaContent("<html></html>", "og:image"))
    }

    @Test fun prefers720pVideo() {
        val html = """x https://v1.pinimg.com/videos/mc/480p/aa/bb.mp4 y https://v1.pinimg.com/videos/mc/720p/aa/bb.mp4 z"""
        val v = p.findVideos(html)
        assertEquals("https://v1.pinimg.com/videos/mc/720p/aa/bb.mp4", v.first())
        assertEquals(2, v.size)
    }
}
