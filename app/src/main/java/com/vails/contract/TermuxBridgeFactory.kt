package com.vails.contract

import android.content.Context
import android.content.pm.PackageManager

/** Pembuat TermuxBridge untuk Android: deteksi Termux + folder bridge default. */
object TermuxBridgeFactory {
    const val TERMUX_PACKAGE = "com.termux"

    fun create(context: Context): TermuxBridge =
        TermuxBridge(
            baseDir = VailsFiles.bridgeDir(context),
            termuxInstalled = { isTermuxInstalled(context) },
        )

    @Suppress("DEPRECATION")
    fun isTermuxInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(TERMUX_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
