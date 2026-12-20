package hr.heartrate.ppg

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MeasureScreen(settings: AppSettings, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val holder = remember { arrayOfNulls<PpgCamera>(1) }
    val processor = remember { PulseProcessor { lock -> holder[0]?.setExposureLock(lock) } }

    var resumed by remember {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    var error by remember { mutableStateOf<String?>(null) }
    /** Konačni rezultat mjerenja zadanog trajanja (null dok mjerenje traje). */
    var result by remember { mutableStateOf<Summary?>(null) }
    /** Prst je maknut usred mjerenja zadanog trajanja. */
    var interrupted by remember { mutableStateOf(false) }
    var restartToken by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        var lastLog = 0L
        lateinit var camera: PpgCamera
        camera = PpgCamera(
            context.applicationContext,
            onSample = { ts, rgb ->
                processor.process(ts, rgb, camera.aeConverged)
                if (ts - lastLog > 1_000_000_000L) { // dijagnostika samo u logcat
                    lastLog = ts
                    val s = processor.state
                    Log.d("Puls", String.format(Locale.US,
                        "R=%.1f G=%.1f B=%.1f ae=%b lock=%b iso=%d phase=%s bpm=%.1f q=%s n=%d",
                        rgb.r, rgb.g, rgb.b, camera.aeConverged, camera.exposureLocked, camera.iso,
                        s.phase, s.bpm, s.quality, s.ibiCount))
                }
            },
            onInfo = {},
            onError = { error = it },
        )
        holder[0] = camera
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> resumed = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            holder[0] = null
            camera.release()
        }
    }

    val mode = settings.mode
    val durationS = settings.durationS
    // Kamera (i torch) radi dok je zaslon aktivan, osim kad je mjerenje završilo s rezultatom.
    val cameraOn = resumed && !(mode == MeasureMode.TIMED && result != null)

    LaunchedEffect(cameraOn, mode, restartToken) {
        val cam = holder[0] ?: return@LaunchedEffect
        if (cameraOn) {
            error = null
            interrupted = false
            processor.reset()
            cam.start()
        } else {
            cam.stop()
        }
    }

    // Mjerenje zadanog trajanja: trajanje se broji po timestampovima senzora od početka
    // neprekinute faze MEASURING; ako se prst makne, mjerenje kreće ispočetka.
    LaunchedEffect(cameraOn, mode, durationS, restartToken) {
        if (!cameraOn || mode != MeasureMode.TIMED) return@LaunchedEffect
        val durNs = durationS * 1_000_000_000L
        var started = false
        while (true) {
            withFrameNanos { }
            val s = processor.state
            if (s.measuringSinceNs >= 0) {
                started = true
                interrupted = false
                if (s.timestampNs - s.measuringSinceNs >= durNs) {
                    result = processor.summarize(s.measuringSinceNs, s.measuringSinceNs + durNs)
                    break
                }
            } else if (started) {
                started = false
                interrupted = true
            }
        }
    }

    // Osvježavanje prikaza na svakom frameu zaslona.
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) withFrameNanos { tick = it }
    }
    @Suppress("UNUSED_EXPRESSION") tick
    val st = processor.state

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("puls") },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Postavke")
                    }
                },
            )
        },
    ) { pad ->
        Column(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = mode == MeasureMode.TIMED,
                    onClick = { settings.updateMode(MeasureMode.TIMED); result = null },
                    shape = SegmentedButtonDefaults.itemShape(0, 2),
                ) { Text("Mjerenje $durationS s") }
                SegmentedButton(
                    selected = mode == MeasureMode.CONTINUOUS,
                    onClick = { settings.updateMode(MeasureMode.CONTINUOUS); result = null },
                    shape = SegmentedButtonDefaults.itemShape(1, 2),
                ) { Text("Kontinuirano") }
            }

            Spacer(Modifier.height(48.dp))

            val res = result
            val isFinal = mode == MeasureMode.TIMED && res != null
            val bpm = if (isFinal) res!!.bpm else st.bpm
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    if (bpm.isNaN()) "--" else bpm.roundToInt().toString(),
                    fontSize = 96.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isFinal || mode == MeasureMode.CONTINUOUS) MaterialTheme.colorScheme.onSurface
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f),
                )
                Text(" otk/min", style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 20.dp))
            }

            Spacer(Modifier.height(16.dp))

            if (isFinal) {
                Text(
                    if (res!!.bpm.isNaN()) "Mjerenje nije uspjelo – signal nije bio dovoljno pravilan."
                    else "Rezultat mjerenja ($durationS s)",
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(24.dp))
                Button(onClick = { result = null; restartToken++ }) { Text("Ponovi mjerenje") }
            } else {
                Text(
                    statusText(st, mode, interrupted),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                    color = statusColor(st),
                )
                if (mode == MeasureMode.TIMED) {
                    val durNs = durationS * 1_000_000_000L
                    val elapsed = if (st.measuringSinceNs >= 0) st.timestampNs - st.measuringSinceNs else 0L
                    val frac = (elapsed.toFloat() / durNs).coerceIn(0f, 1f)
                    Spacer(Modifier.height(24.dp))
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (st.measuringSinceNs >= 0)
                            "još ${ceil((durNs - elapsed).coerceAtLeast(0) / 1e9).toInt()} s"
                        else " ",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            error?.let {
                Spacer(Modifier.height(16.dp))
                Text(it, color = MaterialTheme.colorScheme.error)
            }

            if (settings.showGraph && !isFinal) {
                Spacer(Modifier.height(32.dp))
                val filt = processor.filtered.snapshot(WINDOW_NS)
                val beats = processor.beats.snapshot(WINDOW_NS)
                val tEnd = if (filt.size > 0) filt.t[filt.size - 1] else 0L
                SignalGraph(filt, tEnd, beats, Color(0xFFFF5252), Modifier.fillMaxWidth().height(200.dp))
            }
        }
    }
}

private fun statusText(s: PulseState, mode: MeasureMode, interrupted: Boolean): String = when {
    s.phase == Phase.NO_FINGER && interrupted -> "Prst je maknut – mjerenje kreće ispočetka.\nVrati prst na kameru."
    s.phase == Phase.NO_FINGER -> "Stavi jagodicu prsta na stražnju kameru i bljeskalicu"
    s.phase == Phase.SETTLING -> "Prst otkriven – pripremam…"
    s.phase == Phase.STABILIZING -> "Drži prst mirno…"
    s.saturated -> "Promijeni pritisak prsta"
    mode == MeasureMode.TIMED -> "Mjerim – drži prst mirno"
    s.quality == Quality.GOOD -> "Dobar signal"
    s.quality == Quality.FAIR -> "Prihvatljiv signal"
    s.quality == Quality.POOR -> "Loš signal – drži prst mirno, bez jakog pritiska"
    else -> "Tražim otkucaje…"
}

@Composable
private fun statusColor(s: PulseState): Color = when {
    s.phase != Phase.MEASURING -> MaterialTheme.colorScheme.onSurfaceVariant
    s.quality == Quality.POOR -> Color(0xFFF44336)
    else -> MaterialTheme.colorScheme.onSurface
}
