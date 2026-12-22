package com.vails.core.pkg

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.vails.contract.EngineAvailability
import com.vails.contract.EngineReport
import com.vails.contract.EngineStatus
import com.vails.contract.EngineStore
import com.vails.contract.ModuleRouter
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.ProgressSink
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.exec.PartFile
import com.vails.core.ui.Severity
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsAlertSheet
import com.vails.core.ui.VailsModalHost
import com.vails.core.ui.VailsDialog
import com.vails.core.ui.VailsInputSheet
import com.vails.core.ui.VailsToast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Kartu "Paket yang Didukung": unduh/impor, hash streaming, pasang dan copot mesin FFmpeg. */
class EngineSection(private val activity: Activity) {
    private val worker = Executors.newSingleThreadExecutor()
    private val staging = File(activity.filesDir, "packages/.staging")
    private val file = File(staging, "ffmpeg.aar")
    private val part = File(staging, "ffmpeg.aar.part")
    /** Terpisah dari [part] agar impor lokal tidak merusak unduhan yang bisa dilanjutkan. */
    private val localPart = File(staging, "local.part")
    private val prefs = activity.getSharedPreferences("engine_staging", Context.MODE_PRIVATE)
    private val store = StagingMetaStore(activity)
    private var token: CancelToken? = null
    private var hash: String? = null
    private lateinit var info: TextView
    private lateinit var state: TextView
    private lateinit var bar: ProgressBar
    private lateinit var tools: LinearLayout
    private lateinit var cancel: View

    fun attach(root: LinearLayout) {
        fun button(to: LinearLayout, label: String, click: () -> Unit) =
            Ui.button(activity, label) { if (!InstallGate.busy.get()) click() }.also { to.addView(it) }
        root.addView(Ui.title(activity, "Paket yang Didukung"))
        root.addView(Ui.body(activity, "FFmpeg Full Engine (${EngineStore.ID} · v${EngineStore.VERSION})\n" +
            "±${SIZE_BYTES / 1_000_000} MB · arm64-v8a & armeabi-v7a · Lisensi GPL v3"))
        root.addView(Ui.body(activity, URL).apply { setTextIsSelectable(true) })
        info = Ui.body(activity, "").also { root.addView(it) }
        button(root, "Unduh & Pasang") { download(URL, "Registry") }
        // Menyalin tautan aman dilakukan walau ada proses lain, jadi tidak lewat InstallGate.
        root.addView(Ui.button(activity, "Salin Link") { copy(URL) })
        button(root, "Pasang dari Lokal (.zip/.aar)") {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST)
        }
        button(root, "Copot") { uninstall() }
        button(root, "Pakai Link Manual") { manualLink() }
        button(root, "Perbaiki / Diagnostik") { diagnose() }
        cancel = Ui.button(activity, "Batal unduhan") { token?.cancel(CancelToken.Reason.CANCEL) }.also { root.addView(it); it.visibility = View.GONE }
        bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; visibility = View.INVISIBLE }
        root.addView(bar)
        state = Ui.body(activity, "").also { root.addView(it) }
        tools = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        button(tools, "Pasang") { confirmInstall() }
        button(tools, "Generate Ulang Hash") { store.get(file)?.let { store.put(file, it.copy(sha256 = null)) }; rehash() }
        button(tools, "Salin Hash") { hash?.let { copy(it) } }
        button(tools, "Salin Snippet manifest.json") {
            hash?.let { copy(JSONObject().put("sha256", it).put("sizeBytes", file.length()).toString(2)) }
        }
        button(tools, "Bandingkan Hash") { compare() }
        root.addView(tools)
        refresh()
        if (file.isFile) rehash()
    }

    fun close() { token?.cancel(CancelToken.Reason.SHUTDOWN); worker.shutdown() }

    private fun refresh() {
        val meta = EngineStore.read(activity)
        val report = EngineAvailability.check(activity)
        info.text = "FFmpeg Full Engine (${EngineStore.ID})\nStatus: ${report.status.label}" +
            (report.detail?.let { "\n$it" } ?: "") +
            "\nABI perangkat: ${android.os.Build.SUPPORTED_ABIS.joinToString()}" +
            "\nHanya pustaka untuk ABI perangkat yang dipasang" +
            "\nSumber: ${meta?.optString("sourceType") ?: "Registry / Link Manual / File Lokal"}" +
            (meta?.let { "\nHash: ${it.optString("hashStatus").replace('_', '-')}" } ?: "")
    }

    private fun toast(text: String, severity: Severity = Severity.INFO) = VailsToast.show(activity, text, severity)

    private fun copy(text: String) {
        (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Vails", text))
        toast("Disalin", Severity.SUCCESS)
    }

    /** Satu pekerjaan latar di seluruh proses; [always] tetap jalan walau layar sudah ditutup. */
    private fun work(label: String, job: () -> Unit, always: () -> Unit = {}, done: () -> Unit) {
        if (!InstallGate.busy.compareAndSet(false, true)) { toast("Masih ada proses berjalan", Severity.WARNING); return }
        state.text = label
        worker.execute {
            val error = try { job(); null } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            finally { InstallGate.busy.set(false) }
            activity.runOnUiThread {
                always()
                bar.visibility = View.INVISIBLE; cancel.visibility = View.GONE
                if (activity.isDestroyed) return@runOnUiThread
                if (error == null) done() else { state.text = "Gagal: $error"; toast(error, Severity.DANGER) }
                refresh()
            }
        }
    }

    private fun manualLink() {
        VailsInputSheet(activity, "Link Manual").field("URL HTTPS berkas .aar/.zip", "").show("Unduh") { v ->
            val url = v[0].trim()
            if (!url.startsWith("https://")) "Wajib HTTPS" else { download(url, "Link Manual"); null }
        }
    }

    private fun download(url: String, from: String) {
        if (InstallGate.busy.get()) return
        staging.mkdirs()
        // .part hanya disambung bila berasal dari URL yang sama.
        if (prefs.getString("url", null) != url) PartFile(part).delete()
        prefs.edit().putString("url", url).apply()
        store.discard(file); hash = null; tools.visibility = View.GONE
        val t = CancelToken().also { token = it }
        bar.visibility = View.VISIBLE; cancel.visibility = View.VISIBLE
        work("[1/4] Unduh…", {
            val sink = ProgressSink { done, total ->
                activity.runOnUiThread { if (total > 0) bar.progress = (done * 1000 / total).toInt(); state.text = "[1/4] Unduh ${done / 1_000_000} MB" }
            }
            when (val r = HttpTransport().download(url, PartFile(part), t, sink, MAX_BYTES, true)) {
                is HttpTransport.Result.Ok -> if (!part.renameTo(file)) throw IOException("Gagal memindahkan .part")
                is HttpTransport.Result.Retry -> throw IOException("${r.message} (tekan lagi untuk melanjutkan)")
                is HttpTransport.Result.Fatal -> throw IOException(r.message)
                HttpTransport.Result.Interrupted -> throw IOException("Dibatalkan; .part disimpan")
            }
            val official = from == "Registry"
            store.put(file, StagingMetaStore.Meta(from, url, "ffmpeg.aar", if (official) SHA256 else null))
        }) { rehash(autoInstall = true) }
    }

    fun onPicked(uri: Uri) {
        // Jangan sentuh staging selagi proses lain memakainya.
        if (InstallGate.busy.get()) { toast("Masih ada proses berjalan", Severity.WARNING); return }
        store.discard(file); hash = null; tools.visibility = View.GONE
        work("Menyalin…", {
            staging.mkdirs()
            val input = activity.contentResolver.openInputStream(uri) ?: throw IOException("Tidak bisa membuka berkas")
            input.use { i -> localPart.outputStream().use { o ->
                val buf = ByteArray(BUFFER); var total = 0L
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    total += n; if (total > MAX_BYTES) throw IOException("Berkas terlalu besar")
                    o.write(buf, 0, n)
                }
            } }
            if (!localPart.renameTo(file)) throw IOException("Gagal menyimpan staging")
            store.put(file, StagingMetaStore.Meta("File Lokal", uri.toString(), "ffmpeg.aar"))
        }) { rehash(autoInstall = true) }
    }

    /** Arsip mesin yang dipilih lewat formulir paket biasa dialihkan ke sini tanpa impor ulang. */
    fun adopt(staged: File, target: String?) {
        // Jangan sentuh staging selagi proses lain memakainya.
        if (InstallGate.busy.get()) { toast("Masih ada proses berjalan", Severity.WARNING); return }
        val meta = store.get(staged)
        staging.mkdirs()
        store.discard(file)
        if (!staged.renameTo(file)) { toast("Gagal memindahkan staging", Severity.DANGER); return }
        store.discard(staged)
        store.put(file, StagingMetaStore.Meta("File Lokal", meta?.sourceUrl.orEmpty(), "ffmpeg.aar", target, meta?.sha256))
        rehash(autoInstall = true)
    }

    private fun status(actual: String): HashStatus {
        // Build resmi tetap VERIFIED walau masuk sebagai berkas lokal.
        if (actual == SHA256) return HashStatus.VERIFIED
        return HashStatus.of(actual, store.get(file)?.target)
    }

    private fun rehash(autoInstall: Boolean = false) {
        var result = ""
        work("[2/4] Hash…", { result = store.hash(file) }) {
            hash = result
            val status = status(result)
            if (status == HashStatus.MISMATCH) { reject("Hash berkas tidak sama dengan hash target."); return@work }
            tools.visibility = View.VISIBLE
            state.text = "${status.label}\nSHA-256: $result\nUkuran: ${file.length()} byte"
            if (autoInstall) confirmInstall()
        }
    }

    private fun reject(reason: String) {
        store.discard(file); PartFile(part).delete(); localPart.delete(); hash = null
        tools.visibility = View.GONE
        state.text = "MISMATCH: berkas ditolak dan dihapus"
        VailsAlertSheet(activity, "MISMATCH", "$reason Berkas staging sudah dihapus.").show()
    }

    private fun compare() {
        VailsInputSheet(activity, "Bandingkan Hash").field("Tempel SHA-256 resmi", "").show("Bandingkan") { v ->
            val want = v[0].trim().lowercase()
            if (!Regex("[0-9a-f]{64}").matches(want)) return@show "Harus 64 karakter hex"
            val meta = store.get(file) ?: return@show "Berkas staging tidak ada"
            if (want != hash) reject("Hash tempelan tidak sama dengan berkas.")
            else {
                store.put(file, meta.copy(target = want))
                state.text = "VERIFIED\nSHA-256: $want"
                toast("VERIFIED", Severity.SUCCESS)
            }
            null
        }
    }

    private fun confirmInstall() {
        if (!file.isFile) { toast("Belum ada berkas staging", Severity.WARNING); return }
        // Hash belum ada: hitung dari berkas yang sama, lalu lanjut.
        val actual = hash ?: return rehash(autoInstall = true)
        val status = status(actual)
        if (status == HashStatus.VERIFIED) { install(status); return }
        VailsModalHost.confirm(activity, "SELF-HASHED: tanpa hash resmi",
            "Berkas ini berisi kode native yang akan berjalan di dalam Vails dan asalnya tidak bisa diverifikasi. Lanjutkan hanya bila Anda percaya sumbernya.\n\n$actual",
            "Tetap Pasang") { install(status) }
    }

    private fun install(status: HashStatus) {
        val expected = hash ?: return
        // Sheet konfirmasi bisa terbuka ganda; yang kedua mendapati staging sudah tidak ada.
        if (!file.isFile) return
        val app = activity.applicationContext
        var report: EngineReport? = null
        work("[3/4] Ekstrak…", {
            EngineInstaller.install(app, file, expected, status, store.get(file)?.sourceType ?: "Lokal")
            store.discard(file); PartFile(part).delete(); localPart.delete()
            report = EngineAvailability.probe(app)
        }, always = { ModuleRouter.notifyEngineChanged() }) {
            hash = null; tools.visibility = View.GONE
            if (report?.status == EngineStatus.READY) {
                state.text = "[4/4] Selesai · terpasang"
                toast("Paket terpasang · mesin aktif", Severity.SUCCESS)
            } else diagnose()
        }
    }

    private fun diagnose() {
        val app = activity.applicationContext
        EngineAvailability.reset(app)
        var report: EngineReport? = null
        work("Menguji mesin…", { report = EngineAvailability.probe(app) }, always = { ModuleRouter.notifyEngineChanged() }) {
            val r = report ?: return@work
            state.text = r.status.label
            if (r.status == EngineStatus.READY) { toast("Mesin FFmpeg aktif", Severity.SUCCESS); return@work }
            val advice = if (r.status == EngineStatus.INSTALLED_BLOCKED_BY_OS) {
                "Pakai Termux Bridge dari Converter (docs/BRIDGE.md), atau bangun APK dengan AAR FFmpegKit."
            } else "Pasang ulang paket mesin."
            VailsDialog.Builder(activity).setTitle(r.status.label).setMessage("${r.detail ?: ""}\n$advice")
                .setNegativeButton("Tutup", null)
                .setPositiveButton("Salin Log Tersensor") { _, _ -> copy(EngineAvailability.diagnostics(activity)) }
                .show()
        }
    }

    private fun uninstall() {
        val app = activity.applicationContext
        VailsModalHost.confirm(activity, "Copot FFmpeg Engine?", "Bila mesin sedang termuat, penghapusan penuh berlaku setelah aplikasi dibuka ulang.", "Copot") {
            work("Mencopot…", {
                EngineInstaller.uninstall(app)
                store.discard(file); PartFile(part).delete(); localPart.delete()
            }, always = { ModuleRouter.notifyEngineChanged() }) { hash = null; tools.visibility = View.GONE; state.text = "Dicopot"; toast("Mesin FFmpeg dicopot", Severity.SUCCESS) }
        }
    }

    companion object {
        const val REQUEST = 4207
        private const val BUFFER = 64 * 1024
        private const val MAX_BYTES = 300L * 1024 * 1024
        // Sama dengan entri engine-ffmpeg di release/manifest.json.
        private const val URL = "https://github.com/DryreL/ffmpeg-kit-android-16KB/releases/download/6.1.1/ffmpeg-kit-full-6.1.1.aar"
        private const val SHA256 = "5b8da42b87d2e63292112f81c2611d4c208bade75c591426cae0d4c5c959d522"
        private const val SIZE_BYTES = 83622491L
    }
}
