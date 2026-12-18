package com.vails.core.downloader

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import com.vails.core.provider.VailsFiles
import com.vails.core.ui.Ui
import com.vails.core.viewer.ViewerActivity

class DownloaderActivity : Activity(), DownloadQueue.Listener {

    private lateinit var queue: DownloadQueue
    private lateinit var list: LinearLayout
    private lateinit var urlInput: EditText
    private lateinit var shaInput: EditText
    private lateinit var formatSpinner: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Downloader"
        queue = DownloadQueue.get(this)

        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Downloader"))

        urlInput = EditText(this).apply {
            hint = "https://contoh.com/berkas.mp4"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        root.addView(urlInput)

        shaInput = EditText(this).apply {
            hint = "SHA-256 (opsional, 64 hex)"
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine()
        }
        root.addView(shaInput)

        formatSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@DownloaderActivity,
                android.R.layout.simple_spinner_dropdown_item,
                FormatOption.values().map { it.label },
            )
        }
        root.addView(formatSpinner)

        root.addView(Ui.button(this, "Tambah ke antrean") { onAdd() })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        queue.addListener(this)
        render()
    }

    override fun onStop() {
        queue.removeListener(this)
        super.onStop()
    }

    override fun onChanged(task: DownloadTask) = render()

    private fun onAdd() {
        val option = FormatOption.values()[formatSpinner.selectedItemPosition]
        if (!option.available) {
            Toast.makeText(this, "Format ini belum tersedia", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            queue.enqueue(urlInput.text.toString(), null, shaInput.text.toString().trim().ifEmpty { null })
            urlInput.text.clear()
        } catch (e: IllegalArgumentException) {
            Toast.makeText(this, e.message ?: "Input tidak valid", Toast.LENGTH_LONG).show()
        }
    }

    private fun render() {
        list.removeAllViews()
        for (task in queue.tasks.asReversed()) {
            val pct = if (task.total > 0) " ${task.downloaded * 100 / task.total}%" else ""
            val status = buildString {
                append(task.fileName).append('\n')
                append(task.state.name).append(pct)
                if (task.state == DownloadState.RUNNING) append("  (percobaan ${task.attempt}/${DownloadQueue.MAX_ATTEMPTS})")
                task.error?.let { append('\n').append(it) }
            }
            list.addView(Ui.body(this, status))

            val row = Ui.row(this)
            when (task.state) {
                DownloadState.QUEUED, DownloadState.RUNNING ->
                    row.addView(Ui.button(this, "Batal") { queue.cancel(task) })
                DownloadState.FAILED, DownloadState.CANCELED ->
                    row.addView(Ui.button(this, "Ulangi") { queue.retry(task) })
                DownloadState.DONE ->
                    row.addView(Ui.button(this, "Buka di Viewer") { openInViewer(task) })
            }
            list.addView(row)
            list.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
                setBackgroundColor(0x33000000)
            })
        }
    }

    private fun openInViewer(task: DownloadTask) {
        val file = task.resultFile ?: return
        val uri = VailsFiles.uriFor(this, file)
        startActivity(Intent(this, ViewerActivity::class.java).apply {
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }
}
