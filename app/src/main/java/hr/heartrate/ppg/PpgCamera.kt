package hr.heartrate.ppg

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import android.util.Range
import android.util.Size

/** Informacije o odabranoj konfiguraciji kamere, za prikaz u UI-ju. */
data class CameraInfo(
    val cameraId: String,
    val size: Size,
    val fpsRange: Range<Int>,
    val timestampSource: String,
)

/** Prosjeci R, G, B (0..255) u središnjem dijelu slike. */
data class Rgb(val r: Float, val g: Float, val b: Float)

/**
 * Camera2 izvor PPG signala: stražnja kamera, torch uključen, ~30 fps, YUV_420_888 ImageReader.
 * Za svaki frame računa prosjek crvenog kanala u središnjem dijelu slike i javlja ga
 * zajedno sa senzorskim timestampom (Image.getTimestamp(), ns). Svaki [PREVIEW_EVERY]. frame
 * daje i sićušnu sličicu za pregled ([onPreview]), bez dodatnog streama kamere.
 *
 * Sav rad s kamerom i obrada frameova odvija se na zasebnoj pozadinskoj niti.
 */
class PpgCamera(
    context: Context,
    private val onSample: (timestampNs: Long, rgb: Rgb) -> Unit,
    private val onPreview: (PreviewFrame) -> Unit,
    private val onInfo: (CameraInfo) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager

    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null

    @Volatile
    private var running = false

    private var builder: CaptureRequest.Builder? = null
    private var aeLockAvailable = false
    private var awbLockAvailable = false

    /** AE je konvergirao (ili uređaj ne javlja stanje). Piše nit kamere. */
    @Volatile
    var aeConverged = false
        private set

    @Volatile
    var exposureLocked = false
        private set

    @Volatile
    var iso = 0
        private set

    @Volatile
    var exposureTimeNs = 0L
        private set

    private val captureCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(
            s: CameraCaptureSession,
            request: CaptureRequest,
            result: TotalCaptureResult,
        ) {
            val ae = result.get(CaptureResult.CONTROL_AE_STATE)
            aeConverged = ae == null ||
                ae == CameraMetadata.CONTROL_AE_STATE_CONVERGED ||
                ae == CameraMetadata.CONTROL_AE_STATE_LOCKED ||
                ae == CameraMetadata.CONTROL_AE_STATE_FLASH_REQUIRED
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { iso = it }
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { exposureTimeNs = it }
        }
    }

    /** Raste pri svakom start()/stop(); zakašnjeli callbackovi starijeg pokretanja se ignoriraju. */
    @Volatile
    private var generation = 0

    @SuppressLint("MissingPermission") // dozvolu provjerava pozivatelj
    fun start() {
        if (running) return
        running = true
        val gen = ++generation

        val h = handler ?: run {
            val t = HandlerThread("PpgCamera").also { it.start() }
            thread = t
            Handler(t.looper).also { handler = it }
        }

        h.post {
            if (gen != generation) return@post // u međuvremenu je pozvan stop()
            try {
                val cameraId = pickCamera() ?: run {
                    onError("Nema stražnje kamere s bljeskalicom.")
                    return@post
                }
                val chars = cameraManager.getCameraCharacteristics(cameraId)
                val size = pickSize(chars)
                val fps = pickFpsRange(chars)
                val tsSource = when (chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)) {
                    CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME -> "REALTIME"
                    else -> "UNKNOWN"
                }
                onInfo(CameraInfo(cameraId, size, fps, tsSource))
                logLenses(cameraId, chars)
                val rotation = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
                var frameNo = 0

                val r = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 4)
                r.setOnImageAvailableListener({ rd ->
                    val img = try {
                        rd.acquireNextImage()
                    } catch (e: IllegalStateException) {
                        null
                    } ?: return@setOnImageAvailableListener
                    try {
                        onSample(img.timestamp, centerRgbMean(img))
                        if (gen == generation && frameNo++ % PREVIEW_EVERY == 0) {
                            onPreview(preview(img, rotation))
                        }
                    } finally {
                        img.close()
                    }
                }, h)
                reader = r

                cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (gen != generation) {
                            camera.close(); return
                        }
                        device = camera
                        createSession(camera, r, chars, fps, gen)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (gen != generation) return
                        device = null
                        onError("Kamera je odspojena.")
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (gen != generation) return
                        device = null
                        onError("Greška kamere ($error).")
                    }
                }, h)
            } catch (e: CameraAccessException) {
                onError("Kamera nedostupna: ${e.message}")
            } catch (e: SecurityException) {
                onError("Nema dozvole za kameru.")
            }
        }
    }

    /** Zatvara kameru; nit ostaje živa da kasni callbackovi (npr. onOpened) mogu počistiti. */
    fun stop() {
        if (!running) return
        running = false
        generation++
        handler?.post {
            try {
                session?.close()
            } catch (_: Exception) {
            }
            session = null
            builder = null
            exposureLocked = false
            aeConverged = false
            device?.close()
            device = null
            reader?.close()
            reader = null
        }
    }

    /**
     * Zaključava/otključava AE i AWB (ako uređaj to podržava), da automatika ne mijenja
     * razinu signala tijekom mjerenja. Sigurno za poziv s bilo koje niti.
     */
    fun setExposureLock(lock: Boolean) {
        val h = handler ?: return
        if (Looper.myLooper() != h.looper) {
            h.post { setExposureLock(lock) }
            return
        }
        val b = builder ?: return
        val s = session ?: return
        if (aeLockAvailable) b.set(CaptureRequest.CONTROL_AE_LOCK, lock)
        if (awbLockAvailable) b.set(CaptureRequest.CONTROL_AWB_LOCK, lock)
        try {
            s.setRepeatingRequest(b.build(), captureCallback, h)
            exposureLocked = lock && aeLockAvailable
            Log.d(TAG, "AE/AWB lock=$lock (AE lock podržan=$aeLockAvailable, AWB=$awbLockAvailable)")
        } catch (e: CameraAccessException) {
            Log.w(TAG, "setExposureLock nije uspio", e)
        } catch (e: IllegalStateException) {
            Log.w(TAG, "setExposureLock: sesija zatvorena", e)
        }
    }

    /** Konačno gašenje: stop() + gašenje pozadinske niti. */
    fun release() {
        stop()
        thread?.quitSafely()
        thread = null
        handler = null
    }

    @Suppress("DEPRECATION") // createCaptureSession(List<Surface>, ...) radi na svim API 26+
    private fun createSession(
        camera: CameraDevice,
        r: ImageReader,
        chars: CameraCharacteristics,
        fps: Range<Int>,
        gen: Int,
    ) {
        camera.createCaptureSession(listOf(r.surface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(s: CameraCaptureSession) {
                if (gen != generation) {
                    s.close(); return
                }
                session = s
                aeLockAvailable = chars.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true
                awbLockAvailable = chars.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true
                val b = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                    addTarget(r.surface)
                    set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
                    // Torch radi samo uz AE_MODE_ON (ne uz *_AUTO_FLASH).
                    set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON)
                    set(CaptureRequest.FLASH_MODE, CameraMetadata.FLASH_MODE_TORCH)
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
                    // Prst je na leći - fokus je nebitan, a lov fokusa mijenja svjetlinu.
                    val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
                    if (afModes?.contains(CameraMetadata.CONTROL_AF_MODE_OFF) == true) {
                        set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    }
                    if (aeLockAvailable) set(CaptureRequest.CONTROL_AE_LOCK, false)
                    if (awbLockAvailable) set(CaptureRequest.CONTROL_AWB_LOCK, false)
                }
                builder = b
                exposureLocked = false
                try {
                    s.setRepeatingRequest(b.build(), captureCallback, handler)
                } catch (e: CameraAccessException) {
                    onError("Ne mogu pokrenuti snimanje: ${e.message}")
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Sesija zatvorena prije starta", e)
                }
            }

            override fun onConfigureFailed(s: CameraCaptureSession) {
                if (gen == generation) onError("Konfiguracija kamere nije uspjela.")
            }
        }, handler)
    }

    private fun pickCamera(): String? {
        val ids = cameraManager.cameraIdList
        return ids.firstOrNull { id ->
            val c = cameraManager.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK &&
                c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }

    /** Dijagnostika (logcat): je li odabrana kamera logička i koje fizičke leće koristi. */
    private fun logLenses(cameraId: String, chars: CameraCharacteristics) {
        fun focal(c: CameraCharacteristics) =
            c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString()
        val physical = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            chars.physicalCameraIds.joinToString { id ->
                "$id (f=${runCatching { focal(cameraManager.getCameraCharacteristics(id)) }.getOrNull()} mm)"
            }
        } else ""
        Log.d(TAG, "kamera $cameraId f=${focal(chars)} mm, fizičke: [$physical]")
    }

    /** Najmanja YUV rezolucija koja je barem 320x240 – dovoljno za prosjek, malo posla po frameu. */
    private fun pickSize(chars: CameraCharacteristics): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val sizes = map.getOutputSizes(ImageFormat.YUV_420_888)
        return sizes.filter { it.width >= 320 && it.height >= 240 }
            .minByOrNull { it.width * it.height }
            ?: sizes.maxBy { it.width * it.height }
    }

    /** Preferira fiksnih [30,30]; inače raspon s gornjom granicom 30 i što višom donjom. */
    private fun pickFpsRange(chars: CameraCharacteristics): Range<Int> {
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?: return Range(30, 30)
        ranges.firstOrNull { it.lower == 30 && it.upper == 30 }?.let { return it }
        ranges.filter { it.upper == 30 }.maxByOrNull { it.lower }?.let { return it }
        return ranges.minBy { kotlin.math.abs(it.upper - 30) * 100 - it.lower }
    }

    companion object {
        private const val TAG = "PpgCamera"

        /** Pregled pri 30 fps osvježavamo ~10 puta u sekundi. */
        private const val PREVIEW_EVERY = 3

        private fun preview(img: Image, rotation: Int): PreviewFrame {
            val (y, u, v) = img.planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }
            return yuvPreview(img.width, img.height, y, u, v, rotation)
        }

        /**
         * Prosjeci R, G, B u središnjih 50% x 50% slike, iz YUV-a (BT.601 full range,
         * kao JFIF YUV kod Camera2):
         *   R = Y + 1.402 (V-128),  G = Y - 0.344 (U-128) - 0.714 (V-128),  B = Y + 1.772 (U-128).
         * Po jedan piksel po kroma-uzorku (2x2 blok), uz poštivanje rowStride/pixelStride.
         */
        fun centerRgbMean(img: Image): Rgb {
            val w = img.width
            val h = img.height
            val yPlane = img.planes[0]
            val uPlane = img.planes[1]
            val vPlane = img.planes[2]
            val yBuf = yPlane.buffer
            val uBuf = uPlane.buffer
            val vBuf = vPlane.buffer
            val yRow = yPlane.rowStride
            val yPix = yPlane.pixelStride
            val uRow = uPlane.rowStride
            val uPix = uPlane.pixelStride
            val vRow = vPlane.rowStride
            val vPix = vPlane.pixelStride

            val cx0 = w / 8   // kroma koordinate: puna slika je w/2 x h/2
            val cx1 = 3 * w / 8
            val cy0 = h / 8
            val cy1 = 3 * h / 8

            var sr = 0L
            var sg = 0L
            var sb = 0L
            var n = 0
            for (cy in cy0 until cy1) {
                val yRowOff = (cy * 2) * yRow
                val uRowOff = cy * uRow
                val vRowOff = cy * vRow
                for (cx in cx0 until cx1) {
                    val y = yBuf.get(yRowOff + cx * 2 * yPix).toInt() and 0xFF
                    val u = (uBuf.get(uRowOff + cx * uPix).toInt() and 0xFF) - 128
                    val v = (vBuf.get(vRowOff + cx * vPix).toInt() and 0xFF) - 128
                    // koeficijenti * 1024
                    sr += clamp255(y + ((1436 * v) shr 10))
                    sg += clamp255(y - ((352 * u + 731 * v) shr 10))
                    sb += clamp255(y + ((1815 * u) shr 10))
                    n++
                }
            }
            if (n == 0) return Rgb(0f, 0f, 0f)
            return Rgb(sr.toFloat() / n, sg.toFloat() / n, sb.toFloat() / n)
        }

        private fun clamp255(x: Int) = if (x < 0) 0 else if (x > 255) 255 else x
    }
}
