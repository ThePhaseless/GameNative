package app.gamenative.ui.component.dialog

import android.graphics.Point
import android.os.Build
import android.view.View
import com.winlator.core.AppUtils
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class Aspect(val width: Int, val height: Int, val label: String)

/** Maps a "WxH" screen size to a (height, aspect) cell of the Resolution and Aspect Ratio pickers, and back. */
internal object ScreenSizeGrid {
    val HEIGHTS = listOf(480, 540, 600, 720, 768, 800, 900, 960, 1024, 1080, 1440)
    val FIXED = listOf(Aspect(4, 3, "4:3"), Aspect(5, 4, "5:4"), Aspect(16, 10, "16:10"), Aspect(16, 9, "16:9"))

    // The nearest even width reproduces the old presets (854x480, 1366x768) that plain rounding misses.
    fun width(height: Int, aspect: Aspect): Int =
        (height.toLong() * aspect.width / (2.0 * aspect.height)).roundToInt() * 2

    fun size(height: Int, aspect: Aspect): String = "${width(height, aspect)}x$height"

    /** FIXED followed by the phone entries, without entries whose ratio equals an earlier one. */
    fun aspects(phone: List<Aspect>): List<Aspect> = (FIXED + phone).distinctBy { reduced(it) }

    fun cellOf(screenSize: String?, aspects: List<Aspect>): Pair<Int, Int>? {
        val (w, h) = AppUtils.parseScreenSize(screenSize) ?: return null
        val hi = HEIGHTS.indexOf(h).takeIf { it >= 0 } ?: return null
        val ai = aspects.indexOfFirst { width(h, it) == w }.takeIf { it >= 0 } ?: return null
        return hi to ai
    }

    fun nearestAspect(screenSize: String?, aspects: List<Aspect>): Int {
        val (w, h) = AppUtils.parseScreenSize(screenSize) ?: return FIXED.indexOfFirst { it.label == "16:9" }
        val ratio = w.toDouble() / h
        return aspects.indices.minBy { abs(ratio - aspects[it].width.toDouble() / aspects[it].height) }
    }

    fun nearestHeight(screenSize: String?): Int {
        val (_, h) = AppUtils.parseScreenSize(screenSize) ?: return HEIGHTS.indexOf(720)
        return HEIGHTS.indices.minBy { abs(HEIGHTS[it] - h) }
    }

    /**
     * Landscape phone ratios from the panel size and its cutout safe insets. In this app the game hides
     * the system bars, so only the cutout is left out. The result does not depend on rotation.
     */
    fun phoneAspects(
        width: Int, height: Int, left: Int, top: Int, right: Int, bottom: Int,
        standardLabel: String, fullscreenLabel: String,
    ): List<Aspect> {
        val safeW = width - left - right
        val safeH = height - top - bottom
        if (width <= 0 || height <= 0 || safeW <= 0 || safeH <= 0) return emptyList()
        val full = landscape(width, height, fullscreenLabel)
        return if (left + top + right + bottom > 0) listOf(landscape(safeW, safeH, standardLabel), full) else listOf(full)
    }

    private fun landscape(a: Int, b: Int, label: String) = Aspect(max(a, b), min(a, b), label)

    private fun reduced(a: Aspect): Pair<Int, Int> {
        val g = gcd(a.width, a.height)
        return a.width / g to a.height / g
    }

    private tailrec fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
}

internal fun readPhoneAspects(view: View, standardLabel: String, fullscreenLabel: String): List<Aspect> = runCatching {
    val display = view.display ?: return@runCatching emptyList()
    val p = Point()
    @Suppress("DEPRECATION")
    display.getRealSize(p)
    // shortcut: API 26-28 have no Display.getCutout, so notched API 28 phones get only Phone (fullscreen); upgrade if the legacy flavour needs it
    val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) display.cutout else null
    ScreenSizeGrid.phoneAspects(
        p.x, p.y,
        cutout?.safeInsetLeft ?: 0, cutout?.safeInsetTop ?: 0, cutout?.safeInsetRight ?: 0, cutout?.safeInsetBottom ?: 0,
        standardLabel, fullscreenLabel,
    )
}.getOrDefault(emptyList())
