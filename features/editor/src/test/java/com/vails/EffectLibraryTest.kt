package com.vails

import com.vails.contract.EditorPresets
import com.vails.contract.PackEffect
import com.vails.core.theme.ThemeMdParser
import com.vails.core.ui.UiState
import com.vails.features.editor.EditState
import com.vails.features.editor.EffectCatalog
import com.vails.features.editor.EffectCategory
import com.vails.features.editor.FxStack
import com.vails.features.editor.studio.InspectorSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EffectLibraryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val packed = PackEffect("soft", "Lembut", listOf("blur" to .25f, "grain" to .1f), pack = "demo")

    @Test fun twelveCategoriesAndFiltering() {
        assertEquals(12, EffectCategory.values().size)
        val items = EffectCatalog.library(listOf(packed))
        val blur = EffectCatalog.filtered(items, "BLUR", emptySet())
        assertEquals(listOf("gaussian_blur", "boxblur", "zoomblur", "radialblur", "dirblur", "tiltshift", "defocus", "bokeh", "surface", "pack:demo/soft"), blur.map { it.id })
        assertEquals("Paket demo", blur.last().source)
        assertEquals(listOf("hue"), EffectCatalog.filtered(items, EffectCatalog.FAVORITES, setOf("hue")).map { it.id })
        assertTrue(EffectCatalog.filtered(items, "COMPOSITING", emptySet()).isEmpty())
    }

    @Test fun packEffectAppendsAndRespectsLimit() {
        val effect = EffectCatalog.library(listOf(packed)).last()
        assertEquals(listOf("blur", "grain"), effect.toggle(EditState()).fx.map { it.type })
        var full = EditState()
        repeat(FxStack.MAX - 1) { full = FxStack.add(full, "hue") }
        assertEquals(full, effect.toggle(full))
    }

    @Test fun contractAndEngineTypesMatch() {
        assertEquals(FxStack.TYPES.keys.toList(), EditorPresets.EFFECT_TYPES)
    }

    private fun pack(effects: String, preview: ByteArray? = null) = tmp.newFolder().also { dir ->
        File(dir, "editor-presets.json").writeText("""{"schemaVersion":1,"presets":[],"effects":[$effects]}""")
        preview?.let { File(dir, "a.png").writeBytes(it) }
    }

    private fun effect(extra: String = "", step: String = "") =
        """{"id":"a","label":"A",$extra"stack":[{"type":"blur","amount":0.5$step}]}"""

    @Test fun validatorAcceptsRealPreview() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte()) + ByteArray(20)
        assertEquals("a.png", EditorPresets.effects(pack(effect("\"preview\":\"a.png\","), png)).single().preview?.name)
    }

    @Test fun validatorRejectsBadPackages() {
        val bad = listOf(
            pack(effect() + "," + effect()),
            pack(effect(step = ",\"radius\":3")),
            pack(effect("\"preview\":\"a.png\",")),
            pack(effect("\"preview\":\"../a.png\",")),
            pack(effect("\"preview\":\"a.png\","), "bukan gambar sama sekali".toByteArray()),
        )
        bad.forEach { assertTrue(runCatching { EditorPresets.parse(it) }.isFailure) }
    }

    @Test fun inspectorKeepsCanvasOnSmallAndLandscapeScreens() {
        val portrait = InspectorSize.limit(body = 1000, landscape = false, fixed = 110, minCanvas = 196)
        assertEquals(480, portrait)
        assertEquals(280, InspectorSize.INTERMEDIATE.height(1000, false, portrait))
        assertEquals(94, InspectorSize.limit(400, false, 110, 196))
        assertEquals(0, InspectorSize.limit(250, false, 110, 196))
        assertEquals(290, InspectorSize.COLLAPSED.height(400, true, InspectorSize.limit(400, true, 110, 196)))
    }

    @Test fun switchingThemeChangesStateColors() {
        fun colors(name: String) = (ThemeMdParser.parse(File("../../core/src/main/assets/themes/$name/theme.md").readText())
            as ThemeMdParser.Result.Ok).spec.colors
        val dark = colors("vails-midnight")
        val light = colors("vails-daylight")
        assertNotEquals(dark.background, light.background)
        assertEquals(dark.primary, UiState.SELECTED.tint(dark))
        assertEquals(light.bad, UiState.ERROR.tint(light))
    }
}
