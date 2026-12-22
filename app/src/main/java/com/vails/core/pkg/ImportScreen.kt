package com.vails.core.pkg

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.vails.contract.EngineFiles
import com.vails.contract.ImportResult
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.PackageImporter
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsFiles
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Severity
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsAlertSheet
import com.vails.core.ui.VailsModalHost
import com.vails.core.ui.VailsToast
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Impor paket ZIP (asset pack): pilih ZIP -> isi id/versi/SHA-256 -> verifikasi hash
 * -> ekstrak aman (anti Zip Slip) ke filesDir/packs/<id>.
 */
class ImportScreen : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var fileLabel: TextView
    private lateinit var idInput: EditText
    private lateinit var versionInput: EditText
    private lateinit var shaInput: EditText
    private lateinit var importButton: Button
    private lateinit var result: TextView
    private val staged by lazy { File(filesDir, "packages/.staging/pack.zip") }
    private val store by lazy { StagingMetaStore(this) }
    private var engine: EngineSection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Impor Paket"
        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Impor Paket (.zip)"))
        root.addView(Ui.body(this, "Isi SHA-256 resmi bila ada; bila kosong, dihitung otomatis. Hash tidak cocok atau path berbahaya (Zip Slip) ditolak."))

        root.addView(Ui.button(this, "Pilih berkas ZIP") { pick() })
        fileLabel = Ui.body(this, "Belum ada berkas dipilih")
        root.addView(fileLabel)

        idInput = EditText(this).apply { hint = "ID paket (mis. assets-lut-basic)"; setSingleLine() }
        versionInput = EditText(this).apply {
            hint = "Versi paket (angka, kosong = 1)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        shaInput = EditText(this).apply { hint = "SHA-256 (opsional, 64 hex)"; setSingleLine() }
        root.addView(idInput)
        root.addView(versionInput)
        root.addView(shaInput)
        shaInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = showSummary()
        })

        importButton = Ui.button(this, "Verifikasi & Impor") { doImport() }.apply { isEnabled = false }
        root.addView(importButton)
        root.addView(Ui.button(this, "Copot paket (ID di atas)") { confirmUninstall() })
        result = Ui.body(this, "")
        root.addView(result)
        savedInstanceState?.let {
            idInput.setText(it.getString("id")); versionInput.setText(it.getString("version")); shaInput.setText(it.getString("sha"))
        }
        engine = EngineSection(this).also { it.attach(root) }
        setContentView(scroll)
        ThemeManager.bind(this, scroll)
        restoreStaged()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("id", idInput.text.toString())
        outState.putString("version", versionInput.text.toString())
        outState.putString("sha", shaInput.text.toString())
    }

    /** Berkas staging bertahan antar layar; tidak perlu dipilih ulang. */
    private fun restoreStaged() {
        val meta = store.get(staged)
        importButton.isEnabled = meta != null
        showSummary()
        if (meta != null && idInput.text.isNullOrBlank()) idInput.setText(suggestId(meta.name))
    }

    override fun onDestroy() {
        engine?.close()
        worker.shutdown()
        super.onDestroy()
    }

    private fun pick() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == EngineSection.REQUEST && resultCode == RESULT_OK) data?.data?.let { engine?.onPicked(it) }
        if (requestCode == REQ_PICK && resultCode == RESULT_OK) data?.data?.let { stage(it) }
    }

    /** Nama, ukuran, hash, dan hasil pencocokan selalu dari sumber yang sama. */
    private fun showSummary() {
        val meta = store.get(staged)
        if (meta == null) { fileLabel.text = "Belum ada berkas dipilih"; return }
        val typed = shaInput.text.toString().trim()
        val actual = meta.sha256
        val verdict = when {
            actual == null -> "Hash dihitung saat verifikasi"
            typed.isEmpty() -> "Hash dibuat di perangkat (belum dibandingkan)"
            !SecurityUtils.isValidSha256(typed) -> "Hash target belum 64 karakter hex"
            HashStatus.of(actual, typed) == HashStatus.VERIFIED -> "COCOK dengan hash target"
            else -> "TIDAK COCOK dengan hash target"
        }
        fileLabel.text = "${meta.name} (${staged.length() / 1024} KB)" +
            (actual?.let { "\nSHA-256: $it" } ?: "") + "\n$verdict"
    }

    private fun clearForm() {
        idInput.text.clear()
        versionInput.text.clear()
        shaInput.text.clear()
    }

    /** Satu pekerjaan paket pada satu waktu. */
    private fun <T> background(label: String, job: () -> T, done: (T) -> Unit) {
        if (!InstallGate.busy.compareAndSet(false, true)) {
            VailsToast.show(this, "Masih ada proses berjalan", Severity.WARNING)
            return
        }
        result.text = label
        importButton.isEnabled = false
        worker.execute {
            val outcome = runCatching(job)
            InstallGate.busy.set(false)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                restoreStaged()
                outcome.fold({ result.text = ""; done(it) }, { result.text = "Gagal: ${it.message}" })
            }
        }
    }

    private fun stage(uri: Uri) {
        shaInput.text.clear()
        versionInput.text.clear()
        background("Menyalin berkas…", {
            val temp = File(staged.path + ".part")
            temp.parentFile?.mkdirs()
            try {
                var total = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(temp).use { out ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_IMPORT_BYTES) throw IOException("Berkas terlalu besar")
                            out.write(buf, 0, n)
                        }
                    }
                } ?: throw IOException("Tidak bisa membuka berkas")
                store.discard(staged)
                if (!temp.renameTo(staged)) throw IOException("Gagal menyimpan staging")
                store.put(staged, StagingMetaStore.Meta("File Lokal", uri.toString(), displayName(uri) ?: "paket.zip"))
                store.hash(staged)
            } finally {
                temp.delete()
            }
        }) { store.get(staged)?.let { idInput.setText(suggestId(it.name)) } }
    }

    private fun doImport() {
        if (!staged.isFile) return
        val typed = shaInput.text.toString().trim()
        if (typed.isNotEmpty() && !SecurityUtils.isValidSha256(typed)) {
            result.text = "SHA-256 harus 64 karakter hex, atau kosongkan"
            return
        }
        background("Memverifikasi…", { store.hash(staged) to EngineFiles.isEngineArchive(staged) }) { (actual, isEngine) ->
            val status = HashStatus.of(actual, typed)
            if (status == HashStatus.MISMATCH) {
                store.discard(staged)
                clearForm()
                restoreStaged()
                result.text = "MISMATCH: berkas ditolak dan dihapus"
                VailsAlertSheet(this, "MISMATCH", "SHA-256 tidak cocok. Berkas staging sudah dihapus.").show()
            } else if (isEngine) {
                engine?.adopt(staged, typed.ifEmpty { null })
                restoreStaged()
                result.text = "Arsip mesin FFmpeg: dilanjutkan di bagian Pendukung App"
            } else if (status == HashStatus.VERIFIED) {
                importNow(actual, status)
            } else {
                VailsModalHost.confirm(this, "SELF_HASHED: tanpa hash resmi", "Hash dibuat di perangkat ini:\n$actual", "Tetap Pasang") {
                    importNow(actual, status)
                }
            }
        }
    }

    private fun importer() = PackageImporter(
        VailsFiles.packsDir(this),
        JsonInstalledRegistry(File(filesDir, "installed_packages.json")),
    )

    private fun importNow(sha: String, status: HashStatus) {
        val id = idInput.text.toString().trim()
        val version = versionInput.text.toString().trim().ifEmpty { "1" }.toLongOrNull()
        if (version == null) {
            result.text = "versionCode harus berupa angka"
            return
        }
        if (!staged.isFile) return
        background("Memasang…", {
            val r = importer().importZip(staged, id, version, sha)
            // Gagal = staging disimpan agar bisa dicoba lagi tanpa impor ulang.
            if (r is ImportResult.Success) store.discard(staged)
            r
        }) { r ->
            if (r is ImportResult.Success) {
                clearForm()
                VailsToast.show(this, "Paket terpasang", Severity.SUCCESS)
            } else VailsToast.show(this, "Paket ditolak", Severity.DANGER)
            restoreStaged()
            result.text = when (r) {
                is ImportResult.Success -> "Berhasil (${status.name}): ${r.packageId}, ${r.fileCount} berkas"
                is ImportResult.Rejected -> "DITOLAK: ${r.reason}"
            }
        }
    }

    private fun confirmUninstall() {
        val id = idInput.text.toString().trim()
        if (id.isEmpty()) { VailsToast.show(this, "Isi ID paket yang akan dicopot", Severity.WARNING); return }
        VailsModalHost.confirm(this, "Copot paket $id?", "Folder dan catatan paket dihapus.", "Copot") {
            background("Mencopot…", { importer().uninstall(id) }) { ok ->
                if (ok) idInput.text.clear()
                result.text = if (ok) "Dicopot: $id" else "Paket tidak ditemukan / gagal dicopot"
                VailsToast.show(this, result.text.toString(), if (ok) Severity.SUCCESS else Severity.DANGER)
            }
        }
    }

    private fun displayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    private fun suggestId(fileName: String): String {
        val base = fileName.lowercase().removeSuffix(".zip")
            .replace(Regex("[^a-z0-9._-]"), "-")
            .trimStart('-', '.', '_')
            .take(64)
        return base.ifEmpty { "package" }
    }

    companion object {
        private const val REQ_PICK = 3001
        private const val MAX_IMPORT_BYTES = 256L * 1024 * 1024
    }
}
