package com.vails.contract

/**
 * Kontrak Theme & Font Engine (Kotlin murni, TANPA dependensi Android) supaya kelak bisa dipindah
 * ke modul `shared-contract` tanpa perubahan. Warna disimpan sebagai Int ARGB.
 *
 * Implementasi (parser, registry, applier) ada di `com.vails.core.theme`.
 */

/** Warna dasar UI. Nama selaras dengan res/values/colors.xml (vails_*). */
data class ThemeColors(
    val background: Int,
    val surface: Int,
    val surfaceHigh: Int,
    val surfaceInput: Int,
    val outline: Int,
    val primary: Int,
    val accent: Int,
    val onPrimary: Int,
    val onBackground: Int,
    val muted: Int,
    val ok: Int,
    val warn: Int,
    val bad: Int,
    val ripple: Int,
)

/** Gradien linear. [angle] kelipatan 45 (0 = kiri→kanan, 90 = bawah→atas, 270 = atas→bawah). */
data class GradientSpec(val colors: List<Int>, val angle: Int = 0) {
    init {
        require(colors.isNotEmpty()) { "Gradien butuh minimal 1 warna" }
    }

    val isSolid: Boolean get() = colors.size == 1
}

/** Gradien bernama yang dipakai builder Drawable. */
data class ThemeGradients(
    /** Permukaan dalam kubah header (atas → bawah). */
    val dome: GradientSpec,
    /** Cincin luar kubah (diagonal). */
    val domeRing: GradientSpec,
    /** Tombol utama & ubin V-mark. */
    val primary: GradientSpec,
    /** Header tabel. Satu warna = solid; bila kosong dipakai [SurfaceTokens.tableHeaderBg]. */
    val tableHeader: GradientSpec,
    /** Latar panel drawer (atas → bawah). */
    val drawer: GradientSpec,
)

/** Token permukaan tabel/daftar + gambar kubah opsional. */
data class SurfaceTokens(
    val tableHeaderBg: Int,
    val tableRowEven: Int,
    val tableRowOdd: Int,
    val tableBorder: Int,
    /** Path RELATIF di dalam theme pack (png/webp/jpg), atau null. Tidak pernah path absolut. */
    val domeImage: String?,
)

/**
 * Rujukan font satu slot. [file] = path relatif TTF/OTF di dalam pack (opsional);
 * [systemFamily] = fallback family sistem (mis. "sans-serif-medium"), selalu terisi.
 */
data class FontRef(val file: String?, val systemFamily: String, val bold: Boolean = false, val italic: Boolean = false)

/** Empat slot font: signature (judul "Vails"), display (judul), body (teks), mono (kode/angka/hash). */
data class FontSlots(
    val signature: FontRef,
    val display: FontRef,
    val body: FontRef,
    val mono: FontRef,
)

/** Spesifikasi tema lengkap. [dark] dipakai untuk memilih gaya ikon status bar. */
data class VailsThemeSpec(
    val id: String,
    val name: String,
    val version: Int,
    val author: String,
    val dark: Boolean,
    val colors: ThemeColors,
    val gradients: ThemeGradients,
    val surfaces: SurfaceTokens,
    val fonts: FontSlots,
)

/** Nilai bawaan: #0D0E14 dark dome + aksen #7C8CFF & #38BDF8. Dipakai sebagai fallback mutlak. */
object VailsThemeDefaults {
    const val ID = "vails-midnight"

    val colors = ThemeColors(
        background = 0xFF080D12.toInt(),
        surface = 0xFF14232D.toInt(),
        surfaceHigh = 0xFF192B36.toInt(),
        surfaceInput = 0xFF192B36.toInt(),
        outline = 0xFF263C48.toInt(),
        primary = 0xFF5DE7D0.toInt(),
        accent = 0xFF66BDEB.toInt(),
        onPrimary = 0xFF080D12.toInt(),
        onBackground = 0xFFE5F2F4.toInt(),
        muted = 0xFF91A8B2.toInt(),
        ok = 0xFF45D98B.toInt(),
        warn = 0xFFFBBF24.toInt(),
        bad = 0xFFF87171.toInt(),
        ripple = 0x337C8CFF,
    )

    val gradients = ThemeGradients(
        dome = GradientSpec(listOf(0xFF2B3270.toInt(), 0xFF121428.toInt()), angle = 270),
        domeRing = GradientSpec(listOf(0xFF5DE7D0.toInt(), 0xFF66BDEB.toInt(), 0xFFA78BFA.toInt()), angle = 315),
        primary = GradientSpec(listOf(0xFF5DE7D0.toInt(), 0xFF66BDEB.toInt(), 0xFFA78BFA.toInt()), angle = 0),
        tableHeader = GradientSpec(listOf(0xFF2B3270.toInt(), 0xFF1F2550.toInt()), angle = 0),
        drawer = GradientSpec(listOf(0xFF171A2B.toInt(), 0xFF0F1019.toInt()), angle = 270),
    )

    val surfaces = SurfaceTokens(
        tableHeaderBg = 0xFF192B36.toInt(),
        tableRowEven = 0xFF14232D.toInt(),
        tableRowOdd = 0xFF111E27.toInt(),
        tableBorder = 0xFF263C48.toInt(),
        domeImage = null,
    )

    val fonts = FontSlots(
        signature = FontRef(null, "sans-serif-medium", bold = true),
        display = FontRef(null, "sans-serif-medium"),
        body = FontRef(null, "sans-serif"),
        mono = FontRef(null, "monospace"),
    )

    val spec = VailsThemeSpec(
        id = ID,
        name = "Vails Midnight",
        version = 1,
        author = "Vails",
        dark = true,
        colors = colors,
        gradients = gradients,
        surfaces = surfaces,
        fonts = fonts,
    )
}
