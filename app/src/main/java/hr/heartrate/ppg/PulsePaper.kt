package hr.heartrate.ppg

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.dp

/** Najviše signala koje papir može trebati (i na širokim zaslonima). */
const val PAPER_WINDOW_NS = 20_000_000_000L

/** Boja teksta čitljiva na papiru. */
val PaperInk = Color(0xFF212121)

/** Brzina papira; 12,5 mm/s je standardna sporija brzina EKG trake. */
private const val PAPER_MM_PER_S = 12.5f
private const val DP_PER_MM = 160f / 25.4f

private val PaperColor = Color(0xFFFFF5F2)
private val MinorGrid = Color(0x40E57373)
private val MajorGrid = Color(0x99E57373)

/**
 * Milimetarski papir sa stvarnim filtriranim PPG signalom (nije EKG). Najnoviji uzorak je uz desni
 * rub; krivulja je u donjoj polovici, da gornja ostane slobodna za broj otkucaja.
 *
 * @param measuringSinceNs početak mjerenja: visina krivulje se određuje iz signala nakon njega,
 *   da je prijelazna pojava filtra ne spljošti; -1 ako mjerenje ne traje.
 */
@Composable
fun PulsePaper(
    signal: SignalBuffer.Snapshot,
    beats: SignalBuffer.Snapshot,
    measuringSinceNs: Long,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier) {
        drawRect(PaperColor)
        val mm = DP_PER_MM.dp.toPx()
        drawGrid(mm)
        if (signal.size < 2) return@Canvas

        val tEnd = signal.t[signal.size - 1]
        val pxPerNs = mm * PAPER_MM_PER_S / 1e9f
        val tStart = tEnd - (size.width / pxPerNs).toLong()
        fun xOf(t: Long) = size.width - (tEnd - t) * pxPerNs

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
        val centerY = size.height * 0.74f
        val traceHeight = size.height * 0.36f

        val path = Path()
        var started = false
        for (k in 0 until signal.size) {
            if (signal.t[k] < tStart) continue
            val x = xOf(signal.t[k])
            val y = centerY - (signal.v[k] - mid) / span * traceHeight
            if (started) path.lineTo(x, y) else path.moveTo(x, y)
            started = true
        }
        clipRect(top = size.height * 0.5f) {
            drawPath(path, PaperInk, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))
            // prepoznati otkucaji: crtice uz donji rub
            for (k in 0 until beats.size) {
                if (beats.t[k] < tStart) continue
                val x = xOf(beats.t[k])
                drawLine(PaperInk, Offset(x, size.height - 1.5f * mm), Offset(x, size.height), 2.dp.toPx())
            }
        }
    }
}

/** Sitna mreža svakih 1 mm, krupna svakih 5 mm. */
private fun DrawScope.drawGrid(mm: Float) {
    fun color(i: Int) = if (i % 5 == 0) MajorGrid else MinorGrid
    fun stroke(i: Int) = (if (i % 5 == 0) 1.dp else 0.5.dp).toPx()
    for (i in 0..(size.width / mm).toInt()) {
        drawLine(color(i), Offset(i * mm, 0f), Offset(i * mm, size.height), stroke(i))
    }
    for (i in 0..(size.height / mm).toInt()) {
        drawLine(color(i), Offset(0f, i * mm), Offset(size.width, i * mm), stroke(i))
    }
}
