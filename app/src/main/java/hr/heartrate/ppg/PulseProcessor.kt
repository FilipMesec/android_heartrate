package hr.heartrate.ppg

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

enum class Phase {
    /** Prst nije na kameri. */
    NO_FINGER,

    /** Prst otkriven, AE se namješta; čeka se zaključavanje ekspozicije. */
    SETTLING,

    /** Ekspozicija zaključana, filtar se smiruje; otkucaji se još ne broje. */
    STABILIZING,

    /** Mjerenje u tijeku. */
    MEASURING,
}

enum class Quality { NONE, POOR, FAIR, GOOD }

data class PulseState(
    val phase: Phase = Phase.NO_FINGER,
    /** Otkucaji u minuti; NaN dok nema dovoljno pouzdanih otkucaja. */
    val bpm: Float = Float.NaN,
    val quality: Quality = Quality.NONE,
    /** Broj valjanih intervala među otkucajima u zadnjih [PulseProcessor.STATS_WINDOW_NS]. */
    val ibiCount: Int = 0,
    /** Udio intervala unutar ±20 % medijana (0..1). */
    val consistency: Float = 0f,
    val saturated: Boolean = false,
    val rgb: Rgb = Rgb(0f, 0f, 0f),
    /** Timestamp senzora (ns) od kad traje neprekinuta faza MEASURING; -1 ako ne traje. */
    val measuringSinceNs: Long = -1L,
    /** Timestamp senzora (ns) zadnjeg obrađenog framea. */
    val timestampNs: Long = 0L,
)

/** Sažetak otkucaja u nekom vremenskom rasponu. */
data class Summary(
    val bpm: Float,
    val quality: Quality,
    val ibiCount: Int,
    val consistency: Float,
)

/**
 * Obrada PPG signala iz prosjeka crvenog kanala. Čisti Kotlin (bez Android ovisnosti),
 * da se može testirati na JVM-u.
 *
 *  1. Detekcija prsta po boji (prst osvijetljen torchom je izrazito crven).
 *  2. Kad je prst miran ~1 s i AE konvergira -> zaključaj AE/AWB ([onExposureLock]).
 *  3. Band-pass 0.7–3.5 Hz (2. red HP + 2. red LP), izveden iz kontinuiranih
 *     filtara 1. reda s točnim dt iz timestampova (pa nejednoliki razmaci frameova ne smetaju).
 *     Signal se invertira: više krvi -> manje crvenog svjetla, pa je sistola prema gore.
 *  4. Otkucaj = vrh "slope sum" funkcije (zbroj pozitivnih porasta signala u zadnjih
 *     [SSF_WINDOW_NS], Zong i sur. 2003) – ističe uzlazni brid pulsa, a prigušuje šum.
 *     Adaptivni prag, refraktorni period i parabolična interpolacija vremena vrha.
 *  5. BPM = 60 / medijan intervala u zadnjih 10 s; kvaliteta iz konzistentnosti intervala.
 *
 * process() i reset() su sinkronizirani (process zove nit kamere, reset UI nit).
 */
class PulseProcessor(private val onExposureLock: (Boolean) -> Unit) {

    val raw = SignalBuffer()
    val filtered = SignalBuffer()

    /** Otkucaji: timestamp (ns) i visina vrha slope-sum funkcije. */
    val beats = SignalBuffer(256)

    @Volatile
    var state = PulseState()
        private set

    // --- prst i ekspozicija
    private var fingerSince = -1L
    private var nonFingerFrames = 0
    private var locked = false
    private var lockedAt = 0L
    private var measuringStart = -1L

    // --- filtar
    private val bandPass = BandPass(LOW_HZ, HIGH_HZ)
    private var prevT = -1L
    private var prevY = 0.0

    // --- slope sum: pozitivni porasti signala u kliznom prozoru
    private val incT = LongArray(64)
    private val incV = DoubleArray(64)
    private var incHead = 0
    private var incCount = 0
    private var ssf = 0.0

    // --- detekcija otkucaja (zadnja tri uzorka slope-sum funkcije)
    private val dV = DoubleArray(3)
    private val dT = DoubleArray(3)
    private var dCount = 0
    private var envelope = 0.0
    private var candT = -1.0
    private var candV = 0.0
    private var lastBeat = -1L
    private var medianIbiS = 0.0
    private val recentIbis = ArrayDeque<Double>()

    @Synchronized
    fun reset() {
        if (locked) onExposureLock(false)
        locked = false
        fingerSince = -1L
        nonFingerFrames = 0
        raw.clear()
        resetSignal()
        state = PulseState()
    }

    @Synchronized
    fun process(tNs: Long, rgb: Rgb, aeConverged: Boolean) {
        raw.add(tNs, rgb.r)
        val saturated = rgb.r >= 250f || rgb.r <= 15f

        // 1) prst
        if (isFinger(rgb)) {
            nonFingerFrames = 0
            if (fingerSince < 0) fingerSince = tNs
        } else if (fingerSince >= 0 && ++nonFingerFrames >= LOST_FRAMES) {
            if (locked) onExposureLock(false)
            locked = false
            fingerSince = -1L
            resetSignal()
        }
        if (fingerSince < 0) {
            state = PulseState(phase = Phase.NO_FINGER, saturated = saturated, rgb = rgb, timestampNs = tNs)
            return
        }

        // 2) zaključavanje ekspozicije
        if (!locked) {
            val held = tNs - fingerSince
            if (held >= LOCK_MIN_NS && (aeConverged || held >= LOCK_MAX_NS)) {
                onExposureLock(true)
                locked = true
                lockedAt = tNs
                resetSignal()
            } else {
                state = PulseState(phase = Phase.SETTLING, saturated = saturated, rgb = rgb, timestampNs = tNs)
                return
            }
        }

        // 3) filtar
        if (prevT >= 0 && (tNs - prevT > MAX_GAP_NS || tNs <= prevT)) {
            resetSignal() // rupa u frameovima: ponovo stabiliziraj
            lockedAt = tNs
        }
        val measuring = tNs - lockedAt >= STABILIZE_NS
        if (measuring && measuringStart < 0) measuringStart = tNs
        if (prevT < 0) {
            bandPass.step(rgb.r.toDouble(), 0.0)
            prevT = tNs
            prevY = 0.0
            filtered.add(tNs, 0f)
        } else {
            val dt = (tNs - prevT) / 1e9
            val y = -bandPass.step(rgb.r.toDouble(), dt)
            filtered.add(tNs, y.toFloat())

            // 4) otkucaji
            detect(tNs, prevT, y, prevY, dt, measuring)
            prevT = tNs
            prevY = y
        }

        // 5) statistika
        state = stats(tNs, measuring, saturated, rgb)
    }

    private fun isFinger(c: Rgb): Boolean =
        c.r >= FINGER_MIN_R && c.r >= FINGER_RATIO * c.g && c.r >= FINGER_RATIO * c.b

    private fun resetSignal() {
        bandPass.reset()
        prevT = -1L
        prevY = 0.0
        dCount = 0
        incHead = 0
        incCount = 0
        ssf = 0.0
        envelope = 0.0
        candT = -1.0
        lastBeat = -1L
        medianIbiS = 0.0
        measuringStart = -1L
        recentIbis.clear()
        filtered.clear()
        beats.clear()
    }

    private fun detect(t: Long, tPrev: Long, y: Double, yPrev: Double, dt: Double, measuring: Boolean) {
        // slope sum u prozoru [t - SSF_WINDOW_NS, t]
        val inc = max(0.0, y - yPrev)
        incT[incHead] = t
        incV[incHead] = inc
        incHead = (incHead + 1) % incT.size
        if (incCount < incT.size) incCount++
        ssf += inc
        while (incCount > 0) {
            val oldest = (incHead - incCount + incT.size) % incT.size
            if (t - incT[oldest] < SSF_WINDOW_NS) break
            ssf -= incV[oldest]
            incCount--
        }
        if (ssf < 0) ssf = 0.0
        val d = ssf
        val tm = t.toDouble()

        // Refraktorni prozor: pola medijana intervala (min. MIN_REFRACTORY_S).
        // Kandidat se potvrđuje tek kad prođe cijeli prozor bez većeg vrha, tako da
        // vrh šuma neposredno prije pravog otkucaja ne može "zauzeti" njegovo mjesto.
        val window = max(MIN_REFRACTORY_S, 0.5 * medianIbiS) * 1e9
        if (candT >= 0 && (t - candT) >= window) {
            acceptBeat(candT, candV)
            candT = -1.0
        }

        dV[0] = dV[1]; dV[1] = dV[2]; dV[2] = d
        dT[0] = dT[1]; dT[1] = dT[2]; dT[2] = tm
        if (dCount < 3) dCount++

        // Ovojnica se počinje pratiti ENVELOPE_WARMUP_NS nakon zaključavanja: najveća
        // prijelazna pojava filtra/AE-a bi je napuhala (prag previsok nekoliko sekundi),
        // a start od nule na početku mjerenja bi propustio rane vrhove šuma.
        if (t - lockedAt < ENVELOPE_WARMUP_NS) {
            envelope = 0.0
            return
        }
        envelope = max(d, envelope * exp(-dt / ENVELOPE_TAU_S))
        if (!measuring || dCount < 3) return
        val d0 = dV[0]
        val d1 = dV[1]
        val d2 = dV[2]
        if (!(d1 > 0 && d1 > d0 && d1 >= d2)) return

        // Prag prati ovojnicu vrhova (brz uspon, spor pad). Ne ovisi o prihvaćenim
        // otkucajima, pa prihvaćeni šum ne može spustiti prag sam sebi.
        if (d1 < THRESHOLD * envelope) return

        // parabolična interpolacija vremena vrha
        val denom = d0 - 2 * d1 + d2
        var off = if (denom != 0.0) 0.5 * (d0 - d2) / denom else 0.0
        off = off.coerceIn(-0.5, 0.5)
        val step = (dT[2] - dT[0]) / 2
        val tPeak = dT[1] + off * step

        if (lastBeat >= 0 && tPeak - lastBeat < window) return

        if (candT >= 0) { // nepotvrđeni kandidat je unutar prozora: ostaje veći
            if (d1 > candV) {
                candT = tPeak; candV = d1
            }
            return
        }
        candT = tPeak
        candV = d1
    }

    private fun acceptBeat(t: Double, v: Double) {
        val tl = t.toLong()
        if (lastBeat >= 0) {
            val ibi = (tl - lastBeat) / 1e9
            if (ibi in MIN_IBI_S..MAX_IBI_S) {
                recentIbis.addLast(ibi)
                while (recentIbis.size > 7) recentIbis.removeFirst()
                medianIbiS = median(recentIbis)
            }
        }
        beats.add(tl, v.toFloat())
        lastBeat = tl
    }

    private fun stats(now: Long, measuring: Boolean, saturated: Boolean, rgb: Rgb): PulseState {
        if (!measuring) {
            return PulseState(Phase.STABILIZING, saturated = saturated, rgb = rgb, timestampNs = now)
        }
        val snap = beats.snapshot(STATS_WINDOW_NS)
        val sum = summarizeBeats(snap.t)
        val stale = lastBeat < 0 || now - lastBeat > STALE_NS
        val quality = when {
            stale -> if (snap.size > 0) Quality.POOR else Quality.NONE
            sum.quality == Quality.GOOD && saturated -> Quality.FAIR
            else -> sum.quality
        }
        return PulseState(
            phase = Phase.MEASURING,
            bpm = if (quality >= Quality.FAIR) sum.bpm else Float.NaN,
            quality = quality,
            ibiCount = sum.ibiCount,
            consistency = sum.consistency,
            saturated = saturated,
            rgb = rgb,
            measuringSinceNs = measuringStart,
            timestampNs = now,
        )
    }

    /** Sažetak otkucaja s timestampom u [fromNs, toNs] (npr. za mjerenje zadanog trajanja). */
    @Synchronized
    fun summarize(fromNs: Long, toNs: Long): Summary {
        val snap = beats.snapshot(Long.MAX_VALUE / 2)
        val ts = snap.t.filter { it in fromNs..toNs }.toLongArray()
        return summarizeBeats(ts)
    }

    /** Band-pass iz kaskade filtara 1. reda, diskretiziranih s točnim dt. */
    private class BandPass(lowHz: Double, highHz: Double) {
        private val tauHp = 1.0 / (2 * Math.PI * lowHz)
        private val tauLp = 1.0 / (2 * Math.PI * highHz)
        private var init = false
        private var hpA = 0.0
        private var hpB = 0.0
        private var lp1 = 0.0
        private var lp2 = 0.0

        fun reset() {
            init = false
        }

        fun step(x: Double, dt: Double): Double {
            if (!init) {
                hpA = x; hpB = 0.0; lp1 = 0.0; lp2 = 0.0
                init = true
                return 0.0
            }
            val ah = 1 - exp(-dt / tauHp)
            val al = 1 - exp(-dt / tauLp)
            hpA += ah * (x - hpA)
            val h1 = x - hpA
            hpB += ah * (h1 - hpB)
            val h2 = h1 - hpB
            lp1 += al * (h2 - lp1)
            lp2 += al * (lp1 - lp2)
            return lp2
        }
    }

    companion object {
        const val LOW_HZ = 0.7      // 42 otk/min
        const val HIGH_HZ = 3.5     // 210 otk/min
        const val STATS_WINDOW_NS = 10_000_000_000L

        private const val FINGER_MIN_R = 60f
        private const val FINGER_RATIO = 3.0f
        private const val LOST_FRAMES = 6

        private const val LOCK_MIN_NS = 1_000_000_000L
        private const val LOCK_MAX_NS = 3_000_000_000L
        private const val STABILIZE_NS = 2_000_000_000L
        private const val MAX_GAP_NS = 250_000_000L

        private const val SSF_WINDOW_NS = 150_000_000L
        private const val THRESHOLD = 0.5
        private const val ENVELOPE_TAU_S = 4.0
        private const val ENVELOPE_WARMUP_NS = 1_000_000_000L
        private const val MIN_REFRACTORY_S = 0.28
        private const val STALE_NS = 3_000_000_000L
        private const val MIN_IBI_S = 0.28  // 214 otk/min
        private const val MAX_IBI_S = 1.5   // 40 otk/min

        /**
         * BPM = 60 / medijan valjanih intervala; kvaliteta iz udjela intervala unutar
         * ±20 % medijana. bpm je NaN ako je kvaliteta ispod FAIR.
         */
        fun summarizeBeats(beatTimesNs: LongArray): Summary {
            val ibis = ArrayList<Double>(beatTimesNs.size)
            for (i in 1 until beatTimesNs.size) ibis.add((beatTimesNs[i] - beatTimesNs[i - 1]) / 1e9)
            val valid = ibis.filter { it in MIN_IBI_S..MAX_IBI_S }
            if (valid.size < 3) return Summary(Float.NaN, Quality.NONE, valid.size, 0f)
            val med = median(valid)
            val within = ibis.count { abs(it - med) <= 0.2 * med }.toFloat() / ibis.size
            val quality = when {
                within >= 0.85f && valid.size >= 5 -> Quality.GOOD
                within >= 0.6f -> Quality.FAIR
                else -> Quality.POOR
            }
            val bpm = if (quality >= Quality.FAIR) (60.0 / med).toFloat() else Float.NaN
            return Summary(bpm, quality, valid.size, within)
        }

        private fun median(xs: Collection<Double>): Double {
            val s = xs.sorted()
            val n = s.size
            return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
        }
    }
}
