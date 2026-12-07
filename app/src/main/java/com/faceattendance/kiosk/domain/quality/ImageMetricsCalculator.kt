package com.faceattendance.kiosk.domain.quality

import com.faceattendance.kiosk.domain.model.ImageMetrics

/**
 * Pixel metrics computed on the small aligned grayscale face crop (pure Kotlin, no allocations per call
 * except the reusable scratch buffer).
 */
class ImageMetricsCalculator {
    private var scratch = FloatArray(0)

    /** @param gray luminance 0..255, row-major, size w*h */
    fun compute(gray: FloatArray, w: Int, h: Int): ImageMetrics {
        require(gray.size >= w * h)
        var sum = 0.0
        for (i in 0 until w * h) sum += gray[i]
        val brightness = (sum / (w * h)).toFloat()
        return ImageMetrics(brightness, laplacianVariance(gray, w, h), screenCue(gray, w, h))
    }

    /** Variance of the 4-neighbour Laplacian; low = blurry. */
    fun laplacianVariance(gray: FloatArray, w: Int, h: Int): Float {
        if (w < 3 || h < 3) return 0f
        val n = (w - 2) * (h - 2)
        if (scratch.size < n) scratch = FloatArray(n)
        var k = 0
        var mean = 0.0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val i = row + x
                val lap = gray[i - 1] + gray[i + 1] + gray[i - w] + gray[i + w] - 4f * gray[i]
                scratch[k++] = lap
                mean += lap
            }
        }
        mean /= n
        var v = 0.0
        for (i in 0 until n) { val d = scratch[i] - mean; v += d * d }
        return (v / n).toFloat()
    }

    /**
     * Crude screen-replay cue: ratio of very-high-frequency energy (pixel-to-pixel alternation typical of
     * moiré / LCD sub-pixel patterns) to overall gradient energy. Real skin at this resolution is smooth.
     * Returns 0..1. This is a weak heuristic and must be calibrated in the field (see SPOOF_TEST_REPORT.md).
     */
    fun screenCue(gray: FloatArray, w: Int, h: Int): Float {
        if (w < 4 || h < 4) return 0f
        var alternating = 0.0
        var gradient = 0.0
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 2) {
                val a = gray[row + x - 1]; val b = gray[row + x]; val c = gray[row + x + 1]; val d = gray[row + x + 2]
                val d1 = b - a; val d2 = c - b; val d3 = d - c
                gradient += kotlin.math.abs(d2)
                // sign flips on consecutive differences = high-frequency oscillation
                if (d1 * d2 < 0 && d2 * d3 < 0) alternating += kotlin.math.abs(d2)
            }
        }
        if (gradient < 1e-6) return 0f
        return (alternating / gradient).toFloat().coerceIn(0f, 1f)
    }
}
