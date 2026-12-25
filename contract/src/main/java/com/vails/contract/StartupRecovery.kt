package com.vails.contract

import org.json.JSONObject
import java.io.File

/**
 * Status sesi persisten untuk memutus crash-loop. Tidak menyentuh data pengguna.
 *  - crash fatal: dicatat uncaught handler ([recordCrash]) atau dilaporkan sistem ([Exit.FATAL]);
 *  - mati di tengah operasi bertanda ([begin]/[end]) saat penyebab tak diketahui: dianggap crash operasi itu;
 *  - modul gagal [ISOLATE_AFTER] kali dalam [WINDOW_MS] diisolasi; [retry], versi baru, atau waktu melepasnya.
 */
class StartupRecovery(
    private val file: File,
    private val version: String,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    /** BENIGN = dihentikan pengguna/sistem, bukan kesalahan aplikasi. UNKNOWN = Android < 11. */
    enum class Exit { FATAL, BENIGN, UNKNOWN }

    data class Report(
        val crashed: Boolean = false,
        /** Sesi terputus saat tampil (bisa crash, force stop, atau reboot). */
        val interrupted: Boolean = false,
        val module: String? = null,
        val safeMode: Boolean = false,
    )

    var report = Report()
        private set
    private val retried = HashSet<String>()
    private var state = load()

    @Synchronized
    fun onProcessStart(exit: Exit, exitAt: Long = 0L): Report {
        if (state.optString("version") != version) {
            // Versi baru melepas karantina; pilihan "nonaktif" pengguna dan hitungan kegagalan tetap.
            val old = state
            state = JSONObject().put("version", version)
            listOf("disabled", "counts").forEach { key -> old.optJSONObject(key)?.let { state.put(key, it) } }
        }
        val pending = if (state.has("pending")) state.optString("pending") else null
        val op = state.optString("opModule").ifEmpty { null }
        val screen = state.optString("screen").ifEmpty { null }
        val foreground = state.optBoolean("foreground")
        val freshExit = exit == Exit.FATAL && exitAt > state.optLong("exitAt")

        val crashed: Boolean
        val module: String?
        when {
            pending != null -> { crashed = true; module = pending.ifEmpty { null } }
            freshExit -> { crashed = true; module = op ?: screen.takeIf { foreground } }
            exit == Exit.UNKNOWN && op != null -> { crashed = true; module = op }
            else -> { crashed = false; module = null }
        }
        if (crashed) {
            state.put("streak", state.optInt("streak") + 1)
            module?.let(::addFailure)
        }
        if (exitAt > 0) state.put("exitAt", exitAt)
        state.remove("pending")
        state.remove("opModule")
        state.remove("screen")
        state.put("foreground", false)
        save()
        report = Report(crashed, foreground, module, state.optInt("streak") >= SAFE_MODE_AFTER)
        return report
    }

    @Synchronized
    fun isIsolated(module: String): Boolean = module !in retried && recent(module) >= ISOLATE_AFTER

    /** Modul tidak boleh dijalankan sampai pengguna memintanya. */
    @Synchronized
    fun isBlocked(module: String): Boolean = isDisabled(module) || quarantineReason(module) != null ||
        isIsolated(module) || (report.safeMode && module !in retried)

    /** Karantina persisten: bertahan lewat restart sampai [retry] atau versi baru. */
    @Synchronized
    fun quarantine(module: String, reason: String) {
        retried.remove(module)
        child("quarantine").put(module, reason.take(200))
        save()
    }

    @Synchronized
    fun quarantineReason(module: String): String? =
        state.optJSONObject("quarantine")?.optString(module)?.ifEmpty { null }

    @Synchronized
    fun disable(module: String) {
        retried.remove(module)
        child("disabled").put(module, true)
        save()
    }

    @Synchronized
    fun isDisabled(module: String): Boolean = state.optJSONObject("disabled")?.optBoolean(module) == true

    @Synchronized
    fun hasRecentFailure(module: String): Boolean = recent(module) > 0

    @Synchronized
    fun failureCount(module: String): Int = state.optJSONObject("counts")?.optInt(module) ?: 0

    /** Hanya untuk modul yang sudah pulih; modul yang masih ditahan diabaikan. */
    @Synchronized
    fun clearResolved(module: String): Boolean {
        if (isBlocked(module)) return false
        state.optJSONObject("counts")?.remove(module)
        state.optJSONObject("failures")?.remove(module)
        save()
        return true
    }

    private fun child(key: String): JSONObject = state.optJSONObject(key) ?: JSONObject().also { state.put(key, it) }

    /** Jangan pulihkan otomatis layar yang baru saja membuat crash. */
    @Synchronized
    fun blocksRestore(module: String): Boolean = isBlocked(module) || (module !in retried && report.module == module)

    /** Tandai operasi berisiko (sinkron). Kembalikan penanda sebelumnya untuk [end]. */
    @Synchronized
    fun begin(module: String): String {
        val previous = state.optString("opModule")
        state.put("opModule", module)
        save()
        return previous
    }

    @Synchronized
    fun end(previous: String) {
        state.put("opModule", previous)
        save()
    }

    @Synchronized
    fun foreground(screen: String?) {
        state.put("foreground", true).put("screen", screen ?: "")
        save()
    }

    @Synchronized
    fun background() {
        state.put("foreground", false)
        save()
    }

    /** Dari uncaught handler. Dihitung sekali pada start berikutnya. */
    @Synchronized
    fun recordCrash(module: String?) {
        state.put("pending", module ?: state.optString("opModule").ifEmpty { state.optString("screen") })
        save()
    }

    /** Kegagalan yang tertangkap di batas modul. */
    @Synchronized
    fun recordFailure(module: String) {
        retried.remove(module)
        addFailure(module)
        save()
    }

    @Synchronized
    fun retry(module: String) {
        retried.add(module)
        state.optJSONObject("failures")?.remove(module)
        state.optJSONObject("quarantine")?.remove(module)
        state.optJSONObject("disabled")?.remove(module)
        save()
    }

    /** Aplikasi bertahan cukup lama: hitungan crash beruntun kembali nol. Riwayat per modul tetap. */
    @Synchronized
    fun markStable() {
        state.put("streak", 0)
        save()
    }

    private fun times(module: String): List<Long> {
        val a = state.optJSONObject("failures")?.optJSONArray(module) ?: return emptyList()
        return (0 until a.length()).map { a.optLong(it) }.filter { clock() - it < WINDOW_MS }
    }

    private fun recent(module: String) = times(module).size

    private fun addFailure(module: String) {
        child("counts").put(module, failureCount(module) + 1)
        val all = state.optJSONObject("failures") ?: JSONObject().also { state.put("failures", it) }
        all.put(module, org.json.JSONArray((times(module) + clock()).takeLast(5)))
    }

    private fun load(): JSONObject = try {
        SafeJsonFile.load(file, { JSONObject() }, {}) { SafeJsonFile.Parsed(JSONObject(it)) }.value
    } catch (t: Throwable) {
        JSONObject()
    }

    private fun save() {
        try {
            SafeJsonFile.writeAtomic(file, state.toString())
        } catch (t: Exception) {
            // penyimpanan penuh: status tetap berlaku di memori
        }
    }

    companion object {
        const val ISOLATE_AFTER = 2
        const val SAFE_MODE_AFTER = 3
        const val WINDOW_MS = 24 * 3_600_000L

        private val PACKAGES = listOf(
            "com.vails.features.editor." to "editor",
            "com.vails.features.converter." to "converter",
            "com.vails.features.art." to "art",
            "com.vails.core.viewer." to "viewer",
            "com.vails.core.album." to "viewer",
            "com.vails.core.notes." to "viewer",
            "com.vails.core.downloader." to "downloader",
            "com.vails.core.theme." to "theme",
        )

        fun moduleForClass(name: String): String? = PACKAGES.firstOrNull { name.startsWith(it.first) }?.second

        /** Modul dari stack trace, mulai dari penyebab terdalam. */
        fun moduleForStack(error: Throwable): String? {
            val chain = generateSequence(error) { it.cause }.take(8).toList()
            return chain.asReversed().firstNotNullOfOrNull { t -> t.stackTrace.firstNotNullOfOrNull { moduleForClass(it.className) } }
        }
    }
}
