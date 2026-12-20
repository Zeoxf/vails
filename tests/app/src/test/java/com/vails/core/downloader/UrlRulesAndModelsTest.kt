package com.vails.core.downloader

import org.junit.Assert.*
import org.junit.Test

class UrlRulesAndModelsTest {

    @Test fun validate() {
        assertNull(UrlRules.validate("https://example.com/a.zip"))
        assertNotNull(UrlRules.validate("http://example.com/a.zip"))
        assertNotNull(UrlRules.validate("https://user:pw@example.com/a"))
        assertNotNull(UrlRules.validate("https://example.com/a b"))
        assertNotNull(UrlRules.validate(""))
    }

    @Test fun normalizeAndNames() {
        assertEquals("https://example.com/Path?Q=1", UrlRules.normalize("https://EXAMPLE.com:443/Path?Q=1"))
        assertEquals("zip", UrlRules.extensionOf("https://example.com/a/b.ZIP?x=1"))
        assertEquals("a_b.mp4", UrlRules.sanitizeName("../a b.mp4"))
        assertNull(UrlRules.sanitizeName(null))
    }

    @Test fun summary_countsResolvingAsRunning() {
        fun e(id: String, s: DownloadStatus) = DownloadEntry(id, "https://example.com/$id.zip", "$id.zip", null, s, 1L)
        val s = DownloadSummary.of(listOf(e("a", DownloadStatus.RESOLVING), e("b", DownloadStatus.RUNNING), e("c", DownloadStatus.QUEUED)))
        assertEquals(2, s.running)
        assertEquals(1, s.queued)
        assertEquals(DownloaderUiState.RUNNING, s.state)
        assertTrue(DownloadStatus.RESOLVING.isLive)
    }

    @Test fun unknownStatusIsCanceled() {
        assertEquals(DownloadStatus.CANCELED, DownloadStatus.fromName("???"))
        assertEquals(DownloadStatus.RESOLVING, DownloadStatus.fromName("RESOLVING"))
    }
}
