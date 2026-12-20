package app.gamenative.ui.screen.xserver

import java.nio.ByteBuffer

// Pure logic for the "Test latency" run: frame classification, matching, stats, probe-log parsing and the report.

enum class LatencyPath(val label: String, val probeSource: String) {
    KEY("keyboard", "key"),
    MOUSE("mouse", "mouse"),
    GAMEPAD("gamepad", "pad"),
}

object LatencyFrame {
    const val WHITE_MIN = 200
    const val BLACK_MAX = 55

    // Sample points in quarters of width and height: centre, then the four quadrant centres.
    private val POINTS = listOf(2 to 2, 1 to 1, 3 to 1, 1 to 3, 3 to 3)

    fun probeSized(width: Int, height: Int, screenW: Int, screenH: Int): Boolean =
        width.toLong() * height * 2 >= screenW.toLong() * screenH

    /** true when all 5 samples are white, false when all are black, null when mixed or unreadable. */
    fun level(data: ByteBuffer?, rowPixels: Int, width: Int, height: Int): Boolean? {
        if (data == null) return null
        var white = 0
        var black = 0
        for ((qx, qy) in POINTS) {
            val x = width * qx / 4
            val y = height * qy / 4
            val index = (y.toLong() * rowPixels + x) * 4
            if (index < 0 || index + 3 >= data.limit()) return null // limit <= capacity; absolute get throws past limit
            val i = index.toInt()
            val brightness = ((data.get(i).toInt() and 0xFF) + (data.get(i + 1).toInt() and 0xFF) + (data.get(i + 2).toInt() and 0xFF)) / 3
            if (brightness >= WHITE_MIN) white++ else if (brightness <= BLACK_MAX) black++
        }
        return when {
            white == POINTS.size -> true
            black == POINTS.size -> false
            else -> null
        }
    }
}

data class Counters(val presents: Int, val small: Int, val unreadable: Int, val mixed: Int, val levelFrames: Int) {
    operator fun minus(other: Counters) = Counters(
        presents - other.presents,
        small - other.small,
        unreadable - other.unreadable,
        mixed - other.mixed,
        levelFrames - other.levelFrames,
    )
}

/** Fed from the frame thread, read from the runner; t1 is stamped on the frame thread so polling never adds latency. */
class LatencySampler {
    private var presents = 0
    private var small = 0
    private var unreadable = 0
    private var mixed = 0
    private var levelFrames = 0
    private var pendingExpected: Boolean? = null
    private var pendingT0 = 0L
    private var result: Long? = null

    @get:Synchronized
    var lastLevel: Boolean? = null
        private set

    @Synchronized
    fun onFrame(probeSized: Boolean, readable: Boolean, level: Boolean?, nowNs: Long) {
        presents++
        if (!probeSized) { small++; return }
        if (!readable) { unreadable++; return }
        if (level == null) { mixed++; return }
        levelFrames++
        lastLevel = level
        if (pendingExpected == level && result == null) result = nowNs - pendingT0
    }

    @Synchronized
    fun arm(expected: Boolean, t0: Long) {
        pendingExpected = expected
        pendingT0 = t0
        result = null
    }

    @Synchronized
    fun take(): Long? = result?.also { disarm() }

    @Synchronized
    fun disarm() {
        pendingExpected = null
        pendingT0 = 0L
        result = null
    }

    @Synchronized
    fun snapshot() = Counters(presents, small, unreadable, mixed, levelFrames)
}

data class LatencyStats(val count: Int, val medianMs: Double, val p95Ms: Double, val minMs: Double, val maxMs: Double)

fun medianOf(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val s = values.sorted()
    val mid = s.size / 2
    return if (s.size % 2 == 1) s[mid] else (s[mid - 1] + s[mid]) / 2
}

// Nearest rank ceil(0.95*n) in integer math, so float rounding cannot shift the rank.
private fun p95(sorted: List<Double>) = sorted[(95 * sorted.size + 99) / 100 - 1]

fun latencyStats(ns: List<Long>): LatencyStats? {
    if (ns.isEmpty()) return null
    val ms = ns.map { it / 1e6 }.sorted()
    return LatencyStats(ms.size, medianOf(ms)!!, p95(ms), ms.first(), ms.last())
}

/** [measured] is false for edges the host could not time (no host channel, or a release after a missed press). */
data class EdgeSample(val path: LatencyPath, val level: Boolean, val injectNs: Long, val detectNs: Long?, val measured: Boolean = true)

data class PathResult(val path: LatencyPath, val edges: List<EdgeSample>, val skipped: String?, val frames: Counters, val elapsedMs: Long)

fun PathResult.frameMs(): Double? = if (frames.presents == 0) null else elapsedMs.toDouble() / frames.presents

data class ProbeEvent(val qpcInput: Long, val qpcPresent: Long, val source: String, val level: Boolean)

data class ProbeLog(
    val qpf: Long,
    val render: String?,
    val xinput: String?,
    val size: String?,
    val events: List<ProbeEvent>,
    val focusChanges: List<Boolean>,
    val padsSeen: Set<Int>,
    val errors: List<String>,
)

private fun flag(s: String): Boolean? = when (s) {
    "1" -> true
    "0" -> false
    else -> null
}

/**
 * Header, P and X come from the whole text (written once per probe start, so they sit before the offset on reruns);
 * E and F only from lines starting at char index >= [eventsFrom]. Decode the file as ISO_8859_1 so chars equal bytes.
 */
fun parseProbeLog(text: String, eventsFrom: Int = 0): ProbeLog {
    val from = if (eventsFrom > text.length) 0 else eventsFrom
    var qpf = 0L
    var render: String? = null
    var xinput: String? = null
    var size: String? = null
    val events = mutableListOf<ProbeEvent>()
    val focus = mutableListOf<Boolean>()
    val pads = mutableSetOf<Int>()
    val errors = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        val end = text.indexOf('\n', start).let { if (it < 0) text.length else it }
        val line = text.substring(start, end).trimEnd('\r')
        val inSlice = start >= from
        start = end + 1
        if (line.startsWith("# LatencyProbe ")) {
            val fields = line.split(' ').mapNotNull { f -> f.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
            qpf = fields["qpf"]?.toLongOrNull() ?: continue
            render = fields["render"]
            xinput = fields["xinput"]
            size = fields["size"]
            continue
        }
        val parts = line.split(' ')
        when (parts[0]) {
            "P" -> parts.getOrNull(2)?.toIntOrNull()?.takeIf { parts.size == 3 && parts[1].toLongOrNull() != null }?.let { pads.add(it) }
            "X" -> if (parts.size >= 3 && parts[1].toLongOrNull() != null) errors.add(line.substringAfter(' ').substringAfter(' '))
            "F" -> if (inSlice && parts.size == 3 && parts[1].toLongOrNull() != null) flag(parts[2])?.let { focus.add(it) }
            "E" -> if (inSlice && parts.size == 5) {
                val input = parts[1].toLongOrNull()
                val present = parts[2].toLongOrNull()
                val level = flag(parts[4])
                if (input != null && present != null && level != null) events.add(ProbeEvent(input, present, parts[3], level))
            }
        }
    }
    return ProbeLog(qpf, render, xinput, size, events, focus, pads, errors)
}

fun ProbeLog.renderMs(source: String): List<Double> =
    if (qpf <= 0) emptyList() else events.filter { it.source == source }.map { (it.qpcPresent - it.qpcInput) * 1000.0 / qpf }

fun pairedProbeEvents(edges: List<EdgeSample>, probe: ProbeLog, path: LatencyPath): List<Pair<EdgeSample, ProbeEvent>>? {
    if (probe.qpf <= 0) return null
    val host = edges.filter { it.path == path }
    val guest = probe.events.filter { it.source == path.probeSource }
    return if (host.size == guest.size) host.zip(guest) else null
}

fun clockOffsetsMs(edges: List<EdgeSample>, probe: ProbeLog, path: LatencyPath): List<Double>? =
    pairedProbeEvents(edges, probe, path)?.map { (e, p) -> p.qpcInput * 1000.0 / probe.qpf - e.injectNs / 1e6 }

/** Meaningful only when [sharedClockBase] holds. */
fun probePresentAfterInjectMs(edges: List<EdgeSample>, probe: ProbeLog, path: LatencyPath): List<Double>? =
    pairedProbeEvents(edges, probe, path)?.map { (e, p) -> p.qpcPresent * 1000.0 / probe.qpf - e.injectNs / 1e6 }

/**
 * The probe cannot see input before the host injects it, nor after the host sees the frame.
 * Without host readback, a sub-second offset still means one base: a different one would be seconds to days away.
 */
fun sharedClockBase(offsetMedianMs: Double?, hostMedianMs: Double?): Boolean =
    offsetMedianMs != null && offsetMedianMs >= 0.0 && offsetMedianMs <= (hostMedianMs ?: 1000.0)

data class FramePush(val windowId: Int, val tag: Int, val ns: Long)

/** A PresentIdleNotify sent to the guest: the X server handing a presented buffer back. */
data class FrameIdle(val windowId: Int, val ns: Long)

/** completes: SurfaceFlinger transaction-complete arrival time by [scanoutKey]. */
data class ScanoutLog(val pushes: List<FramePush>, val completes: Map<Long, Long>, val idles: List<FrameIdle> = emptyList())

fun scanoutKey(windowId: Int, tag: Int) = (windowId.toLong() shl 32) or (tag.toLong() and 0xFFFFFFFFL)

/** Fed by ASurfaceRenderer.ScanoutFrameListener: pushes on X client threads, completes on a SurfaceFlinger binder thread. */
class ScanoutRecorder {
    private val pushes = ArrayList<FramePush>()
    private val completes = HashMap<Long, Long>()
    private val idles = ArrayList<FrameIdle>()

    // Tag 0: a frame pushed while no listener was set.
    @Synchronized
    fun onPush(windowId: Int, tag: Int, ns: Long) {
        if (tag != 0) pushes += FramePush(windowId, tag, ns)
    }

    @Synchronized
    fun onComplete(windowId: Int, tag: Int, ns: Long) {
        if (tag != 0) completes.putIfAbsent(scanoutKey(windowId, tag), ns)
    }

    @Synchronized
    fun onIdle(windowId: Int, ns: Long) {
        idles += FrameIdle(windowId, ns)
    }

    @Synchronized
    fun snapshot() = ScanoutLog(pushes.toList(), completes.toMap(), idles.toList())
}

/** The probe window (most GPU pushes; the probe presents ~100/s full screen), its pushes by time. */
fun ScanoutLog.probeWindowPushes(): List<FramePush> {
    val window = pushes.groupingBy { it.windowId }.eachCount().maxByOrNull { it.value }?.key ?: return emptyList()
    return pushes.filter { it.windowId == window }.sortedBy { it.ns }
}

fun pushIntervalMedianMs(pushes: List<FramePush>): Double? = medianOf(pushes.zipWithNext { a, b -> (b.ns - a.ns) / 1e6 })

data class ScreenTimes(
    val toCompleteNs: List<Long>,
    val compositorNs: List<Long>,
    val gapNs: List<Long>,
    val noPush: Int,
    val noCallback: Int,
)

/**
 * Meaningful only when [sharedClockBase] holds. Pairs each edge to the first probe-window push after the probe saw the
 * input: the probe calls Present right after, and a paced Present returns only when the next buffer comes back, after
 * its frame was pushed (phone timelines: push ~2.5 ms after input seen, Present return ~8 ms). Reads low when an older
 * frame is still in flight.
 */
fun screenTimes(edges: List<EdgeSample>, probe: ProbeLog, path: LatencyPath, log: ScanoutLog): ScreenTimes? {
    val pairs = pairedProbeEvents(edges, probe, path) ?: return null
    val pushes = log.probeWindowPushes()
    val toComplete = mutableListOf<Long>()
    val compositor = mutableListOf<Long>()
    val gap = mutableListOf<Long>()
    var noPush = 0
    var noCallback = 0
    for ((e, p) in pairs) {
        val seenNs = (p.qpcInput * 1e9 / probe.qpf).toLong()
        val push = pushes.firstOrNull { it.ns >= seenNs }
        if (push == null) {
            noPush++
            continue
        }
        val done = log.completes[scanoutKey(push.windowId, push.tag)]
        if (done == null) {
            noCallback++
            continue
        }
        toComplete += done - e.injectNs
        compositor += done - push.ns
        gap += push.ns - seenNs
    }
    return ScreenTimes(toComplete, compositor, gap, noPush, noCallback)
}

/**
 * Per edge, in ms after inject: probe saw input, probe Present returned, then the probe window's pushes (push/SF complete)
 * and PresentIdleNotify sends (the X server handing the buffer back; held to a schedule only while the FPS limiter
 * paces) from one 120 Hz frame before the input to 40 ms after the Present. Shows which push carries the
 * edge and where the guest waited. Empty unless host and probe edges pair.
 */
fun edgeTimelines(edges: List<EdgeSample>, probe: ProbeLog, path: LatencyPath, log: ScanoutLog): List<String> {
    val pairs = pairedProbeEvents(edges, probe, path) ?: return emptyList()
    val pushes = log.probeWindowPushes()
    val window = pushes.firstOrNull()?.windowId
    val idles = log.idles.filter { it.windowId == window }.sortedBy { it.ns }
    return pairs.map { (e, p) ->
        fun ms(ns: Long) = fmt((ns - e.injectNs) / 1e6)
        val seenNs = (p.qpcInput * 1e9 / probe.qpf).toLong()
        val presentNs = (p.qpcPresent * 1e9 / probe.qpf).toLong()
        val from = seenNs - 9_000_000
        val to = presentNs + 40_000_000
        val around = pushes.filter { it.ns in from..to }.joinToString(" ") { u ->
            "${ms(u.ns)}/${log.completes[scanoutKey(u.windowId, u.tag)]?.let(::ms) ?: "-"}"
        }
        val released = idles.filter { it.ns in from..to }.joinToString(" ") { ms(it.ns) }
        "${path.label} ${if (e.level) 1 else 0} seen=${ms(seenNs)} present=${ms(presentNs)} pushes=$around idles=$released"
    }
}

private fun PathResult.hostStats(): LatencyStats? = latencyStats(edges.mapNotNull { e -> e.detectNs?.let { it - e.injectNs } })

private fun fmt(v: Double) = String.format(java.util.Locale.US, "%.2f", v)

private fun statsText(s: LatencyStats?, none: String) =
    s?.let { "median=${fmt(it.medianMs)} p95=${fmt(it.p95Ms)} min=${fmt(it.minMs)} max=${fmt(it.maxMs)} ms" } ?: none

fun latencyHints(
    results: List<PathResult>,
    total: Counters,
    probe: ProbeLog?,
    envStarted: Boolean,
    probeExeExists: Boolean,
    scanout: ScanoutLog? = null,
): List<String> {
    val hints = mutableListOf<String>()
    if (probe == null) {
        hints += when {
            !envStarted -> "Wine environment did not start within 10 min (setup still running or failed)"
            !probeExeExists -> "Probe exe missing in C:/windows/temp: asset copy failed"
            else -> "Probe did not start within 10 min (no latency_probe.log header)"
        }
    }
    if (total.presents == 0) hints += "No frames reached the host hooks (renderer path not covered)"
    if (total.presents > 0 && total.unreadable > total.levelFrames + total.mixed) {
        hints += if (scanout != null) {
            "Frames not CPU-readable (SurfaceFlinger renderer): host-side detection is empty; the probe and 'to SF complete' lines carry the timing"
        } else {
            "Frames not CPU-readable (SurfaceFlinger/ASR renderer?): only probe-side timings are valid; switch renderer to Vulkan or OpenGL"
        }
    }
    if (probe != null) {
        for (r in results.filter { it.skipped == null }) {
            val label = r.path.label
            val probeEvents = probe.events.count { it.source == r.path.probeSource }
            val hostStats = r.hostStats()
            if (probeEvents == 0) {
                hints += "$label: probe saw no input (focus or injection problem; focus changes: ${probe.focusChanges.size})"
            }
            if (hostStats == null && r.frames.levelFrames > 0 && probeEvents > 0) {
                hints += "$label: probe reacted but host readback never changed (stale CPU mapping on this GPU?)"
            }
            val presentAfter = probePresentAfterInjectMs(r.edges, probe, r.path)
            val frameMs = r.frameMs()
            if (hostStats != null && sharedClockBase(clockOffsetsMs(r.edges, probe, r.path)?.let(::medianOf), hostStats.medianMs) &&
                presentAfter != null && frameMs != null
            ) {
                val lag = hostStats.medianMs - medianOf(presentAfter)!!
                if (lag > 2 * frameMs) {
                    hints += "$label: host readback lags the probe's Present by ${fmt(lag)} ms (> 2 frames of ${fmt(frameMs)} ms; readback may be stale, numbers too high)"
                }
            }
        }
        if (results.any { it.path == LatencyPath.GAMEPAD && it.skipped == null } && probe.padsSeen.isEmpty()) {
            hints += "Probe never saw a gamepad (xinput=${probe.xinput})"
        }
    }
    if (scanout != null && scanout.pushes.isEmpty()) {
        hints += "SurfaceFlinger: no GPU frames pushed during the run (probe drawn by GDI/CPU path?): to SF complete n/a"
    }
    if (scanout != null && scanout.pushes.isNotEmpty() && scanout.completes.isEmpty()) {
        hints += "SurfaceFlinger: no transaction-complete callbacks for ${scanout.pushes.size} pushed frames: " +
            "ASurfaceTransaction_setOnComplete is missing or never fired on this Android, so to SF complete is n/a"
    }
    return hints
}

fun formatLatencyReport(
    header: List<Pair<String, String>>,
    results: List<PathResult>,
    total: Counters,
    probe: ProbeLog?,
    hints: List<String>,
    elapsedSec: Double,
    rawProbeLog: String = "",
    scanout: ScanoutLog? = null,
): String = buildString {
    appendLine("GameNative latency test")
    header.forEach { (k, v) -> appendLine("$k: $v") }
    appendLine(
        "scope: host input injection -> guest frame handed to host (Present / window update). " +
            "Excludes touch digitizer, Android input dispatch, host compositing and scanout. " +
            "'to SF complete' (SurfaceFlinger renderer) adds compositing " +
            "up to SurfaceFlinger's transaction-complete callback, stamped on arrival in the app " +
            "(includes callback delivery; not panel scanout). It is paired to the first frame pushed after the probe saw the input " +
            "(the probe presents right after), so it reads low when an older frame is still in flight; see the timeline.",
    )
    val perSec = if (elapsedSec > 0) fmt(total.presents / elapsedSec) else "n/a"
    appendLine("frames total: presents=${total.presents} ($perSec/s) small=${total.small} unreadable=${total.unreadable} mixed=${total.mixed} level=${total.levelFrames}")
    if (scanout == null) {
        appendLine("scanout: n/a")
    } else {
        val w = scanout.probeWindowPushes()
        appendLine(
            "scanout: pushed=${scanout.pushes.size} callbacks=${scanout.completes.size} probe window=${w.firstOrNull()?.windowId ?: "-"} " +
                "pushes=${w.size} (${pushIntervalMedianMs(w)?.let(::fmt) ?: "n/a"} ms/push)",
        )
    }
    for (r in results) {
        val label = r.path.label
        if (r.skipped != null) {
            appendLine("$label  skipped: ${r.skipped}")
            continue
        }
        val detected = r.edges.count { it.detectNs != null }
        val unmeasured = r.edges.count { !it.measured }
        val timeouts = r.edges.count { it.measured && it.detectNs == null }
        val frameMs = r.frameMs()?.let { "${fmt(it)}ms/frame" } ?: "n/a ms/frame"
        val stats = statsText(r.hostStats(), "no detections")
        appendLine("$label  injected=${r.edges.size} detected=$detected timeouts=$timeouts unmeasured=$unmeasured frames=${r.frames.presents} level=${r.frames.levelFrames} ($frameMs)  $stats")
    }
    val ran = results.filter { it.skipped == null }
    val timelines = mutableListOf<String>()
    if (probe != null) {
        for (r in ran) {
            val render = probe.renderMs(r.path.probeSource)
            val rs = render.takeIf { it.isNotEmpty() }?.let {
                val sorted = it.sorted()
                "median=${fmt(medianOf(sorted)!!)} p95=${fmt(p95(sorted))} ms"
            } ?: "no events"
            appendLine("${r.path.label} probe render (input seen -> Present returned): n=${render.size} $rs")
        }
        for (r in ran) {
            val label = r.path.label
            val offsets = clockOffsetsMs(r.edges, probe, r.path)
            if (offsets == null || offsets.isEmpty()) {
                val probeCount = probe.events.count { it.source == r.path.probeSource }
                appendLine("$label offset: n/a (edge count host=${r.edges.size} probe=$probeCount)")
                if (scanout != null) appendLine("$label to SF complete: n/a (no paired events)")
                continue
            }
            val offMedian = medianOf(offsets)
            val shared = sharedClockBase(offMedian, r.hostStats()?.medianMs)
            appendLine(
                "$label probe-host offset ms: median=${fmt(offMedian!!)} min=${fmt(offsets.min())} max=${fmt(offsets.max())} " +
                    "(shared base: ${if (shared) "yes" else "no"}; offset = transport into the guest)",
            )
            if (shared) {
                probePresentAfterInjectMs(r.edges, probe, r.path)?.let(::medianOf)?.let { appendLine("$label probe Present after inject: median=${fmt(it)} ms") }
            }
            if (scanout == null) continue
            if (!shared) {
                appendLine("$label to SF complete: n/a (no shared clock base)")
                continue
            }
            timelines += edgeTimelines(r.edges, probe, r.path, scanout)
            screenTimes(r.edges, probe, r.path, scanout)?.let {
                appendLine(
                    "$label to SF complete (inject -> SurfaceFlinger complete): " +
                        "n=${it.toCompleteNs.size} ${statsText(latencyStats(it.toCompleteNs), "no samples")}; " +
                        "compositor (pushed -> complete): ${statsText(latencyStats(it.compositorNs), "no samples")}; " +
                        "gap input seen -> next push median=${medianOf(it.gapNs.map { g -> g / 1e6 })?.let(::fmt) ?: "n/a"} ms; " +
                        "no push=${it.noPush} no callback=${it.noCallback}",
                )
            }
        }
    }
    appendLine("hints:")
    if (hints.isEmpty()) appendLine("  none") else hints.forEach { appendLine("  $it") }
    if (timelines.isNotEmpty()) {
        appendLine("timeline (ms after inject: probe saw input, probe Present returned, probe-window pushes as push/SF complete, probe-window buffers handed back to the guest):")
        timelines.forEach(::appendLine)
    }
    appendLine("samples:")
    for (r in results) {
        for (e in r.edges) {
            val lat = e.detectNs?.let { fmt((it - e.injectNs) / 1e6) } ?: if (e.measured) "timeout" else "unmeasured"
            appendLine("${r.path.label} ${if (e.level) 1 else 0} ${e.injectNs} ${e.detectNs ?: "-"} $lat")
        }
    }
    appendLine("probe log:")
    append(rawProbeLog)
}
