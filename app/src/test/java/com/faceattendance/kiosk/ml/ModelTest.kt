package com.faceattendance.kiosk.ml

import com.faceattendance.kiosk.core.math.VectorMath
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class ModelTest {
    @Test fun embeddingShapesValidated() {
        assertTrue(ModelSpecValidator.validateEmbedding(intArrayOf(1, 112, 112, 3), "FLOAT32", intArrayOf(1, 128), "FLOAT32").ok)
        assertTrue(ModelSpecValidator.validateEmbedding(intArrayOf(1, 112, 112, 3), "FLOAT32", intArrayOf(1, 192), "FLOAT32").ok)
        assertTrue(ModelSpecValidator.validateEmbedding(intArrayOf(1, 160, 160, 3), "FLOAT32", intArrayOf(1, 512), "FLOAT32").ok)
        assertFalse(ModelSpecValidator.validateEmbedding(intArrayOf(1, 3, 112, 112), "FLOAT32", intArrayOf(1, 128), "FLOAT32").ok, "NCHW not supported")
        assertFalse(ModelSpecValidator.validateEmbedding(intArrayOf(1, 112, 112, 3), "UINT8", intArrayOf(1, 128), "FLOAT32").ok)
        assertFalse(ModelSpecValidator.validateEmbedding(intArrayOf(1, 112, 112, 3), "FLOAT32", intArrayOf(1, 100), "FLOAT32").ok)
        assertFalse(ModelSpecValidator.validateEmbedding(intArrayOf(2, 112, 112, 3), "FLOAT32", intArrayOf(2, 128), "FLOAT32").ok)
    }

    @Test fun livenessShapesValidated() {
        assertTrue(ModelSpecValidator.validateLiveness(intArrayOf(1, 80, 80, 3), "FLOAT32", intArrayOf(1, 3), "FLOAT32", 1).ok)
        assertTrue(ModelSpecValidator.validateLiveness(intArrayOf(1, 128, 128, 3), "FLOAT32", intArrayOf(1, 1), "FLOAT32", 0).ok)
        assertFalse(ModelSpecValidator.validateLiveness(intArrayOf(1, 80, 80, 3), "FLOAT32", intArrayOf(1, 3), "FLOAT32", 5).ok)
        assertFalse(ModelSpecValidator.validateLiveness(intArrayOf(1, 80, 80, 1), "FLOAT32", intArrayOf(1, 2), "FLOAT32", 1).ok)
    }

    @Test fun livenessProbabilityConversion() {
        assertEquals(0.5f, ModelSpecValidator.toProbability(floatArrayOf(0f), 0, logits = true), 1e-6f)
        assertEquals(0.8f, ModelSpecValidator.toProbability(floatArrayOf(0.8f), 0, logits = false), 1e-6f)
        val p = ModelSpecValidator.toProbability(floatArrayOf(1f, 3f, 1f), 1, logits = true)
        assertTrue(p > 0.7f && p < 0.9f)
        assertEquals(0.6f, ModelSpecValidator.toProbability(floatArrayOf(0.1f, 0.6f, 0.3f), 1, logits = false), 1e-6f)
    }

    @Test fun fakeEmbeddingIsDeterministicAndDiscriminative() {
        val m = FakeEmbeddingModel()
        val r = Random(1)
        val a = FloatArray(112 * 112 * 3) { r.nextFloat() * 255 }
        val b = FloatArray(112 * 112 * 3) { r.nextFloat() * 255 }
        val a2 = FloatArray(a.size) { (a[it] + r.nextFloat() * 4 - 2).coerceIn(0f, 255f) }
        assertArrayEquals(m.embed(a), FakeEmbeddingModel().embed(a))
        assertEquals(128, m.embed(a).size)
        assertTrue(VectorMath.cosine(m.embed(a), m.embed(a2)) > 0.95f)
        assertTrue(VectorMath.cosine(m.embed(a), m.embed(b)) < 0.6f)
        // brightness change of the same "face" barely changes the vector (contrast normalised)
        val brighter = FloatArray(a.size) { a[it] * 0.8f + 20 }
        assertTrue(VectorMath.cosine(m.embed(a), m.embed(brighter)) > 0.99f)
    }

    @Test fun fakeLivenessIsConstant() {
        val l = FakeLivenessModel(0.93f)
        assertEquals(0.93f, l.liveProbability(FloatArray(80 * 80 * 3)))
        assertTrue(l.isFake)
    }
}
