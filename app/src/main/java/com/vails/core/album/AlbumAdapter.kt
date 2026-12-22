package com.vails.core.album

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import com.vails.contract.TimeFormat
import com.vails.core.R
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Redaction

/** Adapter dibuat ulang saat mode/tema berubah, jadi satu instance = satu layout. */
class AlbumAdapter(private val context: Context, private val mode: ViewMode, private val selected: Set<String>) : BaseAdapter() {
    var items: List<AlbumItem> = emptyList()
        private set

    /** Diffing sederhana: tanpa perubahan data, tanpa gambar ulang. */
    fun submit(next: List<AlbumItem>) {
        if (next == items) return
        items = next
        notifyDataSetChanged()
    }

    override fun getCount() = items.size
    override fun getItem(position: Int) = items[position]
    override fun hasStableIds() = true
    override fun getItemId(position: Int) =
        items[position].asset.id.fold(1125899906842597L) { h, ch -> h * 31 + ch.code }

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val grid = mode == ViewMode.GRID2 || mode == ViewMode.GRID3
        val v = convertView ?: LayoutInflater.from(context)
            .inflate(if (grid) R.layout.item_album_card else R.layout.item_album_row, parent, false)
        val item = items[position]
        val a = item.asset
        val on = a.id in selected
        val signature = listOf(item, on, position % 2, position == count - 1, Redaction.active(context), ThemeManager.current)
        if (v.tag == signature) return v
        v.tag = signature

        val t = ThemeManager.current
        val c = t.colors
        v.background = if (grid) t.card(16f) else t.tableRow(position, position == count - 1)
        v.foreground = if (on) android.graphics.drawable.GradientDrawable().apply {
            val density = context.resources.displayMetrics.density
            setColor((c.primary and 0x00FFFFFF) or 0x33000000)
            setStroke((2 * density).toInt(), c.primary)
            cornerRadius = if (grid) 16 * density else 0f
        } else null

        val kind = if (a.durationMs > 0) "${a.kind.label} · ${TimeFormat.clock(a.durationMs)}" else a.kind.label
        val flags = listOfNotNull(
            "HILANG".takeIf { item.missing }, "PIN".takeIf { item.pinned },
            "${item.noteCount}N".takeIf { item.noteCount > 0 }, "${item.markCount}B".takeIf { item.markCount > 0 },
        ).joinToString(" · ")
        fun text(id: Int, value: CharSequence, color: Int) = v.findViewById<TextView>(id).apply {
            text = value
            setTextColor(color)
        }
        text(R.id.albumTitle, (if (on) "✓ " else "") + Redaction.mask(context, a.title), c.onBackground)
        // Tabel: kolom judul | tipe/durasi | status. List & grid: dua badge.
        text(R.id.albumKind, kind, c.muted)
        text(R.id.albumFlags, flags, if (item.missing) 0xFFFBBF24.toInt() else c.accent)

        v.findViewById<ImageView>(R.id.albumThumb)?.let { img ->
            img.transitionName = com.vails.core.viewer.StageTransition.name(a.id)
            if (mode == ViewMode.TABLE) img.visibility = View.GONE
            else {
                img.setBackgroundColor(c.surfaceHigh)
                // Grid: video mengisi bingkai; foto & sampul audio tampil utuh.
                img.scaleType = if (grid && a.kind != com.vails.contract.AssetKind.VIDEO) ImageView.ScaleType.FIT_CENTER
                else ImageView.ScaleType.CENTER_CROP
                if (item.missing) { img.tag = null; img.setImageDrawable(null) } else Thumbs.bind(img, a)
            }
        }
        return v
    }
}
