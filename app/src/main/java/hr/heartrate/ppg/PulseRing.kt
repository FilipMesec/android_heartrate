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
import androidx.compose.ui.graphics.Color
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

/** Debljina kruga. */
private val RingWidth = 1.5.dp

/** Debljina repa uz točku. */
private val TailWidth = 7.dp

/** Duljina repa (u stupnjevima) na kojoj se stanjuje do debljine kruga. */
private const val TAIL_DEG = 100f

/**
 * Prsten napretka oko sadržaja, od vrha u smjeru kazaljke na satu. Crni krug; dok mjerenje traje,
 * po njemu putuje crna točka sa zadebljanim repom koji se prema natrag stanjuje do debljine kruga.
 *
 * @param progress 0..1; točka i rep crtaju se samo dok mjerenje traje (0 < progress < 1).
 */
@Composable
fun PulseRing(progress: Float, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.size(296.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = 140.dp.toPx()
            drawCircle(Color.Black, radius, style = Stroke(RingWidth.toPx()))
            if (progress <= 0f || progress >= 1f) return@Canvas

            val head = 360f * progress - 90f            // kut točke, 0° = desno, -90° = vrh
            val tail = minOf(TAIL_DEG, 360f * progress) // rep ne ide preko početka mjerenja
            val base = RingWidth.toPx()
            val thick = TailWidth.toPx()
            val steps = 48

            // Rep kao ispunjeni lik: vanjski rub od točke prema natrag, unutarnji natrag prema točki.
            fun width(f: Float) = base + (thick - base) * f // linearno: f = 1 uz točku, 0 na kraju repa
            fun point(deg: Float, r: Float): Offset {
                val a = deg * PI.toFloat() / 180f
                return Offset(center.x + r * cos(a), center.y + r * sin(a))
            }
            val path = Path()
            for (i in 0..steps) {
                val f = 1f - i.toFloat() / steps
                val p = point(head - tail * (1f - f), radius + width(f) / 2)
                if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
            }
            for (i in steps downTo 0) {
                val f = 1f - i.toFloat() / steps
                val p = point(head - tail * (1f - f), radius - width(f) / 2)
                path.lineTo(p.x, p.y)
            }
            path.close()
            drawPath(path, Color.Black)
            drawCircle(Color.Black, 7.dp.toPx(), point(head, radius))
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
