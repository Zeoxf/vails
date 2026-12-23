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
import com.vails.core.theme.ThemeApplier
import com.vails.core.theme.ThemeImporter
import com.vails.core.theme.ThemeManager
import com.vails.core.theme.ThemePickerDialog
import com.vails.core.theme.ThemeRegistry
import com.vails.core.ui.DualEdgeDrawerLayout
import com.vails.core.ui.DualEdgeDrawerLayout.Side
import com.vails.core.ui.ModuleCardPanel
import com.vails.core.ui.Ui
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
    private lateinit var bridge: TermuxBridge
    private lateinit var drawer: DualEdgeDrawerLayout
    private lateinit var panel: DownloaderPanel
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
    private val worker = Executors.newSingleThreadExecutor()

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
        askNotificationPermissionOnce()
        val mode = RouterPrefs.load(this)
        router = ModuleRouter(this, mode)
        bridge = TermuxBridgeFactory.create(this)

        activeModule = savedInstanceState?.getString(STATE_MODULE)
            ?.let { id -> ModuleId.values().firstOrNull { it.id == id } }
            ?: ModuleId.DOWNLOADER

        setContentView(R.layout.activity_main)
        drawer = findViewById(R.id.drawerRoot)

        // --- Konten default: Downloader
        panel = DownloaderPanel(this, router) { entries -> onQueueChanged(entries) }
        findViewById<FrameLayout>(R.id.panelHost).addView(
            panel.root,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        // --- Kartu modul (untuk modul non-inline)
        moduleCard = ModuleCardPanel(this) { module ->
            Ui.report(this, if (router.statusOf(module) == ModuleStatus.NOT_INSTALLED) router.openPackageManager() else router.route(module))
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
        openRequested(intent)

        // Tema: terapkan sekarang + re-render otomatis tiap tema berubah (tag vt:* + bagian dinamis).
        ThemeManager.bind(this, drawer) { t -> onThemeApplied(t); albumView?.let { t.apply(it); album?.buildAdapter() }; converter?.applyTheme(); editor?.applyTheme() }

        // Pulihkan drawer yang sedang terbuka (mis. setelah rotasi).
        savedInstanceState?.getString(STATE_DRAWER)
            ?.let { name -> runCatching { Side.valueOf(name) }.getOrNull() }
            ?.let { drawer.openDrawer(it, animate = false) }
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
        panel.attach()
        if (activeModule == ModuleId.VIEWER) album?.reload()
        bridge = TermuxBridgeFactory.create(this, DownloadEngine.get(this).settingsStore.load().bridgeDir)
        refreshPackageSummary()
        refreshProviderSummary()
        refreshStatus()
    }

    override fun onPause() {
        panel.detach()
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdown()
        album?.close()
        converter?.close()
        editor?.close()
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        drawer.openSide?.let { outState.putString(STATE_DRAWER, it.name) }
        outState.putString(STATE_MODULE, activeModule.id)
        val saved = album?.let { a -> Bundle().also { a.save(it) } } ?: albumState
        outState.putBundle("album", saved)
        outState.putBundle("editor", editor?.let { e -> Bundle().also { e.save(it) } } ?: editorState)
        outState.putBundle("converter", converter?.let { c -> Bundle().also { c.save(it) } } ?: converterState)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawer.isOpen -> drawer.closeDrawers()
            activeModule == ModuleId.VIEWER && album?.back() == true -> Unit
            activeModule != ModuleId.DOWNLOADER -> showModule(ModuleId.DOWNLOADER) // kembali ke default
            else -> super.onBackPressed()
        }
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
        showModule(module)
    }

    /** Jadikan [module] aktif: ganti konten beranda, tanda aktif di drawer kiri, dan slot ringkasan. */
    private fun showModule(module: ModuleId) {
        activeModule = module
        val inline = module == ModuleId.DOWNLOADER
        compactHeader(inline || module == ModuleId.VIEWER)
        panel.root.visibility = if (inline) View.VISIBLE else View.GONE
        moduleCard.root.visibility = if (inline) View.GONE else View.VISIBLE
        showAlbum(module == ModuleId.VIEWER)
        showConverter(module == ModuleId.CONVERTER && router.statusOf(module) == ModuleStatus.AVAILABLE)
        showEditor(module == ModuleId.EDITOR)
        navRows.forEach { r -> findViewById<View>(r.row).isActivated = r.module == module }
        findViewById<View>(R.id.homeScroll).scrollTo(0, 0)
        updateHeader()
        refreshSummary()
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
        if (show && editor == null) {
            val frame = FrameLayout(this)
            router.createStage(ModuleId.EDITOR, this, frame)?.let {
                if (it is com.vails.contract.FullScreenStage) {
                    it.onMenu = { drawer.openDrawer(Side.LEFT) }
                    findViewById<FrameLayout>(R.id.contentRoot).addView(frame, 1, FrameLayout.LayoutParams(-1, -1))
                } else placeStage(frame)
                it.create(null, editorState)
                editor = it
                editorView = frame
            }
        }
        editorView?.visibility = if (show) View.VISIBLE else View.GONE
        // Header awan hanya disembunyikan bila stage Editor membawa bar atasnya sendiri.
        findViewById<View>(R.id.homeOverlay).visibility =
            if (show && editor is com.vails.contract.FullScreenStage) View.GONE else View.VISIBLE
        if (show && editor != null) {
            findViewById<View>(R.id.homeScroll).visibility = View.GONE
            editor?.start()
        } else editor?.stop()
    }

    /** Gagal dibuat = kartu modul tetap tampil sebagai fallback. */
    private fun createConverter() {
        val frame = FrameLayout(this)
        val stage = router.createStage(ModuleId.CONVERTER, this, frame) ?: return
        placeStage(frame)
        stage.create(null, converterState)
        converter = stage
        converterView = frame
    }

    private fun placeStage(view: View) {
        val host = findViewById<FrameLayout>(R.id.contentRoot)
        host.addView(view, 1, FrameLayout.LayoutParams(-1, -1))
        val overlay = findViewById<View>(R.id.homeOverlay)
        fun place() {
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
        host.addView(view, 1) // di bawah homeOverlay
        view.setPadding(view.paddingLeft, 0, view.paddingRight, view.paddingBottom)
        val overlay = findViewById<View>(R.id.homeOverlay)
        val stage = com.vails.core.album.AlbumStage(this, view).also { album = it }
        stage.create(albumState)
        ThemeManager.current.apply(view)
        stage.onScroll = { updateHeader() }
        fun place() { stage.setTopSpace(overlay.height); updateHeader() }
        overlay.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> view.post { place() } }
        view.post { place() }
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
        findViewById<View>(R.id.rowProvider).setOnClickListener {
            drawer.closeDrawers()
            startActivity(Intent(this, ProviderSettingsScreen::class.java))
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
        if (::router.isInitialized && ::bridge.isInitialized) refreshSummary()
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
        val reason = bridge.unavailableReason()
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
            "${downloadSummary.describe()} · ${if (bridge.unavailableReason() == null) "Bridge siap" else "Bridge off"}"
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
        panel.onThemeChanged()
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
        if (requestCode != REQ_THEME_IMPORT) album?.result(requestCode, resultCode, data)
        if (requestCode != REQ_THEME_IMPORT) run { converter?.result(requestCode, resultCode, data); editor?.result(requestCode, resultCode, data) }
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
            .setPositiveButton("Tutup", null).show()
    }

    private fun showBridgeDialog() {
        val reason = bridge.unavailableReason()
        val msg = if (reason == null) {
            "Siap.\n\ninbox: ${bridge.inbox.path}\noutbox: ${bridge.outbox.path}"
        } else {
            "Tidak tersedia: $reason\n\nOpsional — aplikasi tetap berjalan penuh tanpa Termux. Lihat docs/BRIDGE.md."
        }
        VailsDialog.Builder(this).setTitle("Termux Bridge").setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun showAboutDialog() {
        VailsDialog.Builder(this)
            .setTitle("Vails")
            .setMessage(
                "Open-source modular media suite\n" +
                    "Versi ${versionName()}\n" +
                    "Mode router: ${router.mode.name.lowercase()}"
            )
            .setNeutralButton("Salin log (disanitasi)") { _, _ ->
                val ok = DiagLog.copySanitized(this)
                com.vails.core.ui.VailsToast.show(this, if (ok) "Log tersanitasi disalin (token & path perangkat disamarkan)" else "Gagal menyalin log")
            }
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
        const val STATE_MODULE = "active_module"
        const val REQ_THEME_IMPORT = 4201
    }
}
