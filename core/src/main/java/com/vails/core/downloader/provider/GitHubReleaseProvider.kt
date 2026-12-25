package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.DownloadEntry
import com.vails.core.downloader.DownloadLimits
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.engine.FetchContext
import com.vails.core.downloader.engine.FetchOutcome
import com.vails.core.downloader.exec.HttpTransport
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI

/**
 * Prioritas 4 rantai resolusi: tautan halaman GitHub (`github.com/<pemilik>/<repo>[/releases[/latest|/tag/<tag>]]`)
 * diubah menjadi URL aset rilis lewat API publik GitHub (tanpa token, batas 60 permintaan/jam per IP).
 * Pemilihan aset: fragmen URL (`#nama`) > `.apk` (arm64 diutamakan) > `.zip` > `manifest.json` > aset pertama.
 * Bila rilis menyertakan `digest` ("sha256:…"), nilainya diteruskan ke Finalizer untuk verifikasi SHA-256.
 * Tautan berkas langsung (`/releases/download/…`, raw, archive/…zip) tetap ditangani HTTP langsung.
 */
class GitHubReleaseProvider(
    private val transport: HttpTransport,
    private val maxBytes: Long = DownloadLimits.MAX_BYTES,
    /** ABI HP berurutan (Build.SUPPORTED_ABIS) untuk memilih APK yang cocok. */
    private val abis: List<String> = emptyList(),
) : DownloadProvider {

    override val id = ID
    override val label = "GitHub Release"

    override fun availability(): Availability = Availability.Ready

    override fun cannotHandleReason(url: String, options: ProviderOptions): String? {
        val ref = parseRepoUrl(url) ?: return if (UrlRules.hasDirectFileExtension(UrlRules.withoutFragment(url))) {
            "tautan berkas langsung ditangani HTTP langsung"
        } else {
            "bukan tautan repo/rilis GitHub"
        }
        // Halaman blob/raw itu HTML; harus diubah ke raw.githubusercontent.com walau berekstensi berkas.
        if (ref.blobPath == null && UrlRules.hasDirectFileExtension(UrlRules.withoutFragment(url))) return "tautan berkas langsung ditangani HTTP langsung"
        return null
    }

    override fun resolve(url: String, options: ProviderOptions, token: CancelToken): ResolveResult {
        val ref = parseRepoUrl(url) ?: return ResolveResult.Unsupported("bukan tautan repo/rilis GitHub")
        ref.blobPath?.let { return ResolveResult.Resolved("https://raw.githubusercontent.com/${ref.owner}/${ref.repo}/$it") }
        val base = "https://api.github.com/repos/${ref.owner}/${ref.repo}/releases"
        val api = if (ref.tag == null) "$base/latest" else "$base/tags/${ref.tag}"
        val headers = mapOf("Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28")
        var res = transport.request("GET", api, null, headers, 2 * 1024 * 1024, token)
        if (ref.tag == null && res is HttpTransport.HttpResponse.Ok && res.code == 404) {
            // Repo yang hanya punya pra-rilis: /latest = 404 → ambil rilis teratas dari daftar.
            res = transport.request("GET", "$base?per_page=1", null, headers, 2 * 1024 * 1024, token)
        }
        return when (val r = res) {
            is HttpTransport.HttpResponse.Retry -> ResolveResult.Failed("GitHub: ${r.message}", true, r.retryAfterMs)
            is HttpTransport.HttpResponse.Fatal -> ResolveResult.Failed("GitHub: ${r.message}", false)
            HttpTransport.HttpResponse.Interrupted -> ResolveResult.Interrupted
            is HttpTransport.HttpResponse.Ok -> parseRelease(r.code, r.body, UrlRules.fragmentOf(url), r.retryAfterMs, abis)
        }
    }

    override fun download(entry: DownloadEntry, resolved: ResolveResult.Resolved, ctx: FetchContext): FetchOutcome =
        fetchToPart(transport, resolved.url, ctx, maxBytes, rejectHtml = true, nameOverride = resolved.fileName,
            mimeOverride = resolved.mimeHint, expectedSha256 = resolved.sha256)

    data class RepoRef(val owner: String, val repo: String, val tag: String?, val blobPath: String? = null)

    companion object {
        const val ID = "github-release"
        private val NAME = Regex("^[A-Za-z0-9_.-]{1,100}$")
        private val SHA = Regex("^[0-9a-fA-F]{64}$")
        private val SKIP = Regex("(?i)\\.(sha256|sha1|md5|sig|asc|pem|txt|md|blockmap|yml|yaml)$")

        /** `github.com/o/r`, `/o/r/releases`, `/o/r/releases/latest`, `/o/r/releases/tag/<tag>`; selain itu null. */
        fun parseRepoUrl(url: String): RepoRef? {
            val uri = try { URI(UrlRules.withoutFragment(url).trim()) } catch (e: Exception) { return null }
            val host = uri.host?.lowercase() ?: return null
            if (host != "github.com" && host != "www.github.com") return null
            val seg = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
            if (seg.size < 2 || !NAME.matches(seg[0]) || !NAME.matches(seg[1])) return null
            val repo = seg[1].removeSuffix(".git")
            if (seg.size == 2) return RepoRef(seg[0], repo, null)
            if ((seg[2] == "blob" || seg[2] == "raw") && seg.size >= 5) {
                val rest = seg.drop(3)
                if (rest.any { it == ".." || it == "." }) return null
                return RepoRef(seg[0], repo, null, blobPath = rest.joinToString("/"))
            }
            if (seg[2] != "releases") return null
            if (seg.size == 3 || (seg.size == 4 && seg[3] == "latest")) return RepoRef(seg[0], repo, null)
            if (seg.size == 5 && seg[3] == "tag" && NAME.matches(seg[4])) return RepoRef(seg[0], repo, seg[4])
            return null
        }

        /** Murni (tanpa jaringan) agar bisa diuji: JSON rilis GitHub -> aset terpilih. */
        fun parseRelease(code: Int, body: ByteArray, hint: String?, retryAfterMs: Long? = null, abis: List<String> = emptyList()): ResolveResult {
            if (code == 404) return ResolveResult.Unsupported("repo/rilis tidak ditemukan (atau repo privat)")
            if (code == 403 || code == 429) return ResolveResult.Failed("GitHub membatasi permintaan (HTTP $code) — coba lagi nanti", true, retryAfterMs)
            if (code >= 500) return ResolveResult.Failed("GitHub bermasalah (HTTP $code)", true, retryAfterMs)
            val text = String(body, Charsets.UTF_8)
            val json = try {
                if (text.trimStart().startsWith("[")) {
                    JSONArray(text).optJSONObject(0) ?: return ResolveResult.Unsupported("repo belum punya rilis")
                } else {
                    JSONObject(text)
                }
            } catch (e: JSONException) {
                return ResolveResult.Failed("respons GitHub bukan JSON (HTTP $code)", false)
            }
            val arr = json.optJSONArray("assets")
            if (arr == null || arr.length() == 0) {
                // Rilis tanpa aset: ambil source zip bila ada.
                val zip = json.optString("zipball_url", "")
                if (UrlRules.validate(zip) == null) {
                    val tag = json.optString("tag_name", "").ifEmpty { "source" }
                    return ResolveResult.Resolved(zip, fileName = "$tag.zip".replace('/', '_'), note = "rilis tanpa aset: mengunduh source zip")
                }
                return ResolveResult.Unsupported("rilis tidak punya aset")
            }
            class A(val name: String, val url: String, val sha: String?)
            val assets = ArrayList<A>()
            for (i in 0 until arr.length()) {
                val o = arr.opt(i) as? JSONObject ?: continue
                val name = o.optString("name", "")
                val url = o.optString("browser_download_url", "")
                if (name.isEmpty() || UrlRules.validate(url) != null) continue
                val sha = o.optString("digest", "").removePrefix("sha256:").takeIf { SHA.matches(it) }?.lowercase()
                assets += A(name, url, sha)
            }
            if (assets.isEmpty()) return ResolveResult.Unsupported("rilis tidak punya aset yang bisa diunduh")
            fun ext(a: A) = a.name.substringAfterLast('.', "").lowercase()
            val chosen = hint?.takeIf { it.isNotBlank() }?.let { h -> assets.firstOrNull { it.name.contains(h, ignoreCase = true) } }
                ?: assets.filter { ext(it) == "apk" }.let { apks ->
                    // ABI HP berurutan dulu (arm64-v8a, armeabi-v7a, …), lalu universal, lalu apk tanpa penanda ABI.
                    abis.firstNotNullOfOrNull { abi ->
                        val tokens = when (abi.lowercase()) {
                            "arm64-v8a" -> listOf("arm64-v8a", "arm64")
                            "armeabi-v7a", "armeabi" -> listOf("armeabi-v7a", "armv7")
                            else -> listOf(abi.lowercase())
                        }
                        apks.firstOrNull { a -> tokens.any { it in a.name.lowercase() } }
                    }
                        ?: apks.firstOrNull { "universal" in it.name.lowercase() }
                        ?: apks.firstOrNull { a -> listOf("arm64", "armeabi", "armv7", "x86").none { it in a.name.lowercase() } }
                        ?: apks.firstOrNull()
                }
                ?: assets.firstOrNull { ext(it) == "zip" }
                ?: assets.firstOrNull { it.name.equals("manifest.json", ignoreCase = true) }
                ?: (assets.firstOrNull { !SKIP.containsMatchIn(it.name) } ?: assets[0])
            val note = if (assets.size > 1) "dipilih ${chosen.name} dari ${assets.size} aset" else null
            return ResolveResult.Resolved(chosen.url, fileName = chosen.name, note = note, sha256 = chosen.sha)
        }
    }
}
