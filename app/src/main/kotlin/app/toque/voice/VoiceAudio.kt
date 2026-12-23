package app.toque.voice

import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.toque.core.voice.VoiceClip
import app.toque.core.voice.VoiceEnd
import app.toque.core.voice.VoicePcm
import java.util.concurrent.Executors
import kotlin.math.abs

/** Audio local, un seul fil possède le micro ou la sortie audio. Compatible API 23. */
internal object VoiceAudio {
    /** Une minute au plus (demande du 22/12/2026) : le temps de dicter une recette entière. */
    const val MAX_SECONDS = 60
    /** Le tampon grandit par tranches : une demande courte n'occupe pas la mémoire d'une minute. */
    private const val CHUNK_SECONDS = 15
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "ToqueVoice").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    class Task {
        @Volatile var stopping = false
            private set
        @Volatile var cancelled = false
            private set

        fun stop() { stopping = true }
        fun cancel() {
            cancelled = true
            stopping = true
        }

        fun post(action: () -> Unit) {
            if (!cancelled) main.post { if (!cancelled) action() }
        }
    }

    /** [autoStop] : la prise se termine seule après un silence qui suit la voix (voir [VoiceEnd]). */
    fun record(maxGain: Double, autoStop: Boolean, onLevel: (Double, Int) -> Unit, done: (VoiceClip?) -> Unit): Task {
        val task = Task()
        worker.execute {
            if (!task.cancelled) {
                val clip = try { capture(task, maxGain, autoStop, onLevel) } catch (_: Exception) { null }
                task.post { done(clip) }
            }
        }
        return task
    }

    /** 16 kHz suffit pour la voix ; certains pilotes Android 6 n'acceptent que 44,1 ou 48 kHz. */
    private fun openMicrophone(task: Task): AudioRecord? {
        for (rate in intArrayOf(16000, 44100, 48000)) {
            if (task.stopping) return null
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            var candidate: AudioRecord? = null
            try {
                val mic = AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, rate / 5))
                candidate = mic
                if (mic.state == AudioRecord.STATE_INITIALIZED) {
                    mic.startRecording()
                    if (mic.recordingState == AudioRecord.RECORDSTATE_RECORDING) return mic
                }
            } catch (_: Exception) {
                // Essayer la fréquence suivante si ce pilote ne prend pas celle-ci.
            }
            runCatching { candidate?.release() }
        }
        return null
    }

    private fun capture(task: Task, maxGain: Double, autoStop: Boolean, onLevel: (Double, Int) -> Unit): VoiceClip? {
        val mic = openMicrophone(task) ?: return null
        val rate: Int
        var samples: ShortArray
        var count = 0
        try {
            rate = mic.sampleRate
            if (rate !in 16000..48000) return null
            val limit = rate * MAX_SECONDS
            samples = ShortArray(rate * CHUNK_SECONDS)
            // Lecture non bloquante : l'arrêt, aussi quand Android reprend le micro, reste réactif.
            val start = SystemClock.elapsedRealtime()
            var lastSample = start
            var lastMeter = start
            var peak = 0
            val end = if (autoStop) VoiceEnd(rate) else null
            while (!task.stopping && count < limit) {
                val now = SystemClock.elapsedRealtime()
                if (now - start >= (MAX_SECONDS + 1) * 1000L) break
                if (count == samples.size) samples = samples.copyOf(minOf(limit, samples.size + rate * CHUNK_SECONDS))
                val n = mic.read(samples, count, minOf(rate / 20, samples.size - count), AudioRecord.READ_NON_BLOCKING)
                if (n < 0 || (n == 0 && now - lastSample > 1500)) return null
                if (n > 0) {
                    lastSample = now
                    for (i in count until count + n) peak = maxOf(peak, abs(samples[i].toInt()))
                    val ended = end?.add(samples, count, n) == true
                    count += n
                    if (ended) {
                        // La parole est finie : le silence qui l'a montré n'est pas envoyé, sauf une demi-seconde.
                        count = maxOf(rate / 2, count - rate * (VoiceEnd.SILENCE_MS - 500) / 1000)
                        break
                    }
                }
                if (now - lastMeter >= 100) {
                    val seconds = count.toDouble() / rate
                    val level = peak
                    task.post { onLevel(seconds, level) }
                    lastMeter = now
                    peak = 0
                }
                if (n == 0) Thread.sleep(10)
            }
        } finally {
            runCatching { mic.stop() }
            mic.release()
        }
        if (task.cancelled || count < rate / 4) return null
        // Un pilote qui n'enregistre qu'à 44,1 ou 48 kHz : la prise part à 16 kHz, trois fois plus légère.
        if (rate > VoicePcm.SPEECH_RATE) {
            val light = VoicePcm.downsample(samples, count, rate)
            return VoicePcm.normalize(light, light.size, VoicePcm.SPEECH_RATE, maxGain)
        }
        return VoicePcm.normalize(samples, count, rate, maxGain)
    }

    fun play(clip: VoiceClip, done: (Boolean) -> Unit): Task {
        val task = Task()
        worker.execute {
            if (!task.cancelled) {
                val ok = try { playback(task, clip) } catch (_: Exception) { false }
                task.post { done(ok) }
            }
        }
        return task
    }

    @Suppress("DEPRECATION")
    private fun playback(task: Task, clip: VoiceClip): Boolean {
        // Un petit tampon de sortie, même à 48 kHz ; la prise reste en mémoire.
        val rate = clip.sampleRate
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val track = AudioTrack(AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, rate / 5), AudioTrack.MODE_STREAM)
        try {
            if (track.state != AudioTrack.STATE_INITIALIZED || task.stopping) return false
            track.play()
            val until = SystemClock.elapsedRealtime() + (clip.seconds * 1000).toLong() + 2000L
            var offset = 0
            while (!task.stopping && SystemClock.elapsedRealtime() < until) {
                if (offset < clip.samples.size) {
                    val n = track.write(clip.samples, offset, minOf(rate / 20, clip.samples.size - offset),
                        AudioTrack.WRITE_NON_BLOCKING)
                    if (n < 0) return false
                    offset += n
                    if (n > 0) continue
                } else if (track.playbackHeadPosition >= clip.samples.size) {
                    return true
                }
                Thread.sleep(10)
            }
            return false
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }
}
