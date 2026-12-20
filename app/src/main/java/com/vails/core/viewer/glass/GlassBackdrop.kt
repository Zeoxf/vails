package com.vails.core.viewer.glass

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import com.vails.core.ui.Ui
import kotlin.math.max

/**
 * Blur latar sungguhan untuk panel kaca (spesifikasi §2.2, API ≥ 31).
 *
 * `RenderEffect` pada sebuah view hanya mengaburkan view itu sendiri, bukan konten di belakangnya. Jadi tiap panel
 * (pill atas, dock bawah) mendapat sebuah ImageView di belakangnya yang berisi *salinan kecil* area stage di balik panel
 * (diambil 1/4 ukuran), lalu salinan itu yang dikaburkan (24dp) dan di-clip ke sudut membulat panel.
 *
 *  - Salinan hanya diambil saat stage diam: video diputar = nonaktif (§9 performa), gestur zoom/geser = disembunyikan lalu
 *    diambil ulang setelah tenang ([SETTLE_MS]).
 *  - Frame video (TextureView tidak tergambar di kanvas perangkat lunak) ditimpakan dari [frame] bila video sedang jeda.
 *  - Bila API < 31, dimatikan pengguna, atau pengambilan gagal: panel tetap terbaca (hanya fill kaca; alfa dinaikkan GlassStyle).
 */
class GlassBackdrop(
    private val act: Activity,
    private val root: FrameLayout,
    private val stage: View,
    private val content: ViewGroup,
    private val frame: () -> Bitmap?,
) {
    private val handler = Handler(Looper.getMainLooper())
    private val pill = ImageView(act)
    private val dock = ImageView(act)
    private var pillSrc: View? = null
    private var dockSrc: View? = null
    private var pillInset = 0
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Dipasang host: true bila saat ini boleh mengaburkan (pengguna ON, bukan video diputar, tidak memuat/error). */
    var isActive: () -> Boolean = { false }

    val views: List<ImageView> get() = listOf(pill, dock)

    private val refreshRun = Runnable { refreshNow() }

    init {
        for (v in views) {
            v.scaleType = ImageView.ScaleType.FIT_XY
            v.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            v.isClickable = false
            v.visibility = View.GONE
        }
    }

    /** Pasang ke [root] tepat di belakang panel: pill (dengan inset vertikal kaca terlihat) dan dock. */
    fun attach(pillPanel: View, pillVerticalInsetDp: Int, dockPanel: View) {
        pillSrc = pillPanel
        dockSrc = dockPanel
        pillInset = Ui.dp(act, pillVerticalInsetDp)
        val at = max(0, root.indexOfChild(pillPanel))
        for (v in views) {
            val lp = FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.START)
            root.addView(v, at, lp)
        }
    }

    /** Minta salinan baru (ditunda agar beruntun cukup sekali). Nonaktif = hapus seketika. */
    fun request(delayMs: Long = REFRESH_MS) {
        handler.removeCallbacks(refreshRun)
        if (!supported() || !isActive()) { clear(); return }
        handler.postDelayed(refreshRun, delayMs)
    }

    /** Stage sedang bergerak (zoom/geser): sembunyikan salinan lama, ambil lagi setelah tenang. */
    fun onStageMoved() {
        if (!supported()) return
        clear()
        request(SETTLE_MS)
    }

    fun release() {
        handler.removeCallbacksAndMessages(null)
        for (v in views) v.setImageDrawable(null)
    }

    private fun supported() = Build.VERSION.SDK_INT >= 31

    private fun clear() {
        for (v in views) { v.setImageDrawable(null); v.visibility = View.GONE }
    }

    private fun refreshNow() {
        if (!supported() || !isActive()) { clear(); return }
        try {
            fill(pill, pillSrc, pillInset, Ui.dp(act, 20))
            fill(dock, dockSrc, 0, Ui.dp(act, 28))
        } catch (e: Throwable) {
            clear()   // OOM / kanvas gagal: panel tetap terbaca tanpa blur
        }
    }

    private fun fill(iv: ImageView, src: View?, insetV: Int, radiusPx: Int) {
        if (src == null || src.width == 0 || src.height == 0 || src.visibility != View.VISIBLE) {
            iv.setImageDrawable(null); iv.visibility = View.GONE; return
        }
        val r = Rect(0, 0, src.width, src.height)
        root.offsetDescendantRectToMyCoords(src, r)
        r.top += insetV
        r.bottom -= insetV
        if (r.width() <= 0 || r.height() <= 0) { iv.setImageDrawable(null); iv.visibility = View.GONE; return }

        val bw = max(1, r.width() / K)
        val bh = max(1, r.height() / K)
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.scale(bw / r.width().toFloat(), bh / r.height().toFloat())
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        stage.draw(c)
        drawVideoFrame(c)

        val lp = (iv.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(1, 1, Gravity.TOP or Gravity.START)
        if (lp.width != r.width() || lp.height != r.height()) { lp.width = r.width(); lp.height = r.height(); iv.layoutParams = lp }
        iv.translationX = r.left.toFloat()
        iv.translationY = r.top.toFloat()
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx.toFloat())
            }
        }
        iv.clipToOutline = true
        val sigma = Ui.dp(act, 24).toFloat()
        iv.setRenderEffect(RenderEffect.createBlurEffect(sigma, sigma, Shader.TileMode.CLAMP))
        iv.setImageBitmap(bmp)
        iv.visibility = View.VISIBLE
    }

    /** TextureView tidak tergambar di kanvas perangkat lunak: timpakan frame jeda dengan transformasi zoom/geser. */
    private fun drawVideoFrame(c: Canvas) {
        var tv: TextureView? = null
        for (i in 0 until content.childCount) (content.getChildAt(i) as? TextureView)?.let { tv = it }
        val t = tv ?: return
        val f = frame() ?: return
        c.save()
        c.concat(content.matrix)
        c.drawBitmap(f, null, RectF(t.left.toFloat(), t.top.toFloat(), t.right.toFloat(), t.bottom.toFloat()), paint)
        c.restore()
    }

    companion object {
        private const val K = 4                 // salinan 1/4 ukuran
        private const val REFRESH_MS = 150L
        private const val SETTLE_MS = 220L
    }
}
