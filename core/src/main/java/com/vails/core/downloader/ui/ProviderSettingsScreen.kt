package com.vails.core.downloader.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import com.vails.contract.TermuxBridgeFactory
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.provider.Availability
import com.vails.core.downloader.provider.BackupEndpointProvider
import com.vails.core.downloader.provider.EndpointSpec
import com.vails.core.downloader.provider.ConfigurableApiProvider
import com.vails.core.downloader.provider.ProviderMode
import com.vails.core.downloader.provider.ProviderSettings
import com.vails.core.downloader.provider.PickerMode
import com.vails.core.downloader.registry.RegistryValidator
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/**
 * Settings → Downloader: pilih provider otomatis/manual, atur endpoint API (baseUrl, API key, kualitas),
 * uji endpoint, dan lihat status tiap provider beserta alasannya bila belum siap.
 */
class ProviderSettingsScreen : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var engine: DownloadEngine
    private lateinit var modeGroup: RadioGroup
    private lateinit var manualGroup: RadioGroup
    private lateinit var manualLabel: TextView
    private lateinit var baseUrl: EditText
    private lateinit var apiKey: EditText
    private lateinit var quality: Spinner
    private lateinit var audioOnly: Switch
    private lateinit var bridgeSwitch: Switch
    private lateinit var endpoints: EditText
    private lateinit var bridgeDir: EditText
    private lateinit var registryUrl: EditText
    private lateinit var registryTtl: EditText
    private lateinit var registryAuto: Switch
    private lateinit var registryAnyHost: Switch
    private lateinit var registryInfo: TextView
    private lateinit var pickerMode: Spinner
    private lateinit var systemFallback: Switch
    private lateinit var bridgeInfo: TextView
    private lateinit var statusBox: TextView
    private lateinit var testResult: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Provider Downloader"
        engine = DownloadEngine.get(this)
        val s = engine.settingsStore.load()

        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Provider Downloader"))
        root.addView(Ui.body(this, "Tanpa Termux pun unduhan berkas langsung tetap jalan. API dan Termux Bridge bersifat opsional."))

        // --- mode
        root.addView(Ui.body(this, "Pemilihan provider"))
        modeGroup = RadioGroup(this).apply {
            addView(radio(ID_AUTO, "Otomatis (coba berurutan, pilih yang cocok)"))
            addView(radio(ID_MANUAL, "Manual (hanya provider pilihan saya)"))
            check(if (s.mode == ProviderMode.AUTO) ID_AUTO else ID_MANUAL)
            setOnCheckedChangeListener { _, _ -> refreshManualVisibility() }
        }
        root.addView(modeGroup)

        manualLabel = Ui.body(this, "Provider manual")
        manualGroup = RadioGroup(this)
        engine.providers.all().forEachIndexed { i, p ->
            manualGroup.addView(radio(BASE_PROVIDER_ID + i, p.label).also { it.tag = p.id })
        }
        val selIdx = engine.providers.all().indexOfFirst { it.id == s.manualProviderId }.coerceAtLeast(0)
        manualGroup.check(BASE_PROVIDER_ID + selIdx)
        root.addView(manualLabel)
        root.addView(manualGroup)

        // --- API
        root.addView(Ui.body(this, "Endpoint API (gaya Cobalt) — wajib https://"))
        baseUrl = EditText(this).apply {
            hint = "https://api.contoh.com/"
            setText(s.apiBaseUrl)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        apiKey = EditText(this).apply {
            hint = "API key (opsional)"
            setText(s.apiKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        quality = com.vails.core.ui.VailsSpinner(this).apply {
            adapter = ArrayAdapter(this@ProviderSettingsScreen, android.R.layout.simple_spinner_dropdown_item, ProviderSettings.QUALITIES)
            setSelection(ProviderSettings.QUALITIES.indexOf(s.videoQuality).coerceAtLeast(0))
        }
        audioOnly = Switch(this).apply { text = "Hanya audio"; isChecked = s.audioOnly }
        root.addView(baseUrl)
        root.addView(apiKey)
        root.addView(Ui.body(this, "Kualitas video maksimum"))
        root.addView(quality)
        root.addView(audioOnly)
        root.addView(Ui.body(this, "Kosongkan endpoint untuk menonaktifkan API. API key hanya dikirim ke endpoint di atas dan disimpan lokal di perangkat ini."))

        // --- endpoint cadangan (prioritas 2)
        root.addView(Ui.body(this, "Endpoint cadangan — satu per baris, dicoba berurutan. # = nonaktif · tiktok| / instagram| / facebook| / x| / youtube| = khusus platform · post| = kirim POST form · {url} = tautan media."))
        endpoints = EditText(this).apply {
            hint = "tiktok|post|https://www.tikwm.com/api/?url={url}&hd=1"
            setText(s.backupEndpoints)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_URI
            minLines = 3
            setHorizontallyScrolling(true)
        }
        root.addView(endpoints)
        root.addView(Ui.button(this, "API Endpoints… (tambah · urutkan · tes)") {
            startActivityForResult(
                Intent(this, EndpointManagerScreen::class.java).putExtra(EndpointManagerScreen.EXTRA_LINES, endpoints.text.toString()),
                REQ_ENDPOINTS,
            )
        })
        root.addView(Ui.button(this, "Pulihkan daftar default") { endpoints.setText(EndpointSpec.DEFAULT_LINES) })

        // --- Registry provider (GitHub Raw) + carousel + fallback sistem
        root.addView(Ui.body(this, "Registry provider (GitHub Raw) — daftar API diambil dari berkas JSON di repo Anda (data saja, bukan kode), disimpan sebagai cache ber-ETag agar tetap jalan offline. Kosong = pakai daftar bawaan. Contoh: https://raw.githubusercontent.com/<pemilik>/<repo>/main/release/providers.json"))
        registryUrl = EditText(this).apply {
            hint = "https://raw.githubusercontent.com/…/providers.json"
            setText(s.registryUrl)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        registryTtl = EditText(this).apply {
            hint = "TTL cache (jam, 1–168)"
            setText(s.registryTtlHours.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
        }
        registryAuto = Switch(this).apply { text = "Sinkron otomatis saat TTL habis"; isChecked = s.registryAutoSync }
        registryAnyHost = Switch(this).apply { text = "Izinkan host selain GitHub Raw (tidak disarankan)"; isChecked = s.registryAllowAnyHost }
        registryInfo = Ui.body(this, "")
        root.addView(registryUrl)
        root.addView(registryTtl)
        root.addView(registryAuto)
        root.addView(registryAnyHost)
        root.addView(Ui.button(this, "Sync Raw Registry") { syncRegistry() })
        root.addView(registryInfo)
        root.addView(Ui.button(this, "Daftar provider · tes ping · log resolusi…") { startActivity(Intent(this, RegistryScreen::class.java)) })
        root.addView(Ui.body(this, "Carousel / picker (Instagram, TikTok foto, dll.)"))
        pickerMode = com.vails.core.ui.VailsSpinner(this).apply {
            adapter = ArrayAdapter(this@ProviderSettingsScreen, android.R.layout.simple_spinner_dropdown_item, PickerMode.values().map { it.label })
            setSelection(s.pickerMode.ordinal)
        }
        root.addView(pickerMode)
        systemFallback = Switch(this).apply { text = "Jalur terakhir otomatis: Android DownloadManager (default MATI)"; isChecked = s.autoSystemFallback }
        root.addView(systemFallback)
        root.addView(Ui.body(this, "Bila semua provider gagal permanen dan URL media langsung diketahui, serahkan ke DownloadManager sistem (tanpa verifikasi SHA/ZipGuard). 'Buka di browser' (ACTION_VIEW) tetap manual lewat menu item karena Android 10+ memblokirnya dari latar belakang."))

        // --- Termux Bridge manual (prioritas 3)
        bridgeSwitch = Switch(this).apply {
            text = "Termux Bridge manual (default MATI)"
            isChecked = s.bridgeEnabled
        }
        root.addView(bridgeSwitch)
        root.addView(Ui.body(this, "Nyalakan hanya jika worker Termux sudah berjalan (lihat docs/BRIDGE.md). Dipakai setelah API utama & cadangan gagal; batas tunggu 10 menit."))
        root.addView(Ui.body(this, "Folder bridge (kosong = bawaan aplikasi). Android 11+: Termux tidak bisa membaca folder bawaan, pakai folder bersama, mis. ${TermuxBridgeFactory.SUGGESTED_SHARED_DIR}"))
        bridgeDir = EditText(this).apply {
            hint = TermuxBridgeFactory.SUGGESTED_SHARED_DIR
            setText(s.bridgeDir)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
        }
        root.addView(bridgeDir)
        root.addView(Ui.button(this, "Pakai folder bersama yang disarankan") { bridgeDir.setText(TermuxBridgeFactory.SUGGESTED_SHARED_DIR); refreshBridgeInfo() })
        root.addView(Ui.button(this, "Beri izin Akses semua file (Android 11+)") { openAllFilesAccess() })
        root.addView(Ui.button(this, "Buat folder & tes bridge") { testBridgeDir() })
        root.addView(Ui.button(this, "Status & watchdog Bridge… (heartbeat · job · batal · impor)") { showBridgeWatchdog() })
        bridgeInfo = Ui.body(this, "")
        root.addView(bridgeInfo)

        root.addView(Ui.button(this, "Simpan") { save() })
        root.addView(Ui.button(this, "Tes endpoint API utama") { testEndpoint() })
        root.addView(Ui.button(this, "Tes endpoint cadangan (TikTok contoh)") { testBackup() })
        root.addView(Ui.button(this, "Tes jalur TikTok langsung (tanpa API)") { testTikTokWeb() })
        root.addView(Ui.button(this, "Dry-Run provider (uji resolve, tanpa unduh)…") { dryRunForm() })
        root.addView(Ui.button(this, "Batas waktu & percobaan ulang per provider…") { policyForm() })
        testResult = Ui.body(this, "")
        root.addView(testResult)

        // --- status
        root.addView(Ui.body(this, "Status provider"))
        statusBox = Ui.body(this, "")
        root.addView(statusBox)

        setContentView(scroll)
        ThemeManager.bind(this, scroll)
        refreshManualVisibility()
        refreshStatus()
        refreshBridgeInfo()
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_ENDPOINTS && resultCode == RESULT_OK) {
            data?.getStringExtra(EndpointManagerScreen.EXTRA_LINES)?.let { endpoints.setText(it) }
            refreshStatus()
        }
    }

    override fun onDestroy() {
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun radio(id: Int, text: String) = RadioButton(this).apply {
        this.id = id
        this.text = text
    }

    private fun refreshManualVisibility() {
        val manual = modeGroup.checkedRadioButtonId == ID_MANUAL
        val v = if (manual) View.VISIBLE else View.GONE
        manualLabel.visibility = v
        manualGroup.visibility = v
    }

    private fun form(): ProviderSettings {
        val manualId = manualGroup.findViewById<RadioButton>(manualGroup.checkedRadioButtonId)?.tag as? String
        return ProviderSettings(
            mode = if (modeGroup.checkedRadioButtonId == ID_MANUAL) ProviderMode.MANUAL else ProviderMode.AUTO,
            manualProviderId = manualId,
            apiBaseUrl = baseUrl.text.toString().trim(),
            apiKey = apiKey.text.toString().trim(),
            videoQuality = quality.selectedItem as? String ?: "1080",
            audioOnly = audioOnly.isChecked,
            bridgeEnabled = bridgeSwitch.isChecked,
            backupEndpoints = endpoints.text.toString().trim(),
            bridgeDir = bridgeDir.text.toString().trim(),
            registryUrl = registryUrl.text.toString().trim(),
            registryTtlHours = (registryTtl.text.toString().trim().toIntOrNull() ?: 6).coerceIn(1, 168),
            registryAutoSync = registryAuto.isChecked,
            registryAllowAnyHost = registryAnyHost.isChecked,
            pickerMode = PickerMode.values().getOrElse(pickerMode.selectedItemPosition) { PickerMode.ALL_MEDIA },
            autoSystemFallback = systemFallback.isChecked,
        )
    }

    /** Simpan lalu sinkron registry Raw (jaringan di thread latar; hasil + status cache ditampilkan). */
    private fun syncRegistry() {
        val f = form()
        if (f.registryUrl.isNotBlank()) {
            RegistryValidator.validateRegistryUrl(f.registryUrl, f.registryAllowAnyHost)?.let { registryInfo.text = "URL registry ditolak: $it"; return }
        }
        engine.settingsStore.save(f)
        registryInfo.text = "Menyinkronkan…"
        worker.execute {
            val r = engine.rawRegistry.sync(force = true, token = CancelToken())
            val st = engine.rawRegistry.effective().status
            runOnUiThread {
                registryInfo.text = "${if (r.ok) "✓" else "✗"} ${r.message}" +
                    (if (r.rejected.isNotEmpty()) "\n⚠ ${r.rejected.size} entri ditolak: ${r.rejected.take(2).joinToString("; ")}" else "") +
                    "\nSumber aktif: ${st.origin.label} · ${st.providerCount} provider · ${r.tookMs}ms"
                refreshStatus()
            }
        }
    }

    private fun save() {
        val f = form()
        f.apiBaseUrlError()?.let {
            toast("Endpoint tidak valid: $it")
            return
        }
        val parsed = EndpointSpec.parse(f.backupEndpoints)
        if (parsed.errors.isNotEmpty()) {
            toast(parsed.errors.first())
            return
        }
        if (f.registryUrl.isNotBlank()) {
            RegistryValidator.validateRegistryUrl(f.registryUrl, f.registryAllowAnyHost)?.let {
                toast("URL registry: $it")
                return
            }
        }
        TermuxBridgeFactory.customDirError(f.bridgeDir)?.let {
            toast("Folder bridge: $it")
            return
        }
        engine.settingsStore.save(f)
        toast("Tersimpan")
        refreshStatus()
    }

    private fun testBackup() {
        val f = form()
        val parsed = EndpointSpec.parse(f.backupEndpoints)
        if (parsed.errors.isNotEmpty()) { testResult.text = parsed.errors.joinToString("\n"); return }
        testResult.text = "Menguji endpoint cadangan…"
        val provider = BackupEndpointProvider(HttpTransport(), { f })
        worker.execute {
            val lines = provider.probeAll(SAMPLE_TIKTOK, CancelToken())
            runOnUiThread { testResult.text = lines.joinToString("\n") }
        }
    }

    /** Diagnostik: apakah HP ini bisa membaca halaman TikTok langsung (tahap resolve saja, tidak mengunduh). */
    private fun testTikTokWeb() {
        testResult.text = "Menguji jalur TikTok langsung…"
        val provider = com.vails.core.downloader.provider.TikTokWebProvider(HttpTransport())
        worker.execute {
            val opts = com.vails.core.downloader.provider.ProviderOptions(com.vails.core.downloader.DownloadTarget.MEDIA)
            val text = when (val r = provider.resolve(SAMPLE_TIKTOK, opts, CancelToken())) {
                is com.vails.core.downloader.provider.ResolveResult.Resolved ->
                    "✓ TikTok langsung: alamat media ditemukan" + (r.note?.let { " ($it)" } ?: "") + " · ${r.alternates.size} cadangan"
                is com.vails.core.downloader.provider.ResolveResult.Unsupported -> "✗ ${r.reason}"
                is com.vails.core.downloader.provider.ResolveResult.Failed -> "✗ ${r.message}"
                com.vails.core.downloader.provider.ResolveResult.Interrupted -> "dibatalkan"
            }
            runOnUiThread { testResult.text = text }
        }
    }

    private fun testEndpoint() {
        val f = form()
        f.apiBaseUrlError()?.let {
            testResult.text = "Endpoint tidak valid: $it"
            return
        }
        testResult.text = "Menguji…"
        val provider = ConfigurableApiProvider(HttpTransport(), { f })
        worker.execute {
            val r = provider.probe(CancelToken())
            runOnUiThread { testResult.text = (if (r.ok) "✓ " else "✗ ") + r.message }
        }
    }

    private fun refreshBridgeInfo() {
        val dir = bridgeDir.text.toString().trim()
        val err = TermuxBridgeFactory.customDirError(dir)
        val effective = TermuxBridgeFactory.resolveDir(this, dir)
        bridgeInfo.text = buildString {
            if (err != null) append("⚠ ").append(err).append("\n")
            append("Folder dipakai: ").append(effective.path)
            append("\nDi Termux: VAILS_BRIDGE=\"").append(effective.path).append("\" bash vails-worker.sh")
            if (TermuxBridgeFactory.needsAllFilesAccess(this@ProviderSettingsScreen, dir)) append("\n⚠ Izin Akses semua file belum diberikan.")
        }
    }

    private fun openAllFilesAccess() {
        if (Build.VERSION.SDK_INT < 30) { toast("Android 10 ke bawah: cukup izin penyimpanan Termux"); return }
        val pkg = Uri.parse("package:$packageName")
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e2: Exception) { toast("Tidak bisa membuka pengaturan izin") }
        }
    }

    private fun testBridgeDir() {
        val dir = bridgeDir.text.toString().trim()
        refreshBridgeInfo()
        TermuxBridgeFactory.customDirError(dir)?.let { testResult.text = "✗ $it"; return }
        val b = TermuxBridgeFactory.create(this, dir)
        val reason = b.unavailableReason()
        testResult.text = if (reason == null) "✓ Folder siap: inbox ${b.inbox.path}\noutbox ${b.outbox.path}\nJalankan worker di Termux dengan VAILS_BRIDGE di atas."
        else "✗ $reason" + if (TermuxBridgeFactory.needsAllFilesAccess(this, dir)) "\n→ Beri izin Akses semua file dulu." else ""
    }

    override fun onResume() {
        super.onResume()
        if (::bridgeDir.isInitialized) refreshBridgeInfo()
    }

    private fun refreshStatus() {
        statusBox.text = engine.providers.statuses().joinToString("\n") { st ->
            val state = when (val a = st.availability) {
                Availability.Ready -> "siap"
                is Availability.NotReady -> "belum siap — ${a.reason}"
            }
            "• ${st.provider.label}: $state"
        }
    }


    // ------------------------------------------------------------------ 1.2.2 part 9

    /** Batas waktu resolve + percobaan ulang per provider (tersimpan lokal; 0 = perilaku bawaan). */
    private fun policyForm() {
        val all = engine.providers.all()
        val sheet = com.vails.core.ui.VailsInputSheet(this, "Batas waktu & percobaan ulang")
        all.forEach { p ->
            val cur = engine.policyStore.get(p.id)
            sheet.field("${p.label} — batas waktu resolve (dtk; 0 = bawaan, 5–120)", cur.timeoutSec.toString())
            sheet.field("${p.label} — percobaan ulang (0–3)", cur.retries.toString())
        }
        sheet.show("Simpan") { v ->
            val parsed = all.indices.map { i -> v[i * 2].toIntOrNull() to v[i * 2 + 1].toIntOrNull() }
            for ((i, pair) in parsed.withIndex()) {
                com.vails.core.downloader.provider.ProviderPolicy.validate(pair.first, pair.second)?.let { return@show "${all[i].label}: $it" }
            }
            all.forEachIndexed { i, p ->
                engine.policyStore.put(p.id, com.vails.core.downloader.provider.ProviderPolicy(parsed[i].first ?: 0, parsed[i].second ?: 0))
            }
            toast("Kebijakan provider tersimpan")
            null
        }
    }

    /** Dry-Run: resolve saja untuk tautan contoh dengan pengaturan TERSIMPAN (tekan Simpan dulu bila baru mengubah). */
    private fun dryRunForm() {
        com.vails.core.ui.VailsInputSheet(this, "Dry-Run provider")
            .field("Tautan contoh (https)", SAMPLE_TIKTOK)
            .show("Jalankan") { v ->
                val url = v[0]
                com.vails.core.downloader.UrlRules.validate(url)?.let { return@show it }
                runDryRun(url)
                null
            }
    }

    private fun runDryRun(url: String) {
        val s = engine.settingsStore.load()
        val opts = com.vails.core.downloader.provider.ProviderOptions(com.vails.core.downloader.DownloadTarget.MEDIA, s.videoQuality, s.audioOnly)
        testResult.text = "Dry-Run berjalan…"
        worker.execute {
            val reports = com.vails.core.downloader.provider.ProviderDryRun.runPlan(
                engine.providers, url, opts, { id -> engine.policyStore.get(id) }, CancelToken(),
            )
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val ok = reports.count { it.ok }
                testResult.text = "Dry-Run selesai: $ok dari ${reports.size} provider menemukan alamat media (tidak ada yang diunduh)."
                val sheet = com.vails.core.ui.VailsSheet(this, "Hasil Dry-Run")
                sheet.text(com.vails.core.downloader.provider.ProviderDryRun.format(reports), 13f)
                sheet.button("Tutup") {}
                sheet.show()
            }
        }
    }

    private fun showBridgeWatchdog() {
        val dir = bridgeDir.text.toString().trim()
        TermuxBridgeFactory.customDirError(dir)?.let { toast("Folder bridge: $it", com.vails.core.ui.Severity.DANGER); return }
        val bridge = TermuxBridgeFactory.create(this, dir)
        val wd = com.vails.contract.BridgeWatchdog(bridge)
        worker.execute {
            val rep = wd.report()
            runOnUiThread { if (!isDestroyed) renderWatchdog(bridge, wd, rep) }
        }
    }

    private fun renderWatchdog(bridge: com.vails.contract.TermuxBridge, wd: com.vails.contract.BridgeWatchdog, rep: com.vails.contract.BridgeReport) {
        val sheet = com.vails.core.ui.VailsSheet(this, "Bridge Watchdog")
        val head = when (rep.health) {
            com.vails.contract.BridgeHealth.ALIVE -> "● Worker hidup"
            com.vails.contract.BridgeHealth.STALE -> "◐ Worker tidak terdengar"
            com.vails.contract.BridgeHealth.NO_WORKER -> "○ Belum ada tanda hidup worker"
            com.vails.contract.BridgeHealth.NO_TERMUX -> "✗ Termux tidak terpasang"
            com.vails.contract.BridgeHealth.FOLDER_ERROR -> "✗ Folder bridge bermasalah"
        }
        sheet.text(head + (rep.heartbeatAgeMs?.let { " · ${it / 1000} dtk lalu" } ?: ""), 15f)
        rep.reason?.let { sheet.text(it, 13f) }
        if (rep.jobs.isEmpty()) sheet.text("Tidak ada job di folder bridge.", 13f)
        rep.jobs.take(8).forEach { j ->
            val st = j.state?.wire ?: "menunggu"
            sheet.text(
                "${j.jobId} · $st ${j.progress}%" + (if (j.cancelRequested) " · batal diminta" else "") +
                    (if (j.message.isNotBlank()) " · ${j.message.take(80)}" else ""),
                12f,
            )
            val done = j.state == com.vails.contract.BridgeState.DONE
            val finished = done || j.state == com.vails.contract.BridgeState.ERROR
            if (done && j.outputName != null) {
                sheet.button("Impor hasil: ${j.outputName}") {
                    worker.execute {
                        val dest = java.io.File(com.vails.contract.VailsFiles.exportDir(this), "bridge-import")
                        val r = wd.importOutput(j.jobId, dest)
                        if (r is com.vails.contract.BridgeImportResult.Ok) bridge.cleanup(j.jobId)
                        runOnUiThread {
                            when (r) {
                                is com.vails.contract.BridgeImportResult.Ok -> toast("Disalin ke Export/bridge-import/${r.file.name}", com.vails.core.ui.Severity.SUCCESS)
                                is com.vails.contract.BridgeImportResult.Failed -> toast("Impor gagal: ${r.reason}", com.vails.core.ui.Severity.DANGER)
                            }
                        }
                    }
                }
            }
            if (!finished && !j.cancelRequested) {
                sheet.button("Batalkan job …${j.jobId.takeLast(6)}") {
                    if (wd.requestCancel(j.jobId)) toast("Permintaan batal ditulis", com.vails.core.ui.Severity.WARNING)
                    else toast("Tidak bisa menulis penanda batal", com.vails.core.ui.Severity.DANGER)
                }
            }
        }
        sheet.button("Bersihkan job selesai / dibatalkan") {
            worker.execute {
                val n = wd.sweep()
                runOnUiThread { toast("$n job dibersihkan", com.vails.core.ui.Severity.SUCCESS) }
            }
        }
        sheet.button("Tutup") {}
        sheet.show()
    }

    private fun toast(msg: String, sev: com.vails.core.ui.Severity = com.vails.core.ui.Severity.INFO) =
        com.vails.core.ui.VailsToast.show(this, msg, sev)

    private companion object {
        const val SAMPLE_TIKTOK = "https://www.tiktok.com/@scout2015/video/6718335390845095173"
        const val REQ_ENDPOINTS = 7301
        const val ID_AUTO = 9001
        const val ID_MANUAL = 9002
        const val BASE_PROVIDER_ID = 9100
    }
}
