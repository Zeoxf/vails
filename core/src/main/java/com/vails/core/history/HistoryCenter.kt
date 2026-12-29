package com.vails.core.history

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.vails.core.downloader.ui.HistoryDialog
import com.vails.core.library.Library
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsToast
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Riwayat terpadu: dideteksi otomatis, dicatat, dan bisa disambungkan lagi bila berkasnya hilang. */
object HistoryCenter {
    private val scopes = listOf("Semua modul", "Downloader", "Viewer", "Converter", "Editor", "Art")

    class Item(val key: String, val module: String, val title: String, val time: Long, val path: String,
               val assetId: String, val size: Long)

    private fun log(c: Context) = File(c.filesDir, "history.json")

    private fun read(c: Context): JSONObject =
        try { JSONObject(log(c).readText()) } catch (e: Exception) { JSONObject() }

    private fun write(c: Context, o: JSONObject) {
        val tmp = File(c.filesDir, "history.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(log(c))
    }

    private fun put(o: JSONObject, i: Item) {
        o.put(i.key, JSONObject().put("m", i.module).put("t", i.title).put("at", i.time)
            .put("p", i.path).put("a", i.assetId).put("s", i.size))
    }

    /** Mencatat semua yang ada sekarang; catatan lama tetap ada walau berkasnya sudah hilang. */
    fun scan(c: Context): List<Item> {
        val o = read(c)
        for (r in Library.index.all()) {
            val a = r.asset
            val module = when {
                a.uri.contains("converted") -> "Converter"
                a.uri.contains("xport") -> "Editor"
                a.sourceUrl != null -> "Downloader"
                else -> "Viewer"
            }
            val old = o.optJSONObject("asset:${a.id}")?.optLong("at") ?: 0L
            val time = if (old > 0) old else if (a.capturedAt > 0) a.capturedAt else System.currentTimeMillis()
            put(o, Item("asset:${a.id}", module, a.title, time, "", a.id, a.sizeBytes))
        }
        val external = c.getExternalFilesDir(null)
        val folders = listOfNotNull(
            "Converter" to File(c.filesDir, "library/converted"),
            "Editor" to File(c.filesDir, "export"),
            external?.let { "Editor" to File(it, "Export") },
            "Art" to File(c.filesDir, "art"),
        )
        for ((module, dir) in folders) {
            dir.listFiles().orEmpty().filter { it.isFile }.forEach {
                put(o, Item("file:${it.path}", module, it.name, it.lastModified(), it.path, "", it.length()))
            }
        }
        write(c, o)
        return o.keys().asSequence().map { k ->
            val j = o.getJSONObject(k)
            Item(k, j.getString("m"), j.getString("t"), j.getLong("at"), j.optString("p"), j.optString("a"), j.optLong("s"))
        }.sortedByDescending { it.time }.toList()
    }

    private fun exists(c: Context, i: Item): Boolean {
        if (i.path.isNotEmpty()) return File(i.path).isFile
        val uri = Library.index.resolve(i.assetId)?.uri ?: return false
        return try {
            c.contentResolver.openInputStream(Uri.parse(uri))?.use { true } ?: false
        } catch (e: Exception) {
            false
        }
    }

    fun open(activity: Activity) {
        val labels: Array<CharSequence> = scopes.toTypedArray()
        VailsDialog.Builder(activity)
            .setTitle("Riwayat")
            .setItems(labels) { _, i -> list(activity, scopes[i]) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun list(activity: Activity, scope: String) {
        val items = scan(activity).filter { scope == scopes[0] || it.module == scope }.take(60)
        val queue = scope == scopes[0] || scope == "Downloader"
        val date = SimpleDateFormat("d MMM HH:mm", Locale("id"))
        val rows = items.map {
            val lost = if (exists(activity, it)) "" else " · HILANG"
            "${it.title}\n${it.module} · ${date.format(Date(it.time))}$lost"
        }
        val labels: Array<CharSequence> = (if (queue) listOf("Antrean unduhan (unduh ulang)") + rows else rows).toTypedArray()
        if (labels.isEmpty()) {
            VailsToast.show(activity, "Belum ada riwayat")
            return
        }
        val offset = if (queue) 1 else 0
        VailsDialog.Builder(activity)
            .setTitle(scope)
            .setItems(labels) { _, i -> if (i < offset) HistoryDialog.open(activity) else detail(activity, items[i - offset]) }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun detail(activity: Activity, item: Item) {
        if (exists(activity, item)) {
            VailsToast.show(activity, "Berkas masih ada")
            return
        }
        VailsDialog.Builder(activity)
            .setTitle(item.title)
            .setMessage("Berkas tidak ditemukan. Cari otomatis menurut nama dan ukuran, atau pilih sendiri.")
            .setPositiveButton("Cari otomatis") { _, _ -> search(activity, item) }
            .setNeutralButton("Pilih sendiri") { _, _ -> pick(activity, item) }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun pick(activity: Activity, item: Item) {
        activity.startActivity(Intent(activity, RestoreActivity::class.java).putExtra(RestoreActivity.EXTRA_KEY, item.key))
    }

    private fun search(activity: Activity, item: Item) {
        val app = activity.applicationContext
        VailsToast.show(activity, "Mencari…")
        Thread {
            val found = ArrayList<Uri>()
            listOfNotNull(app.filesDir, app.getExternalFilesDir(null)).forEach { root ->
                root.walkTopDown().filter { it.isFile && it.name == item.title && (item.size <= 0 || it.length() == item.size) }
                    .forEach { found.add(Uri.fromFile(it)) }
            }
            try {
                val table = MediaStore.Files.getContentUri("external")
                app.contentResolver.query(
                    table, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.SIZE),
                    "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(item.title), null,
                )?.use {
                    while (it.moveToNext()) {
                        if (item.size <= 0 || it.getLong(1) == item.size) found.add(Uri.withAppendedPath(table, it.getString(0)))
                    }
                }
            } catch (e: Exception) {
                // Tanpa izin media, hanya folder aplikasi yang dicari.
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                if (found.isEmpty()) {
                    VailsToast.show(activity, "Tidak ditemukan. Coba Pilih sendiri")
                } else {
                    VailsDialog.Builder(activity)
                        .setTitle("Ditemukan ${found.size}")
                        .setMessage(found.first().toString())
                        .setPositiveButton("Pakai berkas ini") { _, _ ->
                            val ok = relink(app, item.key, found.first())
                            VailsToast.show(activity, if (ok) "Dikembalikan" else "Gagal mengembalikan")
                        }
                        .setNeutralButton("Pilih sendiri") { _, _ -> pick(activity, item) }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            }
        }.start()
    }

    /** Berkas milik aplikasi disalin kembali ke tempatnya; item pustaka diarahkan ke berkas baru. */
    fun relink(c: Context, key: String, uri: Uri): Boolean = try {
        val j = read(c).getJSONObject(key)
        val path = j.optString("p")
        if (path.isNotEmpty()) {
            val target = File(path)
            if (!target.exists()) {
                target.parentFile?.mkdirs()
                val part = File("$path.part")
                c.contentResolver.openInputStream(uri)!!.use { input -> part.outputStream().use { input.copyTo(it) } }
                check(part.renameTo(target))
            }
        } else {
            val record = Library.index.record(j.getString("a"))!!
            Library.index.put(record.copy(asset = record.asset.copy(uri = uri.toString())))
        }
        true
    } catch (e: Exception) {
        false
    }
}
