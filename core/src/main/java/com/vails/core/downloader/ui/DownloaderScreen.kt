package com.vails.core.downloader.ui

import android.app.Activity
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import com.vails.contract.ModuleRouter
import com.vails.core.R
import com.vails.core.RouterPrefs
import com.vails.core.recovery.Recovery
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui

/**
 * Layar Downloader mandiri (dipanggil ModuleRouter → DownloaderEntry).
 * Isinya sama dengan modul default di beranda: [DownloaderPanel].
 */
class DownloaderScreen : Activity() {
    override fun attachBaseContext(base: android.content.Context) =
        super.attachBaseContext(com.vails.core.ui.AppTools.scaled(base))


    private var panel: DownloaderPanel? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Recovery.enter(this, "downloader") {
            title = "Downloader"
            val router = ModuleRouter(this@DownloaderScreen, RouterPrefs.load(this@DownloaderScreen))
            val panel = DownloaderPanel(this@DownloaderScreen, router).also { this@DownloaderScreen.panel = it }

            val column = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, Ui.dp(this@DownloaderScreen, 16), 0, 0)
                addView(Ui.title(this@DownloaderScreen, "Downloader").apply {
                    tag = "vt:text vt:font.display"
                    val h = Ui.dp(this@DownloaderScreen, 20)
                    setPadding(h, 0, h, Ui.dp(this@DownloaderScreen, 12))
                })
                addView(
                    panel.root,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
            val scroll = ScrollView(this).apply {
                setBackgroundColor(getColor(R.color.vails_background))
                tag = "vt:window"
                addView(column)
            }
            setContentView(scroll)
            ThemeManager.bind(this, scroll) { panel.onThemeChanged() }
        }
    }

    override fun onResume() {
        super.onResume()
        panel?.attach()
    }

    override fun onPause() {
        panel?.detach()
        super.onPause()
    }
}
