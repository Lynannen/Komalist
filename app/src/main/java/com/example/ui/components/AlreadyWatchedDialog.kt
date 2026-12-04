package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.voice.AudioRecordingState
import com.example.voice.ManualAudioRecorder
import kotlinx.coroutines.launch

/**
 * Manga dialog triggered when the user marks a title as "Già visto".
 * Step 1: Asks whether the user watched it completely ("SÌ, VISTO TUTTO") or partially ("NO, SOLO IN PARTE").
 * Step 2 (if partial): Lets the user dictate the episode with 100% manual-stop audio or enter it directly.
 */
@Composable
fun AlreadyWatchedDialog(
    recommendation: Recommendation,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onTranscribeAudio: suspend (ByteArray, String, String) -> Result<String>,
    onConfirmWatchedAll: () -> Unit,
    onConfirmPartialEpisode: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isMovie = recommendation.resolvedType() == MediaType.MOVIE

    var askingEpisode by remember { mutableStateOf(false) }
    var episodeText by remember { mutableStateOf("1") }
    var voiceHeardText by remember { mutableStateOf<String?>(null) }
    var isTranscribing by remember { mutableStateOf(false) }
    var transcribeError by remember { mutableStateOf<String?>(null) }

    val audioRecorder = remember(context) { ManualAudioRecorder(context.applicationContext) }
    val recordingState by audioRecorder.state.collectAsStateWithLifecycle()
    val isRecording = recordingState is AudioRecordingState.Recording
    val elapsedSec = (recordingState as? AudioRecordingState.Recording)?.elapsedSeconds ?: 0

    DisposableEffect(audioRecorder) {
        onDispose { audioRecorder.release() }
    }

    Dialog(
        onDismissRequest = {
            audioRecorder.cancel()
            onDismiss()
        }
    ) {
        MangaPanel(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("already_watched_dialog"),
            shadowOffset = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MangaFistIcon(
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                        MangaStampBadge(text = "GIÀ VISTO", inverted = true)
                    }
                    IconButton(
                        onClick = {
                            audioRecorder.cancel()
                            onDismiss()
                        },
                        modifier = Modifier.size(40.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close)
                        )
                    }
                }

                // Color cover miniature + title
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ColorPosterFrame(
                        title = recommendation.title,
                        posterUrl = recommendation.posterUrl,
                        mediaType = recommendation.resolvedType(),
                        modifier = Modifier.size(width = 56.dp, height = 78.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = recommendation.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (!askingEpisode) {
                                if (isMovie) "L'hai già visto tutto?"
                                else "L'hai visto tutto o solo fino a un certo episodio?"
                            } else {
                                "Dimmi a voce o scrivi a che episodio sei arrivato:"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!askingEpisode) {
                    // STEP 1: Visto tutto vs Solo in parte
                    Button(
                        onClick = {
                            audioRecorder.cancel()
                            onConfirmWatchedAll()
                        },
                        shape = RoundedCornerShape(2.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .testTag("watched_all_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "SÌ, VISTO TUTTO",
                            style = MaterialTheme.typography.labelLarge
                        )
                    }

                    if (!isMovie) {
                        OutlinedButton(
                            onClick = {
                                askingEpisode = true
                            },
                            shape = RoundedCornerShape(2.dp),
                            border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .testTag("watched_partial_button")
                        ) {
                            Text(
                                text = "NO, SOLO IN PARTE (EPISODIO X)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                } else {
                    // STEP 2: Voice OR typed episode entry
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Voice trigger for saying "Sono arrivato all'episodio X" (100% manual-stop)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                .clickable(enabled = !isTranscribing) {
                                    transcribeError = null
                                    if (!hasMicPermission) {
                                        onRequestMicPermission()
                                    } else if (isRecording) {
                                        val recorded = audioRecorder.stopAndCollect()
                                        if (recorded != null) {
                                            isTranscribing = true
                                            scope.launch {
                                                val result = onTranscribeAudio(
                                                    recorded.bytes,
                                                    recorded.mimeType,
                                                    "L'utente sta dicendo il numero dell'episodio raggiunto per ${recommendation.title}."
                                                )
                                                isTranscribing = false
                                                result.onSuccess { transcript ->
                                                    voiceHeardText = transcript
                                                    val extracted = extractEpisodeNumberFromItalianSpeech(transcript)
                                                    if (extracted != null) {
                                                        episodeText = extracted.toString()
                                                    }
                                                }.onFailure { err ->
                                                    transcribeError = err.localizedMessage ?: "Audio non riconosciuto."
                                                }
                                            }
                                        }
                                    } else {
                                        audioRecorder.resetError()
                                        audioRecorder.startRecording()
                                    }
                                }
                                .padding(12.dp)
                                .testTag("watched_partial_mic_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (isRecording) MaterialTheme.colorScheme.surface
                                        else MaterialTheme.colorScheme.primary
                                    )
                                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (isTranscribing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (isRecording) Icons.Filled.Stop else Icons.Filled.Mic,
                                        contentDescription = stringResource(
                                            if (isRecording) R.string.voice_stop_and_send else R.string.voice_mic_cd
                                        ),
                                        tint = if (isRecording) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        !hasMicPermission -> "ATTIVA MICROFONO"
                                        isTranscribing -> "GEMINI STA ASCOLTANDO…"
                                        isRecording -> "FERMA E INVIA (${ManualAudioRecorder.formatTimer(elapsedSec)})"
                                        else -> "DILLO A VOCE"
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                                val sub = when {
                                    isRecording -> "Nessuno stop automatico — tocca qui quando hai finito"
                                    transcribeError != null -> transcribeError!!
                                    recordingState is AudioRecordingState.Error ->
                                        (recordingState as AudioRecordingState.Error).message
                                    voiceHeardText != null -> "Ho sentito: «$voiceHeardText»"
                                    else -> "Es: \"Sono arrivato all'episodio 14\""
                                }
                                Text(
                                    text = sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (isRecording) {
                                IconButton(
                                    onClick = { audioRecorder.cancel() },
                                    modifier = Modifier
                                        .size(36.dp)
                                        .testTag("watched_partial_mic_cancel")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.voice_cancel_recording),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        // Manual number input + quick +/- stepper
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            IconButton(
                                onClick = {
                                    val cur = episodeText.toLongOrNull() ?: 1L
                                    if (cur > 1L) episodeText = (cur - 1L).toString()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                            ) {
                                Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.cd_decrement_ep))
                            }

                            OutlinedTextField(
                                value = episodeText,
                                onValueChange = { raw ->
                                    episodeText = raw.filter { it.isDigit() }.take(4)
                                },
                                label = { Text("Episodio raggiunto") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("watched_partial_episode_input")
                            )

                            IconButton(
                                onClick = {
                                    val cur = episodeText.toLongOrNull() ?: 0L
                                    if (cur < 10_000L) episodeText = (cur + 1L).toString()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .background(MaterialTheme.colorScheme.primary)
                            ) {
                                Icon(
                                    Icons.Filled.Add,
                                    contentDescription = stringResource(R.string.cd_increment_ep),
                                    tint = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }

                        if (recommendation.estimatedEpisodes > 0L) {
                            Text(
                                text = "Episodi stimati totali: ${recommendation.estimatedEpisodes}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                        }

                        Button(
                            onClick = {
                                val ep = (episodeText.toLongOrNull() ?: 1L).coerceIn(1L, 10_000L)
                                audioRecorder.cancel()
                                onConfirmPartialEpisode(ep)
                            },
                            enabled = (episodeText.toLongOrNull() ?: 0L) > 0L,
                            shape = RoundedCornerShape(2.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("watched_partial_confirm_button")
                        ) {
                            Text(
                                text = "SALVA ALL'EPISODIO ${episodeText.ifBlank { "?" }}",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

internal fun extractEpisodeNumberFromItalianSpeech(text: String): Long? {
    val digits = Regex("""\d{1,4}""").find(text)?.value?.toLongOrNull()
    if (digits != null) return digits.coerceIn(1L, 10_000L)

    val lower = text.lowercase()
    val wordMap = mapOf(
        "uno" to 1L, "prima" to 1L, "primo" to 1L,
        "due" to 2L, "seconda" to 2L, "secondo" to 2L,
        "tre" to 3L, "terza" to 3L, "terzo" to 3L,
        "quattro" to 4L, "cinque" to 5L, "sei" to 6L,
        "sette" to 7L, "otto" to 8L, "nove" to 9L,
        "dieci" to 10L, "undici" to 11L, "dodici" to 12L,
        "tredici" to 13L, "quattordici" to 14L, "quindici" to 15L,
        "sedici" to 16L, "diciassette" to 17L, "diciotto" to 18L,
        "diciannove" to 19L, "venti" to 20L, "trenta" to 30L,
        "quaranta" to 40L, "cinquanta" to 50L
    )
    return wordMap.entries.firstOrNull { (word, _) ->
        Regex("""\b$word\b""").containsMatchIn(lower)
    }?.value
}
