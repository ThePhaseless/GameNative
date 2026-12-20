package app.gamenative.ui.screen.xserver

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LatencyTestTest {
    private fun buffer(rowPixels: Int, height: Int, fill: (x: Int, y: Int) -> Int): ByteBuffer {
        val b = ByteBuffer.allocateDirect(rowPixels * height * 4)
        for (y in 0 until height) for (x in 0 until rowPixels) {
            val v = fill(x, y).toByte()
            val i = (y * rowPixels + x) * 4
            b.put(i, v); b.put(i + 1, v); b.put(i + 2, v); b.put(i + 3, 0xFF.toByte())
        }
        return b
    }

    @Test
    fun levelReadsWhiteBlackAndMixed() {
        assertEquals(true, LatencyFrame.level(buffer(8, 8) { _, _ -> 255 }, 8, 8, 8))
        assertEquals(false, LatencyFrame.level(buffer(8, 8) { _, _ -> 0 }, 8, 8, 8))
        assertNull(LatencyFrame.level(buffer(8, 8) { x, y -> if (x >= 4 && y >= 4) 128 else 255 }, 8, 8, 8))
        assertNull(LatencyFrame.level(null, 8, 8, 8))
        assertNull(LatencyFrame.level(ByteBuffer.allocate(16), 8, 8, 8))
    }

    @Test
    fun levelUsesRowStride() {
        // 8x4 white image in a 16-pixel stride with black padding; ignoring the stride lands on padding.
        val b = buffer(16, 4) { x, _ -> if (x < 8) 255 else 0 }
        assertEquals(true, LatencyFrame.level(b, 16, 8, 4))
        assertNull(LatencyFrame.level(b, 8, 8, 4))
        assertEquals(0, b.position())
    }

    @Test
    fun probeSizedNeedsHalfTheScreen() {
        assertTrue(LatencyFrame.probeSized(1920, 540, 1920, 1080))
        assertFalse(LatencyFrame.probeSized(1920, 539, 1920, 1080))
    }

    @Test
    fun samplerMatchesExpectedLevelAfterArm() {
        val s = LatencySampler()
        s.onFrame(true, true, true, 50)
        s.arm(true, 100)
        assertNull(s.take())
        s.onFrame(true, true, false, 120)
        assertNull(s.take())
        s.onFrame(true, true, null, 130)
        assertNull(s.take())
        s.onFrame(true, true, true, 150)
        assertEquals(50L, s.take())
        assertNull(s.take())
        assertEquals(true, s.lastLevel)
        assertEquals(Counters(4, 0, 0, 1, 3), s.snapshot())
    }

    @Test
    fun samplerIgnoresFramesBeforeArmAndCountsSmallAndUnreadable() {
        val s = LatencySampler()
        s.onFrame(true, true, false, 10)
        s.arm(false, 20)
        assertNull(s.take())
        s.onFrame(false, true, false, 30)
        s.onFrame(true, false, null, 40)
        s.disarm()
        s.onFrame(true, true, false, 50)
        assertNull(s.take())
        assertEquals(Counters(4, 1, 1, 0, 2), s.snapshot())
    }

    @Test
    fun countersSubtractFieldWise() {
        assertEquals(Counters(1, 2, 3, 4, 5), Counters(11, 12, 13, 14, 15) - Counters(10, 10, 10, 10, 10))
    }

    @Test
    fun statsMedianAndNearestRankP95() {
        val odd = latencyStats(listOf(3_000_000L, 1_000_000L, 2_000_000L))!!
        assertEquals(2.0, odd.medianMs, 1e-9)
        assertEquals(1.0, odd.minMs, 1e-9)
        assertEquals(3.0, odd.maxMs, 1e-9)
        assertEquals(2.5, latencyStats(listOf(1_000_000L, 2_000_000L, 3_000_000L, 4_000_000L))!!.medianMs, 1e-9)
        val twenty = latencyStats((1..20).map { it * 1_000_000L })!!
        assertEquals(19.0, twenty.p95Ms, 1e-9)
        assertEquals(20, twenty.count)
        assertNull(latencyStats(emptyList()))
        assertNull(medianOf(emptyList()))
    }

    private val log = """
        # LatencyProbe 1 qpf=10000000 render=d3d11 xinput=xinput1_3.dll size=1280x720
        F 100 1
        P 150 0
        E 1000000 1050000 key 1
        E 2000000 2020000 key 0
        garbage line
        E 3000000 notanumber mouse 1
        X 4000000 present_failed 0x887A0005
        F 5000000 0
        E 6000000 6010000 pad 1
    """.trimIndent() + "\n"

    @Test
    fun parseProbeLogReadsAllRecordsAndSkipsBrokenLines() {
        val p = parseProbeLog(log)
        assertEquals(10_000_000L, p.qpf)
        assertEquals("d3d11", p.render)
        assertEquals("xinput1_3.dll", p.xinput)
        assertEquals("1280x720", p.size)
        assertEquals(3, p.events.size)
        assertEquals(ProbeEvent(1000000, 1050000, "key", true), p.events[0])
        assertEquals(listOf(true, false), p.focusChanges)
        assertEquals(setOf(0), p.padsSeen)
        assertEquals(listOf("present_failed 0x887A0005"), p.errors)
        assertEquals(listOf(5.0, 2.0), p.renderMs("key"))
        assertEquals(emptyList<Double>(), p.copy(qpf = 0).renderMs("key"))
    }

    @Test
    fun parseProbeLogSlicesOnlyEventsAndFocus() {
        val from = log.indexOf("F 5000000") // after the header, P and X lines
        val p = parseProbeLog(log, from)
        assertEquals(10_000_000L, p.qpf)
        assertEquals(setOf(0), p.padsSeen)
        assertEquals(1, p.errors.size)
        assertEquals(listOf("pad"), p.events.map { it.source })
        assertEquals(listOf(false), p.focusChanges)
    }

    @Test
    fun parseProbeLogTakesLastHeaderAndResetsOnTruncation() {
        val two = log + "# LatencyProbe 1 qpf=24000000 render=gdi xinput=none size=800x600\n"
        val p = parseProbeLog(two)
        assertEquals(24_000_000L, p.qpf)
        assertEquals("gdi", p.render)
        assertEquals(3, parseProbeLog(log, log.length + 10).events.size)
        assertEquals(0L, parseProbeLog("E 1 2 key 1\n").qpf)
    }

    private fun edges(path: LatencyPath, vararg injectAndDetect: Pair<Long, Long?>) =
        injectAndDetect.mapIndexed { i, (inj, det) -> EdgeSample(path, i % 2 == 0, inj, det) }

    private fun probeOf(vararg events: ProbeEvent, pads: Set<Int> = setOf(0)) =
        ProbeLog(1_000_000_000L, "d3d11", "xinput1_3.dll", "1280x720", events.toList(), emptyList(), pads, emptyList())

    @Test
    fun pairingGivesOffsetsOnlyForEqualCounts() {
        // qpf 1e9 makes qpc equal nanoseconds.
        val e = edges(LatencyPath.KEY, 1_000_000L to 9_000_000L, 2_000_000L to 10_000_000L)
        val p = probeOf(ProbeEvent(1_500_000, 4_000_000, "key", true), ProbeEvent(3_000_000, 5_000_000, "key", false))
        assertEquals(listOf(0.5, 1.0), clockOffsetsMs(e, p, LatencyPath.KEY)!!.map { Math.round(it * 1000) / 1000.0 })
        assertEquals(listOf(3.0, 3.0), probePresentAfterInjectMs(e, p, LatencyPath.KEY)!!.map { Math.round(it * 1000) / 1000.0 })
        assertNull(clockOffsetsMs(e.take(1), p, LatencyPath.KEY))
        assertNull(pairedProbeEvents(e, p.copy(qpf = 0), LatencyPath.KEY))
    }

    @Test
    fun sharedClockBaseBoundaries() {
        assertTrue(sharedClockBase(0.0, 5.0))
        assertTrue(sharedClockBase(5.0, 5.0))
        assertFalse(sharedClockBase(-0.1, 5.0))
        assertFalse(sharedClockBase(5.1, 5.0))
        assertFalse(sharedClockBase(null, 5.0))
        // No host readback (SurfaceFlinger renderer): a different clock base would put the offset seconds away.
        assertTrue(sharedClockBase(6.94, null))
        assertFalse(sharedClockBase(1500.0, null))
        assertFalse(sharedClockBase(-1.0, null))
    }

    private val frames = Counters(100, 0, 0, 0, 100)

    @Test
    fun startTimeoutHintsNameTheStage() {
        val none = Counters(0, 0, 0, 0, 0)
        assertTrue(latencyHints(emptyList(), none, null, false, false).first().startsWith("Wine environment did not start"))
        assertTrue(latencyHints(emptyList(), none, null, true, false).first().startsWith("Probe exe missing"))
        assertTrue(latencyHints(emptyList(), none, null, true, true).first().startsWith("Probe did not start"))
        assertTrue(latencyHints(emptyList(), none, null, true, true).any { it.startsWith("No frames reached") })
    }

    @Test
    fun unreadableFramesHint() {
        val h = latencyHints(emptyList(), Counters(10, 0, 10, 0, 0), probeOf(), true, true)
        assertTrue(h.any { it.startsWith("Frames not CPU-readable") })
        // Without SurfaceFlinger callbacks the host has nothing to time, so switching renderer is the advice.
        assertTrue(h.joinToString(), h.any { it.contains("switch renderer") })
        val sf = latencyHints(emptyList(), Counters(10, 0, 10, 0, 0), probeOf(), true, true, ScanoutLog(listOf(FramePush(7, 1, 0)), mapOf(scanoutKey(7, 1) to 1L)))
        assertFalse(sf.joinToString(), sf.any { it.contains("switch renderer") })
        assertTrue(sf.joinToString(), sf.any { it.startsWith("Frames not CPU-readable") && it.contains("to SF complete") })
        assertFalse(latencyHints(emptyList(), Counters(10, 0, 0, 10, 0), probeOf(), true, true).any { it.startsWith("Frames not CPU-readable") })
        // Phone run on the SurfaceFlinger renderer: two readable frames from the window listener must not hide the hint.
        assertTrue(latencyHints(emptyList(), Counters(13555, 10, 13543, 0, 2), probeOf(), true, true).any { it.startsWith("Frames not CPU-readable") })
    }

    @Test
    fun probeSideHints() {
        val key = PathResult(LatencyPath.KEY, edges(LatencyPath.KEY, 0L to null), null, frames, 1000)
        val pad = PathResult(LatencyPath.GAMEPAD, edges(LatencyPath.GAMEPAD, 0L to null), null, frames, 1000)
        val noInput = latencyHints(listOf(key, pad), frames, probeOf(pads = emptySet()), true, true)
        assertTrue(noInput.contains("keyboard: probe saw no input (focus or injection problem; focus changes: 0)"))
        assertTrue(noInput.contains("Probe never saw a gamepad (xinput=xinput1_3.dll)"))

        val stale = latencyHints(listOf(key), frames, probeOf(ProbeEvent(1, 2, "key", true)), true, true)
        assertTrue(stale.contains("keyboard: probe reacted but host readback never changed (stale CPU mapping on this GPU?)"))

        val skippedPad = pad.copy(skipped = "glibc")
        assertFalse(latencyHints(listOf(skippedPad), frames, probeOf(pads = emptySet()), true, true).any { it.contains("gamepad") })
    }

    /** One key edge: injected at 0, probe saw it at 1 ms and presented at 2 ms, host detected at [hostMs]. 100 presents in 1000 ms = 10 ms/frame. */
    private fun lagHints(hostMs: Long, offsetMs: Long = 1): List<String> {
        val r = PathResult(LatencyPath.KEY, edges(LatencyPath.KEY, 0L to hostMs * 1_000_000), null, frames, 1000)
        val p = probeOf(ProbeEvent(offsetMs * 1_000_000, 2_000_000, "key", true))
        return latencyHints(listOf(r), frames, p, true, true).filter { it.contains("lags the probe's Present") }
    }

    @Test
    fun readbackLagHint() {
        assertEquals(listOf("keyboard: host readback lags the probe's Present by 30.00 ms (> 2 frames of 10.00 ms; readback may be stale, numbers too high)"), lagHints(32))
        assertTrue(lagHints(12).isEmpty())
        // Offset above the host median means the clocks do not share a base.
        assertTrue(lagHints(32, offsetMs = 40).isEmpty())
    }

    @Test
    fun noHostReadbackStillReportsProbePresentAfterInject() {
        // Phone run on SurfaceFlinger: the host saw no frame, the probe saw the input 7 ms after the inject.
        val r = PathResult(LatencyPath.KEY, edges(LatencyPath.KEY, 0L to null), null, Counters(100, 0, 100, 0, 0), 1000)
        val p = probeOf(ProbeEvent(7_000_000, 13_000_000, "key", true))
        assertTrue(latencyHints(listOf(r), Counters(100, 0, 100, 0, 0), p, true, true).none { it.contains("lags the probe's Present") })
        val text = formatLatencyReport(emptyList(), listOf(r), Counters(100, 0, 100, 0, 0), p, emptyList(), 1.0)
        assertTrue(text, text.contains("shared base: yes"))
        assertTrue(text, text.contains("keyboard probe Present after inject: median=13.00 ms"))
    }

    @Test
    fun reportHasPerPathFramesAndSkippedLines() {
        val unmeasured = EdgeSample(LatencyPath.KEY, false, 2_000L, null, measured = false)
        val key = PathResult(LatencyPath.KEY, edges(LatencyPath.KEY, 0L to 20_000_000L, 1_000L to null) + unmeasured, null, frames, 1000)
        val pad = PathResult(LatencyPath.GAMEPAD, emptyList(), "glibc container", Counters(0, 0, 0, 0, 0), 0)
        val text = formatLatencyReport(
            listOf("app" to "1.0"),
            listOf(key, pad),
            frames,
            probeOf(ProbeEvent(1_000_000, 2_000_000, "key", true)),
            listOf("a hint"),
            2.0,
            "# LatencyProbe 1 qpf=1000000000\n",
        )
        assertTrue(text, text.contains("keyboard  injected=3 detected=1 timeouts=1 unmeasured=1 frames=100 level=100 (10.00ms/frame)  median=20.00"))
        assertTrue(text, text.contains("gamepad  skipped: glibc container"))
        assertTrue(text, text.contains("frames total: presents=100 (50.00/s)"))
        assertTrue(text, text.contains("keyboard offset: n/a (edge count host=3 probe=1)"))
        assertTrue(text, text.contains("keyboard 0 1000 - timeout"))
        assertTrue(text, text.contains("keyboard 0 2000 - unmeasured"))
        assertTrue(text, text.endsWith("probe log:\n# LatencyProbe 1 qpf=1000000000\n"))
    }

    @Test
    fun scanoutRecorderDropsUntaggedKeepsFirstCompleteAndSnapshotsACopy() {
        val r = ScanoutRecorder()
        r.onPush(7, 0, 1)
        r.onComplete(7, 0, 1)
        r.onPush(7, 1, 2)
        r.onComplete(7, 1, 5)
        r.onComplete(7, 1, 6)
        val s = r.snapshot()
        assertEquals(listOf(FramePush(7, 1, 2)), s.pushes)
        assertEquals(mapOf(scanoutKey(7, 1) to 5L), s.completes)
        r.onPush(7, 2, 10)
        r.onComplete(7, 2, 11)
        assertEquals(1, s.pushes.size)
        assertEquals(1, s.completes.size)
    }

    @Test
    fun probeWindowIsTheMajorityWindowSortedByTime() {
        val log = ScanoutLog(listOf(FramePush(7, 3, 30), FramePush(9, 1, 5), FramePush(7, 1, 10), FramePush(7, 2, 20)), emptyMap())
        assertEquals(listOf(10L, 20L, 30L), log.probeWindowPushes().map { it.ns })
        assertEquals(setOf(7), log.probeWindowPushes().map { it.windowId }.toSet())
        assertEquals(emptyList<FramePush>(), ScanoutLog(emptyList(), emptyMap()).probeWindowPushes())
    }

    @Test
    fun pushIntervalMedian() {
        val pushes = listOf(0L, 10L, 20L, 40L).mapIndexed { i, ms -> FramePush(7, i + 1, ms * 1_000_000) }
        assertEquals(10.0, pushIntervalMedianMs(pushes)!!, 1e-9)
        assertNull(pushIntervalMedianMs(listOf(FramePush(7, 1, 0))))
        assertNull(pushIntervalMedianMs(emptyList()))
    }

    // Three key edges at 0, 100 and 200 ms; the probe saw each 5 ms later and presented 10 ms after the inject.
    private val scanoutEdges = edges(LatencyPath.KEY, 0L to null, 100_000_000L to null, 200_000_000L to null)
    private val scanoutProbe = probeOf(
        ProbeEvent(5_000_000, 10_000_000, "key", true),
        ProbeEvent(105_000_000, 110_000_000, "key", false),
        ProbeEvent(205_000_000, 210_000_000, "key", true),
    )

    /** Probe window 7: a push 1 ns before the first input is seen, one 3 ms after it (complete at 20 ms), one 3 ms after the second. */
    private fun scanoutLog(secondComplete: Boolean = false): ScanoutLog {
        val pushes = listOf(
            FramePush(7, 1, 4_999_999),
            FramePush(9, 2, 5_000_000), // another window at the input-seen instant
            FramePush(7, 3, 8_000_000),
            FramePush(7, 4, 108_000_000),
        )
        val completes = mutableMapOf(scanoutKey(7, 1) to 15_000_000L, scanoutKey(9, 2) to 10_500_000L, scanoutKey(7, 3) to 20_000_000L)
        if (secondComplete) completes[scanoutKey(7, 4)] = 118_000_000L
        return ScanoutLog(pushes, completes)
    }

    @Test
    fun screenTimesPairsEachEdgeToTheFirstProbeWindowPushAfterInputSeen() {
        val t = screenTimes(scanoutEdges, scanoutProbe, LatencyPath.KEY, scanoutLog())!!
        // Not the push 1 ns before the input was seen, and not the first one after Present returned (10 ms).
        assertEquals(listOf(20_000_000L), t.toCompleteNs)
        assertEquals(listOf(12_000_000L), t.compositorNs)
        assertEquals(listOf(3_000_000L), t.gapNs)
        assertEquals(1, t.noCallback) // push at 108 ms has no complete
        assertEquals(1, t.noPush) // nothing after the input seen at 205 ms
        assertNull(screenTimes(scanoutEdges.take(2), scanoutProbe, LatencyPath.KEY, scanoutLog()))
    }

    @Test
    fun edgeTimelinesListPushesAndReleasesAroundEachEdge() {
        val log = scanoutLog().copy(idles = listOf(FrameIdle(7, 3_000_000), FrameIdle(9, 4_000_000), FrameIdle(7, 11_000_000)))
        val lines = edgeTimelines(scanoutEdges, scanoutProbe, LatencyPath.KEY, log)
        // ms after inject: probe saw input, probe Present returned, probe-window pushes as push/complete, probe-window buffer releases
        assertEquals(3, lines.size)
        assertEquals("keyboard 1 seen=5.00 present=10.00 pushes=5.00/15.00 8.00/20.00 idles=3.00 11.00", lines[0])
        assertEquals("keyboard 0 seen=5.00 present=10.00 pushes=8.00/- idles=", lines[1])
        assertEquals("keyboard 1 seen=5.00 present=10.00 pushes= idles=", lines[2])
        assertTrue(edgeTimelines(scanoutEdges.take(2), scanoutProbe, LatencyPath.KEY, log).isEmpty())
    }

    @Test
    fun reportScanoutLines() {
        fun report(edges: List<EdgeSample>, probe: ProbeLog, scanout: ScanoutLog?) = formatLatencyReport(
            emptyList(),
            listOf(PathResult(LatencyPath.KEY, edges, null, Counters(100, 0, 100, 0, 0), 1000)),
            Counters(100, 0, 100, 0, 0),
            probe,
            emptyList(),
            1.0,
            scanout = scanout,
        )
        val none = report(scanoutEdges, scanoutProbe, null)
        assertTrue(none, none.contains("\nscanout: n/a\n"))
        assertFalse(none, none.contains("keyboard to SF complete"))

        val text = report(scanoutEdges, scanoutProbe, scanoutLog(secondComplete = true))
        assertTrue(text, text.contains("scanout: pushed=4 callbacks=4 probe window=7 pushes=3 (51.50 ms/push)"))
        assertTrue(text, text.contains("\ntimeline (ms after inject: probe saw input, probe Present returned, probe-window pushes as push/SF complete, probe-window buffers handed back to the guest):\nkeyboard 1 seen=5.00 present=10.00 pushes=5.00/15.00 8.00/20.00 idles=\n"))
        assertTrue(
            text,
            text.contains(
                "keyboard to SF complete (inject -> SurfaceFlinger complete): n=2 median=19.00 p95=20.00 min=18.00 max=20.00 ms; " +
                    "compositor (pushed -> complete): median=11.00 p95=12.00 min=10.00 max=12.00 ms; " +
                    "gap input seen -> next push median=3.00 ms; no push=1 no callback=0",
            ),
        )

        val mismatch = report(scanoutEdges.take(2), scanoutProbe, scanoutLog())
        assertTrue(mismatch, mismatch.contains("keyboard to SF complete: n/a (no paired events)"))

        // Probe clock 5 s ahead of the host: no shared base.
        val farProbe = scanoutProbe.copy(events = scanoutProbe.events.map { it.copy(qpcInput = it.qpcInput + 5_000_000_000) })
        val noBase = report(scanoutEdges, farProbe, scanoutLog())
        assertTrue(noBase, noBase.contains("keyboard to SF complete: n/a (no shared clock base)"))
    }

    @Test
    fun scanoutHints() {
        fun hints(scanout: ScanoutLog?) =
            latencyHints(emptyList(), frames, probeOf(), true, true, scanout).filter { it.startsWith("SurfaceFlinger:") }
        assertTrue(hints(ScanoutLog(emptyList(), emptyMap())).single().startsWith("SurfaceFlinger: no GPU frames pushed during the run"))
        val noCallbacks = hints(ScanoutLog(listOf(FramePush(7, 1, 0), FramePush(7, 2, 1)), emptyMap())).single()
        assertTrue(noCallbacks, noCallbacks.startsWith("SurfaceFlinger: no transaction-complete callbacks for 2 pushed frames"))
        assertTrue(noCallbacks, noCallbacks.contains("ASurfaceTransaction_setOnComplete"))
        assertFalse(noCallbacks, noCallbacks.contains("Compatibility Mode"))
        assertTrue(hints(scanoutLog()).isEmpty())
        assertTrue(hints(null).isEmpty())
    }
}
