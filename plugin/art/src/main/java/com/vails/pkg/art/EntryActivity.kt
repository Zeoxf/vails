package com.vails.pkg.art

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.vails.features.art.ArtActivity

/** Pintu masuk yang dipanggil ModuleRouter dari aplikasi utama. */
class EntryActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val next = Intent(intent).setClass(this, ArtActivity::class.java)
        next.flags = intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        startActivity(next)
        finish()
    }
}
