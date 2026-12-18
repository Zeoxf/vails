package com.vails.core.downloader

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.vails.core.provider.VailsFiles
import com.vails.core.security.ChecksumMismatchException
import com.vails.core.security.Sha256
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

enum class DownloadState { QUEUED, RUNNING, DONE, FAILED, CANCELED }

/** Pilihan format. Saat ini hanya "asli"; sisanya placeholder untuk extractor di masa depan. */
enum class FormatOption(val label: String, val available: Boolean) {
    ORIGINAL("Asli (tautan langsung)", true),
    AUDIO_ONLY("Hanya audio — belum tersedia", false),
    VIDEO_BEST("Video terbaik — belum tersedia", false),
}

class DownloadTask(
    val id: String,
    val url: String,
    val fileName: String,
    val expectedSha256: String?,
) {
    @Volatile var state: DownloadState = DownloadState.QUEUED
    @Volatile var downloaded: Long = 0
    @Volatile var total: Long = -1
    @Volatile var attempt: Int = 0
    @Volatile var error: String? = null
    @Volatile var resultFile: File? = null
    @Volatile var canceled: Boolean = false
    @Volatile internal var lastNotifyMs: Long = 0
}

class DownloadQueue private constructor(private val appContext: Context) {

    interface Listener {
        fun onChanged(task: DownloadTask)
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val taskList = CopyOnWriteArrayList<DownloadTask>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    val tasks: List<DownloadTask> get() = taskList.toList()

    fun addListener(l: Listener) {
        listeners.addIfAbsent(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    /** @throws IllegalArgumentException bila URL/hash tidak valid. */
    fun enqueue(url: String, fileName: String? = null, sha256: String? = null): DownloadTask {
        val clean = url.trim()
        require(clean.startsWith("https://")) { "Hanya URL https:// yang didukung" }
        require(sha256 == null || Sha256.isValidHex(sha256)) { "SHA-256 harus 64 karakter hex" }
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            url = clean,
            fileName = FileNames.sanitize(fileName ?: FileNames.fromUrl(clean)),
            expectedSha256 = sha256?.trim(),
        )
        taskList.add(task)
        notifyChanged(task, force = true)
        executor.execute { run(task) }
        return task
    }

    fun cancel(task: DownloadTask) {
        task.canceled = true
    }

    fun retry(task: DownloadTask) {
        if (task.state != DownloadState.FAILED && task.state != DownloadState.CANCELED) return
        task.canceled = false
        task.state = DownloadState.QUEUED
        task.downloaded = 0
        task.total = -1
        task.attempt = 0
        task.error = null
        notifyChanged(task, force = true)
        executor.execute { run(task) }
    }

    private fun run(task: DownloadTask) {
        val part = File(appContext.cacheDir, "${task.id}.part")
        if (task.canceled) {
            finish(task, DownloadState.CANCELED, null, part)
            return
        }
        task.state = DownloadState.RUNNING
        var attempt = 0
        while (true) {
            attempt++
            task.attempt = attempt
            task.error = null
            task.downloaded = 0
            notifyChanged(task, force = true)
            try {
                HttpFetcher.download(
                    task.url, part,
                    onProgress = { done, total ->
                        task.downloaded = done
                        task.total = total
                        notifyChanged(task, force = false)
                    },
                    isCanceled = { task.canceled },
                )
                task.expectedSha256?.let {
                    if (!Sha256.verify(part, it)) throw ChecksumMismatchException("SHA-256 tidak cocok")
                }
                val dest = FileNames.uniqueFile(VailsFiles.downloadsDir(appContext), task.fileName)
                if (!part.renameTo(dest)) {
                    part.copyTo(dest, overwrite = true)
                    part.delete()
                }
                task.resultFile = dest
                finish(task, DownloadState.DONE, null, part)
                return
            } catch (e: DownloadCanceledException) {
                finish(task, DownloadState.CANCELED, null, part)
                return
            } catch (e: ChecksumMismatchException) {
                // Tidak di-retry: berkas rusak / tidak sesuai.
                finish(task, DownloadState.FAILED, e.message, part)
                return
            } catch (e: Exception) {
                if (attempt >= MAX_ATTEMPTS) {
                    finish(task, DownloadState.FAILED, e.message ?: e.javaClass.simpleName, part)
                    return
                }
                task.error = "${e.message ?: e.javaClass.simpleName} — mencoba lagi…"
                notifyChanged(task, force = true)
                try {
                    Thread.sleep(BASE_BACKOFF_MS shl (attempt - 1))
                } catch (ie: InterruptedException) {
                    finish(task, DownloadState.CANCELED, null, part)
                    return
                }
                if (task.canceled) {
                    finish(task, DownloadState.CANCELED, null, part)
                    return
                }
            }
        }
    }

    private fun finish(task: DownloadTask, state: DownloadState, error: String?, part: File) {
        if (part.exists()) part.delete()
        task.error = error
        task.state = state
        notifyChanged(task, force = true)
    }

    private fun notifyChanged(task: DownloadTask, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - task.lastNotifyMs < 250) return
        task.lastNotifyMs = now
        main.post { listeners.forEach { it.onChanged(task) } }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        private const val BASE_BACKOFF_MS = 1000L

        @Volatile private var instance: DownloadQueue? = null

        fun get(context: Context): DownloadQueue =
            instance ?: synchronized(this) {
                instance ?: DownloadQueue(context.applicationContext).also { instance = it }
            }
    }
}
