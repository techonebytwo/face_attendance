package com.faceattendance.kiosk.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Beep on success/failure and optional spoken name. TTS is used ONLY with an on-device (embedded) voice;
 * if the installed engine has no offline voice for the locale, nothing is spoken.
 */
@Singleton
class Feedback @Inject constructor(@param:ApplicationContext private val context: Context) {
    private var tone: ToneGenerator? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    fun beep(success: Boolean) {
        val t = tone ?: runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80) }.getOrNull()?.also { tone = it } ?: return
        t.startTone(if (success) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 200)
    }

    fun speak(text: String) {
        val engine = tts
        if (engine == null) {
            tts = TextToSpeech(context) { status ->
                ttsReady = status == TextToSpeech.SUCCESS && selectOfflineVoice()
                if (ttsReady) speakNow(text)
            }
            return
        }
        if (ttsReady) speakNow(text)
    }

    private fun selectOfflineVoice(): Boolean {
        val engine = tts ?: return false
        val locale = Locale.getDefault()
        val voice = runCatching { engine.voices }.getOrNull().orEmpty()
            .filter { !it.isNetworkConnectionRequired && it.locale.language == locale.language }
            .minByOrNull { it.latency }
            ?: return false
        engine.voice = voice
        return true
    }

    private fun speakNow(text: String) {
        val params = android.os.Bundle().apply { putString(TextToSpeech.Engine.KEY_FEATURE_EMBEDDED_SYNTHESIS, "true") }
        tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, "att")
    }

    fun release() {
        tone?.release(); tone = null
        tts?.shutdown(); tts = null; ttsReady = false
    }
}
