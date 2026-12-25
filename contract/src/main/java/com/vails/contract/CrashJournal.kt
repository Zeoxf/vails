package com.vails.contract

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * Jurnal crash persisten: maks [MAX_ENTRIES] entri per modul, tulis atomik, disanitasi.
 * [record] tidak pernah melempar dan menolak masuk ulang (aman dipanggil dari uncaught handler).
 */
class CrashJournal(
    private val file: File,
    private val version: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    data class Entry(
        val at: Long, val version: String, val module: String, val operation: String,
        val fatal: Boolean, val stack: String,
    )

    private val busy = ThreadLocal<Boolean>()

    fun record(error: Throwable, module: String, operation: String, fatal: Boolean): Boolean {
        if (busy.get() == true) return false
        busy.set(true)
        return try {
            synchronized(this) {
                val old = entries()
                // Batas per modul: modul yang sering gagal tidak menggeser laporan modul lain.
                var excess = old.count { it.module == module } - (MAX_ENTRIES - 1)
                val all = old.filterNot { it.module == module && excess-- > 0 } +
                    Entry(clock(), version, module, sanitize(operation).take(120), fatal, sanitize(trace(error)).take(MAX_STACK))
                write(all)
                true
            }
        } catch (t: Throwable) {
            false
        } finally {
            busy.set(false)
        }
    }

    private fun write(all: List<Entry>) {
        val arr = JSONArray()
        all.forEach {
            arr.put(
                JSONObject().put("at", it.at).put("version", it.version).put("module", it.module)
                    .put("operation", it.operation).put("fatal", it.fatal).put("stack", it.stack),
            )
        }
        SafeJsonFile.writeAtomic(file, JSONObject().put("entries", arr).toString())
    }

    /** Hapus entri satu modul saja. */
    @Synchronized
    fun clear(module: String): Boolean = try {
        write(entries().filter { it.module != module })
        true
    } catch (t: Exception) {
        false
    }

    @Synchronized
    fun entries(): List<Entry> = try {
        SafeJsonFile.load(file, { emptyList<Entry>() }, {}) { text ->
            val arr = JSONObject(text).getJSONArray("entries")
            SafeJsonFile.Parsed(
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { o ->
                        Entry(
                            o.optLong("at"), o.optString("version"), o.optString("module"),
                            o.optString("operation"), o.optBoolean("fatal"), o.optString("stack"),
                        )
                    }
                },
            )
        }.value
    } catch (t: Throwable) {
        emptyList()
    }

    /** Teks laporan untuk disalin pengguna. */
    fun report(module: String? = null): String = entries().filter { module == null || it.module == module }
        .asReversed().joinToString("\n\n") {
        "Vails ${it.version} · ${it.module}/${it.operation} · ${if (it.fatal) "fatal" else "tertangkap"} · t=${it.at}\n${it.stack}"
    }.ifEmpty { "Belum ada catatan crash." }

    private fun trace(t: Throwable): String = StringWriter().also { t.printStackTrace(PrintWriter(it)) }.toString()

    companion object {
        const val MAX_ENTRIES = 10
        const val MAX_STACK = 6_000
        private val LOCAL_URI = Regex("""(?i)\b(content|file)://[^\s"'),;]+""")

        fun sanitize(text: String): String =
            LogSanitizer.sanitize(Redactor.maskUrls(LOCAL_URI.replace(text) { it.groupValues[1] + "://[disamarkan]" }))
    }
}
