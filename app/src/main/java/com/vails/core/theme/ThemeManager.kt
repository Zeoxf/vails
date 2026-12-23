package com.vails.core.theme

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import com.vails.contract.VailsThemeDefaults
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pemegang tema aktif + pemberitahuan perubahan (callback, tanpa dependensi coroutines/StateFlow
 * agar build tetap ringan di Code on the Go).
 *
 *  - [current]            : [ThemeApplier] aktif (selalu valid; fallback ke tema default bawaan).
 *  - [addListener]        : dipanggil di main thread setiap tema/registry berubah; mengembalikan fungsi unsubscribe.
 *  - [bind]               : terapkan tema ke satu Activity + pohon view-nya, dan re-render otomatis saat tema berubah.
 *  - [select]/[reload]    : ganti tema / pindai ulang registry (setelah impor atau hapus).
 *
 * Panggil [init] sekali dari Application.onCreate. Semua pemanggilan API publik dari main thread.
 */
object ThemeManager {

    fun interface Listener {
        fun onThemeChanged(applier: ThemeApplier)
    }

    private lateinit var app: Application
    lateinit var registry: ThemeRegistry
        private set

    @Volatile
    private var applier: ThemeApplier? = null

    private val listeners = CopyOnWriteArrayList<Listener>()
    private val main = Handler(Looper.getMainLooper())

    /** Tema aktif. Wajib setelah [init]; bila registry kosong/rusak, [init] sudah jatuh ke tema default bawaan. */
    val current: ThemeApplier
        get() = applier ?: ThemeApplier(app, VailsThemeDefaults.spec, null).also { applier = it } // fallback mutlak

    val activeId: String get() = current.spec.id

    @Volatile
    private var systemNight = false

    /** [safe] = lewati pack tersimpan (tanpa mengubah pilihan pengguna). */
    fun init(application: Application, safe: Boolean = false) {
        app = application
        registry = ThemeRegistry(application)
        if (safe) return useSafeTheme()
        systemNight = isNight(application.resources.configuration)
        applier = build(effectiveEntry())
    }

    /** Tema bawaan dari kode; preferensi tersimpan tidak disentuh. */
    fun useSafeTheme() {
        applier = ThemeApplier(app, VailsThemeDefaults.spec, null)
    }

    private fun isNight(c: Configuration) = (c.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** true bila HP sedang memakai tema gelap. */
    val isSystemNight: Boolean get() = systemNight

    val followSystem: Boolean get() = ThemePrefs.followSystem(app)

    /**
     * Tema yang berlaku: bila [followSystem] aktif → tema slot gelap/terang sesuai HP; selain itu pilihan manual.
     * Id yang hilang/rusak jatuh ke tema bawaan yang sesuai (tidak pernah gagal).
     */
    private fun effectiveEntry(): ThemeEntry {
        if (ThemePrefs.followSystem(app)) {
            val id = ThemePrefs.slot(app, systemNight)
            return registry.find(id)
                ?: (if (systemNight) registry.default() else registry.find(ThemePrefs.DEFAULT_LIGHT_ID) ?: registry.default())
        }
        val wanted = ThemePrefs.load(app)
        val entry = registry.find(wanted) ?: registry.default()
        if (entry.spec.id != wanted) ThemePrefs.save(app, entry.spec.id)
        return entry
    }

    /** Aktif/nonaktifkan "Ikuti tema sistem". Saat diaktifkan, tema yang sedang dipakai mengisi slot mode-nya. */
    fun setFollowSystem(on: Boolean) {
        if (on) ThemePrefs.setSlot(app, current.spec.dark, current.spec.id)
        ThemePrefs.setFollowSystem(app, on)
        if (!on) ThemePrefs.save(app, current.spec.id)
        applier = build(effectiveEntry())
        notifyChanged()
    }

    /** Dipanggil Application.onConfigurationChanged: HP berpindah gelap/terang → tema ikut berganti. */
    fun onSystemConfigurationChanged(newConfig: Configuration) {
        if (!::app.isInitialized) return
        val night = isNight(newConfig)
        if (night == systemNight) return
        systemNight = night
        if (previewing) return // pratinjau berjalan: jangan timpa; efektif lagi saat cancel/commit
        if (!ThemePrefs.followSystem(app)) return
        val entry = effectiveEntry()
        if (entry.spec.id != current.spec.id) {
            applier = build(entry)
            notifyChanged()
        }
    }

    fun addListener(l: Listener): () -> Unit {
        listeners += l
        return { listeners -= l }
    }

    /** Ganti tema aktif. false bila id tidak ditemukan. */
    fun select(id: String): Boolean {
        val entry = registry.find(id) ?: return false
        ThemePrefs.save(app, entry.spec.id)
        // Mode ikuti sistem: tema ini mengisi slot sesuai sifatnya (gelap/terang); yang tampil tetap ditentukan HP.
        if (ThemePrefs.followSystem(app)) ThemePrefs.setSlot(app, entry.spec.dark, entry.spec.id)
        applier = build(effectiveEntry())
        notifyChanged()
        return true
    }

    /**
     * Pindai ulang registry dan bangun ulang tema aktif (mis. pack aktif diganti versi baru).
     * Bila tema aktif sudah dihapus → kembali ke default.
     */
    fun reload() {
        applier = build(effectiveEntry())
        notifyChanged()
    }

    // ---- Hot-Preview (1.1.8) --------------------------------------------------------------
    // Pratinjau tema tanpa menyimpan pilihan. Semua layar yang sudah di-bind ikut berubah lewat listener.

    @Volatile
    private var previewing = false

    val isPreviewing: Boolean get() = previewing

    /** Tampilkan tema [id] sementara. false bila id tidak ditemukan. Pilihan tersimpan TIDAK berubah. */
    fun startPreview(id: String): Boolean {
        val entry = registry.find(id) ?: return false
        previewing = true
        applier = build(entry)
        notifyChanged()
        return true
    }

    /** Batalkan pratinjau dan kembali ke tema yang berlaku. */
    fun cancelPreview() {
        if (!previewing) return
        previewing = false
        applier = build(effectiveEntry())
        notifyChanged()
    }

    /** Aktifkan tema yang sedang dipratinjau. false bila tidak sedang pratinjau. */
    fun commitPreview(): Boolean {
        if (!previewing) return false
        val id = current.spec.id
        previewing = false
        return select(id)
    }

    // ---- Aksen per-modul (1.1.8) ----------------------------------------------------------

    /** Warna indikator modul: override pengguna bila ada, selain itu aksen tema aktif. */
    fun accentFor(moduleId: String): Int =
        (if (::app.isInitialized) ModuleAccentPrefs.get(app, moduleId) else null) ?: current.colors.accent

    fun setModuleAccent(moduleId: String, color: Int?) {
        ModuleAccentPrefs.set(app, moduleId, color)
        notifyChanged()
    }

    private fun build(entry: ThemeEntry) = ThemeApplier(app, entry.spec, entry.dir)

    private fun notifyChanged() {
        val a = current
        val run = Runnable { listeners.forEach { it.onThemeChanged(a) } }
        if (Looper.myLooper() == Looper.getMainLooper()) run.run() else main.post(run)
    }

    /**
     * Terapkan tema ke [activity] (window, status bar) dan [root], lalu ulangi setiap tema berubah.
     * Listener otomatis dilepas saat Activity di-destroy. [onApplied] untuk bagian yang tidak bisa
     * ditangani tag (mis. drawable kubah, status dinamis).
     */
    fun bind(activity: Activity, root: View, onApplied: (ThemeApplier) -> Unit = {}) {
        fun render(t: ThemeApplier) {
            t.applyWindow(activity)
            t.apply(root)
            onApplied(t)
        }
        render(current)
        val remove = addListener { t -> if (!activity.isDestroyed) render(t) }
        val application = activity.application
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(a: Activity) {
                if (a === activity) {
                    remove()
                    application.unregisterActivityLifecycleCallbacks(this)
                }
            }
            override fun onActivityCreated(a: Activity, s: Bundle?) = Unit
            override fun onActivityStarted(a: Activity) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivityStopped(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) = Unit
        })
    }

    /** Konteks aplikasi (untuk helper yang butuh Context tanpa Activity). */
    fun appContext(): Context = app
}
