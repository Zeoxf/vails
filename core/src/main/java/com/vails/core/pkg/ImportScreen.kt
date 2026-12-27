package com.vails.core.pkg

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.ProgressSink
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.exec.PartFile
import com.vails.contract.EngineAvailability
import android.view.View
import android.widget.LinearLayout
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
import com.vails.contract.ModuleRouter
import com.vails.contract.PackageSpec
import com.vails.contract.SecurityUtils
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
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var header: TextView
    private lateinit var fileLabel: TextView
    private lateinit var idInput: EditText
    private lateinit var versionInput: EditText
    private lateinit var shaInput: EditText
    private lateinit var importButton: Button
    private lateinit var result: TextView
    private val staged by lazy { File(filesDir, "packages/.staging/pack.zip") }
    private val store by lazy { StagingMetaStore(this) }
    private var engine: EngineSection? = null
    private var token: CancelToken? = null
    private var tab = 0
    private val engineChanged: () -> Unit = { refreshHeader() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Impor Paket"
        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Impor Paket (.zip)"))
        root.addView(Ui.body(this, "Isi SHA-256 resmi bila ada; bila kosong, dihitung otomatis. Hash tidak cocok atau path berbahaya (Zip Slip) ditolak."))

        val engineBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@ImportScreen, 12)
            setPadding(p, p, p, p)
        }
        root.addView(engineBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(this@ImportScreen, 12) })
        engine = EngineSection(this).also { it.attach(engineBox) }
        com.vails.core.modules.ModuleStore.Module.values().forEach { moduleCard(root, it) }
        header = Ui.body(this, "")
        root.addView(header)
        fileLabel = Ui.body(this, "Belum ada berkas dipilih")
        idInput = EditText(this).apply { hint = "ID paket (mis. assets-lut-basic)"; setSingleLine() }
        versionInput = EditText(this).apply {
            hint = "versionCode (angka)"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        shaInput = EditText(this).apply { hint = "SHA-256 resmi (opsional)"; setSingleLine() }
        val local = Ui.button(this, "Pilih File Lokal (.zip/.aar)") { pick() }
        val urlInput = EditText(this).apply { hint = "https://…/paket.zip"; setSingleLine() }
        val link = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(urlInput)
            addView(Ui.button(this@ImportScreen, "Unduh ke staging") { fromLink(urlInput.text.toString().trim()) })
            addView(Ui.button(this@ImportScreen, "Batal unduhan") { token?.cancel(CancelToken.Reason.CANCEL) })
        }
        val registry = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val prefs = getSharedPreferences("pkg_registry", MODE_PRIVATE)
            val index = EditText(this@ImportScreen).apply { hint = "URL indeks registry (https://…/index.json)"; setSingleLine(); setText(prefs.getString("url", "")) }
            val items = LinearLayout(this@ImportScreen).apply { orientation = LinearLayout.VERTICAL }
            addView(index)
            addView(Ui.button(this@ImportScreen, "Muat daftar paket") {
                val url = index.text.toString().trim()
                prefs.edit().putString("url", url).apply()
                loadRegistry(url, items)
            })
            addView(items)
        }
        val panes = listOf(local, link, registry)
        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf("File Lokal", "Link Manual", "Registry")
        fun select(n: Int) {
            tab = n
            panes.forEachIndexed { i, v -> v.visibility = if (i == n) View.VISIBLE else View.GONE }
            for (i in 0 until tabs.childCount) (tabs.getChildAt(i) as TextView).text = (if (i == n) "● " else "") + names[i]
        }
        names.forEachIndexed { i, name -> tabs.addView(Ui.button(this, name) { select(i) }, LinearLayout.LayoutParams(0, -2, 1f)) }
        select(savedInstanceState?.getInt("tab") ?: 0)
        val source = card(root, "1 · Sumber Paket", tabs, local, link, registry, fileLabel)
        val identity = card(root, "2 · Identitas & SHA-256", idInput, versionInput, shaInput,
            Ui.button(this, "Generate") { generate() },
            Ui.button(this, "Salin") { copySha() },
            Ui.button(this, "Cocokkan") { showSummary(); VailsToast.show(this, verdict(), Severity.INFO) })
        shaInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = showSummary()
        })

        importButton = Ui.button(this, "Verifikasi & Pasang") { doImport() }.apply { isEnabled = false }
        result = Ui.body(this, "")
        root.addView(result)
        savedInstanceState?.let {
            idInput.setText(it.getString("id")); versionInput.setText(it.getString("version")); shaInput.setText(it.getString("sha"))
        }
        // Dock menempel di bawah, di luar area gulir.
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(importButton)
        page.addView(Ui.button(this, "Copot Paket (sesuai ID)") { confirmUninstall() })
        setContentView(page)
        ThemeManager.bind(this, page) {
            source.background = ThemeManager.current.card(14f)
            identity.background = ThemeManager.current.card(14f)
            engineBox.background = ThemeManager.current.card(14f)
        }
        restoreStaged()
        ModuleRouter.addEngineListener(engineChanged)
    }

    private fun card(parent: LinearLayout, title: String, vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@ImportScreen, 12)
        setPadding(p, p, p, p)
        addView(Ui.body(this@ImportScreen, title))
        views.forEach { addView(it) }
        parent.addView(this, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = p })
    }

    private fun verdict(): String {
        val actual = store.get(staged)?.sha256 ?: return "Belum ada hash"
        val typed = shaInput.text.toString().trim()
        return when {
            typed.isEmpty() -> "SELF-HASHED"
            !SecurityUtils.isValidSha256(typed) -> "Hash target belum 64 karakter hex"
            HashStatus.of(actual, typed) == HashStatus.VERIFIED -> "VERIFIED"
            else -> "MISMATCH"
        }
    }

    private fun generate() {
        if (!staged.isFile) { VailsToast.show(this, "Pilih berkas dulu", Severity.WARNING); return }
        background("Menghitung hash…", { store.hash(staged) }) { showSummary() }
    }

    private fun copySha() {
        val sha = store.get(staged)?.sha256
        if (sha == null) { VailsToast.show(this, "Belum ada hash", Severity.WARNING); return }
        (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
            .setPrimaryClip(android.content.ClipData.newPlainText("SHA-256", sha))
        VailsToast.show(this, "SHA-256 disalin", Severity.SUCCESS)
    }

    /** Paket modul (.vmod): bawaan di Universal; di Core bisa diunduh, dipasang dari berkas, atau dihapus. */
    private fun moduleCard(parent: LinearLayout, m: com.vails.core.modules.ModuleStore.Module) {
        val store = com.vails.core.modules.ModuleStore
        fun install(fromFile: Boolean) = startActivity(
            android.content.Intent(this, com.vails.core.modules.ModuleInstallActivity::class.java)
                .putExtra(com.vails.core.modules.ModuleInstallActivity.EXTRA_FILE, fromFile)
                .putExtra(com.vails.core.modules.ModuleInstallActivity.EXTRA_MODULE, m.id)
        )
        val name = m.id.replaceFirstChar { it.uppercase() }
        val builtIn = try {
            Class.forName("${m.prefix}${name}Entry"); true
        } catch (e: ClassNotFoundException) {
            false
        }
        when {
            builtIn -> card(parent, "${m.title} · sudah bawaan aplikasi")
            store.isInstalled(this, m) -> card(
                parent,
                if (store.loader(this, m) != null) "${m.title} · terpasang" else "${m.title} · tidak cocok, unduh ulang",
                Ui.button(this, "Unduh ulang") { install(false) },
                Ui.button(this, "Hapus") { store.remove(this, m); store.restart(this) },
            )
            else -> card(
                parent, "${m.title} (.vmod) · belum terpasang",
                Ui.button(this, "Unduh dari GitHub") { install(false) },
                Ui.button(this, "Pasang dari berkas") { install(true) },
            )
        }
    }

    private fun refreshHeader() {
        header.text = "ABI: ${android.os.Build.SUPPORTED_ABIS.firstOrNull() ?: "?"} · " +
            "Engine: ${EngineAvailability.check(this).status.label} · Hash: ${verdict()}"
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("id", idInput.text.toString())
        outState.putString("version", versionInput.text.toString())
        outState.putString("sha", shaInput.text.toString())
        outState.putInt("tab", tab)
    }

    /** Berkas staging bertahan antar layar; tidak perlu dipilih ulang. */
    private fun restoreStaged() {
        val meta = store.get(staged)
        importButton.isEnabled = meta != null
        showSummary()
        if (meta != null && idInput.text.isNullOrBlank()) idInput.setText(suggestId(meta.name))
    }

    override fun onDestroy() {
        ModuleRouter.removeEngineListener(engineChanged)
        token?.cancel(CancelToken.Reason.SHUTDOWN)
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
        refreshHeader()
        val meta = store.get(staged)
        if (meta == null) { fileLabel.text = "Belum ada berkas dipilih"; return }
        fileLabel.text = "${meta.name} (${staged.length() / 1024} KB)" +
            (meta.sha256?.let { "\nSHA-256: $it" } ?: "") + "\n" + verdict()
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
        }) { prefill() }
    }

    private fun prefill() {
        val meta = store.get(staged) ?: return
        idInput.setText(suggestId(meta.name))
        // Versi 1.2.3 di nama berkas menjadi 10203.
        Regex("(\\d+)[._](\\d{1,2})[._](\\d{1,2})").find(meta.name)?.destructured?.let { (x, y, z) ->
            versionInput.setText((x.toLong() * 10000 + y.toLong() * 100 + z.toLong()).toString())
        }
        fillFromManifest()
    }

    /** Indeks: {"packages":[{"id","name","versionCode","url","sha256"}]}. Entri tanpa HTTPS/SHA-256 valid dilewati. */
    private fun loadRegistry(url: String, list: LinearLayout) {
        if (!url.startsWith("https://")) { VailsToast.show(this, "Wajib HTTPS", Severity.WARNING); return }
        val t = CancelToken().also { token = it }
        background("Memuat registry…", {
            val file = File(cacheDir, "registry.json.part")
            PartFile(file).delete()
            try {
                val r = HttpTransport().download(url, PartFile(file), t, ProgressSink { _, _ -> }, 512L * 1024, true)
                if (r !is HttpTransport.Result.Ok) throw IOException("Gagal mengunduh indeks")
                val array = org.json.JSONObject(file.readText()).getJSONArray("packages")
                (0 until array.length()).mapNotNull { array.optJSONObject(it) }.filter {
                    it.optString("id").isNotBlank() && PackageSpec.download(it, "url").startsWith("https://") &&
                        SecurityUtils.isValidSha256(PackageSpec.download(it, "sha256")) && it.optLong("versionCode") > 0 &&
                        runCatching { PackageSpec.from(it) }.isSuccess
                }
            } finally {
                PartFile(file).delete()
            }
        }) { entries ->
            list.removeAllViews()
            if (entries.isEmpty()) list.addView(Ui.body(this, "Tidak ada entri valid"))
            entries.forEach { e ->
                list.addView(Ui.button(this, "${e.optString("name").ifBlank { e.optString("id") }} · v${e.optLong("versionCode")}") {
                    fromLink(PackageSpec.download(e, "url"), e)
                })
            }
        }
    }

    private fun fromLink(url: String, entry: org.json.JSONObject? = null) {
        if (!url.startsWith("https://")) { VailsToast.show(this, "Wajib HTTPS", Severity.WARNING); return }
        if (InstallGate.busy.get()) { VailsToast.show(this, "Masih ada proses berjalan", Severity.WARNING); return }
        shaInput.text.clear()
        versionInput.text.clear()
        val t = CancelToken().also { token = it }
        background("Mengunduh…", {
            val part = File(staged.path + ".link.part")
            part.parentFile?.mkdirs()
            PartFile(part).delete()
            val sink = ProgressSink { done, total ->
                runOnUiThread { result.text = "Mengunduh ${done / 1024} KB" + if (total > 0) " (${done * 100 / total}%)" else "" }
            }
            try {
                when (val r = HttpTransport().download(url, PartFile(part), t, sink, MAX_IMPORT_BYTES, true)) {
                    is HttpTransport.Result.Ok -> Unit
                    is HttpTransport.Result.Retry -> throw IOException(r.message)
                    is HttpTransport.Result.Fatal -> throw IOException(r.message)
                    HttpTransport.Result.Interrupted -> throw IOException("Dibatalkan")
                }
                store.discard(staged)
                if (!part.renameTo(staged)) throw IOException("Gagal menyimpan staging")
                val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "paket.zip" }
                store.put(staged, StagingMetaStore.Meta("Link Manual", url, name))
                store.hash(staged)
            } finally {
                PartFile(part).delete()
            }
        }) {
            prefill()
            entry?.let {
                idInput.setText(it.optString("id"))
                versionInput.setText(it.optLong("versionCode").toString())
                shaInput.setText(PackageSpec.download(it, "sha256"))
                store.get(staged)?.let { m -> store.put(staged, m.copy(spec = PackageSpec.from(it).toJson().toString())) }
            }
        }
    }

    /** manifest.json di akar arsip (bila ada) lebih dipercaya daripada nama berkas. */
    private fun fillFromManifest() {
        runCatching {
            java.util.zip.ZipFile(staged).use { zip ->
                val entry = zip.getEntry("manifest.json") ?: return
                if (entry.size !in 0L..65536L) return
                val json = org.json.JSONObject(zip.getInputStream(entry).bufferedReader().readText())
                json.optString("id").takeIf { it.isNotBlank() }?.let { idInput.setText(it) }
                json.optLong("versionCode").takeIf { it > 0 }?.let { versionInput.setText(it.toString()) }
            }
        }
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
                result.text = "Arsip mesin FFmpeg: dilanjutkan di bagian Paket yang Didukung"
            } else if (status == HashStatus.VERIFIED) {
                importNow(actual, status)
            } else {
                VailsModalHost.confirm(this, "SELF-HASHED: tanpa hash resmi", "Hash dibuat di perangkat ini:\n$actual", "Tetap Pasang") {
                    importNow(actual, status)
                }
            }
        }
    }

    private fun importer() = PackageImporters.create(this) { DownloadEngine.get(this).registryEditor }

    private fun importNow(sha: String, status: HashStatus) {
        val id = idInput.text.toString().trim()
        val version = versionInput.text.toString().trim().ifEmpty { "1" }.toLongOrNull()
        if (version == null) {
            result.text = "versionCode harus berupa angka"
            return
        }
        if (!staged.isFile) return
        background("Memasang…", {
            val spec = store.get(staged)?.spec?.let { PackageSpec.from(org.json.JSONObject(it)) } ?: PackageSpec()
            val r = importer().importZip(staged, id, version, sha, spec, selfHashed = status != HashStatus.VERIFIED)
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
                is ImportResult.Success -> "Berhasil (${status.label}): ${r.packageId}, ${r.fileCount} berkas"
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
        val base = fileName.lowercase().removeSuffix(".zip").removeSuffix(".aar")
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
