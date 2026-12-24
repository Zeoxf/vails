package com.vails.core.theme

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import com.vails.contract.GradientSpec
import com.vails.contract.VailsThemeSpec
import java.io.File

/**
 * Menerapkan satu [VailsThemeSpec] (immutable; tiap pergantian tema = instans baru):
 *  - cache Typeface (kustom TTF/OTF + fallback sistem),
 *  - builder Drawable/Gradient: kubah header, card, input, tombol, chip, drawer, tabel (header gradien, zebra, border),
 *  - [apply]: menerapkan tema ke pohon View lewat tag `vt:*` (lihat docs/THEME_SPEC.md bagian "Tag view").
 */
class ThemeApplier(context: Context, val spec: VailsThemeSpec, val packDir: File?) {

    enum class Slot { SIGNATURE, DISPLAY, BODY, MONO }

    private val ctx: Context = context.applicationContext
    private val density = ctx.resources.displayMetrics.density
    private val fontCache = TypefaceCache(packDir)

    val colors get() = spec.colors
    val surfaces get() = spec.surfaces

    fun dp(v: Float): Float = v * density
    fun dpi(v: Int): Int = (v * density).toInt()

    // ------------------------------------------------------------------ font

    private fun loaded(slot: Slot) = fontCache.load(
        when (slot) {
            Slot.SIGNATURE -> spec.fonts.signature
            Slot.DISPLAY -> spec.fonts.display
            Slot.BODY -> spec.fonts.body
            Slot.MONO -> spec.fonts.mono
        }
    )

    fun typeface(slot: Slot): Typeface = loaded(slot).typeface

    /** true bila slot memakai berkas font dari pack (bukan fallback sistem). */
    fun isCustomFont(slot: Slot): Boolean = loaded(slot).custom

    // ------------------------------------------------------------------ gradien / drawable dasar

    private fun orientationOf(angle: Int): GradientDrawable.Orientation = when (angle) {
        0 -> GradientDrawable.Orientation.LEFT_RIGHT
        45 -> GradientDrawable.Orientation.BL_TR
        90 -> GradientDrawable.Orientation.BOTTOM_TOP
        135 -> GradientDrawable.Orientation.BR_TL
        180 -> GradientDrawable.Orientation.RIGHT_LEFT
        225 -> GradientDrawable.Orientation.TR_BL
        270 -> GradientDrawable.Orientation.TOP_BOTTOM
        else -> GradientDrawable.Orientation.TL_BR
    }

    /** Drawable gradien (1 warna = solid). [radii] = 8 float (tl,tr,br,bl) bila sudut tidak seragam. */
    fun gradient(g: GradientSpec, radiusPx: Float = 0f, radii: FloatArray? = null): GradientDrawable {
        val d = if (g.colors.size == 1) {
            GradientDrawable().apply { setColor(g.colors[0]) }
        } else {
            GradientDrawable(orientationOf(g.angle), g.colors.toIntArray())
        }
        d.shape = GradientDrawable.RECTANGLE
        if (radii != null) d.cornerRadii = radii else d.cornerRadius = radiusPx
        return d
    }

    private fun box(fill: Int, radiusPx: Float, strokeColor: Int? = null, strokePx: Int = 0, radii: FloatArray? = null) =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fill)
            if (radii != null) cornerRadii = radii else cornerRadius = radiusPx
            if (strokeColor != null && strokePx > 0) setStroke(strokePx, strokeColor)
        }

    private fun ripple(color: Int, content: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(color), content, null)

    private fun withAlpha(c: Int, a: Int) = (a shl 24) or (c and 0x00FFFFFF)
    private fun mix(a: Int, b: Int, t: Float) = ThemeMdParser.blend(a, b, t)

    // ------------------------------------------------------------------ builder komponen

    private val bitmap: Bitmap? by lazy {
        val rel = spec.surfaces.domeImage
        val dir = packDir
        if (rel == null || dir == null) null
        else loadBitmap(ThemePaths.resolveAsset(dir, rel, ThemePaths.IMAGE_EXT, ThemePaths.MAX_IMAGE_BYTES))
    }

    private fun loadBitmap(f: File?): Bitmap? {
        if (f == null) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > MAX_BITMAP_EDGE || bounds.outHeight / sample > MAX_BITMAP_EDGE) sample *= 2
            BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: Exception) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }
    }

    /** Kubah header (ImageView 320×160dp, fitXY). */
    fun domeDrawable(): Drawable = DomeDrawable(
        ring = spec.gradients.domeRing,
        surface = spec.gradients.dome,
        highlightColor = withAlpha(colors.onBackground, 0x26),
        image = bitmap,
    )

    fun card(radiusDp: Float = 22f): Drawable =
        box(colors.surface, dp(radiusDp), colors.outline, dpi(1))

    fun input(): Drawable = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_focused),
            box(colors.surfaceInput, dp(16f), colors.primary, dpi(2)),
        )
        addState(intArrayOf(), box(colors.surfaceInput, dp(16f), colors.outline, dpi(1)))
    }

    fun buttonPrimary(): Drawable = ripple(0x44FFFFFF, gradient(spec.gradients.primary, dp(18f)))

    fun buttonGhost(): Drawable =
        ripple(colors.ripple, box(colors.surfaceHigh, dp(16f), colors.outline, dpi(1)))

    fun iconButton(): Drawable = ripple(
        colors.ripple,
        GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(withAlpha(this@ThemeApplier.colors.surface, 0xCC))
            setStroke(dpi(1), this@ThemeApplier.colors.outline)
        },
    )

    fun pillAction(): Drawable = ripple(
        withAlpha(colors.accent, 0x44),
        box(withAlpha(colors.accent, 0x22), dp(14f), withAlpha(colors.accent, 0x66), dpi(1)),
    )

    /** Ubin ikon "V": gradasi terang → primer → sedikit lebih biru. */
    fun vmarkTile(): Drawable = gradient(
        GradientSpec(
            listOf(mix(colors.primary, Color.WHITE, 0.25f), colors.primary, mix(colors.primary, 0xFF4040FF.toInt(), 0.5f)),
            angle = 315,
        ),
        dp(14f),
    )

    fun drawerPanel(left: Boolean): Drawable {
        val r = dp(28f)
        val radii = if (left) floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f) else floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        return gradient(spec.gradients.drawer, radii = radii).apply { setStroke(dpi(1), this@ThemeApplier.colors.outline) }
    }

    /** Baris drawer: state activated = modul aktif. */
    fun drawerItem(): Drawable {
        val states = StateListDrawable().apply {
            addState(
                intArrayOf(android.R.attr.state_activated),
                box(mix(colors.surfaceHigh, colors.primary, 0.22f), dp(16f), withAlpha(colors.primary, 0x66), dpi(1)),
            )
            addState(intArrayOf(), box(Color.TRANSPARENT, dp(16f)))
        }
        return ripple(colors.ripple, states)
    }

    fun divider(): Drawable = ColorDrawable(colors.outline)

    fun chip(): Drawable = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_selected),
            box(mix(colors.surface, colors.primary, 0.22f), dp(20f), colors.primary, dpi(2)),
        )
        addState(intArrayOf(), box(colors.surface, dp(20f), colors.outline, dpi(1)))
    }

    /** Kartu pilihan (alat, filter, efek): sudut 16dp, terpilih berbingkai primary. */
    fun tile(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected),
            box(mix(colors.surface, colors.primary, 0.18f), dp(16f), colors.primary, dpi(2)))
        addState(intArrayOf(), box(mix(colors.surface, colors.onBackground, 0.05f), dp(16f), colors.outline, dpi(1)))
    }

    /** Navigasi mode/section: hanya pilihan aktif yang berlatar. */
    fun navItem(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), box(mix(colors.surface, colors.primary, 0.28f), dp(16f)))
        addState(intArrayOf(), box(0, dp(16f)))
    }

    // ------------------------------------------------------------------ gaya timbul (editor)

    /** Muka + alas gelap setebal 3dp. [sunk] = ditekan: muka turun menutup alas. */
    private fun lifted(face: GradientDrawable, radiusPx: Float, sunk: Boolean = false): Drawable {
        val base = box(mix(colors.background, Color.BLACK, if (spec.dark) 0.55f else 0.18f), radiusPx)
        return LayerDrawable(arrayOf<Drawable>(base, face)).apply {
            setLayerInset(0, 0, dpi(if (sunk) 2 else 0), 0, 0)
            setLayerInset(1, 0, dpi(if (sunk) 2 else 0), 0, dpi(if (sunk) 1 else 3))
        }
    }

    private fun face(top: Int, bottom: Int, radiusPx: Float, edge: Int) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
            cornerRadius = radiusPx
            setStroke(dpi(1), edge)
        }

    private fun glossFace(radiusPx: Float) = gradient(spec.gradients.primary, radiusPx).apply {
        setStroke(dpi(1), withAlpha(Color.WHITE, 0x66))
    }

    private fun softFace(radiusPx: Float) = face(
        mix(colors.surfaceHigh, colors.onBackground, 0.08f), colors.surface, radiusPx,
        mix(colors.outline, colors.onBackground, 0.12f),
    )

    /** Kartu timbul. */
    fun raised(radiusDp: Float = 18f): Drawable =
        lifted(face(mix(colors.surface, colors.onBackground, 0.06f), colors.surface, dp(radiusDp), colors.outline), dp(radiusDp))

    /** Bilah utama: bingkai bergradasi seperti cincin kubah header. */
    fun hero(radiusDp: Float = 20f): Drawable {
        val ring = gradient(spec.gradients.domeRing, dp(radiusDp))
        val inner = face(mix(colors.surface, colors.onBackground, 0.07f), colors.surface, dp(radiusDp - 2), colors.outline)
        return LayerDrawable(arrayOf<Drawable>(ring, inner)).apply { setLayerInset(1, dpi(1), dpi(2), dpi(1), dpi(1)) }
    }

    /** Cekungan untuk pemilih bersegmen. */
    fun well(): Drawable = face(
        mix(colors.background, Color.BLACK, if (spec.dark) 0.3f else 0.08f), colors.background, dp(18f), colors.outline,
    )

    /** Tombol timbul: terpilih berisi gradasi utama, ditekan turun. */
    fun key(): Drawable = StateListDrawable().apply {
        val r = dp(16f)
        addState(intArrayOf(android.R.attr.state_pressed, android.R.attr.state_selected), lifted(glossFace(r), r, true))
        addState(intArrayOf(android.R.attr.state_pressed), lifted(softFace(r), r, true))
        addState(intArrayOf(android.R.attr.state_selected), lifted(glossFace(r), r))
        addState(intArrayOf(), lifted(softFace(r), r))
    }

    fun segment(): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_selected), lifted(glossFace(dp(15f)), dp(15f)))
        addState(intArrayOf(), box(Color.TRANSPARENT, dp(15f)))
    }

    fun keyTextColors(idle: Int = colors.onBackground): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
        intArrayOf(colors.onPrimary, idle),
    )

    fun chipTextColors(): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()),
        intArrayOf(colors.onBackground, colors.muted),
    )

    // ------------------------------------------------------------------ tabel / daftar

    private val tableRadius get() = dp(16f)
    private val tableInnerRadius get() = dp(15f)

    /** Pembungkus tabel (border + sudut bulat). Beri padding 1dp pada view-nya agar baris tidak menimpa border. */
    fun tableContainer(): Drawable =
        box(surfaces.tableRowEven, tableRadius, surfaces.tableBorder, dpi(1))

    /** Header tabel: gradien [ThemeGradients.tableHeader], sudut atas membulat. */
    fun tableHeader(): Drawable {
        val r = tableInnerRadius
        return gradient(spec.gradients.tableHeader, radii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f))
    }

    /** Baris zebra: indeks genap = tableRowEven, ganjil = tableRowOdd; baris terakhir bersudut bawah bulat. */
    fun tableRow(index: Int, last: Boolean): Drawable {
        val fill = if (index % 2 == 0) surfaces.tableRowEven else surfaces.tableRowOdd
        val r = tableInnerRadius
        val radii = if (last) floatArrayOf(0f, 0f, 0f, 0f, r, r, r, r) else floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        return ripple(colors.ripple, box(fill, 0f, radii = radii))
    }

    /** Garis pemisah tipis antar baris tabel (warna = tableBorder, transparan sebagian). */
    fun tableSeparatorColor(): Int = withAlpha(surfaces.tableBorder, 0x88)

    // ------------------------------------------------------------------ window

    @Suppress("DEPRECATION")
    fun applyWindow(activity: Activity) {
        val w = activity.window
        w.setBackgroundDrawable(ColorDrawable(colors.background))
        w.statusBarColor = colors.background
        w.navigationBarColor = colors.background
        var flags = w.decorView.systemUiVisibility
        flags = if (spec.dark) {
            flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and LIGHT_NAV_FLAG.inv()
        } else {
            flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or LIGHT_NAV_FLAG
        }
        w.decorView.systemUiVisibility = flags
    }

    // ------------------------------------------------------------------ apply ke pohon view

    /** Terapkan tema ke [root] dan semua turunannya (aman dipanggil berulang). */
    fun apply(root: View) {
        walk(root)
    }

    private fun walk(v: View) {
        applyTo(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
    }

    private fun applyTo(v: View) {
        val tokens = (v.tag as? String)?.split(' ')?.filter { it.startsWith(TAG_PREFIX) }.orEmpty()
        var fontSet = false
        for (t in tokens) {
            if (t.startsWith("vt:font.")) fontSet = true
            applyToken(v, t.removePrefix(TAG_PREFIX))
        }
        if (v is TextView) {
            // Default: semua teks tanpa tag font memakai slot body.
            if (!fontSet) setFont(v, Slot.BODY)
            // Layar lama tanpa tag sama sekali (Viewer/Import): warna teks mengikuti tema, kecuali Button.
            if (v.tag == null && v !is Button) {
                v.setTextColor(colors.onBackground)
                v.setHintTextColor(colors.muted)
            }
        }
    }

    private fun applyToken(v: View, token: String) {
        when (token) {
            "window" -> v.setBackgroundColor(colors.background)
            "card" -> v.background = card()
            "input" -> {
                v.background = input()
                (v as? TextView)?.apply { setTextColor(colors.onBackground); setHintTextColor(colors.muted) }
            }
            "btn.primary" -> {
                v.background = buttonPrimary()
                (v as? TextView)?.setTextColor(colors.onPrimary)
            }
            "btn.ghost" -> v.background = buttonGhost()
            "iconbtn" -> v.background = iconButton()
            "chip" -> {
                v.background = chip()
                (v as? TextView)?.setTextColor(chipTextColors())
            }
            "tile", "nav" -> {
                v.background = if (token == "tile") tile() else navItem()
                (v as? TextView)?.setTextColor(chipTextColors())
            }
            "panel" -> v.background = card(16f)
            "raised" -> v.background = raised()
            "hero" -> v.background = hero()
            "well" -> v.background = well()
            "key", "seg" -> {
                v.background = if (token == "key") key() else segment()
                (v as? TextView)?.setTextColor(keyTextColors(if (token == "key") colors.onBackground else colors.muted))
            }
            "seek" -> (v as? android.widget.SeekBar)?.let {
                it.progressTintList = ColorStateList.valueOf(colors.primary)
                it.thumbTintList = ColorStateList.valueOf(colors.accent)
            }
            "pill" -> {
                v.background = pillAction()
                (v as? TextView)?.setTextColor(colors.accent)
            }
            "vtile" -> v.background = vmarkTile()
            "drawer.left" -> v.background = drawerPanel(left = true)
            "drawer.right" -> v.background = drawerPanel(left = false)
            "drawer.item" -> v.background = drawerItem()
            "divider" -> v.background = divider()
            "table" -> v.background = tableContainer()
            "table.header" -> v.background = tableHeader()
            "text" -> (v as? TextView)?.setTextColor(colors.onBackground)
            "text.muted" -> (v as? TextView)?.setTextColor(colors.muted)
            "text.accent" -> (v as? TextView)?.setTextColor(colors.accent)
            "text.primary" -> (v as? TextView)?.setTextColor(colors.primary)
            "text.onprimary" -> (v as? TextView)?.setTextColor(colors.onPrimary)
            "tint" -> tint(v, colors.onBackground)
            "tint.muted" -> tint(v, colors.muted)
            "tint.primary" -> tint(v, colors.primary)
            "tint.accent" -> tint(v, colors.accent)
            "drawtint.accent" -> (v as? TextView)?.compoundDrawableTintList = ColorStateList.valueOf(colors.accent)
            "font.signature" -> (v as? TextView)?.let { setFont(it, Slot.SIGNATURE) }
            "font.display" -> (v as? TextView)?.let { setFont(it, Slot.DISPLAY) }
            "font.body" -> (v as? TextView)?.let { setFont(it, Slot.BODY) }
            "font.mono" -> (v as? TextView)?.let { setFont(it, Slot.MONO) }
            else -> Unit // token tidak dikenal diabaikan (maju-kompatibel)
        }
    }

    private fun tint(v: View, color: Int) {
        (v as? ImageView)?.imageTintList = ColorStateList.valueOf(color)
    }

    private fun setFont(tv: TextView, slot: Slot) {
        val style = tv.typeface?.style ?: Typeface.NORMAL
        tv.setTypeface(typeface(slot), style)
    }

    companion object {
        const val TAG_PREFIX = "vt:"
        private const val MAX_BITMAP_EDGE = 1280
        private const val LIGHT_NAV_FLAG = 0x00000010 // View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR (API 26)
    }
}
