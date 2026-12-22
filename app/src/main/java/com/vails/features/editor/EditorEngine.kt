package com.vails.features.editor

import com.vails.contract.*
import java.io.File
import java.util.UUID

data class Keyframe(val timeMs: Long, val value: Float, val ease: Boolean = false)

data class EditState(
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val filter: String = "none",
    val vignette: Boolean = false,
    val cropSquare: Boolean = false,
    val grade: String = "none",
    val exposureKeys: List<Keyframe> = emptyList(),
    val lut: String = "",
    val inMs: Long = 0,
    val outMs: Long = 0,
    val overlay: String = "",
    val blend: String = "normal",
    val opacity: Float = .5f,
) {
    /** Interpolasi keyframe; ease = smoothstep menuju keyframe berikutnya. */
    fun exposureAt(t: Long): Float {
        val a = exposureKeys.lastOrNull { it.timeMs <= t }
        val b = exposureKeys.firstOrNull { it.timeMs > t }
        if (a == null) return b?.value ?: exposure
        if (b == null) return a.value
        var f = (t - a.timeMs).toFloat() / (b.timeMs - a.timeMs)
        if (a.ease) f = f * f * (3 - 2 * f)
        return a.value + (b.value - a.value) * f
    }

    /** Matriks warna 4x5 (format android.graphics.ColorMatrix). */
    fun matrix(t: Long = 0): FloatArray {
        val s = if (filter == "mono") 0f else saturation
        val (r, b) = when (grade) { "warm" -> 1.1f to 0.9f; "cool" -> 0.9f to 1.1f; else -> 1f to 1f }
        val gain = floatArrayOf(r, 1f, b)
        val lum = floatArrayOf(0.213f, 0.715f, 0.072f)
        val off = 128f * (1 - contrast) + 255f * exposureAt(t) + if (filter == "fade") 24f else 0f
        val m = FloatArray(20)
        for (row in 0..2) {
            for (col in 0..2) m[row * 5 + col] = contrast * gain[row] * (lum[col] * (1 - s) + if (row == col) s else 0f)
            m[row * 5 + 4] = off
        }
        m[18] = 1f
        return m
    }
}

/** Logika bersama semua tier: state, undo/redo, commit. Tidak bergantung pada View. */
class EditorEngine(initial: EditState = EditState()) {
    var state = initial
        private set
    private val undo = ArrayList<EditState>()
    private val redo = ArrayList<EditState>()

    fun apply(next: EditState) {
        if (next == state) return
        undo.add(state)
        if (undo.size > 50) undo.removeAt(0)
        redo.clear()
        state = next
    }

    fun undo() { undo.removeLastOrNull2()?.let { redo.add(state); state = it } }
    fun redo() { redo.removeLastOrNull2()?.let { undo.add(state); state = it } }
    fun reset(s: EditState = EditState()) { undo.clear(); redo.clear(); state = s }

    // removeLastOrNull() stdlib bentrok dengan API 35; pakai indeks.
    private fun ArrayList<EditState>.removeLastOrNull2() = if (isEmpty()) null else removeAt(size - 1)

    /** Berkas baru + entri indeks; bila indeks gagal, berkas baru dihapus. Sumber tidak disentuh. */
    fun commit(stage: File, dir: File, name: String, mime: String, sink: AssetSink): MediaAsset {
        val sha = SecurityUtils.sha256Hex(stage)
        val out = MediaCommit.commit(stage, dir, name, sha)
        try {
            val asset = MediaAsset(
                id = UUID.randomUUID().toString(), uri = out.toURI().toString(), mimeType = mime,
                kind = AssetKind.fromMime(mime) ?: AssetKind.PHOTO, title = out.name,
                sha256 = sha, sizeBytes = out.length(), capturedAt = System.currentTimeMillis(),
            )
            sink.add(asset)
            return asset
        } catch (e: Exception) {
            out.delete()
            throw CommitException(CommitCode.INDEX_ERR, e.javaClass.simpleName)
        }
    }
}
