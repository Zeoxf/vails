package com.vails.core

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.ModuleCatalog
import com.vails.contract.ModuleRequest
import com.vails.contract.ModuleResult
import com.vails.core.downloader.DownloaderActivity
import com.vails.core.pm.PackageManagerActivity
import com.vails.core.router.ModuleRouter
import com.vails.core.router.RouterMode
import com.vails.core.ui.Ui
import com.vails.core.viewer.ViewerActivity

class MainActivity : Activity() {

    private lateinit var router: ModuleRouter
    private lateinit var modeText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("vails", MODE_PRIVATE)
        router = ModuleRouter(this, RouterMode.fromName(prefs.getString(KEY_MODE, null)))

        val (scroll, root) = Ui.page(this)
        root.addView(Ui.title(this, "Vails"))

        @Suppress("DEPRECATION")
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        root.addView(Ui.body(this, "Core $version • open-source media suite"))

        modeText = Ui.body(this, "")
        root.addView(modeText)
        root.addView(Switch(this).apply {
            text = "Mode Split (simulasi rilis: modul = APK terpisah)"
            isChecked = router.mode == RouterMode.SPLIT
            setOnCheckedChangeListener { _, on ->
                router.mode = if (on) RouterMode.SPLIT else RouterMode.MONOLITH
                prefs.edit().putString(KEY_MODE, router.mode.name).apply()
                updateModeText()
            }
        })
        updateModeText()

        root.addView(Ui.button(this, "Viewer") { startActivity(Intent(this, ViewerActivity::class.java)) })
        root.addView(Ui.button(this, "Downloader") { startActivity(Intent(this, DownloaderActivity::class.java)) })
        root.addView(Ui.button(this, "Package Manager") { startActivity(Intent(this, PackageManagerActivity::class.java)) })

        root.addView(Ui.body(this, "Modul"))
        for (d in ModuleCatalog.all) {
            root.addView(Ui.button(this, "Buka ${d.displayName}") {
                handle(router.route(ModuleRequest(d.id)))
            })
        }
        setContentView(scroll)
    }

    private fun updateModeText() {
        modeText.text = when (router.mode) {
            RouterMode.MONOLITH -> "Mode: MONOLITH (handler in-process)"
            RouterMode.SPLIT -> "Mode: SPLIT (Intent eksplisit ke plugin APK)"
        }
    }

    private fun handle(result: ModuleResult) {
        when (result) {
            is ModuleResult.Launched -> Unit
            is ModuleResult.Completed -> toast(result.message)
            is ModuleResult.NotInstalled -> {
                toast("${result.descriptor.displayName} belum terpasang — buka Package Manager")
                startActivity(Intent(this, PackageManagerActivity::class.java))
            }
            is ModuleResult.Failure -> toast(result.reason)
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val KEY_MODE = "router_mode"
    }
}
