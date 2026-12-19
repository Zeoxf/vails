package com.vails.core.viewer

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/** Viewer MVP: daftar media lokal (gambar/video/audio) dari MediaStore; ketuk untuk membuka. */
class ViewerScreen : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var generation = 0

    private lateinit var status: TextView
    private lateinit var grant: Button
    private lateinit var spinner: Spinner
    private lateinit var adapter: ArrayAdapter<String>
    private var items: List<MediaItem> = emptyList()

    private val filters: List<Pair<String, MediaKind?>> =
        listOf("Semua" to null) + MediaKind.values().map { it.label to it }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Viewer"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@ViewerScreen, 16)
            setPadding(p, p, p, p)
        }
        root.addView(Ui.title(this, "Viewer"))

        spinner = Spinner(this).apply {
            this.adapter = themedAdapter(android.R.layout.simple_spinner_dropdown_item, filters.map { it.first })
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = reload()
                override fun onNothingSelected(p: AdapterView<*>?) = Unit
            }
        }
        root.addView(spinner)

        status = Ui.body(this, "")
        root.addView(status)
        grant = Ui.button(this, "Izinkan akses media") {
            requestPermissions(MediaPermissions.required(), REQ_MEDIA)
        }
        root.addView(grant)

        adapter = themedAdapter(android.R.layout.simple_list_item_1, mutableListOf())
        val list = ListView(this).apply {
            this.adapter = this@ViewerScreen.adapter
            setOnItemClickListener { _, _, pos, _ -> items.getOrNull(pos)?.let { open(it) } }
        }
        root.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        ThemeManager.bind(this, root) { adapter.notifyDataSetChanged() }

        // Dibuka dari modul lain lewat ModuleRouter dengan satu berkas: tampilkan langsung.
        if (savedInstanceState == null) intent?.data?.let { openUri(it) }
    }

    /** Adapter sederhana yang mewarnai teks sesuai tema aktif (daftar/spinner dibuat oleh adapter, bukan layout). */
    private fun themedAdapter(layout: Int, data: List<String>): ArrayAdapter<String> =
        object : ArrayAdapter<String>(this, layout, data.toMutableList()) {
            private fun themed(v: View): View {
                (v as? TextView)?.apply {
                    val t = ThemeManager.current
                    setTextColor(t.colors.onBackground)
                    setTypeface(t.typeface(com.vails.core.theme.ThemeApplier.Slot.BODY))
                }
                return v
            }

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                themed(super.getView(position, convertView, parent))

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                themed(super.getDropDownView(position, convertView, parent))
        }

    override fun onResume() {
        super.onResume()
        reload()
    }

    override fun onDestroy() {
        generation++
        worker.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MEDIA) reload()
    }

    private fun reload() {
        if (!MediaPermissions.hasAccess(this)) {
            items = emptyList()
            adapter.clear()
            status.text = "Izin akses media diperlukan untuk menampilkan daftar."
            grant.visibility = View.VISIBLE
            return
        }
        grant.visibility = View.GONE
        status.text = "Memuat…"
        val filter = filters.getOrNull(spinner.selectedItemPosition)?.second
        val gen = ++generation
        worker.execute {
            val result = try {
                Result.success(MediaRepository.query(this, filter))
            } catch (e: Exception) {
                Result.failure(e)
            }
            runOnUiThread {
                if (isDestroyed || gen != generation) return@runOnUiThread // hasil basi
                result.onSuccess { show(it) }.onFailure {
                    items = emptyList()
                    adapter.clear()
                    status.text = "Gagal memuat media: ${it.message}"
                }
            }
        }
    }

    private fun show(list: List<MediaItem>) {
        items = list
        adapter.clear()
        adapter.addAll(list.map { "${it.name}\n${it.kind.label} • ${MediaRepository.formatSize(it.sizeBytes)}" })
        adapter.notifyDataSetChanged()
        status.text = if (list.isEmpty()) "Tidak ada media ditemukan." else
            "${list.size} item" + if (list.size >= MediaRepository.MAX_ITEMS) " (dibatasi ${MediaRepository.MAX_ITEMS})" else ""
    }

    private fun open(item: MediaItem) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(item.uri, item.mime ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka ${item.kind.label.lowercase()} ini", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openUri(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, contentResolver.getType(uri) ?: "*/*")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Tidak ada aplikasi untuk membuka berkas ini", Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val REQ_MEDIA = 2001
    }
}
