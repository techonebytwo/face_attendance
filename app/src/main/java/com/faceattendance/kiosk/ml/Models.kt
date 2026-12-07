package com.faceattendance.kiosk.ml

import java.io.Closeable

/** Face embedding model. Input: aligned face, HWC RGB floats 0..255 of size inputWidth*inputHeight*3. */
interface EmbeddingModel : Closeable {
    val inputWidth: Int
    val inputHeight: Int
    val outputDim: Int
    /** Stored with each template; templates from another version are not used for matching. */
    val version: String
    val isFake: Boolean
    /** Returns the raw (not yet normalised) embedding. Not thread-safe; call from one analysis thread. */
    fun embed(rgb: FloatArray): FloatArray
    override fun close() {}
}

/** Passive liveness model. Input: face context crop, HWC RGB floats 0..255. Output: probability the face is live. */
interface LivenessModel : Closeable {
    val inputWidth: Int
    val inputHeight: Int
    /** Context crop side as a multiple of the detected face box size. */
    val cropScale: Float
    val version: String
    val isFake: Boolean
    fun liveProbability(rgb: FloatArray): Float
    override fun close() {}
}

/** Optional overrides read from assets/models/model_config.json (see docs/MODELS.md). */
@kotlinx.serialization.Serializable
data class ModelConfig(
    val embeddingFile: String = "face_embedding.tflite",
    val livenessFile: String = "liveness.tflite",
    /** pixel' = (pixel - mean) / std */
    val embeddingMean: Float = 127.5f,
    val embeddingStd: Float = 128f,
    val livenessMean: Float = 0f,
    val livenessStd: Float = 255f,
    val livenessCropScale: Float = 2.7f,
    /** For multi-class liveness outputs: index of the "live/real" class. */
    val livenessLiveIndex: Int = 1,
    /** Apply softmax (true) or sigmoid-for-single-output (true) to raw outputs; false = already probabilities. */
    val livenessOutputIsLogits: Boolean = false,
    /** Channel order expected by the model. */
    val embeddingBgr: Boolean = false,
    val livenessBgr: Boolean = false,
)
