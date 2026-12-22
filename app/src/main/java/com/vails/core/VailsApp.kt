package com.vails.core

import android.app.Application
import android.content.res.Configuration
import com.vails.contract.VailsFiles
import com.vails.core.library.Library
import com.vails.core.theme.ThemeManager

class VailsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Pastikan folder yang dirujuk file_paths.xml sudah ada.
        VailsFiles.ensureDirs(this)
        // Tema aktif (default bawaan bila belum ada pilihan / pack rusak).
        ThemeManager.init(this)
        com.vails.contract.ModuleRouter.defaultViewStyler =
            com.vails.contract.ViewStyler { ThemeManager.current.apply(it) }
        // Indeks pustaka + catatan; jadi resolver aset bersama untuk ModuleRouter.
        Library.init(this)
        registerActivityLifecycleCallbacks(com.vails.core.ui.VailsToast)
    }

    /** HP berpindah mode gelap/terang: bila "Ikuti tema sistem" aktif, tema ikut berganti. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        ThemeManager.onSystemConfigurationChanged(newConfig)
    }
}
