package com.vails

import com.vails.contract.*
import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EditorTest {
    @Test fun combinesTiersWithSimpleFallback() {
        assertEquals(EditorTier.values().toSet(), EditorCapabilities.effectiveTiers(listOf("???"))) // tier bawaan
        val all = EditorCapabilities.effectiveTiers(listOf("studio"), listOf("TIMELINE"))
        assertEquals(EditorTier.values().toSet(), all)
        assertEquals(EditorFeature.values().toSet(), EditorCapabilities.effectiveCapabilities(all))
    }

    private fun stage(dir: File) = File(dir, "s.tmp").apply { writeText("data") }

    @Test fun commitWritesFileAndIndex() {
        val dir = Files.createTempDirectory("ed").toFile()
        val seen = mutableListOf<MediaAsset>()
        val a = EditorEngine().commit(stage(dir), File(dir, "out"), "e.jpg", "image/jpeg", AssetSink { seen.add(it) })
        assertEquals(listOf(a), seen)
        assertTrue(File(dir, "out/e.jpg").isFile)
    }

    @Test fun indexFailureRollsBack() {
        val dir = Files.createTempDirectory("ed").toFile()
        val out = File(dir, "out").apply { mkdirs() }
        File(out, "e.jpg").writeText("lama")
        assertThrows(CommitException::class.java) {
            EditorEngine().commit(stage(dir), out, "e.jpg", "image/jpeg", AssetSink { error("index") })
        }
        assertEquals(listOf("e.jpg"), out.list()!!.toList())
        assertEquals("lama", File(out, "e.jpg").readText())
    }

    @Test fun undoRedoAndKeyframes() {
        val e = EditorEngine()
        e.apply(EditState(exposureKeys = listOf(Keyframe(0, 0f), Keyframe(100, 1f))))
        assertEquals(.5f, e.state.exposureAt(50), .001f)
        e.undo(); assertEquals(EditState(), e.state)
        e.redo(); assertEquals(2, e.state.exposureKeys.size)
    }

    @Test fun identityLutKeepsColor() {
        val rows = (0..7).joinToString("\n") { "${it and 1} ${(it shr 1) and 1} ${(it shr 2) and 1}" }
        val color = 0xFF336699.toInt()
        assertEquals(color, CubeLut.parse("LUT_3D_SIZE 2\n$rows").apply(color))
        assertThrows(IllegalArgumentException::class.java) { CubeLut.parse("LUT_3D_SIZE 2") }
    }

    @Test fun levelMeterReportsPeakAndRms() {
        val m = LevelMeter(2)
        m.add(16384, 0f); m.add(-16384, 1f)
        assertEquals(.5f, m.peaks[1], .001f)
        assertEquals(-6.02f, m.peakDb, .05f)
        assertEquals(-6.02f, m.rmsDb, .05f)
    }

    @Test fun presetPackIsValidated() {
        val dir = Files.createTempDirectory("pack").toFile()
        val file = File(dir, "editor-presets.json")
        file.writeText("""{"schemaVersion":1,"presets":[{"label":"Senja","grade":"warm"}]}""")
        assertEquals("warm", EditorPresets.parse(dir).single().grade)
        file.writeText("""{"schemaVersion":1,"presets":[{"label":"x","lut":"../a.cube"}]}""")
        assertThrows(IllegalArgumentException::class.java) { EditorPresets.parse(dir) }
    }

    @Test fun cropKeepsAspectRatio() {
        assertEquals(100 to 100, EditState(crop = "1:1").cropSize(200, 100))
        assertEquals(90 to 160, EditState(crop = "9:16").cropSize(90, 300))
        assertEquals(200 to 100, EditState().cropSize(200, 100))
    }

    @Test fun masteringGainFadeAndHeader() {
        assertEquals(1.782f, AudioMaster.gain(.5f), .001f)
        assertEquals(8f, AudioMaster.gain(.01f), .001f)
        assertEquals(.5f, AudioMaster.fade(9000, 10000, 2000), .001f)
        assertEquals(44, AudioMaster.wavHeader(44100, 2, 0).size)
    }

    @Test fun curveMoveAndTrackMix() {
        val moved = CurveView.move(listOf(Keyframe(0, 0f), Keyframe(50, .1f, true)), 50, 80, .2f)
        assertEquals(listOf(Keyframe(0, 0f), Keyframe(80, .2f, true)), moved)
        val track = AudioMaster.Track(java.nio.ShortBuffer.wrap(shortArrayOf(100, 200)), 1000, 1, 1000, .5f)
        assertEquals(0f, track.at(0, 0), .001f)
        assertEquals(100f, track.at(2000, 1), .001f)
        assertEquals(0f, track.at(5000, 0), .001f)
    }

    @Test fun renderArgsCombineFilterAndMusic() {
        val args = VideoRender.args(EditState(filter = "invert", track2 = "m"), "in", "out", null, "music", null, true, 1000)
        val graph = args[args.indexOf("-filter_complex") + 1]
        assertTrue(graph.contains("negate") && graph.contains("amix=inputs=2"))
    }
}
