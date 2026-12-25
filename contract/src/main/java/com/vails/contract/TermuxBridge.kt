package com.vails.contract

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Jenis job yang diizinkan. Worker memetakan tiap jenis ke perintah TETAP (bukan string dari app). */
enum class BridgeJobType(val wire: String) {
    CONVERT_MEDIA("convert.media"),
    PROBE_MEDIA("probe.media"),

    /**
     * Ambil media dari tautan halaman (mis. yt-dlp di Termux). URL TIDAK dikirim sebagai parameter: ia ditulis
     * ke berkas masukan `url.txt` (1 baris) sehingga batas 256 karakter parameter tidak berlaku, dan worker
     * tetap memakai perintah TETAP. Hasil: outbox/<jobId>/<output> + status.json.
     */
    FETCH_MEDIA("fetch.media"),
}

/**
 * Job terstruktur. [inputName]/[outputName] hanya NAMA berkas (tanpa folder).
 * [params] hanya pasangan kunci/nilai sederhana; tidak ada baris perintah mentah.
 */
data class BridgeJob(
    val jobId: String,
    val type: BridgeJobType,
    val inputName: String,
    val outputName: String? = null,
    val params: Map<String, String> = emptyMap(),
)

enum class BridgeState(val wire: String) {
    QUEUED("queued"), RUNNING("running"), DONE("done"), ERROR("error"), UNKNOWN("unknown");

    companion object {
        fun fromWire(value: String?): BridgeState = values().firstOrNull { it.wire == value } ?: UNKNOWN
    }
}

data class BridgeStatus(
    val jobId: String,
    val state: BridgeState,
    val progress: Int,
    val message: String,
    val outputFile: File?,
)

sealed class SubmitResult {
    data class Submitted(val jobId: String, val jobFile: File) : SubmitResult()
    data class Unavailable(val reason: String) : SubmitResult()
    data class Invalid(val reason: String) : SubmitResult()
}

sealed class StatusResult {
    data class Found(val status: BridgeStatus) : StatusResult()
    /** status.json belum ada (worker belum mengambil job). */
    object Pending : StatusResult()
    data class Unavailable(val reason: String) : StatusResult()
    data class Invalid(val reason: String) : StatusResult()
}

/**
 * Stub Termux Bridge (opsional, non-blocking).
 *
 * Layout folder bersama ([baseDir]):
 *   inbox/<jobId>/in/<inputName>      <- berkas masukan (stageInput)
 *   inbox/<jobId>/job.json            <- ditulis app (atomik: .tmp lalu rename)
 *   outbox/<jobId>/status.json        <- ditulis worker Termux, dibaca app
 *   outbox/<jobId>/<outputName>       <- hasil
 *
 * Bila Termux tidak ada / folder tidak bisa ditulis, semua operasi mengembalikan
 * Unavailable dan aplikasi tetap berjalan normal.
 */
class TermuxBridge(
    private val baseDir: File,
    private val termuxInstalled: () -> Boolean = { true },
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    val inbox: File get() = File(baseDir, "inbox")
    val outbox: File get() = File(baseDir, "outbox")

    /** null = siap; selain itu alasan tidak tersedia. */
    fun unavailableReason(): String? {
        if (!termuxInstalled()) return "Termux tidak terpasang"
        return try {
            if ((inbox.isDirectory || inbox.mkdirs()) && (outbox.isDirectory || outbox.mkdirs()) && inbox.canWrite()) null
            else "Folder bridge tidak bisa dibuat/ditulis: ${baseDir.path}"
        } catch (e: SecurityException) {
            "Folder bridge ditolak sistem"
        }
    }

    fun isAvailable(): Boolean = unavailableReason() == null

    fun newJobId(): String = "job-" + UUID.randomUUID().toString().replace("-", "").take(16)

    fun jobDir(jobId: String): File = SecurityUtils.safeResolve(inbox, jobId)

    /** Salin berkas masukan ke inbox/<jobId>/in/<name>. */
    fun stageInput(jobId: String, name: String, source: InputStream, maxBytes: Long = DEFAULT_MAX_INPUT_BYTES): SubmitResult {
        unavailableReason()?.let { return SubmitResult.Unavailable(it) }
        validateId(jobId)?.let { return SubmitResult.Invalid(it) }
        if (!isSafeName(name)) return SubmitResult.Invalid("Nama berkas masukan tidak aman")
        val target = File(jobDir(jobId), "in/$name")
        return try {
            target.parentFile?.mkdirs()
            var total = 0L
            target.outputStream().use { out ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = source.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IOException("Berkas masukan melebihi batas")
                    out.write(buf, 0, n)
                }
            }
            SubmitResult.Submitted(jobId, target)
        } catch (e: IOException) {
            target.delete()
            SubmitResult.Unavailable("Gagal menulis berkas masukan: ${e.message}")
        }
    }

    /** Menulis job.json secara atomik. Input harus sudah di-stage. */
    fun submit(job: BridgeJob): SubmitResult {
        unavailableReason()?.let { return SubmitResult.Unavailable(it) }
        validate(job)?.let { return SubmitResult.Invalid(it) }

        val dir = jobDir(job.jobId)
        if (!File(dir, "in/${job.inputName}").isFile) return SubmitResult.Invalid("Berkas masukan belum di-stage")
        val jobFile = File(dir, "job.json")
        if (jobFile.exists()) return SubmitResult.Invalid("Job sudah ada: ${job.jobId}")

        val params = JSONObject()
        job.params.forEach { (k, v) -> params.put(k, v) }
        val json = JSONObject()
            .put("schemaVersion", SCHEMA_VERSION)
            .put("jobId", job.jobId)
            .put("type", job.type.wire)
            .put("createdAt", clock())
            .put("input", job.inputName)
            .put("params", params)
        job.outputName?.let { json.put("output", it) }

        return try {
            val tmp = File(dir, "job.json.tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(jobFile)) {
                tmp.delete()
                return SubmitResult.Unavailable("Gagal menyelesaikan job.json")
            }
            SubmitResult.Submitted(job.jobId, jobFile)
        } catch (e: IOException) {
            SubmitResult.Unavailable("Gagal menulis job.json: ${e.message}")
        }
    }

    /** Membaca outbox/<jobId>/status.json dengan validasi ketat (ukuran, skema, nama berkas). */
    fun readStatus(jobId: String): StatusResult {
        unavailableReason()?.let { return StatusResult.Unavailable(it) }
        validateId(jobId)?.let { return StatusResult.Invalid(it) }

        val dir = SecurityUtils.safeResolve(outbox, jobId)
        val statusFile = File(dir, "status.json")
        if (!statusFile.isFile) return StatusResult.Pending
        if (statusFile.length() > MAX_STATUS_BYTES) return StatusResult.Invalid("status.json terlalu besar")

        return try {
            val o = JSONObject(statusFile.readText())
            if (o.optInt("schemaVersion", -1) != SCHEMA_VERSION) return StatusResult.Invalid("schemaVersion tidak didukung")
            if (o.optString("jobId", "") != jobId) return StatusResult.Invalid("jobId pada status.json tidak cocok")

            val outName = o.optString("output", "").takeIf { it.isNotEmpty() && isSafeName(it) }
            val outFile = outName?.let { File(dir, it) }?.takeIf { it.isFile && SecurityUtils.isInside(dir, it) }
            StatusResult.Found(
                BridgeStatus(
                    jobId = jobId,
                    state = BridgeState.fromWire(o.optString("state", "")),
                    progress = o.optInt("progress", 0).coerceIn(0, 100),
                    message = sanitizeMessage(o.optString("message", "")),
                    outputFile = outFile,
                )
            )
        } catch (e: JSONException) {
            StatusResult.Invalid("status.json rusak")
        } catch (e: IOException) {
            StatusResult.Invalid("status.json tidak terbaca")
        }
    }

    /** Hapus folder job di inbox & outbox. */
    fun cleanup(jobId: String) {
        if (validateId(jobId) != null) return
        SecurityUtils.safeResolve(inbox, jobId).deleteRecursively()
        SecurityUtils.safeResolve(outbox, jobId).deleteRecursively()
    }

    private fun validate(job: BridgeJob): String? {
        validateId(job.jobId)?.let { return it }
        if (!isSafeName(job.inputName)) return "Nama berkas masukan tidak aman"
        if (job.outputName != null && !isSafeName(job.outputName)) return "Nama berkas keluaran tidak aman"
        if (job.params.size > MAX_PARAMS) return "Terlalu banyak parameter"
        for ((k, v) in job.params) {
            if (!PARAM_KEY.matches(k)) return "Nama parameter tidak valid: $k"
            if (v.length > MAX_PARAM_VALUE || v.any { it.isISOControl() }) return "Nilai parameter tidak valid: $k"
        }
        return null
    }

    private fun validateId(id: String): String? =
        if (JOB_ID.matches(id)) null else "jobId tidak valid"

    private fun sanitizeMessage(raw: String): String =
        raw.filter { !it.isISOControl() || it == ' ' }.take(MAX_MESSAGE)

    companion object {
        const val SCHEMA_VERSION = 1
        const val DEFAULT_MAX_INPUT_BYTES = 2L * 1024 * 1024 * 1024
        private const val MAX_STATUS_BYTES = 64 * 1024L
        private const val MAX_PARAMS = 16
        private const val MAX_PARAM_VALUE = 256
        private const val MAX_MESSAGE = 500
        private val JOB_ID = Regex("^[A-Za-z0-9_-]{8,64}$")
        private val PARAM_KEY = Regex("^[a-z][a-z0-9_]{0,31}$")
        private val SAFE_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")

        /** Nama berkas polos: tanpa slash, tanpa "..", tanpa karakter aneh. */
        fun isSafeName(name: String): Boolean = SAFE_NAME.matches(name) && !name.contains("..")
    }
}
