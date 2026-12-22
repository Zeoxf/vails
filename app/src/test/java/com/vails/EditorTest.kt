package com.vails

import com.vails.contract.*
import com.vails.features.editor.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class EditorTest {
    @Test fun combinesTiersWithSimpleFallback() {
        assertEquals(setOf(EditorTier.SIMPLE), EditorCapabilities.effectiveTiers(listOf("???")))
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
}
