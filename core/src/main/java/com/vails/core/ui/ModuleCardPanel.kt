package com.vails.core.ui

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.vails.contract.ModuleId
import com.vails.contract.ModuleRouter
import com.vails.contract.ModuleStatus
import com.vails.core.R

/**
 * Kartu untuk modul aktif yang tidak tampil inline di beranda (Viewer, Converter, Editor, Art).
 * Hanya menampilkan ringkasan; peluncuran modul diserahkan ke [onOpen] (MainActivity -> ModuleRouter),
 * sehingga kelas ini tidak mengenal kelas di features/.
 */
class ModuleCardPanel(
    private val activity: Activity,
    private val onOpen: (ModuleId) -> Unit,
) {
    val root: View = LayoutInflater.from(activity).inflate(R.layout.view_module_card, null, false)

    private val tvTitle: TextView = root.findViewById(R.id.tvCardTitle)
    private val tvDesc: TextView = root.findViewById(R.id.tvCardDesc)
    private val tvStatus: TextView = root.findViewById(R.id.tvCardStatus)
    private val tvMode: TextView = root.findViewById(R.id.tvCardMode)
    private val btnOpen: Button = root.findViewById(R.id.btnCardOpen)

    private var module: ModuleId = ModuleId.VIEWER

    var onDiagnose: (ModuleId) -> Unit = {}

    init {
        (btnOpen.parent as android.view.ViewGroup).addView(Ui.button(activity, "Diagnostik") { onDiagnose(module) }.apply {
            background = null
            isAllCaps = false
            setTextColor(activity.getColor(com.vails.core.R.color.vails_muted))
        })
        btnOpen.setOnClickListener { onOpen(module) }
    }

    fun bind(module: ModuleId, status: ModuleStatus, statusColor: Int, mode: ModuleRouter.Mode) {
        this.module = module
        tvTitle.text = module.displayName
        tvDesc.setText(descriptionOf(module))
        tvStatus.setTextColor(statusColor)
        tvStatus.text = "${activity.getString(R.string.card_status_label)}: ● ${status.label}"   // IconTextView
        tvMode.text = "${activity.getString(R.string.card_mode_label)}: ${mode.name.lowercase()}"
        btnOpen.text = if (status == ModuleStatus.NOT_INSTALLED) "Pasang / Impor Paket"
            else activity.getString(R.string.card_open_module, module.displayName)
    }

    private fun descriptionOf(module: ModuleId): Int = when (module) {
        ModuleId.DOWNLOADER -> R.string.desc_downloader
        ModuleId.VIEWER -> R.string.desc_viewer
        ModuleId.CONVERTER -> R.string.desc_converter
        ModuleId.EDITOR -> R.string.desc_editor
        ModuleId.ART -> R.string.desc_art
    }
}
