package com.vails.core.viewer

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

/** Placeholder Viewer (foto, musik, video, album/tag menyusul). */
class ViewerScreen : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Viewer"
        val pad = (24 * resources.displayMetrics.density).toInt()
        setContentView(TextView(this).apply {
            text = "Viewer (placeholder)\nFoto, musik, video, album/tag akan hadir di tahap berikutnya."
            textSize = 16f
            setPadding(pad, pad, pad, pad)
        })
    }
}
