package com.vails.core.downloader.registry

import com.vails.core.downloader.UrlRules
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException

/**
 * Validasi KETAT registry. Murni (org.json + [UrlRules] + [HostPolicy]) → bisa diuji di JVM.
 *
 * Prinsip: registry adalah DATA yang tidak tepercaya. Entri yang cacat ditolak satu per satu (dengan alasan),
 * dokumen yang tidak bisa dipercaya sama sekali (bukan JSON, schemaVersion tak didukung, terlalu besar, tak ada entri valid)
 * ditolak utuh sehingga cache yang baik tidak tertimpa.
 */
object RegistryValidator {
    const val MAX_BYTES = 256 * 1024
    const val MAX_PROVIDERS = 64
    const val MAX_ENDPOINT_LENGTH = 512
    val SUPPORTED_SCHEMAS = setOf(1)
    val RAW_HOSTS = setOf("raw.githubusercontent.com", "gist.githubusercontent.com")

    private val ID = Regex("^[a-z0-9][a-z0-9._-]{1,47}$")
    private val PLATFORM = Regex("^[a-z0-9]{1,20}$")
    private val PLACEHOLDER = Regex("\\{([a-z]+)\\}")
    private val ALLOWED_PLACEHOLDERS = setOf("url", "rawurl", "id", "user")
    private val BAD_PATH_TOKENS = listOf("..", "%2e", "%2f", "%5c", "%00", "//", "\\")

    class Rejected(val id: String?, val reason: String) {
        override fun toString(): String = "${id ?: "?"}: $reason"
    }

    sealed class ParseResult {
        class Ok(val doc: RegistryDocument, val rejected: List<Rejected>) : ParseResult()
        class Error(val message: String) : ParseResult()
    }

    // ------------------------------------------------------------------ dokumen

    fun parse(bytes: ByteArray, source: ProviderSource = ProviderSource.RAW): ParseResult {
        if (bytes.size > MAX_BYTES) return ParseResult.Error("registry terlalu besar (> ${MAX_BYTES / 1024} KB)")
        val text = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
        val root = try {
            JSONObject(text)
        } catch (e: JSONException) {
            return ParseResult.Error("bukan JSON objek yang valid")
        }
        val ver = root.opt("schemaVersion")
        if (ver !is Int && ver !is Long) return ParseResult.Error("schemaVersion hilang atau bukan angka bulat")
        val version = (ver as Number).toInt()
        if (version !in SUPPORTED_SCHEMAS) {
            return ParseResult.Error("schemaVersion $version tidak didukung (didukung: ${SUPPORTED_SCHEMAS.joinToString()}) — perbarui aplikasi atau registry")
        }
        val arr = root.optJSONArray("providers") ?: return ParseResult.Error("field \"providers\" hilang")
        if (arr.length() > MAX_PROVIDERS) return ParseResult.Error("terlalu banyak provider (> $MAX_PROVIDERS)")

        val accepted = ArrayList<ProviderDescriptor>()
        val rejected = ArrayList<Rejected>()
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i)
            if (o == null) { rejected += Rejected(null, "entri #${i + 1} bukan objek"); continue }
            val id = o.optString("id", "").trim()
            when (val r = descriptorFromJson(o, source)) {
                is Parsed.Bad -> rejected += Rejected(id.ifEmpty { null }, r.reason)
                is Parsed.Good -> if (seen.add(r.d.id)) accepted += r.d else rejected += Rejected(r.d.id, "id ganda")
            }
        }
        if (accepted.isEmpty()) return ParseResult.Error("tidak ada provider valid (${rejected.size} ditolak: ${rejected.take(3).joinToString("; ")})")
        val updatedAt = sanitizeText(root.optString("updatedAt", ""), 40).ifEmpty { null }
        return ParseResult.Ok(RegistryDocument(version, updatedAt, accepted), rejected)
    }

    private sealed class Parsed {
        class Good(val d: ProviderDescriptor) : Parsed()
        class Bad(val reason: String) : Parsed()
    }

    /** Untuk penyimpanan lokal pengguna ([UserOverlayStore]): sama persis dengan aturan registry. Pasangan (descriptor, alasan-tolak). */
    internal fun parseDescriptor(o: JSONObject, source: ProviderSource): Pair<ProviderDescriptor?, String?> =
        when (val r = descriptorFromJson(o, source)) {
            is Parsed.Good -> r.d to null
            is Parsed.Bad -> null to r.reason
        }

    private fun descriptorFromJson(o: JSONObject, source: ProviderSource): Parsed {
        val id = o.optString("id", "").trim()
        val adapterRaw = o.opt("adapter")
        val adapter = (adapterRaw as? String)?.let { AdapterType.parse(it) }
            ?: return Parsed.Bad("adapter tidak dikenal atau hilang (${adapterRaw ?: "kosong"}); diizinkan: ${AdapterType.values().joinToString()}")

        val mode = if (o.has("mode")) {
            (o.opt("mode") as? String)?.let { RequestMode.parse(it) } ?: return Parsed.Bad("mode tidak valid")
        } else ProviderDescriptor.defaultMode(adapter)

        val auth = if (o.has("auth")) {
            (o.opt("auth") as? String)?.let { AuthScheme.parse(it) } ?: return Parsed.Bad("auth tidak valid")
        } else AuthScheme.NONE

        val platforms = stringSet(o, "platforms", 20) ?: return Parsed.Bad("platforms harus larik string (maks 20)")
        val hosts = stringSet(o, "hosts", 30) ?: return Parsed.Bad("hosts harus larik string (maks 30)")

        val priority = when (val p = o.opt("priority")) {
            null, JSONObject.NULL -> 1000
            is Int -> p
            is Long -> if (p in Int.MIN_VALUE..Int.MAX_VALUE) p.toInt() else return Parsed.Bad("priority di luar jangkauan")
            else -> return Parsed.Bad("priority harus angka bulat")
        }
        val enabled = when (val e = o.opt("enabled")) {
            null, JSONObject.NULL -> true
            is Boolean -> e
            else -> return Parsed.Bad("enabled harus true/false")
        }
        val interval = when (val m = o.opt("minIntervalMs")) {
            null, JSONObject.NULL -> 0L
            is Int -> m.toLong()
            is Long -> m
            else -> return Parsed.Bad("minIntervalMs harus angka bulat")
        }
        // `apiKey` (dan field tak dikenal lain) dari registry sengaja DIABAIKAN: rahasia hanya boleh berasal dari pengguna.
        val d = ProviderDescriptor(
            id = id,
            name = sanitizeText(o.optString("name", id), 60).ifEmpty { id },
            adapter = adapter,
            endpoint = o.optString("endpoint", "").trim(),
            mode = mode,
            platforms = platforms,
            hosts = hosts,
            priority = priority,
            enabled = enabled,
            auth = auth,
            minIntervalMs = interval,
            notes = sanitizeText(o.optString("notes", ""), 200),
            source = source,
        )
        return validate(d)?.let { Parsed.Bad(it) } ?: Parsed.Good(d)
    }

    private fun stringSet(o: JSONObject, key: String, max: Int): Set<String>? {
        if (!o.has(key) || o.isNull(key)) return emptySet()
        val a: JSONArray = o.optJSONArray(key) ?: return null
        if (a.length() > max) return null
        val out = LinkedHashSet<String>()
        for (i in 0 until a.length()) out += (a.opt(i) as? String)?.trim()?.lowercase() ?: return null
        return out
    }

    // ------------------------------------------------------------------ satu descriptor (juga dipakai untuk entri buatan pengguna)

    /** null = valid. */
    fun validate(d: ProviderDescriptor): String? {
        if (!ID.matches(d.id)) return "id tidak valid (huruf kecil/angka/titik/strip/garis bawah, 2–48 karakter)"
        if (d.name.isBlank() || d.name.length > 60) return "nama kosong atau > 60 karakter"
        if (d.notes.length > 200) return "catatan > 200 karakter"
        if (d.priority !in -100_000..100_000) return "priority di luar jangkauan"
        if (d.minIntervalMs !in 0L..10_000L) return "minIntervalMs harus 0–10000"
        d.platforms.firstOrNull { !PLATFORM.matches(it) }?.let { return "nama platform tidak valid: $it" }
        when (d.adapter) {
            AdapterType.COBALT_V1 -> if (d.mode != RequestMode.POST_JSON) return "COBALT_V1 hanya mendukung mode POST_JSON"
            AdapterType.GENERIC_JSON_MEDIA -> if (d.mode == RequestMode.POST_JSON) return "GENERIC_JSON_MEDIA hanya mendukung GET atau POST_FORM"
            AdapterType.DIRECT_HTTP -> Unit
        }
        if (d.adapter == AdapterType.DIRECT_HTTP) {
            if (d.endpoint.isNotBlank()) return "DIRECT_HTTP tidak memakai endpoint"
            if (d.hosts.isEmpty()) return "DIRECT_HTTP butuh minimal satu host"
            d.hosts.firstOrNull { HostPolicy.literalHostError(it) != null }?.let { return "host ditolak: $it (${HostPolicy.literalHostError(it)})" }
            return null
        }
        return validateEndpoint(d.adapter, d.endpoint)
    }

    /** null = valid. Dipakai juga untuk override endpoint lokal. */
    fun validateEndpoint(adapter: AdapterType, endpoint: String): String? {
        val t = endpoint.trim()
        if (t.isEmpty()) return "endpoint kosong"
        if (t.length > MAX_ENDPOINT_LENGTH) return "endpoint terlalu panjang (> $MAX_ENDPOINT_LENGTH)"
        return when (adapter) {
            AdapterType.DIRECT_HTTP -> "DIRECT_HTTP tidak memakai endpoint"
            AdapterType.COBALT_V1 -> {
                if ('{' in t || '}' in t) "COBALT_V1 tidak memakai placeholder"
                else if ('?' in t) "endpoint COBALT_V1 tidak boleh memuat query"
                else structureError(t)
            }
            AdapterType.GENERIC_JSON_MEDIA -> templateError(t)
        }
    }

    private fun templateError(t: String): String? {
        val names = PLACEHOLDER.findAll(t).map { it.groupValues[1] }.toList()
        names.firstOrNull { it !in ALLOWED_PLACEHOLDERS }?.let { return "placeholder tidak dikenal: {$it}" }
        if (PLACEHOLDER.replace(t, "").let { '{' in it || '}' in it }) return "kurung kurawal tidak berpasangan"
        if (names.none { it == "url" || it == "rawurl" || it == "id" }) return "template harus memuat {url}, {rawurl}, atau {id}"
        if (!t.startsWith("https://", ignoreCase = true)) return "hanya https:// yang diizinkan"

        val afterScheme = t.substring("https://".length)
        val endAuth = afterScheme.indexOfFirst { it == '/' || it == '?' || it == '#' }
        val firstPh = afterScheme.indexOf('{')
        if (endAuth == -1 || (firstPh != -1 && firstPh < endAuth)) return "placeholder tidak boleh berada di bagian host"
        if ('#' in t) return "fragmen (#) tidak diizinkan"
        if ("{rawurl}" in t) {
            val q = t.indexOf('?')
            if (q == -1 || t.indexOf("{rawurl}") < q) return "{rawurl} hanya boleh di query string (pakai {url})"
        }
        return structureError(PLACEHOLDER.replace(t, "x"))
    }

    /** Struktur URL final (placeholder sudah diganti): https, host publik, tanpa userinfo, port 443, path bersih. */
    private fun structureError(url: String): String? {
        UrlRules.validate(url)?.let { return it }
        if ('\\' in url) return "backslash tidak diizinkan"
        val uri = try {
            URI(url)
        } catch (e: URISyntaxException) {
            return "format URL tidak valid"
        }
        if (uri.scheme?.lowercase() != "https") return "hanya https:// yang diizinkan"
        if (uri.userInfo != null) return "user:password di URL tidak diizinkan"
        if (uri.fragment != null) return "fragmen (#) tidak diizinkan"
        if (uri.port != -1 && uri.port != 443) return "hanya port 443 yang diizinkan"
        val host = uri.host ?: return "URL tidak punya host"
        HostPolicy.literalHostError(host)?.let { return it }
        val authority = uri.rawAuthority.orEmpty().lowercase().removeSuffix(":443")
        if (authority != host.lowercase()) return "host ambigu"
        val path = uri.rawPath.orEmpty().lowercase()
        BAD_PATH_TOKENS.firstOrNull { it in path }?.let { return "path tidak aman (memuat \"$it\")" }
        return null
    }

    // ------------------------------------------------------------------ URL registry itu sendiri

    /** null = valid. Default hanya host GitHub Raw; host lain butuh [allowAnyHost] eksplisit dari pengguna. */
    fun validateRegistryUrl(url: String, allowAnyHost: Boolean): String? {
        val t = url.trim()
        if (t.isEmpty()) return "URL kosong"
        if ('#' in t || '?' in t) return "URL registry tidak boleh memuat query atau fragmen"
        structureError(t)?.let { return it }
        val host = URI(t).host.lowercase()
        if (!allowAnyHost && host !in RAW_HOSTS) {
            return "host harus raw.githubusercontent.com atau gist.githubusercontent.com (aktifkan \"Izinkan host lain\" bila yakin)"
        }
        if (host == "raw.githubusercontent.com") {
            val segments = URI(t).rawPath.split('/').filter { it.isNotEmpty() }
            if (segments.size < 4) return "format: https://raw.githubusercontent.com/<pemilik>/<repo>/<branch>/<berkas>.json"
        }
        return null
    }

    internal fun sanitizeText(s: String, max: Int): String =
        s.filter { !it.isISOControl() }.trim().take(max)
}
