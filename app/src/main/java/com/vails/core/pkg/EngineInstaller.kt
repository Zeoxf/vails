package com.vails.core.pkg

import android.content.Context
import com.vails.contract.ZipGuard
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineFiles
import com.vails.contract.EngineStore
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.SecurityUtils
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipFile

/** Satu pekerjaan paket pada satu waktu di seluruh proses (anti double-tap & rotasi). */
object InstallGate {
    val busy = AtomicBoolean(false)
}

/** Ekstrak → verifikasi → commit atomik → catat. Gagal di mana pun, versi lama tetap utuh. */
object EngineInstaller {
    private val SO = Regex("(?:jni|lib)/([^/]+)/(lib[A-Za-z0-9_+.-]+\\.so)")

    /** Ekstrak pustaka satu ABI ke [dest]. Mengembalikan ABI dan ukuran tiap berkas. */
    fun extract(zip: File, dest: File, abis: List<String>): Pair<String, Map<String, Long>> {
        val verdict = ZipGuard.inspect(zip, File(dest.parentFile, "scratch"))
        if (verdict !is ZipGuard.Verdict.Ok) throw IOException((verdict as? ZipGuard.Verdict.Bad)?.reason ?: "Bukan arsip ZIP")
        ZipFile(zip).use { z ->
            val found = z.entries().asSequence().mapNotNull { e -> SO.matchEntire(e.name)?.let { e to it } }.toList()
            val abi = abis.firstOrNull { a -> found.any { it.second.groupValues[1] == a } }
                ?: throw IOException("Arsip tidak berisi .so untuk ABI perangkat (${abis.joinToString()})")
            dest.mkdirs()
            val sizes = LinkedHashMap<String, Long>()
            var total = 0L
            val buf = ByteArray(64 * 1024)
            for ((entry, m) in found.filter { it.second.groupValues[1] == abi }) {
                val out = File(dest, m.groupValues[2])
                z.getInputStream(entry).use { input ->
                    out.outputStream().use { o ->
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > SecurityUtils.MAX_ZIP_TOTAL_BYTES) throw IOException("Hasil ekstraksi melebihi batas")
                            o.write(buf, 0, n)
                        }
                    }
                }
                if (!out.setReadOnly()) throw IOException("Gagal mengunci ${out.name}")
                sizes[out.name] = out.length()
            }
            EngineFiles.problem(dest, abi, sizes)?.let { throw IOException("Verifikasi gagal: $it") }
            return abi to sizes
        }
    }

    fun requireVerified(status: HashStatus) {
        if (status != HashStatus.VERIFIED) throw IOException("${status.label} ditolak untuk mesin native; perlu SHA-256 resmi")
    }

    fun install(context: Context, zip: File, sha256: String, status: HashStatus, sourceType: String) {
        // ENGINE_MODULE = kode native: wajib hash resmi/pembanding, SELF-HASHED diblokir.
        requireVerified(status)
        if (SecurityUtils.sha256Hex(zip) != sha256) throw IOException("Berkas staging berubah")
        val root = EngineStore.root(context).apply { mkdirs() }
        val tmp = File(root, ".tmp")
        val backup = File(root, ".backup")
        tmp.deleteRecursively()
        backup.deleteRecursively()
        try {
            val (abi, sizes) = extract(zip, tmp, EngineStore.abis())
            val dir = EngineStore.libDir(context, EngineStore.VERSION, abi)
            val previous = EngineStore.read(context)
            val had = dir.isDirectory
            if (had && !dir.renameTo(backup)) throw IOException("Folder lama tidak bisa dipindahkan")
            val meta = JSONObject().put("version", EngineStore.VERSION).put("abi", abi)
                .put("sha256", sha256).put("hashStatus", status.name).put("sourceType", sourceType)
                .put("files", JSONObject(sizes as Map<*, *>)).put("installedAt", System.currentTimeMillis())
            try {
                dir.parentFile?.mkdirs()
                if (!tmp.renameTo(dir)) throw IOException("Gagal commit pustaka")
                EngineStore.write(context, meta)
                registry(context).put(EngineStore.ID, EngineStore.VERSION_CODE)
                registry(context).putMeta(EngineStore.ID, meta)
            } catch (e: Exception) {
                dir.deleteRecursively()
                if (had) backup.renameTo(dir)
                if (previous != null) EngineStore.write(context, previous) else File(root, "engine.json").delete()
                throw e
            }
            // Buang versi/ABI lama, termasuk tata letak <versi>/lib/<abi>.
            root.listFiles()?.filter { it.name != "engine.json" && it.name != EngineStore.VERSION }?.forEach { it.deleteRecursively() }
            dir.parentFile?.listFiles()?.filter { it.name != abi }?.forEach { it.deleteRecursively() }
        } finally {
            tmp.deleteRecursively()
        }
        EngineAvailability.reset(context)
    }

    fun uninstall(context: Context) {
        val root = EngineStore.root(context)
        if (root.exists() && !root.deleteRecursively()) throw IOException("Sebagian berkas gagal dihapus")
        registry(context).remove(EngineStore.ID)
        registry(context).putMeta(EngineStore.ID, null)
        EngineAvailability.reset(context)
    }

    private fun registry(context: Context) = JsonInstalledRegistry(File(context.filesDir, "installed_packages.json"))
}
