package com.vails.core.downloader.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import com.vails.core.ui.Ui

/** Panel aksi bawah: slide-up, tutup dengan geser ke bawah, ketuk di luar, atau Back. */
object ActionSheet {
    fun show(activity: Activity, actions: List<Action>, closeViewer: () -> Unit) {
        fun dp(v: Int) = Ui.dp(activity, v)
        fun box(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
        fun text(value: String, size: Float) = TextView(activity).apply { text = value; textSize = size; setTextColor(Color.WHITE) }
        val sheet = Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar)
        val list = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(16)) }
        list.addView(View(activity).apply { background = box(0xFF5A616E.toInt(), 2) },
            LinearLayout.LayoutParams(dp(36), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8) })
        fun row(action: Action) = list.addView(LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(dp(16), 0, dp(16), 0)
            addView(ImageView(activity).apply { setImageResource(action.icon); setColorFilter(Color.WHITE) }, dp(24), dp(24))
            addView(text(action.label, 15f).apply { setPadding(dp(18), 0, 0, 0) })
            setOnClickListener {
                sheet.dismiss()
                if (action.closesViewer) closeViewer()
                action.run()
            }
        })
        actions.forEach { row(it) }

        /** Geser ke bawah dari posisi paling atas untuk menutup. */
        val scroll = object : ScrollView(activity) {
            var startY = 0f
            override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) startY = e.rawY
                val pull = e.actionMasked == MotionEvent.ACTION_MOVE && scrollY == 0 && e.rawY - startY > dp(12)
                return pull || super.onInterceptTouchEvent(e)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                val dy = e.rawY - startY
                if (scrollY == 0 && dy > 0) {
                    translationY = if (e.actionMasked == MotionEvent.ACTION_MOVE) dy else 0f
                    if (e.actionMasked == MotionEvent.ACTION_UP && dy > dp(90)) sheet.dismiss()
                    return true
                }
                return super.onTouchEvent(e)
            }
        }
        scroll.background = box(0xFF1C1E24.toInt(), 24)
        scroll.addView(list)
        val limit = (activity.resources.displayMetrics.heightPixels * 0.7f).toInt()
        val host = FrameLayout(activity).apply {
            fitsSystemWindows = true
            setOnClickListener { sheet.dismiss() }
            addView(scroll, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        sheet.setContentView(host)
        sheet.window?.apply {
            setLayout(-1, -1)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.45f)
        }
        sheet.show()
        scroll.post {
            if (scroll.height > limit) scroll.layoutParams = scroll.layoutParams.also { it.height = limit }
            scroll.translationY = scroll.height.toFloat()
            scroll.alpha = 0f
            scroll.animate().translationY(0f).alpha(1f).setDuration(220).start()
        }
    }
}
