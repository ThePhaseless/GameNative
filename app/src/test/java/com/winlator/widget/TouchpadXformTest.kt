package com.winlator.widget

import android.app.Application
import com.winlator.math.XForm
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TouchpadXformTest {
    private fun xform(insetLeft: Int, insetRight: Int) = FloatArray(6).also {
        TouchpadView.makeTouchXform(it, 2772, 1272, 1492, 720, insetLeft, insetRight, false)
    }

    @Test
    fun leftInsetShiftsMappingPastCutout() {
        val xf = xform(134, 0)
        val start = XForm.transformPoint(xf, 135f, 636f)
        assertEquals(0f, start[0], 1f)
        assertEquals(360f, start[1], 1f)
        assertEquals(1492f, XForm.transformPoint(xf, 2771f, 636f)[0], 2f)
    }

    @Test
    fun rightInsetKeepsPictureFlushLeft() {
        assertEquals(0f, XForm.transformPoint(xform(0, 134), 1f, 636f)[0], 1f)
    }

    @Test
    fun noInsetsMatchesCenteredMapping() {
        assertEquals(0f, XForm.transformPoint(xform(0, 0), 68f, 636f)[0], 1f)
    }
}
