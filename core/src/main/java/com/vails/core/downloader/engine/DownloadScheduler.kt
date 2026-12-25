package com.vails.core.downloader.engine

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadDraft
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.ProgressSink
import com.vails.core.downloader.exec.DownloadFinalizer
import com.vails.core.downloader.exec.FinalizeResult
import com.vails.core.downloader.exec.PartStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Penjadwal antrean. Tanggung jawab: batas concurrency, urutan FIFO, retry dengan backoff eksponensial,
 * jeda/lanjut/batal, dan alur status:
 *
 *   QUEUED -> (RESOLVING ->) RUNNING -> VERIFYING -> DONE   (RESOLVING hanya diset strategi Provider)
 *                 |  \-> PAUSED <-> QUEUED
 *                 \----> QUEUED (retry, nextRetryAt) ... -> FAILED
 *
 * Tidak mengenal UI maupun Android. Pendengar dipanggil di thread pekerja.
 */
class DownloadScheduler(
    private val store: QueueStore,
    private val strategies: StrategyRegistry,
    private val finalizer: DownloadFinalizer,
    private val parts: PartStore,
    private val config: Config = Config(),
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val pool: ScheduledExecutorService = defaultPool(config.maxConcurrent + 1),
    private val parallel: () -> Int = { config.maxConcurrent },
    private val networkAllowed: () -> Boolean = { true },
) {
    /** Item dipin diambil lebih dulu saat ada slot kosong. */
    @Volatile
    var isPinned: (String) -> Boolean = { false }

    /** Gerbang memulai pekerjaan baru; tidak menjeda yang sedang jalan. */
    @Volatile
    var canStart: () -> Boolean = { true }

    /** Periksa ulang antrean (mis. saat jendela jadwal terbuka). */
    fun wake() = pump()

    data class Config(
        val maxConcurrent: Int = 2,
        /** Jumlah kegagalan berturut-turut tanpa kemajuan sebelum FAILED. */
        val maxAttempts: Int = 5,
        val baseBackoffMs: Long = 2_000L,
        val maxBackoffMs: Long = 60_000L,
    ) {
        init {
            require(maxConcurrent >= 1) { "maxConcurrent >= 1" }
            require(maxAttempts >= 1) { "maxAttempts >= 1" }
        }
    }

    /** Dipanggil saat sebuah item mencapai DONE atau FAILED (bukan CANCELED). */
    fun interface FinishListener {
        fun onFinished(entry: DownloadEntry)
    }

    private class Job(val token: CancelToken) {
        @Volatile var removeAfter = false
    }

    private val lock = Any()
    private val running = HashMap<String, Job>()
    private var wake: ScheduledFuture<*>? = null
    private var closed = false
    private val finishListeners = CopyOnWriteArrayList<FinishListener>()

    // ------------------------------------------------------------------ API

    /** Panggil sekali saat start: pulihkan RUNNING/VERIFYING yang terputus lalu mulai memproses antrean. */
    fun start(pauseInterrupted: Boolean = false) {
        store.recoverInterrupted(pauseInterrupted)
        pump()
    }

    /** Jaringan atau pengaturan berubah. Di jaringan yang tidak diizinkan, unduhan berjalan dijeda. */
    fun networkChanged() {
        if (networkAllowed()) pump()
        else synchronized(lock) { running.keys.toList() }.forEach { pause(it) }
    }

    fun enqueue(draft: DownloadDraft): AddResult {
        val r = store.add(draft)
        if (r is AddResult.Added) pump()
        return r
    }

    fun pause(id: String) {
        val job = synchronized(lock) { running[id] }
        if (job != null) {
            job.token.cancel(CancelToken.Reason.PAUSE)
            return
        }
        store.update(id) { if (it.status == DownloadStatus.QUEUED) it.copy(status = DownloadStatus.PAUSED, nextRetryAt = 0L, updatedAt = clock()) else it }
    }

    /** Jeda semua unduhan; antrean dulu agar slot kosong tidak langsung terisi. Lanjutkan secara manual. */
    fun pauseAll() {
        store.list().filter { it.status == DownloadStatus.QUEUED }.forEach { pause(it.id) }
        synchronized(lock) { running.keys.toList() }.forEach { pause(it) }
    }

    /** Lanjutkan item PAUSED, atau ulangi item FAILED/CANCELED dari awal hitungan percobaan. */
    fun resume(id: String) {
        store.update(id) { e ->
            when (e.status) {
                DownloadStatus.PAUSED -> e.copy(status = DownloadStatus.QUEUED, nextRetryAt = 0L, error = null, updatedAt = clock())
                DownloadStatus.FAILED, DownloadStatus.CANCELED ->
                    e.copy(status = DownloadStatus.QUEUED, attempts = 0, nextRetryAt = 0L, error = null, updatedAt = clock())
                else -> e
            }
        }
        pump()
    }

    fun cancel(id: String) {
        val job = synchronized(lock) { running[id] }
        if (job != null) {
            job.token.cancel(CancelToken.Reason.CANCEL)
            return
        }
        val e = store.get(id) ?: return
        if (e.status == DownloadStatus.QUEUED || e.status == DownloadStatus.PAUSED || e.status == DownloadStatus.FAILED) {
            discard(e)
            store.update(id) { it.copy(status = DownloadStatus.CANCELED, bytesDone = 0L, bytesTotal = -1L, externalId = null, nextRetryAt = 0L, error = null, updatedAt = clock()) }
        }
    }

    /** Hapus item dari antrean (membatalkannya dulu bila sedang berjalan). Berkas hasil yang sudah tersimpan tidak disentuh. */
    fun remove(id: String) {
        val job = synchronized(lock) { running[id] }
        if (job != null) {
            job.removeAfter = true
            job.token.cancel(CancelToken.Reason.CANCEL)
            return
        }
        val e = store.get(id) ?: return
        if (e.status != DownloadStatus.DONE) discard(e)
        store.remove(id)
    }

    fun clearFinished(): Int {
        val removed = store.removeFinished()
        removed.filter { it.status != DownloadStatus.DONE }.forEach { discard(it) }
        return removed.size
    }

    fun addFinishListener(l: FinishListener): () -> Unit {
        finishListeners += l
        return { finishListeners -= l }
    }

    fun shutdown() {
        synchronized(lock) {
            closed = true
            wake?.cancel(false)
            running.values.forEach { it.token.cancel(CancelToken.Reason.SHUTDOWN) }
        }
        pool.shutdown()
    }

    // ------------------------------------------------------------------ penjadwalan

    private fun pump() {
        synchronized(lock) {
            if (closed) return
            while (networkAllowed() && canStart() && running.size < parallel().coerceAtMost(config.maxConcurrent)) {
                val now = clock()
                val next = store.list()
                    .filter { it.status == DownloadStatus.QUEUED && it.nextRetryAt <= now }
                    .minWithOrNull(compareByDescending<DownloadEntry> { isPinned(it.id) }.thenBy { it.createdAt }) ?: break
                store.update(next.id) { it.copy(status = DownloadStatus.RUNNING, updatedAt = now) } ?: break
                val job = Job(CancelToken())
                running[next.id] = job
                try {
                    pool.execute { runJob(next.id, job) }
                } catch (e: java.util.concurrent.RejectedExecutionException) {
                    running.remove(next.id)
                    break
                }
            }
            scheduleWake()
        }
    }

    /** Jadwalkan satu bangun-ulang untuk item QUEUED yang sedang menunggu backoff. */
    private fun scheduleWake() {
        wake?.cancel(false)
        wake = null
        val now = clock()
        val soonest = store.list()
            .filter { it.status == DownloadStatus.QUEUED && it.nextRetryAt > now }
            .minOfOrNull { it.nextRetryAt } ?: return
        try {
            wake = pool.schedule({ pump() }, (soonest - now).coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.RejectedExecutionException) {
            // sedang shutdown
        }
    }

    // ------------------------------------------------------------------ eksekusi satu item

    private fun runJob(id: String, job: Job) {
        try {
            var entry = store.get(id) ?: return
            val strategy = strategies.resolve(entry)
            if (entry.strategy != strategy.id) {
                entry = store.update(id) { it.copy(strategy = strategy.id) } ?: return
            }
            val part = parts.partFor(id)
            val startBytes = part.length()
            val progress = ProgressSink { done, total ->
                store.update(id, persist = false) { it.copy(bytesDone = done, bytesTotal = total, updatedAt = clock()) }
            }
            val ctx = FetchContext(
                part = part,
                token = job.token,
                progress = progress,
                setExternalId = { ext -> store.update(id) { it.copy(externalId = ext) } },
                setProvider = { pid -> store.update(id) { it.copy(provider = pid) } },
                setTrace = { log, resolved -> store.update(id) { it.copy(log = log, resolvedUrl = resolved ?: it.resolvedUrl) } },
                enqueueExtra = { urls ->
                    val parent = store.get(id)
                    urls.take(MAX_EXTRA).forEach { u ->
                        runCatching {
                            val child = (store.add(DownloadDraft(u, target = DownloadTarget.MEDIA)) as? AddResult.Added)?.entry
                            // Item carousel mewarisi metadata postingan induk (judul/caption/penulis).
                            if (child != null && parent != null && (parent.title != null || parent.caption != null || parent.author != null)) {
                                store.update(child.id) { it.copy(title = parent.title, caption = parent.caption, author = parent.author) }
                            }
                        }
                    }
                    pump()
                },
                setMeta = { t, c, a -> store.update(id) { it.copy(title = t ?: it.title, caption = c ?: it.caption, author = a ?: it.author) } },
                setPhase = { phase ->
                    if (phase == DownloadStatus.RUNNING || phase == DownloadStatus.RESOLVING) {
                        store.update(id) {
                            if (it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.RESOLVING) it.copy(status = phase, updatedAt = clock()) else it
                        }
                    }
                },
            )
            when (val out = strategy.fetch(entry, ctx)) {
                is FetchOutcome.Fetched -> onFetched(id, out.file, strategy, job)
                is FetchOutcome.Retry -> onRetry(id, out, strategy, progressed = part.length() > startBytes)
                is FetchOutcome.Fatal -> fail(id, out.message, strategy, keepPart = false)
                FetchOutcome.Interrupted -> onInterrupted(id, job, strategy)
            }
        } catch (e: Throwable) {
            try {
                val strategy = store.get(id)?.let { strategies.resolve(it) }
                fail(id, "Kesalahan tak terduga: ${e.javaClass.simpleName}: ${e.message}", strategy, keepPart = false)
            } catch (inner: Throwable) {
                // tidak ada yang bisa dilakukan lagi
            }
        } finally {
            synchronized(lock) { running.remove(id) }
            pump()
        }
    }

    private fun onFetched(id: String, fetched: FetchedFile, strategy: DownloadStrategy, job: Job) {
        if (job.token.reason == CancelToken.Reason.CANCEL) {
            onInterrupted(id, job, strategy)
            return
        }
        val entry = store.update(id) { it.copy(status = DownloadStatus.VERIFYING, updatedAt = clock()) } ?: return
        val part = parts.partFor(id)
        when (val r = finalizer.finalize(entry, fetched, part.file)) {
            is FinalizeResult.Ok -> {
                part.delete()
                val c = r.commit
                val done = store.update(id) {
                    it.copy(
                        status = DownloadStatus.DONE,
                        error = r.note,
                        outputName = c?.displayName,
                        outputUri = c?.uri,
                        bytesDone = c?.size ?: it.bytesDone,
                        bytesTotal = c?.size ?: it.bytesTotal,
                        attempts = 0,
                        nextRetryAt = 0L,
                        externalId = null,
                        updatedAt = clock(),
                    )
                }
                done?.let { notifyFinished(it) }
            }
            is FinalizeResult.Rejected -> fail(id, r.reason, strategy, keepPart = false)
            is FinalizeResult.CommitFailed -> onRetry(id, FetchOutcome.Retry(r.reason), strategy, progressed = false)
        }
    }

    private fun onRetry(id: String, retry: FetchOutcome.Retry, strategy: DownloadStrategy, progressed: Boolean) {
        val entry = store.get(id) ?: return
        // Kemajuan nyata (byte bertambah) mengatur ulang hitungan: unduhan besar di jaringan labil tetap bisa selesai.
        val attempts = if (progressed) 1 else entry.attempts + 1
        if (attempts >= config.maxAttempts) {
            fail(id, "Gagal setelah $attempts percobaan: ${retry.message}", strategy, keepPart = true)
            return
        }
        val delay = retry.retryAfterMs ?: backoff(attempts)
        store.update(id) {
            it.copy(
                status = DownloadStatus.QUEUED,
                attempts = attempts,
                nextRetryAt = clock() + delay,
                error = "Coba lagi ($attempts/${config.maxAttempts - 1}): ${retry.message}",
                updatedAt = clock(),
            )
        }
    }

    private fun onInterrupted(id: String, job: Job, strategy: DownloadStrategy) {
        when (job.token.reason) {
            CancelToken.Reason.PAUSE ->
                store.update(id) { it.copy(status = DownloadStatus.PAUSED, nextRetryAt = 0L, updatedAt = clock()) }
            CancelToken.Reason.CANCEL -> {
                val e = store.get(id)
                if (e != null) strategy.discard(e)
                parts.partFor(id).delete()
                if (job.removeAfter) {
                    store.remove(id)
                } else {
                    store.update(id) {
                        it.copy(status = DownloadStatus.CANCELED, bytesDone = 0L, bytesTotal = -1L, externalId = null, nextRetryAt = 0L, error = null, updatedAt = clock())
                    }
                }
            }
            else -> store.update(id) { it.copy(status = DownloadStatus.QUEUED, nextRetryAt = 0L, updatedAt = clock()) }
        }
    }

    private fun fail(id: String, message: String, strategy: DownloadStrategy?, keepPart: Boolean) {
        val e = store.get(id)
        if (!keepPart) {
            if (e != null) strategy?.discard(e)
            parts.partFor(id).delete()
        }
        val failed = store.update(id) {
            it.copy(
                status = DownloadStatus.FAILED,
                error = message,
                nextRetryAt = 0L,
                externalId = if (keepPart) it.externalId else null,
                bytesDone = if (keepPart) it.bytesDone else 0L,
                bytesTotal = if (keepPart) it.bytesTotal else -1L,
                updatedAt = clock(),
            )
        }
        failed?.let { notifyFinished(it) }
    }

    private fun discard(e: DownloadEntry) {
        strategies.byId(e.strategy)?.let { runCatching { it.discard(e) } }
        runCatching { parts.partFor(e.id).delete() }
    }

    private fun backoff(attempt: Int): Long {
        val shift = (attempt - 1).coerceIn(0, 20)
        return (config.baseBackoffMs shl shift).coerceAtMost(config.maxBackoffMs)
    }

    private fun notifyFinished(entry: DownloadEntry) {
        for (l in finishListeners) {
            try {
                l.onFinished(entry)
            } catch (e: Exception) {
                // pendengar rusak tidak boleh menghentikan antrean
            }
        }
    }

    private companion object {
        const val MAX_EXTRA = 30
        private val threadId = AtomicInteger(0)

        fun defaultPool(size: Int): ScheduledExecutorService = Executors.newScheduledThreadPool(size) { r ->
            Thread(r, "vails-dl-${threadId.incrementAndGet()}").apply { isDaemon = true }
        }
    }
}
