package com.vails

import com.vails.contract.CrashJournal
import com.vails.contract.EditorTier
import com.vails.contract.Failures
import com.vails.contract.GuardedExecutor
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.StartupRecovery
import com.vails.contract.StartupRecovery.Exit
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.engine.AddResult
import com.vails.core.downloader.engine.JsonQueueStore
import com.vails.core.library.FrameBookmark
import com.vails.core.library.JsonBookmarkStore
import com.vails.core.library.TrashStore
import com.vails.core.theme.ThemeRegistry
import com.vails.features.editor.EditState
import com.vails.features.editor.EditorProject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RecoveryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_000_000L

    @After fun reset() { Failures.sink = null }

    private fun session(version: String = "1.4.26") = StartupRecovery(File(tmp.root, "session.json"), version) { now }

    private fun quarantined(f: File) = f.parentFile!!.listFiles()!!.filter { it.name.startsWith(f.name + ".corrupt-") }

    // ---- jurnal ----

    @Test fun journalIsBoundedSanitizedAndSurvivesRestart() {
        val f = File(tmp.root, "j.json")
        val journal = CrashJournal(f, "1.4.26") { now }
        repeat(15) {
            journal.record(IllegalStateException("n=$it token=abc123secret content://media/x/$it https://h.example/p"), "editor", "open", true)
        }
        val all = CrashJournal(f, "1.4.26").entries()
        assertEquals(CrashJournal.MAX_ENTRIES, all.size)
        assertTrue(all.last().stack.contains("n=14"))
        assertFalse(all.last().stack.contains("abc123secret"))
        assertFalse(all.last().stack.contains("media/x"))
        assertFalse(all.last().stack.contains("h.example"))
        assertTrue(f.length() < 100_000)
    }

    @Test fun journalNeverThrows() {
        val dir = tmp.newFolder("isDirectory")
        assertFalse(CrashJournal(dir, "x").record(RuntimeException(), "app", "-", true))
    }

    @Test fun corruptJournalAndSessionAreQuarantined() {
        val j = File(tmp.root, "j.json").apply { writeText("{rusak") }
        assertTrue(CrashJournal(j, "x").entries().isEmpty())
        assertEquals("{rusak", quarantined(j).single().readText())
        val s = File(tmp.root, "session.json").apply { writeText("{rusak") }
        assertFalse(session().onProcessStart(Exit.BENIGN).crashed)
        assertEquals("{rusak", quarantined(s).single().readText())
    }

    // ---- startup & isolasi ----

    @Test fun deathDuringMarkedOperationIsDetectedAfterRecreation() {
        session().apply { onProcessStart(Exit.UNKNOWN); foreground(null); begin("editor") }
        val next = session()
        val report = next.onProcessStart(Exit.UNKNOWN)
        assertTrue(report.crashed)
        assertEquals("editor", report.module)
        assertTrue(next.blocksRestore("editor"))
        assertFalse(next.isIsolated("editor"))
    }

    @Test fun forceStopOrCleanExitIsNotCountedAsCrash() {
        session().apply { onProcessStart(Exit.BENIGN); foreground("editor") }
        val report = session().onProcessStart(Exit.BENIGN, 5)
        assertTrue(report.interrupted)
        assertFalse(report.crashed)
        session().apply { onProcessStart(Exit.BENIGN); foreground("editor"); background() }
        assertFalse(session().onProcessStart(Exit.UNKNOWN).interrupted)
    }

    @Test fun nativeCrashReportedBySystemIsCountedOnce() {
        session().apply { onProcessStart(Exit.BENIGN); foreground("converter") }
        assertEquals("converter", session().onProcessStart(Exit.FATAL, 50).module)
        assertFalse(session().onProcessStart(Exit.FATAL, 50).crashed)
    }

    @Test fun repeatedCrashIsolatesOneModuleUntilRetryOrExpiry() {
        repeat(2) { session().apply { onProcessStart(Exit.BENIGN); recordCrash("editor") } }
        val s = session()
        s.onProcessStart(Exit.BENIGN)
        assertTrue(s.isIsolated("editor"))
        assertFalse(s.isBlocked("viewer"))
        s.retry("editor")
        assertFalse(s.isBlocked("editor"))
        assertFalse(s.blocksRestore("editor"))

        repeat(2) { s.recordFailure("converter") }
        assertTrue(s.isIsolated("converter"))
        now += StartupRecovery.WINDOW_MS + 1
        assertFalse(s.isIsolated("converter"))
    }

    @Test fun crashStreakEntersSafeModeAndStableRunClearsIt() {
        repeat(3) { session().apply { onProcessStart(Exit.BENIGN); recordCrash(null) } }
        val s = session()
        assertTrue(s.onProcessStart(Exit.BENIGN).safeMode)
        assertTrue(s.isBlocked("downloader"))
        s.markStable()
        assertFalse(session().onProcessStart(Exit.BENIGN).safeMode)
    }

    @Test fun newVersionReleasesIsolation() {
        session().apply { onProcessStart(Exit.BENIGN); recordFailure("editor"); recordFailure("editor") }
        val s = session("1.4.27")
        s.onProcessStart(Exit.BENIGN)
        assertFalse(s.isIsolated("editor"))
    }

    @Test fun moduleComesFromDeepestCause() {
        val cause = RuntimeException().apply { stackTrace = arrayOf(StackTraceElement("com.vails.features.editor.PhotoRenderer", "render", null, 1)) }
        val outer = RuntimeException(cause).apply { stackTrace = arrayOf(StackTraceElement("com.vails.core.MainActivity", "onResume", null, 1)) }
        assertEquals("editor", StartupRecovery.moduleForStack(outer))
        assertNull(StartupRecovery.moduleForClass("com.vails.core.MainActivity"))
    }

    // ---- kegagalan subsistem ----

    @Test fun codecFailureInBackgroundIsReportedAndExecutorSurvives() {
        val seen = ArrayList<String>()
        Failures.sink = { module, _, e -> synchronized(seen) { seen.add("$module:${e.javaClass.simpleName}") } }
        val done = CountDownLatch(1)
        val worker = GuardedExecutor("converter", Executors.newSingleThreadExecutor())
        worker.execute { throw IllegalStateException("codec") }
        worker.execute { throw UnsatisfiedLinkError("libffmpegkit.so") }
        worker.execute { done.countDown() }
        assertTrue(done.await(5, TimeUnit.SECONDS))
        worker.shutdown()
        worker.execute { throw AssertionError("tidak boleh jalan") }
        assertEquals(listOf("converter:IllegalStateException", "converter:UnsatisfiedLinkError"), seen)
    }

    @Test fun themeAssetFailureFallsBackToBuiltInDefault() {
        val registry = ThemeRegistry({ File(tmp.root, "themes") }, { throw IOException("assets") }, { throw IOException("asset") })
        assertEquals(registry.default().spec.id, registry.scan().single().spec.id)
    }

    @Test fun queueWriteFailureIsNotFatalAndKeepsOriginal() {
        val f = File(tmp.root, "q.json")
        JsonQueueStore(f).add(DownloadDraft("https://a.example.com/a.zip"))
        val original = f.readText()
        File(tmp.root, "q.json.tmp").mkdir() // tulis atomik pasti gagal
        var errors = 0
        val store = JsonQueueStore(f, onSaveError = { errors++ })
        val id = store.list().single().id
        store.update(id) { it.copy(status = DownloadStatus.RUNNING) }
        assertEquals(1, store.recoverInterrupted())
        assertEquals(2, errors)
        assertEquals(original, f.readText())
    }

    @Test fun interruptedDownloadIsPausedAfterCrashNotReplayed() {
        val f = File(tmp.root, "q.json")
        val first = JsonQueueStore(f)
        val id = (first.add(DownloadDraft("https://a.example.com/a.zip")) as AddResult.Added).entry.id
        first.update(id) { it.copy(status = DownloadStatus.RUNNING) }
        JsonQueueStore(f).recoverInterrupted(pause = true)
        assertEquals(DownloadStatus.PAUSED, JsonQueueStore(f).get(id)!!.status)
    }

    @Test fun partialQueueIsMarkedDegraded() {
        val f = File(tmp.root, "q.json").apply { writeText("""[{"id":"abcdefgh","url":"https://a.example.com/a"},{"bad":1}]""") }
        val store = JsonQueueStore(f)
        assertEquals(1, store.list().size)
        assertTrue(store.degraded) // engine tidak membersihkan .part
    }

    @Test fun repeatedEnqueueIsRejected() {
        val store = JsonQueueStore(File(tmp.root, "q.json"))
        store.add(DownloadDraft("https://a.example.com/a.zip"))
        assertTrue(store.add(DownloadDraft("https://a.example.com/a.zip")) is AddResult.Duplicate)
    }

    // ---- integritas data ----

    @Test fun corruptBookmarksAreNotOverwritten() {
        val body = """{"bookmarks":[{"id":"a","assetId":"x","positionMs":1},{"id":""}]}"""
        val f = File(tmp.root, "bookmarks.json").apply { writeText(body) }
        JsonBookmarkStore(f).add(FrameBookmark("b", "x", 2))
        assertEquals(listOf("a", "b"), JsonBookmarkStore(f).forAsset("x").map { it.id })
        assertEquals(body, quarantined(f).single().readText())
    }

    @Test fun corruptTrashIsQuarantinedBeforeNewWrite() {
        val f = File(tmp.root, "trash.json").apply { writeText("[\"a\",") }
        TrashStore(f).add("b")
        assertEquals(listOf("b"), TrashStore(f).all())
        assertEquals("[\"a\",", quarantined(f).single().readText())
    }

    @Test fun registryKeepsValidEntriesAndQuarantinesOriginal() {
        val body = """{"good":3,"bad":"abc"}"""
        val f = File(tmp.root, "installed_packages.json").apply { writeText(body) }
        assertEquals(3L, JsonInstalledRegistry(f).get("good"))
        assertEquals(body, quarantined(f).single().readText())
        assertEquals(1, JsonInstalledRegistry(f).count())
    }

    @Test fun savingOverCorruptEditorProjectKeepsTheOldFile() {
        val f = File(tmp.root, "project.json").apply { writeText("{rusak") }
        EditorProject("", EditorTier.SIMPLE, EditState()).save(f)
        EditorProject.decode(f.readText())
        assertEquals("{rusak", quarantined(f).single().readText())
    }

    // ---- karantina (1.4.27) ----

    @Test fun quarantineSurvivesRestartAndTimeAndIsPerModule() {
        session().apply { onProcessStart(Exit.BENIGN); recordFailure("downloader"); quarantine("downloader", "buat panel") }
        now += StartupRecovery.WINDOW_MS * 2
        val next = session()
        next.onProcessStart(Exit.BENIGN)
        assertTrue(next.isBlocked("downloader"))
        assertFalse(next.isBlocked("viewer"))
    }

    @Test fun retryReleasesAndFailedRetryQuarantinesAgain() {
        val s = session()
        s.onProcessStart(Exit.BENIGN)
        s.quarantine("editor", "x")
        s.retry("editor")
        assertFalse(s.isBlocked("editor"))
        s.recordFailure("editor")
        s.quarantine("editor", "x")
        assertTrue(s.isBlocked("editor"))
    }

    @Test fun newVersionReleasesQuarantineButKeepsDisabled() {
        session().apply { onProcessStart(Exit.BENIGN); quarantine("downloader", "x"); disable("art") }
        val next = session("1.4.27-next")
        next.onProcessStart(Exit.BENIGN)
        assertFalse(next.isBlocked("downloader"))
        assertTrue(next.isBlocked("art"))
        assertFalse(next.clearResolved("art"))
    }

    @Test fun clearingJournalOnlyRemovesThatModule() {
        val j = CrashJournal(File(tmp.root, "j.json"), "x") { now }
        j.record(RuntimeException("a"), "editor", "open", false)
        j.record(RuntimeException("b"), "viewer", "open", false)
        assertTrue(j.clear("editor"))
        assertEquals("viewer", j.entries().single().module)
    }

    /** Penjaga regresi NPE 1.4.26: properti yang dipakai render() harus ada sebelum init. */
    @Test fun downloaderPanelDeclaresLeavingBeforeInit() {
        val path = "../../core/src/main/java/com/vails/core/downloader/ui/DownloaderPanel.kt"
        val source = listOf(File(path), File("app/$path")).first { it.exists() }.readText()
        val declared = source.indexOf("val leaving =")
        assertTrue(declared >= 0 && declared < source.indexOf("    init {"))
    }

    @Test fun noisyModuleDoesNotEvictAnotherModulesReports() {
        val j = CrashJournal(File(tmp.root, "j.json"), "x") { now }
        j.record(RuntimeException("v"), "viewer", "open", false)
        repeat(CrashJournal.MAX_ENTRIES * 2) { j.record(RuntimeException("d$it"), "downloader", "open", false) }
        val all = j.entries()
        assertEquals(1, all.count { it.module == "viewer" })
        assertEquals(CrashJournal.MAX_ENTRIES, all.count { it.module == "downloader" })
        assertTrue(all.last().stack.contains("d${CrashJournal.MAX_ENTRIES * 2 - 1}"))
    }

    @Test fun quarantiningOneModuleLeavesEveryOtherUsable() {
        val modules = listOf("downloader", "viewer", "converter", "editor", "art", "theme", "library")
        modules.forEachIndexed { i, broken ->
            val s = StartupRecovery(File(tmp.root, "m$i.json"), "1.4.28") { now }
            s.onProcessStart(Exit.BENIGN)
            s.recordFailure(broken)
            s.quarantine(broken, "open")
            modules.forEach { assertEquals("$broken -> $it", it == broken, s.isBlocked(it)) }
        }
    }

    @Test fun corruptRegistryStillStartsAndCanQuarantine() {
        val f = File(tmp.root, "session.json").apply { writeText("{rusak") }
        val s = session()
        s.onProcessStart(Exit.BENIGN)
        assertFalse(s.isBlocked("downloader"))
        s.quarantine("downloader", "x")
        assertTrue(session().isBlocked("downloader"))
        assertEquals(1, quarantined(f).size)
    }

    @Test fun disabledModuleStaysDisabledUntilRetried() {
        session().apply { onProcessStart(Exit.BENIGN); disable("viewer") }
        val next = session()
        next.onProcessStart(Exit.BENIGN)
        assertTrue(next.isBlocked("viewer"))
        next.retry("viewer")
        assertFalse(next.isBlocked("viewer"))
    }
}
