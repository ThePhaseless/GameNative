package app.gamenative.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import app.gamenative.theme.ThemeFill
import app.gamenative.theme.ThemeGradient
import app.gamenative.theme.ThemeMotion
import app.gamenative.theme.ThemeSpec
import app.gamenative.theme.ThemeTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MaterialYouColorsTest {

    private val dark = darkColorScheme(
        primary = Color(0xFFA8C7FA),
        onPrimary = Color(0xFF0A305F),
        background = Color(0xFF111318),
        surfaceContainer = Color(0xFF1D2024),
        surfaceContainerHigh = Color(0xFF282A2F),
        onSurface = Color(0xFFE2E2E9),
        onSurfaceVariant = Color(0xFFC4C6D0),
        outline = Color(0xFF8E9099),
    )

    private val light = lightColorScheme(
        primary = Color(0xFF415F91),
        onPrimary = Color(0xFFFFFFFF),
        background = Color(0xFFF9F9FF),
        surfaceContainer = Color(0xFFEDEDF4),
        surfaceContainerHigh = Color(0xFFE7E8EE),
        onSurface = Color(0xFF191C20),
        onSurfaceVariant = Color(0xFF44474E),
        outline = Color(0xFF74777F),
    )

    @Test
    fun offKeepsTheSpec() {
        assertSame(ThemeSpec.EMPTY, withSystemColors(ThemeSpec.EMPTY, null))
        val themed = ThemeSpec(primary = 0xFFFF0000.toInt())
        assertSame(themed, withSystemColors(themed, null))
    }

    @Test
    fun systemColorsMapToThemeColors() {
        val s = withSystemColors(ThemeSpec.EMPTY, dark)
        assertEquals(dark.background.toArgb(), s.background)
        assertEquals(dark.surfaceContainer.toArgb(), s.surface)
        assertEquals(dark.surfaceContainerHigh.toArgb(), s.surfaceVariant)
        assertEquals(dark.primary.toArgb(), s.primary)
        assertEquals(dark.onPrimary.toArgb(), s.onPrimary)
        assertEquals(dark.onSurface.toArgb(), s.text)
        assertEquals(dark.onSurfaceVariant.toArgb(), s.textMuted)
        assertEquals(dark.outline.toArgb(), s.outline)
        assertEquals(
            listOf("background", "surface", "surfaceVariant", "primary", "onPrimary", "text", "textMuted", "outline"),
            s.setFields(),
        )
    }

    @Test
    fun enabledThemeWinsOverSystemColors() {
        val red = 0xFFFF0000.toInt()
        val s = withSystemColors(ThemeSpec(primary = red, cornerRadiusDp = 4f), dark)
        assertEquals(red, s.primary)
        assertEquals(4f, s.cornerRadiusDp)
        assertEquals(dark.background.toArgb(), s.background)
    }

    @Test
    fun appColorsFollowTheSystemAccent() {
        val s = withSystemColors(ThemeSpec.EMPTY, dark)
        val cs = buildColorScheme(s)
        val pc = buildPluviaColors(s, cs, 1f)
        assertEquals(dark.primary, cs.primary)
        assertEquals(cs.primary, pc.accentCyan)
        assertEquals(cs.primary, pc.accentPurple)
        assertEquals(cs.primary, pc.focus)
    }

    @Test
    fun lightSystemSchemeGivesLightApp() {
        val s = withSystemColors(ThemeSpec.EMPTY, light)
        assertTrue(s.isLightBackground())
        assertTrue(buildColorScheme(s).background.luminance() > 0.5f)
    }

    @Test
    fun phoneDecidesLightOrDarkOnlyWithoutThemeColors() {
        val darkGradient = ThemeGradient(160f, listOf(0xFF1F2A44.toInt(), 0xFF0B0F17.toInt()))
        val shapeAndTextOnly = ThemeSpec(
            cornerRadiusDp = 4f,
            fontFile = "/fonts/a.ttf",
            typography = ThemeTypography(scale = 1.1f),
            motion = ThemeMotion(fillSlideSec = 2f),
        )
        for (phoneDark in listOf(true, false)) {
            assertEquals(phoneDark, systemBaseIsDark(ThemeSpec.EMPTY, phoneDark))
            assertEquals(phoneDark, systemBaseIsDark(shapeAndTextOnly, phoneDark))
            // a theme that brings colors was written for a dark page, unless its own page is light
            assertTrue(systemBaseIsDark(ThemeSpec(background = 0xFF10141C.toInt()), phoneDark))
            assertTrue(systemBaseIsDark(ThemeSpec(backgroundGradient = darkGradient), phoneDark))
            assertTrue(systemBaseIsDark(ThemeSpec(surface = 0xFF182030.toInt()), phoneDark))
            assertTrue(systemBaseIsDark(ThemeSpec(panelFill = ThemeFill(color = 0xFF182030.toInt())), phoneDark))
            assertTrue(systemBaseIsDark(ThemeSpec(primary = 0xFF4FC3F7.toInt()), phoneDark))
            assertFalse(systemBaseIsDark(ThemeSpec(background = 0xFFFFFFFF.toInt()), phoneDark))
        }
    }

    @Test
    fun accentGradientKeepsTheThemeAccent() {
        val theme = ThemeSpec(accentGradient = ThemeGradient(90f, listOf(0xFF4FC3F7.toInt(), 0xFF7E57C2.toInt())))
        val s = withSystemColors(theme, dark)
        assertNull(s.primary)
        assertNull(s.onPrimary)
        assertEquals(Color(0xFF4FC3F7), buildColorScheme(s).primary)
        assertEquals(dark.background.toArgb(), s.background)
    }
}
