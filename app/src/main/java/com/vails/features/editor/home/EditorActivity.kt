package com.vails.features.editor.home

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.FrameLayout
import com.vails.contract.EditorInbox
import com.vails.features.editor.EditorProject
import com.vails.features.editor.EditorStage
import java.io.File

/** Layar editor untuk satu project; hasil suntingan disimpan per project. */
class EditorActivity : Activity() {
    private lateinit var stage: EditorStage
    private lateinit var file: File

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        file = File(filesDir, "editor_${intent.getLongExtra(ID, 0)}.json")
        val frame = FrameLayout(this).apply { fitsSystemWindows = true }
        setContentView(frame)
        stage = EditorStage(this, frame)
        stage.onMenu = { finish() }
        val saved = runCatching { file.readText() }.getOrNull()
        val state = savedInstanceState ?: saved?.let { Bundle().apply { putString("project", it) } }
        stage.create(null, state)
        if (state == null) {
            EditorInbox.tier = intent.getStringExtra(TIER)
            EditorInbox.uri = intent.getStringExtra(URI)?.takeIf { it.isNotEmpty() }
        }
    }

    override fun onResume() {
        super.onResume()
        stage.start()
    }

    override fun onPause() {
        stage.stop()
        keep()
        super.onPause()
    }

    /** Snapshot tanpa media tidak boleh menimpa simpanan lama (mis. sumber gagal dibaca). */
    private fun keep() = runCatching {
        val out = Bundle().also(stage::save)
        val text = out.getString("project") ?: return@runCatching
        if (!file.exists() || EditorProject.decode(text).uri.isNotEmpty()) file.writeText(text)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        stage.save(outState)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        stage.result(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        stage.close()
        super.onDestroy()
    }

    companion object {
        const val ID = "projectId"
        const val URI = "uri"
        const val TIER = "tier"
    }
}
