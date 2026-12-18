package com.vails.core

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.ModuleId
import com.vails.contract.ModuleResult
import com.vails.contract.ModuleRouter
import com.vails.core.downloader.DownloaderScreen
import com.vails.core.viewer.ViewerScreen

class MainActivity : Activity() {

    private val router by lazy { ModuleRouter(this, ModuleRouter.Mode.MONOLITH) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<TextView>(R.id.tvSubtitle).text =
            "Open-source modular media suite • mode ${router.mode.name.lowercase()}"

        // Fitur inti (satu APK dengan core): langsung.
        findViewById<Button>(R.id.btnViewer).setOnClickListener {
            startActivity(Intent(this, ViewerScreen::class.java))
        }
        findViewById<Button>(R.id.btnDownloader).setOnClickListener {
            startActivity(Intent(this, DownloaderScreen::class.java))
        }

        // Modul fitur: hanya lewat ModuleRouter.
        findViewById<Button>(R.id.btnConverter).setOnClickListener { open(ModuleId.CONVERTER) }
        findViewById<Button>(R.id.btnEditor).setOnClickListener { open(ModuleId.EDITOR) }
        findViewById<Button>(R.id.btnArt).setOnClickListener { open(ModuleId.ART) }
    }

    private fun open(module: ModuleId) {
        val message = when (val result = router.route(module)) {
            is ModuleResult.Success -> result.message
            is ModuleResult.NotInstalled -> "${result.module.displayName} belum terpasang"
            is ModuleResult.Failure -> result.reason
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }
}
