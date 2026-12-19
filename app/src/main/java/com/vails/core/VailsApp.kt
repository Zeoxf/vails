package com.vails.core

import android.app.Application
import com.vails.contract.VailsFiles
import com.vails.core.theme.ThemeManager

class VailsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Pastikan folder yang dirujuk file_paths.xml sudah ada.
        VailsFiles.ensureDirs(this)
        // Tema aktif (default bawaan bila belum ada pilihan / pack rusak).
        ThemeManager.init(this)
    }
}
