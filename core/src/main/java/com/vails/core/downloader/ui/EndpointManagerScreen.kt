package com.vails.core.downloader.ui

import android.app.Activity
import com.vails.core.ui.VailsDialog
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.provider.BackupEndpointProvider
import com.vails.core.downloader.provider.EndpointSpec
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/**
 * Manajer endpoint cadangan (prioritas 2 rantai resolusi): tambah, aktif/nonaktif, ubah urutan, hapus, dan tes
 * per baris. Data = teks daftar yang sama dengan kolom di Settings (satu baris per endpoint, `#` = nonaktif),
 * jadi tidak ada format baru. Urutan baris = urutan percobaan. Tombol Simpan menulis ke Settings dan mengembalikan
 * teks ke layar pemanggil lewat [EXTRA_LINES].
 */
class EndpointManagerScreen : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var engine: DownloadEngine
    private lateinit var list: LinearLayout
    private lateinit var sample: EditText
    private val lines = ArrayList<String>()
    private val results = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "API Endpoints"
        engine = DownloadEngine.get(this)
        val initial = intent.getStringExtra(EXTRA_LINES) ?: engine.settingsStore.load().backupEndpoints
        lines += initial.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }

        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "API Endpoints"))
        root.addView(Ui.body(this, "Dicoba berurutan dari atas ke bawah setelah API utama. Satu endpoint gagal → lanjut ke berikutnya. Layanan publik pihak ketiga bisa berubah atau mati; tautan Anda terkirim ke server itu."))

        sample = EditText(this).apply {
            hint = "Tautan contoh untuk tes"
            setText(SAMPLE_TIKTOK)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        root.addView(sample)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)

        root.addView(Ui.button(this, "+ Tambah endpoint") { showAddDialog() })
        root.addView(Ui.button(this, "Tes semua yang aktif") { testAll() })
        root.addView(Ui.button(this, "Pulihkan default") {
            lines.clear()
            lines += EndpointSpec.DEFAULT_LINES.lines().filter { it.isNotBlank() }
            results.clear()
            render()
        })
        root.addView(Ui.button(this, "Simpan & kembali") { saveAndFinish() })

        setContentView(scroll)
        ThemeManager.bind(this, scroll)
        render()
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------------ render

    private fun render() {
        list.removeAllViews()
        if (lines.isEmpty()) {
            list.addView(Ui.body(this, "Belum ada endpoint. Tanpa endpoint cadangan, rantai langsung lanjut ke Bridge/Direct."))
            return
        }
        lines.forEachIndexed { i, raw -> list.addView(row(i, raw)) }
    }

    private fun row(index: Int, raw: String): LinearLayout {
        val enabled = !raw.startsWith("#")
        val parsed = EndpointSpec.parse(raw.removePrefix("#").trim())
        val spec = parsed.specs.firstOrNull()
        val error = if (spec == null) (parsed.errors.firstOrNull() ?: "baris tidak valid") else null

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(this@EndpointManagerScreen, 8), 0, Ui.dp(this@EndpointManagerScreen, 8))
        }
        val badges = buildString {
            if (spec?.scope != null) append(" [").append(spec.scope).append("]")
            if (spec?.post == true) append(" [POST]")
        }
        val head = "${index + 1}. ${if (enabled) "●" else "○"} ${spec?.label() ?: "(tidak valid)"}$badges"
        box.addView(com.vails.core.ui.IconTextView(this).apply { text = head; textSize = 15f })
        box.addView(TextView(this).apply {
            text = raw.removePrefix("#").trim().take(120)
            textSize = 11f
            alpha = 0.7f
        })
        error?.let { box.addView(com.vails.core.ui.IconTextView(this).apply { text = "⚠ $it"; textSize = 12f }) }
        results[raw]?.let { box.addView(com.vails.core.ui.IconTextView(this).apply { text = it; textSize = 12f }) }

        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START }
        fun small(label: String, onClick: () -> Unit): Button = Ui.button(this, label, onClick).apply {
            minWidth = 0; minimumWidth = 0
            setPadding(Ui.dp(this@EndpointManagerScreen, 10), 0, Ui.dp(this@EndpointManagerScreen, 10), 0)
        }
        bar.addView(small(if (enabled) "Matikan" else "Aktifkan") { toggle(index) })
        bar.addView(Ui.iconButton(this, com.vails.core.R.drawable.ic_arrow_up, "Naikkan") { move(index, -1) })
        bar.addView(Ui.iconButton(this, com.vails.core.R.drawable.ic_arrow_down, "Turunkan") { move(index, +1) })
        if (spec != null) bar.addView(small("Tes") { testOne(raw, spec) })
        bar.addView(small("Hapus") { remove(index) })
        box.addView(bar)
        return box
    }

    // ------------------------------------------------------------------ aksi

    private fun toggle(i: Int) {
        val raw = lines.getOrNull(i) ?: return
        lines[i] = if (raw.startsWith("#")) raw.removePrefix("#").trim() else "# $raw"
        results.remove(raw)
        render()
    }

    private fun move(i: Int, delta: Int) {
        val j = i + delta
        if (i !in lines.indices || j !in lines.indices) return
        val t = lines[i]; lines[i] = lines[j]; lines[j] = t
        render()
    }

    private fun remove(i: Int) {
        val raw = lines.getOrNull(i) ?: return
        VailsDialog.Builder(this).setTitle("Hapus endpoint?").setMessage(raw.take(160))
            .setPositiveButton("Hapus") { _, _ -> lines.removeAt(i); results.remove(raw); render() }
            .setNegativeButton("Batal", null).show()
    }

    private fun showAddDialog() {
        val input = EditText(this).apply {
            hint = "tiktok|post|https://…?url={url}"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        VailsDialog.Builder(this)
            .setTitle("Tambah endpoint")
            .setMessage("Format: [platform|][post|]https://host/path?url={url}\nplatform: tiktok, instagram, facebook, x, youtube, pinterest, … (kosong = semua tautan)")
            .setView(input)
            .setPositiveButton("Tambah") { _, _ ->
                val line = input.text.toString().trim()
                val p = EndpointSpec.parse(line)
                if (line.isEmpty() || p.specs.size != 1 || p.errors.isNotEmpty()) {
                    toast(p.errors.firstOrNull() ?: "Format endpoint tidak valid")
                } else {
                    lines += line
                    render()
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun provider(): BackupEndpointProvider =
        BackupEndpointProvider(HttpTransport(), { engine.settingsStore.load().copy(backupEndpoints = lines.joinToString("\n")) })

    private fun testOne(raw: String, spec: EndpointSpec) {
        results[raw] = "Menguji…"
        render()
        val url = sample.text.toString().trim()
        val p = provider()
        worker.execute {
            val r = runCatching { p.probeSpec(spec, url, CancelToken()) }.getOrElse { "✗ ${it.message}" }
            runOnUiThread { if (!isDestroyed) { results[raw] = r; render() } }
        }
    }

    private fun testAll() {
        val targets = lines.filter { !it.startsWith("#") }.mapNotNull { raw ->
            EndpointSpec.parse(raw).specs.firstOrNull()?.let { raw to it }
        }
        if (targets.isEmpty()) { toast("Tidak ada endpoint aktif"); return }
        targets.forEach { results[it.first] = "Menunggu…" }
        render()
        val url = sample.text.toString().trim()
        val p = provider()
        worker.execute {
            for ((raw, spec) in targets) {
                val r = runCatching { p.probeSpec(spec, url, CancelToken()) }.getOrElse { "✗ ${it.message}" }
                runOnUiThread { if (!isDestroyed) { results[raw] = r; render() } }
                // API gratis umumnya dibatasi ±1 permintaan/detik; beri jeda antar-tes.
                try { Thread.sleep(1_200) } catch (e: InterruptedException) { return@execute }
            }
        }
    }

    private fun saveAndFinish() {
        val text = lines.joinToString("\n")
        val bad = lines.filter { !it.startsWith("#") }.firstNotNullOfOrNull { EndpointSpec.parse(it).errors.firstOrNull() }
        if (bad != null) { toast(bad); return }
        engine.settingsStore.save(engine.settingsStore.load().copy(backupEndpoints = text))
        setResult(RESULT_OK, Intent().putExtra(EXTRA_LINES, text))
        toast("Tersimpan (${lines.count { !it.startsWith("#") }} aktif)")
        finish()
    }

    private fun toast(msg: String) = com.vails.core.ui.VailsToast.show(this, msg)

    companion object {
        const val EXTRA_LINES = "endpoint_lines"
        private const val SAMPLE_TIKTOK = "https://www.tiktok.com/@scout2015/video/6718335390845095173"
    }
}
