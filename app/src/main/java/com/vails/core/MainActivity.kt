package com.vails.core

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleRouter
import com.vails.contract.ModuleStatus
import com.vails.contract.TermuxBridge
import com.vails.contract.TermuxBridgeFactory
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadStatus
import com.vails.core.downloader.DownloaderPanel
import com.vails.core.pkg.ImportScreen
import com.vails.core.ui.DualEdgeDrawerLayout
import com.vails.core.ui.DualEdgeDrawerLayout.Side
import com.vails.core.ui.Ui
import android.content.res.ColorStateList

/**
 * Beranda Vails. Modul default = Downloader (panel inline).
 *
 * Batas arsitektur: Activity ini bagian dari core/ dan memanggil modul lain
 * (Viewer, Converter, Editor, Art) HANYA lewat [ModuleRouter]; tidak ada import dari features/.
 */
class MainActivity : Activity() {

    private class NavRow(val module: ModuleId, val row: Int, val status: Int)

    private val navRows = listOf(
        NavRow(ModuleId.DOWNLOADER, R.id.navDownloader, R.id.tvNavStatusDownloader),
        NavRow(ModuleId.VIEWER, R.id.navViewer, R.id.tvNavStatusViewer),
        NavRow(ModuleId.CONVERTER, R.id.navConverter, R.id.tvNavStatusConverter),
        NavRow(ModuleId.EDITOR, R.id.navEditor, R.id.tvNavStatusEditor),
        NavRow(ModuleId.ART, R.id.navArt, R.id.tvNavStatusArt),
    )

    /** Modul yang sedang ditampilkan di beranda. Default (dan saat ini satu-satunya inline): Downloader. */
    private val activeModule = ModuleId.DOWNLOADER

    private lateinit var router: ModuleRouter
    private lateinit var bridge: TermuxBridge
    private lateinit var drawer: DualEdgeDrawerLayout
    private lateinit var panel: DownloaderPanel
    private var queuedCount = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = RouterPrefs.load(this)
        router = ModuleRouter(this, mode)
        bridge = TermuxBridgeFactory.create(this)

        setContentView(R.layout.activity_main)
        drawer = findViewById(R.id.drawerRoot)

        // --- Konten default: Downloader
        panel = DownloaderPanel(this, router) { entries -> onQueueChanged(entries) }
        findViewById<FrameLayout>(R.id.panelHost).addView(
            panel.root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // --- Tombol ⋮ kiri/kanan (gesture tepi ditangani DualEdgeDrawerLayout)
        findViewById<View>(R.id.btnMenuLeft).setOnClickListener { drawer.openDrawer(Side.LEFT) }
        findViewById<View>(R.id.btnMenuRight).setOnClickListener { drawer.openDrawer(Side.RIGHT) }

        setUpLeftDrawer()
        setUpRightDrawer(mode)

        // Pulihkan drawer yang sedang terbuka (mis. setelah rotasi).
        savedInstanceState?.getString(STATE_DRAWER)
            ?.let { name -> runCatching { Side.valueOf(name) }.getOrNull() }
            ?.let { drawer.openDrawer(it, animate = false) }
    }

    override fun onResume() {
        super.onResume()
        panel.refresh()
        refreshStatus()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        drawer.openSide?.let { outState.putString(STATE_DRAWER, it.name) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (drawer.isOpen) drawer.closeDrawers() else super.onBackPressed()
    }

    // ------------------------------------------------------------------ drawer kiri

    private fun setUpLeftDrawer() {
        navRows.forEach { r ->
            findViewById<View>(r.row).apply {
                isActivated = r.module == activeModule
                setOnClickListener { onModuleSelected(r.module) }
            }
        }
        findViewById<View>(R.id.scPasteUrl).setOnClickListener {
            drawer.closeDrawers()
            panel.pasteFromClipboard(focus = true)
        }
        findViewById<View>(R.id.scOpenOutput).setOnClickListener {
            drawer.closeDrawers()
            // Hasil/output dibuka lewat Viewer (sumber: Downloader).
            Ui.report(this, router.route(ModuleId.VIEWER, ModulePayload(params = mapOf("source" to "output"))))
        }
        findViewById<View>(R.id.scBridgeStatus).setOnClickListener {
            drawer.closeDrawers()
            showBridgeDialog()
        }
    }

    private fun onModuleSelected(module: ModuleId) {
        drawer.closeDrawers()
        if (module == activeModule) return
        Ui.report(this, router.route(module))
    }

    // ------------------------------------------------------------------ drawer kanan

    private fun setUpRightDrawer(mode: ModuleRouter.Mode) {
        val group = findViewById<View>(R.id.settingsGroup)
        val chevron = findViewById<ImageView>(R.id.imgSettingsChevron)
        findViewById<View>(R.id.rowSettings).setOnClickListener {
            val expand = group.visibility != View.VISIBLE
            group.visibility = if (expand) View.VISIBLE else View.GONE
            chevron.rotation = if (expand) 90f else 0f
        }
        findViewById<Switch>(R.id.swSplit).apply {
            isChecked = mode == ModuleRouter.Mode.SPLIT
            setOnCheckedChangeListener { _, on ->
                router.mode = if (on) ModuleRouter.Mode.SPLIT else ModuleRouter.Mode.MONOLITH
                RouterPrefs.save(this@MainActivity, router.mode)
                refreshStatus()
            }
        }
        findViewById<View>(R.id.rowPackage).setOnClickListener {
            drawer.closeDrawers()
            startActivity(Intent(this, ImportScreen::class.java))
        }
        findViewById<View>(R.id.rowBridge).setOnClickListener {
            drawer.closeDrawers()
            showBridgeDialog()
        }
        findViewById<View>(R.id.rowAbout).setOnClickListener {
            drawer.closeDrawers()
            showAboutDialog()
        }
        findViewById<TextView>(R.id.tvAboutVersion).text = "Vails v${versionName()}"
    }

    // ------------------------------------------------------------------ status

    private fun onQueueChanged(entries: List<DownloadEntry>) {
        queuedCount = entries.count { it.status == DownloadStatus.QUEUED }
        if (::router.isInitialized && ::bridge.isInitialized) refreshSummary()
    }

    private fun refreshStatus() {
        for (r in navRows) {
            val status = router.statusOf(r.module)
            findViewById<TextView>(r.status).apply {
                text = "● ${status.label}"
                setTextColor(getColor(colorFor(status)))
            }
        }
        val reason = bridge.unavailableReason()
        findViewById<TextView>(R.id.tvBridgeShort).text = if (reason == null) "Siap" else "Tidak tersedia"
        findViewById<TextView>(R.id.tvBridgeRight).text =
            if (reason == null) "Siap (inbox/outbox)" else "Tidak tersedia · opsional"
        refreshSummary()
    }

    /** Slot header: nama modul aktif + ringkasan singkat. */
    private fun refreshSummary() {
        findViewById<TextView>(R.id.tvModuleName).text = activeModule.displayName.uppercase()
        val queue = if (queuedCount == 0) "Antrean kosong" else "$queuedCount antre"
        val bridgeText = if (bridge.unavailableReason() == null) "Bridge siap" else "Bridge off"
        findViewById<TextView>(R.id.tvModuleSummary).text =
            "$queue · $bridgeText · ${router.mode.name.lowercase()}"
        findViewById<ImageView>(R.id.imgModuleDot).imageTintList =
            ColorStateList.valueOf(getColor(colorFor(router.statusOf(activeModule))))
    }

    private fun colorFor(status: ModuleStatus): Int = when (status) {
        ModuleStatus.AVAILABLE -> R.color.vails_ok
        ModuleStatus.PLACEHOLDER -> R.color.vails_warn
        ModuleStatus.NOT_INSTALLED -> R.color.vails_bad
    }

    // ------------------------------------------------------------------ dialog

    private fun showBridgeDialog() {
        val reason = bridge.unavailableReason()
        val msg = if (reason == null) {
            "Siap.\n\ninbox: ${bridge.inbox.path}\noutbox: ${bridge.outbox.path}"
        } else {
            "Tidak tersedia: $reason\n\nOpsional — aplikasi tetap berjalan penuh tanpa Termux. Lihat docs/BRIDGE.md."
        }
        AlertDialog.Builder(this).setTitle("Termux Bridge").setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("Vails")
            .setMessage(
                "Open-source modular media suite\n" +
                    "Versi ${versionName()}\n" +
                    "Mode router: ${router.mode.name.lowercase()}"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun versionName(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    private companion object {
        const val STATE_DRAWER = "drawer_side"
    }
}
