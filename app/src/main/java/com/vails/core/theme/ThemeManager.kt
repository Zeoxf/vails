package com.vails.core.theme

import android.app.Activity
import android.app.Application
import android.content.Context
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

    fun init(application: Application) {
        app = application
        registry = ThemeRegistry(application)
        val wanted = ThemePrefs.load(application)
        val entry = registry.find(wanted) ?: registry.default()
        applier = build(entry)
        if (entry.spec.id != wanted) ThemePrefs.save(application, entry.spec.id)
    }

    fun addListener(l: Listener): () -> Unit {
        listeners += l
        return { listeners -= l }
    }

    /** Ganti tema aktif. false bila id tidak ditemukan. */
    fun select(id: String): Boolean {
        val entry = registry.find(id) ?: return false
        ThemePrefs.save(app, entry.spec.id)
        applier = build(entry)
        notifyChanged()
        return true
    }

    /**
     * Pindai ulang registry dan bangun ulang tema aktif (mis. pack aktif diganti versi baru).
     * Bila tema aktif sudah dihapus → kembali ke default.
     */
    fun reload() {
        val wanted = ThemePrefs.load(app)
        val entry = registry.find(wanted) ?: registry.default()
        if (entry.spec.id != wanted) ThemePrefs.save(app, entry.spec.id)
        applier = build(entry)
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
