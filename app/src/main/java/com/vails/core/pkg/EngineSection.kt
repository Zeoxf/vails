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
import com.vails.contract.EngineState
import com.vails.contract.EngineStore
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.ModuleRouter
import com.vails.contract.SecurityUtils
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.ProgressSink
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.exec.PartFile
import com.vails.core.downloader.exec.ZipGuard
import com.vails.core.ui.Severity
import com.vails.core.ui.Ui
import com.vails.core.ui.VailsAlertSheet
import com.vails.core.ui.VailsConfirmSheet
import com.vails.core.ui.VailsInputSheet
import com.vails.core.ui.VailsToast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.ZipFile

/** Kartu "Pendukung App": unduh/impor, hash streaming, pasang dan copot mesin FFmpeg. */
class EngineSection(private val activity: Activity) {
    private val worker = Executors.newSingleThreadExecutor()
    private val staging = File(activity.filesDir, "packages/.staging")
    private val file = File(staging, "ffmpeg.aar")
    private val part = File(staging, "ffmpeg.aar.part")
    private val prefs = activity.getSharedPreferences("engine_staging", Context.MODE_PRIVATE)
    private var token: CancelToken? = null
    private var hash: String? = null
    private var busy = false

    private lateinit var info: TextView
    private lateinit var state: TextView
    private lateinit var bar: ProgressBar
    private lateinit var tools: LinearLayout
    private lateinit var cancel: View

    private val source get() = prefs.getString("source", "Lokal") ?: "Lokal"
    private val status get() = if (hash == SHA256) "VERIFIED" else "SELF-HASHED"

    fun attach(root: LinearLayout) {
        fun button(to: LinearLayout, label: String, click: () -> Unit) =
            Ui.button(activity, label) { if (!busy) click() }.also { to.addView(it) }
        root.addView(Ui.title(activity, "Pendukung App"))
        info = Ui.body(activity, "").also { root.addView(it) }
        button(root, "Unduh & Pasang") { download(URL, "Registry") }
        button(root, "Pakai Link Manual") { manualLink() }
        button(root, "Impor Lokal (.zip/.aar)") {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), REQUEST)
        }
        button(root, "Copot") { uninstall() }
        cancel = Ui.button(activity, "Batal unduhan") { token?.cancel(CancelToken.Reason.CANCEL) }.also { root.addView(it); it.visibility = View.GONE }
        bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 1000; visibility = View.INVISIBLE }
        root.addView(bar)
        state = Ui.body(activity, "").also { root.addView(it) }
        tools = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        button(tools, "Pasang") { confirmInstall() }
        button(tools, "Generate Ulang Hash") { rehash() }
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
        info.text = "FFmpeg Full Engine (ENGINE_MODULE)\nStatus: ${EngineStore.state(activity).label}" +
            "\nABI perangkat: ${android.os.Build.SUPPORTED_ABIS.joinToString()}" +
            "\nUnduhan ±${SIZE_BYTES / 1_000_000} MB, hanya ABI perangkat yang dipasang" +
            "\nSumber: ${meta?.optString("sourceType") ?: "Registry / Link Manual / File Lokal"}" +
            (meta?.let { "\nHash: ${it.optString("hashStatus")}" } ?: "")
    }

    private fun toast(text: String, severity: Severity = Severity.INFO) = VailsToast.show(activity, text, severity)

    private fun copy(text: String) {
        (activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Vails", text))
        toast("Disalin", Severity.SUCCESS)
    }

    /** Satu pekerjaan latar pada satu waktu; hasil kembali ke UI. */
    private fun work(label: String, job: () -> Unit, done: () -> Unit) {
        busy = true; state.text = label
        worker.execute {
            val error = try { job(); null } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            activity.runOnUiThread {
                busy = false; bar.visibility = View.INVISIBLE; cancel.visibility = View.GONE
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
        staging.mkdirs()
        // .part hanya disambung bila berasal dari URL yang sama.
        if (prefs.getString("url", null) != url) PartFile(part).delete()
        prefs.edit().putString("url", url).apply()
        file.delete(); hash = null; tools.visibility = View.GONE
        val t = CancelToken().also { token = it }
        bar.visibility = View.VISIBLE; cancel.visibility = View.VISIBLE
        work("Mengunduh…", {
            val sink = ProgressSink { done, total ->
                activity.runOnUiThread { if (total > 0) bar.progress = (done * 1000 / total).toInt(); state.text = "Mengunduh ${done / 1_000_000} MB" }
            }
            when (val r = HttpTransport().download(url, PartFile(part), t, sink, MAX_BYTES, true)) {
                is HttpTransport.Result.Ok -> if (!part.renameTo(file)) throw IOException("Gagal memindahkan .part")
                is HttpTransport.Result.Retry -> throw IOException("${r.message} (tekan lagi untuk melanjutkan)")
                is HttpTransport.Result.Fatal -> throw IOException(r.message)
                HttpTransport.Result.Interrupted -> throw IOException("Dibatalkan; .part disimpan")
            }
        }) { prefs.edit().putString("source", from).apply(); rehash(autoInstall = true) }
    }

    fun onPicked(uri: Uri) {
        if (busy) return
        file.delete(); hash = null; tools.visibility = View.GONE
        work("Menyalin…", {
            staging.mkdirs()
            val input = activity.contentResolver.openInputStream(uri) ?: throw IOException("Tidak bisa membuka berkas")
            input.use { i -> part.outputStream().use { o ->
                val buf = ByteArray(BUFFER); var total = 0L
                while (true) {
                    val n = i.read(buf); if (n < 0) break
                    total += n; if (total > MAX_BYTES) throw IOException("Berkas terlalu besar")
                    o.write(buf, 0, n)
                }
            } }
            if (!part.renameTo(file)) throw IOException("Gagal menyimpan staging")
        }) { prefs.edit().putString("source", "File Lokal").apply(); rehash() }
    }

    private fun sha256(source: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        source.inputStream().use { i ->
            val buf = ByteArray(BUFFER)
            while (true) { val n = i.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun rehash(autoInstall: Boolean = false) {
        var result = ""
        work("Menghitung SHA-256…", { result = sha256(file) }) {
            hash = result
            // Sumber Registry punya hash yang diharapkan: tidak cocok berarti ditolak.
            if (source == "Registry" && result != SHA256) { reject("Hash unduhan Registry tidak sama dengan manifest."); return@work }
            tools.visibility = View.VISIBLE
            state.text = "$status\nSHA-256: $result\nUkuran: ${file.length()} byte"
            if (autoInstall) confirmInstall()
        }
    }

    private fun reject(reason: String) {
        file.delete(); PartFile(part).delete(); hash = null
        tools.visibility = View.GONE
        state.text = "MISMATCH: berkas ditolak dan dihapus"
        VailsAlertSheet(activity, "MISMATCH", "$reason Berkas staging sudah dihapus.").show()
    }

    private fun compare() {
        VailsInputSheet(activity, "Bandingkan Hash").field("Tempel SHA-256 resmi", "").show("Bandingkan") { v ->
            val want = v[0].trim().lowercase()
            if (!Regex("[0-9a-f]{64}").matches(want)) return@show "Harus 64 karakter hex"
            if (want == hash) toast("MATCH", Severity.SUCCESS) else reject("Hash tempelan tidak sama dengan berkas.")
            null
        }
    }

    private fun confirmInstall() {
        if (status == "VERIFIED") { install(); return }
        VailsConfirmSheet(activity, "SELF-HASHED: tanpa hash resmi",
            "Berkas ini berisi kode native yang akan berjalan di dalam Vails dan asalnya tidak bisa diverifikasi. Lanjutkan hanya bila Anda percaya sumbernya.",
            "Tetap Pasang") { install() }.show()
    }

    private fun install() {
        val expected = hash ?: return
        work("Memasang…", {
            if (sha256(file) != expected) throw IOException("Berkas staging berubah")
            val verdict = ZipGuard.inspect(file, File(staging, "scratch"))
            if (verdict !is ZipGuard.Verdict.Ok) throw IOException((verdict as? ZipGuard.Verdict.Bad)?.reason ?: "Bukan arsip ZIP")
            val tmp = File(EngineStore.root(activity), ".tmp")
            tmp.deleteRecursively()
            try {
                var abi = ""
                ZipFile(file).use { zip ->
                    val pattern = Regex("(?:jni|lib)/([^/]+)/([A-Za-z0-9_+-]+(?:\\.[A-Za-z0-9_+-]+)*\\.so)")
                    val found = zip.entries().asSequence().mapNotNull { e -> pattern.matchEntire(e.name)?.let { e to it } }.toList()
                    abi = EngineStore.abis().firstOrNull { a -> found.any { it.second.groupValues[1] == a } }
                        ?: throw IOException("Arsip tidak berisi .so untuk ABI perangkat")
                    tmp.mkdirs()
                    var total = 0L
                    found.filter { it.second.groupValues[1] == abi }.forEach { (entry, m) ->
                        val out = File(tmp, m.groupValues[2])
                        zip.getInputStream(entry).use { i -> out.outputStream().use { o ->
                            total += i.copyTo(o, BUFFER)
                        } }
                        if (total > SecurityUtils.MAX_ZIP_TOTAL_BYTES) throw IOException("Hasil ekstraksi melebihi batas")
                        if (!out.setReadOnly()) throw IOException("Gagal mengunci ${out.name}")
                    }
                }
                if (!File(tmp, "libffmpegkit.so").isFile) throw IOException("Arsip bukan FFmpegKit")
                val dir = EngineStore.libDir(activity, EngineStore.VERSION, abi)
                // Versi lama disisihkan dulu agar bisa dikembalikan bila commit gagal.
                val backup = File(EngineStore.root(activity), ".backup").apply { deleteRecursively() }
                val had = dir.isDirectory && dir.renameTo(backup)
                dir.parentFile?.mkdirs()
                val meta = JSONObject().put("status", "INSTALLED").put("version", EngineStore.VERSION).put("abi", abi)
                    .put("sha256", expected).put("hashStatus", if (expected == SHA256) "VERIFIED" else "SELF-HASHED")
                    .put("sourceType", source).put("installedAt", System.currentTimeMillis())
                try {
                    if (!tmp.renameTo(dir)) throw IOException("Gagal commit pustaka")
                    EngineStore.write(activity, meta)
                } catch (e: Exception) {
                    dir.deleteRecursively(); if (had) backup.renameTo(dir); throw e
                }
                backup.deleteRecursively()
                registry().put(EngineStore.ID, EngineStore.VERSION_CODE)
                registry().putMeta(EngineStore.ID, meta)
            } finally { tmp.deleteRecursively() }
            file.delete()
        }) {
            hash = null; tools.visibility = View.GONE; state.text = "Terpasang"
            ModuleRouter.notifyEngineChanged()
            toast("Paket terpasang · siap digunakan", Severity.SUCCESS)
        }
    }

    private fun uninstall() {
        VailsConfirmSheet(activity, "Copot FFmpeg Engine?", "Bila mesin sedang termuat, penghapusan penuh berlaku setelah aplikasi dibuka ulang.", "Copot") {
            work("Mencopot…", {
                if (!EngineStore.root(activity).deleteRecursively()) throw IOException("Sebagian berkas gagal dihapus")
                registry().remove(EngineStore.ID); registry().putMeta(EngineStore.ID, null)
            }) { state.text = "Dicopot"; ModuleRouter.notifyEngineChanged() }
        }.show()
    }

    private fun registry() = JsonInstalledRegistry(File(activity.filesDir, "installed_packages.json"))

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
