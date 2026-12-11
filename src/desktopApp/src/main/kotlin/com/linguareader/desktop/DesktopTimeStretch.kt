package com.linguareader.desktop

import java.util.concurrent.CancellationException
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Waveform similarity overlap-add for signed 16-bit, little-endian interleaved PCM. */
internal fun stretchDesktopPcm(
    samples: ByteArray,
    channels: Int,
    sampleRate: Float,
    speed: Float,
    cancelled: () -> Boolean = { false }
): ByteArray {
    val rate = speed.takeIf(Float::isFinite)?.coerceIn(0.5f, 2f) ?: 1f
    val frameBytes = channels * 2
    val frames = samples.size / frameBytes
    if (rate == 1f || frames == 0) return samples

    val resultFrames = (frames / rate.toDouble()).roundToInt().coerceAtLeast(1)
    val result = ByteArray(Math.multiplyExact(resultFrames, frameBytes))
    val window = (sampleRate * 0.040f).roundToInt().coerceIn(2, frames.coerceAtLeast(2))
        .coerceAtMost(frames)
    val hop = (window / 2).coerceAtLeast(1)
    val overlap = window - hop
    val search = (sampleRate * 0.012f).roundToInt().coerceAtMost(hop)
    val stride = (sampleRate / 12_000f).roundToInt().coerceAtLeast(1)
    samples.copyInto(result, endIndex = minOf(window, resultFrames) * frameBytes)

    var outputFrame = hop
    while (outputFrame < resultFrames) {
        if (cancelled()) throw CancellationException("Playback stopped")
        // Keep the analysis cursor tied to the output clock. Alignment adjustments do not accumulate.
        val expected = (outputFrame * rate.toDouble()).roundToInt().coerceAtMost(frames - window)
        val blendFrames = minOf(overlap, resultFrames - outputFrame)
        val sourceFrame = findAlignedFrame(
            samples, result, outputFrame, expected, search,
            frames - window, frameBytes, blendFrames, stride
        )
        for (frame in 0 until blendFrames) {
            val weight = (frame + 1f) / (overlap + 1f)
            val out = (outputFrame + frame) * frameBytes
            val input = (sourceFrame + frame) * frameBytes
            for (channel in 0 until frameBytes step 2) {
                val prior = sampleAt(result, out + channel)
                val next = sampleAt(samples, input + channel)
                val mixed = (prior + (next - prior) * weight).roundToInt()
                result[out + channel] = mixed.toByte()
                result[out + channel + 1] = (mixed shr 8).toByte()
            }
        }
        val end = minOf(window, resultFrames - outputFrame)
        samples.copyInto(
            result, (outputFrame + blendFrames) * frameBytes,
            (sourceFrame + blendFrames) * frameBytes, (sourceFrame + end) * frameBytes
        )
        outputFrame += hop
    }
    return result
}

private fun findAlignedFrame(
    input: ByteArray,
    output: ByteArray,
    outputFrame: Int,
    expected: Int,
    search: Int,
    lastStart: Int,
    frameBytes: Int,
    overlap: Int,
    stride: Int
): Int {
    if (search == 0 || overlap < 2 || lastStart == 0) return expected

    val low = (expected - search).coerceAtLeast(0)
    val high = (expected + search).coerceAtMost(lastStart)
    var bestStart = expected
    var bestScore = Double.NEGATIVE_INFINITY

    fun score(start: Int) {
        var dot = 0.0
        var outputEnergy = 0.0
        var inputEnergy = 0.0
        for (frame in 0 until overlap step stride) {
            val out = (outputFrame + frame) * frameBytes
            val source = (start + frame) * frameBytes
            for (channel in 0 until frameBytes step 2) {
                val a = sampleAt(output, out + channel).toDouble()
                val b = sampleAt(input, source + channel).toDouble()
                dot += a * b
                outputEnergy += a * a
                inputEnergy += b * b
            }
        }
        // Keep quiet and similarly aligned regions close to their nominal source time.
        val similarity = if (outputEnergy == 0.0 || inputEnergy == 0.0) 0.0
            else dot / sqrt(outputEnergy * inputEnergy)
        val score = similarity - 0.01 * abs(start - expected) / search
        if (score > bestScore) {
            bestScore = score
            bestStart = start
        }
    }

    score(expected)
    for (start in low..high step stride) score(start)
    // Refine the winning coarse alignment to sample precision.
    val refinedLow = (bestStart - stride + 1).coerceAtLeast(low)
    val refinedHigh = (bestStart + stride - 1).coerceAtMost(high)
    for (start in refinedLow..refinedHigh) score(start)
    return bestStart
}

private fun sampleAt(bytes: ByteArray, offset: Int): Int =
    (bytes[offset].toInt() and 0xff) or (bytes[offset + 1].toInt() shl 8)
