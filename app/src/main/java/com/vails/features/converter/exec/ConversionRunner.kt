package com.vails.features.converter.exec

import android.content.Context
import com.vails.contract.AssetKind
import com.vails.contract.CommitCode
import com.vails.contract.CommitException
import com.vails.contract.ConversionRequest
import com.vails.contract.ConversionResult
import com.vails.contract.ConverterCapability
import com.vails.contract.ConverterHostRegistry
import com.vails.contract.ConverterRules
import com.vails.contract.DuplicateChoice
import com.vails.contract.MediaAsset
import com.vails.contract.MediaCommit
import com.vails.contract.MediaGroup
import com.vails.contract.MediaNote
import com.vails.contract.PendingIndex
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
        PendingIndex.retry(context)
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
        val dedupKey = ConverterRules.dedupKey(sourceHash, req.preset, req.clipInMs, req.clipOutMs, req.stripMetadata)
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
        val outDir = if (isMedia) VailsFiles.convertedDir(context) else VailsFiles.exportDir(context)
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
        // Tahap 1: media. Hanya kegagalan di sini yang membuat konversi dianggap gagal.
        val saved = try {
            MediaCommit.commit(part, outDir, finalFile.name, outHash)
        } catch (e: Exception) {
            part.delete()
            val why = if (e is CommitException) e.message else "COPY_IO: ${e.javaClass.simpleName}"
            emit(trace, index, JobState.FAILED, "Commit gagal [$why]")
            return ConversionResult.Failed("Commit gagal [$why]", true)
        }

        // Tahap 2: sidecar & indeks. Media TIDAK dihapus walau tahap ini gagal.
        try { writeSidecar(File(saved.path + ".vails.json"), req, inputs, outHash, dedupKey) }
        catch (e: Exception) { emit(trace, index, JobState.COMMITTING, "Peringatan SIDECAR_ERR: ${e.javaClass.simpleName}") }

        var newAssetId: String? = null
        var pending = false
        if (isMedia) {
            var asset: MediaAsset? = null
            try {
                val built = buildAsset(saved, inputs.first(), outHash).also { asset = it }
                val target2 = host ?: throw IllegalStateException("Library belum siap")
                target2.commitAsset(built.copy(uri = VailsFiles.uriFor(context, saved).toString()), dedupKey)
                newAssetId = built.id
            } catch (e: Exception) {
                pending = true
                emit(trace, index, JobState.COMMITTING, "${CommitCode.INDEX_ERR.name}: ${e.javaClass.simpleName} · INDEX_PENDING")
                try { asset?.let { PendingIndex.write(saved, it, dedupKey) } }
                catch (w: Exception) { emit(trace, index, JobState.COMMITTING, "Penanda INDEX_PENDING gagal ditulis") }
            }
            newAssetId?.let { id ->
                // Catatan bersifat tambahan; gagal tidak membatalkan apa pun.
                try { linkNotes(host!!, id, saved.nameWithoutExtension, req, group.first()) }
                catch (e: Exception) { emit(trace, index, JobState.COMMITTING, "Peringatan catatan gagal ditautkan") }
            }
        }
        val uris = try { listOf(VailsFiles.uriFor(context, saved)) } catch (e: Exception) { emptyList() }
        emit(trace, index, JobState.DONE, "Selesai: ${saved.name}" + if (pending) " (INDEX_PENDING)" else "")
        return ConversionResult.Success(uris, dedupKey, log.map { Redactor.text(it) }, newAssetId, pending)
    }

    private fun buildAsset(file: File, src: ProbeResult, hash: String): MediaAsset {
        val ext = file.extension.lowercase()
        val kind = when {
            ext in setOf("m4a", "aac", "wav", "mp3", "ogg", "opus", "flac") -> AssetKind.AUDIO
            ext == "gif" || (ext == "jpg" && src.group == MediaGroup.VIDEO) -> AssetKind.PHOTO
            src.group == MediaGroup.PHOTO -> AssetKind.PHOTO
            src.group == MediaGroup.AUDIO -> AssetKind.AUDIO
            else -> AssetKind.VIDEO
        }
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: src.mime
        // uri sementara; diisi URI FileProvider saat commit indeks.
        return MediaAsset(
            id = UUID.randomUUID().toString(), uri = file.name, mimeType = mime, kind = kind,
            title = file.nameWithoutExtension, sha256 = hash, durationMs = if (kind == AssetKind.PHOTO) 0L else src.durationMs,
            sizeBytes = file.length(), capturedAt = System.currentTimeMillis(),
        )
    }

    private fun linkNotes(host: com.vails.contract.ConverterHost, assetId: String, title: String, req: ConversionRequest, srcIndex: Int) {
        // Backlink dua arah; titik waktu dibawa bila hasil berasal dari klip Viewer.
        host.addNote(note(assetId, "Hasil konversi", "Dari preset ${req.preset.label}", null))
        req.inputs[srcIndex].assetId?.let { host.addNote(note(it, "Dikonversi → $title", "Preset ${req.preset.label}", req.clipInMs)) }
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
        listOf(VailsFiles.convertedDir(context), VailsFiles.exportDir(context)).forEach { dir ->
            dir.listFiles { f -> f.name.endsWith(".part") && f.lastModified() < cutoff }?.forEach { it.delete() }
        }
    }

    private fun emit(trace: (JobEvent) -> Unit, index: Int, state: JobState, line: String) =
        trace(JobEvent(index, state, Redactor.text(line)))
}
