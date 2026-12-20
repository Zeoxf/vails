package com.vails.core.downloader.provider

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.UrlClassifier
import com.vails.core.downloader.UrlRules
import com.vails.core.downloader.exec.HttpTransport
import java.net.URI

/**
 * Expand shortlink (vt/vm.tiktok.com, tiktok.com/t/…) dengan mengikuti `Location` secara manual (maks 3 lompatan, https saja).
 * Padanan `resolveVT` di bot WA (`curl -sL … %{url_effective}`), tetapi tiap lompatan divalidasi. Boleh gagal → null.
 */
internal class ShortlinkExpander(private val transport: HttpTransport) {

    fun expand(short: String, token: CancelToken): String? {
        var current = short
        repeat(3) {
            val r = transport.request(
                "GET", current, null,
                mapOf("Accept" to "text/html", "User-Agent" to HttpTransport.BROWSER_UA), 4 * 1024, token,
            )
            if (r !is HttpTransport.HttpResponse.Ok || r.code !in 300..399) return current.takeIf { it != short }
            val loc = r.location?.trim().orEmpty()
            if (loc.isEmpty()) return null
            current = runCatching { URI(current).resolve(loc).toString() }.getOrNull() ?: return null
            if (UrlRules.validate(current) != null) return null
            if (UrlClassifier.tiktokVideoId(current) != null) return current
        }
        return current.takeIf { it != short }
    }
}
