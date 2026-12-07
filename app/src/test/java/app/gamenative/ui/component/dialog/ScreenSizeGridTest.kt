package app.gamenative.ui.component.dialog

import app.gamenative.ui.component.dialog.ScreenSizeGrid.FIXED
import app.gamenative.ui.component.dialog.ScreenSizeGrid.HEIGHTS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSizeGridTest {

    @Test
    fun oldPresetsMapToCellsAndBack() {
        val presets = listOf(
            "640x480", "800x600", "854x480", "960x540", "1024x768", "1280x720", "1280x800",
            "1280x960", "1280x1024", "1366x768", "1440x900", "1600x900", "1920x1080",
        )
        for (p in presets) {
            val cell = ScreenSizeGrid.cellOf(p, FIXED)
            assertNotNull(p, cell)
            assertEquals(p, ScreenSizeGrid.size(HEIGHTS[cell!!.first], FIXED[cell.second]))
        }
    }

    @Test
    fun sizesUseNearestEvenWidth() {
        assertEquals("1920x1080", ScreenSizeGrid.size(1080, FIXED[3]))
        assertEquals("854x480", ScreenSizeGrid.size(480, FIXED[3]))
        assertEquals("1366x768", ScreenSizeGrid.size(768, FIXED[3]))
        assertEquals("1152x720", ScreenSizeGrid.size(720, FIXED[2]))
        assertEquals("2560x1440", ScreenSizeGrid.size(1440, FIXED[3]))
    }

    @Test
    fun everyWidthIsEven() {
        val all = FIXED + listOf(
            Aspect(2400, 1080, "a"), Aspect(2300, 1080, "b"), Aspect(2340, 1080, "c"), Aspect(3120, 1440, "d"),
        )
        for (h in HEIGHTS) for (a in all) assertEquals("$h ${a.label}", 0, ScreenSizeGrid.width(h, a) % 2)
    }

    @Test
    fun unknownSizesHaveNoCell() {
        assertNull(ScreenSizeGrid.cellOf("1000x700", FIXED))
        assertNull(ScreenSizeGrid.cellOf("abc", FIXED))
        assertNull(ScreenSizeGrid.cellOf(null, FIXED))
        assertNull(ScreenSizeGrid.cellOf("0x720", FIXED))
    }

    @Test
    fun phoneAspectsFromMetrics() {
        val both = listOf(Aspect(2300, 1080, "std"), Aspect(2400, 1080, "full"))
        assertEquals(both, ScreenSizeGrid.phoneAspects(1080, 2400, 0, 100, 0, 0, "std", "full"))
        assertEquals(both, ScreenSizeGrid.phoneAspects(2400, 1080, 100, 0, 0, 0, "std", "full"))
        assertEquals(
            listOf(Aspect(2400, 1080, "full")),
            ScreenSizeGrid.phoneAspects(2400, 1080, 0, 0, 0, 0, "std", "full"),
        )
        assertTrue(ScreenSizeGrid.phoneAspects(0, 2400, 0, 0, 0, 0, "std", "full").isEmpty())
        assertTrue(ScreenSizeGrid.phoneAspects(1080, 2400, 0, 2400, 0, 0, "std", "full").isEmpty())
    }

    @Test
    fun aspectsDropDuplicateRatios() {
        assertEquals(FIXED, ScreenSizeGrid.aspects(listOf(Aspect(1920, 1080, "full"))))
        val five = ScreenSizeGrid.aspects(listOf(Aspect(1920, 1080, "std"), Aspect(2400, 1080, "full")))
        assertEquals(5, five.size)
        assertEquals("full", five.last().label)
        assertEquals(6, ScreenSizeGrid.aspects(listOf(Aspect(2300, 1080, "std"), Aspect(2400, 1080, "full"))).size)
    }

    @Test
    fun phoneCellsRoundTrip() {
        val asp = ScreenSizeGrid.aspects(listOf(Aspect(2300, 1080, "std"), Aspect(2400, 1080, "full")))
        assertEquals("1600x720", ScreenSizeGrid.size(720, asp[5]))
        assertEquals(HEIGHTS.indexOf(720) to 5, ScreenSizeGrid.cellOf("1600x720", asp))
        assertEquals("1534x720", ScreenSizeGrid.size(720, asp[4]))
    }

    @Test
    fun nearestCells() {
        assertEquals(3, ScreenSizeGrid.nearestAspect("1600x720", FIXED))
        assertEquals(0, ScreenSizeGrid.nearestAspect("1000x750", FIXED))
        assertEquals(3, ScreenSizeGrid.nearestAspect("x", FIXED))
        assertEquals(HEIGHTS.indexOf(720), ScreenSizeGrid.nearestHeight("1000x700"))
        assertEquals(HEIGHTS.indexOf(600), ScreenSizeGrid.nearestHeight("1000x610"))
        assertEquals(HEIGHTS.indexOf(720), ScreenSizeGrid.nearestHeight(null))
    }
}
