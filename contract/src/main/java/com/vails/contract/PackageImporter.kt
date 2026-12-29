package com.vails.contract

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Catatan paket terpasang (id -> versionCode). */
interface InstalledRegistry {
    fun get(id: String): Long?
    fun put(id: String, versionCode: Long)
}

sealed class ImportResult {
    data class Success(val packageId: String, val installedDir: File, val fileCount: Int) : ImportResult()
    data class Rejected(val reason: String, val cause: Throwable? = null) : ImportResult()
}

/**
 * Alur impor paket ZIP:
 *  1. validasi id/versi  2. SHA-256 WAJIB cocok  3. ekstrak lewat SecurityUtils (anti Zip Slip)
 *  ke staging  4. pindahkan atomik ke packs/<id>  5. catat di registry.
 * Gagal di langkah mana pun = tidak ada paket setengah jadi.
 */
class PackageImporter(
    private val packsDir: File,
    private val registry: InstalledRegistry,
    private val appVersionCode: Long,
    private val deviceAbis: List<String>,
    private val dispatcher: PackageDispatcher = PackageDispatcher(),
) {
    /** [selfHashed] = hash dihitung sendiri di perangkat (bukan hash resmi). */
    fun importZip(
        zip: File,
        packageId: String,
        versionCode: Long,
        expectedSha256: String,
        spec: PackageSpec = PackageSpec(),
        selfHashed: Boolean = false,
    ): ImportResult {
        if (!ID_RE.matches(packageId)) return ImportResult.Rejected("ID paket tidak valid (a-z, 0-9, titik, minus, underscore)")
        if (versionCode < 1) return ImportResult.Rejected("versionCode harus >= 1")
        if (EngineStore.canonical(packageId) == EngineStore.ID) return ImportResult.Rejected("ID ${EngineStore.ID} hanya untuk pemasang mesin")
        registry.get(packageId)?.let { current ->
            if (versionCode < current) return ImportResult.Rejected("Downgrade ditolak ($versionCode < $current)")
        }
        if (!SecurityUtils.isValidSha256(expectedSha256)) return ImportResult.Rejected("SHA-256 wajib diisi (64 karakter hex)")
        if (!zip.isFile) return ImportResult.Rejected("Berkas ZIP tidak ditemukan")
        if (!SecurityUtils.verifySha256(zip, expectedSha256)) {
            return ImportResult.Rejected("SHA-256 tidak cocok — paket ditolak")
        }

        when (val v = ZipGuard.inspect(zip, File(packsDir, ".zipcheck"))) {
            ZipGuard.Verdict.Ok -> Unit
            ZipGuard.Verdict.NotZip -> return ImportResult.Rejected("Berkas bukan ZIP yang valid")
            is ZipGuard.Verdict.Bad -> return ImportResult.Rejected(v.reason)
        }

        if (EngineFiles.isEngineArchive(zip)) {
            return ImportResult.Rejected("Ini arsip mesin FFmpeg; pasang lewat Impor Paket → Paket yang Didukung")
        }

        val inner = try {
            innerSpec(zip)
        } catch (e: Exception) {
            return ImportResult.Rejected("manifest.json di arsip tidak valid: ${e.message}")
        }
        if (spec.packageType != null && inner.packageType != null && spec.packageType != inner.packageType) {
            return ImportResult.Rejected("packageType manifest dan arsip berbeda")
        }
        spec.problem(appVersionCode, deviceAbis, zip.length())?.let { return ImportResult.Rejected(it) }
        inner.problem(appVersionCode, deviceAbis, zip.length())?.let { return ImportResult.Rejected(it) }
        val type = spec.packageType ?: inner.packageType
        if (selfHashed && (type == PackageTypes.ENGINE_MODULE || hasNativeCode(zip))) {
            return ImportResult.Rejected("SELF-HASHED ditolak untuk modul/kode native; perlu SHA-256 resmi")
        }
        // Tanpa packageType = asset pack lama: hanya diekstrak.
        val handler = type?.let {
            dispatcher.handlerFor(it) ?: return ImportResult.Rejected("packageType \"$it\" belum didukung")
        }

        packsDir.mkdirs()
        val staging = File(packsDir, ".staging-$packageId")
        val dest = File(packsDir, packageId)
        return try {
            staging.deleteRecursively()
            SecurityUtils.extractZipSafely(zip, staging)
            val count = staging.walkTopDown().count { it.isFile }
            File(staging, PackageTypes.MARKER).deleteRecursively()
            val previous = readMarker(dest)
            // Versi lama disisihkan dulu agar bisa dikembalikan bila commit gagal.
            val backup = File(packsDir, ".backup-$packageId").apply { deleteRecursively() }
            val had = dest.isDirectory
            if (had && !dest.renameTo(backup)) return ImportResult.Rejected("Folder lama tidak bisa dipindahkan")
            var committed = false
            var applied = false
            val oldReceipt = previous?.takeIf { it.first == type }?.second.orEmpty()
            var receipt: List<String> = emptyList()
            try {
                if (!staging.renameTo(dest)) return ImportResult.Rejected("Gagal memindahkan hasil ekstraksi")
                if (handler != null) {
                    when (val r = handler.install(dest, oldReceipt)) {
                        is HandlerResult.Rejected -> return ImportResult.Rejected(r.reason)
                        is HandlerResult.Ok -> { receipt = r.receipt; applied = true }
                    }
                    File(dest, PackageTypes.MARKER).writeText(
                        JSONObject().put("packageType", type).put("receipt", JSONArray(receipt)).toString()
                    )
                }
                registry.put(packageId, versionCode)
                committed = true
                // Sudah tercatat: kegagalan bersih-bersih tidak membatalkan pemasangan.
                runCatching { handler?.commit(oldReceipt, receipt) }
                // Tipe berubah saat upgrade: lepas pemasangan milik tipe lama.
                previous?.takeIf { it.first != type }?.let { (t, ids) -> runCatching { dispatcher.handlerFor(t)?.uninstall(ids) } }
                ImportResult.Success(packageId, dest, count)
            } finally {
                // Ganti nama dulu (atomik) agar cadangan yang setengah terhapus tidak pernah dipulihkan.
                if (committed) {
                    val trash = File(packsDir, ".trash-$packageId")
                    trash.deleteRecursively()
                    if (backup.renameTo(trash)) trash.deleteRecursively() else backup.deleteRecursively()
                }
                else {
                    val added = receipt - oldReceipt.toSet()
                    if (added.isNotEmpty()) runCatching { handler?.uninstall(added) }
                    dest.deleteRecursively()
                    val restored = had && backup.renameTo(dest)
                    // Handler sudah menimpa isi lama: pasang ulang dari versi yang dipulihkan.
                    if (applied && restored && oldReceipt.isNotEmpty()) runCatching { handler?.install(dest, oldReceipt) }
                }
            }
        } catch (e: ZipSlipException) {
            ImportResult.Rejected("ZIP berbahaya ditolak (Zip Slip): ${e.message}", e)
        } catch (e: IOException) {
            ImportResult.Rejected("ZIP tidak valid / terlalu besar: ${e.message}", e)
        } catch (e: Exception) {
            ImportResult.Rejected("Pemasangan gagal: ${e.message}", e)
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Selesaikan pemasangan yang terputus (mis. aplikasi crash): versi lama dikembalikan. */
    fun recover() {
        for (id in recoverFolders(packsDir)) {
            val dest = File(packsDir, id)
            val (type, receipt) = readMarker(dest) ?: continue
            runCatching { dispatcher.handlerFor(type)?.install(dest, receipt) }
        }
    }

    /** Copot paket biasa beserta sisa staging/backup. */
    fun uninstall(packageId: String): Boolean {
        if (!ID_RE.matches(packageId) || EngineStore.canonical(packageId) == EngineStore.ID) return false
        val dirs = listOf(packageId, ".staging-$packageId", ".backup-$packageId").map { File(packsDir, it) }
        val existed = dirs.first().exists() || registry.get(packageId) != null
        // Cleanup handler gagal: receipt dipertahankan agar bisa dicoba lagi.
        val cleanup = runCatching {
            readMarker(dirs.first())?.let { (type, receipt) -> dispatcher.handlerFor(type)?.uninstall(receipt) }
        }
        if (cleanup.isFailure) return false
        if (!dirs.all { it.deleteRecursively() }) return false
        (registry as? JsonInstalledRegistry)?.remove(packageId)
        return existed
    }

    private fun innerSpec(zip: File): PackageSpec = ZipFile(zip).use { z ->
        val e = z.getEntry("manifest.json") ?: return PackageSpec()
        val bytes = z.getInputStream(e).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                require(out.size() + n <= 64 * 1024) { "lebih dari 64 KB" }
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
        PackageSpec.from(JSONObject(String(bytes, Charsets.UTF_8)))
    }

    private fun hasNativeCode(zip: File): Boolean = ZipFile(zip).use { z ->
        z.entries().asSequence().any { NATIVE_RE.containsMatchIn(it.name) || (!it.isDirectory && hasNativeMagic(z, it)) }
    }

    /** Isi ELF/DEX tetap terdeteksi walau ekstensinya diganti. */
    private fun hasNativeMagic(z: ZipFile, e: ZipEntry): Boolean = z.getInputStream(e).use { input ->
        val head = ByteArray(4)
        var n = 0
        while (n < head.size) {
            val r = input.read(head, n, head.size - n)
            if (r < 0) break
            n += r
        }
        n == head.size && (head.contentEquals(ELF_MAGIC) || head.contentEquals(DEX_MAGIC))
    }

    private fun readMarker(dir: File): Pair<String, List<String>>? = try {
        val o = JSONObject(File(dir, PackageTypes.MARKER).readText())
        val a = o.getJSONArray("receipt")
        o.getString("packageType") to (0 until a.length()).map { a.getString(it) }
    } catch (e: Exception) {
        null
    }

    companion object {
        private val ELF_MAGIC = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte())
        private val DEX_MAGIC = "dex\n".toByteArray()
        private val NATIVE_RE = Regex("\\.(so(\\.\\d+)*|dex|jar|apk|aar)$", RegexOption.IGNORE_CASE)
        /** Hapus sisa staging, lalu kembalikan cadangan yang belum di-commit. Hasil: ID yang dipulihkan. */
        fun recoverFolders(packsDir: File): List<String> {
            val restored = ArrayList<String>()
            for (dir in packsDir.listFiles().orEmpty()) {
                val name = dir.name
                if (name.startsWith(".staging-") || name.startsWith(".trash-")) {
                    dir.deleteRecursively()
                } else if (name.startsWith(".backup-")) {
                    val id = name.removePrefix(".backup-")
                    if (!ID_RE.matches(id)) continue
                    val dest = File(packsDir, id)
                    if (dest.deleteRecursively() && dir.renameTo(dest)) restored.add(id)
                }
            }
            return restored
        }

        private val ID_RE = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")
    }
}
