package com.vails

import com.vails.contract.PackageImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PackageRecoverTest {
    @Test
    fun restoresUncommittedBackup() {
        val root = Files.createTempDirectory("packs").toFile()
        File(root, ".backup-a.b").apply { mkdirs() }.resolve("v").writeText("lama")
        File(root, "a.b").apply { mkdirs() }.resolve("v").writeText("baru")
        File(root, ".staging-a.b").mkdirs()
        assertEquals(listOf("a.b"), PackageImporter.recoverFolders(root))
        assertEquals("lama", File(root, "a.b/v").readText())
        assertFalse(File(root, ".staging-a.b").exists())
        root.deleteRecursively()
    }
}
