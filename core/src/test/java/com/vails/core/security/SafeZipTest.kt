package com.vails.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SafeZipTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun makeZip(vararg entries: Pair<String, String>): File {
        val f = tmp.newFile()
        ZipOutputStream(f.outputStream()).use { z ->
            entries.forEach { (name, body) ->
                z.putNextEntry(ZipEntry(name))
                z.write(body.toByteArray())
                z.closeEntry()
            }
        }
        return f
    }

    @Test
    fun extractsNormalFiles() {
        val zip = makeZip("lut/a.cube" to "A", "font/b.txt" to "B")
        val dest = tmp.newFolder("out")
        SafeZip.extract(zip, dest)
        assertEquals("A", File(dest, "lut/a.cube").readText())
        assertEquals("B", File(dest, "font/b.txt").readText())
    }

    @Test
    fun rejectsParentTraversal() {
        val zip = makeZip("../evil.txt" to "x")
        val dest = tmp.newFolder("out")
        try {
            SafeZip.extract(zip, dest)
            fail("harus melempar ZipSlipException")
        } catch (e: ZipSlipException) {
        }
        assertFalse(File(dest.parentFile, "evil.txt").exists())
    }

    @Test
    fun rejectsAbsoluteAndBackslashTraversal() {
        val root = tmp.newFolder("r")
        for (name in listOf("/etc/passwd", "..\\evil.txt", "C:\\x.txt", "a/../../evil.txt")) {
            try {
                SafeZip.resolveSafe(root, name)
                fail("harus menolak: $name")
            } catch (e: ZipSlipException) {
            }
        }
    }

    @Test
    fun writesNothingIfAnyEntryIsMalicious() {
        val zip = makeZip("ok.txt" to "ok", "../evil.txt" to "x")
        val dest = tmp.newFolder("out")
        try {
            SafeZip.extract(zip, dest)
            fail("harus melempar ZipSlipException")
        } catch (e: ZipSlipException) {
        }
        assertFalse(File(dest, "ok.txt").exists())
    }

    @Test
    fun enforcesLimits() {
        val zip = makeZip("a.txt" to "12345", "b.txt" to "12345")
        try {
            SafeZip.extract(zip, tmp.newFolder("o1"), maxEntries = 1)
            fail("harus gagal karena batas entri")
        } catch (e: IOException) {
        }
        try {
            SafeZip.extract(zip, tmp.newFolder("o2"), maxTotalBytes = 6)
            fail("harus gagal karena batas ukuran")
        } catch (e: IOException) {
        }
        assertTrue(true)
    }
}
