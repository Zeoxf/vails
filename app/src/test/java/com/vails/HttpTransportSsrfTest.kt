package com.vails

import com.vails.core.downloader.CancelToken
import com.vails.core.downloader.exec.HttpTransport
import com.vails.core.downloader.registry.HostPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

class HttpTransportSsrfTest {
    private val opened = ArrayList<Fake>()

    private class Fake(url: URL, private val location: String?) : HttpURLConnection(url) {
        val sent = HashMap<String, String>()
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
        override fun setRequestProperty(key: String, value: String) { sent[key] = value }
        override fun getResponseCode() = if (location != null) 302 else 200
        override fun getHeaderField(name: String) = if (name == "Location") location else null
        override fun getInputStream() = ByteArrayInputStream("ok".toByteArray())
    }

    private fun transport(redirects: Map<String, String> = emptyMap(), dns: Map<String, String> = emptyMap()) =
        HttpTransport(
            open = { u -> Fake(u, redirects[u.toString()]).also { opened += it } },
            resolver = HostPolicy.Resolver { listOf(InetAddress.getByName(dns[it] ?: "93.184.216.34")) },
        )

    private fun request(t: HttpTransport, url: String) = t.request("GET", url, null, emptyMap(), 100, CancelToken())

    @Test fun requestBlocksLiteralAndPrivateDns() {
        val t = transport(dns = mapOf("evil.example.com" to "10.0.0.5", "meta.example.com" to "169.254.169.254"))
        for (url in listOf("https://127.0.0.1/", "https://[::1]/", "https://localhost/", "https://2130706433/",
            "https://evil.example.com/", "https://meta.example.com/")) {
            assertTrue(url, request(t, url) is HttpTransport.HttpResponse.Fatal)
        }
        assertTrue(opened.isEmpty())
    }

    @Test fun redirectHopToPrivateIsBlockedBeforeConnect() {
        for (target in listOf("https://192.168.1.1/x", "https://evil.example.com/x", "http://a.example.com/x")) {
            opened.clear()
            val t = transport(mapOf("https://a.example.com/s" to target), mapOf("evil.example.com" to "127.0.0.1"))
            assertTrue(target, t.fetchBytes("https://a.example.com/s", 100, CancelToken()) is HttpTransport.BytesResult.Fatal)
            assertEquals(target, 1, opened.size)
        }
    }

    @Test fun sensitiveHeadersDroppedWhenHostChanges() {
        val t = transport(mapOf(
            "https://a.example.com/1" to "https://a.example.com/2",
            "https://a.example.com/2" to "https://b.example.com/3",
            "https://b.example.com/3" to "https://a.example.com/4",
        ))
        val part = com.vails.core.downloader.exec.PartFile(java.io.File.createTempFile("part", ".part").apply { delete() })
        t.download("https://a.example.com/1", part, CancelToken(), { _, _ -> }, 100, false,
            mapOf("Authorization" to "k", "Cookie" to "c", "X-Api-Key" to "x", "Referer" to "r"))
        assertEquals("k", opened[1].sent["Authorization"])
        for (hop in listOf(opened[2], opened[3])) {
            assertNull(hop.sent["Authorization"]); assertNull(hop.sent["Cookie"]); assertNull(hop.sent["X-Api-Key"])
            assertEquals("r", hop.sent["Referer"])
        }
    }
}
