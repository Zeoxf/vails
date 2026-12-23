package com.vails

import com.vails.contract.EditorPresets
import com.vails.features.converter.ui.QueueText
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PackEffectTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun pack(effect: String) = tmp.newFolder().also {
        File(it, "editor-presets.json").writeText("""{"schemaVersion":1,"presets":[],"effects":[$effect]}""")
    }

    @Test fun validEffectIsRead() {
        val dir = pack("""{"id":"soft","label":"Lembut","stack":[{"type":"blur","amount":0.25}]}""")
        assertTrue(EditorPresets.parse(dir).isEmpty())
        assertEquals(listOf("blur" to .25f), EditorPresets.effects(dir).single().stack)
    }

    @Test fun invalidEffectsAreRejected() {
        listOf(
            """{"id":"a","label":"A","stack":[{"type":"warp","amount":0.5}]}""",
            """{"id":"a","label":"A","stack":[{"type":"blur","amount":2}]}""",
            """{"id":"a","label":"A","minEngine":99,"stack":[{"type":"blur","amount":0.5}]}""",
            """{"id":"a","label":"A","stack":[]}""",
        ).forEach { assertTrue(runCatching { EditorPresets.parse(pack(it)) }.isFailure) }
    }

    @Test fun queueRow() {
        assertEquals("a.mov\nMOV → MP4 · done", QueueText.row("a.mov", "mp4", "done", ""))
    }
}
