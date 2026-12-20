package hr.heartrate.ppg

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class PulseProcessorTest {

    /**
     * Sintetički PPG: crveni kanal = baza + spori drift - A * puls(t).
     * Puls: brzi uspon (~15 % perioda), eksponencijalni pad + mali dikrotični val.
     * Frameovi ~30 fps s jitterom i povremeno ispuštenim frameom; HRV ±3 %.
     */
    private fun run(
        bpm: Double,
        seconds: Double = 20.0,
        amp: Double = 2.0,
        noise: Double = 0.15,
        finger: Boolean = true,
        seed: Int = 1,
    ): Pair<PulseProcessor, List<Boolean>> {
        val rnd = Random(seed)
        val locks = mutableListOf<Boolean>()
        val p = PulseProcessor { locks.add(it) }

        // vremena otkucaja s HRV-om
        val beatTimes = mutableListOf(0.3)
        while (beatTimes.last() < seconds + 2) {
            beatTimes.add(beatTimes.last() + 60.0 / bpm * (1 + 0.03 * (rnd.nextDouble() * 2 - 1)))
        }
        fun pulse(t: Double): Double {
            var k = beatTimes.indexOfLast { it <= t }
            if (k < 0) return 0.0
            val period = beatTimes[k + 1] - beatTimes[k]
            val ph = (t - beatTimes[k]) / period
            val rise = 0.15
            return if (ph < rise) sin(ph / rise * PI / 2)
            else exp(-(ph - rise) * 3.0) + 0.15 * exp(-((ph - 0.45) / 0.07).let { it * it })
        }

        var t = 0.0
        while (t < seconds) {
            val drift = 3.0 * sin(2 * PI * 0.08 * t) + 0.5 * t
            val r = 200 + drift - amp * pulse(t) + noise * rnd.nextGaussian()
            val rgb = if (finger) Rgb(r.toFloat(), 30f, 20f) else Rgb(120f, 110f, 100f)
            p.process((t * 1e9).toLong() + 5_000_000_000L, rgb, aeConverged = t > 0.6)
            t += 1.0 / 30 + 0.002 * (rnd.nextDouble() * 2 - 1)
            if (rnd.nextDouble() < 0.02) t += 1.0 / 30 // ispušten frame
        }
        return p to locks
    }

    private fun Random.nextGaussian(): Double {
        val u = nextDouble().coerceAtLeast(1e-12)
        val v = nextDouble()
        return kotlin.math.sqrt(-2 * kotlin.math.ln(u)) * kotlin.math.cos(2 * PI * v)
    }

    @Test
    fun measuresTypicalHeartRates() {
        for (bpm in listOf(45.0, 60.0, 77.0, 100.0, 130.0, 170.0)) {
            for (seed in 1..3) {
                val (p, locks) = run(bpm, seed = seed)
                val s = p.state
                println("bpm=$bpm seed=$seed -> ${"%.1f".format(s.bpm)} q=${s.quality} n=${s.ibiCount} cons=${"%.2f".format(s.consistency)}")
                assertEquals(Phase.MEASURING, s.phase)
                assertEquals(listOf(true), locks)
                assertTrue("kvaliteta ${s.quality} za $bpm", s.quality >= Quality.FAIR)
                assertEquals("bpm za $bpm", bpm, s.bpm.toDouble(), bpm * 0.04)
            }
        }
    }

    @Test
    fun noFingerGivesNoReading() {
        val (p, locks) = run(70.0, finger = false)
        assertEquals(Phase.NO_FINGER, p.state.phase)
        assertTrue(p.state.bpm.isNaN())
        assertTrue(locks.isEmpty())
    }

    @Test
    fun noiseOnlyIsNotGood() {
        val (p, _) = run(70.0, amp = 0.0, noise = 0.3)
        assertTrue("kvaliteta ${p.state.quality}", p.state.quality != Quality.GOOD)
    }

    @Test
    fun timedSummaryOverTwelveSeconds() {
        for (bpm in listOf(50.0, 77.0, 140.0)) {
            val (p, _) = run(bpm, seconds = 18.0)
            val since = p.state.measuringSinceNs
            assertTrue(since >= 0)
            assertTrue("mjerenje mora trajati >= 12 s", p.state.timestampNs - since >= 12_000_000_000L)
            val sum = p.summarize(since, since + 12_000_000_000L)
            println("timed bpm=$bpm -> ${"%.1f".format(sum.bpm)} q=${sum.quality} n=${sum.ibiCount}")
            assertTrue(sum.quality >= Quality.FAIR)
            assertEquals(bpm, sum.bpm.toDouble(), bpm * 0.04)
        }
    }
}
