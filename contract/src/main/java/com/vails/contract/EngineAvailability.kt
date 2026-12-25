package com.vails.contract

import android.content.Context
import android.os.Build
import java.io.File
import java.util.zip.ZipFile

enum class EngineStatus(val label: String) {
    NOT_INSTALLED("Belum Terpasang"),
    NEEDS_UPDATE("Perlu Update"),
    BROKEN("Berkas Rusak / Tidak Lengkap"),
    /** Berkas lolos verifikasi, tetapi belum dicoba dimuat. */
    INSTALLED("Terpasang (belum diuji muat)"),
    /** Linker menerima semua pustaka di proses ini. */
    READY("Aktif"),
    INSTALLED_BLOCKED_BY_OS("Terpasang, ditolak sistem"),
}

data class EngineReport(val status: EngineStatus, val detail: String? = null)

/** Pemeriksaan berkas murni (tanpa Android) agar bisa diuji di JVM. */
object EngineFiles {
    val REQUIRED = listOf(
        "libavutil.so", "libswresample.so", "libswscale.so", "libavcodec.so",
        "libavformat.so", "libavfilter.so", "libavdevice.so", "libffmpegkit.so",
    )
    private val ENGINE_ENTRY = Regex("(?:jni|lib)/[^/]+/libffmpegkit\\.so")

    fun isEngineArchive(zip: File): Boolean = try {
        ZipFile(zip).use { z -> z.entries().asSequence().any { ENGINE_ENTRY.matches(it.name) } }
    } catch (e: Exception) { false }

    private fun machineOf(abi: String) = when (abi) {
        "arm64-v8a" -> 183
        "armeabi-v7a" -> 40
        "x86" -> 3
        "x86_64" -> 62
        else -> -1
    }

    /** e_machine dari header ELF, atau null bila bukan ELF. */
    fun elfMachine(f: File): Int? = try {
        f.inputStream().use { i ->
            val h = ByteArray(20)
            var n = 0
            while (n < h.size) { val r = i.read(h, n, h.size - n); if (r < 0) break; n += r }
            if (n < 20 || h[0] != 0x7f.toByte() || String(h, 1, 3) != "ELF") null
            else (h[18].toInt() and 0xff) or ((h[19].toInt() and 0xff) shl 8)
        }
    } catch (e: Exception) { null }

    /** null = sehat. [sizes] kosong (instalasi lama) berarti hanya daftar wajib yang diperiksa. */
    fun problem(dir: File, abi: String, sizes: Map<String, Long>): String? {
        for (name in (REQUIRED + sizes.keys).distinct()) {
            val f = File(dir, name)
            if (!f.isFile || f.length() == 0L) return "$name hilang atau kosong"
            sizes[name]?.let { if (f.length() != it) return "Ukuran $name berubah" }
            if (elfMachine(f) != machineOf(abi)) return "$name bukan pustaka $abi"
        }
        return null
    }
}

/** Status mesin = berkas nyata + ABI + registry + hasil uji muat. */
object EngineAvailability {
    @Volatile private var ready = false
    @Volatile private var blocked: String? = null
    @Volatile private var probing = false

    /** Penanda yang tertinggal berarti proses mati saat memuat pustaka. */
    private fun marker(context: Context) = File(context.filesDir, "engines/ffmpeg.probing")

    /** Murah (stat + 20 byte per berkas), aman di main thread. */
    fun check(context: Context): EngineReport {
        val m = EngineStore.read(context) ?: return EngineReport(EngineStatus.NOT_INSTALLED)
        if (m.optString("version") != EngineStore.VERSION) return EngineReport(EngineStatus.NEEDS_UPDATE)
        val abi = m.optString("abi")
        if (abi !in EngineStore.abis()) return EngineReport(EngineStatus.BROKEN, "ABI $abi tidak cocok dengan perangkat")
        val registry = JsonInstalledRegistry(File(context.filesDir, "installed_packages.json"))
        if (registry.get(EngineStore.ID) == null) return EngineReport(EngineStatus.BROKEN, "Catatan registry hilang")
        val files = m.optJSONObject("files")
        val sizes = files?.keys()?.asSequence()?.associateWith { files.optLong(it) }.orEmpty()
        EngineFiles.problem(EngineStore.activeDir(context, m), abi, sizes)?.let { return EngineReport(EngineStatus.BROKEN, it) }
        blocked?.let { return EngineReport(EngineStatus.INSTALLED_BLOCKED_BY_OS, it) }
        if (ready) return EngineReport(EngineStatus.READY)
        if (!probing && marker(context).exists()) {
            return EngineReport(EngineStatus.INSTALLED_BLOCKED_BY_OS, "Aplikasi berhenti saat memuat mesin pada percobaan sebelumnya")
        }
        return EngineReport(EngineStatus.INSTALLED)
    }

    /** Memuat pustaka sungguhan. Panggil di thread latar. */
    @Synchronized
    fun probe(context: Context): EngineReport {
        if (check(context).status != EngineStatus.INSTALLED) return check(context)
        probing = true
        try {
            marker(context).writeText("1")
            // Harus disetel sebelum memuat: mencegah FFmpegKit memanggil System.loadLibrary.
            System.setProperty("enable.ffmpeg.kit.test.mode", "true")
            var pending = EngineStore.libs(context).filterNot { "_neon" in it.name }
            // Urutan dependensi tidak diasumsikan: ulangi yang gagal selama masih ada kemajuan.
            while (pending.isNotEmpty()) {
                var last: UnsatisfiedLinkError? = null
                val failed = pending.filter { so ->
                    try { System.load(so.absolutePath); false } catch (e: UnsatisfiedLinkError) { last = e; true }
                }
                if (failed.size == pending.size) throw last!!
                pending = failed
            }
            ready = true
        } catch (e: LinkageError) {
            markBlocked(context, e)
        } catch (e: SecurityException) {
            markBlocked(context, e)
        } finally {
            marker(context).delete()
            probing = false
        }
        return check(context)
    }

    fun markBlocked(context: Context, e: Throwable) {
        ready = false
        blocked = sanitize(context, e.message ?: e.javaClass.simpleName)
    }

    /** Dipanggil setelah pasang/copot atau saat pengguna meminta uji ulang. */
    @Synchronized
    fun reset(context: Context) {
        ready = false
        blocked = null
        marker(context).delete()
    }

    private fun sanitize(context: Context, text: String): String =
        Redactor.text(text.replace(context.filesDir.absolutePath, "<files>"))

    fun diagnostics(context: Context): String {
        val r = check(context)
        val libs = EngineStore.libs(context).joinToString("\n") { "  ${it.name} ${it.length()}" }
        return sanitize(
            context,
            "Vails ${EngineStore.ID} ${EngineStore.VERSION}\nStatus: ${r.status.name}\nDetail: ${r.detail ?: "-"}\n" +
                "Android API ${Build.VERSION.SDK_INT}\nABI: ${EngineStore.abis().joinToString()}\nBerkas:\n$libs",
        )
    }
}
