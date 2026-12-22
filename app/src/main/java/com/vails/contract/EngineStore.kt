package com.vails.contract

import android.content.Context
import android.os.Build
import android.os.Process
import org.json.JSONObject
import java.io.File

/** Lokasi & metadata mesin FFmpeg. Status pemakaian ada di [EngineAvailability]. */
object EngineStore {
    /** Satu-satunya ID kanonik mesin di importer, registry, capability, dan UI. */
    const val ID = "engine.ffmpeg"
    /** ID lama yang dimigrasikan ke [ID]; juga dilarang dipakai paket biasa. */
    val LEGACY_IDS = setOf("engine-ffmpeg", "engine_ffmpeg", "ffmpeg", "ffmpeg_kit", "ffmpeg-kit")
    /** Harus sama dengan versi classes.jar di app/libs. */
    const val VERSION = "6.1.1"
    const val VERSION_CODE = 611L

    fun canonical(id: String) = if (id in LEGACY_IDS) ID else id

    fun root(context: Context) = File(context.filesDir, "engines/ffmpeg")
    private fun meta(context: Context) = File(root(context), "engine.json")

    /** ABI perangkat yang cocok dengan bitness proses ini. */
    fun abis(): List<String> =
        (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).toList()

    fun read(context: Context): JSONObject? = try { JSONObject(meta(context).readText()) } catch (e: Exception) { null }

    fun write(context: Context, value: JSONObject) {
        val tmp = File(root(context).apply { mkdirs() }, "engine.json.tmp")
        tmp.writeText(value.toString())
        check(tmp.renameTo(meta(context))) { "Metadata engine gagal disimpan" }
    }

    fun libDir(context: Context, version: String, abi: String) = File(root(context), "$version/$abi")

    /** Folder aktif; instalasi 1.3.1 lama memakai <versi>/lib/<abi> dan tetap dikenali. */
    fun activeDir(context: Context, m: JSONObject): File {
        val version = m.optString("version")
        val abi = m.optString("abi")
        val current = libDir(context, version, abi)
        return if (current.isDirectory) current else File(root(context), "$version/lib/$abi")
    }

    fun libs(context: Context): List<File> {
        val m = read(context) ?: return emptyList()
        return activeDir(context, m).listFiles { f -> f.name.endsWith(".so") }?.sorted().orEmpty()
    }
}
