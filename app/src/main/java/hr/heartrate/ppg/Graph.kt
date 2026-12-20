package hr.heartrate.ppg

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke

/** Prikazni prozor grafa. */
const val WINDOW_NS = 8_000_000_000L

/** Graf signala zadnjih [WINDOW_NS] do [tEnd]; [markers] se crtaju kao crtice pri vrhu. */
@Composable
fun SignalGraph(
    snap: SignalBuffer.Snapshot,
    tEnd: Long,
    markers: SignalBuffer.Snapshot?,
    lineColor: Color,
    modifier: Modifier,
) {
    val gridColor = Color(0x33FFFFFF)
    val markerColor = Color(0x99FFFFFF)
    Canvas(modifier) {
        // okvir i mreža (1 s po vertikalnoj liniji)
        drawRect(gridColor, style = Stroke(1f))
        for (s in 1 until (WINDOW_NS / 1_000_000_000).toInt()) {
            val x = size.width * s * 1e9f / WINDOW_NS
            drawLine(gridColor, Offset(x, 0f), Offset(x, size.height))
        }
        val tStart = tEnd - WINDOW_NS
        fun xOf(t: Long) = size.width * ((t - tStart).toFloat() / WINDOW_NS)

        if (markers != null) {
            for (k in 0 until markers.size) {
                val t = markers.t[k]
                if (t < tStart) continue
                val x = xOf(t)
                drawLine(markerColor, Offset(x, 0f), Offset(x, size.height * 0.12f), strokeWidth = 4f)
            }
        }
        if (snap.size < 2) return@Canvas

        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (k in 0 until snap.size) {
            if (snap.t[k] < tStart) continue
            val v = snap.v[k]
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        if (lo > hi) return@Canvas
        val span = (hi - lo).coerceAtLeast(0.2f)
        val mid = (hi + lo) / 2f
        lo = mid - span * 0.55f
        hi = mid + span * 0.55f

        val path = Path()
        var started = false
        for (k in 0 until snap.size) {
            if (snap.t[k] < tStart) continue
            val x = xOf(snap.t[k])
            val y = size.height * (1f - (snap.v[k] - lo) / (hi - lo))
            if (!started) {
                path.moveTo(x, y); started = true
            } else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(width = 3f))
    }
}
