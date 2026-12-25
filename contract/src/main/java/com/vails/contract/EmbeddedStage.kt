package com.vails.contract

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup

/** Layar fitur yang bisa ditanam di beranda tanpa core mengimpor kelas fitur. */
interface EmbeddedStage {
    fun create(intent: Intent?, state: Bundle?)
    fun start()
    fun stop()
    fun applyTheme()
    fun result(requestCode: Int, resultCode: Int, data: Intent?)
    fun save(out: Bundle)
    fun close()
}

/** Diisi core agar stage fitur bisa memakai tema (tag vt:*) tanpa mengimpor kelas core. */
fun interface ViewStyler {
    fun style(root: android.view.View)
}

/** Diimplementasikan ModuleEntry yang punya stage. */
interface StageProvider {
    fun createStage(activity: Activity, container: ViewGroup): EmbeddedStage
}

/** Stage dengan bar atas sendiri: core menyembunyikan header beranda dan mengisi [onMenu]. */
interface FullScreenStage : EmbeddedStage {
    var onMenu: (() -> Unit)?
}
