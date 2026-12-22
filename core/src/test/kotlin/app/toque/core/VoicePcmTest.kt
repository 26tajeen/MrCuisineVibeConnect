package app.toque.core

import app.toque.core.voice.VoicePcm
import org.junit.Assert.*
import org.junit.Test

class VoicePcmTest {
    @Test fun quietSpeechIsAmplifiedWithHeadroomAndWithoutChangingItsShape() {
        val samples = shortArrayOf(-3000, 0, 1500, 3000, Short.MIN_VALUE)
        val clip = VoicePcm.normalize(samples, 4, 16000)
        assertEquals(3000, clip.inputPeak)
        assertEquals(VoicePcm.TARGET_PEAK, clip.outputPeak)
        assertArrayEquals(shortArrayOf(-26214, 0, 13107, 26214), clip.samples)
        assertEquals(-3000, samples[0].toInt())
        assertEquals(4.0 / 16000, clip.seconds, 0.000001)
        assertFalse(clip.quiet)
    }

    /** Une prise à 48 ou 44,1 kHz part à 16 kHz : la moyenne de chaque intervalle, la même durée. */
    @Test fun aHighRateRecordingIsBroughtDownToSixteenKilohertz() {
        assertArrayEquals(shortArrayOf(200, -300), VoicePcm.downsample(shortArrayOf(100, 200, 300, -300, -300, -300, 9), 6, 48000))
        // Une seconde à 44,1 kHz : 16 000 échantillons, et un niveau constant reste ce niveau.
        val second = VoicePcm.downsample(ShortArray(44100) { 1000 }, 44100, 44100)
        assertEquals(16000, second.size)
        assertTrue(second.all { it.toInt() == 1000 })
        // Une minute à 48 kHz : une minute à 16 kHz, trois fois plus légère.
        assertEquals(60 * 16000, VoicePcm.downsample(ShortArray(60 * 48000), 60 * 48000, 48000).size)
        // Déjà à 16 kHz : inchangée, sans la fin inutilisée du tampon.
        assertArrayEquals(shortArrayOf(1, 2), VoicePcm.downsample(shortArrayOf(1, 2, 3), 2, 16000))
        assertEquals(0, VoicePcm.downsample(ShortArray(4), 0, 48000).size)
    }

    @Test fun gainIsBoundedForVerySoftSpeech() {
        val clip = VoicePcm.normalize(shortArrayOf(200, -400), 2, 16000)
        assertEquals(VoicePcm.MAX_GAIN, clip.gain, 0.0)
        assertArrayEquals(shortArrayOf(3200, -6400), clip.samples)
    }

    @Test fun silenceAndVeryLowNoiseAreNotAmplified() {
        for (samples in listOf(ShortArray(4), shortArrayOf(0, -127, 100))) {
            val clip = VoicePcm.normalize(samples, samples.size, 16000)
            assertTrue(clip.quiet)
            assertEquals(1.0, clip.gain, 0.0)
            assertArrayEquals(samples, clip.samples)
        }
    }

    @Test fun loudInputIncludingTheNegativePcmLimitIsAttenuated() {
        val clip = VoicePcm.normalize(shortArrayOf(Short.MIN_VALUE, Short.MAX_VALUE), 2, 48000)
        assertEquals(32768, clip.inputPeak)
        assertEquals(VoicePcm.TARGET_PEAK, clip.outputPeak)
        assertTrue(clip.gain < 1.0)
        assertEquals(0, VoicePcm.dbfs(32768))
        assertEquals(-6, VoicePcm.dbfs(16384))
    }

    /** Un signal d'essai : bruit de fond d'amplitude [noise], voix d'amplitude [voice] sur les tranches données (en dixièmes de seconde). */
    private fun signal(tenths: Int, noise: Int, voice: Int, rate: Int = 16000, spoken: (Int) -> Boolean): ShortArray {
        val random = java.util.Random(7)
        return ShortArray(tenths * rate / 10) { i ->
            val t = i / (rate / 10)
            val amplitude = if (spoken(t)) voice else noise
            (kotlin.math.sin(i * 0.2) * amplitude + (random.nextInt(2 * noise + 1) - noise)).toInt().toShort()
        }
    }

    /** Nombre de dixièmes de seconde avant la fin détectée, par paquets de 50 ms comme le micro ; -1 sans fin. */
    private fun endOf(samples: ShortArray, rate: Int = 16000): Int {
        val end = app.toque.core.voice.VoiceEnd(rate)
        val chunk = rate / 20
        var at = 0
        while (at < samples.size) {
            val n = minOf(chunk, samples.size - at)
            if (end.add(samples, at, n)) return (at + n) / (rate / 10)
            at += n
        }
        return -1
    }

    @Test fun recordingEndsAfterTheSilenceThatFollowsSpeech() {
        val silence = app.toque.core.voice.VoiceEnd.SILENCE_MS / 100
        assertEquals(50, silence)
        // Une demi-seconde de calme, deux secondes de voix, puis le silence : fin cinq secondes après la voix.
        assertEquals(25 + silence, endOf(signal(120, 20, 3000) { it in 5 until 25 }))
        // La voix dès l'ouverture du micro, sans calme avant.
        assertEquals(20 + silence, endOf(signal(120, 20, 3000) { it < 20 }))
        // Un micro peu sensible et une voix faible : les niveaux se comparent entre eux, sans seuil fixe.
        assertEquals(30 + silence, endOf(signal(120, 3, 60) { it in 10 until 30 }))
        // Autre fréquence d'échantillonnage du pilote.
        assertEquals(25 + silence, endOf(signal(120, 20, 3000, 48000) { it in 5 until 25 }, 48000))
    }

    @Test fun aPauseWhileThinkingDoesNotEndTheRecording() {
        val silence = app.toque.core.voice.VoiceEnd.SILENCE_MS / 100
        // Quatre secondes de pause entre deux morceaux de phrase : la prise continue, et finit après le second.
        assertEquals(75 + silence, endOf(signal(150, 20, 3000) { it in 5 until 20 || it in 60 until 75 }))
        // Parole continue : rien ne s'arrête avant la durée maximale.
        assertEquals(-1, endOf(signal(150, 20, 3000) { it >= 3 }))
        // Une voix qui s'arrête moins de cinq secondes avant la durée maximale : la durée maximale décide.
        assertEquals(-1, endOf(signal(150, 20, 3000) { it in 5 until 110 }))
    }

    @Test fun withoutClearSpeechNothingIsDecided() {
        // Silence, bruit de fond seul, ou une voix qui ne sort pas du bruit : l'appui ou la durée maximale décident.
        assertEquals(-1, endOf(ShortArray(16000 * 10)))
        assertEquals(-1, endOf(signal(100, 400, 400) { false }))
        assertEquals(-1, endOf(signal(100, 400, 700) { it in 10 until 30 }))
        // Un choc isolé (couvercle posé) n'est pas de la voix.
        assertEquals(-1, endOf(signal(100, 20, 20000) { it == 12 }))
    }
}
