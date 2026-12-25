package com.vails.core.downloader.registry

import org.json.JSONObject
import java.io.File

enum class Outcome { OK, UNSUPPORTED, RATE_LIMITED, FAIL }

data class Health(
    val id: String,
    val okCount: Int = 0,
    val failCount: Int = 0,
    val consecutiveFail: Int = 0,
    val lastOkAt: Long = 0L,
    val lastFailAt: Long = 0L,
    val lastLatencyMs: Long = -1L,
    val lastMessage: String? = null,
    /** Dilewati (kecuali pass terakhir) sampai waktu ini — pemutus sirkuit agar daftar panjang tidak memperlambat unduhan. */
    val cooldownUntil: Long = 0L,
)

/**
 * Riwayat kesehatan endpoint. "Gagal" = jaringan/5xx/ditolak; platform tak didukung ([Outcome.UNSUPPORTED]) dan rate-limit
 * BUKAN kegagalan. 3 gagal berturut-turut → cooldown 5 mnt, berlipat dua tiap kegagalan berikutnya (maks 6 jam).
 */
class EndpointHealthStore(private val file: File? = null, private val clock: () -> Long = { System.currentTimeMillis() }) {
    private val map = HashMap<String, Health>()
    private var loaded = false

    @Synchronized
    fun record(id: String, outcome: Outcome, latencyMs: Long, message: String?) {
        ensureLoaded()
        val now = clock()
        val h = map[id] ?: Health(id)
        map[id] = when (outcome) {
            Outcome.OK -> h.copy(okCount = h.okCount + 1, consecutiveFail = 0, lastOkAt = now, lastLatencyMs = latencyMs, lastMessage = message ?: "OK", cooldownUntil = 0L)
            Outcome.UNSUPPORTED -> h.copy(lastLatencyMs = latencyMs, lastMessage = message)
            Outcome.RATE_LIMITED -> h.copy(lastLatencyMs = latencyMs, lastMessage = message, cooldownUntil = maxOf(h.cooldownUntil, now + RATE_COOLDOWN_MS))
            Outcome.FAIL -> {
                val n = h.consecutiveFail + 1
                val cd = if (n >= FAIL_THRESHOLD) minOf(BASE_COOLDOWN_MS shl (n - FAIL_THRESHOLD).coerceAtMost(10), MAX_COOLDOWN_MS) else 0L
                h.copy(failCount = h.failCount + 1, consecutiveFail = n, lastFailAt = now, lastLatencyMs = latencyMs, lastMessage = message, cooldownUntil = if (cd > 0) now + cd else h.cooldownUntil)
            }
        }
        persist()
    }

    @Synchronized fun get(id: String): Health? { ensureLoaded(); return map[id] }
    @Synchronized fun snapshot(): Map<String, Health> { ensureLoaded(); return HashMap(map) }
    @Synchronized fun isCooling(id: String): Boolean { ensureLoaded(); return (map[id]?.cooldownUntil ?: 0L) > clock() }
    @Synchronized fun reset(id: String? = null) { ensureLoaded(); if (id == null) map.clear() else map.remove(id); persist() }

    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val f = file ?: return
        try {
            if (!f.isFile) return
            val o = JSONObject(f.readText())
            o.keys().forEach { id ->
                val x = o.optJSONObject(id) ?: return@forEach
                map[id] = Health(
                    id, x.optInt("ok"), x.optInt("fail"), x.optInt("consec"), x.optLong("lastOk"), x.optLong("lastFail"),
                    x.optLong("lat", -1L), x.optString("msg", "").ifEmpty { null }, x.optLong("cool"),
                )
            }
        } catch (e: Exception) {
            map.clear()
        }
    }

    private fun persist() {
        val f = file ?: return
        try {
            val o = JSONObject()
            map.forEach { (id, h) ->
                o.put(id, JSONObject().put("ok", h.okCount).put("fail", h.failCount).put("consec", h.consecutiveFail)
                    .put("lastOk", h.lastOkAt).put("lastFail", h.lastFailAt).put("lat", h.lastLatencyMs)
                    .put("msg", h.lastMessage ?: "").put("cool", h.cooldownUntil))
            }
            FileRegistryCache.atomicWrite(f, o.toString().toByteArray(Charsets.UTF_8))
        } catch (e: Exception) {
            // kesehatan hanya pelengkap; gagal menyimpan tidak boleh mengganggu unduhan
        }
    }

    companion object {
        const val FAIL_THRESHOLD = 3
        const val BASE_COOLDOWN_MS = 5 * 60_000L
        const val MAX_COOLDOWN_MS = 6 * 3_600_000L
        const val RATE_COOLDOWN_MS = 60_000L
    }
}

/** Tautan contoh per platform untuk tombol "Tes ping" (posting publik dari dokumentasi btch/Cobalt/proyek ini). */
object SampleUrls {
    private val MAP = mapOf(
        "tiktok" to "https://www.tiktok.com/@scout2015/video/6718335390845095173",
        "instagram" to "https://www.instagram.com/p/ByxKbUSnubS/",
        "pinterest" to "https://www.pinterest.com/pin/29695678789181460/",
        "x" to "https://twitter.com/gofoodindonesia/status/1229369819511709697",
        "youtube" to "https://www.youtube.com/watch?v=C8mJ8943X80",
        "facebook" to "https://www.facebook.com/watch/?v=1393572814172251",
        "threads" to "https://www.threads.net/@cindyyuvia/post/C_Nqx3khgkI/",
        "soundcloud" to "https://soundcloud.com/issabella-marchelina/sisa-rasa-mahalini-official-audio",
        "spotify" to "https://open.spotify.com/track/3zakx7RAwdkUQlOoQ7SJRt",
        "douyin" to "https://v.douyin.com/ikq8axJ/",
        "kuaishou" to "https://v.kuaishou.com/JT195ZHT",
        "xiaohongshu" to "http://xhslink.com/o/21DKXV988zp".replace("http://", "https://"),
        "snackvideo" to "https://s.snackvideo.com/p/j9jKr9dR",
        "cocofun" to "https://www.icocofun.com/share/post/379250110809",
        "capcut" to "https://www.capcut.com/template-detail/7299286607478181121",
    )

    fun forPlatform(p: String?): String = MAP[p] ?: MAP.getValue("tiktok")
    fun forDescriptor(d: ProviderDescriptor): String = forPlatform(d.platforms.firstOrNull())
}
