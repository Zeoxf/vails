package com.vails.core.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import org.json.JSONArray
import org.json.JSONObject

/** Ekspor dan impor pengaturan. Kunci API dan data provider sengaja tidak ikut. */
class BackupActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val restore = intent.getBooleanExtra(EXTRA_RESTORE, false)
        val projects = intent.getBooleanExtra(EXTRA_PROJECTS, false)
        val pick = Intent(if (restore) Intent.ACTION_OPEN_DOCUMENT else Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(if (restore) "*/*" else if (projects) "application/zip" else "application/json")
        if (!restore) pick.putExtra(Intent.EXTRA_TITLE, if (projects) "vails-proyek.zip" else "vails-pengaturan.json")
        try {
            startActivityForResult(pick, if (restore) 2 else 1)
        } catch (e: Exception) {
            done("Pemilih berkas tidak tersedia")
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return finish()
        if (intent.getBooleanExtra(EXTRA_PROJECTS, false)) return projects(uri, requestCode == 1)
        try {
            if (requestCode == 1) {
                contentResolver.openOutputStream(uri, "wt")!!.use { it.write(export().toByteArray()) }
                done("Pengaturan dicadangkan")
            } else {
                val text = contentResolver.openInputStream(uri)!!.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var n = 0
                    while (n < buf.size) {
                        val r = input.read(buf, n, buf.size - n)
                        if (r < 0) break
                        n += r
                    }
                    require(n < buf.size) { "terlalu besar" }
                    String(buf, 0, n)
                }
                import(JSONObject(text))
                done("Pengaturan dipulihkan. Buka ulang Vails")
            }
        } catch (e: Exception) {
            done("Gagal: berkas tidak bisa diproses")
        }
    }

    private fun projects(uri: android.net.Uri, saving: Boolean) {
        val app = applicationContext
        Thread {
            val message = try {
                if (saving) {
                    app.contentResolver.openOutputStream(uri, "wt")!!.use { ProjectBackup.export(app, it) }
                    "Proyek dicadangkan"
                } else {
                    app.contentResolver.openInputStream(uri)!!.use { ProjectBackup.restore(app, it) }
                    "Proyek dipulihkan. Buka ulang Vails"
                }
            } catch (e: IllegalArgumentException) {
                "Gagal: ${e.message}"
            } catch (e: Exception) {
                "Gagal memproses cadangan"
            }
            runOnUiThread { done(message) }
        }.start()
    }

    private fun done(message: String) {
        android.widget.Toast.makeText(applicationContext, message, android.widget.Toast.LENGTH_LONG).show()
        finish()
    }

    private fun export(): String {
        val root = JSONObject()
        for (name in NAMES) {
            val out = JSONObject()
            for ((key, value) in getSharedPreferences(name, Context.MODE_PRIVATE).all) {
                val type = when (value) {
                    is Boolean -> "b"
                    is Int -> "i"
                    is Long -> "l"
                    is Float -> "f"
                    is String -> "s"
                    else -> continue
                }
                out.put(key, JSONArray().put(type).put(value.toString()))
            }
            root.put(name, out)
        }
        return root.toString(2)
    }

    /** Semua nilai dibaca dulu; bila satu rusak, tidak ada yang ditulis. */
    private fun import(root: JSONObject) {
        val edits = NAMES.filter { root.has(it) }.map { name ->
            val edit = getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            val values = root.getJSONObject(name)
            for (key in values.keys()) {
                val pair = values.getJSONArray(key)
                val v = pair.getString(1)
                when (pair.getString(0)) {
                    "b" -> edit.putBoolean(key, v.toBoolean())
                    "i" -> edit.putInt(key, v.toInt())
                    "l" -> edit.putLong(key, v.toLong())
                    "f" -> edit.putFloat(key, v.toFloat())
                    else -> edit.putString(key, v)
                }
            }
            edit
        }
        require(edits.isNotEmpty())
        edits.forEach { it.apply() }
    }

    companion object {
        const val EXTRA_RESTORE = "restore"
        const val EXTRA_PROJECTS = "projects"
        private val NAMES = listOf("vails_ui", "vails_net", "vails_album")
    }
}
