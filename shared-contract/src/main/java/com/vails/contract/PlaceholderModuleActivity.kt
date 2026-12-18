package com.vails.contract

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Activity dasar untuk modul yang masih placeholder. Menampilkan permintaan
 * yang diterima agar jalur ModuleRouter -> modul bisa diuji end-to-end.
 */
abstract class PlaceholderModuleActivity : Activity() {

    protected abstract val descriptor: ModuleDescriptor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = descriptor.displayName
        val request = ModuleIntents.parse(intent)
        val pad = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            gravity = Gravity.START
        }
        root.addView(TextView(this).apply {
            text = descriptor.displayName
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "Modul ini masih placeholder. Jalur ModuleRouter sudah berfungsi."
            setPadding(0, pad / 2, 0, pad / 2)
        })
        val info = buildString {
            appendLine("moduleId : ${request.moduleId}")
            appendLine("action   : ${request.action}")
            appendLine("berkas   : ${request.inputUris.size}")
            request.inputUris.forEach { appendLine("  - $it") }
            request.params.forEach { (k, v) -> appendLine("param $k = $v") }
        }
        root.addView(TextView(this).apply {
            text = info
            typeface = android.graphics.Typeface.MONOSPACE
        })
        root.addView(Button(this).apply {
            text = "Tutup"
            setOnClickListener { finish() }
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }
}
