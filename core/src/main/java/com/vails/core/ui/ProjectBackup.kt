package com.vails.core.ui

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Cadangan proyek Editor dan Art. Berkas media asli di penyimpanan HP tidak ikut. */
object ProjectBackup {
    private val PREFS = listOf("editor_projects", "editor_create", "studio")
    private val FILE = Regex("""(art|subtitles)/[A-Za-z0-9_.-]+|editor_\d+\.json|[A-Za-z0-9_]+\.(jpg|png)""")
    private const val MAX_BYTES = 300L * 1024 * 1024

    fun isAllowed(name: String) = FILE.matches(name) && !name.split('/').any { it == ".." || it == "." }

    fun export(c: Context, out: OutputStream) {
        ZipOutputStream(out).use { zip ->
            val root = c.filesDir
            val files = root.listFiles().orEmpty().filter { it.isFile } +
                listOf("art", "subtitles").flatMap { File(root, it).listFiles().orEmpty().filter { f -> f.isFile } }
            for (f in files) {
                val name = f.relativeTo(root).invariantSeparatorsPath
                if (!isAllowed(name)) continue
                zip.putNextEntry(ZipEntry("files/$name"))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
            for (name in PREFS) {
                zip.putNextEntry(ZipEntry("prefs/$name.json"))
                zip.write(encode(c.getSharedPreferences(name, Context.MODE_PRIVATE)).toByteArray())
                zip.closeEntry()
            }
        }
    }

    /**
     * Semua isi diekstrak ke folder sementara dulu; bila rusak, tidak ada yang berubah.
     * Hanya untuk Vails yang belum punya proyek Editor, dan berkas yang sudah ada tidak ditimpa.
     */
    fun restore(c: Context, input: InputStream) {
        require(c.getSharedPreferences("editor_projects", Context.MODE_PRIVATE).all.isEmpty()) {
            "Sudah ada proyek Editor di aplikasi ini"
        }
        val temp = File(c.cacheDir, "restore-${System.nanoTime()}")
        try {
            var total = 0L
            ZipInputStream(input).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    val ok = (name.startsWith("files/") && isAllowed(name.removePrefix("files/"))) ||
                        PREFS.any { name == "prefs/$it.json" }
                    require(!e.isDirectory && ok) { "Bukan cadangan proyek Vails" }
                    val target = File(temp, name)
                    target.parentFile!!.mkdirs()
                    target.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_BYTES) { "Cadangan terlalu besar" }
                            out.write(buf, 0, n)
                        }
                    }
                }
            }
            val prefs = PREFS.mapNotNull { name ->
                val f = File(temp, "prefs/$name.json")
                if (!f.isFile) null else decode(c.getSharedPreferences(name, Context.MODE_PRIVATE), f.readText())
            }
            require(prefs.isNotEmpty()) { "Bukan cadangan proyek Vails" }
            val files = File(temp, "files")
            files.walkTopDown().filter { it.isFile }.forEach {
                val target = File(c.filesDir, it.relativeTo(files).path)
                if (!target.exists()) it.copyTo(target)
            }
            prefs.forEach { it.commit() }
        } finally {
            temp.deleteRecursively()
        }
    }

    private fun encode(p: SharedPreferences): String {
        val out = JSONObject()
        for ((key, value) in p.all) {
            val pair = when (value) {
                is Boolean -> JSONArray().put("b").put(value)
                is Int -> JSONArray().put("i").put(value)
                is Long -> JSONArray().put("l").put(value)
                is Float -> JSONArray().put("f").put(value.toDouble())
                is String -> JSONArray().put("s").put(value)
                is Set<*> -> JSONArray().put("S").put(JSONArray(value.toList()))
                else -> continue
            }
            out.put(key, pair)
        }
        return out.toString()
    }

    private fun decode(p: SharedPreferences, text: String): SharedPreferences.Editor {
        val o = JSONObject(text)
        val edit = p.edit()
        for (key in o.keys()) {
            val v = o.getJSONArray(key)
            when (v.getString(0)) {
                "b" -> edit.putBoolean(key, v.getBoolean(1))
                "i" -> edit.putInt(key, v.getInt(1))
                "l" -> edit.putLong(key, v.getLong(1))
                "f" -> edit.putFloat(key, v.getDouble(1).toFloat())
                "s" -> edit.putString(key, v.getString(1))
                "S" -> v.getJSONArray(1).let { a -> edit.putStringSet(key, (0 until a.length()).map { a.getString(it) }.toSet()) }
            }
        }
        return edit
    }
}
