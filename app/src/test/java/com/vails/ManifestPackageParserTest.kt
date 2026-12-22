package com.vails

import com.vails.core.downloader.engine.ManifestPackageStrategy.Companion.parse
import com.vails.core.downloader.engine.ManifestPackageStrategy.Parsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestPackageParserTest {
    private val sha = "a".repeat(64)
    private fun doc(body: String) = """{"schemaVersion":1,"packages":[{"id":"p","versionCode":1,$body}]}"""
    private fun ok(body: String) = (parse(doc(body), null) as Parsed.Ok).pkg

    @Test fun nestedDownload() {
        val p = ok(""""packageType":"theme_pack","minAppVersionCode":50,"download":{"url":"https://a.example.com/x.zip","sha256":"$sha","sizeBytes":10}""")
        assertEquals("https://a.example.com/x.zip", p.url)
        assertEquals("THEME_PACK", p.spec.packageType)
        assertEquals(10L, p.spec.sizeBytes)
        assertEquals(50L, p.spec.minAppVersionCode)
    }

    @Test fun flatFallback() {
        assertEquals(sha, ok(""""url":"https://a.example.com/x.zip","sha256":"$sha"""").sha256)
    }

    @Test fun rejectsBadMetadata() {
        assertTrue(parse(doc(""""url":"https://a.example.com/x.zip","sha256":"$sha","sizeBytes":"besar""""), null) is Parsed.Bad)
        assertTrue(parse(doc(""""download":{"url":"http://a.example.com/x.zip","sha256":"$sha"}"""), null) is Parsed.Bad)
    }

    @Test fun releaseManifestParsesAndMatchesGradleVersion() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val file = File(root, "release/manifest.json")
        assertTrue("Tidak ada: ${file.path}", file.isFile)
        val manifest = file.readText()
        val parsed = parse(manifest, "engine.ffmpeg")
        assertTrue("${file.path}: ${(parsed as? Parsed.Bad)?.reason}", parsed is Parsed.Ok)
        val gradle = File(root, "app/build.gradle.kts").readText()
        val json = org.json.JSONObject(manifest)
        assertEquals(Regex("versionCode = (\\d+)").find(gradle)!!.groupValues[1].toInt(), json.getInt("versionCode"))
        assertEquals(Regex("versionName = \"([^\"]+)\"").find(gradle)!!.groupValues[1], json.getString("versionName"))
    }
}
