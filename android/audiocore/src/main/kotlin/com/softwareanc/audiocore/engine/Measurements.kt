package com.softwareanc.audiocore.engine

/** Position and time of one audio frame, as reported by Android. */
public class FrameTime(public var frame: Long = 0, public var nanos: Long = 0)

/** Derives latency from the clocks of both streams, without playing a test sound. */
public object LatencyMath {
    /**
     * Time from sound reaching the microphone to the same sound leaving the output, in ms.
     *
     * @param captured a frame of the input stream and when it was recorded.
     * @param presented a frame of the output stream and when it was, or will be, played.
     * @param framesRead input frames taken from the recorder so far.
     * @param framesWritten output frames handed to the player so far, at the same moment.
     * @param algorithmDelay delay inside the processing chain, in input frames.
     */
    public fun endToEndMs(
        captured: FrameTime,
        presented: FrameTime,
        framesRead: Long,
        framesWritten: Long,
        algorithmDelay: Int,
        inputRate: Int,
        outputRate: Int,
    ): Float {
        val newestInput = framesRead - algorithmDelay
        val capturedAt = captured.nanos + (newestInput - captured.frame) * NANOS / inputRate
        val playedAt = presented.nanos + (framesWritten - presented.frame) * NANOS / outputRate
        return ((playedAt - capturedAt) / 1e6).toFloat()
    }

    private const val NANOS = 1_000_000_000L
}

/**
 * Collects processing times on the audio thread without allocating.
 *
 * Times go into buckets that grow by a quarter power of two, which bounds the error of a reported
 * percentile at 19 percent.
 */
public class TimingStats {
    private val buckets = IntArray(BUCKETS)
    private var count = 0
    private var sum = 0L
    private var longest = 0L

    public val blocks: Int get() = count
    public val maxMicros: Float get() = longest / 1000f
    public val meanMicros: Float get() = if (count == 0) 0f else sum / 1000f / count

    public fun add(nanos: Long) {
        buckets[bucketOf(nanos)]++
        count++
        sum += nanos
        if (nanos > longest) longest = nanos
    }

    /** Upper bound of the time that a share [q] of all blocks stayed under. */
    public fun percentileMicros(q: Float): Float {
        if (count == 0) return 0f
        val wanted = (q * count).toInt().coerceAtLeast(1)
        var seen = 0
        for (i in 0 until BUCKETS) {
            seen += buckets[i]
            if (seen >= wanted) return minOf(upperBound(i), longest) / 1000f
        }
        return maxMicros
    }

    public fun reset() {
        buckets.fill(0)
        count = 0
        sum = 0
        longest = 0
    }

    private fun bucketOf(nanos: Long): Int {
        val value = nanos.coerceAtLeast(4)
        val exponent = 63 - java.lang.Long.numberOfLeadingZeros(value)
        val quarter = ((value shr (exponent - 2)) and 3).toInt()
        return (exponent * 4 + quarter).coerceAtMost(BUCKETS - 1)
    }

    private fun upperBound(bucket: Int): Long {
        val exponent = bucket / 4
        val quarter = bucket % 4
        return if (exponent < 2) 4 else (1L shl exponent) + (quarter + 1L) * (1L shl (exponent - 2))
    }

    private companion object {
        const val BUCKETS = 160
    }
}
