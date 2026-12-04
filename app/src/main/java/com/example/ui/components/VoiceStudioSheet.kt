package com.example.ui.components

import android.speech.tts.TextToSpeech
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.ai.ConversationalChoice
import com.example.data.ai.VoiceChatTurn
import com.example.data.model.WatchStatus
import com.example.ui.theme.MangaInkBlack
import com.example.viewmodel.VoiceUiState
import com.example.voice.AudioRecordingState
import com.example.voice.ManualAudioRecorder
import java.util.Locale

private val QUICK_VOICE_EXAMPLES = listOf(
    "Aggiungi Demon Slayer alla lista da guardare",
    "Consigliami un anime con robottoni e grafica moderna",
    "Sto guardando Jujutsu Kaisen all'episodio 12",
    "Ho finito Interstellar voto 10"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun VoiceStudioSheet(
    hasMicPermission: Boolean,
    recordingState: AudioRecordingState,
    voiceUiState: VoiceUiState,
    chatHistory: List<VoiceChatTurn>,
    onRequestMicPermission: () -> Unit,
    onStartRecording: () -> Unit,
    onStopAndSendRecording: () -> Unit,
    onCancelRecording: () -> Unit,
    onSubmitCommandText: (String) -> Unit,
    onAddChoice: (ConversationalChoice, WatchStatus) -> Unit,
    onClearChat: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    var manualCommand by remember { mutableStateOf("") }
    var ttsEnabled by remember { mutableStateOf(true) }
    var ttsReady by remember { mutableStateOf(false) }

    // Remember the latest assistant turn already present when opening so old messages are not re-read.
    var lastSpokenTurnId by remember {
        mutableStateOf(chatHistory.lastOrNull { !it.isUser }?.id)
    }

    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }

    // Defer TextToSpeech service binding until after the ModalBottomSheet's first frame syncs.
    LaunchedEffect(context) {
        withFrameNanos { }
        var created: TextToSpeech? = null
        created = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                created?.language = Locale.ITALIAN
                ttsReady = true
            }
        }
        ttsEngine = created
    }

    DisposableEffect(Unit) {
        onDispose {
            ttsEngine?.stop()
            ttsEngine?.shutdown()
            ttsEngine = null
        }
    }

    // Automatically speak newly arrived assistant replies aloud in Italian when TTS is active.
    val latestAssistantTurn = chatHistory.lastOrNull { !it.isUser }
    LaunchedEffect(latestAssistantTurn?.id, ttsReady, ttsEnabled, ttsEngine) {
        val engine = ttsEngine
        if (engine != null && ttsReady && ttsEnabled && latestAssistantTurn != null && latestAssistantTurn.id != lastSpokenTurnId) {
            lastSpokenTurnId = latestAssistantTurn.id
            engine.speak(
                latestAssistantTurn.text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "koma_turn_${latestAssistantTurn.id}"
            )
        }
    }

    // Auto-scroll to the latest message or live recording indicator.
    LaunchedEffect(chatHistory.size, voiceUiState.isProcessing, recordingState) {
        if (chatHistory.isNotEmpty()) {
            listState.animateScrollToItem(chatHistory.size)
        }
    }

    val isRecording = recordingState is AudioRecordingState.Recording
    val elapsedSeconds = (recordingState as? AudioRecordingState.Recording)?.elapsedSeconds ?: 0
    val rms = (recordingState as? AudioRecordingState.Recording)?.rmsLevel ?: 0.1f
    val animatedRms by animateFloatAsState(
        targetValue = if (isRecording) rms else 0.08f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 400f),
        label = "voiceRms"
    )

    ModalBottomSheet(
        onDismissRequest = {
            ttsEngine?.stop()
            onCancelRecording()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = null
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
        ) {
            if (isRecording) {
                MangaSpeedlinesOverlay(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .align(Alignment.BottomCenter),
                    intensity = animatedRms
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // 1. Pinned Minimal Gemini Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        MangaStampBadge(
                            text = if (isRecording) "REC ${ManualAudioRecorder.formatTimer(elapsedSeconds)}" else "GEMINI",
                            inverted = true
                        )
                        Text(
                            text = stringResource(R.string.gemini_assistant_title),
                            style = MaterialTheme.typography.headlineSmall
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // TTS Voice Reply Toggle
                        IconButton(
                            onClick = {
                                ttsEnabled = !ttsEnabled
                                if (!ttsEnabled) ttsEngine?.stop()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("voice_tts_toggle")
                        ) {
                            Icon(
                                imageVector = if (ttsEnabled) {
                                    Icons.AutoMirrored.Filled.VolumeUp
                                } else {
                                    Icons.AutoMirrored.Filled.VolumeOff
                                },
                                contentDescription = stringResource(
                                    if (ttsEnabled) R.string.voice_tts_on_cd else R.string.voice_tts_off_cd
                                )
                            )
                        }

                        if (chatHistory.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    ttsEngine?.stop()
                                    lastSpokenTurnId = null
                                    onClearChat()
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("voice_clear_chat_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteSweep,
                                    contentDescription = stringResource(R.string.voice_clear_chat_cd)
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                ttsEngine?.stop()
                                onCancelRecording()
                                onDismiss()
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_close)
                            )
                        }
                    }
                }

                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline)

                // 2. Scrollable Conversational Manga Speech-Bubble Stream
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("voice_chat_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (chatHistory.isEmpty() && !isRecording && !voiceUiState.isProcessing) {
                        item(key = "intro_card") {
                            MangaSpeechBubble(modifier = Modifier.fillMaxWidth()) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    MangaStampBadge(text = "GEMINI AI", inverted = true)
                                    Text(
                                        text = "Parla con calma quanto vuoi: la registrazione non si interrompe mai da sola, attende che tu prema FERMA. Chiedimi di cercare serie, anime o film oppure aggiungili alla lista!",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }

                        item(key = "examples") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "ESEMPI RAPIDI",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                QUICK_VOICE_EXAMPLES.forEach { example ->
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                            .clickable(enabled = !voiceUiState.isProcessing) {
                                                ttsEngine?.stop()
                                                onCancelRecording()
                                                onSubmitCommandText(example)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = "“$example”",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(chatHistory, key = { it.id }) { turn ->
                        if (turn.isUser) {
                            UserChatBubble(turn = turn)
                        } else {
                            AssistantChatBubble(
                                turn = turn,
                                onAddChoice = onAddChoice
                            )
                        }
                    }

                    // Live recording status bubble
                    if (isRecording) {
                        item(key = "live_recording") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 300.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                        .padding(12.dp)
                                ) {
                                    Text(
                                        text = "● Registrazione attiva (${ManualAudioRecorder.formatTimer(elapsedSeconds)}) — premi FERMA quando hai finito",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                    }

                    // Thinking / Processing Manga Bubble
                    if (voiceUiState.isProcessing) {
                        item(key = "ai_thinking") {
                            MangaPanel(
                                modifier = Modifier.widthIn(max = 280.dp),
                                shadowOffset = 3.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = stringResource(R.string.voice_processing),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                            }
                        }
                    }

                    // Error notice if recorder or AI errored
                    val errorMsg = voiceUiState.error
                        ?: (recordingState as? AudioRecordingState.Error)?.message
                    if (errorMsg != null) {
                        item(key = "voice_error") {
                            MangaPanel(modifier = Modifier.fillMaxWidth(), shadowOffset = 3.dp) {
                                Text(
                                    text = errorMsg,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }
                    }

                    item(key = "bottom_spacer") {
                        Spacer(modifier = Modifier.height(6.dp))
                    }
                }

                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline)

                // 3. Pinned Bottom Voice & Text Control Dock
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!hasMicPermission) {
                        Text(
                            text = stringResource(R.string.voice_permission_needed),
                            style = MaterialTheme.typography.bodySmall,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = onRequestMicPermission,
                            shape = RoundedCornerShape(2.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("grant_mic_permission_button")
                        ) {
                            Text(
                                text = stringResource(R.string.voice_grant_permission),
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    } else if (isRecording) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            VoiceInkWaveBars(
                                level = animatedRms,
                                active = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(26.dp)
                            )
                            Text(
                                text = "${ManualAudioRecorder.formatTimer(elapsedSeconds)} • ${stringResource(R.string.voice_manual_stop_hint)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(54.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(BorderStroke(2.5.dp, MaterialTheme.colorScheme.outline))
                                        .clickable {
                                            ttsEngine?.stop()
                                            onStopAndSendRecording()
                                        }
                                        .testTag("voice_studio_stop_button"),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Stop,
                                        contentDescription = stringResource(R.string.voice_stop_and_send),
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = stringResource(R.string.voice_stop_and_send),
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(54.dp)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                        .clickable { onCancelRecording() }
                                        .testTag("voice_studio_cancel_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.voice_cancel_recording),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Signature Gemini Mic Trigger (Start Manual-Stop Recording)
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(BorderStroke(3.dp, MaterialTheme.colorScheme.outline), CircleShape)
                                    .clickable(enabled = !voiceUiState.isProcessing) {
                                        ttsEngine?.stop()
                                        onStartRecording()
                                    }
                                    .testTag("voice_studio_mic_toggle"),
                                contentAlignment = Alignment.Center
                            ) {
                                if (voiceUiState.isProcessing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(26.dp),
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        strokeWidth = 2.5.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Mic,
                                        contentDescription = stringResource(R.string.voice_mic_cd),
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                VoiceInkWaveBars(
                                    level = animatedRms,
                                    active = false,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(26.dp)
                                )
                                Text(
                                    text = if (voiceUiState.isProcessing) {
                                        stringResource(R.string.voice_processing)
                                    } else {
                                        stringResource(R.string.voice_ready_prompt)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Direct text input fallback / refinement
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = manualCommand,
                            onValueChange = { manualCommand = it },
                            placeholder = { Text(stringResource(R.string.voice_input_hint)) },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("voice_text_fallback_input")
                        )
                        Button(
                            onClick = {
                                val trimmed = manualCommand.trim()
                                if (trimmed.isNotEmpty()) {
                                    ttsEngine?.stop()
                                    onCancelRecording()
                                    onSubmitCommandText(trimmed)
                                    manualCommand = ""
                                }
                            },
                            enabled = manualCommand.trim().isNotEmpty() && !voiceUiState.isProcessing,
                            shape = RoundedCornerShape(2.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .height(54.dp)
                                .testTag("voice_text_send_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = stringResource(R.string.voice_send_command)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UserChatBubble(turn: VoiceChatTurn) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .background(MaterialTheme.colorScheme.primary)
                .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "TU",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f)
            )
            Text(
                text = turn.text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimary
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantChatBubble(
    turn: VoiceChatTurn,
    onAddChoice: (ConversationalChoice, WatchStatus) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Start
    ) {
        MangaPanel(
            modifier = Modifier.fillMaxWidth(0.94f),
            shadowOffset = 4.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header stamps (Action + Extracted Entities)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MangaStampBadge(
                        text = turn.commandLabel ?: "ASSISTENTE",
                        inverted = true
                    )
                    turn.entityTags.forEach { entity ->
                        MangaStampBadge(text = entity, inverted = false)
                    }
                }

                // Conversational Italian answer
                Text(
                    text = turn.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )

                // Interactive choices offered by the AI (one-tap Add to Plan or Watching)
                if (turn.choices.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        turn.choices.forEachIndexed { idx, choice ->
                            ConversationalChoiceCard(
                                index = idx + 1,
                                choice = choice,
                                onAddPlan = { onAddChoice(choice, WatchStatus.PLAN_TO_WATCH) },
                                onAddWatching = { onAddChoice(choice, WatchStatus.WATCHING) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationalChoiceCard(
    index: Int,
    choice: ConversationalChoice,
    onAddPlan: () -> Unit,
    onAddWatching: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "#$index ${choice.title}",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(6.dp))
            MangaStampBadge(
                text = choice.mediaType.shortBadge,
                inverted = true
            )
        }

        Text(
            text = choice.reason,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                    .clickable { onAddPlan() }
                    .testTag("choice_add_plan_$index"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "DA GUARDARE",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                    .clickable { onAddWatching() }
                    .testTag("choice_add_watching_$index"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "INIZIA ORA",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun VoiceInkWaveBars(
    level: Float,
    active: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barCount = 17
        val gap = 5.dp.toPx()
        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(3f)
        val centerIdx = barCount / 2
        for (i in 0 until barCount) {
            val distFromCenter = kotlin.math.abs(i - centerIdx).toFloat() / centerIdx.toFloat()
            val envelope = (1f - distFromCenter * 0.7f).coerceAtLeast(0.2f)
            val heightFrac = if (active) {
                (0.22f + level * envelope * 0.78f).coerceIn(0.18f, 1f)
            } else {
                0.15f + (1f - distFromCenter) * 0.12f
            }
            val barH = size.height * heightFrac
            val left = i * (barWidth + gap)
            val top = (size.height - barH) / 2f
            drawRoundRect(
                color = MangaInkBlack,
                topLeft = Offset(left, top),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(2f, 2f)
            )
        }
    }
}
