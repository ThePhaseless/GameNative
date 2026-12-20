package com.winlator.widget

import android.view.Display
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class XServerViewFrameRateVoteTest {
    private fun displayMode(w: Int, h: Int, hz: Float) = mockk<Display.Mode> {
        every { physicalWidth } returns w
        every { physicalHeight } returns h
        every { refreshRate } returns hz
    }

    private fun display(current: Display.Mode, vararg modes: Display.Mode) = mockk<Display> {
        every { mode } returns current
        every { supportedModes } returns arrayOf(*modes)
        every { refreshRate } returns 60f // what Android reports while the game default caps the app
    }

    @Test fun uncappedVotesFastestModeNotCurrentRate() {
        val m60 = displayMode(1272, 2772, 60f)
        assertEquals(120f, XServerView.frameRateVote(0, display(m60, displayMode(1272, 2772, 120f), displayMode(1272, 2772, 90f), m60)), 0f)
    }

    @Test fun ignoresModesAtOtherResolutions() {
        val cur = displayMode(1080, 2400, 60f)
        assertEquals(90f, XServerView.frameRateVote(0, display(cur, cur, displayMode(1080, 2400, 90f), displayMode(1440, 3200, 120f))), 0f)
    }

    @Test fun limiterTargetWins() {
        val m60 = displayMode(1272, 2772, 60f)
        assertEquals(45f, XServerView.frameRateVote(45, display(m60, m60, displayMode(1272, 2772, 120f))), 0f)
    }

    @Test fun noDisplayFallsBackTo60() = assertEquals(60f, XServerView.frameRateVote(0, null), 0f)
}
