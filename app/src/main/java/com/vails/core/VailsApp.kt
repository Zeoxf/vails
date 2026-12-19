package com.vails.core

import android.app.Application
import com.vails.contract.VailsFiles

class VailsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // Pastikan folder yang dirujuk file_paths.xml sudah ada.
        VailsFiles.ensureDirs(this)
    }
}
