package com.vails.core.downloader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.vails.core.theme.ThemeManager
import kotlin.math.abs

/** Selector melingkar: item tengah aktif, tetangga memudar. Ketuk sisi atau geser untuk berpindah. */
class InfiniteSelectorView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var onSelected: (Int) -> Unit = {}
    var onActivate: (Int) -> Unit = {}
    private var items = emptyList<String>()
    private var index = 0
    private var downX = 0f
    private var shift = 0f
    private val dp = resources.displayMetrics.density
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * dp }

    init {
        isClickable = true
        isFocusable = true
    }

    fun submit(labels: List<String>, selected: Int) {
        items = labels
        index = if (labels.isEmpty()) 0 else Math.floorMod(selected, labels.size)
        contentDescription = labels.getOrNull(index)
        invalidate()
    }

    private fun move(step: Int) {
        if (items.isEmpty()) return
        submit(items, index + step)
        shift = step * width / 6f
        onSelected(index)
    }

    override fun onDraw(canvas: Canvas) {
        if (items.isEmpty()) return
        val w = width.toFloat()
        edge.shader = LinearGradient(w * 0.28f, 0f, w * 0.72f, 0f, ThemeManager.current.colors.primary, ThemeManager.current.colors.accent, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(w * 0.27f, 4 * dp, w * 0.73f, height - 4 * dp, 20 * dp, 20 * dp, edge)
        text.color = ThemeManager.current.colors.onBackground
        for (offset in -1..1) {
            text.alpha = if (offset == 0) 255 else 90
            text.textSize = (if (offset == 0) 13 else 11) * resources.displayMetrics.scaledDensity
            val label = items[Math.floorMod(index + offset, items.size)]
            val max = w * if (offset == 0) 0.43f else 0.25f
            val shown = TextUtils.ellipsize(label, text, max, TextUtils.TruncateAt.END).toString()
            canvas.drawText(shown, w * (0.5f + offset * 0.37f) + shift, height / 2f - (text.ascent() + text.descent()) / 2f, text)
        }
        if (shift != 0f) {
            shift = if (abs(shift) < dp) 0f else shift * 0.7f
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> downX = event.x
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > 12 * dp) parent.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                when {
                    abs(dx) > 32 * dp -> move(if (dx < 0) 1 else -1)
                    event.x < width * 0.27f -> move(-1)
                    event.x > width * 0.73f -> move(1)
                    else -> performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        if (items.isNotEmpty()) onActivate(index)
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { move(1); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { move(-1); true }
        else -> super.performAccessibilityAction(action, arguments)
    }
}
