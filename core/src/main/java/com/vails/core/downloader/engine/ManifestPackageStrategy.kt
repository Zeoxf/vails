package com.vails.core.downloader.engine

import com.vails.contract.PackageSpec
import com.vails.contract.SecurityUtils
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadLimits
import com.vails.core.downloader.DownloadTarget
import com.vails.core.downloader.FetchedFile
import com.vails.core.downloader.PackageMeta
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.exec.HttpTransport
import org.json.JSONException
import org.json.JSONObject

/**
 * URL menunjuk ke manifest.json (skema 1, lihat docs/DOWNLOADER.md). Strategi membaca manifest (maks 256 KB),
 * memilih satu paket (fragmen URL `#<id>` bila manifest berisi banyak paket), lalu mengunduh berkas paket
 * lewat transport yang sama. SHA-256 di manifest WAJIB dan diperiksa Finalizer.
 */
class ManifestPackageStrategy(
    private val transport: HttpTransport,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
) : DownloadStrategy {

    override val id = ID
    override val label = "Manifest paket"

    override fun accepts(entry: DownloadEntry): Boolean =
        entry.target == DownloadTarget.PLUGIN ||
            (entry.target != DownloadTarget.MEDIA && UrlRules.extensionOf(entry.url) == "json")

    override fun fetch(entry: DownloadEntry, ctx: FetchContext): FetchOutcome {
        val wanted = UrlRules.fragmentOf(entry.url)
        val manifestBytes = when (val r = transport.fetchBytes(UrlRules.withoutFragment(entry.url), MAX_MANIFEST_BYTES, ctx.token)) {
            is HttpTransport.BytesResult.Ok -> r.bytes
            is HttpTransport.BytesResult.Retry -> return FetchOutcome.Retry(r.message, r.retryAfterMs)
            is HttpTransport.BytesResult.Fatal -> return FetchOutcome.Fatal("Manifest: ${r.message}")
            HttpTransport.BytesResult.Interrupted -> return FetchOutcome.Interrupted
        }

        val pkg = when (val p = parse(String(manifestBytes, Charsets.UTF_8), wanted)) {
            is Parsed.Ok -> p.pkg
            is Parsed.Bad -> return FetchOutcome.Fatal("Manifest: ${p.reason}")
        }

        val result = transport.download(
            url = pkg.url,
            part = ctx.part,
            token = ctx.token,
            progress = ctx.progress,
            maxBytes = maxBytes,
            rejectHtml = true,
        )
        return when (result) {
            is HttpTransport.Result.Ok -> FetchOutcome.Fetched(
                FetchedFile(
                    expectedSha256 = pkg.sha256,
                    suggestedName = pkg.fileName ?: "${pkg.id}-${pkg.versionCode}.zip",
                    mimeHint = "application/zip",
                    packageMeta = PackageMeta(pkg.id, pkg.versionCode, pkg.spec),
                )
            )
            is HttpTransport.Result.Retry -> FetchOutcome.Retry(result.message, result.retryAfterMs)
            is HttpTransport.Result.Fatal -> FetchOutcome.Fatal(result.message)
            HttpTransport.Result.Interrupted -> FetchOutcome.Interrupted
        }
    }

    data class Pkg(val id: String, val versionCode: Long, val url: String, val sha256: String, val fileName: String?, val spec: PackageSpec)

    sealed class Parsed {
        data class Ok(val pkg: Pkg) : Parsed()
        data class Bad(val reason: String) : Parsed()
    }

    companion object {
        const val ID = "manifest-package"
        const val MAX_MANIFEST_BYTES = 256 * 1024
        private val PACKAGE_ID = Regex("^[a-z0-9][a-z0-9._-]{0,63}$")

        /** Murni (tanpa jaringan) agar mudah diuji. [wanted] = id paket yang dipilih lewat fragmen URL. */
        fun parse(text: String, wanted: String?): Parsed {
            val root = try {
                JSONObject(text)
            } catch (e: JSONException) {
                return Parsed.Bad("bukan JSON yang valid")
            }
            if (root.optInt("schemaVersion", -1) != 1) return Parsed.Bad("schemaVersion harus 1")
            val arr = root.optJSONArray("packages") ?: return Parsed.Bad("tidak ada daftar \"packages\"")
            if (arr.length() == 0) return Parsed.Bad("daftar paket kosong")

            val candidates = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            val chosen = when {
                wanted != null -> candidates.firstOrNull { it.optString("id") == wanted }
                    ?: return Parsed.Bad("paket \"$wanted\" tidak ada di manifest")
                candidates.size == 1 -> candidates[0]
                else -> return Parsed.Bad("manifest berisi ${candidates.size} paket; tambahkan #<id> pada URL")
            }

            val id = chosen.optString("id")
            if (!PACKAGE_ID.matches(id)) return Parsed.Bad("id paket tidak valid")
            val vc = chosen.optLong("versionCode", 0L)
            if (vc < 1) return Parsed.Bad("versionCode harus >= 1")
            val url = PackageSpec.download(chosen, "url")
            UrlRules.validate(url)?.let { return Parsed.Bad("url paket: $it") }
            val sha = PackageSpec.download(chosen, "sha256")
            if (!SecurityUtils.isValidSha256(sha)) return Parsed.Bad("sha256 paket wajib (64 hex)")
            val fileName = UrlRules.sanitizeName(chosen.optString("fileName", "").ifEmpty { null })
            val spec = try {
                PackageSpec.from(chosen)
            } catch (e: IllegalArgumentException) {
                return Parsed.Bad(e.message ?: "metadata paket tidak valid")
            }
            return Parsed.Ok(Pkg(id, vc, url, sha.lowercase(), fileName, spec))
        }
    }
}
