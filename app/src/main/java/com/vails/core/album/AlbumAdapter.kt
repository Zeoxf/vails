package com.vails.core.album

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.vails.contract.TimeFormat
import com.vails.core.R
import com.vails.core.theme.ThemeManager
import com.vails.core.ui.Redaction

/** Adapter dibuat ulang saat mode/tema berubah, jadi satu instance = satu layout. */
class AlbumAdapter(
    private val context: Context,
    private val mode: ViewMode,
    private val selected: Set<String>,
    private val columns: Int,
    private val cellWidth: Int,
    private val onClick: (AlbumItem, View) -> Unit,
    private val onLongClick: (AlbumItem) -> Unit,
) : BaseAdapter() {
    var items: List<AlbumItem> = emptyList()
        private set
    private val grid = mode.ordinal <= ViewMode.GRID6.ordinal
    private val dense = columns >= 5
    private fun px(dp: Int) = (dp * context.resources.displayMetrics.density).toInt()

    /** Diffing sederhana: tanpa perubahan data, tanpa gambar ulang. */
    fun submit(next: List<AlbumItem>) {
        if (next == items) return
        items = next
        notifyDataSetChanged()
    }

    // Satu baris daftar = [columns] kartu, sehingga panel kontrol bisa ikut tergulir sebagai header.
    override fun getCount() = (items.size + columns - 1) / columns
    override fun getItem(position: Int) = items[position * columns]
    override fun getItemId(position: Int) = position.toLong()
    override fun areAllItemsEnabled() = false
    override fun isEnabled(position: Int) = false

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val row = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
            val layout = if (grid) R.layout.item_album_card else R.layout.item_album_row
            repeat(columns) { n ->
                val card = LayoutInflater.from(context).inflate(layout, this, false)
                addView(card, LinearLayout.LayoutParams(0, -2, 1f).apply { if (n > 0) marginStart = if (grid) px(6) else 0 })
            }
        }
        row.setPadding(0, 0, 0, if (grid) px(6) else 0)
        for (n in 0 until columns) {
            val card = row.getChildAt(n)
            val index = position * columns + n
            card.visibility = if (index < items.size) View.VISIBLE else View.INVISIBLE
            if (index < items.size) bind(card, index)
        }
        return row
    }

    private fun bind(v: View, position: Int) {
        val item = items[position]
        v.setOnClickListener { onClick(item, v) }
        v.setOnLongClickListener { onLongClick(item); true }
        val a = item.asset
        val on = a.id in selected
        val signature = listOf(item, on, position % 2, position == count - 1, Redaction.active(context), ThemeManager.current)
        if (v.tag == signature) return
        v.tag = signature

        val t = ThemeManager.current
        val c = t.colors
        v.background = if (grid) t.card(16f) else t.tableRow(position, position == count - 1)
        // Pilihan: bingkai + ikon centang, tidak hanya warna.
        v.foreground = if (on) {
            val frame = android.graphics.drawable.GradientDrawable().apply {
                setColor((c.primary and 0x00FFFFFF) or 0x33000000)
                setStroke(px(2), c.primary)
                cornerRadius = if (grid) px(16).toFloat() else 0f
            }
            val check = context.getDrawable(R.drawable.ic_check_circle)!!.mutate().apply { setTint(c.primary) }
            android.graphics.drawable.LayerDrawable(arrayOf(frame, check)).apply {
                setLayerGravity(1, android.view.Gravity.TOP or android.view.Gravity.END)
                setLayerSize(1, px(22), px(22))
                setLayerInset(1, 0, px(4), px(4), 0)
            }
        } else null
        v.contentDescription = "${Redaction.mask(context, a.title)}${if (on) ", dipilih" else ""}"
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

        if (grid) {
            val pad = px(if (columns >= 4) 3 else 8)
            v.setPadding(pad, pad, pad, pad)
            v.findViewById<TextView>(R.id.albumTitle).apply { visibility = if (dense) View.GONE else View.VISIBLE; setLines(if (columns <= 3) 2 else 1) }
            v.findViewById<View>(R.id.albumKind).visibility = if (columns <= 3) View.VISIBLE else View.GONE
            // Berkas hilang tetap ditandai pada mode padat.
            v.findViewById<View>(R.id.albumFlags).visibility = if (columns <= 3 || item.missing) View.VISIBLE else View.GONE
            v.findViewById<View>(R.id.albumThumb).apply { layoutParams = layoutParams.also { it.height = (cellWidth - 2 * pad).coerceAtLeast(px(40)) } }
        }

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
    }
}
