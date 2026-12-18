package com.vails.core.downloader

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Placeholder Downloader (queue, retry, format picker menyusul). */
class DownloaderScreen : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Downloader"
        val pad = (24 * resources.displayMetrics.density).toInt()
        setContentView(TextView(this).apply {
            text = "Downloader (placeholder)\nAntrean, retry, dan format picker akan hadir di tahap berikutnya."
            textSize = 16f
            setPadding(pad, pad, pad, pad)
        })
    }
}
