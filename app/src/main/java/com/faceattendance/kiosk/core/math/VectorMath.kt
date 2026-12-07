package com.faceattendance.kiosk.core.math

import kotlin.math.sqrt

object VectorMath {
    /** Returns a new L2-normalised copy. A zero vector stays zero (and will never match anything). */
    fun l2Normalize(v: FloatArray): FloatArray {
        var sum = 0.0
        for (x in v) sum += (x * x).toDouble()
        val norm = sqrt(sum)
        if (norm < 1e-12) return FloatArray(v.size)
        val out = FloatArray(v.size)
        for (i in v.indices) out[i] = (v[i] / norm).toFloat()
        return out
    }

    fun dot(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "dimension mismatch ${a.size} vs ${b.size}" }
        var s = 0f
        for (i in a.indices) s += a[i] * b[i]
        return s
    }

    /** Cosine similarity for arbitrary (not necessarily normalised) vectors. */
    fun cosine(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "dimension mismatch ${a.size} vs ${b.size}" }
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]
        }
        if (na < 1e-12 || nb < 1e-12) return 0f
        return (dot / (sqrt(na) * sqrt(nb))).toFloat()
    }

    fun mean(vectors: List<FloatArray>): FloatArray {
        require(vectors.isNotEmpty())
        val out = FloatArray(vectors[0].size)
        for (v in vectors) for (i in v.indices) out[i] += v[i]
        for (i in out.indices) out[i] /= vectors.size
        return out
    }

    fun toBytes(v: FloatArray): ByteArray {
        val bb = java.nio.ByteBuffer.allocate(v.size * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (x in v) bb.putFloat(x)
        return bb.array()
    }

    fun fromBytes(b: ByteArray): FloatArray {
        require(b.size % 4 == 0)
        val bb = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.size / 4) { bb.getFloat() }
    }
}
