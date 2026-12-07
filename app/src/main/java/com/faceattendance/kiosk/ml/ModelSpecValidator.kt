package com.faceattendance.kiosk.ml

/** Pure validation of tensor shapes read from a .tflite file at startup. */
object ModelSpecValidator {
    val ALLOWED_EMBEDDING_DIMS = setOf(128, 192, 256, 512)

    data class Result(val ok: Boolean, val message: String)

    fun validateEmbedding(input: IntArray, inputType: String, output: IntArray, outputType: String): Result {
        if (input.size != 4 || input[0] != 1 || input[3] != 3) return Result(false, "Embedding input must be [1,H,W,3], got ${input.contentToString()}")
        if (input[1] !in 48..320 || input[2] !in 48..320) return Result(false, "Embedding input size ${input[1]}x${input[2]} out of range 48..320")
        if (inputType != "FLOAT32") return Result(false, "Embedding input must be FLOAT32, got $inputType")
        val dim = when (output.size) {
            2 -> if (output[0] == 1) output[1] else -1
            1 -> output[0]
            else -> -1
        }
        if (dim !in ALLOWED_EMBEDDING_DIMS) return Result(false, "Embedding output must be [1,D] with D in $ALLOWED_EMBEDDING_DIMS, got ${output.contentToString()}")
        if (outputType != "FLOAT32") return Result(false, "Embedding output must be FLOAT32, got $outputType")
        return Result(true, "OK ${input[1]}x${input[2]} -> $dim-d")
    }

    fun validateLiveness(input: IntArray, inputType: String, output: IntArray, outputType: String, liveIndex: Int): Result {
        if (input.size != 4 || input[0] != 1 || input[3] != 3) return Result(false, "Liveness input must be [1,H,W,3], got ${input.contentToString()}")
        if (input[1] !in 32..320 || input[2] !in 32..320) return Result(false, "Liveness input size out of range")
        if (inputType != "FLOAT32") return Result(false, "Liveness input must be FLOAT32, got $inputType")
        if (output.size != 2 || output[0] != 1 || output[1] !in 1..4) return Result(false, "Liveness output must be [1,N] with N in 1..4, got ${output.contentToString()}")
        if (output[1] > 1 && liveIndex !in 0 until output[1]) return Result(false, "livenessLiveIndex $liveIndex outside output size ${output[1]}")
        if (outputType != "FLOAT32") return Result(false, "Liveness output must be FLOAT32, got $outputType")
        return Result(true, "OK ${input[1]}x${input[2]} -> ${output[1]} class(es)")
    }

    fun toProbability(raw: FloatArray, liveIndex: Int, logits: Boolean): Float {
        if (raw.size == 1) return if (logits) (1.0 / (1.0 + kotlin.math.exp(-raw[0].toDouble()))).toFloat() else raw[0].coerceIn(0f, 1f)
        if (!logits) return raw[liveIndex].coerceIn(0f, 1f)
        val max = raw.max()
        var sum = 0.0
        val e = DoubleArray(raw.size) { kotlin.math.exp((raw[it] - max).toDouble()).also { v -> sum += v } }
        return (e[liveIndex] / sum).toFloat()
    }
}
