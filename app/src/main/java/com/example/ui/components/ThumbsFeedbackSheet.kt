package com.example.ui.components

import android.speech.tts.TextToSpeech
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotInterested
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ai.TitleQaTurn
import com.example.viewmodel.ThumbsDownChoice
import com.example.viewmodel.ThumbsFeedbackUiState
import com.example.viewmodel.ThumbsMode
import com.example.viewmodel.ThumbsUpChoice
import com.example.voice.AudioRecordingState
import com.example.voice.ManualAudioRecorder
import kotlinx.coroutines.launch
import java.util.Locale

private val OBJECTION_EXAMPLES = listOf(
    "Non mi interessa perché non mi ispira l'ambientazione",
    "Sembra troppo lento per i miei gusti",
    "Non mi convince lo stile grafico o il tono"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ThumbsFeedbackSheet(
    uiState: ThumbsFeedbackUiState,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onTranscribeAudio: suspend (ByteArray, String, String) -> Result<String>,
    onSelectThumbsUpChoice: (ThumbsUpChoice) -> Unit,
    onSelectThumbsDownChoice: (ThumbsDownChoice) -> Unit,
    onSendObjection: (String) -> Unit,
    onGiveChanceAfterDebate: () -> Unit,
    onConfirmDiscardAfterDebate: () -> Unit,
    onDismiss: () -> Unit
) {
    val target = uiState.target ?: return
    val mode = uiState.mode ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()

    var objectionInput by remember(target.title, mode) { mutableStateOf("") }
    var ttsEnabled by remember { mutableStateOf(true) }
    var ttsReady by remember { mutableStateOf(false) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var lastSpokenTurnId by remember(target.title, mode) {
        mutableStateOf(uiState.debateHistory.lastOrNull { !it.isUser }?.id)
    }

    val debateAudioRecorder = remember(context, target.title, mode) {
        ManualAudioRecorder(context.applicationContext)
    }
    val recordingState by debateAudioRecorder.state.collectAsStateWithLifecycle()
    val isRecording = recordingState is AudioRecordingState.Recording
    val elapsedSec = (recordingState as? AudioRecordingState.Recording)?.elapsedSeconds ?: 0
    var isTranscribing by remember(target.title, mode) { mutableStateOf(false) }
    var transcribeError by remember(target.title, mode) { mutableStateOf<String?>(null) }

    // Defer TextToSpeech creation until after Frame 0 so bottom sheet animation stays smooth.
    LaunchedEffect(context, mode) {
        if (mode == ThumbsMode.DOWN) {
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
    }

    DisposableEffect(debateAudioRecorder) {
        onDispose {
            debateAudioRecorder.release()
            ttsEngine?.stop()
            ttsEngine?.shutdown()
            ttsEngine = null
        }
    }

    val latestAiTurn = uiState.debateHistory.lastOrNull { !it.isUser }
    LaunchedEffect(latestAiTurn?.id, ttsReady, ttsEnabled, ttsEngine) {
        val engine = ttsEngine
        if (engine != null && ttsReady && ttsEnabled && latestAiTurn != null && latestAiTurn.id != lastSpokenTurnId) {
            lastSpokenTurnId = latestAiTurn.id
            engine.speak(
                latestAiTurn.text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "koma_debate_${latestAiTurn.id}"
            )
        }
    }

    LaunchedEffect(uiState.debateHistory.size, uiState.isDebating, uiState.streamingDebateText, isRecording, isTranscribing) {
        if (mode == ThumbsMode.DOWN && (uiState.debateHistory.isNotEmpty() || uiState.isDebating || isRecording || isTranscribing)) {
            val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
            listState.animateScrollToItem(lastIdx)
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            ttsEngine?.stop()
            debateAudioRecorder.cancel()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = null
    ) {
        if (mode == ThumbsMode.UP) {
            // --- POLLICE IN SU: "Visto", "Lo vorrei vedere", "Non mi interessa" ---
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(20.dp)
                    .testTag("thumbs_up_feedback_sheet"),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        MangaStampBadge(text = "MI INTERESSA", inverted = true)
                        Text(
                            text = target.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close)
                        )
                    }
                }

                Text(
                    text = stringResource(R.string.thumbs_up_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                FeedbackOptionRow(
                    icon = Icons.Filled.BookmarkAdd,
                    title = "LO VORREI VEDERE",
                    subtitle = "Salvalo subito nella tua lista Da guardare",
                    inverted = true,
                    onClick = { onSelectThumbsUpChoice(ThumbsUpChoice.WANT_TO_WATCH) },
                    tag = "thumbs_up_choice_want_to_watch"
                )

                FeedbackOptionRow(
                    icon = Icons.Filled.CheckCircle,
                    title = "GIÀ VISTO",
                    subtitle = "Segnalo come visto (tutto o fino a un episodio)",
                    inverted = false,
                    onClick = { onSelectThumbsUpChoice(ThumbsUpChoice.WATCHED) },
                    tag = "thumbs_up_choice_watched"
                )

                FeedbackOptionRow(
                    icon = Icons.Filled.NotInterested,
                    title = "NON MI INTERESSA",
                    subtitle = "Scarta e proponi un altro titolo",
                    inverted = false,
                    onClick = { onSelectThumbsUpChoice(ThumbsUpChoice.NOT_INTERESTED) },
                    tag = "thumbs_up_choice_not_interested"
                )
            }
        } else {
            // --- POLLICE IN GIÙ: 3 scelte rapide + Sezione Argomentazione & Dialogo AI ---
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.90f)
                    .navigationBarsPadding()
                    .imePadding()
                    .testTag("thumbs_down_feedback_sheet")
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        MangaStampBadge(text = "POLLICE IN GIÙ", inverted = true)
                        Text(
                            text = target.title,
                            style = MaterialTheme.typography.headlineSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                ttsEnabled = !ttsEnabled
                                if (!ttsEnabled) ttsEngine?.stop()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("debate_tts_toggle")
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
                        IconButton(
                            onClick = {
                                ttsEngine?.stop()
                                debateAudioRecorder.cancel()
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

                // Scrollable body: 3 Quick Choices + AI Argumentation & Dialogue
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. 3 Quick Buttons: Non l'ho visto / Non mi interessa / Non mi piace
                    item(key = "quick_down_choices") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = stringResource(R.string.thumbs_down_prompt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            FeedbackOptionRow(
                                icon = Icons.Filled.VisibilityOff,
                                title = "NON L'HO VISTO",
                                subtitle = "Non lo conosco ancora, proponi altro o valutiamolo insieme",
                                inverted = false,
                                onClick = {
                                    ttsEngine?.stop()
                                    debateAudioRecorder.cancel()
                                    onSelectThumbsDownChoice(ThumbsDownChoice.NOT_SEEN)
                                },
                                tag = "thumbs_down_choice_not_seen"
                            )

                            FeedbackOptionRow(
                                icon = Icons.Filled.NotInterested,
                                title = "NON MI INTERESSA",
                                subtitle = "Non mi ispira adesso — scarta e cerca un altro titolo",
                                inverted = false,
                                onClick = {
                                    ttsEngine?.stop()
                                    debateAudioRecorder.cancel()
                                    onSelectThumbsDownChoice(ThumbsDownChoice.NOT_INTERESTED)
                                },
                                tag = "thumbs_down_choice_not_interested"
                            )

                            FeedbackOptionRow(
                                icon = Icons.Filled.ThumbDown,
                                title = "NON MI PIACE",
                                subtitle = "Non fa per i miei gusti — evita titoli simili in futuro",
                                inverted = true,
                                onClick = {
                                    ttsEngine?.stop()
                                    debateAudioRecorder.cancel()
                                    onSelectThumbsDownChoice(ThumbsDownChoice.DISLIKE)
                                },
                                tag = "thumbs_down_choice_dislike"
                            )
                        }
                    }

                    // 2. Argumentation & AI Dialogue Section ("Vuoi argomentare?")
                    item(key = "debate_header") {
                        MangaPanel(modifier = Modifier.fillMaxWidth(), shadowOffset = 4.dp) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Forum,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    MangaStampBadge(text = "VUOI ARGOMENTARE?", inverted = true)
                                }
                                Text(
                                    text = "Spiega a voce o scrivi cosa non ti convince (es. l'ambientazione, il ritmo, lo stile): l'AI ti dirà onestamente com'è davvero per capire se dargli una chance o scartarlo!",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OBJECTION_EXAMPLES.forEachIndexed { idx, ex ->
                                        Box(
                                            modifier = Modifier
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                                .clickable(enabled = !uiState.isDebating && !isTranscribing) {
                                                    ttsEngine?.stop()
                                                    debateAudioRecorder.cancel()
                                                    onSendObjection(ex)
                                                }
                                                .padding(horizontal = 9.dp, vertical = 7.dp)
                                                .testTag("debate_example_$idx")
                                        ) {
                                            Text(
                                                text = "“$ex”",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Multi-Turn AI Debate Chat Bubbles
                    items(uiState.debateHistory, key = { it.id }) { turn ->
                        DebateBubble(turn = turn)
                    }

                    if (isRecording || isTranscribing) {
                        item(key = "debate_live_recording") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 290.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                        .padding(10.dp)
                                ) {
                                    Text(
                                        text = if (isTranscribing) {
                                            "Gemini sta trascrivendo il tuo messaggio…"
                                        } else {
                                            "● REC ${ManualAudioRecorder.formatTimer(elapsedSec)} — premi FERMA quando hai finito"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                }
                            }
                        }
                    }

                    if (uiState.isDebating) {
                        item(key = "debate_loading") {
                            if (uiState.streamingDebateText.isNotBlank()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Start
                                ) {
                                    MangaPanel(
                                        modifier = Modifier.fillMaxWidth(0.92f),
                                        shadowOffset = 3.dp
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(11.dp),
                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            MangaStampBadge(text = "PARERE AI…", inverted = true)
                                            Text(
                                                text = uiState.streamingDebateText,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            } else {
                                MangaPanel(modifier = Modifier.widthIn(max = 260.dp), shadowOffset = 3.dp) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = "VALUTO IL TUO DUBBIO…",
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    val errMsg = uiState.debateError
                        ?: transcribeError
                        ?: (recordingState as? AudioRecordingState.Error)?.message
                    if (errMsg != null) {
                        item(key = "debate_error") {
                            MangaPanel(modifier = Modifier.fillMaxWidth(), shadowOffset = 2.dp) {
                                Text(
                                    text = errMsg,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                        }
                    }

                    // 4. Verdict Buttons after AI discussion: Give it a chance vs Confirm discard
                    if (uiState.debateHistory.isNotEmpty() && !uiState.isDebating) {
                        item(key = "debate_verdict") {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "VERDETTO DOPO IL CONFRONTO",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .weight(1.15f)
                                            .height(50.dp)
                                            .background(MaterialTheme.colorScheme.primary)
                                            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                            .clickable {
                                                ttsEngine?.stop()
                                                debateAudioRecorder.cancel()
                                                onGiveChanceAfterDebate()
                                            }
                                            .testTag("debate_give_chance_button"),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ThumbUp,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "DAGLI UNA CHANCE",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }

                                    Row(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(50.dp)
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                            .clickable {
                                                ttsEngine?.stop()
                                                debateAudioRecorder.cancel()
                                                onConfirmDiscardAfterDebate()
                                            }
                                            .testTag("debate_confirm_discard_button"),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ThumbDown,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "SCARTA PURE",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "debate_bottom_spacer") {
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }

                HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline)

                // Pinned Voice (100% Manual Start / Manual Stop) + Text Objection Input Bar
                if (isRecording) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            MangaStampBadge(
                                text = "REC ${ManualAudioRecorder.formatTimer(elapsedSec)}",
                                inverted = true
                            )
                            Text(
                                text = stringResource(R.string.voice_manual_stop_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(start = 8.dp)
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .border(BorderStroke(2.5.dp, MaterialTheme.colorScheme.outline))
                                    .clickable {
                                        ttsEngine?.stop()
                                        transcribeError = null
                                        val recorded = debateAudioRecorder.stopAndCollect()
                                        if (recorded != null) {
                                            isTranscribing = true
                                            scope.launch {
                                                val result = onTranscribeAudio(
                                                    recorded.bytes,
                                                    recorded.mimeType,
                                                    "L'utente sta spiegando perché ha dubbi su ${target.title}."
                                                )
                                                isTranscribing = false
                                                result.onSuccess { text ->
                                                    onSendObjection(text)
                                                }.onFailure { err ->
                                                    transcribeError = err.localizedMessage ?: "Audio non riconosciuto."
                                                }
                                            }
                                        }
                                    }
                                    .testTag("debate_stop_recording_button"),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Stop,
                                    contentDescription = stringResource(R.string.voice_stop_and_send),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(22.dp)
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
                                    .size(52.dp)
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                    .clickable { debateAudioRecorder.cancel() }
                                    .testTag("debate_cancel_recording_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.voice_cancel_recording),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(BorderStroke(2.5.dp, MaterialTheme.colorScheme.outline), CircleShape)
                                .clickable(enabled = !uiState.isDebating && !isTranscribing) {
                                    ttsEngine?.stop()
                                    transcribeError = null
                                    if (!hasMicPermission) {
                                        onRequestMicPermission()
                                    } else {
                                        debateAudioRecorder.resetError()
                                        debateAudioRecorder.startRecording()
                                    }
                                }
                                .testTag("debate_mic_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isTranscribing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Mic,
                                    contentDescription = stringResource(R.string.voice_mic_cd),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }

                        OutlinedTextField(
                            value = objectionInput,
                            onValueChange = { objectionInput = it },
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.thumbs_debate_hint),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("debate_text_input")
                        )

                        Button(
                            onClick = {
                                val trimmed = objectionInput.trim()
                                if (trimmed.isNotEmpty()) {
                                    ttsEngine?.stop()
                                    debateAudioRecorder.cancel()
                                    onSendObjection(trimmed)
                                    objectionInput = ""
                                }
                            },
                            enabled = objectionInput.trim().isNotEmpty() && !uiState.isDebating && !isTranscribing,
                            shape = RoundedCornerShape(2.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .height(52.dp)
                                .testTag("debate_send_button")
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
private fun FeedbackOptionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    inverted: Boolean,
    onClick: () -> Unit,
    tag: String
) {
    val bg = if (inverted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (inverted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val subFg = if (inverted) {
        MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(bg)
            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(22.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = fg
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subFg
            )
        }
    }
}

@Composable
private fun DebateBubble(turn: TitleQaTurn) {
    if (turn.isUser) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .background(MaterialTheme.colorScheme.primary)
                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                    .padding(11.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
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
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            MangaPanel(
                modifier = Modifier.fillMaxWidth(0.92f),
                shadowOffset = 3.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(11.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    MangaStampBadge(text = "PARERE AI", inverted = true)
                    Text(
                        text = turn.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}
