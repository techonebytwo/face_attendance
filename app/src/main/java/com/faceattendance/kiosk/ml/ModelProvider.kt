package com.faceattendance.kiosk.ml

import android.content.Context
import com.faceattendance.kiosk.BuildConfig
import com.faceattendance.kiosk.core.log.SafeLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.Json
import org.tensorflow.lite.Interpreter
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

enum class ModelState { LOADING, REAL, FAKE, MISSING, INVALID }

data class ModelStatus(
    val state: ModelState,
    val embeddingMessage: String = "",
    val livenessMessage: String = "",
    val embeddingVersion: String = "",
    val livenessVersion: String = "",
) {
    /** Recognition is allowed only with real, validated models — or fakes in debug builds. */
    val canRecognize get() = state == ModelState.REAL || (state == ModelState.FAKE && BuildConfig.DEV_TOOLS)
}

/**
 * Loads the .tflite models from assets/models at startup, reads their tensor shapes and validates them.
 * Missing/invalid models never silently fall back to fakes in release builds: the kiosk shows an admin error.
 */
@Singleton
class ModelProvider @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val _status = MutableStateFlow(ModelStatus(ModelState.LOADING))
    val status: StateFlow<ModelStatus> = _status

    @Volatile var embedding: EmbeddingModel? = null
        private set
    @Volatile var liveness: LivenessModel? = null
        private set

    @Synchronized
    fun load() {
        if (embedding != null && liveness != null) return
        val cfg = readConfig()
        val emb = loadEmbedding(cfg)
        val live = loadLiveness(cfg)
        val e = emb.first; val l = live.first
        when {
            e != null && l != null -> {
                embedding = e; liveness = l
                _status.value = ModelStatus(ModelState.REAL, emb.second, live.second, e.version, l.version)
            }
            emb.third == ModelState.INVALID || live.third == ModelState.INVALID -> {
                e?.close(); l?.close()
                useFakesIfDebug(ModelState.INVALID, emb.second, live.second)
            }
            else -> {
                e?.close(); l?.close()
                useFakesIfDebug(ModelState.MISSING, emb.second, live.second)
            }
        }
        SafeLog.i("models: ${_status.value.state}")
    }

    private fun useFakesIfDebug(problem: ModelState, em: String, lm: String) {
        if (BuildConfig.DEV_TOOLS) {
            val fe = FakeEmbeddingModel(); val fl = FakeLivenessModel()
            embedding = fe; liveness = fl
            _status.value = ModelStatus(ModelState.FAKE, "$em (debug build: using FAKE model)", "$lm (debug build: using FAKE model)", fe.version, fl.version)
        } else {
            embedding = null; liveness = null
            _status.value = ModelStatus(problem, em, lm)
        }
    }

    private fun readConfig(): ModelConfig = try {
        context.assets.open("$DIR/model_config.json").use {
            Json { ignoreUnknownKeys = true }.decodeFromString(ModelConfig.serializer(), it.readBytes().decodeToString())
        }
    } catch (_: FileNotFoundException) {
        ModelConfig()
    } catch (e: Exception) {
        SafeLog.w("model_config.json invalid, using defaults", e); ModelConfig()
    }

    private fun mapAsset(name: String): Pair<ByteBuffer, String>? = try {
        val bytes = context.assets.open("$DIR/$name").use { it.readBytes() }
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(12)
        val buf = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        buf.rewind()
        buf to "${name.substringBeforeLast('.')}-$sha"
    } catch (_: FileNotFoundException) { null }

    private fun loadEmbedding(cfg: ModelConfig): Triple<EmbeddingModel?, String, ModelState> {
        val (buf, version) = mapAsset(cfg.embeddingFile) ?: return Triple(null, "Missing assets/$DIR/${cfg.embeddingFile}", ModelState.MISSING)
        return try {
            val it = Interpreter(buf, Interpreter.Options().setNumThreads(2))
            val inT = it.getInputTensor(0); val outT = it.getOutputTensor(0)
            val r = ModelSpecValidator.validateEmbedding(inT.shape(), inT.dataType().name, outT.shape(), outT.dataType().name)
            if (!r.ok) { it.close(); Triple(null, r.message, ModelState.INVALID) }
            else Triple(LiteRtEmbeddingModel(it, version, cfg), r.message, ModelState.REAL)
        } catch (e: Exception) {
            SafeLog.e("embedding model load failed", e)
            Triple(null, "Cannot load ${cfg.embeddingFile}: ${e.javaClass.simpleName}", ModelState.INVALID)
        }
    }

    private fun loadLiveness(cfg: ModelConfig): Triple<LivenessModel?, String, ModelState> {
        val (buf, version) = mapAsset(cfg.livenessFile) ?: return Triple(null, "Missing assets/$DIR/${cfg.livenessFile}", ModelState.MISSING)
        return try {
            val it = Interpreter(buf, Interpreter.Options().setNumThreads(2))
            val inT = it.getInputTensor(0); val outT = it.getOutputTensor(0)
            val r = ModelSpecValidator.validateLiveness(inT.shape(), inT.dataType().name, outT.shape(), outT.dataType().name, cfg.livenessLiveIndex)
            if (!r.ok) { it.close(); Triple(null, r.message, ModelState.INVALID) }
            else Triple(LiteRtLivenessModel(it, version, cfg), r.message, ModelState.REAL)
        } catch (e: Exception) {
            SafeLog.e("liveness model load failed", e)
            Triple(null, "Cannot load ${cfg.livenessFile}: ${e.javaClass.simpleName}", ModelState.INVALID)
        }
    }

    companion object { const val DIR = "models" }
}
