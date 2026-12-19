package com.vails.core

import android.app.Activity
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.ModuleId
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.contract.ModuleStatus
import com.vails.contract.TermuxBridge
import com.vails.contract.TermuxBridgeFactory
import com.vails.core.pkg.ImportScreen

class MainActivity : Activity() {

    private class Row(val module: ModuleId, val button: Int, val status: Int)

    private val rows = listOf(
        Row(ModuleId.VIEWER, R.id.btnViewer, R.id.tvStatusViewer),
        Row(ModuleId.DOWNLOADER, R.id.btnDownloader, R.id.tvStatusDownloader),
        Row(ModuleId.CONVERTER, R.id.btnConverter, R.id.tvStatusConverter),
        Row(ModuleId.EDITOR, R.id.btnEditor, R.id.tvStatusEditor),
        Row(ModuleId.ART, R.id.btnArt, R.id.tvStatusArt),
    )

    private lateinit var prefs: SharedPreferences
    private lateinit var router: ModuleRouter
    private lateinit var bridge: TermuxBridge

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("vails", MODE_PRIVATE)
        val mode = runCatching { ModuleRouter.Mode.valueOf(prefs.getString(KEY_MODE, null).orEmpty()) }
            .getOrDefault(ModuleRouter.Mode.MONOLITH)
        router = ModuleRouter(this, mode)
        bridge = TermuxBridgeFactory.create(this)

        setContentView(R.layout.activity_main)

        // Semua navigasi modul lewat ModuleRouter.
        rows.forEach { row ->
            findViewById<Button>(row.button).setOnClickListener { open(row.module) }
        }
        findViewById<Switch>(R.id.swSplit).apply {
            isChecked = mode == ModuleRouter.Mode.SPLIT
            setOnCheckedChangeListener { _, on ->
                router.mode = if (on) ModuleRouter.Mode.SPLIT else ModuleRouter.Mode.MONOLITH
                prefs.edit().putString(KEY_MODE, router.mode.name).apply()
                refresh()
            }
        }
        findViewById<Button>(R.id.btnImport).setOnClickListener {
            startActivity(Intent(this, ImportScreen::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        findViewById<TextView>(R.id.tvSubtitle).text =
            "Open-source modular media suite • mode ${router.mode.name.lowercase()}"

        for (row in rows) {
            val status = router.statusOf(row.module)
            findViewById<TextView>(row.status).apply {
                text = "● ${status.label}"
                setTextColor(getColor(colorFor(status)))
            }
        }

        val reason = bridge.unavailableReason()
        findViewById<TextView>(R.id.tvBridge).text =
            if (reason == null) "Termux Bridge: siap (inbox/outbox)"
            else "Termux Bridge: tidak tersedia ($reason) — opsional, aplikasi tetap berjalan penuh"
    }

    private fun colorFor(status: ModuleStatus): Int = when (status) {
        ModuleStatus.AVAILABLE -> R.color.vails_ok
        ModuleStatus.PLACEHOLDER -> R.color.vails_warn
        ModuleStatus.NOT_INSTALLED -> R.color.vails_bad
    }

    private fun open(module: ModuleId) {
        when (val result = router.route(module)) {
            is ModuleResult.Launched -> Unit
            is ModuleResult.Success -> toast(result.message)
            is ModuleResult.NotInstalled -> toast("${result.module.displayName} belum terpasang (mode split)")
            is ModuleResult.Failure -> toast(result.reason)
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val KEY_MODE = "router_mode"
    }
}
