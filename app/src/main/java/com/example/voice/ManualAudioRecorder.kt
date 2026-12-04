package com.example.voice

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

data class RecordedAudio(
    val bytes: ByteArray,
    val mimeType: String = "audio/mp4",
    val durationMs: Long
)

sealed interface AudioRecordingState {
    data object Idle : AudioRecordingState
    data class Recording(
        val elapsedSeconds: Int = 0,
        val rmsLevel: Float = 0.1f
    ) : AudioRecordingState
    data class Error(val message: String) : AudioRecordingState
}

/**
 * 100% operator-controlled audio recorder using Android [MediaRecorder] (AAC-LC in MP4).
 *
 * Unlike Android [android.speech.SpeechRecognizer] — which enforces OS-level silence cutoffs
 * and mishears anime/movie/TV titles — this recorder NEVER stops on silence. It keeps capturing
 * cleanly while the user pauses to think and only stops when the operator explicitly taps STOP
 * via [stopAndCollect] (or discards via [cancel]).
 *
 * Recorded audio bytes are then sent directly to Gemini via Firebase AI Logic multimodal input.
 */
class ManualAudioRecorder(
    private val context: Context
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaRecorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var startedAtMs: Long = 0L
    private var isRecording = false

    private val _state = MutableStateFlow<AudioRecordingState>(AudioRecordingState.Idle)
    val state: StateFlow<AudioRecordingState> = _state.asStateFlow()

    private val meterRunnable = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val recorder = mediaRecorder ?: return
            val amp = try {
                recorder.maxAmplitude
            } catch (_: Exception) {
                0
            }
            val normalized = (amp / 14_000f).coerceIn(0.06f, 1f)
            val elapsedSec = ((System.currentTimeMillis() - startedAtMs) / 1000L).toInt().coerceAtLeast(0)
            _state.value = AudioRecordingState.Recording(
                elapsedSeconds = elapsedSec,
                rmsLevel = normalized
            )
            // Safety cap at 3 minutes (~720 KB at 32kbps, well within Gemini 20MB inline limit)
            if (elapsedSec >= MAX_RECORDING_SECONDS) {
                return
            }
            mainHandler.postDelayed(this, METER_POLL_MS)
        }
    }

    fun startRecording(): Boolean {
        if (isRecording) return true
        releaseRecorderOnly(deleteFile = true)

        val tempFile = try {
            File(context.cacheDir, "koma_voice_${System.currentTimeMillis()}.m4a")
        } catch (e: Exception) {
            Log.e(TAG, "Cannot create temp audio file", e)
            _state.value = AudioRecordingState.Error("Impossibile preparare il microfono.")
            return false
        }

        val recorder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(context.applicationContext)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed creating MediaRecorder", e)
            _state.value = AudioRecordingState.Error("Microfono non disponibile su questo dispositivo.")
            return false
        }

        return try {
            recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            recorder.setAudioChannels(1)
            recorder.setAudioSamplingRate(16_000)
            recorder.setAudioEncodingBitRate(32_000)
            recorder.setOutputFile(tempFile.absolutePath)
            recorder.prepare()
            recorder.start()

            mediaRecorder = recorder
            outputFile = tempFile
            startedAtMs = System.currentTimeMillis()
            isRecording = true
            _state.value = AudioRecordingState.Recording(elapsedSeconds = 0, rmsLevel = 0.14f)
            mainHandler.postDelayed(meterRunnable, METER_POLL_MS)
            true
        } catch (e: Exception) {
            Log.e(TAG, "MediaRecorder start failed", e)
            try {
                recorder.release()
            } catch (_: Exception) {
            }
            tempFile.delete()
            isRecording = false
            mediaRecorder = null
            outputFile = null
            _state.value = AudioRecordingState.Error(
                "Impossibile avviare la registrazione audio. Controlla il permesso microfono o scrivi il messaggio."
            )
            false
        }
    }

    /**
     * Manually stops recording and returns the captured M4A audio bytes.
     * Never called automatically on silence — strictly triggered by operator action.
     */
    fun stopAndCollect(): RecordedAudio? {
        if (!isRecording) {
            _state.value = AudioRecordingState.Idle
            return null
        }

        isRecording = false
        mainHandler.removeCallbacks(meterRunnable)
        val durationMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0L)
        val file = outputFile
        val recorder = mediaRecorder
        mediaRecorder = null
        outputFile = null

        try {
            recorder?.stop()
        } catch (e: Exception) {
            Log.w(TAG, "MediaRecorder stop threw (likely very short tap): ${e.message}")
        } finally {
            try {
                recorder?.release()
            } catch (_: Exception) {
            }
        }

        val bytes = try {
            if (file != null && file.exists() && file.length() > MIN_VALID_AUDIO_BYTES) {
                file.readBytes()
            } else {
                null
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading recorded audio bytes", e)
            null
        } finally {
            file?.delete()
        }

        if (bytes == null || durationMs < MIN_DURATION_MS) {
            _state.value = AudioRecordingState.Error(
                "Registrazione troppo breve. Tocca il cerchio, parla con calma e premi di nuovo quando hai finito."
            )
            return null
        }

        _state.value = AudioRecordingState.Idle
        return RecordedAudio(
            bytes = bytes,
            mimeType = "audio/mp4",
            durationMs = durationMs
        )
    }

    fun cancel() {
        isRecording = false
        mainHandler.removeCallbacks(meterRunnable)
        releaseRecorderOnly(deleteFile = true)
        _state.value = AudioRecordingState.Idle
    }

    fun resetError() {
        if (_state.value is AudioRecordingState.Error) {
            _state.value = AudioRecordingState.Idle
        }
    }

    fun release() {
        cancel()
    }

    private fun releaseRecorderOnly(deleteFile: Boolean) {
        val recorder = mediaRecorder
        mediaRecorder = null
        if (recorder != null) {
            try {
                recorder.stop()
            } catch (_: Exception) {
            }
            try {
                recorder.release()
            } catch (_: Exception) {
            }
        }
        val file = outputFile
        outputFile = null
        if (deleteFile) {
            try {
                file?.delete()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        private const val TAG = "ManualAudioRecorder"
        private const val METER_POLL_MS = 65L
        private const val MIN_DURATION_MS = 350L
        private const val MIN_VALID_AUDIO_BYTES = 512L
        private const val MAX_RECORDING_SECONDS = 180

        fun formatTimer(seconds: Int): String {
            val mins = seconds / 60
            val secs = seconds % 60
            return "%02d:%02d".format(mins, secs)
        }
    }
}
