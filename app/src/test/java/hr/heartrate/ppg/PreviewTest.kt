package hr.heartrate.ppg

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewTest {
    private val w = 320
    private val h = 240

    /** Siva slika sa svijetlom gornjom lijevom četvrtinom; stride veći od širine, kao na uređajima. */
    private fun cornerImage(rotation: Int): PreviewFrame {
        val stride = 384
        val y = ByteBuffer.allocate(stride * h)
        for (r in 0 until h) for (c in 0 until w) {
            y.put(r * stride + c, (if (r < h / 2 && c < w / 2) 200 else 20).toByte())
        }
        return yuvPreview(w, h, YuvPlane(y, stride, 1), chroma(128), chroma(128), rotation)
    }

    /** Kroma s pixelStride 2 (semi-planar). */
    private fun chroma(value: Int): YuvPlane {
        val stride = 384
        return YuvPlane(ByteBuffer.wrap(ByteArray(stride * h / 2) { value.toByte() }), stride, 2)
    }

    private fun PreviewFrame.red(x: Int, y: Int) = (argb[y * width + x] shr 16) and 0xFF

    @Test
    fun rotationMovesBrightCornerClockwise() {
        for ((rotation, right, bottom) in listOf(
            Triple(0, false, false),
            Triple(90, true, false),
            Triple(180, true, true),
            Triple(270, false, true),
        )) {
            val p = cornerImage(rotation)
            val portrait = rotation == 90 || rotation == 270
            assertEquals(if (portrait) 18 else 24, p.width)
            assertEquals(if (portrait) 24 else 18, p.height)
            for (atRight in listOf(false, true)) for (atBottom in listOf(false, true)) {
                val x = if (atRight) p.width - 1 else 0
                val y = if (atBottom) p.height - 1 else 0
                val expected = if (atRight == right && atBottom == bottom) 200 else 20
                assertEquals("rotacija $rotation, kut ($x,$y)", expected, p.red(x, y))
            }
        }
    }

    @Test
    fun fingerLikeFrameIsUniformlyRed() {
        val y = YuvPlane(ByteBuffer.wrap(ByteArray(w * h) { 70 }), w, 1)
        val p = yuvPreview(w, h, y, chroma(100), chroma(220), 90)
        assertEquals(1, p.argb.toSet().size)
        val c = p.argb[0]
        assertEquals(0xFF, c ushr 24)
        assertTrue(((c shr 16) and 0xFF) > 3 * ((c shr 8) and 0xFF))
        assertTrue(((c shr 16) and 0xFF) > 3 * (c and 0xFF))
    }
}
