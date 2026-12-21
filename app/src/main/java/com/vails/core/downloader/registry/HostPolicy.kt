package com.vails.core.downloader.registry

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Kebijakan host anti-SSRF. Dua lapis:
 *  1. [literalHostError] — murni teks, dipakai saat validasi registry/override: menolak IP literal (IPv4/IPv6/desimal/hex),
 *     `localhost`, nama satu-label, dan akhiran internal (`.local`, `.internal`, ...). Host harus nama DNS publik ASCII.
 *  2. [dnsError] — saat runtime, resolve DNS dan tolak bila SALAH SATU alamat privat/loopback/link-local/CGNAT/ULA
 *     (mencegah nama publik yang menunjuk ke jaringan lokal). Tidak sempurna terhadap DNS-rebinding setelah pengecekan;
 *     lapis lain: redirect tidak diikuti pada permintaan API, dan semua URL harus https.
 */
object HostPolicy {

    private val BLOCKED_SUFFIX = listOf(
        ".local", ".localhost", ".internal", ".lan", ".home", ".corp", ".intranet", ".private", ".localdomain", ".test", ".invalid",
    )
    private val LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    private val NUMERIC_TLD = Regex("^(0x[0-9a-f]*|[0-9]+)$")

    /** null = host tampak sebagai nama DNS publik yang wajar; selain itu alasan penolakan. */
    fun literalHostError(rawHost: String?): String? {
        val host = rawHost?.trim()?.lowercase()?.trimEnd('.') ?: return "host kosong"
        if (host.isEmpty()) return "host kosong"
        if (host.length > 253) return "host terlalu panjang"
        if (host.startsWith("[") || ':' in host) return "IPv6 literal tidak diizinkan"
        if (host == "localhost") return "localhost tidak diizinkan"
        if (BLOCKED_SUFFIX.any { host.endsWith(it) }) return "host internal tidak diizinkan ($host)"
        val labels = host.split('.')
        if (labels.size < 2) return "host satu-label tidak diizinkan ($host)"
        if (labels.any { !LABEL.matches(it) }) return "host memuat karakter tidak valid ($host)"
        if (NUMERIC_TLD.matches(labels.last())) return "IP literal tidak diizinkan ($host)"
        return null
    }

    fun isPrivateOrLocal(addr: InetAddress): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress || addr.isMulticastAddress
        ) return true
        val b = addr.address
        if (addr is Inet4Address) {
            val a0 = b[0].toInt() and 0xFF
            val a1 = b[1].toInt() and 0xFF
            return a0 == 0 ||                                   // 0.0.0.0/8
                (a0 == 100 && a1 in 64..127) ||                  // CGNAT 100.64.0.0/10
                (a0 == 192 && a1 == 0 && (b[2].toInt() and 0xFF) == 0) || // 192.0.0.0/24
                (a0 == 198 && (a1 == 18 || a1 == 19)) ||         // benchmark 198.18.0.0/15
                a0 >= 240                                        // reserved + broadcast
        }
        if (addr is Inet6Address) {
            if ((b[0].toInt() and 0xFE) == 0xFC) return true     // ULA fc00::/7
            // NAT64 64:ff9b::/96 membawa IPv4 di 4 byte terakhir.
            val nat64 = b[0].toInt() == 0x00 && b[1].toInt() == 0x64 && (b[2].toInt() and 0xFF) == 0xFF && (b[3].toInt() and 0xFF) == 0x9B &&
                (4..11).all { b[it].toInt() == 0 }
            if (nat64) return isPrivateOrLocal(InetAddress.getByAddress(b.copyOfRange(12, 16)))
        }
        return false
    }

    fun interface Resolver {
        fun resolve(host: String): List<InetAddress>
    }

    val SYSTEM = Resolver { host -> InetAddress.getAllByName(host).toList() }

    /** null = aman (atau DNS gagal — koneksi nanti ikut gagal, bukan risiko SSRF). */
    fun dnsError(host: String, resolver: Resolver = SYSTEM): String? {
        val addrs = try {
            resolver.resolve(host)
        } catch (e: UnknownHostException) {
            return null
        } catch (e: Exception) {
            return null
        }
        val bad = addrs.firstOrNull { isPrivateOrLocal(it) } ?: return null
        return "$host menunjuk ke alamat privat/lokal (${bad.hostAddress})"
    }
}
