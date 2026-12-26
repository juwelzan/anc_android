package com.softwareanc.audiocore.dsp

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow

/** Lowest level reported by any meter, in dBFS. Digital silence maps here. */
public const val SILENCE_DB: Float = -120f

private const val MIN_AMPLITUDE = 1e-6f
private const val MIN_POWER = 1e-12f

public fun amplitudeToDb(amplitude: Float): Float = 20f * log10(max(amplitude, MIN_AMPLITUDE))

public fun powerToDb(power: Float): Float = 10f * log10(max(power, MIN_POWER))

public fun dbToPower(db: Float): Float = 10f.pow(db / 10f)

public fun dbToAmplitude(db: Float): Float = 10f.pow(db / 20f)

/**
 * One-pole smoothing coefficient that decays to 1/e after [timeSeconds], for an update that runs
 * [updatesPerSecond] times a second. Expressing smoothing as time constants keeps every algorithm
 * independent of sample rate and block size.
 */
public fun smoothingCoefficient(timeSeconds: Float, updatesPerSecond: Float): Float =
    if (timeSeconds <= 0f) 0f else exp(-1f / (timeSeconds * updatesPerSecond))

internal fun naturalLog(value: Float): Float = ln(value)
