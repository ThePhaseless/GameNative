package app.gamenative.ui.screen.xserver

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.gamenative.BuildConfig
import app.gamenative.PluviaApp
import app.gamenative.R
import com.winlator.container.Container
import com.winlator.inputcontrols.ExternalController
import com.winlator.inputcontrols.GamepadState
import com.winlator.renderer.ASurfaceRenderer
import com.winlator.renderer.GPUImage
import com.winlator.renderer.NativeTexture
import com.winlator.winhandler.WinHandler
import com.winlator.xserver.Drawable
import com.winlator.xserver.Pointer
import com.winlator.xserver.Window
import com.winlator.xserver.WindowManager
import com.winlator.xserver.XKeycode
import com.winlator.xserver.XServer
import com.winlator.xserver.extensions.PresentExtension
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.function.Consumer
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import timber.log.Timber

private const val TAG = "LatencyTest"
private const val EDGES_PER_PATH = 40
private const val GATE_MS = 10 * 60_000L

@Composable
internal fun LatencyTestOverlay(xServer: XServer?, appId: String, container: Container) {
    val context = LocalContext.current
    var status by remember { mutableStateOf("") }
    var report by remember { mutableStateOf("") }
    var runKey by remember { mutableIntStateOf(0) }

    // Added once per session and fed only while a run has installed the hook: removing it mid-session
    // would race the Vortek thread iterating WindowManager's plain listener list.
    DisposableEffect(xServer) {
        val xs = xServer ?: return@DisposableEffect onDispose {}
        val listener = object : WindowManager.OnWindowModificationListener {
            override fun onUpdateWindowContent(window: Window) {
                val probe = PresentExtension.frameProbe ?: return
                // The GL present copy fires this for a frame the hook already counted.
                if (PresentExtension.frameProbeSeen.get() == true) return
                // The explorer /desktop=shell window is full-screen and often black; it would fake black frames.
                if (!xs.isDesktopWindow(window)) probe.accept(window.content)
            }
        }
        xs.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER).use { xs.windowManager.addOnWindowModificationListener(listener) }
        onDispose {
            runCatching {
                xs.lock(XServer.Lockable.WINDOW_MANAGER, XServer.Lockable.DRAWABLE_MANAGER).use { xs.windowManager.removeOnWindowModificationListener(listener) }
            }
        }
    }

    LaunchedEffect(xServer, runKey) {
        if (xServer != null) {
            report = ""
            report = withContext(Dispatchers.Default) { runLatencyTest(context, xServer, appId, container, runKey) { status = it } }
        }
    }

    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopStart) {
        val style = TextStyle(color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .background(Color.Black.copy(alpha = 0.75f))
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(stringResource(R.string.option_test_latency), style = style)
            Text(stringResource(R.string.latency_test_hands_off), style = style)
            Text(status, style = style)
            Row {
                TextButton(onClick = { runKey++ }) { Text(stringResource(R.string.latency_test_run_again)) }
                TextButton(
                    enabled = report.isNotEmpty(),
                    onClick = {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_TEXT, report)
                        }
                        context.startActivity(Intent.createChooser(send, context.getString(R.string.latency_test_share)))
                    },
                ) { Text(stringResource(R.string.latency_test_share)) }
            }
            if (report.isNotEmpty()) {
                // The samples and the raw probe log stay in the file and the share text.
                val summary = if ("\nsamples:" in report) report.substringBefore("\nsamples:") + "\n" + report.lines().last() else report
                Text(summary, style = style)
            }
        }
    }
}

/** Runs on a background dispatcher; returns the report text plus its `saved:` line. */
private suspend fun runLatencyTest(
    context: Context,
    xServer: XServer,
    appId: String,
    container: Container,
    runKey: Int,
    status: (String) -> Unit,
): String {
    val started = System.nanoTime()
    fun sinceMs(t: Long) = (System.nanoTime() - t) / 1_000_000
    fun elapsedSec() = (System.nanoTime() - started) / 1e9
    val tempDir = File(container.rootDir, ".wine/drive_c/windows/temp")
    val logFile = File(tempDir, "latency_probe.log")
    val exeFile = File(tempDir, "LatencyProbe.exe")
    // ISO_8859_1 so char offsets equal byte offsets (parseProbeLog's eventsFrom).
    fun readLog(): String? = runCatching { logFile.takeIf { it.exists() }?.readBytes()?.toString(Charsets.ISO_8859_1) }.getOrNull()
    val sw = xServer.screenInfo.width.toInt()
    val sh = xServer.screenInfo.height.toInt()
    val earlyStops = mutableListOf<String>()

    fun header(probe: ProbeLog?, hostChannel: Boolean?) = buildList {
        add("app" to BuildConfig.VERSION_NAME)
        add("device" to "${Build.MANUFACTURER} ${Build.MODEL}")
        add("android" to Build.VERSION.RELEASE)
        add("renderer" to (xServer.renderer?.javaClass?.simpleName ?: "none"))
        add("asr" to Drawable.IS_ASR().toString())
        if (xServer.renderer is ASurfaceRenderer) add("sf compatibility mode" to container.sfCompatMode.toString())
        add("present pacing fps" to (xServer.getExtension<PresentExtension>(PresentExtension.MAJOR_OPCODE.toInt())?.frameRateLimit?.let { if (it > 0) it.toString() else "off" } ?: "n/a"))
        add("display refresh" to (context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate?.let { "$it Hz" } ?: "n/a"))
        add("screen" to xServer.screenInfo.toString())
        add("container variant" to container.containerVariant.orEmpty())
        add("graphics driver" to "${container.graphicsDriver} ${container.graphicsDriverVersion}")
        add("dxwrapper" to container.dxWrapper.orEmpty())
        add("probe" to (probe?.let { "render=${it.render} xinput=${it.xinput} size=${it.size}" } ?: "not started"))
        add("host channel" to (hostChannel?.toString() ?: "n/a"))
        add("run" to runKey.toString())
        if (earlyStops.isNotEmpty()) add("early stops" to earlyStops.joinToString("; "))
    }

    suspend fun finish(text: String): String {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "latency_tests")
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "latency_${appId.replace(Regex("[^A-Za-z0-9_.-]"), "_")}_$stamp.txt")
        val saved = withContext(Dispatchers.IO) {
            runCatching { dir.mkdirs(); file.writeText(text); file.absolutePath }.getOrElse { "write failed (${it.message})" }
        }
        val out = "$text\nsaved: $saved"
        out.lines().forEach { Timber.tag(TAG).i(it) }
        return out
    }

    if (xServer.inputEventSink != null) {
        val text = buildString {
            appendLine("GameNative latency test")
            header(null, null).forEach { (k, v) -> appendLine("$k: $v") }
            append("unsupported: Gamescope session (frames do not pass the X server)")
        }
        status("unsupported: Gamescope session")
        return finish(text)
    }

    val sampler = LatencySampler()
    // One object: installed in the hook and compared at cleanup (a lambda passed twice would be two objects).
    val consumer = Consumer<Drawable> { d ->
        val now = System.nanoTime()
        synchronized(d.renderLock) {
            val tex = d.texture
            // A GPUImage's pixels are mapped only between lockPixels and unlockPixels; locking also sets its stride.
            val data = when (tex) {
                is GPUImage -> tex.lockPixels(GPUImage.READ)
                is NativeTexture -> tex.virtualData
                else -> d.data
            }
            try {
                val w = d.width.toInt()
                val h = d.height.toInt()
                val row = (tex as? NativeTexture)?.stride?.toInt()?.takeIf { it > 0 } ?: w
                sampler.onFrame(LatencyFrame.probeSized(w, h, sw, sh), data != null, LatencyFrame.level(data, row, w, h), now)
            } finally {
                if (tex is GPUImage) tex.unlockPixels()
            }
        }
    }
    val pad = GamepadState()
    var padTouched = false
    var phase = "start"
    var cancelled = false
    val asr = xServer.renderer as? ASurfaceRenderer
    val scanout = ScanoutRecorder()
    // One object, compared at cleanup ("Run again" may already have installed its own).
    val scanoutListener = object : ASurfaceRenderer.ScanoutFrameListener {
        override fun onFramePushed(windowId: Int, tag: Int, pushTimeNs: Long) = scanout.onPush(windowId, tag, pushTimeNs)
        override fun onFrameLatched(windowId: Int, serial: Int, presentTimeNs: Long) = scanout.onComplete(windowId, serial, presentTimeNs)
    }
    val idleProbe = PresentExtension.IdleProbe { windowId, ns -> scanout.onIdle(windowId, ns) }

    fun inject(path: LatencyPath, down: Boolean) {
        when (path) {
            LatencyPath.KEY -> if (down) xServer.injectKeyPress(XKeycode.KEY_SPACE) else xServer.injectKeyRelease(XKeycode.KEY_SPACE)
            LatencyPath.MOUSE -> if (down) {
                xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT)
            } else {
                xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT)
            }
            LatencyPath.GAMEPAD -> {
                pad.setPressed(ExternalController.IDX_BUTTON_A.toInt(), down)
                WinHandler.getActiveInstance()?.sendVirtualGamepadState(pad, 0)
            }
        }
    }

    try {
        // Also feeds the window content listener LatencyTestOverlay registers.
        PresentExtension.frameProbe = consumer

        // Start gate: xEnvironment is set only after getWineStartCommand cleared windows/temp, so a log seen after it is this session's.
        phase = "start gate"
        val gateStart = System.nanoTime()
        var envStarted = false
        var probe: ProbeLog? = null
        while (sinceMs(gateStart) < GATE_MS) {
            if (!envStarted) envStarted = PluviaApp.xEnvironment != null
            if (envStarted) probe = readLog()?.let { parseProbeLog(it) }?.takeIf { it.qpf > 0 }
            if (probe != null) break
            val s = sinceMs(gateStart) / 1000
            status(
                if (!envStarted) {
                    "waiting for Wine environment: ${s}s (pre-install steps may run first)"
                } else {
                    "waiting for probe: ${s}s exe=${if (exeFile.exists()) "present" else "missing"} frames=${sampler.snapshot().presents}"
                },
            )
            delay(500)
        }
        if (probe == null) {
            status("probe did not start")
            val total = sampler.snapshot()
            val hints = latencyHints(emptyList(), total, null, envStarted, exeFile.exists())
            return finish(formatLatencyReport(header(null, null), emptyList(), total, null, hints, elapsedSec()))
        }

        phase = "black frame wait"
        var hostChannel = false
        val blackStart = System.nanoTime()
        // SurfaceFlinger renderer: pixmaps are AHBImage without a CPU mapping, so waiting for a black frame only burns 10 s.
        while (!Drawable.IS_ASR() && sinceMs(blackStart) < 10_000) {
            if (sampler.lastLevel == false) {
                hostChannel = true
                break
            }
            status("waiting for a black probe frame: ${sinceMs(blackStart) / 1000}s frames=${sampler.snapshot().presents}")
            delay(100)
        }
        val note = if (hostChannel) "" else "host cannot read probe frames, probe log only; "
        // After the start gate (up to 10 min), so the record covers only the run.
        asr?.setScanoutFrameListener(scanoutListener)
        if (asr != null) PresentExtension.idleProbe = idleProbe
        status("${note}starting")
        delay(1000)
        // Taken after the waits so a cancelled run's cleanup release stays out of this run's probe events.
        val eventsFrom = readLog()?.length ?: 0

        val results = mutableListOf<PathResult>()
        for (path in LatencyPath.entries) {
            phase = path.label
            val startCounters = sampler.snapshot()
            val pathStart = System.nanoTime()
            val edges = mutableListOf<EdgeSample>()
            var skipped: String? = null
            if (path == LatencyPath.GAMEPAD && container.containerVariant.equals(Container.GLIBC, ignoreCase = true)) {
                skipped = "glibc container: gamepad reaches the guest over UDP from the controls profile, not injectable"
            } else {
                if (path == LatencyPath.GAMEPAD) {
                    padTouched = true
                    WinHandler.getActiveInstance()?.sendVirtualGamepadState(pad, 0)
                    status("${note}gamepad: waiting 3s for the virtual pad to connect")
                    delay(3000) // evshim hot-plugs the virtual joystick on the first connected state
                }
                if (path == LatencyPath.MOUSE) xServer.injectPointerMove(sw / 2, sh / 2)
                for (i in 0 until EDGES_PER_PATH) {
                    val press = i % 2 == 0
                    delay(Random.nextLong(120, 381)) // keeps samples off the vsync phase
                    if (press && hostChannel && sampler.lastLevel != false) {
                        inject(path, false)
                        delay(500)
                        if (sampler.lastLevel != false) {
                            earlyStops += "${path.label}: stuck white after ${edges.size} edges"
                            break
                        }
                    }
                    // A release only shows on screen when the press turned it white; otherwise the next black frame would fake a result.
                    val measurable = hostChannel && (press || sampler.lastLevel == true)
                    val t0 = System.nanoTime()
                    sampler.arm(press, t0)
                    inject(path, press)
                    var latency: Long? = null
                    if (measurable) {
                        while (System.nanoTime() - t0 < 1_000_000_000L) {
                            latency = sampler.take()
                            if (latency != null) break
                            delay(2)
                        }
                    } else {
                        delay(300)
                    }
                    sampler.disarm()
                    edges += EdgeSample(path, press, t0, latency?.let { t0 + it }, measurable)
                    val last = latency?.let { "%.1f ms".format(Locale.US, it / 1e6) } ?: if (measurable) "timeout" else "unmeasured"
                    status("$note${path.label} ${i + 1}/$EDGES_PER_PATH last=$last")
                    if (i == 2 && edges.none { it.detectNs != null }) {
                        val probeSaw = readLog()?.let { parseProbeLog(it, eventsFrom) }?.events?.any { it.source == path.probeSource } == true
                        if (!probeSaw) {
                            earlyStops += "${path.label}: no response on either channel"
                            inject(path, false) // edge 2 was a press; a late reaction would leave the next path stuck white
                            break
                        }
                    }
                }
            }
            results += PathResult(path, edges, skipped, sampler.snapshot() - startCounters, sinceMs(pathStart))
        }

        phase = "report"
        val text = readLog().orEmpty()
        val from = if (eventsFrom > text.length) 0 else eventsFrom
        val finalProbe = parseProbeLog(text, eventsFrom)
        val headerLine = text.lines().lastOrNull { it.startsWith("# LatencyProbe ") }
        val raw = if (from == 0 || headerLine == null) text else headerLine + "\n" + text.substring(from)
        val total = sampler.snapshot()
        val scanoutLog = asr?.let { scanout.snapshot() }
        val hints = latencyHints(results, total, finalProbe, envStarted = true, probeExeExists = exeFile.exists(), scanout = scanoutLog)
        status("done in ${"%.0f".format(Locale.US, elapsedSec())}s")
        return finish(formatLatencyReport(header(finalProbe, hostChannel), results, total, finalProbe, hints, elapsedSec(), raw, scanout = scanoutLog))
    } catch (e: CancellationException) {
        cancelled = true
        throw e
    } finally {
        withContext(NonCancellable) {
            // "Run again" starts the next run before this cleanup; clear the hook only if it is still ours.
            if (PresentExtension.frameProbe === consumer) PresentExtension.frameProbe = null
            if (asr != null && asr.scanoutFrameListener === scanoutListener) asr.setScanoutFrameListener(null)
            if (PresentExtension.idleProbe === idleProbe) PresentExtension.idleProbe = null
            // Each step on its own, so one failing (the session may be shutting down) does not skip the rest.
            runCatching { xServer.injectKeyRelease(XKeycode.KEY_SPACE) }
            runCatching { xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT) }
            // A neutral send marks slot 0 connected, so only undo a pad this run touched.
            if (padTouched) runCatching { WinHandler.getActiveInstance()?.sendVirtualGamepadState(GamepadState(), 0) }
            if (cancelled) Timber.tag(TAG).i("cancelled after %.1fs (%s)", elapsedSec(), phase)
        }
    }
}
