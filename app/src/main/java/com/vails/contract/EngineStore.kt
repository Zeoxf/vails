package com.vails.contract

import android.content.Context
import android.os.Build
import android.os.Process
import org.json.JSONObject
import java.io.File

enum class EngineState(val label: String) { NOT_INSTALLED("Belum Terpasang"), INSTALLED("Terpasang"), NEEDS_UPDATE("Perlu Update") }

/** Metadata mesin FFmpeg terpasang; ditulis core, dibaca Converter. */
object EngineStore {
    const val ID = "engine-ffmpeg"
    /** Harus sama dengan versi classes.jar di app/libs. */
    const val VERSION = "6.1.1"
    const val VERSION_CODE = 611L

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

    fun libDir(context: Context, version: String, abi: String) = File(root(context), "$version/lib/$abi")

    fun libs(context: Context): List<File> {
        val m = read(context) ?: return emptyList()
        return libDir(context, m.optString("version"), m.optString("abi"))
            .listFiles { f -> f.name.endsWith(".so") }?.sorted().orEmpty()
    }

    fun state(context: Context): EngineState {
        val m = read(context)
        return when {
            m == null || libs(context).isEmpty() -> EngineState.NOT_INSTALLED
            m.optString("version") != VERSION -> EngineState.NEEDS_UPDATE
            else -> EngineState.INSTALLED
        }
    }
}
