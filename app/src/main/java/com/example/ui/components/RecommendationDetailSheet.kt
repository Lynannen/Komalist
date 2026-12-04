package com.example.ui.components

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.ai.PlotNarrationResult
import com.example.data.ai.RecommendationDeepDetails
import com.example.data.ai.TitleQaTurn
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.viewmodel.RecommendationDetailUiState
import com.example.voice.AudioRecordingState
import com.example.voice.ManualAudioRecorder
import com.example.voice.PlotAudioPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

private val DEFAULT_DETAIL_QUESTIONS = listOf(
    "È una serie di paura o fa solo tensione?",
    "È un thriller romantico?",
    "È un isekai?"
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecommendationDetailSheet(
    uiState: RecommendationDetailUiState,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onRetryDetails: () -> Unit,
    onPreparePlotNarration: suspend (Recommendation, RecommendationDeepDetails?) -> PlotNarrationResult,
    onTranscribeAudio: suspend (ByteArray, String, String) -> Result<String>,
    onAskQuestion: (String) -> Unit,
    onVote: (Recommendation, FeedbackVote) -> Unit,
    onDismiss: () -> Unit
) {
    val recommendation = uiState.recommendation ?: return
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    var questionInput by remember(recommendation.id) { mutableStateOf("") }
    var ttsEnabled by remember { mutableStateOf(true) }
    var ttsReady by remember { mutableStateOf(false) }
    var ttsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var lastSpokenQaId by remember(recommendation.id) {
        mutableStateOf(uiState.qaHistory.lastOrNull { !it.isUser }?.id)
    }

    var isPreparingPlotAudio by remember(recommendation.id) { mutableStateOf(false) }
    var isReadingPlot by remember(recommendation.id) { mutableStateOf(false) }
    var plotAudioJob by remember(recommendation.id) { mutableStateOf<Job?>(null) }

    val plotAudioPlayer = remember(context) { PlotAudioPlayer(context.applicationContext) }

    fun stopPlotReading() {
        plotAudioJob?.cancel()
        plotAudioJob = null
        plotAudioPlayer.stop()
        ttsEngine?.stop()
        isPreparingPlotAudio = false
        isReadingPlot = false
    }

    fun speakFallbackEnthusiasticPlot(script: String) {
        val engine = ttsEngine
        if (engine != null && ttsReady) {
            // Expressive enthusiastic cadence & slightly brighter tone for inviting Italian pitch
            engine.setPitch(1.07f)
            engine.setSpeechRate(1.04f)
            isReadingPlot = true
            engine.speak(
                script,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "koma_plot_read_${System.nanoTime()}"
            )
        } else {
            isReadingPlot = false
        }
    }

    fun togglePlotReading() {
        if (isPreparingPlotAudio || isReadingPlot) {
            stopPlotReading()
            return
        }
        ttsEngine?.stop()
        isPreparingPlotAudio = true
        plotAudioJob = scope.launch {
            try {
                val narration = onPreparePlotNarration(recommendation, uiState.details)
                isPreparingPlotAudio = false
                when (narration) {
                    is PlotNarrationResult.NeuralAudio -> {
                        isReadingPlot = true
                        plotAudioPlayer.play(
                            audioBytes = narration.audioBytes,
                            mimeType = narration.mimeType,
                            onFinished = { isReadingPlot = false },
                            onError = {
                                speakFallbackEnthusiasticPlot(narration.spokenScript)
                            }
                        )
                    }
                    is PlotNarrationResult.ExpressiveScript -> {
                        speakFallbackEnthusiasticPlot(narration.spokenScript)
                    }
                }
            } catch (e: CancellationException) {
                isPreparingPlotAudio = false
                isReadingPlot = false
                throw e
            } catch (e: Exception) {
                isPreparingPlotAudio = false
                val fallbackText = uiState.details?.synopsis?.takeIf { it.isNotBlank() }
                    ?: recommendation.pitch
                speakFallbackEnthusiasticPlot(fallbackText)
            }
        }
    }

    // 100% operator-controlled manual-stop audio recorder for Q&A inside the detail sheet.
    val qaAudioRecorder = remember(context, recommendation.id) {
        ManualAudioRecorder(context.applicationContext)
    }
    val recordingState by qaAudioRecorder.state.collectAsStateWithLifecycle()
    val isRecording = recordingState is AudioRecordingState.Recording
    val elapsedSec = (recordingState as? AudioRecordingState.Recording)?.elapsedSeconds ?: 0
    var isTranscribingAudio by remember(recommendation.id) { mutableStateOf(false) }
    var audioTranscribeError by remember(recommendation.id) { mutableStateOf<String?>(null) }

    // Defer TextToSpeech initialization until after Frame 0 settles to keep sheet animations instant.
    LaunchedEffect(context) {
        withFrameNanos { }
        var created: TextToSpeech? = null
        created = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                created?.language = Locale.ITALIAN
                created?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) = Unit
                    override fun onDone(utteranceId: String?) {
                        if (utteranceId?.startsWith("koma_plot_read_") == true) {
                            scope.launch { isReadingPlot = false }
                        }
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        if (utteranceId?.startsWith("koma_plot_read_") == true) {
                            scope.launch { isReadingPlot = false }
                        }
                    }
                })
                ttsReady = true
            }
        }
        ttsEngine = created
    }

    DisposableEffect(qaAudioRecorder, plotAudioPlayer) {
        onDispose {
            plotAudioJob?.cancel()
            plotAudioPlayer.release()
            qaAudioRecorder.release()
            ttsEngine?.stop()
            ttsEngine?.shutdown()
            ttsEngine = null
        }
    }

    // Speak new AI Q&A replies aloud in Italian when TTS is enabled.
    val latestAiTurn = uiState.qaHistory.lastOrNull { !it.isUser }
    LaunchedEffect(latestAiTurn?.id, ttsReady, ttsEnabled, ttsEngine) {
        val engine = ttsEngine
        if (engine != null && ttsReady && ttsEnabled && latestAiTurn != null && latestAiTurn.id != lastSpokenQaId) {
            lastSpokenQaId = latestAiTurn.id
            stopPlotReading()
            engine.setPitch(1.0f)
            engine.setSpeechRate(1.0f)
            engine.speak(
                latestAiTurn.text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "koma_qa_${latestAiTurn.id}"
            )
        }
    }

    // Auto-scroll to bottom when the user asks a new question or gets an AI answer.
    LaunchedEffect(uiState.qaHistory.size, uiState.isAnsweringQuestion, uiState.streamingQaText, isRecording, isTranscribingAudio) {
        if (uiState.qaHistory.isNotEmpty() || uiState.isAnsweringQuestion || isRecording || isTranscribingAudio) {
            val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
            listState.animateScrollToItem(lastIdx)
        }
    }

    val quickQuestions = remember(uiState.details?.suggestedQuestions) {
        (DEFAULT_DETAIL_QUESTIONS + uiState.details?.suggestedQuestions.orEmpty())
            .distinctBy { it.lowercase() }
            .take(5)
    }

    ModalBottomSheet(
        onDismissRequest = {
            stopPlotReading()
            qaAudioRecorder.cancel()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
                .imePadding()
                .testTag("recommendation_detail_sheet")
        ) {
            // 1. Pinned Manga Sheet Masthead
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
                    MangaStampBadge(
                        text = stringResource(R.string.detail_plot_badge),
                        inverted = true
                    )
                    Text(
                        text = recommendation.title,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            ttsEnabled = !ttsEnabled
                            if (!ttsEnabled) stopPlotReading()
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("detail_tts_toggle")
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
                            stopPlotReading()
                            qaAudioRecorder.cancel()
                            onDismiss()
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("detail_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.cd_close)
                        )
                    }
                }
            }

            HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline)

            // 2. Scrollable Dossier: Full-Color Poster + Extended Plot + AI Q&A Thread
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Hero Card with Full-Color Poster + Metadata + Quick Action Buttons
                item(key = "detail_hero") {
                    MangaPanel(modifier = Modifier.fillMaxWidth(), shadowOffset = 4.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            // Full-width real scene / frame preview from the actual series in full color
                            ColorPosterFrame(
                                title = recommendation.title,
                                posterUrl = recommendation.posterUrl,
                                mediaType = recommendation.resolvedType(),
                                badgeText = recommendation.resolvedType().shortBadge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(190.dp)
                            )

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = recommendation.title,
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    val epLabel = if (recommendation.resolvedType() == MediaType.MOVIE) {
                                        "FILM"
                                    } else if (recommendation.estimatedEpisodes > 0L) {
                                        "~${recommendation.estimatedEpisodes} EP"
                                    } else {
                                        recommendation.resolvedType().labelIt.uppercase()
                                    }
                                    MangaStampBadge(text = epLabel, inverted = false)
                                }

                                if (!recommendation.basedOn.isNullOrBlank()) {
                                    Text(
                                        text = recommendation.basedOn.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }

                                val genres = uiState.details?.genreTags?.takeIf { it.isNotEmpty() }
                                    ?: recommendation.genres
                                if (genres.isNotEmpty()) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        genres.take(5).forEach { tag ->
                                            MangaStampBadge(text = tag, inverted = true)
                                        }
                                    }
                                }
                            }

                            // Clean 2-button Action Bar: [👍 MI INTERESSA] [👎 SCARTA]
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1.25f)
                                        .height(48.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                        .clickable {
                                            stopPlotReading()
                                            qaAudioRecorder.cancel()
                                            onVote(recommendation, FeedbackVote.UP)
                                            onDismiss()
                                        }
                                        .testTag("detail_thumb_up_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ThumbUp,
                                            contentDescription = stringResource(R.string.thumb_up_cd),
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.action_interested_short),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(48.dp)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                        .clickable {
                                            stopPlotReading()
                                            qaAudioRecorder.cancel()
                                            onVote(recommendation, FeedbackVote.DOWN)
                                            onDismiss()
                                        }
                                        .testTag("detail_thumb_down_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ThumbDown,
                                            contentDescription = stringResource(R.string.thumb_down_cd),
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = stringResource(R.string.action_discard_short),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 2 Trailers Section: Italian + Japanese Sub ITA
                item(key = "detail_trailers") {
                    TrailersMangaSection(
                        trailers = uiState.trailers,
                        isLoading = uiState.isLoadingTrailers
                    )
                }

                // Extended Plot & Editorial Analysis Panel (Spoiler-Free)
                item(key = "detail_plot") {
                    MangaPanel(modifier = Modifier.fillMaxWidth(), shadowOffset = 4.dp) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                MangaStampBadge(text = "TRAMA • NO SPOILER", inverted = true)

                                // Expressive AI Voice Read-Aloud Button right between TRAMA NO SPOILER and SCHEDA AI
                                val plotActive = isReadingPlot || isPreparingPlotAudio
                                val canRead = !uiState.isLoadingDetails &&
                                    (uiState.details != null || recommendation.pitch.isNotBlank())
                                Box(
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clickable(enabled = canRead) { togglePlotReading() }
                                        .testTag("detail_read_plot_button"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .height(36.dp)
                                            .background(
                                                if (plotActive) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.surface
                                            )
                                            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                            .padding(horizontal = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        when {
                                            isPreparingPlotAudio -> {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    strokeWidth = 2.dp,
                                                    color = MaterialTheme.colorScheme.onPrimary
                                                )
                                                Text(
                                                    text = "CARICO…",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            isReadingPlot -> {
                                                Icon(
                                                    imageVector = Icons.Filled.Stop,
                                                    contentDescription = stringResource(R.string.detail_stop_plot_cd),
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.detail_stop_plot),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                            else -> {
                                                Icon(
                                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                                    contentDescription = stringResource(R.string.detail_read_plot_cd),
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Text(
                                                    text = stringResource(R.string.detail_read_plot),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                }

                                Text(
                                    text = "SCHEDA AI",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            when {
                                uiState.isLoadingDetails -> {
                                    Text(
                                        text = recommendation.pitch,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.padding(vertical = 6.dp)
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.5.dp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = stringResource(R.string.detail_plot_loading),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                uiState.detailsError != null -> {
                                    Text(
                                        text = recommendation.pitch,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = uiState.detailsError,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        MangaStampBadge(
                                            text = "RIPROVA",
                                            inverted = true,
                                            modifier = Modifier.clickable { onRetryDetails() }
                                        )
                                    }
                                }

                                uiState.details != null -> {
                                    val d = uiState.details
                                    Text(
                                        text = d.synopsis,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.testTag("detail_synopsis_text")
                                    )

                                    HorizontalDivider(
                                        thickness = 1.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
                                    )

                                    DetailFactRow(label = "ATMOSFERA & STILE", value = d.toneAndMood)
                                    DetailFactRow(label = "PERCHÉ GUARDARLO", value = d.whyWatchIt)
                                    DetailFactRow(label = "PAURA / TENSIONE", value = d.contentWarnings)
                                }
                            }
                        }
                    }
                }

                // AI Q&A Intro + One-Tap Quick Questions
                item(key = "detail_qa_header") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MangaStampBadge(text = "PARLA CON L'AI", inverted = true)
                            Text(
                                text = "CHIEDI SU QUESTO TITOLO",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Text(
                            text = "Hai dubbi sul genere o sul tono? Chiedi a voce o tocca una domanda qui sotto!",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            quickQuestions.forEachIndexed { idx, q ->
                                Box(
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                        .clickable(enabled = !uiState.isAnsweringQuestion && !isTranscribingAudio) {
                                            stopPlotReading()
                                            qaAudioRecorder.cancel()
                                            onAskQuestion(q)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("detail_quick_q_$idx")
                                ) {
                                    Text(
                                        text = "“$q”",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }

                // Q&A Conversation Bubbles
                items(uiState.qaHistory, key = { it.id }) { turn ->
                    TitleQaBubble(turn = turn)
                }

                if (isRecording || isTranscribingAudio) {
                    item(key = "detail_live_recording") {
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
                                    text = if (isTranscribingAudio) {
                                        "Gemini sta trascrivendo la tua domanda…"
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

                if (uiState.isAnsweringQuestion) {
                    item(key = "detail_qa_loading") {
                        if (uiState.streamingQaText.isNotBlank()) {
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
                                        MangaStampBadge(text = "RISPOSTA AI…", inverted = true)
                                        Text(
                                            text = uiState.streamingQaText,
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
                                        text = "RISPONDO SENZA SPOILER…",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            }
                        }
                    }
                }

                val errMsg = uiState.qaError
                    ?: audioTranscribeError
                    ?: (recordingState as? AudioRecordingState.Error)?.message
                if (errMsg != null) {
                    item(key = "detail_qa_error") {
                        MangaPanel(modifier = Modifier.fillMaxWidth(), shadowOffset = 2.dp) {
                            Text(
                                text = errMsg,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                item(key = "detail_bottom_spacer") {
                    Spacer(modifier = Modifier.height(4.dp))
                }
            }

            HorizontalDivider(thickness = 2.dp, color = MaterialTheme.colorScheme.outline)

            // 3. Pinned Bottom Voice (100% Manual Start / Manual Stop) + Text Q&A Bar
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
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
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
                            modifier = Modifier.weight(1f)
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
                                    stopPlotReading()
                                    audioTranscribeError = null
                                    val recorded = qaAudioRecorder.stopAndCollect()
                                    if (recorded != null) {
                                        isTranscribingAudio = true
                                        scope.launch {
                                            val result = onTranscribeAudio(
                                                recorded.bytes,
                                                recorded.mimeType,
                                                "Domanda dell'utente su ${recommendation.title}."
                                            )
                                            isTranscribingAudio = false
                                            result.onSuccess { text ->
                                                onAskQuestion(text)
                                            }.onFailure { err ->
                                                audioTranscribeError = err.localizedMessage ?: "Audio non riconosciuto."
                                            }
                                        }
                                    }
                                }
                                .testTag("detail_qa_stop_button"),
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
                                .clickable { qaAudioRecorder.cancel() }
                                .testTag("detail_qa_cancel_button"),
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
                    // Embedded Gemini Mic Button (Manual Start/Stop)
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .border(BorderStroke(2.5.dp, MaterialTheme.colorScheme.outline), CircleShape)
                            .clickable(enabled = !uiState.isAnsweringQuestion && !isTranscribingAudio) {
                                stopPlotReading()
                                audioTranscribeError = null
                                if (!hasMicPermission) {
                                    onRequestMicPermission()
                                } else {
                                    qaAudioRecorder.resetError()
                                    qaAudioRecorder.startRecording()
                                }
                            }
                            .testTag("detail_qa_mic_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isTranscribingAudio) {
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
                        value = questionInput,
                        onValueChange = { questionInput = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.detail_qa_hint),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("detail_qa_text_input")
                    )

                    Button(
                        onClick = {
                            val trimmed = questionInput.trim()
                            if (trimmed.isNotEmpty()) {
                                stopPlotReading()
                                qaAudioRecorder.cancel()
                                onAskQuestion(trimmed)
                                questionInput = ""
                            }
                        },
                        enabled = questionInput.trim().isNotEmpty() && !uiState.isAnsweringQuestion && !isTranscribingAudio,
                        shape = RoundedCornerShape(2.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("detail_qa_send_button")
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

@Composable
private fun DetailFactRow(
    label: String,
    value: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun TitleQaBubble(turn: TitleQaTurn) {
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
                    MangaStampBadge(text = "RISPOSTA AI", inverted = true)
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
