package com.vails.core.ui

import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import com.vails.contract.ThemeColors
import com.vails.core.theme.ThemeManager

/** Token ukuran bersama (dp; teks dalam sp). Warna selalu dari tema aktif. */
object Tokens {
    const val SPACE_XS = 4
    const val SPACE_S = 8
    const val SPACE_M = 12
    const val SPACE_L = 16
    const val RADIUS_CARD = 16
    const val RADIUS_PILL = 20
    const val ICON = 36
    const val TOUCH = 48
    const val TEXT_TITLE = 18f
    const val TEXT_LABEL = 14f
    const val TEXT_CAPTION = 13f
}

enum class UiState {
    NORMAL, SELECTED, ACTIVE, DISABLED, LOADING, ERROR;

    val clickable get() = this != DISABLED && this != LOADING

    /** Warna penanda status (titik, garis tepi). */
    fun tint(c: ThemeColors) = when (this) {
        SELECTED -> c.primary
        ACTIVE -> c.ok
        ERROR -> c.bad
        NORMAL, DISABLED, LOADING -> c.muted
    }
}

/** Gaya pil/kartu kecil untuk satu status. */
fun TextView.applyState(state: UiState) {
    val t = ThemeManager.current
    val c = t.colors
    val radius = Ui.dp(context, Tokens.RADIUS_PILL).toFloat()
    background = when (state) {
        UiState.SELECTED -> GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c.primary, c.accent))
            .apply { cornerRadius = radius }
        UiState.ACTIVE, UiState.ERROR -> GradientDrawable().apply {
            setColor(c.surfaceHigh)
            cornerRadius = radius
            setStroke(Ui.dp(context, 1), state.tint(c))
        }
        else -> t.chip()
    }
    setTextColor(
        when (state) {
            UiState.SELECTED -> c.onPrimary
            UiState.DISABLED, UiState.LOADING -> c.muted
            else -> c.onBackground
        },
    )
    isEnabled = state.clickable
    alpha = if (state == UiState.DISABLED) 0.5f else 1f
}
