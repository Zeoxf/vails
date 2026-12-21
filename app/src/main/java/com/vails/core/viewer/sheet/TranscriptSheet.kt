package com.vails.core.viewer.sheet

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.contract.TimeFormat
import com.vails.core.R
import com.vails.core.theme.ThemeApplier
import com.vails.core.ui.Ui
import com.vails.core.viewer.Marker
import com.vails.core.viewer.TranscriptMarkers
import com.vails.core.viewer.glass.GlassStyle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Satu baris daftar transkrip: baris lirik/transkrip biasa, atau hook (catatan bertag "hook"). */
data class TranscriptRow(val timeMs: Long, val text: String, val hook: Boolean = false)

/**
 * Lembar lipat transkrip & hook (Floating Glass Stage §4.3). Melayang tepat di atas dock audio, default tertutup:
 * saat tertutup hanya gagang + baris aktif; saat terbuka daftar penuh (maks 34% tinggi layar), baris aktif
 * tersorot aksen, ketuk baris = seek. Hanya UI: seek lewat [Host].
 */
class TranscriptSheet(private val act: Activity, private val host: Host) {

    interface Host {
        fun seekTo(ms: Long)
        fun editTranscript()
        fun onSheetChanged(open: Boolean)
    }

    val view: LinearLayout = LinearLayout(act)
    private val grabberRow = FrameLayout(act)
    private val grabber = View(act)
    private val header = LinearLayout(act)
    private val titleView = TextView(act)
    private val previewView = TextView(act)
    private val arrow = ImageView(act)
    private val scroll = ScrollView(act)
    private val listBox = LinearLayout(act)

    private var rows: List<TranscriptRow> = emptyList()
    private val search = android.widget.EditText(act).apply {
        hint = "Cari lirik…"
        textSize = 14f
        setSingleLine()
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = filterRows()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
    }

    private fun filterRows() {
        val q = search.text.toString().trim()
        boxes.forEachIndexed { i, box ->
            box.visibility = if (rows[i].text.contains(q, ignoreCase = true)) View.VISIBLE else View.GONE
        }
    }
    private var stamps: List<Marker> = emptyList()
    private val boxes = ArrayList<LinearLayout>()
    private val timeViews = ArrayList<TextView>()
    private val textViews = ArrayList<TextView>()
    private val hookChips = ArrayList<TextView?>()

    private var t: ThemeApplier? = null
    private var accent = 0xFF38BDF8.toInt()
    private var active = -1
    private var open = false
    private var posMs = 0L
    private var lastTouch = 0L
    private var animator: ValueAnimator? = null

    val isOpen: Boolean get() = open

    private fun dp(v: Int) = Ui.dp(act, v)

    init {
        view.orientation = LinearLayout.VERTICAL
        view.visibility = View.GONE
        view.elevation = dp(12).toFloat()
        view.isClickable = true   // jangan teruskan sentuhan ke stage

        grabberRow.addView(grabber, FrameLayout.LayoutParams(dp(32), dp(4), Gravity.CENTER))
        grabberRow.contentDescription = "Geser untuk membuka atau menutup teks"
        grabberRow.setOnTouchListener(dragListener())
        view.addView(grabberRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(20)))

        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(dp(16), 0, dp(8), dp(4))
        header.contentDescription = "Transkrip dan hook. Ketuk untuk membuka atau menutup"
        header.setOnTouchListener(dragListener())
        titleView.textSize = 13f
        previewView.apply {
            textSize = 14f
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(12), 0, dp(8), 0)
        }
        arrow.setImageResource(R.drawable.ic_arrow_up)
        arrow.scaleType = ImageView.ScaleType.CENTER
        arrow.contentDescription = "Buka teks"
        header.addView(titleView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        header.addView(previewView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(arrow, LinearLayout.LayoutParams(dp(40), dp(40)))
        view.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)))

        listBox.orientation = LinearLayout.VERTICAL
        listBox.setPadding(dp(8), dp(4), dp(8), dp(8))
        scroll.addView(listBox)
        scroll.visibility = View.GONE
        scroll.setOnTouchListener { _, e ->
            if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) lastTouch = SystemClock.uptimeMillis()
            false
        }
        view.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0))
    }

    // ------------------------------------------------------------------------------------ data

    /** Ganti isi daftar. Kosong = sembunyikan seluruh lembar. */
    fun setRows(list: List<TranscriptRow>) {
        val wasOpen = open
        animator?.cancel()
        rows = list
        stamps = list.map { Marker(it.timeMs, it.text) }
        active = -1
        buildRows()
        if (list.isEmpty()) {
            open = false
            arrow.setImageResource(R.drawable.ic_arrow_up)
            setScrollHeight(0)
            scroll.visibility = View.GONE
            view.visibility = View.GONE
            if (wasOpen) host.onSheetChanged(false)
            return
        }
        view.visibility = View.VISIBLE
        titleView.text = "Teks · " + list.size
        active = TranscriptMarkers.currentIndex(stamps, posMs)
        previewView.text = if (active >= 0) list[active].text else ""
        restyle()
        if (open) setScrollHeight(targetHeight())
    }

    /** Dipanggil tiap tick pemutar; murah bila baris aktif tidak berubah. */
    fun setPosition(ms: Long) {
        posMs = ms
        if (rows.isEmpty()) return
        val i = TranscriptMarkers.currentIndex(stamps, ms)
        if (i == active) return
        active = i
        previewView.text = if (i >= 0) rows[i].text else ""
        restyle()
        scrollToActive()
    }

    fun applyTheme(theme: ThemeApplier, accentColor: Int) {
        t = theme
        accent = accentColor
        view.background = GlassStyle.card(theme)
        grabber.background = round(theme.colors.muted, dp(2))
        titleView.setTextColor(theme.colors.muted)
        titleView.typeface = theme.typeface(ThemeApplier.Slot.MONO)
        previewView.setTextColor(theme.colors.onBackground)
        previewView.typeface = theme.typeface(ThemeApplier.Slot.BODY)
        arrow.setColorFilter(theme.colors.onBackground)
        restyle()
    }

    // ------------------------------------------------------------------------------------ buka / tutup

    fun toggle() = setOpen(!open)
    fun close() = setOpen(false)

    fun setOpen(value: Boolean) {
        if (value == open) return
        if (value && rows.isEmpty()) return
        open = value
        arrow.setImageResource(if (open) R.drawable.ic_arrow_down else R.drawable.ic_arrow_up)
        arrow.contentDescription = if (open) "Tutup teks" else "Buka teks"
        animateTo(if (open) targetHeight() else 0)
        host.onSheetChanged(open)
    }

    private fun targetHeight(): Int {
        val maxPx = (act.resources.displayMetrics.heightPixels * 0.34f).toInt()
        return max(dp(96), min(maxPx, rows.size * dp(48) + dp(112)))
    }

    private fun animScale(): Float = try {
        Settings.Global.getFloat(act.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } catch (e: Exception) { 1f }

    private fun setScrollHeight(h: Int) {
        val lp = scroll.layoutParams
        lp.height = h
        scroll.layoutParams = lp
    }

    private fun animateTo(target: Int) {
        animator?.cancel()
        if (target > 0) scroll.visibility = View.VISIBLE
        val from = scroll.layoutParams.height
        if (animScale() <= 0f) {
            setScrollHeight(target)
            if (target == 0) scroll.visibility = View.GONE else scrollToActive(force = true)
            return
        }
        animator = ValueAnimator.ofInt(from, target).apply {
            duration = 260L
            interpolator = DecelerateInterpolator()
            addUpdateListener { setScrollHeight(it.animatedValue as Int) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: Animator) { cancelled = true }
                override fun onAnimationEnd(a: Animator) {
                    if (cancelled) return
                    if (target == 0) scroll.visibility = View.GONE else scrollToActive(force = true)
                }
            })
            start()
        }
    }

    private fun dragListener(): View.OnTouchListener {
        var downY = 0f
        return View.OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> downY = e.rawY
                MotionEvent.ACTION_UP -> {
                    val dy = e.rawY - downY
                    when {
                        dy < -dp(24) -> setOpen(true)
                        dy > dp(24) -> setOpen(false)
                        abs(dy) < dp(8) -> toggle()
                    }
                }
            }
            true
        }
    }

    // ------------------------------------------------------------------------------------ baris

    private fun buildRows() {
        listBox.removeAllViews()
        boxes.clear(); timeViews.clear(); textViews.clear(); hookChips.clear()
        search.setText("")
        listBox.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
        for (r in rows) {
            val box = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
                setPadding(dp(8), dp(4), dp(8), dp(4))
                isClickable = true
                contentDescription = TimeFormat.clock(r.timeMs) + (if (r.hook) ", hook, " else ", ") + r.text
                setOnClickListener { host.seekTo(r.timeMs) }
            }
            val time = TextView(act).apply { textSize = 11f; gravity = Gravity.CENTER_VERTICAL; text = TimeFormat.clock(r.timeMs) }
            box.addView(time, LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT))
            var chip: TextView? = null
            if (r.hook) {
                chip = TextView(act).apply {
                    textSize = 10f
                    text = "HOOK"
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                }
                box.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(6) })
            }
            val text = TextView(act).apply { textSize = 15f; this.text = r.text }
            box.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            listBox.addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            boxes += box; timeViews += time; textViews += text; hookChips += chip
        }
        listBox.addView(TextView(act).apply {
            this.text = "✎ Edit teks"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(accent)
            setOnClickListener { host.editTranscript() }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)))
    }

    /** Warna/gaya semua baris menurut tema dan baris aktif (baris aktif tersorot aksen). */
    private fun restyle() {
        val th = t
        val onBg = th?.colors?.onBackground ?: Color.WHITE
        val muted = th?.colors?.muted ?: 0xFF98A0BD.toInt()
        val hookColor = th?.colors?.accent ?: accent
        val hookText = th?.colors?.background ?: Color.BLACK
        val body = th?.typeface(ThemeApplier.Slot.BODY) ?: Typeface.SANS_SERIF
        val bold = Typeface.create(body, Typeface.BOLD)
        val mono = th?.typeface(ThemeApplier.Slot.MONO) ?: Typeface.MONOSPACE
        search.setTextColor(onBg)
        search.setHintTextColor(muted)
        search.typeface = body
        val tint = (0x22 shl 24) or (accent and 0x00FFFFFF)
        for (i in boxes.indices) {
            val on = i == active
            textViews[i].setTextColor(if (on) accent else onBg)
            textViews[i].typeface = if (on) bold else body
            timeViews[i].setTextColor(if (on) accent else muted)
            timeViews[i].typeface = mono
            boxes[i].background = if (on) round(tint, dp(12)) else null
            hookChips[i]?.let { c ->
                c.setTextColor(hookText)
                c.typeface = mono
                c.background = round(hookColor, dp(8))
            }
        }
    }

    /** Gulir ke baris aktif; tidak mengganggu bila pengguna baru saja menggulir sendiri (3 dtk). */
    private fun scrollToActive(force: Boolean = false) {
        if (!open || active < 0 || search.text.isNotEmpty()) return
        if (!force && SystemClock.uptimeMillis() - lastTouch < 3000L) return
        val row = boxes.getOrNull(active) ?: return
        scroll.post { scroll.smoothScrollTo(0, (row.top - scroll.height / 3).coerceAtLeast(0)) }
    }

    private fun round(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }
}
