package com.vails.core.downloader.exec

/** Pembatas kecepatan bersama (Kotlin murni). [reserve] mengembalikan lama tunggu dalam ms. */
object SpeedCap {
    @Volatile var bytesPerSec = 0L
    private var nextFree = 0L

    @Synchronized
    fun reserve(bytes: Int, now: Long = System.nanoTime() / 1_000_000): Long {
        val limit = bytesPerSec
        if (limit <= 0) return 0
        nextFree = maxOf(nextFree, now) + bytes * 1000L / limit
        return nextFree - now
    }
}
