package com.vails.core.pkg

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.vails.contract.ImportResult
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.PackageImporter
import com.vails.contract.VailsFiles
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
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
    private var staged: File? = null
    private var engine: EngineSection? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Impor Paket"
        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Impor Paket (.zip)"))
        root.addView(Ui.body(this, "SHA-256 wajib. Paket yang hash-nya tidak cocok atau berisi path berbahaya (Zip Slip) ditolak."))

        root.addView(Ui.button(this, "Pilih berkas ZIP") { pick() })
        fileLabel = Ui.body(this, "Belum ada berkas dipilih")
        root.addView(fileLabel)

        idInput = EditText(this).apply { hint = "ID paket (mis. assets-lut-basic)"; setSingleLine() }
        versionInput = EditText(this).apply {
            hint = "versionCode (angka ≥ 1)"
            setText("1")
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        shaInput = EditText(this).apply { hint = "SHA-256 (64 hex)"; setSingleLine() }
        root.addView(idInput)
        root.addView(versionInput)
        root.addView(shaInput)

        importButton = Ui.button(this, "Verifikasi & Impor") { doImport() }.apply { isEnabled = false }
        root.addView(importButton)
        result = Ui.body(this, "")
        root.addView(result)
        engine = EngineSection(this).also { it.attach(root) }
        setContentView(scroll)
        ThemeManager.bind(this, scroll)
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

    private fun stage(uri: Uri) {
        result.text = "Menyalin berkas…"
        importButton.isEnabled = false
        worker.execute {
            val dest = File(VailsFiles.cachePluginsDir(this), "import.zip")
            try {
                dest.parentFile?.mkdirs()
                val name = displayName(uri) ?: "paket.zip"
                var total = 0L
                contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { out ->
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
                runOnUiThread {
                    staged = dest
                    fileLabel.text = "$name (${total / 1024} KB)"
                    if (idInput.text.isNullOrBlank()) idInput.setText(suggestId(name))
                    importButton.isEnabled = true
                    result.text = ""
                }
            } catch (e: Exception) {
                dest.delete()
                runOnUiThread { result.text = "Gagal menyalin berkas: ${e.message}" }
            }
        }
    }

    private fun doImport() {
        val zip = staged ?: return
        val id = idInput.text.toString().trim()
        val version = versionInput.text.toString().trim().toLongOrNull()
        val sha = shaInput.text.toString().trim()
        if (version == null) {
            result.text = "versionCode harus berupa angka"
            return
        }
        importButton.isEnabled = false
        result.text = "Memverifikasi…"
        worker.execute {
            val importer = PackageImporter(
                VailsFiles.packsDir(this),
                JsonInstalledRegistry(File(filesDir, "installed_packages.json")),
            )
            val r = try {
                importer.importZip(zip, id, version, sha)
            } finally {
                zip.delete() // bersihkan cache
            }
            runOnUiThread {
                staged = null
                fileLabel.text = "Belum ada berkas dipilih"
                result.text = when (r) {
                    is ImportResult.Success -> "Berhasil: ${r.packageId} (${r.fileCount} berkas) → packs/${r.packageId}"
                    is ImportResult.Rejected -> "DITOLAK: ${r.reason}"
                }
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
