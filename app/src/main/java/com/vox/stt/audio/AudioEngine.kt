package com.vox.stt.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Zero-allocation 16 kHz mono PCM recorder with real-time energy VAD phrase segmentation.
 *
 * When phrase streaming is enabled, completed phrases (detected on natural ~650ms pauses
 * or at 12s max length) are emitted immediately so Whisper decodes them in parallel while
 * the user keeps speaking — making stop-to-result feel instant even with Whisper Turbo.
 */
class AudioEngine {

    companion object {
        const val SAMPLE_RATE = 16_000
        const val WAVEFORM_BARS = 36
        private const val INITIAL_CAPACITY = SAMPLE_RATE * 16
        private const val MAX_SAMPLES = SAMPLE_RATE * 60 * 10
        private const val INV_SHORT_MAX = 1f / 32768f

        // VAD phrase segmentation tuning
        private const val SPEECH_RMS_THRESHOLD = 0.016f
        private const val MIN_PHRASE_SPEECH_MS = 900L
        private const val PAUSE_COMMIT_MS = 650L
        private const val MAX_PHRASE_SAMPLES = SAMPLE_RATE * 12 // 12s max before force-emit
    }

    private val lock = Any()
    private var pcmBuffer = FloatArray(INITIAL_CAPACITY)
    private var sampleCount = 0

    private val waveLock = Any()
    private val waveRing = FloatArray(WAVEFORM_BARS)

    @Volatile
    private var isRecording = false
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    @Volatile
    var latestAmplitude: Float = 0f
        private set

    private val _elapsedMs = MutableStateFlow(0L)
    val elapsedMs: StateFlow<Long> = _elapsedMs.asStateFlow()

    fun readWaveform(dest: FloatArray) {
        synchronized(waveLock) {
            val len = min(dest.size, WAVEFORM_BARS)
            System.arraycopy(waveRing, 0, dest, 0, len)
        }
    }

    @SuppressLint("MissingPermission")
    fun start(
        enablePhraseStreaming: Boolean = true,
        onPhraseReady: ((FloatArray) -> Unit)? = null,
        onAudioChunk: ((FloatArray) -> Unit)? = null
    ): Boolean {
        if (isRecording) return true

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) return false

        val bufferBytes = max(minBuf * 2, SAMPLE_RATE / 4 * 2)
        val recorder = createRecorder(MediaRecorder.AudioSource.VOICE_RECOGNITION, bufferBytes)
            ?: createRecorder(MediaRecorder.AudioSource.MIC, bufferBytes)
            ?: return false

        synchronized(lock) {
            sampleCount = 0
            if (pcmBuffer.size > SAMPLE_RATE * 60) {
                pcmBuffer = FloatArray(INITIAL_CAPACITY)
            }
        }
        synchronized(waveLock) {
            waveRing.fill(0f)
        }

        latestAmplitude = 0f
        _elapsedMs.value = 0L

        audioRecord = recorder
        isRecording = true
        recorder.startRecording()

        val startTime = System.nanoTime()
        recordThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val readChunk = ShortArray(512) // 32ms per read
            var smoothedAmp = 0f
            var lastTimerEmit = 0L

            // VAD phrase state
            var speechMsInPhrase = 0L
            var silenceMsAfterSpeech = 0L
            var hasSpeech = false

            while (isRecording) {
                val read = recorder.read(readChunk, 0, readChunk.size, AudioRecord.READ_BLOCKING)
                if (read <= 0) continue

                val chunkMs = (read * 1000L) / SAMPLE_RATE
                val floatChunk = if (onAudioChunk != null) FloatArray(read) else null
                var sumSq = 0.0
                var currentLen: Int

                synchronized(lock) {
                    if (onAudioChunk != null) {
                        for (i in 0 until read) {
                            val f = readChunk[i] * INV_SHORT_MAX
                            floatChunk!![i] = f
                            sumSq += f * f
                        }
                        currentLen = 0
                    } else {
                        if (sampleCount + read <= MAX_SAMPLES) {
                            ensureCapacityLocked(sampleCount + read)
                            val dest = pcmBuffer
                            var idx = sampleCount
                            for (i in 0 until read) {
                                val f = readChunk[i] * INV_SHORT_MAX
                                dest[idx++] = f
                                sumSq += f * f
                            }
                            sampleCount = idx
                        }
                        currentLen = sampleCount
                    }
                }

                if (floatChunk != null) {
                    onAudioChunk?.invoke(floatChunk)
                }

                val rms = sqrt(sumSq / read).toFloat()
                val target = (rms * 6.0f).coerceIn(0f, 1f)
                smoothedAmp = if (target > smoothedAmp) {
                    smoothedAmp * 0.35f + target * 0.65f
                } else {
                    smoothedAmp * 0.72f + target * 0.28f
                }
                latestAmplitude = smoothedAmp

                synchronized(waveLock) {
                    System.arraycopy(waveRing, 1, waveRing, 0, WAVEFORM_BARS - 1)
                    waveRing[WAVEFORM_BARS - 1] = smoothedAmp
                }

                // Real-time VAD phrase segmentation
                if (enablePhraseStreaming && onPhraseReady != null) {
                    if (rms >= SPEECH_RMS_THRESHOLD) {
                        hasSpeech = true
                        speechMsInPhrase += chunkMs
                        silenceMsAfterSpeech = 0L
                    } else if (hasSpeech) {
                        silenceMsAfterSpeech += chunkMs
                    }

                    val pauseTriggered = hasSpeech &&
                        speechMsInPhrase >= MIN_PHRASE_SPEECH_MS &&
                        silenceMsAfterSpeech >= PAUSE_COMMIT_MS
                    val maxLenTriggered = hasSpeech && currentLen >= MAX_PHRASE_SAMPLES

                    if (pauseTriggered || maxLenTriggered) {
                        val phrase = synchronized(lock) {
                            val out = FloatArray(sampleCount)
                            System.arraycopy(pcmBuffer, 0, out, 0, sampleCount)
                            sampleCount = 0
                            out
                        }
                        hasSpeech = false
                        speechMsInPhrase = 0L
                        silenceMsAfterSpeech = 0L
                        if (phrase.size >= SAMPLE_RATE / 3) {
                            onPhraseReady(phrase)
                        }
                    } else if (!hasSpeech && currentLen > SAMPLE_RATE * 2) {
                        // Drop old pure-silence lead-in so buffer stays lean
                        synchronized(lock) {
                            val keep = SAMPLE_RATE / 4 // keep 250ms pre-roll
                            if (sampleCount > keep) {
                                System.arraycopy(pcmBuffer, sampleCount - keep, pcmBuffer, 0, keep)
                                sampleCount = keep
                            }
                        }
                    }
                }

                val now = System.nanoTime()
                if (now - lastTimerEmit >= 100_000_000L) {
                    lastTimerEmit = now
                    _elapsedMs.value = (now - startTime) / 1_000_000L
                }
            }
        }, "VoxAudioCapture").apply { start() }

        return true
    }

    /** Returns a copy of the current active phrase buffer without stopping or clearing it. */
    fun snapshotCurrentPhrase(): FloatArray {
        synchronized(lock) {
            if (sampleCount == 0) return FloatArray(0)
            val out = FloatArray(sampleCount)
            System.arraycopy(pcmBuffer, 0, out, 0, sampleCount)
            return out
        }
    }

    /** Stops recording and returns any remaining undecoded PCM tail. */
    fun stop(): FloatArray {
        isRecording = false
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        try {
            recordThread?.join(400)
        } catch (_: InterruptedException) {
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        recordThread = null
        latestAmplitude = 0f

        synchronized(lock) {
            val out = FloatArray(sampleCount)
            System.arraycopy(pcmBuffer, 0, out, 0, sampleCount)
            sampleCount = 0
            return out
        }
    }

    @SuppressLint("MissingPermission")
    private fun createRecorder(source: Int, bufferBytes: Int): AudioRecord? {
        return try {
            val r = AudioRecord(
                source,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
            if (r.state == AudioRecord.STATE_INITIALIZED) r else {
                r.release()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun ensureCapacityLocked(needed: Int) {
        if (needed <= pcmBuffer.size) return
        var newCap = pcmBuffer.size
        while (newCap < needed) newCap *= 2
        pcmBuffer = pcmBuffer.copyOf(min(newCap, MAX_SAMPLES))
    }

    fun trimSilence(samples: FloatArray, threshold: Float = 0.012f, padMs: Int = 180): FloatArray {
        if (samples.isEmpty()) return samples
        val frameSize = SAMPLE_RATE / 50
        val padSamples = (SAMPLE_RATE * padMs) / 1000

        var startIdx = -1
        var endIdx = -1

        var i = 0
        while (i < samples.size) {
            val end = min(i + frameSize, samples.size)
            var peak = 0f
            for (j in i until end) {
                val a = abs(samples[j])
                if (a > peak) peak = a
            }
            if (peak >= threshold) {
                if (startIdx == -1) startIdx = i
                endIdx = end
            }
            i += frameSize
        }

        if (startIdx == -1 || endIdx <= startIdx) return FloatArray(0)
        val from = max(0, startIdx - padSamples)
        val to = min(samples.size, endIdx + padSamples)
        return samples.copyOfRange(from, to)
    }

    fun splitIntoWhisperWindows(samples: FloatArray, maxWindowSec: Int = 28): List<FloatArray> {
        val maxLen = maxWindowSec * SAMPLE_RATE
        if (samples.size <= maxLen) return listOf(samples)

        val chunks = ArrayList<FloatArray>()
        var offset = 0
        val searchBack = 5 * SAMPLE_RATE
        val step = SAMPLE_RATE / 10

        while (offset < samples.size) {
            val remaining = samples.size - offset
            if (remaining <= maxLen) {
                chunks.add(samples.copyOfRange(offset, samples.size))
                break
            }

            val windowEnd = offset + maxLen
            val searchStart = max(offset + maxLen - searchBack, offset + SAMPLE_RATE * 10)
            var bestCut = windowEnd
            var lowestEnergy = Float.MAX_VALUE

            var pos = searchStart
            while (pos + step <= windowEnd) {
                var energy = 0f
                for (k in pos until pos + step) {
                    energy += abs(samples[k])
                }
                if (energy < lowestEnergy) {
                    lowestEnergy = energy
                    bestCut = pos + step / 2
                }
                pos += step
            }

            chunks.add(samples.copyOfRange(offset, bestCut))
            offset = bestCut
        }
        return chunks
    }
}
