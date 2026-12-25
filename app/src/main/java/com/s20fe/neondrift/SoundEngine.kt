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
    @Volatile private var isBgmPlaying = false
    private var bgmThread: Thread? = null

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
                buffer[i] = (sample * Short.MAX_VALUE * 0.4).toInt().toShort()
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

    fun startBgm() {
        if (isBgmPlaying) return
        isBgmPlaying = true

        bgmThread = thread(start = true) {
            // Progresi chord santai ala city builder (C - Am - F - G)
            val bassNotes = doubleArrayOf(130.81, 110.00, 87.31, 98.00)
            val arpNotes = arrayOf(
                doubleArrayOf(261.63, 329.63, 392.00, 523.25),
                doubleArrayOf(220.00, 261.63, 329.63, 440.00),
                doubleArrayOf(174.61, 220.00, 261.63, 349.23),
                doubleArrayOf(196.00, 246.94, 293.66, 392.00)
            )
            val stepMs = 450
            val samplesPerStep = (sampleRate * (stepMs / 1000.0)).toInt()
            val buffer = ShortArray(samplesPerStep)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samplesPerStep * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            track.play()
            var stepIndex = 0
            while (isBgmPlaying) {
                val chordIdx = (stepIndex / 4) % bassNotes.size
                val noteIdx = stepIndex % 4
                val bassFreq = bassNotes[chordIdx]
                val arpFreq = arpNotes[chordIdx][noteIdx]

                for (i in 0 until samplesPerStep) {
                    val t = i.toDouble() / sampleRate
                    val env = exp(-3.2 * (i.toDouble() / samplesPerStep))
                    val bass = sin(2.0 * PI * bassFreq * t) * 0.25
                    val arp = sin(2.0 * PI * arpFreq * t) * 0.16 * env
                    val sample = (bass + arp).coerceIn(-1.0, 1.0)
                    buffer[i] = (sample * Short.MAX_VALUE * 0.35).toInt().toShort()
                }
                track.write(buffer, 0, buffer.size)
                stepIndex++
            }
            track.stop()
            track.release()
        }
    }

    fun stopBgm() {
        isBgmPlaying = false
        try {
            bgmThread?.join(500)
        } catch (_: InterruptedException) {}
        bgmThread = null
    }

    fun playOrbPickup() {
        playTone(140) { t, progress ->
            val freq = 520.0 + (780.0 * progress)
            val env = exp(-4.0 * progress)
            sin(2.0 * PI * freq * t) * env
        }
    }

    fun playClick() {
        playTone(60) { t, progress ->
            val freq = 880.0 - (300.0 * progress)
            val env = exp(-6.0 * progress)
            sin(2.0 * PI * freq * t) * env
        }
    }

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
