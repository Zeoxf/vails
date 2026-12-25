package com.vails.contract

import org.json.JSONObject
import java.io.File
import java.io.IOException

enum class BridgeHealth { NO_TERMUX, FOLDER_ERROR, NO_WORKER, ALIVE, STALE }

data class BridgeJobInfo(
    val jobId: String,
    val state: BridgeState?,      // null = status.json belum ada
    val progress: Int,
    val message: String,
    val ageMs: Long,
    val outputName: String?,
    val cancelRequested: Boolean,
)

data class BridgeReport(
    val health: BridgeHealth,
    val reason: String?,
    val heartbeatAgeMs: Long?,
    val jobs: List<BridgeJobInfo>,
)

sealed class BridgeImportResult {
    data class Ok(val file: File) : BridgeImportResult()
    data class Failed(val reason: String) : BridgeImportResult()
}

/**
 * Pengawas Termux Bridge (1.2.2 part 9). Hanya MEMBACA dan menulis berkas penanda; tidak pernah menjalankan perintah.
 *
 * Heartbeat: worker (opsional) menulis `outbox/heartbeat.json` = {"schemaVersion":1,"ts":<epoch ms>} secara berkala.
 * Tanpa berkas itu, umur status.json terbaru dipakai sebagai petunjuk kasar. Lewat [staleAfterMs] = STALE.
 * Pembatalan: app menulis `inbox/<jobId>/cancel` (kosong). Worker yang paham boleh berhenti; worker lama mengabaikannya.
 */
class BridgeWatchdog(
    private val bridge: TermuxBridge,
    private val clock: () -> Long = { System.currentTimeMillis() },
    val staleAfterMs: Long = 90_000L,
) {
    fun heartbeatAgeMs(): Long? {
        if (bridge.unavailableReason() != null) return null
        val now = clock()
        val hb = File(bridge.outbox, HEARTBEAT)
        if (hb.isFile && hb.length() in 1..MAX_HB_BYTES) {
            try {
                val ts = JSONObject(hb.readText()).optLong("ts", 0L)
                if (ts > 0L) return (now - ts).coerceAtLeast(0L)
            } catch (e: Exception) { /* jatuh ke petunjuk kasar */ }
            return (now - hb.lastModified()).coerceAtLeast(0L)
        }
        val newest = bridge.outbox.listFiles()?.asSequence()
            ?.filter { it.isDirectory }
            ?.map { File(it, "status.json") }
            ?.filter { it.isFile }
            ?.maxOfOrNull { it.lastModified() } ?: return null
        return (now - newest).coerceAtLeast(0L)
    }

    fun report(): BridgeReport {
        bridge.unavailableReason()?.let { why ->
            val h = if (why.contains("Termux", ignoreCase = true) && why.contains("terpasang")) BridgeHealth.NO_TERMUX else BridgeHealth.FOLDER_ERROR
            return BridgeReport(h, why, null, emptyList())
        }
        val now = clock()
        val ids = LinkedHashSet<String>()
        bridge.inbox.listFiles()?.filter { it.isDirectory }?.forEach { ids += it.name }
        bridge.outbox.listFiles()?.filter { it.isDirectory }?.forEach { ids += it.name }
        val jobs = ids.filter { JOB_ID.matches(it) }.take(MAX_JOBS).map { id ->
            val st = (bridge.readStatus(id) as? StatusResult.Found)?.status
            val inDir = bridge.jobDir(id)
            val created = File(inDir, "job.json").takeIf { it.isFile }?.lastModified() ?: File(bridge.outbox, id).lastModified()
            BridgeJobInfo(
                jobId = id, state = st?.state, progress = st?.progress ?: 0, message = st?.message ?: "",
                ageMs = (now - created).coerceAtLeast(0L), outputName = st?.outputFile?.name,
                cancelRequested = File(inDir, CANCEL).isFile,
            )
        }.sortedBy { it.ageMs }
        val age = heartbeatAgeMs()
        val health = when {
            age == null -> BridgeHealth.NO_WORKER
            age > staleAfterMs -> BridgeHealth.STALE
            else -> BridgeHealth.ALIVE
        }
        val reason = when (health) {
            BridgeHealth.NO_WORKER -> "Belum ada tanda hidup dari worker (heartbeat.json / status.json)"
            BridgeHealth.STALE -> "Tanda hidup terakhir ${age!! / 1000} dtk lalu — worker mungkin berhenti"
            else -> null
        }
        return BridgeReport(health, reason, age, jobs)
    }

    /** Tulis penanda batal. false = job tidak dikenal / folder tidak bisa ditulis. */
    fun requestCancel(jobId: String): Boolean {
        if (!JOB_ID.matches(jobId) || bridge.unavailableReason() != null) return false
        return try {
            val dir = bridge.jobDir(jobId)
            dir.mkdirs()
            val tmp = File(dir, "cancel.tmp")
            tmp.writeText("1")
            tmp.renameTo(File(dir, CANCEL)).also { if (!it) tmp.delete() }
        } catch (e: IOException) {
            false
        } catch (e: SecurityException) {
            false
        }
    }

    /**
     * Salin hasil job DONE ke [destDir] (nama dijaga aman & unik). Job tidak dihapus; panggil [TermuxBridge.cleanup] sesudahnya.
     */
    fun importOutput(jobId: String, destDir: File): BridgeImportResult {
        val st = when (val s = bridge.readStatus(jobId)) {
            is StatusResult.Found -> s.status
            StatusResult.Pending -> return BridgeImportResult.Failed("Job belum punya status")
            is StatusResult.Unavailable -> return BridgeImportResult.Failed(s.reason)
            is StatusResult.Invalid -> return BridgeImportResult.Failed(s.reason)
        }
        if (st.state != BridgeState.DONE) return BridgeImportResult.Failed("Job belum selesai")
        val src = st.outputFile ?: return BridgeImportResult.Failed("Tidak ada berkas keluaran yang valid")
        if (!SecurityUtils.isInside(bridge.outbox, src)) return BridgeImportResult.Failed("Berkas di luar folder outbox")
        return try {
            destDir.mkdirs()
            val target = uniqueIn(destDir, src.name)
            src.inputStream().use { i -> target.outputStream().use { o -> i.copyTo(o) } }
            BridgeImportResult.Ok(target)
        } catch (e: IOException) {
            BridgeImportResult.Failed("Gagal menyalin: ${e.message}")
        }
    }

    /** Hapus job selesai/gagal/dibatalkan (tidak menyentuh job yang sedang berjalan). Mengembalikan jumlah yang dihapus. */
    fun sweep(): Int {
        var n = 0
        for (j in report().jobs) {
            val finished = j.state == BridgeState.DONE || j.state == BridgeState.ERROR || j.cancelRequested
            if (finished) { bridge.cleanup(j.jobId); n++ }
        }
        return n
    }

    private fun uniqueIn(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        val base = name.substring(0, dot)
        val ext = name.substring(dot)
        var i = 1
        while (f.exists()) { f = File(dir, "$base ($i)$ext"); i++ }
        return f
    }

    companion object {
        const val HEARTBEAT = "heartbeat.json"
        const val CANCEL = "cancel"
        private const val MAX_HB_BYTES = 4096L
        private const val MAX_JOBS = 50
        private val JOB_ID = Regex("^[A-Za-z0-9_-]{8,64}$")
    }
}
