package app.toque.core.voice

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Une prise mono PCM 16 bits, prête à écouter ou à transcrire. */
class VoiceClip(
    val samples: ShortArray,
    val sampleRate: Int,
    val inputPeak: Int,
    val outputPeak: Int,
    val gain: Double,
) {
    val seconds: Double get() = samples.size.toDouble() / sampleRate
    val gainDb: Int get() = (20 * log10(gain)).roundToInt()
    val quiet: Boolean get() = inputPeak < VoicePcm.MIN_PEAK
}

object VoicePcm {
    // Marge de 2 dB environ, amplification au plus ×16 (+24 dB).
    const val TARGET_PEAK = 26_214
    const val MAX_GAIN = 16.0
    const val MIN_PEAK = 128

    fun peak(samples: ShortArray, count: Int = samples.size): Int {
        var maximum = 0
        for (i in 0 until count) maximum = maxOf(maximum, abs(samples[i].toInt()))
        return maximum
    }

    /** Fréquence envoyée à la transcription : suffisante pour la voix, trois fois moins d'octets qu'à 48 kHz. */
    const val SPEECH_RATE = 16_000

    /**
     * Les [count] premiers échantillons ramenés de [rate] à [target] Hz : chaque échantillon rendu est la
     * moyenne de l'intervalle qu'il remplace (filtre simple, assez pour la voix). Sans changement si [rate]
     * ne dépasse pas [target].
     */
    fun downsample(samples: ShortArray, count: Int, rate: Int, target: Int = SPEECH_RATE): ShortArray {
        require(count in 0..samples.size && rate > 0 && target > 0)
        if (rate <= target) return samples.copyOf(count)
        val out = ShortArray((count.toLong() * target / rate).toInt())
        for (i in out.indices) {
            val from = (i.toLong() * rate / target).toInt()
            val to = minOf(count, maxOf(from + 1, ((i + 1).toLong() * rate / target).toInt()))
            var sum = 0
            for (j in from until to) sum += samples[j]
            out[i] = (sum / (to - from)).toShort()
        }
        return out
    }

    fun dbfs(peak: Int): Int = (20 * log10(maxOf(1, peak) / 32768.0)).roundToInt()

    /**
     * Un gain constant sur toute la prise conserve la dynamique de la voix.
     * La crête de l'ensemble fixe ce gain (pas de saturation numérique) ; une prise
     * quasi silencieuse n'est pas amplifiée. [count] exclut la fin inutilisée du tampon.
     */
    fun normalize(samples: ShortArray, count: Int, sampleRate: Int, maxGain: Double = MAX_GAIN): VoiceClip {
        require(count in 1..samples.size && sampleRate > 0)
        require(maxGain in 1.0..32.0)
        val inputPeak = peak(samples, count)
        val gain = if (inputPeak < MIN_PEAK) 1.0 else minOf(maxGain, TARGET_PEAK.toDouble() / inputPeak)
        val out = ShortArray(count) { i ->
            (samples[i] * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return VoiceClip(out, sampleRate, inputPeak, peak(out), gain)
    }
}

/**
 * Fin de parole : une fois la voix entendue, [SILENCE_MS] de silence terminent la prise, sans appui.
 * Le niveau se mesure par tranches de 100 ms (valeur efficace) et se compare au bruit de fond et à la
 * voix de cette prise : aucun seuil fixe, le micro du robot est peu sensible. Sans voix nette au-dessus
 * du bruit (hotte, pièce bruyante), rien n'est décidé : l'appui ou la durée maximale terminent la prise.
 */
class VoiceEnd(sampleRate: Int) {
    private val window = maxOf(1, sampleRate / 10)
    private val levels = ArrayList<Double>()
    private var sum = 0.0
    private var filled = 0

    /** Ajoute [count] échantillons à partir de [from] ; vrai dès que la parole est finie. */
    fun add(samples: ShortArray, from: Int, count: Int): Boolean {
        for (i in from until from + count) {
            val v = samples[i].toDouble()
            sum += v * v
            if (++filled == window) {
                levels += sqrt(sum / window)
                sum = 0.0
                filled = 0
            }
        }
        return ended
    }

    val ended: Boolean get() {
        // Les deux premières tranches (ouverture du micro) ne comptent pas.
        if (levels.size < 2 + VOICED + SILENT) return false
        val heard = levels.subList(2, levels.size)
        val sorted = heard.sorted()
        val noise = maxOf(1.0, sorted[sorted.size / 10])
        // La deuxième tranche la plus forte : un choc isolé ne passe pas pour de la voix.
        val speech = sorted[sorted.size - 2]
        if (speech < noise * CLEAR) return false
        val threshold = maxOf(noise * 2.5, speech * 0.15)
        if (heard.count { it > threshold } < VOICED) return false
        return heard.takeLast(SILENT).all { it <= threshold }
    }

    companion object {
        /** Cinq secondes : le temps de chercher ses mots sans que la prise s'arrête (demande du 21/12/2026). */
        const val SILENCE_MS = 5000
        private const val SILENT = SILENCE_MS / 100
        private const val VOICED = 3
        private const val CLEAR = 4.0
    }
}
