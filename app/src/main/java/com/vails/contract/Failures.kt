package com.vails.contract

import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException

/** Jalur lapor kegagalan yang tertangkap. Diisi core (CrashJournal); contract/ & features/ tidak perlu tahu isinya. */
object Failures {
    @Volatile
    var sink: ((module: String, operation: String, error: Throwable) -> Unit)? = null

    fun report(module: String, operation: String, error: Throwable) {
        try { sink?.invoke(module, operation, error) } catch (ignored: Throwable) { /* pelapor tidak boleh menambah kegagalan */ }
    }

    /** Yang boleh ditangkap di batas modul. Error VM lain (mis. InternalError) dibiarkan mematikan proses. */
    fun recoverable(t: Throwable) = t is Exception || t is LinkageError || t is OutOfMemoryError || t is StackOverflowError
}

/** Executor satu thread: pekerjaan gagal dilaporkan, bukan mematikan proses; setelah shutdown diabaikan. */
class GuardedExecutor(
    private val module: String,
    private val delegate: ExecutorService = Executors.newSingleThreadExecutor(),
) {
    fun execute(task: () -> Unit) {
        try {
            delegate.execute {
                try {
                    task()
                } catch (t: Throwable) {
                    if (!Failures.recoverable(t)) throw t
                    Failures.report(module, "background", t)
                }
            }
        } catch (e: RejectedExecutionException) {
            // layar sedang ditutup
        }
    }

    val isShutdown get() = delegate.isShutdown
    fun shutdown() = delegate.shutdown()
    fun shutdownNow() { delegate.shutdownNow() }
}
