package com.vails.core.downloader.ui

import android.app.Activity
import com.vails.core.ui.VailsDialog
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import com.vails.core.diag.DiagLog
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.registry.AdapterType
import com.vails.core.downloader.registry.ProviderDescriptor
import com.vails.core.downloader.registry.ProviderSource
import com.vails.core.downloader.registry.RequestMode
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.IconTextView
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/**
 * Registry provider & diagnostik rantai API: sinkron registry Raw (ETag/TTL), daftar endpoint efektif
 * (Raw/bawaan/milik saya) dengan status tes ping, atur urutan/aktif/override endpoint/kunci API/tambah/hapus,
 * dan log ringkas per tahap resolusi. Semua perubahan lokal (tidak pernah diunggah).
 */
class RegistryScreen : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var engine: DownloadEngine
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private lateinit var logView: TextView
    private lateinit var sample: EditText
    private val results = HashMap<String, String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Registry & API chain"
        engine = DownloadEngine.get(this)

        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Registry & API chain"))
        root.addView(Ui.body(this, "Provider dicoba berurutan dari atas. Registry Raw → cache lokal → daftar bawaan. Layanan pihak ketiga bisa berubah/mati; tautan Anda terkirim ke server yang dicoba. Perubahan di layar ini hanya tersimpan di perangkat."))

        status = TextView(this).apply { textSize = 13f; setPadding(0, Ui.dp(this@RegistryScreen, 8), 0, Ui.dp(this@RegistryScreen, 8)) }
        root.addView(status)
        root.addView(Ui.button(this, "Sync Raw Registry") { syncNow() })

        sample = EditText(this).apply {
            hint = "Tautan contoh untuk tes (kosong = otomatis per platform)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        root.addView(sample)
        root.addView(Ui.button(this, "Tes ping semua yang aktif") { testAll() })
        root.addView(Ui.button(this, "+ Tambah provider") { showAddDialog() })
        root.addView(Ui.button(this, "Pulihkan provider yang dihapus") { engine.registryEditor.restoreRemoved(); render() })
        root.addView(Ui.button(this, "Reset urutan & override") { confirmReset() })

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)

        root.addView(Ui.title(this, "Log resolusi"))
        logView = TextView(this).apply { textSize = 11f; setTextIsSelectable(true) }
        root.addView(logView)
        root.addView(Ui.button(this, "Muat ulang log") { renderLog() })
        root.addView(Ui.button(this, "Salin log (disamarkan)") {
            com.vails.core.ui.VailsToast.show(this, if (DiagLog.copySanitized(this)) "Log disalin" else "Gagal menyalin")
        })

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
        val eff = engine.rawRegistry.effective()
        val s = eff.status
        status.text = buildString {
            append("Sumber: ").append(s.origin.label).append(" · ").append(s.providerCount).append(" provider dasar")
            s.fetchedAt?.let { append("\nTerakhir sinkron: ").append(age(it)) }
            s.etag?.let { append(" · ETag ").append(it.take(14)) }
            val url = engine.settingsStore.load().registryUrl
            append("\nURL: ").append(if (url.isBlank()) "(belum diatur — Settings → Downloader)" else url)
            s.lastError?.let { append("\n⚠ Sinkron terakhir gagal: ").append(it) }
            if (s.rejected.isNotEmpty()) append("\n⚠ ").append(s.rejected.size).append(" entri registry ditolak: ").append(s.rejected.take(2).joinToString("; "))
            eff.warnings.take(2).forEach { append("\n⚠ ").append(it) }
            if (eff.removedCount > 0) append("\n").append(eff.removedCount).append(" provider disembunyikan")
        }
        list.removeAllViews()
        val all = engine.chain.providers()
        val order = all.filter { !it.id.startsWith("legacy-") }.map { it.id }
        if (all.isEmpty()) list.addView(Ui.body(this, "Tidak ada provider. Sinkronkan registry atau tambah sendiri."))
        all.forEachIndexed { i, d -> list.addView(row(i, d, order, eff.overridden)) }
        renderLog()
    }

    private fun renderLog() {
        val lines = DiagLog.snapshot().filter { " resolve" in it || "[resolve" in it || "resolve " in it || "registry" in it }.takeLast(40)
        logView.text = if (lines.isEmpty()) "(belum ada — mulai satu unduhan atau tekan Tes ping)" else lines.joinToString("\n")
    }

    private fun row(index: Int, d: ProviderDescriptor, order: List<String>, overridden: Set<String>): LinearLayout {
        val legacy = d.id.startsWith("legacy-")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(this@RegistryScreen, 8), 0, Ui.dp(this@RegistryScreen, 8))
        }
        val tags = buildString {
            append(" [").append(if (d.adapter == AdapterType.GENERIC_JSON_MEDIA) "JSON" else d.adapter.name.removeSuffix("_V1").lowercase()).append("]")
            if (d.platforms.isNotEmpty()) append(" [").append(d.platforms.sorted().joinToString(",")).append("]")
            append(" ·").append(if (legacy) "Settings" else d.source.label)
            if (d.id in overridden) append("*")
        }
        box.addView(IconTextView(this).apply { text = "${index + 1}. ${if (d.enabled) "●" else "○"} ${d.name}$tags"; textSize = 15f })
        val detail = if (d.adapter == AdapterType.DIRECT_HTTP) "host: ${d.hosts.sorted().joinToString(", ")}" else d.endpoint
        box.addView(TextView(this).apply { text = detail.take(130); textSize = 11f; alpha = 0.7f })
        if (d.notes.isNotBlank()) box.addView(TextView(this).apply { text = d.notes; textSize = 11f; alpha = 0.6f })
        box.addView(TextView(this).apply { text = healthLine(d); textSize = 12f })
        results[d.id]?.let { box.addView(IconTextView(this).apply { text = "Tes: $it"; textSize = 12f }) }

        fun small(label: String, onClick: () -> Unit): Button = Ui.button(this, label, onClick).apply {
            minWidth = 0; minimumWidth = 0
            setPadding(Ui.dp(this@RegistryScreen, 10), 0, Ui.dp(this@RegistryScreen, 10), 0)
        }
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START }
        if (!legacy) {
            bar.addView(small(if (d.enabled) "Matikan" else "Aktifkan") { engine.registryEditor.setEnabled(d.id, !d.enabled); render() })
            bar.addView(Ui.iconButton(this, com.vails.core.R.drawable.ic_arrow_up, "Naikkan") { engine.registryEditor.move(d.id, -1, order); render() })
            bar.addView(Ui.iconButton(this, com.vails.core.R.drawable.ic_arrow_down, "Turunkan") { engine.registryEditor.move(d.id, +1, order); render() })
        }
        bar.addView(small("Tes") { testOne(d) })
        box.addView(bar)
        if (!legacy) {
            val bar2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.START }
            if (d.adapter != AdapterType.DIRECT_HTTP) {
                bar2.addView(small("Endpoint") { showEndpointDialog(d) })
                bar2.addView(small(if (d.apiKey.isBlank()) "Kunci API" else "Kunci API ✓") { showKeyDialog(d) })
            }
            bar2.addView(small("Hapus") { engine.registryEditor.remove(d.id); render() })
            box.addView(bar2)
        }
        return box
    }

    private fun healthLine(d: ProviderDescriptor): String {
        val h = engine.health.get(d.id) ?: return "belum pernah dicoba"
        val cooling = engine.health.isCooling(d.id)
        val lat = if (h.lastLatencyMs >= 0) " ${h.lastLatencyMs}ms" else ""
        val state = when {
            cooling -> "⏸ cooldown ${((h.cooldownUntil - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)} mnt"
            h.consecutiveFail > 0 -> "✗ gagal ${h.consecutiveFail}x"
            h.okCount > 0 -> "✓ sehat"
            else -> "·"
        }
        return "$state$lat · ${h.okCount} ok / ${h.failCount} gagal" + (h.lastMessage?.let { " · ${it.take(60)}" } ?: "")
    }

    private fun age(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000L
        return when {
            m < 1 -> "baru saja"
            m < 60 -> "$m mnt lalu"
            m < 60 * 48 -> "${m / 60} jam lalu"
            else -> "${m / 1440} hari lalu"
        }
    }

    // ------------------------------------------------------------------ aksi

    private fun syncNow() {
        status.text = "Menyinkronkan…"
        worker.execute {
            val r = engine.rawRegistry.sync(force = true, token = CancelToken())
            runOnUiThread {
                com.vails.core.ui.VailsToast.show(this, "${r.outcome}: ${r.message}".take(120))
                render()
            }
        }
    }

    private fun testOne(d: ProviderDescriptor) {
        results[d.id] = "…"
        render()
        val s = sample.text.toString().trim().ifEmpty { null }
        worker.execute {
            val r = engine.chain.probe(d, s, CancelToken())
            runOnUiThread {
                results[d.id] = (if (r.ok) "✓ " else "✗ ") + r.message + " (${r.latencyMs}ms)"
                if (!isFinishing) render()
            }
        }
    }

    private fun testAll() {
        val s = sample.text.toString().trim().ifEmpty { null }
        val targets = engine.chain.providers().filter { it.enabled }
        targets.forEach { results[it.id] = "…" }
        render()
        worker.execute {
            for (d in targets) {
                val r = engine.chain.probe(d, s, CancelToken())
                runOnUiThread { results[d.id] = (if (r.ok) "✓ " else "✗ ") + r.message + " (${r.latencyMs}ms)"; if (!isFinishing) render() }
            }
        }
    }

    private fun confirmReset() {
        VailsDialog.Builder(this).setTitle("Reset urutan & override?")
            .setMessage("Menghapus urutan buatan sendiri dan override endpoint/aktif/kunci pada provider registry. Provider tambahan sendiri tidak dihapus.")
            .setPositiveButton("Reset") { _, _ -> engine.registryEditor.resetOverrides(); render() }
            .setNegativeButton("Batal", null).show()
    }

    private fun showEndpointDialog(d: ProviderDescriptor) {
        val input = EditText(this).apply { setText(d.endpoint); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        VailsDialog.Builder(this).setTitle("Override endpoint — ${d.name}")
            .setMessage("Hanya https, host publik, tanpa IP/localhost. Template boleh memuat {url} {id} {user}; {rawurl} hanya di query.")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ ->
                val err = engine.registryEditor.setEndpoint(d.id, d.adapter, input.text.toString())
                if (err != null) com.vails.core.ui.VailsToast.show(this, "Ditolak: $err")
                render()
            }
            .setNeutralButton("Kembali ke asli") { _, _ -> engine.registryEditor.setEndpoint(d.id, d.adapter, null); render() }
            .setNegativeButton("Batal", null).show()
    }

    private fun showKeyDialog(d: ProviderDescriptor) {
        val input = EditText(this).apply { setText(d.apiKey); setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        VailsDialog.Builder(this).setTitle("Kunci API — ${d.name}")
            .setMessage("Disimpan lokal di perangkat; hanya dikirim ke endpoint provider ini (header Authorization).")
            .setView(input)
            .setPositiveButton("Simpan") { _, _ -> engine.registryEditor.setApiKey(d.id, input.text.toString()); render() }
            .setNegativeButton("Batal", null).show()
    }

    private fun showAddDialog() {
        val pad = Ui.dp(this, 16)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad / 2, pad, 0) }
        val name = EditText(this).apply { hint = "Nama"; setSingleLine() }
        val kinds = listOf("JSON generik (GET)", "JSON generik (POST form)", "Cobalt (POST JSON)")
        val kind = com.vails.core.ui.VailsSpinner(this).apply { adapter = ArrayAdapter(this@RegistryScreen, android.R.layout.simple_spinner_dropdown_item, kinds) }
        val endpoint = EditText(this).apply { hint = "https://host/api?url={url}"; setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI }
        val platforms = EditText(this).apply { hint = "Platform (mis. instagram,tiktok) — kosong = semua"; setSingleLine() }
        listOf(name, kind, endpoint, platforms).forEach { box.addView(it) }
        VailsDialog.Builder(this).setTitle("Tambah provider").setView(box)
            .setPositiveButton("Tambah") { _, _ ->
                val adapter = if (kind.selectedItemPosition == 2) AdapterType.COBALT_V1 else AdapterType.GENERIC_JSON_MEDIA
                val mode = when (kind.selectedItemPosition) { 1 -> RequestMode.POST_FORM; 2 -> RequestMode.POST_JSON; else -> RequestMode.GET }
                val n = name.text.toString().trim()
                val id = "user-" + n.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(30).ifEmpty { System.currentTimeMillis().toString(36) }
                val d = ProviderDescriptor(
                    id = id, name = n.ifEmpty { id }, adapter = adapter, endpoint = endpoint.text.toString().trim(), mode = mode,
                    platforms = platforms.text.toString().split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
                    priority = -100, source = ProviderSource.USER,
                )
                val err = engine.registryEditor.add(d, engine.chain.providers().mapTo(HashSet()) { it.id })
                if (err != null) com.vails.core.ui.VailsToast.show(this, "Ditolak: $err")
                render()
            }
            .setNegativeButton("Batal", null).show()
    }
}
