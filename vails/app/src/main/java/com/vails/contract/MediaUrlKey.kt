package com.vails.contract

import java.net.URI
import java.net.URISyntaxException

/**
 * Kunci URL ternormalisasi untuk dedup & penautan catatan (Kotlin murni).
 * Membuang parameter pelacak, fragment, "www."/"m.", dan mengurutkan query.
 *
 * CATATAN MERGE 1.1.7: UrlClassifier milik 1.1.7 akan punya normalisasi yang lebih lengkap
 * (expand shortlink). Setelah digabung, ganti isi [of] dengan pemanggilan ke sana; pemanggil tidak berubah.
 */
object MediaUrlKey {
    private val TRACKING_EXACT = setOf(
        "fbclid", "gclid", "dclid", "msclkid", "igshid", "igsh", "si", "feature", "ref", "ref_src", "ref_url",
        "is_from_webapp", "sender_device", "sender_web_id", "_r", "_t", "_d", "share_app_id", "share_link_id",
        "share_item_id", "social_sharing", "u_code", "timestamp", "user_id", "tt_from", "enter_from", "mibextid", "s", "t",
    )

    private fun isTracking(name: String): Boolean {
        val n = name.lowercase()
        return n in TRACKING_EXACT || n.startsWith("utm_") || n.startsWith("share_") || n.startsWith("_ga")
    }

    /** null bila bukan URL http(s) yang valid. */
    fun of(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val uri = try {
            URI(text)
        } catch (e: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        var host = uri.host?.lowercase() ?: return null
        if (host.startsWith("www.")) host = host.removePrefix("www.")
        if (host.startsWith("m.")) host = host.removePrefix("m.")
        val path = (uri.rawPath ?: "").trimEnd('/')
        val query = (uri.rawQuery ?: "")
            .split('&')
            .filter { it.isNotEmpty() }
            .filterNot { isTracking(it.substringBefore('=')) }
            .sorted()
            .joinToString("&")
        val port = if (uri.port != -1 && !((scheme == "https" && uri.port == 443) || (scheme == "http" && uri.port == 80))) ":${uri.port}" else ""
        return "https://$host$port$path" + if (query.isEmpty()) "" else "?$query"
    }

    fun same(a: String?, b: String?): Boolean {
        val ka = of(a) ?: return false
        return ka == of(b)
    }
}
