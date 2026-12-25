package com.vails.core

import android.app.Application
import android.content.res.Configuration
import com.vails.contract.VailsFiles
import com.vails.core.library.Library
import com.vails.core.recovery.Recovery
import com.vails.core.theme.ThemeManager

class VailsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Recovery.install(this) // paling awal: inisialisasi di bawah ikut tercatat
        // Tiap subsistem terpisah: satu yang gagal tidak menghalangi beranda.
        // Pastikan folder yang dirujuk file_paths.xml sudah ada.
        Recovery.guard("storage", "init folder") { VailsFiles.ensureDirs(this) }
        // Tema aktif (default bawaan bila belum ada pilihan / pack rusak / tema diisolasi).
        Recovery.guard("theme", "init tema", mark = true) { ThemeManager.init(this, safe = Recovery.blocksRestore("theme")) }
        com.vails.contract.ModuleRouter.defaultViewStyler =
            com.vails.contract.ViewStyler { ThemeManager.current.apply(it) }
        // Indeks pustaka + catatan; jadi resolver aset bersama untuk ModuleRouter.
        Recovery.guard("library", "init pustaka") { Library.init(this) }
        registerActivityLifecycleCallbacks(com.vails.core.ui.VailsToast)
    }

    /** HP berpindah mode gelap/terang: bila "Ikuti tema sistem" aktif, tema ikut berganti. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        Recovery.guard("theme", "ganti mode sistem") { ThemeManager.onSystemConfigurationChanged(newConfig) }
    }
}
