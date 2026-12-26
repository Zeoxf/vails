package com.vails.features.editor

import com.vails.contract.*
import java.io.File
import java.util.UUID

data class Keyframe(val timeMs: Long, val value: Float, val ease: Boolean = false)

/** Klip video sambungan setelah media utama. */
data class Clip(val uri: String, val durationMs: Long, val inMs: Long = 0, val outMs: Long = durationMs) {
    val lengthMs get() = (outMs - inMs).coerceAtLeast(0)
}

/** Parameter yang bisa dianimasikan; [base] = nilai netral (tengah kurva). */
enum class KeyParam(val label: String, val base: Float) { EXPOSURE("Exposure", 0f), CONTRAST("Kontras", 1f), SATURATION("Saturasi", 1f) }

data class EditState(
    val exposure: Float = 0f,
    val contrast: Float = 1f,
    val saturation: Float = 1f,
    val filter: String = "none",
    val vignette: Boolean = false,
    val crop: String = "none",
    val grade: String = "none",
    val exposureKeys: List<Keyframe> = emptyList(),
    val lut: String = "",
    val inMs: Long = 0,
    val outMs: Long = 0,
    val overlay: String = "",
    val blend: String = "normal",
    val opacity: Float = .5f,
    val rotation: Int = 0,
    val mask: String = "none",
    val track2: String = "",
    val track2Volume: Float = .5f,
    val track2OffsetMs: Long = 0,
    val contrastKeys: List<Keyframe> = emptyList(),
    val saturationKeys: List<Keyframe> = emptyList(),
    val clips: List<Clip> = emptyList(),
    val fx: List<Fx> = emptyList(),
    val text: String = "",
    val textColor: Int = -1,
    val textSize: Float = .08f,
    val textX: Float = .5f,
    val textY: Float = .8f,
    val layers: List<Layer> = emptyList(),
) {
    fun keys(p: KeyParam) = when (p) { KeyParam.EXPOSURE -> exposureKeys; KeyParam.CONTRAST -> contrastKeys; KeyParam.SATURATION -> saturationKeys }

    fun withKeys(p: KeyParam, list: List<Keyframe>) = list.sortedBy { it.timeMs }.let {
        when (p) { KeyParam.EXPOSURE -> copy(exposureKeys = it); KeyParam.CONTRAST -> copy(contrastKeys = it); KeyParam.SATURATION -> copy(saturationKeys = it) }
    }

    fun valueAt(p: KeyParam, t: Long) = interpolate(keys(p), t, when (p) {
        KeyParam.EXPOSURE -> exposure; KeyParam.CONTRAST -> contrast; KeyParam.SATURATION -> saturation
    })

    /** Ada perubahan yang hanya bisa diwujudkan dengan re-encode video. */
    val needsRender get() = exposure != 0f || contrast != 1f || saturation != 1f || filter != "none" || vignette ||
        crop != "none" || grade != "none" || lut.isNotEmpty() || overlay.isNotEmpty() || rotation != 0 ||
        exposureKeys.isNotEmpty() || track2.isNotEmpty() || text.isNotEmpty() || layers.any { !it.hidden } ||
        contrastKeys.isNotEmpty() || saturationKeys.isNotEmpty() || clips.isNotEmpty() || fx.any { it.on }

    /** Blend/Mask dipakai: overlay menutupi seluruh bingkai; selain itu video memakai sisipan pojok. */
    val overlayFullFrame get() = overlay.isNotEmpty() && (blend != "normal" || mask != "none")

    /** Ukuran crop tengah untuk rasio "l:t"; "none" = utuh. */
    fun cropSize(w: Int, h: Int): Pair<Int, Int> {
        val p = crop.split(":").mapNotNull { it.toIntOrNull() }
        if (p.size != 2 || p.any { it <= 0 }) return w to h
        return if (w.toLong() * p[1] > h.toLong() * p[0]) maxOf(1, h * p[0] / p[1]) to h else w to maxOf(1, w * p[1] / p[0])
    }

    /** Trim tidak pernah terbalik; rentang minimal 100 ms. */
    fun withIn(ms: Long, durationMs: Long): EditState {
        val end = if (outMs > 0) outMs else durationMs
        return copy(inMs = ms.coerceIn(0L, maxOf(0L, end - 100)))
    }

    fun withOut(ms: Long, durationMs: Long) =
        copy(outMs = ms.coerceIn(minOf(inMs + 100, durationMs), durationMs))

    /** Jalur tombol ekspor utama; editan tidak boleh hilang diam-diam. */
    fun exportPlan(timed: Boolean, hasVideo: Boolean, customProfile: Boolean) = when {
        !timed -> ExportPlan.PHOTO
        hasVideo && (needsRender || customProfile) -> ExportPlan.RENDER_VIDEO
        !hasVideo && track2.isNotEmpty() -> ExportPlan.MIX_AUDIO
        else -> ExportPlan.TRIM
    }

    fun exposureAt(t: Long) = interpolate(exposureKeys, t, exposure)

    /** Interpolasi keyframe; ease = smoothstep menuju keyframe berikutnya. */
    private fun interpolate(keys: List<Keyframe>, t: Long, fallback: Float): Float {
        val a = keys.lastOrNull { it.timeMs <= t }
        val b = keys.firstOrNull { it.timeMs > t }
        if (a == null) return b?.value ?: fallback
        if (b == null) return a.value
        var f = (t - a.timeMs).toFloat() / (b.timeMs - a.timeMs)
        if (a.ease) f = f * f * (3 - 2 * f)
        return a.value + (b.value - a.value) * f
    }

    /** Matriks warna 4x5 (format android.graphics.ColorMatrix). */
    fun matrix(t: Long = 0): FloatArray {
        val contrast = valueAt(KeyParam.CONTRAST, t)
        val s = if (filter == "mono") 0f else valueAt(KeyParam.SATURATION, t)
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
        if (filter == "sepia") {
            val tone = floatArrayOf(1.07f, .9f, .7f)
            val gray = FloatArray(4) { c -> (0..2).map { lum[it] * m[it * 5 + c] }.sum() }
            val shift = (0..2).map { lum[it] * m[it * 5 + 4] }.sum()
            for (row in 0..2) {
                for (col in 0..2) m[row * 5 + col] = tone[row] * gray[col]
                m[row * 5 + 4] = tone[row] * shift
            }
        }
        if (filter == "invert") for (row in 0..2) {
            for (col in 0..2) m[row * 5 + col] = -m[row * 5 + col]
            m[row * 5 + 4] = 255f - m[row * 5 + 4]
        }
        return m
    }
}

enum class ExportPlan { PHOTO, RENDER_VIDEO, MIX_AUDIO, TRIM }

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
    val canUndo get() = undo.isNotEmpty()
    val canRedo get() = redo.isNotEmpty()

    /**
     * Ekspor atomik: [write] mengisi berkas sementara di [cache], lalu [commit].
     * Gagal di tahap mana pun = tidak ada hasil, tidak ada entri indeks, berkas sementara dihapus.
     */
    fun export(cache: File, dir: File, name: String, mime: String, sink: AssetSink, write: (File) -> Unit): MediaAsset {
        val stage = File.createTempFile("editor-", ".tmp", cache)
        try {
            write(stage)
            return commit(stage, dir, name, mime, sink)
        } finally {
            stage.delete()
        }
    }

    fun reset(s: EditState = EditState()) { undo.clear(); redo.clear(); state = s }

    /** Muat proyek secara atomik: media gagal dibaca = state dan riwayat tidak berubah. */
    fun restore(next: EditState, load: () -> Boolean): Boolean {
        if (!load()) return false
        reset(next)
        return true
    }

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
