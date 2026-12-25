package com.s20fe.neondrift

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

class SoundEngine {
    private val sampleRate = 44100

    private fun playTone(
        durationMs: Int,
        waveGenerator: (timeSec: Double, progress: Double) -> Double
    ) {
        thread(start = true) {
            val numSamples = (sampleRate * (durationMs / 1000.0)).toInt()
            val buffer = ShortArray(numSamples)

            for (i in 0 until numSamples) {
                val t = i.toDouble() / sampleRate
                val progress = i.toDouble() / numSamples
                val sample = waveGenerator(t, progress).coerceIn(-1.0, 1.0)
                buffer[i] = (sample * Short.MAX_VALUE * 0.45).toInt().toShort()
            }

            val audioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(buffer.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()

            audioTrack.write(buffer, 0, buffer.size)
            audioTrack.play()

            Thread.sleep(durationMs.toLong() + 30)
            audioTrack.release()
        }
    }

    // Nada naik cepat saat mengambil energy orb
    fun playOrbPickup() {
        playTone(140) { t, progress ->
            val freq = 520.0 + (780.0 * progress)
            val env = exp(-4.0 * progress)
            sin(2.0 * PI * freq * t) * env
        }
    }

    // Efek klik/blip halus saat mulai boost atau kalibrasi
    fun playClick() {
        playTone(60) { t, progress ->
            val freq = 880.0 - (300.0 * progress)
            val env = exp(-6.0 * progress)
            sin(2.0 * PI * freq * t) * env
        }
    }

    // Efek ledakan white noise + bass drop saat game over
    fun playExplosion() {
        playTone(420) { t, progress ->
            val noise = (Random.nextDouble() * 2.0 - 1.0) * 0.65
            val bassFreq = 130.0 * (1.0 - progress * 0.7)
            val bass = sin(2.0 * PI * bassFreq * t) * 0.85
            val env = exp(-4.5 * progress)
            (noise + bass) * env
        }
    }
}
