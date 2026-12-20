package com.vails.core.viewer

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.vails.contract.LogSanitizer
import com.vails.contract.MediaAsset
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
 * Saat "Redaksi" aktif, link sumber, @handle, dan path perangkat disamarkan di tampilan DAN di hasil salin.
 */
class FileInspector(private val activity: Activity) {

    private data class Row(val label: String, val value: String, val mono: Boolean = false)

    private var worker = Executors.newSingleThreadExecutor()
    @Volatile private var shaResult: String? = null
    @Volatile private var shaBusy = false

    fun show(asset: MediaAsset, redact: Boolean, onRedactChanged: (Boolean) -> Unit) {
        worker = Executors.newSingleThreadExecutor()
        var redactOn = redact
        shaResult = asset.sha256
        var probe = ProbeInfo()
        val t = ThemeManager.current
        val ctx: Context = activity

        val dialog = Dialog(activity)
        val outer = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = t.card()
            val p = Ui.dp(ctx, 16)
            setPadding(p, p, p, p)
        }
        val header = TextView(ctx).apply {
            text = "File Inspector"
            textSize = 20f
            setTextColor(t.colors.onBackground)
            setTypeface(t.typeface(ThemeApplier.Slot.DISPLAY), Typeface.BOLD)
        }
        val redactBox = CheckBox(ctx).apply {
            text = "Redaksi (samarkan sumber, @handle, path)"
            isChecked = redactOn
            setTextColor(t.colors.muted)
        }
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
        outer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        outer.addView(copyAll)

        fun opts() = RedactionOptions(hideSourceUrl = redactOn, hideHandles = redactOn, hidePrivateNotes = redactOn)

        fun rows(): List<Row> {
            val o = opts()
            val a = Redactor.asset(asset, o)
            val src = if (asset.sourceUrl == null) "—" else if (redactOn) Redactor.URL_MASK else asset.sourceUrl!!
            val res = if (probe.width > 0 && probe.height > 0) "${probe.width}×${probe.height}" else "—"
            val dur = if (asset.durationMs > 0) TimeFormat.clock(asset.durationMs) else if (probe.durationMs > 0) TimeFormat.clock(probe.durationMs) else "—"
            val uriText = if (redactOn) LogSanitizer.sanitize(asset.uri) else asset.uri
            return listOf(
                Row("Judul", a.title),
                Row("Jenis", asset.kind.label),
                Row("MIME", asset.mimeType, mono = true),
                Row("Ukuran", if (asset.sizeBytes > 0) "${MediaRepository.formatSize(asset.sizeBytes)} (${asset.sizeBytes} B)" else "—"),
                Row("Durasi", dur),
                Row("Resolusi", res),
                Row("Bitrate", if (probe.bitrate > 0) "${probe.bitrate / 1000} kbps" else "—"),
                Row("Caption", a.caption.ifBlank { "—" }),
                Row("Link asal", src, mono = true),
                Row("Provider", asset.providerUsed ?: "—"),
                Row("SHA-256", shaResult ?: if (shaBusy) "menghitung…" else "(belum dihitung)", mono = true),
                Row("URI", uriText, mono = true),
                Row("Diambil", if (asset.capturedAt > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(asset.capturedAt)) else "—"),
                Row("Catatan terkait", Library.notes.countForAsset(asset.id).toString()),
            )
        }

        fun copy(label: String, text: String) {
            val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
            Toast.makeText(activity, "$label disalin", Toast.LENGTH_SHORT).show()
        }

        fun render() {
            list.removeAllViews()
            val tt = ThemeManager.current
            for (r in rows()) {
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, Ui.dp(ctx, 6), 0, Ui.dp(ctx, 6))
                }
                row.addView(TextView(ctx).apply {
                    text = r.label
                    textSize = 11f
                    setTextColor(tt.colors.muted)
                })
                row.addView(TextView(ctx).apply {
                    text = r.value
                    textSize = 14f
                    setTextColor(tt.colors.onBackground)
                    setTextIsSelectable(true)
                    setTypeface(tt.typeface(if (r.mono) ThemeApplier.Slot.MONO else ThemeApplier.Slot.BODY))
                })
                val actions = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                if (r.value != "—" && !r.value.startsWith("(") && r.value != "menghitung…") {
                    actions.addView(TextView(ctx).apply {
                        text = "Salin"
                        textSize = 12f
                        setTextColor(tt.colors.accent)
                        setPadding(0, Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 2))
                        setOnClickListener { copy(r.label, r.value) }
                    })
                }
                if (r.label == "SHA-256" && shaResult == null && !shaBusy) {
                    actions.addView(TextView(ctx).apply {
                        text = "Hitung"
                        textSize = 12f
                        setTextColor(tt.colors.accent)
                        setPadding(0, Ui.dp(ctx, 2), Ui.dp(ctx, 16), Ui.dp(ctx, 2))
                        setOnClickListener {
                            shaBusy = true
                            render()
                            worker.execute {
                                val h = MediaProbe.sha256(ctx, Uri.parse(asset.uri)) { !dialog.isShowing }
                                shaResult = h
                                shaBusy = false
                                activity.runOnUiThread { if (dialog.isShowing) render() }
                            }
                        }
                    })
                }
                row.addView(actions)
                list.addView(row)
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
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(outer)
        dialog.setOnDismissListener { worker.shutdownNow() }
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.92f).toInt(),
            (activity.resources.displayMetrics.heightPixels * 0.8f).toInt(),
        )
        dialog.window?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
        dialog.show()

        worker.execute {
            val p = MediaProbe.probe(ctx, asset)
            activity.runOnUiThread { if (dialog.isShowing) { probe = p; render() } }
        }
    }
}
