package com.vails.features.editor

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.vails.contract.TimeFormat

/** Yang boleh dilakukan panel tier terhadap host; panel tidak menyimpan state edit sendiri. */
interface EditorHost {
    val context: Context
    val session: EditorSession
    var simpleTab: Int
    var slot: Int
    var selectedKey: Long?
    var keyParam: KeyParam
    var selectedClip: Int
    var layer: TimelineLayer
    val filters: FilterStrip
    fun edit(next: EditState)
    fun preview(draft: EditState)
    fun rebuild()
    fun scrub(ms: Long)
    fun play()
    fun pause()
    fun pick(request: Int)
    fun saveProject()
    fun loadProject()
    fun say(text: String)
}

object Pick { const val MEDIA = 7301; const val LUT = 7302; const val OVERLAY = 7303; const val TRACK2 = 7304; const val CLIP = 7305 }

class Chip(val label: String, val selected: Boolean = false, val action: () -> Unit)

/** Kartu pilihan berikon di dalam grid. */
class Tile(val label: String, val selected: Boolean = false, val art: android.graphics.drawable.Drawable? = null, val action: () -> Unit)

class HeaderAction(val icon: Int, val description: String, val enabled: Boolean = true, val action: () -> Unit)

/** Ukuran grid; murni agar bisa diuji. */
object KitSpec {
    fun columns(widthDp: Int, minCellDp: Int, max: Int) = (widthDp / minCellDp).coerceIn(1, max)
}

/** Token ukuran bersama (kelipatan 8dp, setengah langkah 4dp). Warna tetap dari tema. */
object Space { const val HALF = 4; const val ONE = 8; const val ONE_HALF = 12; const val TOUCH = 48 }
object Type { const val TITLE = 16f; const val BODY = 14f; const val CAPTION = 12f }

/** Komponen bersama ketiga tier. Tag vt:* diberi warna tema oleh core lewat ViewStyler. */
class EditorUi(val context: Context, private var panel: LinearLayout) {
    fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    /** Lebar isi saat di dalam kartu (kartu baru belum punya lebar). */
    private var cardWidth = 0

    /** Kartu berjudul; semua komponen yang dibuat di [body] masuk ke dalamnya. */
    fun section(title: String, body: () -> Unit) {
        val outer = panel
        val previous = cardWidth
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = "vt:raised"
            setPadding(dp(Space.ONE_HALF), dp(Space.ONE), dp(Space.ONE_HALF), dp(Space.ONE_HALF))
        }
        val width = outer.width.takeIf { it > 0 } ?: dp(context.resources.configuration.screenWidthDp - 40)
        if (title.isNotEmpty()) card.addView(TextView(context).apply {
            text = title; textSize = Type.BODY; tag = "vt:text"
            setPadding(dp(Space.HALF), 0, 0, dp(Space.HALF))
        })
        outer.addView(card, margins(-1, -2))
        panel = card
        cardWidth = width - dp(32)
        try { body() } finally { panel = outer; cardWidth = previous }
    }

    /** Judul yang bisa diketuk (mengisi sisa baris) dengan satu chip di kanan. */
    fun cardHeader(title: String, open: Boolean, onToggle: () -> Unit, actions: List<HeaderAction>) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(context).apply {
            text = "$title  ${if (open) "▾" else "▸"}"
            textSize = Type.BODY; tag = "vt:text"
            minHeight = dp(Space.TOUCH); gravity = Gravity.CENTER_VERTICAL
            contentDescription = if (open) "$title, terbuka" else "Buka $title"
            setOnClickListener { onToggle() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.forEach { row.addView(iconButton(it), LinearLayout.LayoutParams(dp(Space.TOUCH), dp(Space.TOUCH))) }
        panel.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    fun text(value: String, muted: Boolean = true) = TextView(context).apply {
        text = value
        textSize = 13f
        tag = if (muted) "vt:text.muted" else "vt:text"
        setPadding(dp(4), dp(8), dp(4), dp(2))
    }.also { panel.addView(it) }

    fun chip(c: Chip) = TextView(context).apply {
        text = c.label
        tag = "vt:key"
        isSelected = c.selected
        gravity = Gravity.CENTER
        minHeight = dp(Space.TOUCH)
        minWidth = dp(56)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { c.action() }
    }

    fun chips(items: List<Chip>, into: LinearLayout = panel) {
        val line = LinearLayout(context)
        items.forEach { c ->
            line.addView(chip(c), LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(3), dp(6), dp(3)) })
        }
        into.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(line)
        })
    }

    /** Baris tombol sama lebar tanpa gulir; "vt:seg" untuk pemilih bersegmen, "vt:key" untuk aksi. */
    fun bar(items: List<Chip>, style: String = "vt:key", into: LinearLayout = panel) {
        val row = LinearLayout(context)
        items.forEach { c ->
            val view = chip(c).apply { tag = style; textSize = 12f; maxLines = 2; minWidth = 0; setPadding(dp(2), dp(4), dp(2), dp(4)) }
            row.addView(view, margins(0, -1, 1f))
        }
        if (style == "vt:seg") {
            row.tag = "vt:well"
            row.setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        into.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    fun chips(vararg items: Chip) = chips(items.toList())
    /** Wadah yang sedang diisi (panel atau kartu). */
    val body get() = panel

    /** Chip terbungkus per [perRow] kolom sama lebar, tanpa gulir horizontal. */
    fun wrap(items: List<Chip>, perRow: Int = 4) = items.chunked(perRow).forEach { part ->
        val row = LinearLayout(context)
        part.forEach { c ->
            val view = chip(c).apply { setPadding(dp(2), 0, dp(2), 0); maxLines = 1; gravity = Gravity.CENTER }
            row.addView(view, margins(0, -2, 1f))
        }
        repeat(perRow - part.size) { row.addView(View(context), margins(0, 1, 1f)) }
        panel.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    private fun margins(width: Int, height: Int, weight: Float = 0f) =
        LinearLayout.LayoutParams(width, height, weight).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }

    private fun iconButton(a: HeaderAction) = com.vails.core.ui.IconChip(context).apply {
        setIconRes(a.icon, a.description)
        tag = "vt:text"
        isEnabled = a.enabled
        alpha = if (a.enabled) 1f else .4f
        setOnClickListener { a.action() }
    }

    /** Judul bagian dengan tombol ikon di kanan. */
    fun header(title: String, actions: List<HeaderAction> = emptyList()) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        row.addView(TextView(context).apply {
            text = title; textSize = 16f; tag = "vt:text"; setPadding(dp(4), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        actions.forEach { row.addView(iconButton(it), LinearLayout.LayoutParams(dp(48), dp(48))) }
        panel.addView(row, LinearLayout.LayoutParams(-1, -2))
    }

    /** Grid selebar panel, tanpa gulir horizontal. */
    fun tiles(items: List<Tile>, minCellDp: Int = 96, max: Int = 3) {
        val px = cardWidth.takeIf { it > 0 } ?: panel.width.takeIf { it > 0 } ?: dp(context.resources.configuration.screenWidthDp - 40)
        val columns = KitSpec.columns((px / context.resources.displayMetrics.density).toInt(), minCellDp, max)
        val tint = com.vails.core.theme.ThemeManager.current.colors.primary
        val onTint = com.vails.core.theme.ThemeManager.current.colors.onPrimary
        items.chunked(columns).forEach { part ->
            val row = LinearLayout(context)
            part.forEach { t ->
                row.addView(TextView(context).apply {
                    text = t.label
                    textSize = 12f
                    maxLines = 2
                    gravity = Gravity.CENTER
                    tag = "vt:key"
                    isSelected = t.selected
                    minHeight = dp(56)
                    setPadding(dp(6), dp(8), dp(6), dp(8))
                    compoundDrawablePadding = dp(4)
                    t.art?.setTint(if (t.selected) onTint else tint)
                    setCompoundDrawablesWithIntrinsicBounds(null, t.art, null, null)
                    setOnClickListener { t.action() }
                }, margins(0, -1, 1f))
            }
            repeat(columns - part.size) { row.addView(View(context), margins(0, 1, 1f)) }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    /** Kartu satu parameter: nama, nilai, tombol kembali ke [neutral], slider. Lepas = satu langkah undo. */
    fun adjust(label: String, min: Float, max: Float, value: Float, neutral: Float, format: (Float) -> String,
               preview: (Float) -> Unit, commit: (Float) -> Unit) {
        val steps = 1000
        fun at(p: Int) = min + (max - min) * p / steps
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            tag = "vt:raised"
            setPadding(dp(12), dp(4), dp(8), dp(8))
        }
        val number = TextView(context).apply { text = format(value); textSize = 13f; tag = "vt:text.muted vt:font.mono" }
        val head = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(TextView(context).apply { text = label; textSize = 14f; tag = "vt:text" }, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(number)
        head.addView(iconButton(HeaderAction(com.vails.core.R.drawable.ic_reset, "Reset $label", kotlin.math.abs(value - neutral) > .001f) {
            commit(neutral)
        }), LinearLayout.LayoutParams(dp(40), dp(40)))
        card.addView(head)
        card.addView(SeekBar(context).apply {
            this.max = steps
            tag = "vt:seek"
            contentDescription = label
            progress = ((value - min) / (max - min) * steps).toInt().coerceIn(0, steps)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) {
                    if (!user) return
                    number.text = format(at(p))
                    preview(at(p))
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) = commit(at(b.progress))
            })
        }, LinearLayout.LayoutParams(-1, dp(40)))
        panel.addView(card, margins(-1, -2))
    }

    /** View yang dipakai ulang antar-rebuild (mis. FilterStrip) bisa masih menempel di kartu lama. */
    fun add(v: View) {
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        panel.addView(v, LinearLayout.LayoutParams(-1, -2))
    }

    /** Slider satu baris (nama, geser, nilai); perilaku preview/commit sama dengan [slider]. */
    fun compactSlider(label: String, min: Float, max: Float, value: Float, format: (Float) -> String,
                      preview: (Float) -> Unit = {}, commit: (Float) -> Unit) {
        val steps = 1000
        fun at(p: Int) = min + (max - min) * p / steps
        fun caption(value: String) = TextView(context).apply {
            text = value
            textSize = 12f
            maxLines = 1
            tag = "vt:text.muted"
        }
        val number = caption(format(value)).apply { gravity = Gravity.END }
        val seek = SeekBar(context).apply {
            this.max = steps
            tag = "vt:seek"
            contentDescription = label
            progress = if (max > min) ((value - min) / (max - min) * steps).toInt().coerceIn(0, steps) else 0
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) {
                    if (!user) return
                    number.text = format(at(p))
                    preview(at(p))
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) = commit(at(b.progress))
            })
        }
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(caption(label), LinearLayout.LayoutParams(dp(64), -2))
            addView(seek, LinearLayout.LayoutParams(0, -1, 1f))
            addView(number, LinearLayout.LayoutParams(dp(56), -2))
        }
        panel.addView(row, LinearLayout.LayoutParams(-1, dp(40)))
    }

    fun view(v: View, heightDp: Int) = panel.addView(v, LinearLayout.LayoutParams(-1, dp(heightDp)))

    /** [preview] saat digeser, [commit] saat dilepas: satu gerakan = satu langkah undo. */
    fun slider(label: String, min: Float, max: Float, value: Float, format: (Float) -> String,
               preview: (Float) -> Unit = {}, commit: (Float) -> Unit) {
        val caption = text("$label ${format(value)}")
        val steps = 1000
        fun at(p: Int) = min + (max - min) * p / steps
        panel.addView(SeekBar(context).apply {
            this.max = steps
            tag = "vt:seek"
            progress = ((value - min) / (max - min) * steps).toInt().coerceIn(0, steps)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, p: Int, user: Boolean) {
                    if (!user) return
                    caption.text = "$label ${format(at(p))}"
                    preview(at(p))
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) = commit(at(b.progress))
            })
        }, LinearLayout.LayoutParams(-1, dp(36)))
    }

    /** Trim & pemutaran rentang; dipakai Simple dan Timeline. */
    fun trim(host: EditorHost) {
        val session = host.session
        if (!session.isTimed) return
        val length = session.durationMs.toFloat()
        val clock = { v: Float -> TimeFormat.clock(v.toLong()) }
        compactSlider("Awal", 0f, length, session.engine.state.inMs.toFloat(), clock) { host.edit(session.engine.state.withIn(it.toLong(), session.durationMs)) }
        compactSlider("Akhir", 0f, length, session.endMs.toFloat(), clock) { host.edit(session.engine.state.withOut(it.toLong(), session.durationMs)) }
        chips(Chip("Putar rentang") { host.play() }, Chip("Jeda") { host.pause() })
    }
}
