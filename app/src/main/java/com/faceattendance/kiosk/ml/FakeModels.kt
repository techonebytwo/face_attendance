package com.faceattendance.kiosk.ml

import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Deterministic stand-in for a real embedding network: a fixed seeded random projection of an 16x16
 * down-sampled, mean-centred, contrast-normalised face crop. Identical inputs give identical vectors and
 * similar crops give similar vectors, which is enough to exercise the full app and tests.
 * It is NOT a face recogniser: never use it for real attendance (release builds refuse to).
 */
class FakeEmbeddingModel(
    override val inputWidth: Int = 112,
    override val inputHeight: Int = 112,
    override val outputDim: Int = 128,
    seed: Int = 42,
) : EmbeddingModel {
    override val version = "fake-embedding-v1-$outputDim"
    override val isFake = true
    private val grid = 16
    private val features = grid * grid * 3
    private val projection: Array<FloatArray> = Random(seed).let { r ->
        Array(outputDim) { FloatArray(features) { (r.nextDouble() * 2 - 1).toFloat() } }
    }
    private val pooled = FloatArray(features)

    override fun embed(rgb: FloatArray): FloatArray {
        require(rgb.size == inputWidth * inputHeight * 3) { "bad input size ${rgb.size}" }
        java.util.Arrays.fill(pooled, 0f)
        val cw = inputWidth / grid; val ch = inputHeight / grid
        for (y in 0 until grid * ch) for (x in 0 until grid * cw) {
            val src = (y * inputWidth + x) * 3
            val dst = ((y / ch) * grid + (x / cw)) * 3
            pooled[dst] += rgb[src]; pooled[dst + 1] += rgb[src + 1]; pooled[dst + 2] += rgb[src + 2]
        }
        val mean = pooled.average().toFloat()
        var ss = 0f
        for (i in pooled.indices) { pooled[i] -= mean; ss += pooled[i] * pooled[i] }
        val std = sqrt(ss / pooled.size).coerceAtLeast(1e-6f)
        for (i in pooled.indices) pooled[i] /= std
        return FloatArray(outputDim) { k ->
            val row = projection[k]; var s = 0f
            for (i in 0 until features) s += row[i] * pooled[i]
            s
        }
    }
}

/** Deterministic passive liveness stand-in: always returns [fixedScore]. */
class FakeLivenessModel(
    private val fixedScore: Float = 0.95f,
    override val inputWidth: Int = 80,
    override val inputHeight: Int = 80,
) : LivenessModel {
    override val cropScale = 2.7f
    override val version = "fake-liveness-v1"
    override val isFake = true
    override fun liveProbability(rgb: FloatArray): Float = fixedScore
}
