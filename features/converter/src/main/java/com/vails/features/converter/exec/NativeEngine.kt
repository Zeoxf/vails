package com.vails.features.converter.exec

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import com.vails.contract.ConverterRules
import com.vails.contract.MediaGroup
import com.vails.features.converter.probe.ExecutionTier
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Jalur cepat bawaan: foto, teks, dan bundel ZIP. Audio bawaan masih stub. */
class NativeEngine : ConversionEngine {
    override val tier = ExecutionTier.NATIVE

    override fun run(ctx: EngineContext) {
        val target = ctx.preset.targetExt.lowercase()
        val first = ctx.inputs.first()
        when {
            target == "zip" -> bundle(ctx)
            first.group == MediaGroup.PHOTO -> photo(ctx, first, target)
            first.group == MediaGroup.TEXT -> copy(ctx, first)
            target in setOf("m4a", "aac", "wav") && (first.group == MediaGroup.AUDIO || first.group == MediaGroup.VIDEO) -> {
                val inUs = (ctx.clipInMs ?: 0L) * 1000
                val outUs = (ctx.clipOutMs ?: 0L) * 1000
                when (target) {
                    "wav" -> NativeAudio.toWav(ctx, inUs, outUs)
                    "aac" -> NativeAudio.toAac(ctx, inUs, outUs, adts = true)
                    else -> NativeAudio.toAac(ctx, inUs, outUs, adts = false)
                }
                ctx.log("Audio → $target${if (inUs > 0 || outUs > 0) " (klip)" else ""}")
            }
            else -> throw EngineFailure("Encoder bawaan untuk ${first.group.name.lowercase()} → $target belum tersedia (butuh FFmpeg)")
        }
    }

    private fun copy(ctx: EngineContext, input: com.vails.features.converter.probe.ProbeResult) {
        val stream = ctx.context.contentResolver.openInputStream(input.uri) ?: throw EngineFailure("Berkas tidak bisa dibuka", true)
        stream.use { src ->
            FileOutputStream(ctx.part).use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    ctx.control.checkpoint()
                    val n = src.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                }
            }
        }
    }

    private fun photo(ctx: EngineContext, input: com.vails.features.converter.probe.ProbeResult, target: String) {
        val resolver = ctx.context.contentResolver
        val maxEdge = ctx.preset.params["maxEdge"]?.toIntOrNull()
        val quality = (ctx.preset.params["quality"]?.toIntOrNull() ?: 90).coerceIn(1, 100)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(input.uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0) throw EngineFailure("Gambar tidak bisa dibaca")
        ctx.control.checkpoint()

        var sample = 1
        if (maxEdge != null) while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxEdge) sample *= 2
        var bmp = resolver.openInputStream(input.uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw EngineFailure("Gambar tidak bisa didekode", true)
        ctx.control.checkpoint()

        val rotation = try {
            resolver.openInputStream(input.uri)?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) } ?: 1
        } catch (e: IOException) { 1 }
        val degrees = when (rotation) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        if (degrees != 0f) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(degrees) }, true)
        if (maxEdge != null && maxOf(bmp.width, bmp.height) > maxEdge) {
            val k = maxEdge.toFloat() / maxOf(bmp.width, bmp.height)
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt().coerceAtLeast(1), (bmp.height * k).toInt().coerceAtLeast(1), true)
        }
        bmp = PhotoBake.apply(bmp, ctx.preset.params)
        ctx.control.checkpoint()

        val format = when (target) {
            "png" -> Bitmap.CompressFormat.PNG
            "webp" -> Bitmap.CompressFormat.WEBP
            else -> Bitmap.CompressFormat.JPEG
        }
        // Menulis ulang dari Bitmap otomatis membuang EXIF/GPS; strip bersifat bawaan.
        FileOutputStream(ctx.part).use { if (!bmp.compress(format, quality, it)) throw EngineFailure("Kompres gagal", true) }
        bmp.recycle()
        ctx.log("Foto → $target q=$quality")
    }

    private fun bundle(ctx: EngineContext) {
        val manifest = ctx.preset.params["bundle"] == "mdjson"
        val used = HashSet<String>()
        if (manifest) used += listOf("manifest.md", "manifest.json")
        val rows = ArrayList<org.json.JSONObject>()
        ZipOutputStream(FileOutputStream(ctx.part).buffered()).use { zip ->
            ctx.inputs.forEachIndexed { i, input ->
                ctx.control.checkpoint()
                var name = ConverterRules.sanitizeFileName(ctx.names.getOrElse(i) { "berkas" })
                var n = 1
                while (!used.add(name.lowercase())) name = ConverterRules.sanitizeFileName("${name.substringBeforeLast('.')}-${n++}.${name.substringAfterLast('.', "bin")}")
                zip.putNextEntry(ZipEntry(name))
                (ctx.context.contentResolver.openInputStream(input.uri) ?: throw EngineFailure("Berkas tidak bisa dibuka", true)).use { src ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ctx.control.checkpoint()
                        val r = src.read(buf)
                        if (r < 0) break
                        zip.write(buf, 0, r)
                    }
                }
                zip.closeEntry()
                rows += org.json.JSONObject().put("file", name).put("mime", input.mime)
                    .put("sizeBytes", input.sizeBytes).put("sha256", input.sha256 ?: "")
            }
            if (manifest) {
                // Nama berkas di dalam ZIP tetap asli; isi manifest hanya metadata teknis.
                fun add(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry()
                }
                add("manifest.json", org.json.JSONObject().put("schema", 1).put("files", org.json.JSONArray(rows)).toString(2))
                add("manifest.md", "# Vails Bundle\n\n" + rows.joinToString("\n") {
                    "- ${it.getString("file")} · ${it.getString("mime")} · ${it.getLong("sizeBytes")} B · ${it.getString("sha256")}"
                } + "\n")
            }
        }
        verifyZip(ctx.part, ctx.inputs.size + if (manifest) 2 else 0)
        ctx.log("ZIP ${ctx.inputs.size} berkas terverifikasi")
    }

    /** Pemeriksaan hasil: bisa dibuka, jumlah entri cocok, tidak ada nama berbahaya. */
    private fun verifyZip(file: File, expected: Int) {
        val scratch = File(file.parentFile, ".scratch")
        ZipFile(file).use { zf ->
            if (zf.size() != expected) throw EngineFailure("ZIP tidak lengkap: ${zf.size()} dari $expected entri")
            val e = zf.entries()
            while (e.hasMoreElements()) {
                try { com.vails.contract.SecurityUtils.safeResolve(scratch, e.nextElement().name) }
                catch (ex: Exception) { throw EngineFailure("Entri ZIP berbahaya") }
            }
        }
    }
}
