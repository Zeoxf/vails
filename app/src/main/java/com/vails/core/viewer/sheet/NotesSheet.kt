package com.vails.core.viewer.sheet

import android.app.Activity
import android.content.res.ColorStateList
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.vails.contract.MediaNote
import com.vails.contract.TimeFormat
import com.vails.core.R
import com.vails.core.notes.NoteTemplate
import com.vails.core.notes.NoteTemplates
import com.vails.core.theme.ThemeApplier
import com.vails.core.ui.IconChip
import com.vails.core.ui.Ui
import com.vails.core.viewer.glass.GlassStyle
import kotlin.math.abs

/**
 * Notes sheet (Floating Glass Stage §5.1). Potret: bottom sheet 3 titik berhenti (intip 96dp · setengah 50% · penuh 92%).
 * Lebar ≥ 600dp: side sheet 360dp di sisi akhir. Hanya UI: data dan aksi lewat [Host], tanpa menyentuh modul Notes.
 */
class NotesSheet(private val act: Activity, private val host: Host) {

    interface Host {
        fun seekTo(ms: Long)
        fun redact(): Boolean
        fun isTimed(): Boolean
        fun addNote()
        fun createFromTemplate(t: NoteTemplate)
        fun editNote(n: MediaNote)
        fun togglePin(noteId: String)
        fun openBacklink(n: MediaNote)
        fun openDrawer()
        fun onSheetChanged(open: Boolean)
    }

    private enum class Stop { CLOSED, PEEK, HALF, FULL }

    val view: LinearLayout = LinearLayout(act)
    private val grabberRow = FrameLayout(act)
    private val grabber = View(act)
    private val titleView = TextView(act)
    private val addBtn = TextView(act)
    private val drawerBtn = TextView(act)
    private val templates = LinearLayout(act)
    private val listBox = LinearLayout(act)
    private val scroll = ScrollView(act)

    private var t: ThemeApplier? = null
    private var stop = Stop.CLOSED
    private var side = false
    private var posMs = 0L
    private var notes: List<MediaNote> = emptyList()
    private var backlinks: List<MediaNote> = emptyList()
    private var pins: Set<String> = emptySet()
    private var insetL = 0; private var insetT = 0; private var insetR = 0; private var insetB = 0

    val isOpen: Boolean get() = stop != Stop.CLOSED

    private fun dp(v: Int) = Ui.dp(act, v)

    init {
        view.orientation = LinearLayout.VERTICAL
        view.visibility = View.GONE
        view.elevation = dp(16).toFloat()
        view.isClickable = true   // jangan teruskan sentuhan ke stage

        grabberRow.addView(grabber, FrameLayout.LayoutParams(dp(32), dp(4), Gravity.CENTER))
        grabberRow.contentDescription = "Geser untuk mengubah tinggi catatan"
        view.addView(grabberRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)))
        grabberRow.setOnTouchListener(dragListener())

        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(8), dp(4))
            setOnTouchListener(dragListener())
        }
        titleView.textSize = 15f
        header.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addBtn.apply {
            textSize = 13f; gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { host.addNote() }
        }
        header.addView(addBtn)
        drawerBtn.apply {
            text = "Laci"; textSize = 13f; gravity = Gravity.CENTER; minHeight = dp(48); minWidth = dp(48)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            contentDescription = "Buka Laci Catatan"
            setOnClickListener { host.openDrawer() }
        }
        header.addView(drawerBtn)
        view.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))

        templates.orientation = LinearLayout.HORIZONTAL
        val tScroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(templates); setPadding(dp(12), 0, dp(12), dp(4)) }
        for (tpl in NoteTemplates.all) {
            templates.addView(TextView(act).apply {
                text = tpl.label; textSize = 12f; gravity = Gravity.CENTER; minHeight = dp(40)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                tag = "tpl"
                setOnClickListener { host.createFromTemplate(tpl) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
        view.addView(tScroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        listBox.orientation = LinearLayout.VERTICAL
        listBox.setPadding(dp(12), dp(4), dp(12), dp(12))
        scroll.addView(listBox)
        view.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // ---------------------------------------------------------------- public

    fun applyTheme(theme: ThemeApplier) {
        t = theme
        val c = theme.colors
        view.background = if (side) GlassStyle.card(theme) else GlassStyle.sheet(theme)
        grabber.background = android.graphics.drawable.GradientDrawable().apply { setColor(c.muted); cornerRadius = dp(2).toFloat() }
        titleView.setTextColor(c.onBackground)
        titleView.typeface = theme.typeface(ThemeApplier.Slot.DISPLAY)
        for (b in listOf(addBtn, drawerBtn)) {
            b.background = theme.chip(); b.setTextColor(theme.chipTextColors()); b.typeface = theme.typeface(ThemeApplier.Slot.BODY)
        }
        addBtn.background = theme.buttonPrimary(); addBtn.setTextColor(c.onPrimary)
        for (i in 0 until templates.childCount) (templates.getChildAt(i) as TextView).apply {
            background = theme.chip(); setTextColor(theme.chipTextColors()); typeface = theme.typeface(ThemeApplier.Slot.BODY)
        }
        render()
    }

    fun setInsets(l: Int, tp: Int, r: Int, b: Int) { insetL = l; insetT = tp; insetR = r; insetB = b; if (isOpen) layout(false) }

    fun setPosition(ms: Long) {
        posMs = ms
        val label = if (host.isTimed()) "+ Note @ " + TimeFormat.clock(ms) else "+ Note"
        if (addBtn.text != label) addBtn.text = label
    }

    fun setData(n: List<MediaNote>, links: List<MediaNote>, pinned: Set<String>) {
        notes = n; backlinks = links; pins = pinned
        render()
    }

    fun open() { if (stop == Stop.CLOSED) { stop = Stop.HALF; view.visibility = View.VISIBLE; layout(true); host.onSheetChanged(true) } }

    fun close() {
        if (stop == Stop.CLOSED) return
        stop = Stop.CLOSED
        animateTo(closedY()) { if (stop == Stop.CLOSED) view.visibility = View.GONE }
        host.onSheetChanged(false)
    }

    fun toggle() { if (isOpen) close() else open() }

    /** Dipanggil saat rotasi / ukuran berubah. */
    fun relayout() { if (isOpen) layout(false) }

    // ---------------------------------------------------------------- layout & drag

    private fun parentW() = (view.parent as? View)?.width ?: act.resources.displayMetrics.widthPixels
    private fun parentH() = (view.parent as? View)?.height ?: act.resources.displayMetrics.heightPixels
    private fun fullH() = (parentH() * 0.92f).toInt()
    private fun visibleFor(s: Stop): Int = when (s) {
        Stop.CLOSED -> 0
        Stop.PEEK -> dp(96) + insetB
        Stop.HALF -> (parentH() * 0.5f).toInt()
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

    /** Seret gagang/header: ikuti jari, lepas = snap ke titik terdekat; turun jauh di bawah intip = tutup. */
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
                    if (!moved) {   // ketuk gagang = putar PEEK → HALF → FULL
                        stop = when (stop) { Stop.PEEK -> Stop.HALF; Stop.HALF -> Stop.FULL; else -> Stop.PEEK }
                        animateTo(openY(stop))
                    } else {
                        val y = view.translationY
                        val belowPeek = y > openY(Stop.PEEK) + dp(40)
                        if (belowPeek) close() else {
                            stop = listOf(Stop.PEEK, Stop.HALF, Stop.FULL).minByOrNull { abs(openY(it) - y) } ?: Stop.HALF
                            animateTo(openY(stop))
                        }
                    }
                }
            }
            true
        }
    }

    // ---------------------------------------------------------------- isi

    private fun render() {
        val theme = t ?: return
        val c = theme.colors
        titleView.text = "Catatan · ${notes.size}"
        setPosition(posMs)
        listBox.removeAllViews()
        val redact = host.redact()
        if (notes.isEmpty()) {
            listBox.addView(TextView(act).apply {
                text = "Belum ada catatan untuk aset ini. Pilih template atau ketuk + Note."
                textSize = 13f; setTextColor(c.muted); typeface = theme.typeface(ThemeApplier.Slot.BODY)
                setPadding(dp(4), dp(12), dp(4), dp(12))
            })
        }
        for (n in notes) listBox.addView(card(theme, n, redact), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        if (backlinks.isNotEmpty()) {
            listBox.addView(TextView(act).apply {
                text = "Disebut di"; textSize = 13f; setTextColor(c.muted); typeface = theme.typeface(ThemeApplier.Slot.DISPLAY)
                setPadding(dp(4), dp(8), dp(4), dp(4))
            })
            for (b in backlinks) listBox.addView(TextView(act).apply {
                val masked = redact && b.isPrivate
                text = if (masked) "(catatan privat)" else safe(b.title, redact).ifBlank { "Catatan" }
                textSize = 13f; setTextColor(c.accent); typeface = theme.typeface(ThemeApplier.Slot.BODY)
                minHeight = dp(48); gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(8), 0)
                if (!masked) setOnClickListener { host.openBacklink(b) }
            })
        }
    }

    /** Catatan publik pun bisa memuat URL/@handle. */
    private fun safe(s: String, redact: Boolean) = if (redact) com.vails.contract.Redactor.text(s) else s

    private fun card(theme: ThemeApplier, n: MediaNote, redact: Boolean): View {
        val c = theme.colors
        val masked = redact && n.isPrivate
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = theme.card(16f)
            setPadding(dp(12), dp(8), dp(8), dp(10))
            if (!masked) setOnClickListener { host.editNote(n) }
        }
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        n.timestampMs?.let { ts ->
            row.addView(TextView(act).apply {
                text = TimeFormat.clock(ts); textSize = 12f; gravity = Gravity.CENTER
                typeface = theme.typeface(ThemeApplier.Slot.MONO)
                background = theme.chip(); setTextColor(theme.chipTextColors())
                minHeight = dp(40); minWidth = dp(56); setPadding(dp(10), dp(6), dp(10), dp(6))
                contentDescription = "Lompat ke " + TimeFormat.clock(ts)
                setOnClickListener { host.seekTo(ts) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(8) })
        }
        row.addView(TextView(act).apply {
            text = if (masked) "(catatan privat)" else safe(n.title, redact).ifBlank { "Catatan" }
            textSize = 14f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(c.onBackground); typeface = theme.typeface(ThemeApplier.Slot.DISPLAY)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (n.isPrivate) row.addView(IconChip(act).apply {
            setIconRes(R.drawable.ic_lock, "Catatan privat"); setTextColor(c.muted)
            minWidth = dp(40); minimumWidth = dp(40); minHeight = dp(40)
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val pinned = n.noteId in pins
        row.addView(IconChip(act).apply {
            setIconRes(R.drawable.ic_pin, if (pinned) "Lepas pin" else "Pin catatan")
            setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected), intArrayOf()), intArrayOf(c.warn, c.muted)))
            isSelected = pinned
            setOnClickListener { host.togglePin(n.noteId) }
        }, LinearLayout.LayoutParams(dp(48), dp(40)))
        box.addView(row)
        if (!masked) {
            val body = safe(n.bodyMd, redact).lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.take(2).joinToString("\n")
            val tags = n.tags.joinToString(" ") { "#$it" }
            val preview = listOf(body, tags).filter { it.isNotEmpty() }.joinToString("\n")
            if (preview.isNotEmpty()) box.addView(TextView(act).apply {
                text = preview; textSize = 12f; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(c.muted); typeface = theme.typeface(ThemeApplier.Slot.BODY)
                setPadding(dp(2), dp(4), dp(4), 0)
            })
        }
        return box
    }
}
