package com.vails.core.viewer.stage

import android.app.Activity
import android.graphics.Bitmap
import android.view.ViewGroup
import android.widget.FrameLayout
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.contract.ThemeColors
import com.vails.core.theme.ThemeApplier
import com.vails.core.viewer.PlayerController

/**
 * Keadaan stage (spesifikasi §6). Satu nilai utama dihitung oleh [resolve] dengan prioritas
 * ERROR > LOADING > COMPARING > ZOOMED > PLAYING > REDACTED > IDLE. Redaksi dan zoom sebenarnya ortogonal
 * terhadap yang lain; renderer yang butuh keduanya membaca [StageContext.redacted] / [StageInfo.zoomed].
 */
enum class StageState {
    IDLE, PLAYING, ZOOMED, COMPARING, REDACTED, ERROR, LOADING;

    companion object {
        fun resolve(loading: Boolean, error: Boolean, comparing: Boolean, zoomed: Boolean, playing: Boolean, redacted: Boolean): StageState = when {
            error -> ERROR
            loading -> LOADING
            comparing -> COMPARING
            zoomed -> ZOOMED
            playing -> PLAYING
            redacted -> REDACTED
            else -> IDLE
        }
    }
}

/** Aksi dock yang dijalankan host; renderer hanya menyebut aksinya, tidak menyentuh pemutar/sheet secara langsung. */
enum class StageAction {
    SPEED, FRAME_BACK, FRAME_FWD, LOOP, AB, CAPTURE, CAPTURE_NOTE, BOOKMARK, FIT, COMPARE, SNAPSHOT, NOTE, NOTES, TRANSCRIPT,
    COMPARE_MODE, COMPARE_SWAP, COMPARE_CLOSE, LOUPE, MINI,
}

/** Catatan yang di-pin untuk aset ini; tampil sebagai chip "edit cepat" di dock. */
data class PinnedNote(val id: String, val title: String, val timestampMs: Long?)

/** Satu chip pada baris alat dock. [id] stabil supaya host bisa memakai ulang view-nya antar-render. */
data class DockChip(
    val id: String,
    val iconRes: Int? = null,
    val label: String? = null,
    val selected: Boolean = false,
    val enabled: Boolean = true,
    val style: Style = Style.CHIP,
    val description: String? = null,
    val onLongClick: (() -> Unit)? = null,
    val onClick: () -> Unit,
) {
    enum class Style { CHIP, RING }
}

/**
 * Isi dock untuk satu tipe media. [chips] kosong = baris alat disembunyikan (mode ringkas).
 * Bendera lain menentukan baris mana yang tampil; tombol transport tetap milik host.
 */
data class DockSpec(
    val expandable: Boolean,
    val chips: List<DockChip>,
    val showSeek: Boolean = true,
    val showTransport: Boolean = true,
    val showWaveform: Boolean = false,
    val showFilmstrip: Boolean = false,
)

/** Potret keadaan host yang dibutuhkan renderer untuk menyusun dock (dihitung host tiap kali diminta). */
data class StageInfo(
    val positionMs: Long,
    val speedLabel: String,
    val loopLabel: String,
    val abLabel: String,
    val abActive: Boolean,
    val zoomed: Boolean,
    val comparing: Boolean,
    val compareModeLabel: String,
    val hasTranscript: Boolean,
    val pinned: List<PinnedNote>,
)

/** Jembatan sempit dari renderer ke host: renderer tidak mengenal ViewerHost, sheet, atau modul lain. */
interface StageContext {
    val activity: Activity
    val mediaHolder: FrameLayout
    val player: PlayerController
    /** Posisi awal permintaan buka (ms). */
    val startMs: Int
    val redacted: Boolean
    val generation: Int
    fun isAlive(gen: Int): Boolean
    fun theme(): ThemeApplier
    fun runBackground(block: () -> Unit)
    fun runOnUi(block: () -> Unit)
    fun showState(message: String, error: Boolean)
    fun hideState()
    fun info(): StageInfo
    fun noteMarkersMs(): List<Long>
    fun perform(action: StageAction)
    fun openPinned(p: PinnedNote)
    /** Mulai pemutaran: terapkan klip non-destruktif, segarkan label A-B, lalu play. */
    fun startPlayback()
    fun onWaveformPeaks(peaks: FloatArray?)
    fun amplitudeAt(positionMs: Long): Float
    fun onPhotoReady(radarSample: Bitmap)
    fun setKeepScreenOn(on: Boolean)
}

/**
 * Kontrak renderer stage (§8.2). Tiga implementasi: [VideoStage], [PhotoStage], [AudioStage].
 * Metode setelah [onStateChanged] adalah tambahan berstandar no-op agar host tidak perlu mengenal tipe konkret.
 */
interface StageRenderer {
    val kind: AssetKind
    /** Zoom maksimum stage; 1 = zoom dimatikan. */
    val maxZoom: Float
    fun attach(host: ViewGroup, asset: MediaAsset)
    fun detach()
    /** Aksen mikro per tipe (§2.3); override pengguna diterapkan host. */
    fun accent(colors: ThemeColors): Int
    fun buildDock(expanded: Boolean): DockSpec
    /** Penanda di scrubber, ms: catatan + hook. */
    fun scrubberMarkers(): List<Long>
    fun onStateChanged(state: StageState)

    fun onPrepared(durationMs: Int, videoWidth: Int, videoHeight: Int) {}
    fun onProgress(positionMs: Long) {}
    fun onPlayingChanged(playing: Boolean) {}
    fun onThemeChanged(theme: ThemeApplier, accent: Int) {}
    fun onRedactChanged() {}
    fun onLayoutChanged() {}
    /** Gambar frame saat ini untuk Capture; null bila tipe ini tidak punya frame sendiri. */
    fun captureFrame(maxEdge: Float): Bitmap? = null
}
