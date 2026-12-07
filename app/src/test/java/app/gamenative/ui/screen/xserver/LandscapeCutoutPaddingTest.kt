package app.gamenative.ui.screen.xserver

import com.winlator.renderer.ViewTransformation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapeCutoutPaddingTest {

    private fun pad(screenSize: String, left: Int = 135, right: Int = 0) =
        landscapeCutoutPadding(2772, 1272, screenSize, left, right)

    @Test
    fun phoneStandard_movesPictureOffLeftCutout() {
        assertEquals(134 to 0, pad("1492x720"))
        assertEquals(134 to 0, pad("2986x1440"))
        assertEquals(132 to 0, pad("996x480"))
    }

    @Test
    fun ratioTooWideToClear_shiftsPartlyFlushWithFarEdge() {
        assertEquals(72 to 0, pad("2122x1000"))
    }

    @Test
    fun picturesWithoutOverlapOrSlack_stayPut() {
        assertEquals(0 to 0, pad("1920x1080"))
        assertEquals(0 to 0, pad("1570x720"))
    }

    @Test
    fun cutoutSides() {
        assertEquals(0 to 134, pad("1492x720", left = 0, right = 135))
        assertEquals(0 to 0, pad("1492x720", left = 135, right = 135))
        assertEquals(0 to 0, pad("1492x720", left = 0, right = 0))
    }

    @Test
    fun invalidInput_noPadding() {
        assertEquals(0 to 0, pad("bad"))
        assertEquals(0 to 0, landscapeCutoutPadding(0, 0, "1492x720", 135, 0))
    }

    @Test
    fun padding_shiftsWithoutRescaling() {
        val full = ViewTransformation().apply { update(2772, 1272, 1492, 720) }
        val padded = ViewTransformation().apply { update(2772 - 134, 1272, 1492, 720) }
        assertEquals(full.aspect, padded.aspect, 0f)
        assertTrue(134 + padded.viewOffsetX >= 135)

        val wideFull = ViewTransformation().apply { update(2772, 1272, 2122, 1000) }
        val widePadded = ViewTransformation().apply { update(2772 - 72, 1272, 2122, 1000) }
        assertEquals(wideFull.aspect, widePadded.aspect, 0f)
        assertTrue(72 + widePadded.viewOffsetX + widePadded.viewWidth <= 2772)
    }
}
