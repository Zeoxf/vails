package com.vails.core.downloader

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.Toast
import com.vails.core.ui.Ui
import java.io.File
import java.net.URI

/** Downloader MVP: mencatat antrean (metadata + status) secara lokal. Unduhan nyata menyusul. */
class DownloaderScreen : Activity() {

    private lateinit var store: DownloadStore
    private lateinit var urlInput: EditText
    private lateinit var shaInput: EditText
    private lateinit var listView: ListView
    private lateinit var adapter: ArrayAdapter<String>
    private var entries: List<DownloadEntry> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Downloader"
        store = DownloadStore(File(filesDir, "downloads_queue.json"))

        val root = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            val p = Ui.dp(this@DownloaderScreen, 16)
            setPadding(p, p, p, p)
        }
        root.addView(Ui.title(this, "Downloader"))
        root.addView(Ui.body(this, "MVP: URL dicatat ke antrean lokal. Pengunduhan sebenarnya belum aktif."))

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
        root.addView(Ui.button(this, "Antrekan") { onAdd() })

        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf())
        listView = ListView(this).apply {
            adapter = this@DownloaderScreen.adapter
            setOnItemClickListener { _, _, pos, _ -> entries.getOrNull(pos)?.let { showActions(it) } }
        }
        root.addView(listView, android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        render()
    }

    private fun onAdd() {
        when (val r = store.add(urlInput.text.toString(), shaInput.text.toString())) {
            is DownloadStore.AddResult.Added -> {
                urlInput.text.clear()
                shaInput.text.clear()
                toast("Ditambahkan: ${r.entry.fileName}")
            }
            is DownloadStore.AddResult.Duplicate -> toast("URL ini sudah ada di antrean")
            is DownloadStore.AddResult.Invalid -> toast(r.reason)
            DownloadStore.AddResult.Full -> toast("Antrean penuh (maks ${DownloadStore.MAX_ENTRIES})")
        }
        render()
    }

    private fun showActions(e: DownloadEntry) {
        val toggle = if (e.status == DownloadStatus.QUEUED) "Batalkan" else "Antrekan ulang"
        AlertDialog.Builder(this)
            .setTitle(e.fileName)
            .setItems(arrayOf(toggle, "Hapus")) { _, which ->
                when (which) {
                    0 -> store.setStatus(
                        e.id,
                        if (e.status == DownloadStatus.QUEUED) DownloadStatus.CANCELED else DownloadStatus.QUEUED,
                    )
                    1 -> store.remove(e.id)
                }
                render()
            }
            .show()
    }

    private fun render() {
        entries = store.list().sortedByDescending { it.createdAt }
        adapter.clear()
        adapter.addAll(entries.map { e ->
            val host = try { URI(e.url).host.orEmpty() } catch (ex: Exception) { "" }
            "${e.fileName}\n${e.status.label} • $host" + if (e.sha256 != null) " • sha256 ✓" else ""
        })
        adapter.notifyDataSetChanged()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}
