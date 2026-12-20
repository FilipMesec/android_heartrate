package hr.heartrate.ppg

/**
 * Kružni spremnik uzoraka (timestamp u ns, vrijednost). Piše ga nit kamere, čita UI nit.
 */
class SignalBuffer(private val capacity: Int = 2048) {
    private val t = LongArray(capacity)
    private val v = FloatArray(capacity)
    private var head = 0   // indeks sljedećeg upisa
    private var count = 0

    @Synchronized
    fun add(timestampNs: Long, value: Float) {
        t[head] = timestampNs
        v[head] = value
        head = (head + 1) % capacity
        if (count < capacity) count++
    }

    @Synchronized
    fun clear() {
        head = 0
        count = 0
    }

    /** Kopija uzoraka unutar zadnjih [windowNs] nanosekundi, od najstarijeg prema najnovijem. */
    @Synchronized
    fun snapshot(windowNs: Long): Snapshot {
        if (count == 0) return Snapshot(LongArray(0), FloatArray(0))
        val newest = t[(head - 1 + capacity) % capacity]
        var n = 0
        while (n < count) {
            val idx = (head - 1 - n + capacity * 2) % capacity
            if (newest - t[idx] > windowNs) break
            n++
        }
        val ts = LongArray(n)
        val vs = FloatArray(n)
        for (i in 0 until n) {
            val idx = (head - n + i + capacity * 2) % capacity
            ts[i] = t[idx]
            vs[i] = v[idx]
        }
        return Snapshot(ts, vs)
    }

    class Snapshot(val t: LongArray, val v: FloatArray) {
        val size get() = t.size

        /** FPS izmjeren iz stvarnih timestampova (srednji razmak u zadnjih ~2 s). */
        fun measuredFps(): Float {
            if (size < 2) return 0f
            val last = t[size - 1]
            var i = size - 1
            while (i > 0 && last - t[i - 1] <= 2_000_000_000L) i--
            val frames = size - 1 - i
            if (frames < 1) return 0f
            return frames * 1e9f / (last - t[i])
        }
    }
}
