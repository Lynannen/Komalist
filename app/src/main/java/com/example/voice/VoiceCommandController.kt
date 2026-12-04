package com.example.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface VoiceListeningState {
    data object Idle : VoiceListeningState
    data class Listening(
        val partialTranscript: String = "",
        val rmsLevel: Float = 0f
    ) : VoiceListeningState
    data class Error(val message: String) : VoiceListeningState
}

/**
 * Real Android SpeechRecognizer wrapper configured for Italian (it-IT) manual-stop dictation.
 *
 * Unlike default one-shot Android SpeechRecognizer sessions (which abruptly cut off and submit
 * when the user pauses for 1 second to think), this controller accumulates recognized segments
 * across thinking pauses and seamlessly keeps the microphone open until the user explicitly taps
 * STOP ("Ferma") via [stopAndSubmit] (or discards via [cancelListening]).
 */
class VoiceCommandController(
    private val context: Context,
    private val onFinalTranscript: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null

    private var isManualSessionActive = false
    private var awaitingManualFlush = false
    private val accumulatedSegments = StringBuilder()
    private var activeSegmentPartial = ""
    private var restartRunnable: Runnable? = null
    private var flushTimeoutRunnable: Runnable? = null

    private val _state = MutableStateFlow<VoiceListeningState>(VoiceListeningState.Idle)
    val state: StateFlow<VoiceListeningState> = _state.asStateFlow()

    fun startListening() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _state.value = VoiceListeningState.Error(
                "Riconoscimento vocale di sistema non disponibile. Puoi digitare il comando qui sotto."
            )
            return
        }

        cancelPendingCallbacks()
        accumulatedSegments.clear()
        activeSegmentPartial = ""
        isManualSessionActive = true
        awaitingManualFlush = false

        _state.value = VoiceListeningState.Listening(partialTranscript = "", rmsLevel = 0.1f)
        launchRecognizerSegment()
    }

    /**
     * Manually stops recording and delivers the complete accumulated transcript to [onFinalTranscript].
     * If a speech segment is currently active, briefly allows the recognizer to flush its final words
     * before dispatching, guaranteeing the user's last words are never lost.
     */
    fun stopAndSubmit() {
        if (!isManualSessionActive && !awaitingManualFlush) {
            _state.value = VoiceListeningState.Idle
            return
        }

        cancelRestartOnly()
        isManualSessionActive = false

        val recognizer = speechRecognizer
        if (recognizer != null) {
            awaitingManualFlush = true
            try {
                recognizer.stopListening()
            } catch (_: Exception) {
                finishAndDispatch(extraSegment = null)
                return
            }

            // Safety net: if Android doesn't invoke onResults/onError within 450ms, dispatch what we have.
            val timeoutTask = Runnable {
                if (awaitingManualFlush) {
                    finishAndDispatch(extraSegment = null)
                }
            }
            flushTimeoutRunnable = timeoutTask
            mainHandler.postDelayed(timeoutTask, MANUAL_FLUSH_TIMEOUT_MS)
        } else {
            finishAndDispatch(extraSegment = null)
        }
    }

    /**
     * Backward-compatible alias for stopping & cancelling without submitting (used on sheet dismiss).
     */
    fun stopListening() {
        cancelListening()
    }

    /**
     * Immediately stops recording and discards any partial dictation without submitting.
     */
    fun cancelListening() {
        isManualSessionActive = false
        awaitingManualFlush = false
        cancelPendingCallbacks()
        accumulatedSegments.clear()
        activeSegmentPartial = ""
        destroyRecognizer()
        _state.value = VoiceListeningState.Idle
    }

    fun resetError() {
        if (_state.value is VoiceListeningState.Error) {
            _state.value = VoiceListeningState.Idle
        }
    }

    fun release() {
        cancelListening()
    }

    private fun launchRecognizerSegment() {
        if (!isManualSessionActive) return
        destroyRecognizer()

        val recognizer = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to create SpeechRecognizer", e)
            isManualSessionActive = false
            _state.value = VoiceListeningState.Error(
                "Impossibile avviare il microfono. Puoi digitare il comando qui sotto."
            )
            return
        }
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (!isManualSessionActive) return
                _state.value = VoiceListeningState.Listening(
                    partialTranscript = buildCombinedTranscript(),
                    rmsLevel = 0.12f
                )
            }

            override fun onBeginningOfSpeech() {
                if (!isManualSessionActive) return
                _state.value = VoiceListeningState.Listening(
                    partialTranscript = buildCombinedTranscript(),
                    rmsLevel = 0.35f
                )
            }

            override fun onRmsChanged(rmsdB: Float) {
                if (!isManualSessionActive) return
                val normalized = ((rmsdB + 2f) / 12f).coerceIn(0.05f, 1f)
                _state.value = VoiceListeningState.Listening(
                    partialTranscript = buildCombinedTranscript(),
                    rmsLevel = normalized
                )
            }

            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                if (!isManualSessionActive) return
                _state.value = VoiceListeningState.Listening(
                    partialTranscript = buildCombinedTranscript(),
                    rmsLevel = 0.08f
                )
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                if (partial.isNotEmpty()) {
                    activeSegmentPartial = partial
                    if (isManualSessionActive) {
                        val rms = (_state.value as? VoiceListeningState.Listening)?.rmsLevel ?: 0.35f
                        _state.value = VoiceListeningState.Listening(
                            partialTranscript = buildCombinedTranscript(),
                            rmsLevel = rms
                        )
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                val best = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()

                if (awaitingManualFlush) {
                    finishAndDispatch(extraSegment = best.ifEmpty { null })
                    return
                }

                if (!isManualSessionActive) return

                // User did NOT press Stop yet — Android auto-ended a phrase on a pause.
                // Commit this segment and seamlessly restart listening so the user can think & continue!
                val segmentToKeep = best.ifEmpty { activeSegmentPartial }
                appendSegment(segmentToKeep)
                activeSegmentPartial = ""

                _state.value = VoiceListeningState.Listening(
                    partialTranscript = buildCombinedTranscript(),
                    rmsLevel = 0.08f
                )
                scheduleSegmentRestart(SEGMENT_RESTART_DELAY_MS)
            }

            override fun onError(error: Int) {
                if (awaitingManualFlush) {
                    finishAndDispatch(extraSegment = null)
                    return
                }

                if (!isManualSessionActive) return

                // Recoverable pauses while user is thinking: keep session alive!
                val isPauseOrBusy = error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_NO_MATCH ||
                    error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                if (isPauseOrBusy) {
                    if (activeSegmentPartial.isNotBlank()) {
                        appendSegment(activeSegmentPartial)
                        activeSegmentPartial = ""
                    }
                    _state.value = VoiceListeningState.Listening(
                        partialTranscript = buildCombinedTranscript(),
                        rmsLevel = 0.06f
                    )
                    val delayMs = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 320L else SEGMENT_RESTART_DELAY_MS
                    scheduleSegmentRestart(delayMs)
                    return
                }

                // Fatal error (permissions, audio hardware, network)
                isManualSessionActive = false
                cancelPendingCallbacks()
                destroyRecognizer()

                val message = when (error) {
                    SpeechRecognizer.ERROR_AUDIO -> "Errore registrazione audio del microfono."
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Connessione di rete necessaria per la dettatura vocale."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Permesso microfono non concesso."
                    else -> "Riconoscimento vocale interrotto (codice $error). Puoi riprovare o digitare."
                }
                Log.w(TAG, "SpeechRecognizer fatal error=$error: $message")
                _state.value = VoiceListeningState.Error(message)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "it-IT")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Request generous silence windows so Android doesn't slice phrases too aggressively
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 8_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 6_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10_000L)
        }

        try {
            recognizer.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start SpeechRecognizer", e)
            isManualSessionActive = false
            _state.value = VoiceListeningState.Error(
                "Impossibile avviare il microfono. Puoi digitare il comando qui sotto."
            )
        }
    }

    private fun scheduleSegmentRestart(delayMs: Long) {
        cancelRestartOnly()
        val task = Runnable {
            if (isManualSessionActive) {
                launchRecognizerSegment()
            }
        }
        restartRunnable = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun finishAndDispatch(extraSegment: String?) {
        awaitingManualFlush = false
        isManualSessionActive = false
        cancelPendingCallbacks()

        val tail = extraSegment?.takeIf { it.isNotBlank() } ?: activeSegmentPartial
        appendSegment(tail)
        val finalTranscript = accumulatedSegments.toString().trim()

        accumulatedSegments.clear()
        activeSegmentPartial = ""
        destroyRecognizer()

        if (finalTranscript.isNotEmpty()) {
            _state.value = VoiceListeningState.Idle
            onFinalTranscript(finalTranscript)
        } else {
            _state.value = VoiceListeningState.Error(
                "Nessuna parola rilevata. Tocca il microfono, parla e premi Ferma quando hai finito."
            )
        }
    }

    private fun appendSegment(segment: String) {
        val clean = segment.trim()
        if (clean.isEmpty()) return
        if (accumulatedSegments.isNotEmpty()) {
            accumulatedSegments.append(' ')
        }
        accumulatedSegments.append(clean)
    }

    private fun buildCombinedTranscript(): String {
        val base = accumulatedSegments.toString().trim()
        val live = activeSegmentPartial.trim()
        return when {
            base.isEmpty() -> live
            live.isEmpty() -> base
            else -> "$base $live"
        }
    }

    private fun cancelRestartOnly() {
        restartRunnable?.let { mainHandler.removeCallbacks(it) }
        restartRunnable = null
    }

    private fun cancelPendingCallbacks() {
        cancelRestartOnly()
        flushTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        flushTimeoutRunnable = null
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private companion object {
        const val TAG = "VoiceCommandController"
        const val SEGMENT_RESTART_DELAY_MS = 110L
        const val MANUAL_FLUSH_TIMEOUT_MS = 450L
    }
}
