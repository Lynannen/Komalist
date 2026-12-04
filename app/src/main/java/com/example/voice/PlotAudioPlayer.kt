package com.example.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight Android audio player for Gemini TTS neural audio payloads.
 * Supports both raw 16-bit PCM (`audio/L16;codec=pcm;rate=24000`) via [AudioTrack]
 * and container formats (WAV/MP3/OGG/AAC) via [MediaPlayer].
 */
class PlotAudioPlayer(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private var activeTrack: AudioTrack? = null
    private var activeMediaPlayer: MediaPlayer? = null
    private var tempFile: File? = null
    private val isStopping = AtomicBoolean(false)

    fun play(
        audioBytes: ByteArray,
        mimeType: String,
        onFinished: () -> Unit,
        onError: (String) -> Unit
    ) {
        stop()
        if (audioBytes.isEmpty()) {
            onError("Audio vuoto.")
            return
        }
        isStopping.set(false)

        val lowerMime = mimeType.lowercase()
        val isRawPcm = "l16" in lowerMime || "pcm" in lowerMime || lowerMime.isBlank()

        if (isRawPcm) {
            val sampleRate = parsePcmSampleRate(lowerMime)
            playRawPcm(audioBytes, sampleRate, onFinished, onError)
        } else {
            playEncodedFile(audioBytes, lowerMime, onFinished, onError)
        }
    }

    private fun playRawPcm(
        pcmBytes: ByteArray,
        sampleRateHz: Int,
        onFinished: () -> Unit,
        onError: (String) -> Unit
    ) {
        playJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRateHz,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(4096)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRateHz)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                activeTrack = track
                track.play()

                var offset = 0
                val chunkSize = 4096
                while (isActive && !isStopping.get() && offset < pcmBytes.size) {
                    val toWrite = minOf(chunkSize, pcmBytes.size - offset)
                    val written = track.write(pcmBytes, offset, toWrite)
                    if (written < 0) break
                    offset += written
                }

                if (!isStopping.get() && isActive) {
                    // Drain final buffered audio (~150ms) cleanly before releasing
                    runCatching {
                        track.stop()
                    }
                    withContext(Dispatchers.Main) { onFinished() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "PCM audio playback error", e)
                if (!isStopping.get()) {
                    withContext(Dispatchers.Main) {
                        onError(e.localizedMessage ?: "Errore riproduzione audio.")
                    }
                }
            } finally {
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.release()
                }
                if (activeTrack === track) activeTrack = null
            }
        }
    }

    private fun playEncodedFile(
        bytes: ByteArray,
        mimeType: String,
        onFinished: () -> Unit,
        onError: (String) -> Unit
    ) {
        playJob = scope.launch {
            try {
                val ext = when {
                    "wav" in mimeType -> "wav"
                    "ogg" in mimeType || "opus" in mimeType -> "ogg"
                    "mp4" in mimeType || "aac" in mimeType || "m4a" in mimeType -> "m4a"
                    else -> "mp3"
                }
                val file = File(context.cacheDir, "koma_plot_tts_${System.nanoTime()}.$ext")
                file.writeBytes(bytes)
                tempFile = file

                withContext(Dispatchers.Main) {
                    if (isStopping.get()) {
                        runCatching { file.delete() }
                        return@withContext
                    }
                    val mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(file.absolutePath)
                        setOnCompletionListener {
                            releasePlayerInternal()
                            onFinished()
                        }
                        setOnErrorListener { _, _, _ ->
                            releasePlayerInternal()
                            onError("Errore riproduzione audio.")
                            true
                        }
                        prepare()
                        start()
                    }
                    activeMediaPlayer = mp
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Encoded audio playback error", e)
                if (!isStopping.get()) {
                    withContext(Dispatchers.Main) {
                        onError(e.localizedMessage ?: "Errore riproduzione audio.")
                    }
                }
            }
        }
    }

    fun stop() {
        isStopping.set(true)
        playJob?.cancel()
        playJob = null
        runCatching {
            activeTrack?.pause()
            activeTrack?.flush()
            activeTrack?.stop()
            activeTrack?.release()
        }
        activeTrack = null
        releasePlayerInternal()
    }

    private fun releasePlayerInternal() {
        runCatching {
            activeMediaPlayer?.stop()
            activeMediaPlayer?.reset()
            activeMediaPlayer?.release()
        }
        activeMediaPlayer = null
        runCatching { tempFile?.delete() }
        tempFile = null
    }

    fun release() {
        stop()
        scope.cancel()
    }

    private fun parsePcmSampleRate(mimeType: String): Int {
        val match = Regex("""rate=(\d{4,6})""").find(mimeType)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8000, 48000) ?: 24000
    }

    private companion object {
        const val TAG = "PlotAudioPlayer"
    }
}
