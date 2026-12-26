package com.vails.core

import android.app.Activity
import com.vails.core.ui.VailsDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.ModuleId
import com.vails.contract.ModulePayload
import com.vails.contract.ModuleRouter
import com.vails.contract.ModuleStatus
import com.vails.contract.TermuxBridge
import com.vails.contract.TermuxBridgeFactory
import com.vails.core.downloader.DownloadEntry
import com.vails.core.diag.DiagLog
import com.vails.core.downloader.DownloadEngine
import com.vails.core.downloader.DownloadSummary
import com.vails.core.downloader.ui.DownloaderPanel
import com.vails.core.downloader.ui.ProviderSettingsScreen
import com.vails.core.pkg.ImportScreen
import com.vails.core.recovery.HealthCenter
import com.vails.core.recovery.Recovery
import com.vails.core.recovery.RecoveryUi
import com.vails.core.theme.ThemeApplier
import com.vails.core.theme.ThemeImporter
import com.vails.core.theme.ThemeManager
import com.vails.core.theme.ThemePickerDialog
import com.vails.core.theme.ThemeRegistry
import com.vails.core.ui.DualEdgeDrawerLayout
import com.vails.core.ui.DualEdgeDrawerLayout.Side
import com.vails.core.ui.ModuleCardPanel
import com.vails.core.ui.Ui
import com.vails.core.update.UpdateChecker
import android.content.res.ColorStateList
import java.io.File
import java.util.concurrent.Executors

/**
 * Beranda Vails. Modul default = Downloader (panel inline).
 *
 * Batas arsitektur: Activity ini bagian dari core/ dan memanggil modul lain
 * (Viewer, Converter, Editor, Art) HANYA lewat [ModuleRouter]; tidak ada import dari features/.
 */
class MainActivity : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private class NavRow(val module: ModuleId, val row: Int, val status: Int)

    private val navRows = listOf(
        NavRow(ModuleId.DOWNLOADER, R.id.navDownloader, R.id.tvNavStatusDownloader),
        NavRow(ModuleId.VIEWER, R.id.navViewer, R.id.tvNavStatusViewer),
        NavRow(ModuleId.CONVERTER, R.id.navConverter, R.id.tvNavStatusConverter),
        NavRow(ModuleId.EDITOR, R.id.navEditor, R.id.tvNavStatusEditor),
        NavRow(ModuleId.ART, R.id.navArt, R.id.tvNavStatusArt),
    )

    /**
     * Modul aktif di slot beranda. Default = Downloader (tampil inline). Modul lain tampil sebagai kartu
     * ringkasan + tombol buka; peluncurannya tetap lewat [ModuleRouter].
     */
    private var activeModule = ModuleId.DOWNLOADER

    private lateinit var router: ModuleRouter
    private var bridge: TermuxBridge? = null
    private lateinit var drawer: DualEdgeDrawerLayout
    /** null = Downloader gagal/diisolasi; [panelFallback] tampil menggantikannya. */
    private var panel: DownloaderPanel? = null
    private var panelFallback: View? = null
    private var updateHeader: () -> Unit = {}
    private var album: com.vails.core.album.AlbumStage? = null
    private var albumView: View? = null
    private var albumState: Bundle? = null
    private var converter: com.vails.contract.EmbeddedStage? = null
    private var converterView: View? = null
    private var converterState: Bundle? = null
    private var editor: com.vails.contract.EmbeddedStage? = null
    private var editorView: View? = null
    private var editorState: Bundle? = null
    private lateinit var moduleCard: ModuleCardPanel
    private var downloadSummary = DownloadSummary.of(emptyList())
    private val worker = com.vails.contract.GuardedExecutor("theme")

    /** Android 13+: minta izin notifikasi (progres unduhan) satu kali; menolak tidak mengganggu unduhan. */
    private fun askNotificationPermissionOnce() {
        if (Build.VERSION.SDK_INT < 33) return
        val prefs = getSharedPreferences("vails_prefs", MODE_PRIVATE)
        if (prefs.getBoolean("asked_notif", false)) return
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) return
        prefs.edit().putBoolean("asked_notif", true).apply()
        requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4401)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        albumState = savedInstanceState?.getBundle("album")
        converterState = savedInstanceState?.getBundle("converter")
        editorState = savedInstanceState?.getBundle("editor")
        Recovery.guard("app", "izin notifikasi") { askNotificationPermissionOnce() }
        if (savedInstanceState == null) Recovery.guard("app", "cek pembaruan") { UpdateChecker.checkOnStart(this, versionName()) }
        val mode = RouterPrefs.load(this)
        router = ModuleRouter(this, mode)
        Recovery.guard("bridge", "init bridge") { bridge = TermuxBridgeFactory.create(this) }

        activeModule = savedInstanceState?.getString(STATE_MODULE)
            ?.let { id -> ModuleId.values().firstOrNull { it.id == id } }
            ?: ModuleId.DOWNLOADER
        // Jangan otomatis mengulang layar yang baru saja membuat crash; state-nya tetap disimpan.
        if (activeModule != ModuleId.DOWNLOADER && Recovery.blocksRestore(activeModule.id)) {
            Recovery.notice = activeModule.id
            activeModule = ModuleId.DOWNLOADER
        }
        // Editor gagal berulang: state-nya dicadangkan ke berkas lalu tidak dipulihkan lagi.
        if (Recovery.blocked("editor") && editorState != null && keepEditorDraft()) editorState = null

        setContentView(R.layout.activity_main)
        drawer = findViewById(R.id.drawerRoot)

        // --- Konten default: Downloader
        createPanel()

        // --- Kartu modul (untuk modul non-inline)
        moduleCard = ModuleCardPanel(this) { module ->
            if (Recovery.blocked(module.id)) showRecovery(module.id)
            else Ui.report(this, if (router.statusOf(module) == ModuleStatus.NOT_INSTALLED) router.openPackageManager() else router.route(module))
        }
        moduleCard.onDiagnose = ::showModuleDiagnostics
        findViewById<FrameLayout>(R.id.panelHost).addView(
            moduleCard.root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // --- Tombol ⋮ kiri/kanan (gesture tepi ditangani DualEdgeDrawerLayout)
        findViewById<View>(R.id.btnMenuLeft).setOnClickListener { drawer.openDrawer(Side.LEFT) }
        findViewById<View>(R.id.btnMenuRight).setOnClickListener { drawer.openDrawer(Side.RIGHT) }

        // Ketuk slot modul = buka drawer kiri (jalan pintas ganti modul).
        findViewById<View>(R.id.slotModule).apply {
            setOnClickListener { drawer.openDrawer(Side.LEFT) }
        }

        // Saat drawer terbuka, sembunyikan konten dari TalkBack agar fokus tetap di panel.
        drawer.listener = object : DualEdgeDrawerLayout.Listener {
            override fun onStateChanged(openSide: Side?) {
                findViewById<View>(R.id.contentRoot).importantForAccessibility =
                    if (openSide == null) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
        }

        setUpCollapsingHeader()
        setUpLeftDrawer()
        setUpRightDrawer(mode)
        showModule(activeModule)
        // Saat proses dibuat ulang, intent lama sudah pernah dijalankan: jangan diputar ulang.
        if (savedInstanceState == null) openRequested(intent)

        // Tema: terapkan sekarang + re-render otomatis tiap tema berubah (tag vt:* + bagian dinamis).
        fun bindTheme() = ThemeManager.bind(this, drawer) { t ->
            onThemeApplied(t); albumView?.let { t.apply(it); album?.buildAdapter() }; converter?.applyTheme(); editor?.applyTheme()
        }
        if (!Recovery.guard("theme", "terapkan tema") { bindTheme() }) {
            Recovery.guard("theme", "tema aman") { ThemeManager.useSafeTheme(); bindTheme() }
        }

        // Pulihkan drawer yang sedang terbuka (mis. setelah rotasi).
        savedInstanceState?.getString(STATE_DRAWER)
            ?.let { name -> runCatching { Side.valueOf(name) }.getOrNull() }
            ?.let { drawer.openDrawer(it, animate = false) }
    }

    // ------------------------------------------------------------------ pemulihan

    /** Buat panel Downloader; bila gagal atau diisolasi, beranda tetap tampil dengan tombol coba lagi. */
    private fun createPanel() {
        if (panel != null) return
        val host = findViewById<FrameLayout>(R.id.panelHost)
        val params = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        panelFallback?.let(host::removeView)
        panelFallback = null
        if (!Recovery.blocked("downloader")) Recovery.guard("downloader", "buat panel", mark = true) {
            val created = DownloaderPanel(this, router) { entries -> onQueueChanged(entries) }
            host.addView(created.root, params)
            panel = created
        }
        if (panel == null) {
            val notice = TextView(this).apply {
                text = "Downloader dinonaktifkan sementara. Data antrean tidak dihapus.\nKetuk untuk membuka pemulihan."
                tag = "vt:text"
                setPadding(Ui.dp(context, 20), Ui.dp(context, 24), Ui.dp(context, 20), Ui.dp(context, 24))
                setOnClickListener { showRecovery("downloader") }
            }
            host.addView(notice, params)
            panelFallback = notice
        }
    }

    private fun showRecovery(module: String?) {
        Recovery.notice = null
        Recovery.guard("app", "dialog pemulihan") {
            RecoveryUi.show(this, module) { retried -> afterRetry(retried) }
        }
    }

    /** Inisialisasi ulang saja; unduhan/ekspor/edit terakhir tidak diulang. */
    private fun afterRetry(retried: List<String>) {
        if ("theme" in retried) Recovery.guard("theme", "muat ulang tema") { ThemeManager.reload() }
        if ("downloader" in retried) {
            createPanel()
            attachPanel()
        }
        showModule(activeModule)
    }

    private fun showHealthCenter() {
        Recovery.guard("app", "health center") {
            HealthCenter.show(
                this,
                onRetry = { name ->
                    ModuleId.values().firstOrNull { it.id == name }?.let { activeModule = it }
                    afterRetry(listOf(name))
                },
                onDisable = { name ->
                    if (name == "downloader") {
                        Recovery.guard("downloader", "jeda unduhan") { DownloadEngine.get(this).scheduler.pauseAll() }
                    }
                    unloadModule(name)
                },
            )
        }
    }

    /** Panel yang gagal tersambung dikarantina dan dibongkar, bukan dibiarkan setengah jadi. */
    private fun attachPanel() {
        val p = panel ?: return
        if (!Recovery.guard("downloader", "sambung panel", mark = true) { p.attach() }) unloadModule("downloader")
    }

    /** Lepas hanya UI milik modul yang dikarantina atau dinonaktifkan. */
    private fun unloadModule(name: String) {
        if (name == "downloader") {
            panel?.let { p ->
                Recovery.guard("downloader", "bongkar") { p.detach() }
                detach(p.root)
                panel = null
            }
            createPanel()
        }
        showModule(if (activeModule.id == name) ModuleId.DOWNLOADER else activeModule)
    }

    /** Salinan proyek editor yang belum disimpan, sebagai cadangan bila layar tidak bisa dipulihkan. */
    private fun keepEditorDraft(): Boolean {
        val project = editorState?.getString("project") ?: return false
        return Recovery.guard("app", "cadangkan draf") {
            com.vails.contract.SafeJsonFile.writeAtomic(File(filesDir, "recovery/editor-draft-${System.currentTimeMillis()}.json"), project)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openRequested(intent)
    }

    private fun openRequested(i: Intent?) {
        // Deep link vails://editor?tier=studio; sengaja tidak menerima media dari luar.
        val link = i?.data?.takeIf { it.scheme == "vails" && it.host == "editor" }
        if (link != null) {
            i.data = null
            val tier = runCatching { link.getQueryParameter("tier") }.getOrNull()
            com.vails.contract.EditorInbox.tier = tier?.takeIf { it.isNotBlank() } ?: "BASIC"
            showModule(ModuleId.EDITOR)
            return
        }
        if (i?.getStringExtra(com.vails.contract.EditorInbox.EXTRA_SHOW) != ModuleId.EDITOR.id) return
        i.removeExtra(com.vails.contract.EditorInbox.EXTRA_SHOW)
        showModule(ModuleId.EDITOR)
    }

    override fun onResume() {
        super.onResume()
        Recovery.screen(activeModule.id)
        // Tiap langkah terpisah: kegagalan satu subsistem tidak menjatuhkan beranda.
        attachPanel()
        if (activeModule == ModuleId.VIEWER) Recovery.guard("viewer", "muat album") { album?.reload() }
        if (panel != null) Recovery.guard("bridge", "segarkan bridge") {
            bridge = TermuxBridgeFactory.create(this, DownloadEngine.get(this).settingsStore.load().bridgeDir)
        }
        Recovery.guard("packages", "ringkasan paket") { refreshPackageSummary() }
        if (panel != null) Recovery.guard("downloader", "ringkasan provider") { refreshProviderSummary() }
        Recovery.guard("app", "status modul") { refreshStatus() }
        Recovery.notice?.let { Recovery.notice = null; showRecovery(it) }
    }

    override fun onPause() {
        Recovery.guard("downloader", "lepas panel") { panel?.detach() }
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdown()
        Recovery.guard("viewer", "tutup album") { album?.close() }
        Recovery.guard("converter", "tutup converter") { converter?.close() }
        Recovery.guard("editor", "tutup editor") { editor?.close() }
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        drawer.openSide?.let { outState.putString(STATE_DRAWER, it.name) }
        outState.putString(STATE_MODULE, activeModule.id)
        // Bila save() modul gagal, state terakhir yang baik dipertahankan.
        var saved = albumState
        var edit = editorState
        var convert = converterState
        album?.let { a -> Recovery.guard("viewer", "simpan state") { saved = Bundle().also(a::save) } }
        editor?.let { e -> Recovery.guard("editor", "simpan state") { edit = Bundle().also(e::save) } }
        converter?.let { c -> Recovery.guard("converter", "simpan state") { convert = Bundle().also(c::save) } }
        outState.putBundle("album", saved)
        outState.putBundle("editor", edit)
        outState.putBundle("converter", convert)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawer.isOpen -> drawer.closeDrawers()
            activeModule == ModuleId.VIEWER && albumBack() -> Unit
            activeModule != ModuleId.DOWNLOADER -> showModule(ModuleId.DOWNLOADER) // kembali ke default
            else -> super.onBackPressed()
        }
    }

    private fun albumBack(): Boolean {
        var handled = false
        Recovery.guard("viewer", "kembali") { handled = album?.back() == true }
        return handled
    }

    // ------------------------------------------------------------------ header ciut

    /**
     * Header melayang di atas ScrollView. Gulir hanya mengubah transform/alpha/klip, tanpa relayout,
     * sehingga tidak ada umpan balik ke posisi gulir (penyebab kedip).
     * Downloader: header ikut tergulir penuh (satu halaman) sambil mengecil dan miring halus.
     * Modul lain: header ciut seperti semula.
     */
    private fun setUpCollapsingHeader() {
        val scroll = findViewById<android.widget.ScrollView>(R.id.homeScroll)
        val overlay = findViewById<View>(R.id.homeOverlay)
        val homeHeader = findViewById<View>(R.id.homeHeader)
        val cloud = findViewById<com.vails.core.ui.CloudHeaderView>(R.id.cloudHeader)
        val menus = listOf<View>(findViewById(R.id.btnMenuLeft), findViewById(R.id.btnMenuRight))
        val signatures = listOf<View>(findViewById(R.id.imgSignature), findViewById(R.id.tvSignature))
        val density = resources.displayMetrics.density
        val clip = android.graphics.Rect()
        overlay.cameraDistance = 8000 * density
        fun update() {
            if (activeModule == ModuleId.DOWNLOADER || activeModule == ModuleId.VIEWER) {
                val height = overlay.height.coerceAtLeast(1).toFloat()
                val source = if (activeModule == ModuleId.VIEWER) album?.scrollOffset() ?: 0 else scroll.scrollY
                val y = source.toFloat().coerceIn(0f, height)
                val progress = (y / height).coerceIn(0f, 1f)
                // Skala animator 0 = pengguna mematikan animasi: gulir biasa tanpa zoom/tilt.
                val motion = android.provider.Settings.Global.getFloat(
                    contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
                ) > 0f
                val amount = if (motion) progress else 0f
                overlay.translationY = -y
                overlay.pivotX = overlay.width / 2f
                overlay.pivotY = overlay.height.toFloat() // tepi bawah tetap menempel ke konten
                overlay.scaleX = 1f - 0.11f * amount
                overlay.scaleY = 1f - 0.11f * amount
                overlay.rotationX = 3f * amount
                menus.forEach { it.translationY = 0f }
                cloud.collapse = amount
                signatures.forEach { it.alpha = 1f - ((amount - 0.7f) / 0.3f).coerceIn(0f, 1f) }
                scroll.clipBounds = null
                return
            }
            overlay.scaleX = 1f
            overlay.scaleY = 1f
            overlay.rotationX = 0f
            cloud.collapse = 0f
            // Sisakan minimal 72dp header (tombol menu) saat diciutkan.
            val max = (homeHeader.height - 72 * density).coerceIn(1f, 76 * density)
            val offset = scroll.scrollY.toFloat().coerceIn(0f, max)
            overlay.translationY = -offset
            menus.forEach { it.translationY = offset }
            signatures.forEach { it.alpha = 1f - offset / max }
            clip.set(0, (overlay.height - offset).toInt(), scroll.width, scroll.height)
            scroll.clipBounds = clip
        }
        updateHeader = ::update
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> update() }
        val relayout = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val top = overlay.height + (16 * resources.displayMetrics.density).toInt()
            if (scroll.paddingTop != top) scroll.post { scroll.setPadding(0, top, 0, scroll.paddingBottom) }
            update()
        }
        overlay.addOnLayoutChangeListener(relayout)
        scroll.addOnLayoutChangeListener(relayout)
    }

    /** Header ringkas untuk Downloader (URL-first); modul lain memakai ukuran penuh. */
    private fun compactHeader(compact: Boolean) {
        fun size(id: Int, width: Int?, height: Int, top: Int? = null) {
            val view = findViewById<View>(id)
            val params = view.layoutParams as android.view.ViewGroup.MarginLayoutParams
            width?.let { params.width = Ui.dp(this, it) }
            params.height = Ui.dp(this, height)
            top?.let { params.topMargin = Ui.dp(this, it) }
            view.layoutParams = params
        }
        size(R.id.cloudHeader, null, if (compact) 128 else 214)
        size(R.id.imgSignature, if (compact) 96 else 150, if (compact) 66 else 103, if (compact) 24 else 28)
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
            showModule(ModuleId.DOWNLOADER) // tempel selalu mendarat di Downloader
            Recovery.guard("downloader", "tempel URL") { panel?.pasteFromClipboard(focus = true) }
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
        if (module == ModuleId.EDITOR) Ui.report(this, router.route(module)) else showModule(module)
    }

    /** Jadikan [module] aktif: ganti konten beranda, tanda aktif di drawer kiri, dan slot ringkasan. */
    private fun showModule(module: ModuleId) {
        activeModule = module
        Recovery.screen(module.id)
        val inline = module == ModuleId.DOWNLOADER
        compactHeader(inline || module == ModuleId.VIEWER)
        panel?.root?.visibility = if (inline) View.VISIBLE else View.GONE
        panelFallback?.visibility = if (inline) View.VISIBLE else View.GONE
        moduleCard.root.visibility = if (inline) View.GONE else View.VISIBLE
        val open = !Recovery.blocked(module.id)
        // Satu batas per modul; gagal = dibongkar penuh, kartu modul jadi fallback (tidak diulang otomatis).
        var failed: ModuleId? = null
        if (!Recovery.guard("viewer", "tampilkan album", mark = open && module == ModuleId.VIEWER) { showAlbum(open && module == ModuleId.VIEWER) }) {
            dropAlbum(); failed = ModuleId.VIEWER
        }
        if (!Recovery.guard("converter", "tampilkan converter", mark = open && module == ModuleId.CONVERTER) {
                showConverter(open && module == ModuleId.CONVERTER && router.statusOf(module) == ModuleStatus.AVAILABLE)
            }
        ) {
            dropConverter(); failed = ModuleId.CONVERTER
        }
        if (!Recovery.guard("editor", "tampilkan editor", mark = open && module == ModuleId.EDITOR) { showEditor(open && module == ModuleId.EDITOR) }) {
            dropEditor(); failed = ModuleId.EDITOR
        }
        navRows.forEach { r -> findViewById<View>(r.row).isActivated = r.module == module }
        findViewById<View>(R.id.homeScroll).scrollTo(0, 0)
        updateHeader()
        Recovery.guard("app", "ringkasan") { refreshSummary() }
        when {
            failed != null -> { showModule(ModuleId.DOWNLOADER); showRecovery(failed.id) }
            !open && !inline -> showRecovery(module.id)
        }
    }

    private fun detach(view: View?) {
        (view?.parent as? ViewGroup)?.removeView(view)
    }

    private fun dropAlbum() {
        Recovery.guard("viewer", "bongkar") { album?.close() }
        detach(albumView)
        album = null; albumView = null
        findViewById<View>(R.id.homeScroll).visibility = View.VISIBLE
    }

    private fun dropConverter() {
        Recovery.guard("converter", "bongkar") { converter?.close() }
        detach(converterView)
        converter = null; converterView = null
        findViewById<View>(R.id.homeScroll).visibility = View.VISIBLE
    }

    private fun dropEditor() {
        Recovery.guard("editor", "bongkar") { editor?.close() }
        detach(editorView)
        editor = null; editorView = null
        findViewById<View>(R.id.homeOverlay).visibility = View.VISIBLE
        findViewById<View>(R.id.homeScroll).visibility = View.VISIBLE
    }

    /** Album menyatu di beranda, di bawah header (bukan di dalam ScrollView karena memakai GridView). */
    private fun showAlbum(show: Boolean) {
        findViewById<View>(R.id.homeScroll).visibility = if (show) View.GONE else View.VISIBLE
        if (!show) { albumView?.visibility = View.GONE; return }
        val view = albumView ?: createAlbum()
        view.visibility = View.VISIBLE
        album?.reload()
    }

    private fun showConverter(show: Boolean) {
        if (show && converter == null) createConverter()
        converterView?.visibility = if (show) View.VISIBLE else View.GONE
        if (show) {
            findViewById<View>(R.id.homeScroll).visibility = View.GONE
            converter?.start()
        } else converter?.stop()
    }

    private fun showEditor(show: Boolean) {
        if (show && editor == null) createEditor()
        editorView?.visibility = if (show) View.VISIBLE else View.GONE
        // Header awan hanya disembunyikan bila stage Editor membawa bar atasnya sendiri.
        findViewById<View>(R.id.homeOverlay).visibility =
            if (show && editor is com.vails.contract.FullScreenStage) View.GONE else View.VISIBLE
        if (show && editor != null) {
            findViewById<View>(R.id.homeScroll).visibility = View.GONE
            editor?.start()
        } else editor?.stop()
    }

    /** View baru dipasang ke beranda setelah stage berhasil dibuat penuh. */
    private fun createEditor() {
        val frame = FrameLayout(this)
        val stage = router.createStage(ModuleId.EDITOR, this, frame) ?: return
        try {
            if (stage is com.vails.contract.FullScreenStage) stage.onMenu = { drawer.openDrawer(Side.LEFT) }
            stage.create(null, editorState)
        } catch (t: Throwable) {
            Recovery.guard("editor", "batal buat") { stage.close() }
            throw t
        }
        if (stage is com.vails.contract.FullScreenStage) {
            findViewById<FrameLayout>(R.id.contentRoot).addView(frame, 1, FrameLayout.LayoutParams(-1, -1))
        } else placeStage(frame)
        editor = stage
        editorView = frame
    }

    /** Gagal dibuat = kartu modul tetap tampil sebagai fallback. */
    private fun createConverter() {
        val frame = FrameLayout(this)
        val stage = router.createStage(ModuleId.CONVERTER, this, frame) ?: return
        try {
            stage.create(null, converterState)
        } catch (t: Throwable) {
            Recovery.guard("converter", "batal buat") { stage.close() }
            throw t
        }
        placeStage(frame)
        converter = stage
        converterView = frame
    }

    private fun placeStage(view: View) {
        val host = findViewById<FrameLayout>(R.id.contentRoot)
        host.addView(view, 1, FrameLayout.LayoutParams(-1, -1))
        val overlay = findViewById<View>(R.id.homeOverlay)
        fun place() {
            if (view.parent == null) return
            val p = view.layoutParams as FrameLayout.LayoutParams
            if (p.topMargin != overlay.bottom) { p.topMargin = overlay.bottom; view.layoutParams = p }
        }
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.post { place() } }
        view.post { place() }
    }

    private fun createAlbum(): View {
        val host = findViewById<FrameLayout>(R.id.contentRoot)
        val view = layoutInflater.inflate(R.layout.activity_album, host, false)
        view.fitsSystemWindows = false
        view.setPadding(view.paddingLeft, 0, view.paddingRight, view.paddingBottom)
        val overlay = findViewById<View>(R.id.homeOverlay)
        val stage = com.vails.core.album.AlbumStage(this, view)
        try {
            stage.create(albumState)
            ThemeManager.current.apply(view)
        } catch (t: Throwable) {
            Recovery.guard("viewer", "batal buat") { stage.close() }
            throw t
        }
        host.addView(view, 1) // di bawah homeOverlay
        stage.onScroll = { updateHeader() }
        fun place() { if (view.parent != null) { stage.setTopSpace(overlay.height); updateHeader() } }
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.post { place() } }
        view.post { place() }
        album = stage
        albumView = view
        return view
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
        findViewById<Switch>(R.id.swFollowSystem).apply {
            isChecked = ThemeManager.followSystem
            setOnCheckedChangeListener { _, on -> ThemeManager.setFollowSystem(on) }
        }
        findViewById<View>(R.id.rowTheme).setOnClickListener {
            ThemePickerDialog.show(this) { pickThemeFile() }
        }
        findViewById<View>(R.id.rowHealth).setOnClickListener {
            drawer.closeDrawers()
            showHealthCenter()
        }
        findViewById<View>(R.id.rowProvider).setOnClickListener {
            drawer.closeDrawers()
            startActivity(Intent(this, ProviderSettingsScreen::class.java))
        }
        findViewById<View>(R.id.rowPackage).setOnClickListener {
            drawer.closeDrawers()
            showModuleCenter()
        }
        findViewById<View>(R.id.rowHealth).visibility = View.GONE
        findViewById<View>(R.id.rowBridge).setOnClickListener {
            drawer.closeDrawers()
            showBridgeDialog()
        }
        findViewById<View>(R.id.rowUpdate).setOnClickListener {
            drawer.closeDrawers()
            UpdateChecker.openMenu(this, versionName())
        }
        findViewById<View>(R.id.rowHistory).setOnClickListener {
            drawer.closeDrawers()
            com.vails.core.downloader.ui.HistoryDialog.open(this)
        }
        findViewById<View>(R.id.rowTrash).setOnClickListener {
            drawer.closeDrawers()
            com.vails.core.library.TrashDialog.open(this)
        }
        findViewById<View>(R.id.rowRecovery).setOnClickListener {
            drawer.closeDrawers()
            showRecovery(null)
        }
        findViewById<View>(R.id.rowTools).setOnClickListener {
            drawer.closeDrawers()
            com.vails.core.ui.AppTools.openMenu(this)
        }
        findViewById<View>(R.id.rowAbout).setOnClickListener {
            drawer.closeDrawers()
            showAboutDialog()
        }
        findViewById<TextView>(R.id.tvAboutVersion).text = "Vails v${versionName()}"
        refreshPackageSummary()
    }

    /** Subjudul Package Manager: jumlah paket terpasang (installed_packages.json). */
    /** Subjudul Provider Downloader: mode pemilihan + status endpoint API. */
    private fun refreshProviderSummary() {
        val engine = com.vails.core.downloader.DownloadEngine.get(this)
        val st = engine.settingsStore.load()
        val mode = if (st.mode == com.vails.core.downloader.provider.ProviderMode.MANUAL) {
            "Manual: " + (engine.providers.byId(st.manualProviderId)?.label ?: "belum dipilih")
        } else {
            "Otomatis"
        }
        findViewById<TextView>(R.id.tvProviderSummary).text = mode + " · API " + (if (st.apiConfigured) "diatur" else "kosong") + " · Bridge " + (if (st.bridgeEnabled) "ON" else "OFF")
    }

    private fun refreshPackageSummary() {
        val count = runCatching { JsonInstalledRegistry(File(filesDir, "installed_packages.json")).count() }.getOrDefault(0)
        findViewById<TextView>(R.id.tvPackageSub).text =
            if (count > 0) getString(R.string.row_package_sub_count, count) else getString(R.string.row_package_sub)
    }

    // ------------------------------------------------------------------ status

    private fun onQueueChanged(entries: List<DownloadEntry>) {
        downloadSummary = DownloadSummary.of(entries)
        if (::router.isInitialized && ::moduleCard.isInitialized) refreshSummary()
    }

    private fun refreshStatus() {
        val caps = router.getCapabilities(CapabilityPrefs.context(this)).associateBy { it.module }
        val colors = ThemeManager.current.colors
        for (r in navRows) {
            val status = router.statusOf(r.module)
            val badge = caps[r.module]?.badge
            findViewById<TextView>(r.status).apply {
                setTextColor(if (badge != null) CapabilityPrefs.colorOf(badge, colors) else colorFor(status))
                text = "● ${badge?.label ?: status.label}"   // IconTextView → ● jadi ikon bertint
            }
        }
        val reason = bridge.let { if (it == null) "bridge belum siap" else it.unavailableReason() }
        findViewById<TextView>(R.id.tvBridgeShort).text = if (reason == null) "Siap" else "Tidak tersedia"
        findViewById<TextView>(R.id.tvBridgeRight).text =
            if (reason == null) "Siap (inbox/outbox)" else "Tidak tersedia · opsional"
        refreshSummary()
    }

    /** Slot header: nama modul aktif + ringkasan singkat. */
    private fun refreshSummary() {
        val status = router.statusOf(activeModule)
        val badge = router.getCapabilities(CapabilityPrefs.context(this)).firstOrNull { it.module == activeModule }?.badge
        val statusColor = if (badge != null) CapabilityPrefs.colorOf(badge, ThemeManager.current.colors) else colorFor(status)
        findViewById<com.vails.core.ui.CloudHeaderView>(R.id.cloudHeader).label = activeModule.displayName
        val mode = router.mode.name.lowercase()
        val detail = if (activeModule == ModuleId.DOWNLOADER) {
            "${downloadSummary.describe()} · ${if (bridge?.let { it.unavailableReason() == null } == true) "Bridge siap" else "Bridge off"}"
        } else badge?.label ?: status.label
        findViewById<TextView>(R.id.slotModule).text = android.text.SpannableString("● $detail · $mode · ${filesDir.usableSpace / 1_000_000_000} GB bebas").apply {
            setSpan(android.text.style.ForegroundColorSpan(statusColor), 0, 1, 0)
        }
        if (activeModule != ModuleId.DOWNLOADER && ::moduleCard.isInitialized) moduleCard.bind(activeModule, status, statusColor, router.mode)
    }

    private fun colorFor(status: ModuleStatus): Int {
        val c = ThemeManager.current.colors
        return when (status) {
            ModuleStatus.AVAILABLE -> c.ok
            ModuleStatus.PLACEHOLDER -> c.warn
            ModuleStatus.NOT_INSTALLED -> c.bad
        }
    }

    // ------------------------------------------------------------------ tema

    /** Bagian tema yang tidak bisa ditangani tag: kubah, signature, status berwarna, panel Downloader. */
    private fun onThemeApplied(t: ThemeApplier) {
        findViewById<com.vails.core.ui.CloudHeaderView>(R.id.cloudHeader).refresh()
        findViewById<ImageView>(R.id.imgSignature).imageTintList = ColorStateList.valueOf(t.colors.onBackground)
        val ring = t.spec.gradients.domeRing.colors
        findViewById<View>(R.id.contentRoot).background = com.vails.core.ui.WaveBackground(ring.first(), ring.last())

        // Signature: vektor bawaan, kecuali tema membawa font signature kustom → teks "Vails" dengan font itu.
        val customSignature = t.isCustomFont(ThemeApplier.Slot.SIGNATURE)
        findViewById<View>(R.id.tvSignature).visibility = if (customSignature) View.VISIBLE else View.GONE
        findViewById<View>(R.id.imgSignature).visibility = if (customSignature) View.GONE else View.VISIBLE

        findViewById<TextView>(R.id.tvThemeName).text =
            (if (ThemeManager.followSystem) "Ikuti sistem · " else "") + "${t.spec.name} · ${t.spec.author}"
        panel?.onThemeChanged()
        refreshStatus()
    }

    private fun pickThemeFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("application/zip", "application/x-zip-compressed", "text/markdown", "text/plain", "application/octet-stream"),
            )
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_THEME_IMPORT)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_THEME_IMPORT) {
            Recovery.guard("viewer", "hasil pemilih") { album?.result(requestCode, resultCode, data) }
            Recovery.guard("converter", "hasil pemilih") { converter?.result(requestCode, resultCode, data) }
            Recovery.guard("editor", "hasil pemilih") { editor?.result(requestCode, resultCode, data) }
        }
        if (requestCode != REQ_THEME_IMPORT || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        com.vails.core.ui.VailsToast.show(this, "Memeriksa theme pack…")
        worker.execute {
            val result = ThemeImporter.fromUri(applicationContext, ThemeManager.registry, uri)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                when (result) {
                    is ThemeRegistry.InstallResult.Ok -> {
                        val w = result.entry.warnings
                        val msg = "Tema terpasang: ${result.entry.spec.name}" +
                            if (w.isEmpty()) "" else "\nPeringatan: ${w.first()}" + if (w.size > 1) " (+${w.size - 1})" else ""
                        com.vails.core.ui.VailsToast.show(this, msg)
                        // Bila id sama dengan tema aktif (pembaruan), bangun ulang; lalu buka picker untuk memilih.
                        ThemeManager.reload()
                        ThemePickerDialog.show(this) { pickThemeFile() }
                    }
                    is ThemeRegistry.InstallResult.Error ->
                        com.vails.core.ui.VailsToast.show(this, result.reason)
                }
            }
        }
    }

    // ------------------------------------------------------------------ dialog

    private fun showModuleDiagnostics(module: ModuleId) {
        val badge = router.getCapabilities(CapabilityPrefs.context(this)).firstOrNull { it.module == module }?.badge
        val stage = if (module != ModuleId.CONVERTER) "-" else if (converter != null) "dibuat" else "tidak bisa dibuat"
        val report = "Modul: ${module.id}\nStatus: ${router.statusOf(module).label}\nKapabilitas: ${badge?.label ?: "-"}\n" +
            "Mode: ${router.mode.name.lowercase()}\nStage beranda: $stage\n" +
            "Engine: ${com.vails.contract.EngineAvailability.check(this).status.label}"
        DiagLog.add("modul", report)
        VailsDialog.Builder(this).setTitle("Diagnostik ${module.displayName}").setMessage(report)
            .setNeutralButton("Salin log (disanitasi)") { _, _ -> DiagLog.copySanitized(this) }
            .setPositiveButton("Tutup", null)
            .setNegativeButton("Pemulihan") { _, _ -> showRecovery(module.id) }.show()
    }

    private fun showBridgeDialog() {
        val bridge = bridge ?: return com.vails.core.ui.VailsToast.show(this, "Termux Bridge belum siap")
        val reason = bridge.unavailableReason()
        val msg = if (reason == null) {
            "Siap.\n\ninbox: ${bridge.inbox.path}\noutbox: ${bridge.outbox.path}"
        } else {
            "Tidak tersedia: $reason\n\nOpsional — aplikasi tetap berjalan penuh tanpa Termux. Lihat docs/BRIDGE.md."
        }
        VailsDialog.Builder(this).setTitle("Termux Bridge").setMessage(msg).setPositiveButton("OK", null).show()
    }

    /** Pusat Modul: status tiap modul, paket, dan kesehatan modul dalam satu tempat. */
    private fun showModuleCenter() {
        val modules = ModuleId.values()
        val status = modules.map { router.statusOf(it) }
        val labels: Array<CharSequence> = (modules.indices.map { "${modules[it].displayName}\n${status[it].label}" } +
            "Paket & engine" + "Kesehatan modul").toTypedArray()
        VailsDialog.Builder(this)
            .setTitle("Pusat Modul")
            .setItems(labels) { _, i ->
                when {
                    i == modules.size -> startActivity(Intent(this, ImportScreen::class.java))
                    i == modules.size + 1 -> showHealthCenter()
                    modules[i] == ModuleId.ART && com.vails.core.modules.ModuleStore.isInstalled(this) -> VailsDialog.Builder(this)
                        .setTitle("Modul Art")
                        .setMessage(status[i].label)
                        .setPositiveButton("Hapus modul") { _, _ ->
                            com.vails.core.modules.ModuleStore.remove(this)
                            com.vails.core.modules.ModuleStore.restart(this)
                        }
                        .setNegativeButton("Tutup", null)
                        .show()
                    modules[i] == ModuleId.ART && status[i] == ModuleStatus.NOT_INSTALLED -> VailsDialog.Builder(this)
                        .setTitle("Modul Art")
                        .setMessage("Paket modul diunduh dari GitHub lalu langsung menyatu di Vails.")
                        .setPositiveButton("Unduh") { _, _ -> installArt(false) }
                        .setNeutralButton("Dari berkas") { _, _ -> installArt(true) }
                        .setNegativeButton("Tutup", null)
                        .show()
                    status[i] == ModuleStatus.NOT_INSTALLED -> VailsDialog.Builder(this)
                        .setTitle(modules[i].displayName)
                        .setMessage("Belum terpasang. Modul ini ada di APK Universal.")
                        .setPositiveButton("Buka halaman rilis") { _, _ -> UpdateChecker.open(this, UpdateChecker.REPO + "/releases") }
                        .setNegativeButton("Tutup", null)
                        .show()
                    else -> com.vails.core.ui.VailsToast.show(this, "${modules[i].displayName}: ${status[i].label}")
                }
            }
            .setNegativeButton("Tutup", null)
            .show()
    }

    private fun installArt(fromFile: Boolean) {
        startActivity(
            Intent(this, com.vails.core.modules.ModuleInstallActivity::class.java)
                .putExtra(com.vails.core.modules.ModuleInstallActivity.EXTRA_FILE, fromFile)
        )
    }

    private fun showAboutDialog() {
        val repo = UpdateChecker.REPO
        val links = listOf(
            "Kode sumber (GitHub)" to repo,
            "Rilis" to "$repo/releases",
            "Laporkan masalah" to "$repo/issues",
            "Lisensi MIT" to "$repo/blob/main/LICENSE",
            "Komponen pihak ketiga" to "$repo/blob/main/THIRD_PARTY_NOTICES.md",
        )
        val labels: Array<CharSequence> = (links.map { it.first } + "Salin log (disanitasi)" + "Pemulihan" + "Salin info perangkat").toTypedArray()
        VailsDialog.Builder(this)
            .setTitle("Vails v${versionName()}")
            .setMessage("Suite media open-source untuk Android. Dibuat oleh Zeoxf.\nMode router: ${router.mode.name.lowercase()}")
            .setItems(labels) { _, which ->
                when (which) {
                    in links.indices -> UpdateChecker.open(this, links[which].second)
                    links.size -> {
                        val ok = DiagLog.copySanitized(this)
                        com.vails.core.ui.VailsToast.show(this, if (ok) "Log tersanitasi disalin (token & path perangkat disamarkan)" else "Gagal menyalin log")
                    }
                    links.size + 1 -> showRecovery(null)
                    else -> com.vails.core.ui.AppTools.copyDeviceInfo(this, versionName())
                }
            }
            .setNegativeButton("Tutup", null)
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
        const val STATE_MODULE = "active_module"
        const val REQ_THEME_IMPORT = 4201
    }
}
