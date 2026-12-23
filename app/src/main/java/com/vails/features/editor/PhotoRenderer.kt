package com.vails.features.editor

import android.content.Context
import android.graphics.*
import android.net.Uri

/** Menjalankan [RenderGraph] di atas Bitmap. Aman dipanggil dari thread ekspor maupun UI. */
class PhotoRenderer(private val context: Context) {
    private var overlayCache: Pair<String, Bitmap?> = "" to null
    private var lutCache: Pair<String, CubeLut?> = "" to null

    @Synchronized
    fun lut(uri: String): CubeLut? {
        if (lutCache.first != uri) lutCache = uri to runCatching {
            context.contentResolver.openInputStream(Uri.parse(uri))!!.bufferedReader().use { CubeLut.parse(it.readText()) }
        }.getOrNull()
        return lutCache.second
    }

    @Synchronized
    fun overlay(uri: String): Bitmap? {
        if (overlayCache.first != uri) overlayCache = uri to runCatching {
            val o = BitmapFactory.Options().apply { inSampleSize = 2 }
            context.contentResolver.openInputStream(Uri.parse(uri))!!.use { BitmapFactory.decodeStream(it, null, o) }
        }.getOrNull()
        return overlayCache.second
    }

    @Synchronized
    fun render(src: Bitmap, state: EditState, timeMs: Long): Bitmap {
        var turned = src
        var out = src
        for (node in RenderGraph.build(state, timeMs)) when (node) {
            is RenderNode.Transform -> {
                if (node.rotation != 0) turned = Bitmap.createBitmap(src, 0, 0, src.width, src.height,
                    Matrix().apply { postRotate(node.rotation.toFloat()) }, true)
                val (w, h) = state.cropSize(turned.width, turned.height)
                out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            }
            is RenderNode.Color -> Canvas(out).drawBitmap(turned, (out.width - turned.width) / 2f, (out.height - turned.height) / 2f,
                Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = ColorMatrixColorFilter(state.matrix(node.timeMs)) })
            is RenderNode.Lut -> lut(node.uri)?.let { l ->
                val px = IntArray(out.width * out.height)
                out.getPixels(px, 0, out.width, 0, 0, out.width, out.height)
                for (i in px.indices) px[i] = l.apply(px[i])
                out.setPixels(px, 0, out.width, 0, 0, out.width, out.height)
            }
            is RenderNode.Effect -> {
                val w = out.width; val h = out.height
                val px = IntArray(w * h)
                out.getPixels(px, 0, w, 0, 0, w, h)
                if (node.fx.type == FxStack.BLUR) PixelFx.blur(px, w, h, FxStack.sigma(node.amount, minOf(w, h)))
                else PixelFx.sharpen(px, w, h, FxStack.unsharp(node.amount))
                out.setPixels(px, 0, w, 0, 0, w, h)
            }
            is RenderNode.Overlay -> overlay(node.uri)?.let { drawOverlay(out, it, node) }
            RenderNode.Vignette -> {
                val w = out.width; val h = out.height
                Canvas(out).drawPaint(Paint().apply {
                    shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * .7f,
                        intArrayOf(0, 0, 0xB0000000.toInt()), floatArrayOf(0f, .6f, 1f), Shader.TileMode.CLAMP)
                })
            }
        }
        return out
    }

    private fun drawOverlay(out: Bitmap, top: Bitmap, node: RenderNode.Overlay) {
        val layer = OverlayLayer.build(top, out.width, out.height, node.blend, node.mask, node.opacity)
        Canvas(out).drawBitmap(layer, 0f, 0f, Paint().apply {
            xfermode = when (node.blend) {
                "multiply" -> PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
                "screen" -> PorterDuffXfermode(PorterDuff.Mode.SCREEN)
                else -> null
            }
        })
        layer.recycle()
    }
}
