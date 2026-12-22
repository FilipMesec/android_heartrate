package hr.heartrate.ppg

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Dio signala koji stane u malu krivulju (oko tri otkucaja). */
const val CURVE_WINDOW_NS = 3_000_000_000L

/**
 * Prsten napretka oko sadržaja, od vrha u smjeru kazaljke na satu.
 *
 * @param progress 0..1; točka na kraju luka crta se samo dok mjerenje traje (0 < progress < 1).
 */
@Composable
fun PulseRing(progress: Float, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.size(296.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = 140.dp.toPx()
            if (progress < 1f) drawCircle(PulsColors.Track, radius, style = Stroke(1.5.dp.toPx()))
            if (progress <= 0f) return@Canvas
            val sweep = 360f * progress.coerceAtMost(1f)
            drawArc(
                PulsColors.Peach,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(center.x - radius, center.y - radius),
                size = Size(2 * radius, 2 * radius),
                style = Stroke(2.5.dp.toPx()),
            )
            if (progress < 1f) {
                val angle = (sweep - 90f) * PI.toFloat() / 180f
                drawCircle(
                    PulsColors.PeachStrong,
                    7.dp.toPx(),
                    Offset(center.x + radius * cos(angle), center.y + radius * sin(angle)),
                )
            }
        }
        content()
    }
}

/**
 * Stvarni filtrirani PPG signal; najnoviji uzorak je uz desni rub.
 *
 * @param measuringSinceNs početak mjerenja: visina krivulje se određuje iz signala nakon njega,
 *   da je prijelazna pojava filtra ne spljošti; -1 ako mjerenje ne traje.
 */
@Composable
fun PulseCurve(signal: SignalBuffer.Snapshot, measuringSinceNs: Long, modifier: Modifier = Modifier) {
    Canvas(modifier.size(136.dp, 40.dp)) {
        if (signal.size < 2) return@Canvas
        val tEnd = signal.t[signal.size - 1]
        val tStart = tEnd - CURVE_WINDOW_NS
        val scaleFrom =
            if (measuringSinceNs >= 0 && tEnd - measuringSinceNs > 1_000_000_000L) maxOf(tStart, measuringSinceNs)
            else tStart
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (k in 0 until signal.size) {
            if (signal.t[k] < scaleFrom) continue
            lo = minOf(lo, signal.v[k])
            hi = maxOf(hi, signal.v[k])
        }
        if (lo > hi) return@Canvas
        val span = (hi - lo).coerceAtLeast(0.2f)
        val mid = (hi + lo) / 2f
        val stroke = 2.dp.toPx()
        val traceHeight = size.height - 2 * stroke

        val path = Path()
        for (k in 0 until signal.size) {
            val x = size.width - (tEnd - signal.t[k]).toFloat() / CURVE_WINDOW_NS * size.width
            val y = center.y - (signal.v[k] - mid) / span * traceHeight
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        clipRect {
            drawPath(path, PulsColors.Peach, style = Stroke(stroke, join = StrokeJoin.Round))
        }
    }
}
