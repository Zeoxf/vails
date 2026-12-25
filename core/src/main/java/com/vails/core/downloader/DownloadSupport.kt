package com.vails.core.downloader

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object DownloadLimits {
    /** Batas ukuran satu unduhan (byte). */
    const val MAX_BYTES = 4L * 1024 * 1024 * 1024
}

/** Penerima laporan kemajuan. total = -1 bila tidak diketahui. */
fun interface ProgressSink {
    fun report(done: Long, total: Long)
}

/**
 * Token pembatalan kooperatif (jeda / batal / mati). Strategi & transport memeriksa [isCancelled]
 * di sela pekerjaan dan tidur lewat [sleep] supaya jeda terasa instan.
 */
class CancelToken {
    enum class Reason { PAUSE, CANCEL, SHUTDOWN }

    private val latch = CountDownLatch(1)

    @Volatile
    var reason: Reason? = null
        private set

    val isCancelled: Boolean get() = reason != null

    @Synchronized
    fun cancel(r: Reason) {
        if (reason == null) {
            reason = r
            latch.countDown()
        }
    }

    /** Tidur sampai [ms] habis atau token dibatalkan. true bila dibatalkan. */
    fun sleep(ms: Long): Boolean = latch.await(ms, TimeUnit.MILLISECONDS)
}
