package com.vails.features.editor

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** Kurva exposure (-0,5..0,5): ketuk untuk tambah titik, seret untuk memindah. */
class CurveView(
    context: Context,
    private val keys: () -> List<Keyframe>,
    private val lengthMs: Long,
    private val commit: (List<Keyframe>) -> Unit,
    private val center: Float = 0f,
) : View(context) {
    var selected: Long? = null
    var onSelect: (Long?) -> Unit = {}
    private var draft: List<Keyframe>? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(70, 140, 220); strokeWidth = 4f }

    private fun x(t: Long) = t.toFloat() / lengthMs * width
    private fun y(v: Float) = (.5f - (v - center)) * height

    override fun onDraw(canvas: Canvas) {
        val list = draft ?: keys()
        canvas.drawLine(0f, height / 2f, width.toFloat(), height / 2f, Paint().apply { color = Color.GRAY })
        if (list.isEmpty()) return
        val state = EditState(exposureKeys = list)
        for (px in 0 until width step 6) canvas.drawLine(
            px.toFloat(), y(state.exposureAt(px * lengthMs / width)),
            px + 6f, y(state.exposureAt((px + 6) * lengthMs / width)), paint)
        list.forEach { canvas.drawCircle(x(it.timeMs), y(it.value), if (it.timeMs == selected) 18f else 11f, paint) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (width == 0 || height == 0) return false
        parent.requestDisallowInterceptTouchEvent(true)
        val time = (e.x / width * lengthMs).toLong().coerceIn(0, lengthMs)
        val value = center + (.5f - e.y / height).coerceIn(-.5f, .5f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val near = keys().minByOrNull { abs(x(it.timeMs) - e.x) }?.takeIf { abs(x(it.timeMs) - e.x) < 40 }
                selected = near?.timeMs ?: time
                draft = if (near != null) keys() else move(keys(), time, time, value)
            }
            MotionEvent.ACTION_MOVE -> draft?.let { list ->
                val from = selected ?: return true
                draft = move(list, from, time, value)
                selected = time
            }
            MotionEvent.ACTION_UP -> { val done = draft; draft = null; onSelect(selected); done?.let(commit) }
            MotionEvent.ACTION_CANCEL -> draft = null
        }
        invalidate()
        return true
    }

    companion object {
        /** Pindahkan (atau buat) titik; titik lain di waktu tujuan diganti. */
        fun move(keys: List<Keyframe>, from: Long, to: Long, value: Float): List<Keyframe> {
            val ease = keys.firstOrNull { it.timeMs == from }?.ease ?: false
            return (keys.filter { it.timeMs != from && it.timeMs != to } + Keyframe(to, value, ease)).sortedBy { it.timeMs }
        }
    }
}
