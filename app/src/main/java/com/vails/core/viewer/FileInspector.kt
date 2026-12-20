package com.vails.core.viewer

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.AssetKind
import com.vails.contract.LogSanitizer
import com.vails.contract.MediaAsset
import com.vails.contract.ModuleRouter
import com.vails.contract.RedactionOptions
import com.vails.contract.Redactor
import com.vails.contract.TimeFormat
import com.vails.core.library.Library
import com.vails.core.theme.ThemeApplier
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * File Inspector: detail teknis, caption penuh, link asal, SHA-256, dan salin cepat per baris.
 * Sejak 1.1.15 hanya membangun isi (View); wadahnya adalah [com.vails.core.viewer.sheet.InspectorSheet].
 * Saat "Redaksi" aktif, link sumber, @handle, dan path perangkat disamarkan di tampilan DAN di hasil salin.
 */
class FileInspector(private val activity: Activity) {

    private data class Row(val label: String, val value: String, val mono: Boolean = false, val group: String = "Berkas")

    private var worker = Executors.newSingleThreadExecutor()
    @Volatile private var shaResult: String? = null
    @Volatile private var shaBusy = false
    @Volatile private var alive = false

    /** Dipanggil saat sheet ditutup: hentikan pekerjaan latar (hash, probe). */
    fun dispose() {
        alive = false
        worker.shutdownNow()
    }

    fun buildView(
        asset: MediaAsset,
        redact: Boolean,
        onRedactChanged: (Boolean) -> Unit,
        onHandoff: ((ModuleRouter.HandoffTarget) -> Unit)? = null,
    ): View {
        worker = Executors.newSingleThreadExecutor()
        alive = true
        var redactOn = redact
        shaResult = asset.sha256
        var probe = ProbeInfo()
        val prefs = activity.getSharedPreferences("viewer_glass", Context.MODE_PRIVATE)
        var cardMode = prefs.getBoolean(KEY_CARDS, false)
        val t = ThemeManager.current
        val ctx: Context = activity

        val outer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(ctx, 16)
            setPadding(p, Ui.dp(ctx, 4), p, p)
        }
        val header = TextView(ctx).apply {
            text = "Inspector"
            textSize = 20f
            setTextColor(t.colors.onBackground)
            setTypeface(t.typeface(ThemeApplier.Slot.DISPLAY), Typeface.BOLD)
        }
        val redactBox = CheckBox(ctx).apply {
            text = "Redaksi (samarkan sumber, @handle, path)"
            isChecked = redactOn
            setTextColor(t.colors.muted)
        }
        val modeBar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        val modeTable = TextView(ctx)
        val modeCards = TextView(ctx)
        for (b in listOf(modeTable, modeCards)) {
            b.gravity = Gravity.CENTER
            b.textSize = 13f
            b.minHeight = Ui.dp(ctx, 48)
            b.minWidth = Ui.dp(ctx, 64)
            b.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 6), Ui.dp(ctx, 12), Ui.dp(ctx, 6))
            modeBar.addView(b)
        }
        modeTable.text = "Tabel"; modeCards.text = "Kartu"
        val handoff = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply { addView(list) }
        val copyAll = TextView(ctx).apply {
            text = "Salin semua (tersanitasi)"
            gravity = Gravity.CENTER
            val p = Ui.dp(ctx, 12)
            setPadding(p, p, p, p)
            background = t.buttonGhost()
            setTextColor(t.colors.accent)
        }
        outer.addView(header)
        outer.addView(redactBox)
        outer.addView(modeBar)
        outer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        outer.addView(handoff)
        outer.addView(copyAll)

        fun opts() = RedactionOptions(hideSourceUrl = redactOn, hideHandles = redactOn, hidePrivateNotes = redactOn)

        fun rows(): List<Row> {
            val o = opts()
            val a = Redactor.asset(asset, o)
            val src = if (asset.sourceUrl == null) "—" else if (redactOn) Redactor.URL_MASK else asset.sourceUrl!!
            val res = if (probe.width > 0 && probe.height > 0) {
                "${probe.width}×${probe.height}" + if (probe.fps > 0f) " · " + fpsText(probe.fps) else ""
            } else "—"
            val dur = if (asset.durationMs > 0) TimeFormat.clock(asset.durationMs) else if (probe.durationMs > 0) TimeFormat.clock(probe.durationMs) else "—"
            val uriText = if (redactOn) LogSanitizer.sanitize(asset.uri) else asset.uri
            return listOf(
                Row("Judul", a.title),
                Row("Jenis", asset.kind.label),
                Row("MIME", asset.mimeType, mono = true),
                Row("Ukuran", if (asset.sizeBytes > 0) "${MediaRepository.formatSize(asset.sizeBytes)} (${asset.sizeBytes} B)" else "—"),
                Row("Durasi", dur, group = "Media"),
                Row(if (asset.kind == AssetKind.VIDEO) "Resolusi · FPS" else "Resolusi", res, group = "Media"),
                Row("Bitrate", if (probe.bitrate > 0) "${probe.bitrate / 1000} kbps" else "—", group = "Media"),
                Row("Caption", a.caption.ifBlank { "—" }),
                Row("Link asal", src, mono = true),
                Row("Provider", asset.providerUsed ?: "—"),
                Row("SHA-256", shaResult ?: if (shaBusy) "menghitung…" else "(belum dihitung)", mono = true, group = "Integritas"),
                Row("URI", uriText, mono = true),
                Row("Diambil", if (asset.capturedAt > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(asset.capturedAt)) else "—"),
                Row("Catatan terkait", Library.notes.countForAsset(asset.id).toString(), group = "Integritas"),
            )
        }

        fun copy(label: String, text: String) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(activity, "$label disalin", Toast.LENGTH_SHORT).show()
        }

        var rerender: () -> Unit = {}

        /** SHA-256 dipotong tengah dengan ellipsis di tampilan; salinan tetap utuh. */
        fun shown(r: Row): String =
            if (r.label == "SHA-256" && r.value.length > 20 && !r.value.startsWith("(") && r.value != "menghitung…")
                r.value.take(8) + "…" + r.value.takeLast(8) else r.value

        fun valueView(r: Row, tt: ThemeApplier): TextView = TextView(ctx).apply {
            text = shown(r)
            textSize = 14f
            setTextColor(tt.colors.onBackground)
            setTypeface(tt.typeface(if (r.mono) ThemeApplier.Slot.MONO else ThemeApplier.Slot.BODY))
            contentDescription = r.label + ": " + r.value + ". Tahan untuk menyalin"
            setOnLongClickListener { copy(r.label, r.value); true }   // tahan nilai = salin
        }

        fun shaAction(r: Row, tt: ThemeApplier): TextView? {
            if (r.label != "SHA-256" || shaResult != null || shaBusy) return null
            return TextView(ctx).apply {
                text = "Hitung"
                textSize = 12f
                minHeight = Ui.dp(ctx, 48)
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(tt.colors.accent)
                setPadding(0, Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 2))
                setOnClickListener {
                    shaBusy = true
                    rerender()
                    worker.execute {
                        val h = MediaProbe.sha256(ctx, Uri.parse(asset.uri)) { !alive }
                        shaResult = h
                        shaBusy = false
                        activity.runOnUiThread { if (alive) rerender() }
                    }
                }
            }
        }

        fun renderTable(all: List<Row>, tt: ThemeApplier) {
            val p = Ui.dp(ctx, 12)
            val box = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                background = tt.tableContainer()
                setPadding(Ui.dp(ctx, 1), Ui.dp(ctx, 1), Ui.dp(ctx, 1), Ui.dp(ctx, 1))
            }
            val head = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                background = tt.tableHeader()
                setPadding(p, Ui.dp(ctx, 10), p, Ui.dp(ctx, 10))
            }
            for ((k, label) in listOf("Properti", "Nilai").withIndex()) {
                head.addView(TextView(ctx).apply {
                    text = label
                    textSize = 12f
                    setTextColor(tt.colors.onBackground)
                    setTypeface(tt.typeface(ThemeApplier.Slot.DISPLAY), Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, if (k == 0) 0.38f else 0.62f))
            }
            box.addView(head)
            all.forEachIndexed { idx, r ->
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    background = tt.tableRow(idx, idx == all.lastIndex)
                    setPadding(p, Ui.dp(ctx, 10), p, Ui.dp(ctx, 10))
                }
                row.addView(TextView(ctx).apply {
                    text = r.label
                    textSize = 12f
                    setTextColor(tt.colors.muted)
                    setTypeface(tt.typeface(ThemeApplier.Slot.BODY))
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.38f))
                val right = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                right.addView(valueView(r, tt))
                shaAction(r, tt)?.let { right.addView(it) }
                row.addView(right, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.62f))
                box.addView(row)
            }
            list.addView(box)
        }

        fun renderCards(all: List<Row>, tt: ThemeApplier) {
            for (group in listOf("Berkas", "Media", "Integritas")) {
                val rs = all.filter { it.group == group }
                if (rs.isEmpty()) continue
                list.addView(TextView(ctx).apply {
                    text = group
                    textSize = 13f
                    setTextColor(tt.colors.muted)
                    setTypeface(tt.typeface(ThemeApplier.Slot.DISPLAY))
                    setPadding(Ui.dp(ctx, 4), Ui.dp(ctx, 10), 0, Ui.dp(ctx, 4))
                })
                val card = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    background = tt.card(16f)
                    val p = Ui.dp(ctx, 12)
                    setPadding(p, p, p, p)
                }
                for (r in rs) {
                    card.addView(TextView(ctx).apply {
                        text = r.label
                        textSize = 11f
                        setTextColor(tt.colors.muted)
                        setPadding(0, Ui.dp(ctx, 6), 0, 0)
                    })
                    card.addView(valueView(r, tt))
                    shaAction(r, tt)?.let { card.addView(it) }
                }
                list.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }

        fun render() {
            list.removeAllViews()
            val tt = ThemeManager.current
            // tombol mode: yang aktif = primer, lainnya ghost
            modeTable.background = if (!cardMode) tt.buttonPrimary() else tt.buttonGhost()
            modeTable.setTextColor(if (!cardMode) tt.colors.onPrimary else tt.colors.accent)
            modeCards.background = if (cardMode) tt.buttonPrimary() else tt.buttonGhost()
            modeCards.setTextColor(if (cardMode) tt.colors.onPrimary else tt.colors.accent)
            val all = rows()
            if (cardMode) renderCards(all, tt) else renderTable(all, tt)
        }
        rerender = { render() }

        modeTable.setOnClickListener { cardMode = false; prefs.edit().putBoolean(KEY_CARDS, false).apply(); render() }
        modeCards.setOnClickListener { cardMode = true; prefs.edit().putBoolean(KEY_CARDS, true).apply(); render() }

        // handoff: Viewer tidak mengimpor features/*; hasil ditampilkan oleh pemanggil (Ui.report)
        if (onHandoff != null) {
            for ((label, target) in listOf(
                "Bagikan" to ModuleRouter.HandoffTarget.SHARE,
                "Konversi" to ModuleRouter.HandoffTarget.CONVERTER,
                "Edit" to ModuleRouter.HandoffTarget.EDITOR,
                "Art" to ModuleRouter.HandoffTarget.ART,
            )) {
                handoff.addView(TextView(ctx).apply {
                    text = label
                    textSize = 13f
                    gravity = Gravity.CENTER
                    minHeight = Ui.dp(ctx, 48)
                    minWidth = Ui.dp(ctx, 48)
                    setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 8), Ui.dp(ctx, 12), Ui.dp(ctx, 8))
                    background = t.chip()
                    setTextColor(t.chipTextColors())
                    setOnClickListener { onHandoff(target) }
                })
            }
        }

        redactBox.setOnCheckedChangeListener { _, on ->
            redactOn = on
            onRedactChanged(on)
            render()
        }
        copyAll.setOnClickListener {
            val text = rows().joinToString("\n") { "${it.label}: ${it.value}" }
            copy("Inspector", LogSanitizer.sanitize(text))
        }

        render()
        worker.execute {
            val p = MediaProbe.probe(ctx, asset)
            activity.runOnUiThread { if (alive) { probe = p; render() } }
        }
        return outer
    }

    private fun fpsText(f: Float): String =
        if (kotlin.math.abs(f - f.toInt()) < 0.05f) f.toInt().toString() else String.format(Locale.US, "%.2f", f)

    companion object {
        private const val KEY_CARDS = "inspector_cards"
    }
}
