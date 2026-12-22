package hr.heartrate.ppg

import java.nio.ByteBuffer
import kotlin.math.roundToInt

/** Sićušna slika onoga što kamera vidi; [argb] je po redovima, već zarotirana uspravno. */
class PreviewFrame(val width: Int, val height: Int, val argb: IntArray)

/** Jedna ravnina YUV_420_888 slike. */
class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

/**
 * Smanjuje cijelu YUV sliku na [cols] stupaca (redovi prema omjeru slike). Svaka ćelija je prosjek
 * svojih piksela, pa je rezultat pri povećanju mutan i bez dodatnog zamućivanja.
 *
 * @param rotationDeg rotacija u smjeru kazaljke na satu (SENSOR_ORIENTATION): 0, 90, 180 ili 270.
 */
fun yuvPreview(
    width: Int,
    height: Int,
    y: YuvPlane,
    u: YuvPlane,
    v: YuvPlane,
    rotationDeg: Int,
    cols: Int = 24,
): PreviewFrame {
    val cw = width / 2 // kroma koordinate; uzima se jedan Y po kroma-uzorku
    val ch = height / 2
    val rows = (cols * height.toFloat() / width).roundToInt().coerceAtLeast(1)
    val swap = rotationDeg == 90 || rotationDeg == 270
    val outW = if (swap) rows else cols
    val outH = if (swap) cols else rows
    val out = IntArray(outW * outH)

    for (row in 0 until rows) {
        val y0 = row * ch / rows
        val y1 = (row + 1) * ch / rows
        for (col in 0 until cols) {
            val x0 = col * cw / cols
            val x1 = (col + 1) * cw / cols
            var sy = 0
            var su = 0
            var sv = 0
            var n = 0
            for (cy in y0 until y1) {
                for (cx in x0 until x1) {
                    sy += y.buffer.get(cy * 2 * y.rowStride + cx * 2 * y.pixelStride).toInt() and 0xFF
                    su += u.buffer.get(cy * u.rowStride + cx * u.pixelStride).toInt() and 0xFF
                    sv += v.buffer.get(cy * v.rowStride + cx * v.pixelStride).toInt() and 0xFF
                    n++
                }
            }
            val color = if (n == 0) 0xFF000000.toInt()
            else yuvToArgb(sy.toFloat() / n, su.toFloat() / n - 128f, sv.toFloat() / n - 128f)
            val index = when (rotationDeg) {
                90 -> col * outW + (rows - 1 - row)
                180 -> (rows - 1 - row) * outW + (cols - 1 - col)
                270 -> (cols - 1 - col) * outW + row
                else -> row * outW + col
            }
            out[index] = color
        }
    }
    return PreviewFrame(outW, outH, out)
}

/** BT.601 full range, isto kao [PpgCamera.centerRgbMean]; u i v su već umanjeni za 128. */
private fun yuvToArgb(y: Float, u: Float, v: Float): Int {
    val r = (y + 1.402f * v).roundToInt().coerceIn(0, 255)
    val g = (y - 0.344f * u - 0.714f * v).roundToInt().coerceIn(0, 255)
    val b = (y + 1.772f * u).roundToInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
}
