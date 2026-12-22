package com.vails.features.converter.exec

import android.content.Context
import com.vails.contract.AssetKind
import com.vails.contract.ConversionRequest
import com.vails.contract.ConversionResult
import com.vails.contract.ConverterCapability
import com.vails.contract.ConverterHostRegistry
import com.vails.contract.ConverterRules
import com.vails.contract.DuplicateChoice
import com.vails.contract.MediaAsset
import com.vails.contract.MediaGroup
import com.vails.contract.MediaNote
import com.vails.contract.Redactor
import com.vails.contract.SecurityUtils
import com.vails.contract.VailsFiles
import com.vails.features.converter.probe.CapabilityRouter
import com.vails.features.converter.probe.EngineState
import com.vails.features.converter.probe.ExecutionTier
import com.vails.features.converter.probe.MediaProbe
import com.vails.features.converter.probe.PlanAction
import com.vails.features.converter.probe.ProbeResult
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

enum class JobState { QUEUED, PROBING, RUNNING, PAUSED, VERIFYING, COMMITTING, DONE, FAILED, CANCELLED }

/** Jejak per pekerjaan untuk UI. [line] sudah disensor, aman disalin. */
data class JobEvent(val jobIndex: Int, val state: JobState, val line: String)

class ConversionRunner(
    private val context: Context,
    private val engines: Map<ExecutionTier, ConversionEngine> = mapOf(
        ExecutionTier.NATIVE to NativeEngine(),
        ExecutionTier.FFMPEG to FfmpegEngine(),
        ExecutionTier.BRIDGE to BridgeEngine(),
    ),
    private val maxRetries: Int = 2,
) {
    val control = JobControl()

    /** Dipanggil bila hasil identik sudah ada. Default: pakai yang ada (paling aman). */
    var onDuplicate: (existingAssetId: String) -> DuplicateChoice = { DuplicateChoice.REUSE_EXISTING }

    fun run(request: ConversionRequest, engineState: EngineState, trace: (JobEvent) -> Unit = {}): List<ConversionResult> {
        purgeStale()
        val jobs: List<List<Int>> =
            if (request.preset.targetExt.equals("zip", true)) listOf(request.inputs.indices.toList())
            else request.inputs.indices.map { listOf(it) }
        return jobs.mapIndexed { index, group ->
            try { runJob(index, group, request, engineState, trace) }
            catch (e: CancelledByUser) {
                emit(trace, index, JobState.CANCELLED, "Dibatalkan"); ConversionResult.Cancelled
            }
        }
    }

    private fun runJob(index: Int, group: List<Int>, req: ConversionRequest, engineState: EngineState, trace: (JobEvent) -> Unit): ConversionResult {
        control.checkpoint()
        emit(trace, index, JobState.PROBING, "Memeriksa ${group.size} masukan")
        val inputs = group.map { MediaProbe.probe(context, req.inputs[it].uri, req.inputs[it].displayName) }
        val names = group.map { req.inputs[it].displayName }
        val target = req.preset.targetExt

        val plan = CapabilityRouter.plan(inputs.first(), target, engineState)
        if (plan.tier == ExecutionTier.NONE || plan.action == PlanAction.IMPORT_PACKAGE) {
            emit(trace, index, JobState.FAILED, plan.reason)
            return ConversionResult.NeedsModule(plan.capability, plan.reason)
        }
        val engine = engines[plan.tier] ?: return ConversionResult.NeedsModule(ConverterCapability.NEEDS_MODULE, "Mesin ${plan.tier} tidak terdaftar")

        // Kunci dedup dari isi sumber + preset (+ klip); untuk bundel, gabungan hash terurut.
        val sourceHash = inputs.map { it.sha256 ?: "" }.sorted().joinToString("+")
        val dedupKey = ConverterRules.dedupKey(sourceHash, req.preset, req.clipInMs, req.clipOutMs)
        var asCopy = false
        val host = ConverterHostRegistry.host
        host?.findAssetByDedup(dedupKey)?.let { existing ->
            when (onDuplicate(existing)) {
                DuplicateChoice.REUSE_EXISTING -> { emit(trace, index, JobState.DONE, "Sudah ada, dipakai ulang"); return ConversionResult.Duplicate(existing, dedupKey) }
                DuplicateChoice.ATTACH_NOTE -> {
                    host.addNote(note(existing, "Hasil konversi identik dicoba ulang", "Preset ${req.preset.label}", req.clipInMs))
                    emit(trace, index, JobState.DONE, "Catatan ditautkan ke aset yang ada")
                    return ConversionResult.Duplicate(existing, dedupKey)
                }
                DuplicateChoice.SAVE_AS_COPY -> asCopy = true
            }
        }

        val isMedia = inputs.first().group != MediaGroup.TEXT && target != "zip"
        val outDir = if (isMedia) File(VailsFiles.libraryDir(context), "converted") else VailsFiles.exportDir(context)
        try { StorageGuard.check(outDir, StorageGuard.needed(inputs.sumOf { it.sizeBytes })) }
        catch (e: EngineFailure) { emit(trace, index, JobState.FAILED, e.message ?: ""); return ConversionResult.Failed(e.message ?: "Ruang kurang") }

        val base = ConverterRules.sanitizeFileName((req.preset.params["outName"] ?: names.first().substringBeforeLast('.')) + (if (asCopy) "-copy" else ""), "hasil")
        val finalFile = uniqueFile(outDir, "$base.$target")
        val part = File(outDir, finalFile.name + ".part")
        val log = ArrayList<String>()

        var attempt = 0
        while (true) {
            try {
                emit(trace, index, JobState.RUNNING, "Mesin ${plan.tier} (percobaan ${attempt + 1})")
                part.delete()
                engine.run(EngineContext(context, inputs, names, req.preset, req.stripMetadata, part, control, req.clipInMs, req.clipOutMs) { log += it; emit(trace, index, JobState.RUNNING, it) })
                break
            } catch (e: CancelledByUser) {
                part.delete(); throw e
            } catch (e: EngineFailure) {
                part.delete()
                if (!e.retryable || attempt >= maxRetries) { emit(trace, index, JobState.FAILED, e.message ?: "Gagal"); return ConversionResult.Failed(e.message ?: "Gagal", e.retryable) }
                attempt++; Thread.sleep(500L shl attempt)
            } catch (e: IllegalStateException) {
                part.delete(); emit(trace, index, JobState.FAILED, "Codec gagal")
                return ConversionResult.Failed("Codec gagal: ${e.message}", false)
            } catch (e: IllegalArgumentException) {
                part.delete(); emit(trace, index, JobState.FAILED, "Format tidak valid")
                return ConversionResult.Failed("Format tidak valid: ${e.message}", false)
            } catch (e: IOException) {
                part.delete()
                if (attempt >= maxRetries) { emit(trace, index, JobState.FAILED, "I/O gagal"); return ConversionResult.Failed("I/O gagal: ${e.message}", true) }
                attempt++; Thread.sleep(500L shl attempt)
            }
        }

        control.checkpoint()
        emit(trace, index, JobState.VERIFYING, "Memverifikasi hasil")
        if (!part.exists() || part.length() == 0L) { part.delete(); return ConversionResult.Failed("Hasil kosong", true) }
        val outHash = SecurityUtils.sha256Hex(part)

        emit(trace, index, JobState.COMMITTING, "Commit atomik")
        if (!part.renameTo(finalFile)) { part.delete(); return ConversionResult.Failed("Gagal memindahkan hasil ke tujuan", true) }
        val sidecar = File(finalFile.path + ".vails.json")
        var newAssetId: String? = null
        try {
            writeSidecar(sidecar, req, inputs, outHash, dedupKey)
            if (isMedia && host != null) newAssetId = commitToLibrary(host, finalFile, inputs.first(), req, outHash, dedupKey, group.first())
        } catch (e: Exception) {
            // Jangan tinggalkan hasil setengah tercatat.
            finalFile.delete(); sidecar.delete()
            emit(trace, index, JobState.FAILED, "Commit gagal")
            return ConversionResult.Failed("Commit gagal: ${e.message}", true)
        }
        emit(trace, index, JobState.DONE, "Selesai: ${finalFile.name}")
        return ConversionResult.Success(listOf(VailsFiles.uriFor(context, finalFile)), dedupKey, log.map { Redactor.text(it) }, newAssetId)
    }

    private fun commitToLibrary(host: com.vails.contract.ConverterHost, file: File, src: ProbeResult, req: ConversionRequest, hash: String, key: String, srcIndex: Int): String {
        val audioOut = file.extension.lowercase() in setOf("m4a", "aac", "wav", "mp3", "ogg", "opus", "flac")
        val kind = if (audioOut) AssetKind.AUDIO else if (file.extension == "gif" || (file.extension == "jpg" && src.group == MediaGroup.VIDEO)) AssetKind.PHOTO else when (src.group) { MediaGroup.PHOTO -> AssetKind.PHOTO; MediaGroup.AUDIO -> AssetKind.AUDIO; else -> AssetKind.VIDEO }
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: src.mime
        val asset = MediaAsset(
            id = UUID.randomUUID().toString(), uri = VailsFiles.uriFor(context, file).toString(), mimeType = mime, kind = kind,
            title = file.nameWithoutExtension, sha256 = hash, durationMs = src.durationMs, sizeBytes = file.length(), capturedAt = System.currentTimeMillis(),
        )
        host.commitAsset(asset, key)
        // Backlink dua arah; titik waktu dibawa bila hasil berasal dari klip Viewer.
        host.addNote(note(asset.id, "Hasil konversi", "Dari preset ${req.preset.label}", null))
        req.inputs[srcIndex].assetId?.let { host.addNote(note(it, "Dikonversi → ${asset.title}", "Preset ${req.preset.label}", req.clipInMs)) }
        return asset.id
    }

    private fun note(assetId: String, title: String, body: String, atMs: Long?) = MediaNote(
        noteId = UUID.randomUUID().toString(), targetAssetId = assetId, title = title, bodyMd = body,
        tags = listOf("converter"), timestampMs = atMs, updatedAt = System.currentTimeMillis(),
    )

    private fun writeSidecar(file: File, req: ConversionRequest, inputs: List<ProbeResult>, outHash: String, key: String) {
        val o = JSONObject()
            .put("schema", 1).put("preset", req.preset.id).put("target", req.preset.targetExt)
            .put("params", JSONObject(req.preset.params)).put("sourceSha256", inputs.mapNotNull { it.sha256 }.joinToString(","))
            .put("outputSha256", outHash).put("dedupKey", key).put("createdAt", System.currentTimeMillis())
            .put("stripMetadata", req.stripMetadata)
        req.clipInMs?.let { o.put("clipInMs", it) }
        req.clipOutMs?.let { o.put("clipOutMs", it) }
        file.writeText(o.toString(2))
    }

    private fun uniqueFile(dir: File, name: String): File {
        dir.mkdirs()
        var f = File(dir, name)
        var n = 1
        val stem = name.substringBeforeLast('.'); val ext = name.substringAfterLast('.', "")
        while (f.exists() || File(dir, f.name + ".part").exists()) f = File(dir, "$stem-${n++}.$ext")
        return f
    }

    /** Sisa .part dari proses yang mati (lebih dari 1 jam) dibersihkan. */
    private fun purgeStale() {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000
        listOf(File(VailsFiles.libraryDir(context), "converted"), VailsFiles.exportDir(context)).forEach { dir ->
            dir.listFiles { f -> f.name.endsWith(".part") && f.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }

    private fun emit(trace: (JobEvent) -> Unit, index: Int, state: JobState, line: String) =
        trace(JobEvent(index, state, Redactor.text(line)))
}
