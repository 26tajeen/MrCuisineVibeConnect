package app.toque.ai

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Une voix Android hors ligne, si elle existe. Aucune synthèse n'est envoyée à un service distant. */
internal class StepSpeech(private val context: Context, private val unavailable: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var initialized = false
    private var pending: Pair<String, Locale>? = null
    private var generation = 0

    fun speak(text: String, locale: Locale) {
        if (text.isBlank()) return
        pending = text.take(3500) to locale
        if (initialized) { speakPending(); return }
        if (engine != null) return
        val token = ++generation
        try {
            engine = TextToSpeech(context.applicationContext) { status ->
                main.post {
                    if (generation == token) {
                        initialized = status == TextToSpeech.SUCCESS
                        if (initialized) speakPending() else { close(); unavailable() }
                    }
                }
            }
        } catch (_: Exception) { close(); unavailable() }
    }

    private fun speakPending() {
        val tts = engine ?: return
        val (text, locale) = pending ?: return
        pending = null
        try {
            val voice = tts.voices.orEmpty().filter {
                !it.isNetworkConnectionRequired && "notInstalled" !in it.features.orEmpty() &&
                    it.locale.language == locale.language
            }.sortedWith(compareByDescending<android.speech.tts.Voice> { it.locale == locale }.thenByDescending { it.quality })
                .firstOrNull()
            if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS ||
                tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "toque-step") == TextToSpeech.ERROR) unavailable()
        } catch (_: Exception) { unavailable() }
    }

    fun stop() {
        pending = null
        runCatching { engine?.stop() }
    }

    fun close() {
        generation++
        stop()
        runCatching { engine?.shutdown() }
        engine = null
        initialized = false
    }
}
