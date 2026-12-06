package app.gamenative.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.gamenative.theme.ThemeBar
import app.gamenative.theme.ThemeContrast
import app.gamenative.theme.ThemeFill
import app.gamenative.theme.ThemeGradient
import app.gamenative.theme.ThemeSpec
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaterialYouContrastTest {
    // Wallpaper-like seeds (purple, blue, green, yellow, pink, brown, gray) and the extremes: pure red, green, blue, white, black
    private val seeds = listOf(
        0xFF6750A4, 0xFF1E88E5, 0xFF2E7D32, 0xFFFFEB3B, 0xFFE91E63, 0xFF795548, 0xFF9E9E9E,
        0xFFFF0000, 0xFF00FF00, 0xFF0000FF, 0xFFFFFFFF, 0xFF000000,
    )

    /** WCAG ratio of [fg] on [bg], both composited over the opaque [page] first. */
    private fun ratio(fg: Color, bg: Color, page: Color): Double {
        val b = ThemeContrast.over(bg.toArgb(), page.copy(alpha = 1f).toArgb())
        return ThemeContrast.ratio(ThemeContrast.over(fg.toArgb(), b), b)
    }

    @Test
    fun materialYouPalettesStayReadable() {
        val failures = mutableListOf<String>()
        for (seed in seeds) for (style in PaletteStyle.entries) for (dark in listOf(true, false)) {
            val system = dynamicColorScheme(seedColor = Color(seed), isDark = dark, isAmoled = false, style = style)
            val spec = withSystemColors(ThemeSpec.EMPTY, system)
            val cs = buildColorScheme(spec)
            val pc = buildPluviaColors(spec, cs, 1f)
            val page = cs.background
            val surfaces = mapOf(
                "background" to cs.background, "surface" to cs.surface, "surfaceVariant" to cs.surfaceVariant,
                "surfaceContainer" to cs.surfaceContainer, "surfaceContainerHigh" to cs.surfaceContainerHigh,
                "surfaceContainerHighest" to cs.surfaceContainerHighest,
                "surfacePanel" to pc.surfacePanel, "surfaceElevated" to pc.surfaceElevated,
            )
            fun check(name: String, fg: Color, backs: Map<String, Color>, min: Double) {
                for ((bn, bg) in backs) {
                    val r = ratio(fg, bg, page)
                    if (r < min) failures += "seed=%08X style=%s dark=%s %s on %s = %.2f < %.1f".format(seed, style, dark, name, bn, r, min)
                }
            }
            check("onSurface", cs.onSurface, surfaces, 4.5)
            check("onBackground", cs.onBackground, surfaces, 4.5)
            check("onSurfaceVariant", cs.onSurfaceVariant, surfaces, 4.5)
            check("textMuted", pc.textMuted, surfaces, 4.5)
            check("primary", cs.primary, surfaces, 4.5)
            check("onPrimary", cs.onPrimary, mapOf("primary" to cs.primary), 4.5)
            check("focus", pc.focus, surfaces, 3.0)
            check("accentCyan", pc.accentCyan, surfaces, 3.0)
            check("error", cs.error, surfaces, 3.0)
            val pageBacks = mapOf("background" to cs.background, "surface" to cs.surface, "surfaceVariant" to cs.surfaceVariant)
            mapOf(
                "statusInstalled" to pc.statusInstalled, "statusDownloading" to pc.statusDownloading,
                "statusAvailable" to pc.statusAvailable, "statusAway" to pc.statusAway, "statusOffline" to pc.statusOffline,
                "friendOnline" to pc.friendOnline, "friendOffline" to pc.friendOffline, "friendInGame" to pc.friendInGame,
                "friendBlocked" to pc.friendBlocked, "accentSuccess" to pc.accentSuccess,
                "accentWarning" to pc.accentWarning, "accentDanger" to pc.accentDanger, "accentPink" to pc.accentPink,
            ).forEach { (n, c) -> check(n, c, pageBacks, 3.0) }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /** Themes that set only part of the palette: the rest comes from the phone, in the mode the theme was written for. */
    @Test
    fun partialThemesStayReadableOverMaterialYou() {
        val darkGradient = ThemeGradient(160f, listOf(0xFF1F2A44.toInt(), 0xFF0B0F17.toInt()))
        val darkFill = ThemeGradient(180f, listOf(0xFF182030.toInt(), 0xFF0B0F17.toInt()))
        val themes = mapOf(
            "dark page only" to ThemeSpec(background = 0xFF10141C.toInt()),
            "dark panel only" to ThemeSpec(surface = 0xFF182030.toInt()),
            "dark gradient page and panel" to ThemeSpec(backgroundGradient = darkGradient, surface = 0xFF182030.toInt()),
            // the colors StarterTheme ships
            "starter" to ThemeSpec(
                backgroundGradient = darkGradient, surface = 0xFF182030.toInt(), surfaceVariant = 0xFF222C40.toInt(),
                primary = 0xFF4FC3F7.toInt(), onPrimary = 0xFF0B0F17.toInt(), text = 0xFFE8EDF5.toInt(),
                textMuted = 0xFF9AA6B8.toInt(), outline = 0xFF2E3A52.toInt(), focus = 0xFF4FC3F7.toInt(),
                bar = 0xCC0B0F17.toInt(), cornerRadiusDp = 12f, panelOpacity = 0.92f,
            ),
            "dark gradient page and light text" to ThemeSpec(backgroundGradient = darkGradient, text = 0xFFE8EDF5.toInt()),
            "white page only" to ThemeSpec(background = 0xFFFFFFFF.toInt()),
            "dark panel fill only" to ThemeSpec(panelFill = ThemeFill(color = 0xFF182030.toInt())),
            "dark header fill only" to ThemeSpec(header = ThemeBar(fill = ThemeFill(layers = listOf(darkFill)))),
        )
        // worst ratio per theme, phone mode and text/backing pair, over every seed and style
        val worst = sortedMapOf<String, Double>()
        for ((name, theme) in themes) for (phoneDark in listOf(true, false)) for (seed in seeds) for (style in PaletteStyle.entries) {
            val system = dynamicColorScheme(
                seedColor = Color(seed), isDark = systemBaseIsDark(theme, phoneDark), isAmoled = false, style = style,
            )
            val spec = withSystemColors(theme, system)
            val cs = buildColorScheme(spec)
            val pc = buildPluviaColors(spec, cs, 1f)
            fun check(what: String, fg: Color, backs: Map<String, Color>) {
                for ((bn, bg) in backs) worst.merge("$name, phoneDark=$phoneDark: $what on $bn", ratio(fg, bg, cs.background), ::minOf)
            }
            val backs = mutableMapOf("background" to cs.background, "surface" to cs.surface, "surfaceVariant" to cs.surfaceVariant)
            theme.backgroundGradient?.colors?.forEachIndexed { i, c -> backs["page gradient stop $i"] = Color(c) }
            theme.panelFill?.color?.let { backs["panelFill"] = Color(it) }
            check("onSurface", cs.onSurface, backs)
            val headerStops = theme.header?.fill?.layers.orEmpty().flatMap { it.colors }
            val headerBacks = headerStops.withIndex().associate { (i, c) -> "header fill stop $i" to Color(c) }
            check("header text", pc.styles!!.header.contentColor, headerBacks)
        }
        val failures = worst.filterValues { it < 4.5 }.map { (pair, r) -> "%s = %.2f < 4.5".format(pair, r) }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * Controller button glyphs are white or Xbox-colored drawables made for a dark backing. Beside a dark text they take
     * its color; beside a light one they stay as drawn.
     */
    @Test
    fun buttonGlyphsReadBesideTheirText() {
        // main and muted text of the stock dark app and of the Starter theme: light, so the glyphs keep their colors
        for (text in listOf(0xFFFAFAFA, 0xFF94969C, 0xFFE8EDF5, 0xFF9AA6B8)) assertNull(glyphTint(Color(text)))
        val failures = mutableListOf<String>()
        for (seed in seeds) for (style in PaletteStyle.entries) for (dark in listOf(true, false)) {
            val system = dynamicColorScheme(seedColor = Color(seed), isDark = dark, isAmoled = false, style = style)
            val spec = withSystemColors(ThemeSpec.EMPTY, system)
            val cs = buildColorScheme(spec)
            val at = "seed=%08X style=%s dark=%s".format(seed, style, dark)
            if ((glyphTint(cs.onSurface) == null) != dark) failures += "$at: glyph tint beside onSurface is ${glyphTint(cs.onSurface)}"
            fun check(what: String, text: Color, bg: Color) {
                val r = ratio(glyphTint(text) ?: Color.White, bg, cs.background)
                if (r < 3.0) failures += "$at: white glyph beside %s = %.2f < 3.0".format(what, r)
            }
            check("onSurface on background", cs.onSurface, cs.background)
            check("onSurface on surface", cs.onSurface, cs.surface)
            check("onSurface on surfaceVariant", cs.onSurface, cs.surfaceVariant)
            check("onSurface on surfaceContainerHigh", cs.onSurface, cs.surfaceContainerHigh)
            // the selected key of the Steam Controller keyboard is filled with the accent
            check("onPrimary on primary", cs.onPrimary, cs.primary)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
