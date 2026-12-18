package com.vails.core.security

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

class ChecksumMismatchException(message: String) : Exception(message)

object Sha256 {
    private val HEX64 = Regex("^[0-9a-fA-F]{64}$")

    fun isValidHex(value: String): Boolean = HEX64.matches(value.trim())

    fun ofBytes(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    fun of(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return toHex(md.digest())
    }

    /** true hanya jika [expected] berformat 64 hex valid DAN cocok dengan hash [file]. */
    fun verify(file: File, expected: String): Boolean {
        val exp = expected.trim()
        if (!isValidHex(exp)) return false
        return MessageDigest.isEqual(of(file).toByteArray(), exp.lowercase().toByteArray())
    }

    /** Parse isi SHA256SUMS.txt ("<hash>  <nama>" atau "<hash> *<nama>") -> nama -> hash. */
    fun parseSums(text: String): Map<String, String> {
        val result = linkedMapOf<String, String>()
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.forEach { line ->
            val sep = line.indexOfFirst { it == ' ' || it == '\t' }
            if (sep <= 0) return@forEach
            val hash = line.substring(0, sep)
            val name = line.substring(sep).trim().removePrefix("*")
            if (isValidHex(hash) && name.isNotEmpty()) result[name] = hash.lowercase()
        }
        return result
    }

    private fun toHex(bytes: ByteArray): String =
        buildString(bytes.size * 2) { bytes.forEach { append("%02x".format(it)) } }
}
