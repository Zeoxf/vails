package com.vails.core.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * Drawer dua sisi (partial) tanpa dependensi AndroidX DrawerLayout.
 *
 * Anak WAJIB tepat tiga, berurutan: [0] konten, [1] panel kiri, [2] panel kanan.
 *  - Swipe ke kanan dari tepi kiri  -> panel kiri terbuka.
 *  - Swipe ke kiri dari tepi kanan  -> panel kanan terbuka.
 *  - Hanya satu panel terlihat pada satu waktu; ketuk scrim atau swipe balik untuk menutup.
 *
 * Lebar panel = min(300dp, 86% lebar layar). Panel tertutup berstatus INVISIBLE
 * (tidak menerima sentuhan/fokus/TalkBack).
 */
class DualEdgeDrawerLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : FrameLayout(context, attrs) {

    enum class Side { LEFT, RIGHT }

    interface Listener {
        /** [progress] 0f (tertutup) .. 1f (terbuka penuh). */
        fun onSlide(side: Side, progress: Float) {}

        /** Dipanggil saat gerakan selesai. [openSide] null = semua tertutup. */
        fun onStateChanged(openSide: Side?) {}
    }

    var listener: Listener? = null

    /** Sisi yang terbuka (atau sedang menuju terbuka). null = tertutup. */
    var openSide: Side? = null
        private set

    val isOpen: Boolean get() = openSide != null

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val edgePx = (EDGE_DP * density).toInt()
    private val flingPxPerSec = FLING_DP_PER_SEC * density
    private val scrimPaint = Paint().apply { color = Color.BLACK }

    private lateinit var content: View
    private lateinit var leftPanel: View
    private lateinit var rightPanel: View

    // Sisi yang sedang terlihat + progresnya.
    private var side: Side? = null
    private var progress = 0f
    private var animator: ValueAnimator? = null

    // Status gestur.
    private var downX = 0f
    private var downY = 0f
    private var downProgress = 0f
    private var edgeCandidate: Side? = null
    private var dragSide: Side? = null
    private var tapToClose = false
    private var tracker: VelocityTracker? = null

    override fun onFinishInflate() {
        super.onFinishInflate()
        check(childCount == 3) {
            "DualEdgeDrawerLayout butuh tepat 3 anak: konten, panel kiri, panel kanan"
        }
        content = getChildAt(0)
        leftPanel = getChildAt(1).also { it.visibility = INVISIBLE }
        rightPanel = getChildAt(2).also { it.visibility = INVISIBLE }
    }

    // ---------------------------------------------------------------- API publik

    fun openDrawer(target: Side, animate: Boolean = true) {
        val current = side
        if (current != null && current != target && progress > 0f) {
            // Tutup sisi lain seketika agar hanya satu panel terlihat.
            cancelAnimator()
            setProgress(current, 0f)
            finishSettle()
        }
        settleTo(target, 1f, animate)
    }

    fun closeDrawers(animate: Boolean = true) {
        val current = side ?: return
        if (progress <= 0f && animator == null) return
        settleTo(current, 0f, animate)
    }

    // ---------------------------------------------------------------- layout & gambar

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val panelW = minOf((PANEL_MAX_DP * density).toInt(), (measuredWidth * PANEL_MAX_FRACTION).toInt())
        val ws = MeasureSpec.makeMeasureSpec(panelW, MeasureSpec.EXACTLY)
        val hs = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        leftPanel.measure(ws, hs)
        rightPanel.measure(ws, hs)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        applyTranslation()
        if (Build.VERSION.SDK_INT >= 29) updateGestureExclusion()
    }

    private fun updateGestureExclusion() {
        // Cegah gestur "kembali" sistem merebut swipe tepi (OS membatasi ±200dp tinggi per sisi).
        val h = minOf(height, (200 * density).toInt())
        val top = (height - h) / 2
        setSystemGestureExclusionRects(
            listOf(
                Rect(0, top, edgePx, top + h),
                Rect(width - edgePx, top, width, top + h),
            )
        )
    }

    private fun applyTranslation() {
        val l = if (side == Side.LEFT) progress else 0f
        val r = if (side == Side.RIGHT) progress else 0f
        leftPanel.translationX = -leftPanel.width * (1f - l)
        rightPanel.translationX = rightPanel.width * (1f - r)
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val handled = super.drawChild(canvas, child, drawingTime)
        // Scrim digambar tepat di atas konten, di bawah panel.
        if (child === content && progress > 0f) {
            scrimPaint.alpha = (SCRIM_MAX_ALPHA * progress * 255f).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)
        }
        return handled
    }

    // ---------------------------------------------------------------- sentuhan

    private fun track(ev: MotionEvent) {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            tracker?.recycle()
            tracker = VelocityTracker.obtain()
        }
        tracker?.addMovement(ev)
    }

    private fun panelFor(s: Side) = if (s == Side.LEFT) leftPanel else rightPanel

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                dragSide = null
                tapToClose = false
                edgeCandidate = null
                val s = side
                if (s != null && progress > 0f) {
                    cancelAnimator()
                    downProgress = progress
                    val p = panelFor(s)
                    val x = ev.x
                    val inside = x >= p.left + p.translationX && x <= p.right + p.translationX
                    if (!inside) {
                        tapToClose = true // sentuh scrim: ambil alih; tutup saat ACTION_UP
                        return true
                    }
                } else {
                    downProgress = 0f
                    edgeCandidate = when {
                        ev.x <= edgePx -> Side.LEFT
                        ev.x >= width - edgePx -> Side.RIGHT
                        else -> null
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragSide != null) return true
                if (maybeStartDrag(ev)) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // Animasi sempat dibatalkan oleh sentuhan DOWN tetapi tidak jadi drag: selesaikan.
                val s = side
                if (s != null && dragSide == null && progress > 0f && progress < 1f) {
                    settleTo(s, if (progress >= 0.5f) 1f else 0f, animate = true)
                }
                recycleTracker()
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        track(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                return tapToClose || edgeCandidate != null || (side != null && progress > 0f)

            MotionEvent.ACTION_MOVE -> {
                val s = dragSide ?: run {
                    maybeStartDrag(ev)
                    return true
                }
                val dx = ev.x - downX
                val w = panelFor(s).width.coerceAtLeast(1).toFloat()
                setProgress(s, if (s == Side.LEFT) downProgress + dx / w else downProgress - dx / w)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val s = dragSide
                if (s != null) {
                    tracker?.computeCurrentVelocity(1000)
                    val vx = tracker?.xVelocity ?: 0f
                    val towardOpen = if (s == Side.LEFT) vx else -vx
                    val open = if (abs(vx) > flingPxPerSec) towardOpen > 0f else progress >= 0.5f
                    settleTo(s, if (open) 1f else 0f, animate = true)
                } else if (tapToClose && ev.actionMasked == MotionEvent.ACTION_UP) {
                    closeDrawers()
                }
                dragSide = null
                tapToClose = false
                recycleTracker()
                return true
            }
        }
        return true
    }

    /** true bila gestur horizontal valid sudah dimulai. */
    private fun maybeStartDrag(ev: MotionEvent): Boolean {
        val dx = ev.x - downX
        val dy = ev.y - downY
        if (abs(dx) <= slop || abs(dx) <= abs(dy)) return false

        val visible = side
        val target: Side
        if (visible != null && downProgress > 0f) {
            val closing = (visible == Side.LEFT && dx < 0f) || (visible == Side.RIGHT && dx > 0f)
            if (!closing) return false
            target = visible
        } else {
            val edge = edgeCandidate ?: return false
            val opening = (edge == Side.LEFT && dx > 0f) || (edge == Side.RIGHT && dx < 0f)
            if (!opening) return false
            target = edge
        }
        cancelAnimator()
        dragSide = target
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    private fun recycleTracker() {
        tracker?.recycle()
        tracker = null
    }

    // ---------------------------------------------------------------- animasi & state

    private fun settleTo(target: Side, to: Float, animate: Boolean) {
        cancelAnimator()
        openSide = if (to > 0f) target else null
        val from = if (side == target) progress else 0f
        if (!animate || abs(from - to) < 0.001f) {
            setProgress(target, to)
            finishSettle()
            return
        }
        setProgress(target, from)
        animator = ValueAnimator.ofFloat(from, to).apply {
            duration = (ANIM_MS * abs(to - from)).toLong().coerceAtLeast(120L)
            interpolator = DecelerateInterpolator()
            addUpdateListener { setProgress(target, it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    animator = null
                    finishSettle()
                }
            })
            start()
        }
    }

    private fun cancelAnimator() {
        animator?.let {
            it.removeAllListeners()
            it.cancel()
        }
        animator = null
    }

    private fun setProgress(s: Side, p: Float) {
        side = s
        progress = p.coerceIn(0f, 1f)
        leftPanel.visibility = if (s == Side.LEFT && progress > 0f) VISIBLE else INVISIBLE
        rightPanel.visibility = if (s == Side.RIGHT && progress > 0f) VISIBLE else INVISIBLE
        applyTranslation()
        invalidate()
        listener?.onSlide(s, progress)
    }

    private fun finishSettle() {
        if (progress <= 0f) {
            side = null
            openSide = null
            leftPanel.visibility = INVISIBLE
            rightPanel.visibility = INVISIBLE
        } else {
            openSide = side
        }
        listener?.onStateChanged(openSide)
    }

    override fun onDetachedFromWindow() {
        cancelAnimator()
        recycleTracker()
        super.onDetachedFromWindow()
    }

    private companion object {
        const val EDGE_DP = 24
        const val PANEL_MAX_DP = 300
        const val PANEL_MAX_FRACTION = 0.86f
        const val SCRIM_MAX_ALPHA = 0.62f
        const val ANIM_MS = 260f
        const val FLING_DP_PER_SEC = 400f
    }
}
