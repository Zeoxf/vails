package com.vails.core.viewer

import android.content.Context
import android.graphics.Bitmap
import com.vails.contract.AssetKind
import com.vails.contract.MediaAsset
import com.vails.contract.TimeFormat
import com.vails.contract.VailsFiles
import com.vails.core.library.AssetRecord
import com.vails.core.library.FrameBookmark
import com.vails.core.library.Library
import java.io.File
import java.util.UUID

/** Menyimpan hasil capture (PNG) + thumbnail (JPEG), mendaftarkannya sebagai aset foto, dan membuat bookmark filmstrip. */
object FrameCapture {
    private const val THUMB_H = 192

    /** Di bawah downloadsDir agar bisa dibagikan lewat FileProvider (VailsFiles.uriFor). */
    fun captureDir(context: Context) = File(VailsFiles.downloadsDir(context), "captures").also { it.mkdirs() }

    private fun thumbDir(context: Context) = File(VailsFiles.libraryDir(context), "thumbs").also { it.mkdirs() }

    /** Simpan [bmp] sebagai capture untuk [parent] pada [positionMs]. Panggil dari thread kerja. */
    fun save(context: Context, parent: MediaAsset, positionMs: Long, bmp: Bitmap, now: Long = System.currentTimeMillis()): FrameBookmark {
        val uid = UUID.randomUUID().toString().take(8)
        val safe = parent.title.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40).ifEmpty { "media" }
        val png = File(captureDir(context), "${safe}_${TimeFormat.clock(positionMs).replace(':', '-')}_$uid.png")
        png.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val ratio = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
        val thumbBmp = Bitmap.createScaledBitmap(bmp, (THUMB_H * ratio).toInt().coerceAtLeast(1), THUMB_H, true)
        val thumb = File(thumbDir(context), "${parent.id.hashCode().toUInt().toString(16)}_$uid.jpg")
        thumb.outputStream().use { thumbBmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        if (thumbBmp !== bmp) thumbBmp.recycle()

        val label = if (parent.kind == AssetKind.PHOTO) "Screenshot" else "Frame @ " + TimeFormat.clock(positionMs)
        val capAsset = MediaAsset(
            id = "cap-$uid",
            uri = VailsFiles.uriFor(context, png).toString(),
            mimeType = "image/png",
            kind = AssetKind.PHOTO,
            title = "Capture · ${parent.title}",
            caption = "$label dari \"${parent.title}\"",
            sizeBytes = png.length(),
            capturedAt = now,
        )
        Library.index.put(AssetRecord(capAsset))
        val bm = FrameBookmark(
            id = "bm-$uid", assetId = parent.id, positionMs = positionMs, label = label,
            capturePath = png.absolutePath, thumbPath = thumb.absolutePath, captureAssetId = capAsset.id, createdAt = now,
        )
        Library.bookmarks.add(bm)
        return bm
    }

    /** Bookmark waktu saja (tanpa gambar). */
    fun bookmark(parent: MediaAsset, positionMs: Long, now: Long = System.currentTimeMillis()): FrameBookmark {
        val bm = FrameBookmark(
            id = "bm-" + UUID.randomUUID().toString().take(8), assetId = parent.id, positionMs = positionMs,
            label = "Bookmark @ " + TimeFormat.clock(positionMs), createdAt = now,
        )
        Library.bookmarks.add(bm)
        return bm
    }
}
