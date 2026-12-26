package com.vails

import com.vails.contract.*
import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EditorTierTest {
    private fun temp() = Files.createTempDirectory("ed").toFile()

    @Test fun everyCombinationOfThreeVariantsResolves() {
        val all = EditorTier.values()
        for (mask in 0 until 8) {
            val picked = all.filterIndexed { i, _ -> mask and (1 shl i) != 0 }
            // Tiap tier datang dari sumber terpisah, seperti modul/paket berbeda.
            val profile = EditorCapabilities.resolve(*picked.map { listOf(" ${it.name.lowercase()} ") }.toTypedArray())
            val expected = EditorTier.values().toSet() // ketiganya bawaan
            assertEquals("mask $mask", expected, profile.tiers)
            assertEquals("mask $mask", expected.flatMap { it.features }.toSet(), profile.features)
        }
    }

    @Test fun basicTimelineAndStudioOpen() {
        val open = EditorCapabilities.resolve().tiers
        mapOf("BASIC" to EditorTier.SIMPLE, "timeline" to EditorTier.TIMELINE, " Studio " to EditorTier.STUDIO).forEach { (name, tier) ->
            assertEquals(tier, EditorCapabilities.requested(name, EditorTier.SIMPLE, open))
        }
        assertEquals(EditorTier.SIMPLE, EditorCapabilities.requested("PRO", EditorTier.STUDIO, open))
        assertEquals(EditorTier.STUDIO, EditorCapabilities.requested(null, EditorTier.STUDIO, open))
    }

    @Test fun switchingTierKeepsStateAndHistory() {
        val engine = EditorEngine()
        engine.apply(EditState(filter = "mono"))
        engine.apply(EditState(filter = "sepia"))
        engine.undo()
        val before = engine.state
        val open = EditorCapabilities.resolve().tiers
        var tier = EditorTier.SIMPLE
        for (name in listOf("TIMELINE", "STUDIO", "BASIC")) {
            tier = EditorCapabilities.requested(name, tier, open)
            val project = EditorProject("content://a", tier, engine.state)
            assertEquals(project, EditorProject.decode(project.encode()))
            assertEquals(before, engine.state)
            assertTrue(engine.canUndo && engine.canRedo)
        }
    }

    @Test fun eachFeatureBelongsToExactlyOneTier() {
        val owned = EditorTier.values().flatMap { it.features }
        assertEquals(owned.size, owned.toSet().size)
        assertEquals(EditorFeature.values().toSet(), owned.toSet())
    }

    @Test fun exportCommitsAndRemovesStage() {
        val cache = temp(); val out = temp(); val seen = mutableListOf<MediaAsset>()
        val a = EditorEngine().export(cache, out, "e.jpg", "image/jpeg", AssetSink { seen.add(it) }) { it.writeText("baru") }
        assertEquals(listOf(a), seen)
        assertEquals("baru", File(out, "e.jpg").readText())
        assertTrue(cache.list()!!.isEmpty())
    }

    @Test fun exportRollsBackOnWriteOrIndexFailure() {
        val cache = temp(); val out = temp(); val seen = mutableListOf<MediaAsset>()
        val engine = EditorEngine()
        engine.apply(EditState(filter = "mono"))
        assertThrows(IllegalStateException::class.java) {
            engine.export(cache, out, "e.jpg", "image/jpeg", AssetSink { seen.add(it) }) { it.writeText("separuh"); error("encoder") }
        }
        assertThrows(CommitException::class.java) {
            engine.export(cache, out, "e.jpg", "image/jpeg", AssetSink { error("index") }) { it.writeText("penuh") }
        }
        assertThrows(CommitException::class.java) {
            engine.export(cache, out, "e.jpg", "image/jpeg", AssetSink { seen.add(it) }) { }
        }
        assertTrue(seen.isEmpty())
        assertTrue(out.list().orEmpty().isEmpty())
        assertTrue(cache.list()!!.isEmpty())
        assertEquals("mono", engine.state.filter) // edit tidak hilang karena ekspor gagal
    }

    @Test fun projectRoundTripKeepsEverything() {
        val state = EditState(.2f, 1.5f, .5f, "sepia", true, "4:5", "warm", listOf(Keyframe(10, .1f, true)), "content://lut",
            5, 900, "content://top", "screen", .25f, 90, "circle", "content://music", .75f, 40)
        val project = EditorProject("content://src", EditorTier.TIMELINE, state)
        val file = File(temp(), "editor/project.json")
        project.save(file)
        assertEquals(project, EditorProject.decode(file.readText()))
    }

    @Test fun oldProjectWithoutNewKeysStillLoads() {
        val old = """{"tier":"LAMA","exposure":0,"contrast":1,"saturation":1,"filter":"none","vignette":false,"crop":"true","grade":"none","keys":[]}"""
        val p = EditorProject.decode(old)
        assertEquals("1:1", p.state.crop)
        assertEquals(EditorTier.SIMPLE, p.tier)
    }

    @Test fun editedVideoNeedsRender() {
        assertFalse(EditState(inMs = 100, outMs = 900).needsRender)
        assertTrue(EditState(filter = "mono").needsRender)
        assertTrue(EditState(crop = "1:1").needsRender)
        assertTrue(EditState(exposureKeys = listOf(Keyframe(0, .1f))).needsRender)
    }

    @Test fun keyframesAreAnimatedInRender() {
        val state = EditState(inMs = 1000, exposureKeys = listOf(Keyframe(1000, 0f), Keyframe(3000, .4f)))
        val parts = VideoRender.exposureSegments(state, 4000)
        assertEquals(0L, parts.first().first)
        assertEquals(4000L, parts.last().second)
        parts.zipWithNext().forEach { (a, b) -> assertEquals(a.second, b.first) }
        assertTrue(parts.first().third < .03f)
        assertEquals(.4f, parts.last().third, .001f)
        assertTrue(VideoRender.videoFilter(state, null, 0, 4000).contains("enable='gte(t,"))
        assertFalse(VideoRender.videoFilter(EditState(), null, 0, 4000).contains("enable="))
        // Video panjang tetap dibatasi agar graf filter tidak membengkak.
        val many = EditState(exposureKeys = (0..40).map { Keyframe(it * 1000L, if (it % 2 == 0) -.5f else .5f) })
        assertTrue(VideoRender.exposureSegments(many, 40_000).size <= 120)
    }

    @Test fun appendedClipsAreConcatenated() {
        val state = EditState(clips = listOf(Clip("content://b", 3000, 500, 2000)), track2 = "m")
        assertTrue(state.needsRender)
        val args = VideoRender.args(state, "a", "out", null, "music", null, true, 1000,
            clips = listOf(VideoRender.ClipInput("b", 500, 2000, false)), size = 641 to 480)
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue(graph.contains("concat=n=2:v=1:a=1") && graph.contains("anullsrc") && graph.contains("scale=640:480"))
        assertTrue(graph.contains("[ca][m]amix"))
        assertTrue(graph.contains("[2:a]volume")) // musik setelah dua video
    }

    @Test fun contrastAndSaturationKeysAnimate() {
        val state = EditState().withKeys(KeyParam.CONTRAST, listOf(Keyframe(2000, 1.4f), Keyframe(0, .8f)))
        assertEquals(1.1f, state.valueAt(KeyParam.CONTRAST, 1000), .001f)
        assertTrue(state.needsRender)
        val graph = VideoRender.videoFilter(state, null, 0, 2000)
        assertTrue(graph.split("colorchannelmixer=").size > 3 && graph.contains("enable="))
    }

    @Test fun clipsAndNewKeysSurviveSave() {
        val state = EditState(contrastKeys = listOf(Keyframe(1, 1.2f)), saturationKeys = listOf(Keyframe(2, .5f, true)),
            clips = listOf(Clip("content://b", 900, 10, 800)))
        val project = EditorProject("content://a", EditorTier.TIMELINE, state)
        assertEquals(project, EditorProject.decode(project.encode()))
    }

    @Test fun packExportProfilesAreValidated() {
        val dir = temp()
        val file = File(dir, "editor-presets.json")
        file.writeText("""{"schemaVersion":1,"presets":[],"exportProfiles":[{"id":"reel","label":"Reel","videoHeight":1920,"videoMbps":8}]}""")
        assertTrue(EditorPresets.parse(dir).isEmpty())
        assertEquals("8M", EditorPresets.exportProfiles(dir).single().videoBitrate)
        file.writeText("""{"schemaVersion":1,"presets":[],"exportProfiles":[{"id":"x","label":"x","videoMbps":500}]}""")
        assertThrows(IllegalArgumentException::class.java) { EditorPresets.parse(dir) }
    }

    @Test fun renderGraphOrder() {
        assertEquals(2, RenderGraph.build(EditState(), 0).size)
        val nodes = RenderGraph.build(EditState(lut = "l", overlay = "o", vignette = true), 7)
        assertEquals(
            listOf("Transform", "Color", "Lut", "Overlay", "Vignette"),
            nodes.map { it.javaClass.simpleName },
        )
    }

    @Test fun exportProfilesScaleWithoutUpscaling() {
        val social = ExportProfiles.byId("social")
        assertEquals(1080 to 540, social.fit(2000, 1000))
        assertEquals(400 to 300, social.fit(400, 300))
        assertEquals(ExportProfiles.DEFAULT, ExportProfiles.byId("tidak-ada"))
        val args = VideoRender.args(EditState(), "in", "out", null, null, null, true, 1000, ExportProfiles.byId("web"))
        assertTrue(args.contains("2M"))
        assertTrue(args[args.indexOf("-filter_complex") + 1].contains("min(720,ih)"))
    }
}
