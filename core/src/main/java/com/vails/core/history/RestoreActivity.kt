package com.vails.core.history

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/** Pengguna memilih sendiri berkas pengganti. */
class RestoreActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        try {
            startActivityForResult(
                Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1
            )
        } catch (e: Exception) {
            finish()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        val key = intent.getStringExtra(EXTRA_KEY)
        if (resultCode == RESULT_OK && uri != null && key != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: SecurityException) {
                // Penyedia tidak memberi izin permanen.
            }
            val ok = HistoryCenter.relink(applicationContext, key, uri)
            Toast.makeText(applicationContext, if (ok) "Dikembalikan" else "Gagal mengembalikan", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    companion object {
        const val EXTRA_KEY = "key"
    }
}
