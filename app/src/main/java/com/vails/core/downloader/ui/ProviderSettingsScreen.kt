package com.vails.core.downloader.ui

import android.app.Activity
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
import android.widget.Toast
import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.provider.Availability
import com.vails.core.downloader.provider.ConfigurableApiProvider
import com.vails.core.downloader.provider.ProviderMode
import com.vails.core.downloader.provider.ProviderSettings
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.util.concurrent.Executors

/**
 * Settings → Downloader: pilih provider otomatis/manual, atur endpoint API (baseUrl, API key, kualitas),
 * uji endpoint, dan lihat status tiap provider beserta alasannya bila belum siap.
 */
class ProviderSettingsScreen : Activity() {

    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var engine: DownloadEngine
    private lateinit var modeGroup: RadioGroup
    private lateinit var manualGroup: RadioGroup
    private lateinit var manualLabel: TextView
    private lateinit var baseUrl: EditText
    private lateinit var apiKey: EditText
    private lateinit var quality: Spinner
    private lateinit var audioOnly: Switch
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
        quality = Spinner(this).apply {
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

        root.addView(Ui.button(this, "Simpan") { save() })
        root.addView(Ui.button(this, "Tes endpoint") { testEndpoint() })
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
        )
    }

    private fun save() {
        val f = form()
        f.apiBaseUrlError()?.let {
            toast("Endpoint tidak valid: $it")
            return
        }
        engine.settingsStore.save(f)
        toast("Tersimpan")
        refreshStatus()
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

    private fun refreshStatus() {
        statusBox.text = engine.providers.statuses().joinToString("\n") { st ->
            val state = when (val a = st.availability) {
                Availability.Ready -> "siap"
                is Availability.NotReady -> "belum siap — ${a.reason}"
            }
            "• ${st.provider.label}: $state"
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private companion object {
        const val ID_AUTO = 9001
        const val ID_MANUAL = 9002
        const val BASE_PROVIDER_ID = 9100
    }
}
