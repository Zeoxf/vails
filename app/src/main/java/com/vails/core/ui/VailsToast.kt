package com.vails.core.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import com.vails.core.theme.ThemeManager
import java.lang.ref.WeakReference

enum class Severity { INFO, SUCCESS, WARNING, DANGER }

/** Pil notifikasi milik Vails; dipasang di atas jendela Activity yang sedang tampil. Panggil di main thread. */
object VailsToast : Application.ActivityLifecycleCallbacks {
    private var resumed = WeakReference<Activity>(null)
    private var overlay = WeakReference<ViewGroup>(null)
    private var view: View? = null
    private var pending: Pair<String, Severity>? = null
    private var current: Pair<String, Severity>? = null

    /** Jendela sheet yang sedang terbuka, agar pil tidak tertutup olehnya. */
    fun overlayOn(host: ViewGroup?) {
        overlay = WeakReference(host)
    }

    private var expire: (() -> Unit)? = null

    /** Pil dengan tombol Urungkan. [commit] dijalankan bila waktu habis atau pil tergantikan. */
    fun undo(context: Context, message: String, commit: () -> Unit, restore: () -> Unit) {
        show(context, "$message  •  URUNGKAN", Severity.WARNING)
        val pill = view
        if (pill == null) {
            commit()
            return
        }
        expire = commit
        pill.setOnClickListener {
            expire = null
            restore()
            dismiss()
        }
        (pill.tag as? Runnable)?.let { pill.removeCallbacks(it) }
        pill.postDelayed({ if (view === pill) dismiss() }, 5000L)
    }

    fun show(context: Context, message: String, severity: Severity = Severity.INFO) {
        val activity = context as? Activity ?: resumed.get()
        if (activity == null || activity.isFinishing) {
            pending = message to severity
            return
        }
        val host = overlay.get()?.takeIf { it.isAttachedToWindow }
            ?: activity.window.decorView as? ViewGroup ?: return
        dismiss()
        val theme = ThemeManager.current
        val tint = when (severity) {
            Severity.INFO -> theme.colors.primary
            Severity.SUCCESS -> theme.colors.ok
            Severity.WARNING -> theme.colors.warn
            Severity.DANGER -> theme.colors.bad
        }
        val pill = TextView(activity).apply {
            text = Redaction.mask(activity, message)
            textSize = 14f
            maxLines = 4
            setTextColor(theme.colors.onBackground)
            background = GradientDrawable().apply {
                setColor(theme.colors.surfaceHigh)
                cornerRadius = Ui.dp(activity, 20).toFloat()
                setStroke(Ui.dp(activity, 2), tint)
            }
            setPadding(Ui.dp(activity, 18), Ui.dp(activity, 12), Ui.dp(activity, 18), Ui.dp(activity, 12))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            alpha = 0f
            setOnClickListener { dismiss() }
        }
        val params = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply {
            val side = Ui.dp(activity, 16)
            @Suppress("DEPRECATION")
            val inset = activity.window.decorView.rootWindowInsets?.systemWindowInsetBottom ?: 0
            setMargins(side, side, side, inset + Ui.dp(activity, 24))
        }
        host.addView(pill, params)
        pill.animate().alpha(1f).setDuration(160).start()
        view = pill
        current = message to severity
        val auto = Runnable { if (view === pill) dismiss() }
        pill.tag = auto
        pill.postDelayed(auto, if (message.length > 60) 4500L else 2500L)
    }

    private fun dismiss() {
        view?.let { (it.parent as? ViewGroup)?.removeView(it) }
        view = null
        current = null
        val commit = expire
        expire = null
        commit?.invoke()
    }

    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
        pending?.let { pending = null; show(activity, it.first, it.second) }
    }

    override fun onActivityPaused(activity: Activity) {
        if (activity.isFinishing && expire == null) pending = current
        dismiss()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
