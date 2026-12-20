package com.vails.core.downloader.engine

import com.vails.core.downloader.*
import com.vails.core.downloader.exec.PartFile
import com.vails.core.downloader.provider.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** URL ditemukan tetapi unduhan gagal (mis. CDN 403) → provider berikutnya tetap dicoba. */
class ProviderStrategyFallthroughTest {

    private class Fake(
        override val id: String,
        val resolveResult: ResolveResult,
        val outcome: FetchOutcome,
    ) : DownloadProvider {
        override val label = id
        var downloads = 0
        override fun availability(): Availability = Availability.Ready
        override fun cannotHandleReason(url: String, options: ProviderOptions): String? = null
        override fun resolve(url: String, options: ProviderOptions, token: CancelToken) = resolveResult
        override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome { downloads++; return outcome }
    }

    private fun entry() = DownloadEntry("id1", "https://vt.tiktok.com/ZS1/", "x", null, DownloadStatus.QUEUED, 0L)

    val extras = ArrayList<String>()

    private fun run(vararg providers: DownloadProvider): Pair<FetchOutcome, List<String>> {
        val reg = ProviderRegistry(providers.toList()) { ProviderSettings() }
        val strategy = ProviderStrategy(reg) { ProviderSettings() }
        val part = PartFile(File.createTempFile("vails", ".part").also { it.deleteOnExit() })
        val traces = ArrayList<String>()
        val ctx = FetchContext(part, CancelToken(), ProgressSink { _, _ -> }, {}, {}, { log, _ -> log?.let { traces += it } }, {}, { extras += it })
        return strategy.fetch(entry(), ctx) to traces
    }

    @Test fun downloadFails_nextProviderSucceeds() {
        val a = Fake("a", ResolveResult.Resolved("https://cdn/a.mp4"), FetchOutcome.Fatal("Server menolak: HTTP 403"))
        val b = Fake("b", ResolveResult.Resolved("https://cdn/b.mp4"), FetchOutcome.Fetched())
        val (out, traces) = run(a, b)
        assertTrue(out is FetchOutcome.Fetched)
        assertEquals(1, a.downloads); assertEquals(1, b.downloads)
        assertTrue(traces.last().contains("Unduh ✓"))
    }

    @Test fun allFail_fatalMessageMentionsEachProvider() {
        val a = Fake("a", ResolveResult.Resolved("https://cdn/a.mp4"), FetchOutcome.Fatal("HTTP 403"))
        val b = Fake("b", ResolveResult.Unsupported("tidak didukung"), FetchOutcome.Fetched())
        val (out, _) = run(a, b)
        assertTrue(out is FetchOutcome.Fatal)
        val msg = (out as FetchOutcome.Fatal).message
        assertTrue(msg.contains("HTTP 403") && msg.contains("tidak didukung"))
    }

    @Test fun networkRetry_isKeptForScheduler_whenNothingElseWorks() {
        val a = Fake("a", ResolveResult.Resolved("https://cdn/a.mp4"), FetchOutcome.Retry("Waktu habis"))
        val b = Fake("b", ResolveResult.Unsupported("x"), FetchOutcome.Fetched())
        assertTrue(run(a, b).first is FetchOutcome.Retry)
    }

    @Test fun singleCandidate_outcomePassesThroughUnchanged() {
        val a = Fake("a", ResolveResult.Resolved("https://cdn/a.mp4"), FetchOutcome.Fatal("HTTP 404"))
        val out = run(a).first
        assertEquals("HTTP 404", (out as FetchOutcome.Fatal).message)
    }

    @Test fun slideshow_extraPhotosEnqueuedOnlyAfterMainFileSucceeds() {
        val ok = Fake("a", ResolveResult.Resolved("https://p/1.jpeg", extraUrls = listOf("https://p/2.jpeg", "https://p/3.jpeg")), FetchOutcome.Fetched())
        run(ok)
        assertEquals(listOf("https://p/2.jpeg", "https://p/3.jpeg"), extras)
        extras.clear()
        val bad = Fake("a", ResolveResult.Resolved("https://p/1.jpeg", extraUrls = listOf("https://p/2.jpeg")), FetchOutcome.Fatal("403"))
        run(bad)
        assertTrue(extras.isEmpty())
    }
}
