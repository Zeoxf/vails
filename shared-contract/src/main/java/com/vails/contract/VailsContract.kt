package com.vails.contract

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle

object VailsContract {
    const val PERMISSION_MODULE_ACCESS = "com.vails.permission.MODULE_ACCESS"

    const val EXTRA_MODULE_ID = "com.vails.extra.MODULE_ID"
    const val EXTRA_ACTION = "com.vails.extra.ACTION"
    const val EXTRA_PARAMS = "com.vails.extra.PARAMS"

    const val ACTION_OPEN = "open"
}

/** Serialisasi ModuleRequest <-> Intent. Satu-satunya format yang boleh dipakai antar-APK. */
object ModuleIntents {

    /**
     * Mengisi [intent] dengan isi [request]. URI masukan dikirim lewat ClipData
     * dan selalu disertai FLAG_GRANT_READ_URI_PERMISSION.
     */
    fun fill(intent: Intent, request: ModuleRequest): Intent {
        intent.putExtra(VailsContract.EXTRA_MODULE_ID, request.moduleId)
        intent.putExtra(VailsContract.EXTRA_ACTION, request.action)
        val params = Bundle()
        request.params.forEach { (k, v) -> params.putString(k, v) }
        intent.putExtra(VailsContract.EXTRA_PARAMS, params)

        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (request.inputUris.isNotEmpty()) {
            val clip = ClipData.newRawUri("vails-input", request.inputUris.first())
            request.inputUris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            intent.clipData = clip
        }
        return intent
    }

    fun parse(intent: Intent): ModuleRequest {
        val params = mutableMapOf<String, String>()
        intent.getBundleExtra(VailsContract.EXTRA_PARAMS)?.let { bundle ->
            for (key in bundle.keySet()) {
                bundle.getString(key)?.let { params[key] = it }
            }
        }
        val uris = mutableListOf<Uri>()
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i).uri?.let { uris.add(it) }
            }
        }
        return ModuleRequest(
            moduleId = intent.getStringExtra(VailsContract.EXTRA_MODULE_ID).orEmpty(),
            action = intent.getStringExtra(VailsContract.EXTRA_ACTION) ?: VailsContract.ACTION_OPEN,
            inputUris = uris,
            params = params,
        )
    }
}
