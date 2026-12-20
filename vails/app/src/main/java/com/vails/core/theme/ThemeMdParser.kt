package com.vails.core.theme

import com.vails.contract.FontRef
import com.vails.contract.FontSlots
import com.vails.contract.GradientSpec
import com.vails.contract.SurfaceTokens
import com.vails.contract.ThemeColors
import com.vails.contract.ThemeGradients
import com.vails.contract.VailsThemeDefaults
import com.vails.contract.VailsThemeSpec

/**
 * Parser `theme.md`: frontmatter bertag `--- ... ---` di awal berkas; sisa dokumen (markdown)
 * hanya dokumentasi dan diabaikan. Kotlin murni (bisa diuji di JVM).
 *
 * Sintaks frontmatter (subset YAML, sengaja sederhana):
 *  - `kunci: nilai`, atau bagian bersarang: `colors:` lalu baris berindentasi `  background: #0D0E14`
 *  - bisa juga kunci bertitik: `colors.background: #0D0E14`
 *  - baris diawali `#` = komentar; kunci tidak peka huruf besar/kecil.
 *
 * Perilaku toleran: nilai tak valid/tak ada → peringatan + fallback (colors/fonts → tema dasar;
 * gradients/surfaces → diturunkan dari warna). Hanya `id` yang tidak valid/hilang yang menggagalkan parse.
 */
object ThemeMdParser {

    const val MAX_BYTES = 64 * 1024

    sealed class Result {
        data class Ok(val spec: VailsThemeSpec, val warnings: List<String>) : Result()
        data class Error(val reason: String) : Result()
    }

    fun parse(text: String, base: VailsThemeSpec = VailsThemeDefaults.spec): Result {
        if (text.length > MAX_BYTES) return Result.Error("theme.md terlalu besar (> ${MAX_BYTES / 1024} KB)")
        val map = frontmatter(text) ?: return Result.Error("Frontmatter --- ... --- tidak ditemukan")
        return build(map, base)
    }

    /** Peta kunci-datar (lowercase, "bagian.kunci") → nilai, atau null bila tak ada frontmatter. */
    fun frontmatter(raw: String): Map<String, String>? {
        val lines = raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var i = 0
        while (i < lines.size && lines[i].isBlank()) i++
        if (i >= lines.size || lines[i].trim() != "---") return null
        i++
        val map = LinkedHashMap<String, String>()
        var section: String? = null
        var closed = false
        while (i < lines.size) {
            val line = lines[i++]
            if (line.trim() == "---") { closed = true; break }
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            val colon = trimmed.indexOf(':')
            if (colon <= 0) continue
            val key = trimmed.substring(0, colon).trim().lowercase()
            val value = trimmed.substring(colon + 1).trim().removeSurrounding("\"").removeSurrounding("'")
            val indented = line.first() == ' ' || line.first() == '\t'
            if (!indented) {
                if (value.isEmpty()) { section = key } else { section = null; map[key] = value }
            } else {
                val full = if (section != null) "$section.$key" else key
                map[full] = value
            }
        }
        return if (closed) map else null
    }

    // ------------------------------------------------------------------ builder

    private fun build(m: Map<String, String>, base: VailsThemeSpec): Result {
        val warnings = ArrayList<String>()
        val known = HashSet<String>()

        fun raw(key: String): String? { known += key; return m[key] }

        val id = raw("id")?.trim().orEmpty()
        if (!ThemePaths.isValidId(id)) {
            return Result.Error("id tidak valid (huruf kecil/angka/.-_, 2–48 karakter): \"$id\"")
        }
        val name = clean(raw("name"), 48).ifEmpty { id }
        val author = clean(raw("author"), 48).ifEmpty { "Anonim" }
        val version = raw("version")?.trim()?.toIntOrNull()?.takeIf { it in 1..9999 } ?: 1
        val dark = parseBool(raw("dark")) ?: base.dark

        // --- colors
        val bc = base.colors
        fun color(k: String, fb: Int): Int {
            val v = raw("colors.$k") ?: return fb
            return parseColor(v) ?: fb.also { warnings += "colors.$k tidak valid: \"$v\"" }
        }
        val colors = ThemeColors(
            background = color("background", bc.background),
            surface = color("surface", bc.surface),
            surfaceHigh = color("surfacehigh", bc.surfaceHigh),
            surfaceInput = color("surfaceinput", bc.surfaceInput),
            outline = color("outline", bc.outline),
            primary = color("primary", bc.primary),
            accent = color("accent", bc.accent),
            onPrimary = color("onprimary", bc.onPrimary),
            onBackground = color("onbackground", bc.onBackground),
            muted = color("muted", bc.muted),
            ok = color("ok", bc.ok),
            warn = color("warn", bc.warn),
            bad = color("bad", bc.bad),
            ripple = color("ripple", withAlpha(color("primary", bc.primary), 0x33)),
        )

        // --- surfaces
        val ds = derivedSurfaces(colors)
        fun sc(k: String, fb: Int): Int {
            val v = raw("surfaces.$k") ?: return fb
            return parseColor(v) ?: fb.also { warnings += "surfaces.$k tidak valid: \"$v\"" }
        }
        val domeImage = raw("surfaces.domeimage")?.trim()?.takeIf { it.isNotEmpty() }?.let { p ->
            when {
                !ThemePaths.isSafeRelative(p) -> { warnings += "surfaces.domeImage path tidak aman: \"$p\""; null }
                ThemePaths.extensionOf(p) !in ThemePaths.IMAGE_EXT -> { warnings += "surfaces.domeImage bukan png/webp/jpg"; null }
                else -> p
            }
        }
        val surfaces = SurfaceTokens(
            tableHeaderBg = sc("tableheaderbg", ds.tableHeaderBg),
            tableRowEven = sc("tablerow" + "even", ds.tableRowEven),
            tableRowOdd = sc("tablerowodd", ds.tableRowOdd),
            tableBorder = sc("tableborder", ds.tableBorder),
            domeImage = domeImage,
        )

        // --- gradients (absen → diturunkan dari warna)
        val dg = derivedGradients(colors, surfaces.tableHeaderBg)
        fun grad(k: String, fb: GradientSpec): GradientSpec {
            val v = raw("gradients.$k") ?: return fb
            return parseGradient(v) ?: fb.also { warnings += "gradients.$k tidak valid: \"$v\"" }
        }
        val gradients = ThemeGradients(
            dome = grad("dome", dg.dome),
            domeRing = grad("domering", dg.domeRing),
            primary = grad("primary", dg.primary),
            tableHeader = grad("tableheader", dg.tableHeader),
            drawer = grad("drawer", dg.drawer),
        )

        // --- fonts
        fun font(k: String, fb: FontRef): FontRef {
            val v = raw("fonts.$k") ?: return fb
            return parseFont(v, fb, warnings, "fonts.$k")
        }
        val fonts = FontSlots(
            signature = font("signature", base.fonts.signature),
            display = font("display", base.fonts.display),
            body = font("body", base.fonts.body),
            mono = font("mono", base.fonts.mono),
        )

        m.keys.filter { it !in known }.take(8).forEach { warnings += "Kunci tidak dikenal diabaikan: $it" }

        return Result.Ok(
            VailsThemeSpec(id, name, version, author, dark, colors, gradients, surfaces, fonts),
            warnings,
        )
    }

    // ------------------------------------------------------------------ nilai

    private fun clean(s: String?, max: Int): String =
        (s ?: "").filter { it >= ' ' && it != '\u007f' }.trim().take(max)

    private fun parseBool(s: String?): Boolean? = when (s?.trim()?.lowercase()) {
        "true", "yes", "1", "ya" -> true
        "false", "no", "0", "tidak" -> false
        else -> null
    }

    /** `#RGB`, `#RRGGBB`, `#AARRGGBB` (urutan sama dengan Color.parseColor Android). */
    fun parseColor(value: String): Int? {
        val s = value.trim()
        if (!s.startsWith("#")) return null
        val h = s.substring(1)
        if (h.any { Character.digit(it, 16) < 0 }) return null
        return when (h.length) {
            3 -> {
                val r = Character.digit(h[0], 16) * 17
                val g = Character.digit(h[1], 16) * 17
                val b = Character.digit(h[2], 16) * 17
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
            6 -> (0xFF000000L or h.toLong(16)).toInt()
            8 -> h.toLong(16).toInt()
            else -> null
        }
    }

    /** `#c1 #c2 [#c3 ...] [@sudut]` (pemisah spasi atau koma). */
    fun parseGradient(value: String): GradientSpec? {
        val tokens = value.split(' ', ',', '\t').filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        var angle = 0
        val colors = ArrayList<Int>()
        for (t in tokens) {
            if (t.startsWith("@")) {
                val a = t.substring(1).toIntOrNull() ?: return null
                angle = (((Math.round(a / 45f) * 45) % 360) + 360) % 360
            } else {
                colors += parseColor(t) ?: return null
            }
        }
        if (colors.isEmpty() || colors.size > 6) return null
        return GradientSpec(colors, angle)
    }

    private val FAMILY_REGEX = Regex("^[A-Za-z][A-Za-z0-9_-]{0,39}$")

    /** `fonts/X.ttf | sans-serif-medium bold` → berkas kustom + fallback sistem + gaya. */
    fun parseFont(value: String, fallback: FontRef, warnings: MutableList<String>, label: String): FontRef {
        var file: String? = null
        var family: String? = null
        var bold = false
        var italic = false
        for (part in value.split('|')) {
            for (tok in part.trim().split(' ', '\t').filter { it.isNotBlank() }) {
                when (tok.lowercase()) {
                    "bold" -> bold = true
                    "italic" -> italic = true
                    else -> {
                        val ext = ThemePaths.extensionOf(tok)
                        if (ext in ThemePaths.FONT_EXT) {
                            if (file == null) {
                                if (ThemePaths.isSafeRelative(tok)) file = tok
                                else warnings += "$label path font tidak aman: \"$tok\""
                            }
                        } else if (FAMILY_REGEX.matches(tok)) {
                            if (family == null) family = tok
                        } else {
                            warnings += "$label token tidak dikenal: \"$tok\""
                        }
                    }
                }
            }
        }
        val keepFallbackBold = fallback.bold && file == null && family == null
        return FontRef(file, family ?: fallback.systemFamily, bold || keepFallbackBold, italic)
    }

    // ------------------------------------------------------------------ turunan

    fun blend(from: Int, to: Int, t: Float): Int {
        fun ch(shift: Int): Int {
            val a = (from ushr shift) and 0xFF
            val b = (to ushr shift) and 0xFF
            return (a + (b - a) * t).toInt().coerceIn(0, 255)
        }
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun withAlpha(c: Int, a: Int): Int = (a shl 24) or (c and 0x00FFFFFF)

    fun derivedGradients(c: ThemeColors, tableHeaderBg: Int) = ThemeGradients(
        dome = GradientSpec(listOf(blend(c.background, c.primary, 0.28f), blend(c.background, c.surface, 0.4f)), 270),
        domeRing = GradientSpec(listOf(c.primary, blend(c.primary, c.accent, 0.5f), c.accent), 315),
        primary = GradientSpec(listOf(c.primary, c.accent), 0),
        tableHeader = GradientSpec(listOf(tableHeaderBg, blend(tableHeaderBg, c.background, 0.3f)), 0),
        drawer = GradientSpec(listOf(blend(c.surface, c.background, 0.35f), c.background), 270),
    )

    fun derivedSurfaces(c: ThemeColors) = SurfaceTokens(
        tableHeaderBg = blend(c.surfaceHigh, c.primary, 0.18f),
        tableRowEven = c.surface,
        tableRowOdd = blend(c.surface, c.background, 0.35f),
        tableBorder = c.outline,
        domeImage = null,
    )
}
