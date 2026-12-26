package com.vails

import com.vails.contract.ImportResult
import com.vails.contract.InstalledRegistry
import com.vails.contract.JsonInstalledRegistry
import com.vails.contract.ModuleId
import com.vails.contract.ModuleRouter
import com.vails.contract.PackageDispatcher
import com.vails.contract.PackageImporter
import com.vails.contract.PackageSpec
import com.vails.contract.PackageTypes
import com.vails.contract.SecurityUtils
import com.vails.contract.ZipGuard
import com.vails.core.downloader.registry.MemoryUserOverlayStore
import com.vails.core.downloader.registry.UserRegistryEditor
import com.vails.core.pkg.ConverterPresetHandler
import com.vails.core.pkg.EngineInstaller
import com.vails.core.pkg.HashStatus
import com.vails.core.pkg.ProviderBundleHandler
import com.vails.core.pkg.ThemePackHandler
import com.vails.core.theme.ThemeRegistry
import com.vails.features.converter.ConverterEntry
import com.vails.features.converter.PresetPacks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Aktivasi Sistem Paket: S-04 → S-02 → T-02. Handler yang diuji adalah handler produksi. */
class PackageSystemActivationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val packs by lazy { tmp.newFolder("packs") }
    private val registry by lazy { JsonInstalledRegistry(File(tmp.root, "installed_packages.json")) }
    private val themes by lazy { ThemeRegistry({ File(tmp.root, "themes") }, { emptyList() }, { "" }) }
    private val editor = UserRegistryEditor(MemoryUserOverlayStore())
    private var reloads = 0
    private val routed = ArrayList<ModuleId>()

    private val dispatcher by lazy {
        PackageDispatcher(
            listOf(
                ThemePackHandler({ themes }) { reloads++ },
                ProviderBundleHandler { editor },
                ConverterPresetHandler({ ModuleRouter.Mode.MONOLITH }) { module, payload ->
                    routed += module
                    ConverterEntry.importPreset(payload)
                },
            )
        )
    }

    private fun importer(reg: InstalledRegistry = registry) =
        PackageImporter(packs, reg, APP, listOf("arm64-v8a"), dispatcher)

    // ---------------------------------------------------------------- alat bantu

    private fun zip(vararg entries: Pair<String, String>): File =
        zipBytes(*entries.map { it.first to it.second.toByteArray() }.toTypedArray())

    private fun zipBytes(vararg entries: Pair<String, ByteArray>): File = tmp.newFile().also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
    }

    private fun PackageImporter.run(
        z: File,
        id: String = "pkg",
        version: Long = 1,
        spec: PackageSpec = PackageSpec(),
        selfHashed: Boolean = false,
    ) = importZip(z, id, version, SecurityUtils.sha256Hex(z), spec, selfHashed)

    private fun spec(type: String) = PackageSpec(packageType = type)

    private fun ok(r: ImportResult) = assertTrue(r.toString(), r is ImportResult.Success)

    private fun rejected(r: ImportResult, part: String, id: String = "pkg") {
        assertTrue(r.toString(), r is ImportResult.Rejected && part in r.reason)
        assertNull("registry tidak boleh mencatat $id", registry.get(id))
        assertFalse("folder $id tidak boleh ada", File(packs, id).exists())
    }

    private fun marker(id: String) = File(packs, "$id/${PackageTypes.MARKER}")

    private fun themeZip(id: String, name: String = "Tema") =
        zip("theme.md" to "---\nid: $id\nname: $name\n---\n")

    private fun providerZip(vararg ids: String): File {
        val list = ids.joinToString(",") { """{"id":"$it","name":"$it","adapter":"DIRECT_HTTP","priority":1,"hosts":["example.com"]}""" }
        return zip("providers.json" to """{"schemaVersion":1,"providers":[$list]}""")
    }

    private fun presetZip(params: String) = zip(
        "presets.json" to
            """{"schemaVersion":1,"presets":[{"id":"a","label":"A","group":"VIDEO","targetExt":"mp4","params":$params}]}"""
    )

    /** ZIP tanpa kompresi yang manifest.json-nya menyebut ukuran arsipnya sendiri (+[delta]). */
    private fun selfSizedZip(delta: Long): File {
        var size = 0L
        repeat(5) {
            val body = """{"sizeBytes":${size + delta}}""".toByteArray()
            val f = tmp.newFile()
            ZipOutputStream(f.outputStream()).use { z ->
                val e = ZipEntry("manifest.json")
                e.method = ZipEntry.STORED
                e.size = body.size.toLong()
                e.crc = CRC32().apply { update(body) }.value
                z.putNextEntry(e); z.write(body); z.closeEntry()
            }
            if (f.length() == size) return f
            size = f.length()
        }
        throw AssertionError("ukuran arsip tidak konvergen")
    }

    // ---------------------------------------------------------------- skenario

    @Test fun packageSystemActivation() {
        s04ManifestValidation()
        s02NativeNeedsOfficialHash()
        t02DispatchRollbackUninstall()
    }

    private fun s04ManifestValidation() {
        val pkg = importer()
        val plain = zip("a.txt" to "x")

        rejected(pkg.run(plain, spec = PackageSpec(minAppVersionCode = APP + 1)), "versionCode")
        rejected(pkg.run(plain, spec = PackageSpec(abis = listOf("x86"))), "ABI")
        rejected(pkg.run(plain, spec = PackageSpec(sizeBytes = plain.length() + 1)), "sizeBytes")
        rejected(pkg.run(plain, spec = spec("PLUGIN_APK")), "belum didukung")
        rejected(pkg.run(plain, spec = spec(PackageTypes.ENGINE_MODULE)), "belum didukung")

        // Aturan yang sama untuk manifest.json di dalam ZIP.
        fun inner(json: String) = pkg.run(zip("manifest.json" to json))
        rejected(inner("""{"minAppVersionCode":${APP + 1}}"""), "versionCode")
        rejected(inner("""{"abi":"x86"}"""), "ABI")
        rejected(inner("""{"packageType":"PLUGIN_APK"}"""), "belum didukung")
        rejected(inner("""{"packageType":"ENGINE_MODULE"}"""), "belum didukung")
        rejected(pkg.run(selfSizedZip(delta = 1)), "sizeBytes")

        // Yang sah lolos: universal, salah satu ABI perangkat, dan sizeBytes dalam yang cocok.
        ok(pkg.run(plain, id = "uni", spec = PackageSpec(abis = listOf("universal"), sizeBytes = plain.length())))
        ok(pkg.run(zip("manifest.json" to """{"abis":["x86","arm64-v8a"],"packageType":null}"""), id = "multi"))
        ok(pkg.run(selfSizedZip(delta = 0), id = "sized"))
    }

    private fun s02NativeNeedsOfficialHash() {
        val pkg = importer()
        rejected(
            pkg.run(zip("a.txt" to "x"), spec = spec(PackageTypes.ENGINE_MODULE), selfHashed = true),
            "SELF-HASHED",
        )
        for (name in listOf("lib/a.so", "a.so.1", "classes.dex", "a.jar", "a.APK", "a.aar")) {
            rejected(pkg.run(zip(name to "x"), selfHashed = true), "SELF-HASHED")
        }
        // Ekstensi diganti: tetap ketahuan dari isi berkas.
        val elf = byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1)
        rejected(pkg.run(zipBytes("data.bin" to elf), selfHashed = true), "SELF-HASHED")
        rejected(pkg.run(zipBytes("data.txt" to "dex\n035".toByteArray()), selfHashed = true), "SELF-HASHED")

        // Pemasang mesin hanya menerima VERIFIED.
        assertTrue(runCatching { EngineInstaller.requireVerified(HashStatus.SELF_HASHED) }.exceptionOrNull() is IOException)
        assertTrue(runCatching { EngineInstaller.requireVerified(HashStatus.MISMATCH) }.exceptionOrNull() is IOException)
        EngineInstaller.requireVerified(HashStatus.VERIFIED)
    }

    private fun t02DispatchRollbackUninstall() {
        themeCases()
        providerCases()
        presetCases()
    }

    private fun themeCases() {
        val pkg = importer()
        ok(pkg.run(themeZip("tema-a"), id = "t"))
        assertFalse("paket tanpa tipe tidak punya receipt", marker("t").exists())
        // Tanpa packageType = asset pack biasa; upgrade berikut memberi tipe dan receipt.
        ok(pkg.run(themeZip("tema-a"), id = "t", version = 2, spec = spec(PackageTypes.THEME_PACK)))
        assertTrue(marker("t").readText().contains("tema-a"))
        assertNotNull(themes.find("tema-a"))
        assertTrue(reloads > 0)

        // Paket lain tidak boleh mengambil alih ID tema yang sudah ada.
        rejected(pkg.run(themeZip("tema-a"), id = "rival", spec = spec(PackageTypes.THEME_PACK)), "sudah dipakai", "rival")

        // Pencatatan gagal setelah handler sukses: tema versi lama kembali utuh.
        val failing = object : InstalledRegistry {
            override fun get(id: String) = registry.get(id)
            override fun put(id: String, versionCode: Long): Unit = throw IOException("disk penuh")
        }
        val before = marker("t").readText()
        for (next in listOf(themeZip("tema-b"), themeZip("tema-a", "Baru"))) {
            assertTrue(importer(failing).run(next, id = "t", version = 3, spec = spec(PackageTypes.THEME_PACK)) is ImportResult.Rejected)
            assertEquals("Tema", themes.find("tema-a")?.spec?.name)
            assertNull(themes.find("tema-b"))
            assertEquals(before, marker("t").readText())
            assertEquals(2L, registry.get("t"))
        }

        // Upgrade sukses dengan ID baru membuang tema lama.
        ok(pkg.run(themeZip("tema-c"), id = "t", version = 3, spec = spec(PackageTypes.THEME_PACK)))
        assertNull(themes.find("tema-a"))
        assertNotNull(themes.find("tema-c"))

        // Ganti tipe saat upgrade melepas pemasangan milik tipe lama.
        ok(pkg.run(providerZip("prov-x"), id = "t", version = 4, spec = spec(PackageTypes.PROVIDER_BUNDLE)))
        assertNull(themes.find("tema-c"))
        assertEquals(listOf("prov-x"), editor.overlay().added.map { it.id })

        assertTrue(pkg.uninstall("t"))
        assertTrue(editor.overlay().added.isEmpty())
        assertFalse(File(packs, "t").exists())
        assertNull(registry.get("t"))

        // Uninstall tema membersihkan tema, folder, receipt, dan registry.
        ok(pkg.run(themeZip("tema-d"), id = "t2", spec = spec(PackageTypes.THEME_PACK)))
        assertTrue(pkg.uninstall("t2"))
        assertNull(themes.find("tema-d"))
        assertFalse(marker("t2").exists())
        assertFalse(File(packs, "t2").exists())
        assertNull(registry.get("t2"))
    }

    private fun providerCases() {
        val pkg = importer()
        ok(pkg.run(providerZip("milik-a"), id = "p1", spec = spec(PackageTypes.PROVIDER_BUNDLE)))
        assertFalse("provider bundle harus nonaktif", editor.overlay().added.single().enabled)

        // Ditolak handler (ID bentrok): tidak ada sisa apa pun.
        rejected(
            pkg.run(providerZip("baru", "milik-a"), id = "p2", spec = spec(PackageTypes.PROVIDER_BUNDLE)),
            "sudah dipakai",
            "p2",
        )
        assertEquals(listOf("milik-a"), editor.overlay().added.map { it.id })

        // Upgrade yang ditolak: versi lama dan receipt-nya tetap.
        val before = marker("p1").readText()
        val bad = zip("providers.json" to "bukan json")
        assertTrue(pkg.run(bad, id = "p1", version = 2, spec = spec(PackageTypes.PROVIDER_BUNDLE)) is ImportResult.Rejected)
        assertEquals(before, marker("p1").readText())
        assertEquals(1L, registry.get("p1"))

        assertTrue(pkg.uninstall("p1"))
        assertTrue(editor.overlay().added.isEmpty())
        assertFalse(File(packs, "p1").exists())
    }

    private fun presetCases() {
        val pkg = importer()
        rejected(
            pkg.run(presetZip("""{"outName":"../x"}"""), id = "c", spec = spec(PackageTypes.CONVERTER_PRESET)),
            "parameter tidak diizinkan",
            "c",
        )
        ok(pkg.run(presetZip("""{"crf":"28"}"""), id = "c", spec = spec(PackageTypes.CONVERTER_PRESET)))
        assertEquals(listOf(ModuleId.CONVERTER, ModuleId.CONVERTER), routed)
        assertEquals(listOf("pack.c.a"), PresetPacks.load(packs).map { it.id })
        assertTrue(marker("c").isFile)

        assertTrue(pkg.uninstall("c"))
        assertTrue(PresetPacks.load(packs).isEmpty())
        assertFalse(File(packs, "c").exists())
        assertNull(registry.get("c"))
    }

    // ---------------------------------------------------------------- keamanan arsip

    @Test fun zipRatioBombRejected() {
        val bomb = zipBytes("big.bin" to ByteArray(20 * 1024 * 1024))
        assertTrue(ZipGuard.inspect(bomb, tmp.newFolder()) is ZipGuard.Verdict.Bad)
        rejected(importer().run(bomb), "Rasio kompresi")
    }

    @Test fun zipSlipRejected() = rejected(importer().run(zip("../evil" to "x")), "Zip Slip")

    private companion object {
        const val APP = 58L
    }
}
