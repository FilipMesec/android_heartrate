package hr.heartrate.ppg

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Trajanje mjerenja s konačnim rezultatom. */
private const val DURATION_S = 10
private const val DURATION_NS = DURATION_S * 1_000_000_000L

@Composable
fun MeasureScreen() {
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
    var preview by remember { mutableStateOf<PreviewFrame?>(null) }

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
            onPreview = { preview = it },
            onInfo = {},
            onError = { error = it },
        )
        holder[0] = camera
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                // Svako otvaranje aplikacije (i povratak iz pozadine) kreće s novim mjerenjem.
                Lifecycle.Event.ON_START -> result = null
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

    // Kamera (i torch) radi dok je zaslon aktivan, osim kad je mjerenje završilo s rezultatom.
    val cameraOn = resumed && result == null

    LaunchedEffect(cameraOn, restartToken) {
        val cam = holder[0] ?: return@LaunchedEffect
        if (cameraOn) {
            error = null
            interrupted = false
            preview = null
            processor.reset()
            cam.start()
        } else {
            cam.stop()
        }
    }

    // Mjerenje zadanog trajanja: trajanje se broji po timestampovima senzora od početka
    // neprekinute faze MEASURING; ako se prst makne, mjerenje kreće ispočetka.
    LaunchedEffect(cameraOn, restartToken) {
        if (!cameraOn) return@LaunchedEffect
        var started = false
        while (true) {
            withFrameNanos { }
            val s = processor.state
            if (s.measuringSinceNs >= 0) {
                started = true
                interrupted = false
                if (s.timestampNs - s.measuringSinceNs >= DURATION_NS) {
                    result = processor.summarize(s.measuringSinceNs, s.measuringSinceNs + DURATION_NS)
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

    val res = result
    val measuring = st.measuringSinceNs >= 0
    val elapsed = if (measuring) st.timestampNs - st.measuringSinceNs else 0L
    val progress = when {
        res != null -> 1f
        else -> (elapsed.toFloat() / DURATION_NS).coerceIn(0f, 0.999f)
    }
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    BoxWithConstraints(Modifier.fillMaxSize().statusBarsPadding()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.height(64.dp), contentAlignment = Alignment.Center) {
                    Text("puls", Modifier.semantics { heading() },
                        style = textStyle(18.sp, 24.sp, FontWeight.Medium))
                }
                Spacer(Modifier.height(80.dp))
                PulseRing(progress) {
                    if (res == null && !measuring) {
                        CameraPreview(preview)
                    } else {
                        // Nakon završetka mjerenja kamera stoji, pa ostaje zadnja krivulja.
                        Reading(
                            bpm = res?.bpm ?: st.bpm,
                            signal = processor.filtered.snapshot(CURVE_WINDOW_NS),
                            measuringSinceNs = st.measuringSinceNs,
                            modifier = Modifier.align(Alignment.TopCenter).offset(y = 32.dp),
                        )
                    }
                }
                Spacer(Modifier.height(48.dp))
                Column(
                    Modifier.padding(horizontal = 48.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (res != null) {
                        SecondaryText(
                            if (res.bpm.isNaN()) "Mjerenje nije uspjelo – signal nije bio dovoljno pravilan."
                            else "Rezultat mjerenja ($DURATION_S s)",
                        )
                    } else {
                        val poor = measuring && st.quality == Quality.POOR
                        Text(
                            statusText(st, interrupted),
                            style = textStyle(16.sp, 22.sp, FontWeight.Medium),
                            color = if (poor) PulsColors.Error else PulsColors.Ink,
                            textAlign = TextAlign.Center,
                        )
                        SecondaryText(
                            when {
                                measuring ->
                                    "još ${ceil((DURATION_NS - elapsed).coerceAtLeast(0) / 1e9).toInt()} s"
                                st.phase != Phase.NO_FINGER -> "Prst je na kameri"
                                interrupted -> "Vrati prst na kameru"
                                else -> "Pomiči prst dok krug ne postane crven"
                            },
                        )
                    }
                    error?.let { SecondaryText(it, PulsColors.Error) }
                }
            }
            if (res != null) {
                Button(
                    onClick = { result = null; restartToken++ },
                    modifier = Modifier
                        .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = maxOf(48.dp, navBar + 16.dp))
                        .fillMaxWidth()
                        .height(56.dp),
                    shape = RoundedCornerShape(28.dp),
                ) { Text("Ponovi mjerenje", style = textStyle(16.sp, 22.sp, FontWeight.Medium)) }
            }
        }
    }
}

/** Broj otkucaja s krivuljom, unutar prstena. */
@Composable
private fun Reading(bpm: Float, signal: SignalBuffer.Snapshot, measuringSinceNs: Long, modifier: Modifier) {
    // Prsten je stalne veličine, pa tekst u njemu ne prati postavku veličine fonta.
    val density = LocalDensity.current
    fun fixed(size: Dp): TextUnit = with(density) { size.toSp() }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (bpm.isNaN()) "--" else bpm.roundToInt().toString(),
            style = textStyle(fixed(96.dp), fixed(96.dp), FontWeight.Light)
                .copy(letterSpacing = fixed((-4).dp)),
            maxLines = 1,
            softWrap = false,
        )
        Text("otk/min", style = textStyle(fixed(16.dp), fixed(24.dp)), color = PulsColors.InkMuted)
        Spacer(Modifier.height(4.dp))
        PulseCurve(signal, measuringSinceNs)
    }
}

@Composable
private fun SecondaryText(text: String, color: Color = PulsColors.InkMuted) {
    Text(text, style = textStyle(14.sp, 20.sp), color = color, textAlign = TextAlign.Center)
}

private fun textStyle(size: TextUnit, lineHeight: TextUnit, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = Figtree,
    fontSize = size,
    lineHeight = lineHeight,
    fontWeight = weight,
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

private fun statusText(s: PulseState, interrupted: Boolean): String = when {
    s.phase == Phase.NO_FINGER && interrupted -> "Prst je maknut – mjerenje kreće ispočetka"
    s.phase == Phase.NO_FINGER -> "Stavi jagodicu prsta na stražnju kameru i bljeskalicu"
    s.phase == Phase.SETTLING -> "Prst otkriven – pripremam…"
    s.phase == Phase.STABILIZING -> "Drži prst mirno…"
    s.saturated -> "Promijeni pritisak prsta"
    s.quality == Quality.POOR -> "Loš signal – drži prst mirno, bez jakog pritiska"
    else -> "Mjerim – drži prst mirno"
}
