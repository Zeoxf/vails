package com.vails

import com.vails.features.art.ArtEngine
import com.vails.features.art.ArtProject
import com.vails.features.art.Blend
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ArtEngineTest {
    private fun dir() = File.createTempFile("art", "").apply { delete(); mkdirs() }

    @Test fun undoRedoGoresan() {
        val e = ArtEngine(16, 16)
        e.begin(); e.stroke(8f, 8f, 8f, 8f, 3f, 0xFF000000.toInt(), 1f, false); e.end()
        val drawn = e.pixel(8 * 16 + 8)
        assertEquals(0xFF000000.toInt(), drawn)
        assertTrue(e.undo()); assertEquals(-1, e.pixel(8 * 16 + 8))
        assertTrue(e.redo()); assertEquals(drawn, e.pixel(8 * 16 + 8))
    }

    @Test fun stateLayer() {
        val e = ArtEngine(4, 4)
        e.add(); assertEquals(3, e.layers.size)
        e.change { it.copy(blend = Blend.MULTIPLY, visible = false) }
        assertEquals(Blend.MULTIPLY, e.layers[2].blend)
        e.move(-1); assertEquals(1, e.active)
        e.remove(); assertEquals(2, e.layers.size)
        e.undo(); assertEquals(3, e.layers.size)
    }

    @Test fun simpanMuatDanTolakArsipRusak() {
        val d = dir()
        val e = ArtEngine(8, 8)
        e.fill(0, 0, 0xFF112233.toInt())
        val f = File(d, "a.vailsart")
        ArtProject.save(e, f)
        assertEquals(e.pixel(0), ArtProject.load(f, d).pixel(0))
        f.writeText("bukan zip")
        assertThrows(Exception::class.java) { ArtProject.load(f, d) }
    }
}
