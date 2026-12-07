package com.faceattendance.kiosk.ml

import org.tensorflow.lite.Interpreter
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Shared helper: fills a reusable direct buffer with normalised HWC floats. */
private fun fill(buf: ByteBuffer, rgb: FloatArray, mean: Float, std: Float, bgr: Boolean) {
    buf.rewind()
    val n = rgb.size / 3
    for (i in 0 until n) {
        val r = rgb[i * 3]; val g = rgb[i * 3 + 1]; val b = rgb[i * 3 + 2]
        if (bgr) { buf.putFloat((b - mean) / std); buf.putFloat((g - mean) / std); buf.putFloat((r - mean) / std) }
        else { buf.putFloat((r - mean) / std); buf.putFloat((g - mean) / std); buf.putFloat((b - mean) / std) }
    }
    buf.rewind()
}

class LiteRtEmbeddingModel(
    private val interpreter: Interpreter,
    override val version: String,
    private val cfg: ModelConfig,
) : EmbeddingModel {
    private val inShape = interpreter.getInputTensor(0).shape()
    private val outShape = interpreter.getOutputTensor(0).shape()
    override val inputHeight = inShape[1]
    override val inputWidth = inShape[2]
    override val outputDim = outShape.last()
    override val isFake = false
    private val input: ByteBuffer = ByteBuffer.allocateDirect(4 * inputWidth * inputHeight * 3).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(outputDim) }

    override fun embed(rgb: FloatArray): FloatArray {
        fill(input, rgb, cfg.embeddingMean, cfg.embeddingStd, cfg.embeddingBgr)
        interpreter.run(input, output)
        return output[0].copyOf()
    }

    override fun close() = interpreter.close()
}

class LiteRtLivenessModel(
    private val interpreter: Interpreter,
    override val version: String,
    private val cfg: ModelConfig,
) : LivenessModel {
    private val inShape = interpreter.getInputTensor(0).shape()
    private val outSize = interpreter.getOutputTensor(0).shape().last()
    override val inputHeight = inShape[1]
    override val inputWidth = inShape[2]
    override val cropScale = cfg.livenessCropScale
    override val isFake = false
    private val input: ByteBuffer = ByteBuffer.allocateDirect(4 * inputWidth * inputHeight * 3).order(ByteOrder.nativeOrder())
    private val output = Array(1) { FloatArray(outSize) }

    override fun liveProbability(rgb: FloatArray): Float {
        fill(input, rgb, cfg.livenessMean, cfg.livenessStd, cfg.livenessBgr)
        interpreter.run(input, output)
        return ModelSpecValidator.toProbability(output[0], cfg.livenessLiveIndex, cfg.livenessOutputIsLogits)
    }

    override fun close() = interpreter.close()
}
