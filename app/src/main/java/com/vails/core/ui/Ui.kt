package com.vails.core.ui

import android.content.Context
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.ModuleResult

/** Helper UI programatik sederhana (tanpa AppCompat). */
object Ui {
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun page(ctx: Context): Pair<ScrollView, LinearLayout> {
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(ctx, 16)
            setPadding(p, p, p, p)
        }
        return ScrollView(ctx).apply { addView(root) } to root
    }

    fun title(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        textSize = 24f
        setPadding(0, 0, 0, dp(ctx, 8))
    }

    fun body(ctx: Context, text: String): TextView = IconTextView(ctx).apply {
        this.text = text
        textSize = 14f
        setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
    }

    fun button(ctx: Context, text: String, onClick: () -> Unit): Button = Button(ctx).apply {
        this.text = text
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    /** Tombol ikon bulat selaras tema (token iconbtn + tint). */
    fun iconButton(ctx: Context, @androidx.annotation.DrawableRes res: Int, desc: String, onClick: () -> Unit): android.widget.ImageButton =
        android.widget.ImageButton(ctx).apply {
            setImageResource(res)
            contentDescription = desc
            tag = "vt:iconbtn vt:tint"
            val p = dp(ctx, 10)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 40)).apply { marginEnd = dp(ctx, 6) }
            setOnClickListener { onClick() }
            com.vails.core.theme.ThemeManager.current.apply(this)
        }

    /** Tampilkan hasil [ModuleResult] sebagai toast (Launched = diam). */
    fun report(ctx: Context, result: ModuleResult) {
        val msg = when (result) {
            is ModuleResult.Launched -> return
            is ModuleResult.Success -> result.message
            is ModuleResult.NotInstalled -> "${result.module.displayName} belum terpasang (mode split)"
            is ModuleResult.Failure -> result.reason
        }
        Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show()
    }
}
