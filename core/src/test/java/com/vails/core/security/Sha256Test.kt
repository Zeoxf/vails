package com.vails.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Sha256Test {
    @get:Rule
    val tmp = TemporaryFolder()

    private val abc = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    @Test
    fun knownVector() {
        assertEquals(abc, Sha256.ofBytes("abc".toByteArray()))
    }

    @Test
    fun verifyFile() {
        val f = tmp.newFile("a.bin").apply { writeText("abc") }
        assertEquals(abc, Sha256.of(f))
        assertTrue(Sha256.verify(f, abc))
        assertTrue(Sha256.verify(f, abc.uppercase()))
        assertFalse(Sha256.verify(f, "0".repeat(64)))
        assertFalse(Sha256.verify(f, "bukan-hex"))
        assertFalse(Sha256.verify(f, ""))
    }

    @Test
    fun parseSums() {
        val map = Sha256.parseSums("$abc  a.apk\n${abc} *b.zip\n# komentar\nrusak\n")
        assertEquals(setOf("a.apk", "b.zip"), map.keys)
        assertEquals(abc, map["a.apk"])
    }
}
