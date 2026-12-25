package com.vails.core.library

/** Konteks sekali pakai dari pemanggil ke Viewer: urutan daftar yang terlihat dan titik asal transisi. */
object ViewerQueue {
    data class Request(val ids: List<String>, val originX: Float, val originY: Float)

    private var pending: Request? = null

    fun offer(request: Request) { pending = request }

    /** Hanya berlaku bila memuat aset yang dibuka; selalu dikosongkan agar tidak basi. */
    fun take(assetId: String): Request? = pending?.takeIf { assetId in it.ids }.also { pending = null }
}
