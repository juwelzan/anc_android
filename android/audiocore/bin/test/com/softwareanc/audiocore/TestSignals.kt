package com.softwareanc.audiocore

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random

const val RATE = 48_000

fun sine(frequency: Double, amplitude: Double, count: Int, rate: Int = RATE): FloatArray =
    FloatArray(count) { (amplitude * sin(2 * PI * frequency * it / rate)).toFloat() }

fun whiteNoise(amplitude: Double, count: Int, seed: Int = 1): FloatArray {
    val random = Random(seed)
    return FloatArray(count) { ((random.nextDouble() * 2 - 1) * amplitude).toFloat() }
}

/**
 * Voiced syllables with a gliding pitch, harmonics and pauses. Not speech, but it has the
 * properties the algorithms rely on: harmonic structure and on/off modulation.
 */
fun syllables(amplitude: Double, count: Int, rate: Int = RATE): FloatArray {
    val out = FloatArray(count)
    var phase = 0.0
    for (i in 0 until count) {
        val t = i.toDouble() / rate
        val cycle = t % 0.6
        val envelope = if (cycle < 0.35) sin(PI * cycle / 0.35) else 0.0
        phase += 2 * PI * (130 + 25 * sin(2 * PI * 0.7 * t)) / rate
        var value = 0.0
        for (h in 1..24) value += sin(h * phase) / h
        out[i] = (amplitude * envelope * value * 0.5).toFloat()
    }
    return out
}

fun energy(x: FloatArray, from: Int = 0, to: Int = x.size): Double {
    var sum = 0.0
    for (i in from until to) sum += x[i].toDouble() * x[i]
    return sum / (to - from)
}

fun levelDb(x: FloatArray, from: Int = 0, to: Int = x.size): Double = 10 * log10(energy(x, from, to) + 1e-20)

/** Scale-invariant signal-to-distortion ratio of [estimate] delayed by [delay], in dB. */
fun siSdr(reference: FloatArray, estimate: FloatArray, delay: Int, from: Int): Double {
    var dot = 0.0
    var ref = 0.0
    val end = estimate.size - delay
    for (i in from until end) {
        dot += reference[i].toDouble() * estimate[i + delay]
        ref += reference[i].toDouble() * reference[i]
    }
    val scale = dot / ref
    var target = 0.0
    var error = 0.0
    for (i in from until end) {
        val t = scale * reference[i]
        val e = estimate[i + delay] - t
        target += t * t
        error += e * e
    }
    return 10 * log10(target / (error + 1e-20))
}

fun inBlocks(input: FloatArray, block: Int, process: (FloatArray, FloatArray) -> Unit): FloatArray {
    val out = FloatArray(input.size)
    val a = FloatArray(block)
    val b = FloatArray(block)
    var i = 0
    while (i + block <= input.size) {
        input.copyInto(a, 0, i, i + block)
        process(a, b)
        b.copyInto(out, i)
        i += block
    }
    return out
}
