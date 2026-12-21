package com.vails.core.downloader.registry

/**
 * Adapter yang DIIZINKAN. Registry Raw hanya berisi DATA (endpoint + metadata), bukan kode: tiap nilai di luar
 * enum ini ditolak oleh [RegistryValidator], jadi registry tidak bisa memasukkan perilaku baru ke aplikasi.
 *
 *  - [COBALT_V1]          `POST <endpoint>` JSON gaya Cobalt (tunnel/redirect/picker/error). Endpoint = base URL polos.
 *  - [GENERIC_JSON_MEDIA] `GET|POST <template>` dengan `{url}` dst.; URL media dicari generik di JSON (video/foto/audio).
 *  - [DIRECT_HTTP]        Bukan API: aturan "host ini menyajikan berkas langsung" (CDN tanpa ekstensi). Tanpa endpoint.
 */
enum class AdapterType {
    COBALT_V1, GENERIC_JSON_MEDIA, DIRECT_HTTP;

    companion object {
        /** Cocok persis (huruf besar). null bila tidak dikenal — tidak ada tebakan/normalisasi longgar. */
        fun parse(s: String?): AdapterType? = values().firstOrNull { it.name == s }
    }
}

/** Cara memanggil endpoint. Bawaan: COBALT_V1 → [POST_JSON], GENERIC_JSON_MEDIA → [GET]. */
enum class RequestMode {
    GET, POST_FORM, POST_JSON;

    companion object {
        fun parse(s: String?): RequestMode? = values().firstOrNull { it.name == s }
    }
}

/** Skema header untuk kunci API LOKAL milik pengguna. Kunci tidak pernah datang dari registry. */
enum class AuthScheme {
    NONE, API_KEY, BEARER;

    companion object {
        fun parse(s: String?): AuthScheme? = values().firstOrNull { it.name == s }
    }
}

enum class ProviderSource(val label: String) {
    BUILTIN("bawaan"), RAW("raw"), USER("saya")
}

/**
 * Satu provider dalam registry. Placeholder template (GENERIC_JSON_MEDIA): `{url}` (di-URL-encode), `{rawurl}` (mentah,
 * hanya di query), `{id}` (ID post hasil ekstraksi: pin/status/shortcode/video), `{user}` (handle, bawaan `i`).
 */
data class ProviderDescriptor(
    val id: String,
    val name: String,
    val adapter: AdapterType,
    val endpoint: String,
    val mode: RequestMode,
    /** Platform (huruf kecil: tiktok, instagram, pinterest, x, youtube, ...). Kosong = semua tautan media. */
    val platforms: Set<String> = emptySet(),
    /** Host (akhiran domain) untuk [AdapterType.DIRECT_HTTP]. */
    val hosts: Set<String> = emptySet(),
    /** Lebih kecil = lebih dulu. */
    val priority: Int = 1000,
    val enabled: Boolean = true,
    val auth: AuthScheme = AuthScheme.NONE,
    /** Jeda minimum antar-permintaan ke host ini (batas "1 permintaan/detik" API gratis). */
    val minIntervalMs: Long = 0L,
    val notes: String = "",
    val source: ProviderSource = ProviderSource.RAW,
    /** HANYA lokal (override pengguna / Settings lama). Selalu kosong untuk entri dari registry. */
    val apiKey: String = "",
) {
    fun appliesTo(platform: String): Boolean = platforms.isEmpty() || platform in platforms

    /** Host endpoint (huruf kecil) atau null untuk DIRECT_HTTP / template rusak. */
    fun endpointHost(): String? = try {
        java.net.URI(endpoint.replace(Regex("\\{[a-z]+\\}"), "x")).host?.lowercase()
    } catch (e: Exception) {
        null
    }

    fun matchesHost(host: String): Boolean {
        val h = host.lowercase()
        return hosts.any { h == it || h.endsWith(".$it") }
    }

    /** Kunci dedup: dua baris dengan adapter+mode+endpoint sama dianggap satu. */
    fun dedupKey(): String = "$adapter|$mode|${endpoint.lowercase()}|${hosts.sorted()}"

    companion object {
        fun defaultMode(adapter: AdapterType): RequestMode =
            if (adapter == AdapterType.COBALT_V1) RequestMode.POST_JSON else RequestMode.GET
    }
}

/** Dokumen registry yang sudah divalidasi. */
data class RegistryDocument(
    val schemaVersion: Int,
    val updatedAt: String?,
    val providers: List<ProviderDescriptor>,
)
