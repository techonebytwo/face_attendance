package com.faceattendance.kiosk.ml

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.security.MessageDigest

/**
 * Checks the models shipped in assets/models: files present with the expected hashes (see docs/MODELS.md),
 * the config parses, and the tensor shapes recorded at conversion time pass the runtime validator.
 * (LiteRT's native runtime is not available on the JVM, so inference itself was verified at conversion time.)
 */
class BundledModelsTest {
    private val dir = File("src/main/assets/models").let { if (it.exists()) it else File("app/src/main/assets/models") }
    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }

    @Test fun filesMatchDocumentedHashes() {
        assertEquals("34daa605f14e80f9c25cd031c415387a956ceccc3acfeec648395a50b5d93dc6", sha(File(dir, "face_embedding.tflite")))
        assertEquals("79b99ed6cbeb97b69a226356aba1894c1ae61b97b107d0e8f635909245dced59", sha(File(dir, "liveness.tflite")))
    }

    @Test fun configMatchesModelPreprocessing() {
        val cfg = Json { ignoreUnknownKeys = true }.decodeFromString(ModelConfig.serializer(), File(dir, "model_config.json").readText())
        // SFace normalises internally ((x-127.5)/128) and expects RGB; MiniFASNet expects raw BGR 0..255.
        assertEquals(0f, cfg.embeddingMean); assertEquals(1f, cfg.embeddingStd); assertEquals(false, cfg.embeddingBgr)
        assertEquals(0f, cfg.livenessMean); assertEquals(1f, cfg.livenessStd); assertEquals(true, cfg.livenessBgr)
        assertEquals(2.7f, cfg.livenessCropScale); assertEquals(1, cfg.livenessLiveIndex); assertEquals(false, cfg.livenessOutputIsLogits)
    }

    @Test fun shapesPassValidator() {
        assertTrue(ModelSpecValidator.validateEmbedding(intArrayOf(1, 112, 112, 3), "FLOAT32", intArrayOf(1, 128), "FLOAT32").ok)
        assertTrue(ModelSpecValidator.validateLiveness(intArrayOf(1, 80, 80, 3), "FLOAT32", intArrayOf(1, 3), "FLOAT32", 1).ok)
    }

    @Test fun softmaxOutputReadAsProbability() {
        assertEquals(0.9902f, ModelSpecValidator.toProbability(floatArrayOf(0.0001f, 0.9902f, 0.0097f), 1, logits = false), 1e-6f)
    }
}
