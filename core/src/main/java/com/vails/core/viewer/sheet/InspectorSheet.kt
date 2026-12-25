package com.vails.core.viewer.sheet

import android.app.Activity
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.vails.core.theme.ThemeApplier
import com.vails.core.ui.Ui
import com.vails.core.viewer.glass.GlassStyle
import kotlin.math.abs

/**
 * Inspector sheet (Floating Glass Stage §5.2): wadah kaca untuk isi File Inspector.
 * Potret: bottom sheet dengan sudut atas 28dp, dua titik berhenti (setengah 60% · penuh 92%), snap 260ms decelerate.
 * Lebar ≥ 600dp: side sheet 360dp di sisi akhir. Hanya wadah; isi dibangun oleh [com.vails.core.viewer.FileInspector].
 */
class InspectorSheet(private val act: Activity, private val host: Host) {

    interface Host {
        fun onSheetChanged(open: Boolean)
    }

    private enum class Stop { CLOSED, HALF, FULL }

    val view: LinearLayout = LinearLayout(act)
    private val grabberRow = FrameLayout(act)
    private val grabber = View(act)
    private val body = FrameLayout(act)
    private val scroll = ScrollView(act)

    private var t: ThemeApplier? = null
    private var stop = Stop.CLOSED
    private var side = false
    private var onClosed: (() -> Unit)? = null
    private var insetL = 0; private var insetT = 0; private var insetR = 0; private var insetB = 0

    val isOpen: Boolean get() = stop != Stop.CLOSED

    private fun dp(v: Int) = Ui.dp(act, v)

    init {
        view.orientation = LinearLayout.VERTICAL
        view.visibility = View.GONE
        view.elevation = dp(16).toFloat()
        view.isClickable = true   // jangan teruskan sentuhan ke stage

        grabberRow.addView(grabber, FrameLayout.LayoutParams(dp(32), dp(4), Gravity.CENTER))
        grabberRow.contentDescription = "Geser untuk mengubah tinggi inspector"
        grabberRow.setOnTouchListener(dragListener())
        view.addView(grabberRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)))

        scroll.addView(body, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        view.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // ---------------------------------------------------------------- public

    fun applyTheme(theme: ThemeApplier) {
        t = theme
        view.background = if (side) GlassStyle.card(theme) else GlassStyle.sheet(theme)
        grabber.background = android.graphics.drawable.GradientDrawable().apply {
            setColor(theme.colors.muted)
            cornerRadius = dp(2).toFloat()
        }
    }

    fun setInsets(l: Int, tp: Int, r: Int, b: Int) { insetL = l; insetT = tp; insetR = r; insetB = b; if (isOpen) layout(false) }

    /** Tampilkan [content]; [closed] dipanggil sekali saat sheet ditutup (untuk melepas pekerjaan latar). */
    fun show(content: View, closed: () -> Unit) {
        onClosed?.invoke()
        onClosed = closed
        body.removeAllViews()
        body.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.scrollTo(0, 0)
        if (stop == Stop.CLOSED) {
            stop = Stop.HALF
            view.visibility = View.VISIBLE
            layout(true)
            host.onSheetChanged(true)
        }
    }

    fun close() {
        if (stop == Stop.CLOSED) return
        stop = Stop.CLOSED
        animateTo(closedY()) { if (stop == Stop.CLOSED) { view.visibility = View.GONE; body.removeAllViews() } }
        onClosed?.invoke()
        onClosed = null
        host.onSheetChanged(false)
    }

    /** Dipanggil saat rotasi / ukuran berubah. */
    fun relayout() { if (isOpen) layout(false) }

    // ---------------------------------------------------------------- layout & drag

    private fun parentW() = (view.parent as? View)?.width ?: act.resources.displayMetrics.widthPixels
    private fun parentH() = (view.parent as? View)?.height ?: act.resources.displayMetrics.heightPixels
    private fun fullH() = (parentH() * 0.92f).toInt()
    private fun visibleFor(s: Stop): Int = when (s) {
        Stop.CLOSED -> 0
        Stop.HALF -> (parentH() * 0.6f).toInt()
        Stop.FULL -> fullH()
    }
    private fun closedY() = if (side) (dp(360) + insetR + dp(12)).toFloat() else fullH().toFloat()
    private fun openY(s: Stop) = if (side) 0f else (fullH() - visibleFor(s)).toFloat()

    private fun layout(animate: Boolean) {
        side = parentW() >= dp(600)
        val lp = (view.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(0, 0)
        if (side) {
            lp.width = dp(360); lp.height = ViewGroup.LayoutParams.MATCH_PARENT; lp.gravity = Gravity.END or Gravity.TOP
            lp.topMargin = insetT + dp(12); lp.bottomMargin = insetB + dp(12); lp.rightMargin = insetR + dp(12); lp.leftMargin = 0
            view.setPadding(0, 0, 0, 0)
        } else {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT; lp.height = fullH(); lp.gravity = Gravity.BOTTOM
            lp.topMargin = 0; lp.bottomMargin = 0; lp.leftMargin = 0; lp.rightMargin = 0
            view.setPadding(0, 0, 0, insetB)
        }
        view.layoutParams = lp
        t?.let { view.background = if (side) GlassStyle.card(it) else GlassStyle.sheet(it) }
        grabberRow.visibility = if (side) View.GONE else View.VISIBLE
        val target = openY(if (stop == Stop.CLOSED) Stop.HALF else stop)
        if (animate) {
            if (side) { view.translationX = closedY(); view.translationY = 0f } else { view.translationY = closedY(); view.translationX = 0f }
        }
        if (side) animateX(0f) else animateTo(target)
        if (side) view.translationY = 0f else view.translationX = 0f
    }

    private fun duration(): Long {
        val s = try { Settings.Global.getFloat(act.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) } catch (e: Exception) { 1f }
        return if (s <= 0f) 0L else 260L
    }

    private fun animateTo(y: Float, end: (() -> Unit)? = null) {
        if (side) { animateX(if (stop == Stop.CLOSED) closedY() else 0f, end); return }
        view.animate().cancel()
        val d = duration()
        if (d == 0L) { view.translationY = y; end?.invoke(); return }
        view.animate().translationY(y).setDuration(d).setInterpolator(DecelerateInterpolator()).withEndAction { end?.invoke() }.start()
    }

    private fun animateX(x: Float, end: (() -> Unit)? = null) {
        view.animate().cancel()
        val d = duration()
        if (d == 0L) { view.translationX = x; end?.invoke(); return }
        view.animate().translationX(x).setDuration(d).setInterpolator(DecelerateInterpolator()).withEndAction { end?.invoke() }.start()
    }

    /** Seret gagang: ikuti jari; lepas = snap ke setengah/penuh; turun jauh di bawah setengah = tutup. */
    private fun dragListener(): View.OnTouchListener {
        var startRaw = 0f
        var startY = 0f
        var moved = false
        return View.OnTouchListener { _, e ->
            if (side) return@OnTouchListener false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startRaw = e.rawY; startY = view.translationY; moved = false; view.animate().cancel() }
                MotionEvent.ACTION_MOVE -> {
                    val dy = e.rawY - startRaw
                    if (abs(dy) > dp(6)) moved = true
                    view.translationY = (startY + dy).coerceIn(openY(Stop.FULL), closedY())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!moved) {   // ketuk gagang = HALF ↔ FULL
                        stop = if (stop == Stop.HALF) Stop.FULL else Stop.HALF
                        animateTo(openY(stop))
                    } else {
                        val y = view.translationY
                        if (y > openY(Stop.HALF) + dp(64)) close() else {
                            stop = listOf(Stop.HALF, Stop.FULL).minByOrNull { abs(openY(it) - y) } ?: Stop.HALF
                            animateTo(openY(stop))
                        }
                    }
                }
            }
            true
        }
    }
}
