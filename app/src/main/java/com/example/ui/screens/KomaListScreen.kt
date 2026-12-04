package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.data.model.WatchStatus
import com.example.ui.components.AlreadyWatchedDialog
import com.example.ui.components.ColorPosterFrame
import com.example.ui.components.CompactHomeNewsStrip
import com.example.ui.components.CompactSuggestionsStage
import com.example.ui.components.GeminiVoiceOrb
import com.example.ui.components.MangaPanel
import com.example.ui.components.MediaEditorSheet
import com.example.ui.components.RecommendationDetailSheet
import com.example.ui.components.ThumbsFeedbackSheet
import com.example.ui.components.VoiceStudioSheet
import com.example.viewmodel.KomaListViewModel
import com.example.viewmodel.ThumbsMode
import com.example.viewmodel.UiState
import com.example.voice.AudioRecordingState
import com.example.voice.ManualAudioRecorder
import java.util.Locale

private enum class HomeUpperMode {
    SUGGESTIONS,
    MY_LIST
}

@Composable
fun KomaListScreen(
    viewModel: KomaListViewModel,
    userDisplayName: String?,
    userEmail: String?,
    onSignOutClick: () -> Unit
) {
    val context = LocalContext.current

    val mediaItemsState by viewModel.mediaItemsState.collectAsStateWithLifecycle()
    val recommendationsState by viewModel.recommendationsState.collectAsStateWithLifecycle()
    val selectedStatus by viewModel.selectedStatus.collectAsStateWithLifecycle()
    val isRefreshingRecs by viewModel.isRefreshingRecommendations.collectAsStateWithLifecycle()
    val refreshingSlots by viewModel.refreshingSlotIndices.collectAsStateWithLifecycle()
    val recsError by viewModel.recommendationsError.collectAsStateWithLifecycle()
    val voiceUiState by viewModel.voiceUiState.collectAsStateWithLifecycle()
    val voiceChatHistory by viewModel.voiceChatHistory.collectAsStateWithLifecycle()
    val recommendationDetailState by viewModel.recommendationDetailState.collectAsStateWithLifecycle()
    val thumbsFeedbackState by viewModel.thumbsFeedbackState.collectAsStateWithLifecycle()
    val bannerMessage by viewModel.bannerMessage.collectAsStateWithLifecycle()
    val categoryQuotas by viewModel.categoryQuotas.collectAsStateWithLifecycle()
    val clockTickMs by viewModel.clockTickMs.collectAsStateWithLifecycle()
    val newsState by viewModel.newsState.collectAsStateWithLifecycle()
    val isRefreshingNews by viewModel.isRefreshingNews.collectAsStateWithLifecycle()
    val feedbackHistory by viewModel.feedbackHistory.collectAsStateWithLifecycle()

    var upperMode by remember { mutableStateOf(HomeUpperMode.SUGGESTIONS) }
    var showProfileMenu by remember { mutableStateOf(false) }
    var showVoiceStudio by remember { mutableStateOf(false) }
    var showEditorSheet by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<MediaItem?>(null) }
    var watchedPromptRec by remember { mutableStateOf<Recommendation?>(null) }
    var startRecordingAfterPermission by remember { mutableStateOf(false) }

    var hasMicPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    // 100% operator-controlled audio recorder (never stops on silence!)
    val audioRecorder = remember(context) { ManualAudioRecorder(context.applicationContext) }
    val recordingState by audioRecorder.state.collectAsStateWithLifecycle()

    // Lightweight Italian TTS so Home-orb Gemini replies can also be heard immediately.
    var homeTtsReady by remember { mutableStateOf(false) }
    var homeTtsEngine by remember { mutableStateOf<TextToSpeech?>(null) }
    var lastSpokenTurnId by remember {
        mutableStateOf(voiceChatHistory.lastOrNull { !it.isUser }?.id)
    }

    LaunchedEffect(context) {
        withFrameNanos { }
        var created: TextToSpeech? = null
        created = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                created?.language = Locale.ITALIAN
                homeTtsReady = true
            }
        }
        homeTtsEngine = created
    }

    DisposableEffect(audioRecorder) {
        onDispose {
            audioRecorder.release()
            homeTtsEngine?.stop()
            homeTtsEngine?.shutdown()
            homeTtsEngine = null
        }
    }

    val latestAssistantTurn = voiceChatHistory.lastOrNull { !it.isUser }
    LaunchedEffect(latestAssistantTurn?.id, homeTtsReady, showVoiceStudio, homeTtsEngine) {
        val engine = homeTtsEngine
        if (!showVoiceStudio && engine != null && homeTtsReady &&
            latestAssistantTurn != null && latestAssistantTurn.id != lastSpokenTurnId
        ) {
            lastSpokenTurnId = latestAssistantTurn.id
            engine.speak(
                latestAssistantTurn.text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "koma_home_gemini_${latestAssistantTurn.id}"
            )
        } else if (showVoiceStudio && latestAssistantTurn != null) {
            lastSpokenTurnId = latestAssistantTurn.id
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasMicPermission = granted
        if (granted && startRecordingAfterPermission) {
            audioRecorder.resetError()
            audioRecorder.startRecording()
        }
        startRecordingAfterPermission = false
    }

    fun handleCentralOrbClick() {
        homeTtsEngine?.stop()
        if (recordingState is AudioRecordingState.Recording) {
            val recorded = audioRecorder.stopAndCollect()
            if (recorded != null) {
                viewModel.executeVoiceAudio(
                    audioBytes = recorded.bytes,
                    mimeType = recorded.mimeType,
                    onHasSuggestedChoices = { showVoiceStudio = true }
                )
            }
        } else {
            viewModel.clearVoiceFeedback()
            if (hasMicPermission) {
                audioRecorder.resetError()
                audioRecorder.startRecording()
            } else {
                startRecordingAfterPermission = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val allItems = (mediaItemsState as? UiState.Success)?.data.orEmpty()
    val countsByStatus = remember(allItems) {
        WatchStatus.entries.associateWith { status ->
            allItems.count { it.resolvedStatus() == status }
        }
    }
    val statusItems = remember(allItems, selectedStatus) {
        allItems.filter { it.resolvedStatus() == selectedStatus }
    }
    val hasNewsSources = allItems.isNotEmpty() ||
        feedbackHistory.any { it.resolvedVote() == FeedbackVote.UP }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            val isTightViewport = maxHeight < 580.dp
            val containerModifier = if (isTightViewport) {
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .align(Alignment.TopCenter)
                    .verticalScroll(rememberScrollState())
            } else {
                Modifier
                    .fillMaxSize()
                    .widthIn(max = 640.dp)
                    .align(Alignment.TopCenter)
            }

            Column(
                modifier = containerModifier,
                verticalArrangement = if (isTightViewport) Arrangement.spacedBy(12.dp) else Arrangement.Top
            ) {
                // 1. Minimal Single-Row Header
                MinimalTopBar(
                    userDisplayName = userDisplayName,
                    userEmail = userEmail,
                    showProfileMenu = showProfileMenu,
                    onAddManualClick = {
                        editingItem = null
                        showEditorSheet = true
                    },
                    onProfileMenuToggle = { showProfileMenu = it },
                    onSignOutClick = onSignOutClick
                )

                // Compact dismissible status notice when a voice/list action finishes
                AnimatedVisibility(visible = bannerMessage != null) {
                    bannerMessage?.let { banner ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 2.dp)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("status_banner"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = banner.text,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.cd_close),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clickable { viewModel.dismissBanner() }
                            )
                        }
                    }
                }

                // 2. Upper Stage: Minimal Mode Switcher (CONSIGLI | MIA LISTA) + Refresh
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HomeModeTab(
                        label = stringResource(R.string.home_tab_suggestions),
                        selected = upperMode == HomeUpperMode.SUGGESTIONS,
                        onClick = { upperMode = HomeUpperMode.SUGGESTIONS },
                        tag = "home_mode_suggestions",
                        modifier = Modifier.weight(1f)
                    )
                    HomeModeTab(
                        label = "${stringResource(R.string.home_tab_my_list)} (${allItems.size})",
                        selected = upperMode == HomeUpperMode.MY_LIST,
                        onClick = { upperMode = HomeUpperMode.MY_LIST },
                        tag = "home_mode_my_list",
                        modifier = Modifier.weight(1f)
                    )
                    if (upperMode == HomeUpperMode.SUGGESTIONS) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                .clickable(enabled = !isRefreshingRecs) {
                                    viewModel.refreshTop3Recommendations()
                                }
                                .testTag("refresh_suggestions_button"),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isRefreshingRecs) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = stringResource(R.string.suggestions_refresh),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                if (upperMode == HomeUpperMode.SUGGESTIONS) {
                    CompactSuggestionsStage(
                        recommendationsState = recommendationsState,
                        categoryQuotas = categoryQuotas,
                        nowMs = clockTickMs,
                        isRefreshingAll = isRefreshingRecs,
                        refreshingSlots = refreshingSlots,
                        errorMessage = recsError,
                        onRefreshAll = { viewModel.refreshTop3Recommendations() },
                        onThumbsUp = { rec ->
                            viewModel.openThumbsFeedbackForRecommendation(rec, ThumbsMode.UP)
                        },
                        onThumbsDown = { rec ->
                            viewModel.openThumbsFeedbackForRecommendation(rec, ThumbsMode.DOWN)
                        },
                        onOpenDetails = { rec -> viewModel.openRecommendationDetails(rec) }
                    )
                } else {
                    CompactMyListStage(
                        itemsState = mediaItemsState,
                        selectedStatus = selectedStatus,
                        countsByStatus = countsByStatus,
                        filteredItems = statusItems,
                        onSelectStatus = viewModel::selectStatus,
                        onOpenItem = { item ->
                            editingItem = item
                            showEditorSheet = true
                        },
                        onIncrementEpisode = { item -> viewModel.stepEpisode(item, +1L) }
                    )
                }

                // 3. CENTER HERO: Sculptural Gemini Voice Assistant Circle
                val orbBoxModifier = if (isTightViewport) {
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .weight(1f)
                }

                Box(
                    modifier = orbBoxModifier,
                    contentAlignment = Alignment.Center
                ) {
                    val orbError = (recordingState as? AudioRecordingState.Error)?.message
                        ?: voiceUiState.error
                    GeminiVoiceOrb(
                        recordingState = recordingState,
                        isProcessing = voiceUiState.isProcessing,
                        lastReplyPreview = latestAssistantTurn?.text,
                        errorMessage = orbError,
                        onOrbClick = { handleCentralOrbClick() },
                        onCancelRecording = { audioRecorder.cancel() },
                        onOpenChatClick = {
                            homeTtsEngine?.stop()
                            audioRecorder.cancel()
                            showVoiceStudio = true
                        }
                    )
                }

                // 4. BOTTOM ZONE: Compact Single-Row News Strip
                CompactHomeNewsStrip(
                    newsState = newsState,
                    hasTrackedOrInterestedTitles = hasNewsSources,
                    isRefreshing = isRefreshingNews,
                    onRefresh = { viewModel.refreshSeriesNews() },
                    onAddNewsReleaseToPlan = { news -> viewModel.addNewsReleaseToPlan(news) },
                    onOpenTrackedItem = { itemId ->
                        val found = allItems.firstOrNull { it.id == itemId }
                        if (found != null) {
                            editingItem = found
                            showEditorSheet = true
                        }
                    },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
        }
    }

    // Conversational Gemini Assistant Modal Sheet (for browsing chat history, typing, or picking AI recommendations)
    if (showVoiceStudio) {
        VoiceStudioSheet(
            hasMicPermission = hasMicPermission,
            recordingState = recordingState,
            voiceUiState = voiceUiState,
            chatHistory = voiceChatHistory,
            onRequestMicPermission = {
                startRecordingAfterPermission = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onStartRecording = {
                audioRecorder.resetError()
                audioRecorder.startRecording()
            },
            onStopAndSendRecording = {
                val recorded = audioRecorder.stopAndCollect()
                if (recorded != null) {
                    viewModel.executeVoiceAudio(
                        audioBytes = recorded.bytes,
                        mimeType = recorded.mimeType
                    )
                }
            },
            onCancelRecording = { audioRecorder.cancel() },
            onSubmitCommandText = { text -> viewModel.executeVoiceCommand(text) },
            onAddChoice = { choice, status -> viewModel.addConversationalChoice(choice, status) },
            onClearChat = { viewModel.clearVoiceChat() },
            onDismiss = {
                audioRecorder.cancel()
                showVoiceStudio = false
            }
        )
    }

    // "Già visto" Prompt: Watched All vs Partial Episode (Manual-Stop Voice or Number)
    watchedPromptRec?.let { rec ->
        AlreadyWatchedDialog(
            recommendation = rec,
            hasMicPermission = hasMicPermission,
            onRequestMicPermission = {
                startRecordingAfterPermission = false
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onTranscribeAudio = { bytes, mime, hint ->
                viewModel.transcribeVoiceAudio(bytes, mime, hint)
            },
            onConfirmWatchedAll = {
                viewModel.markRecommendationAlreadyWatched(
                    recommendation = rec,
                    completedAll = true
                )
                watchedPromptRec = null
            },
            onConfirmPartialEpisode = { ep ->
                viewModel.markRecommendationAlreadyWatched(
                    recommendation = rec,
                    completedAll = false,
                    reachedEpisode = ep
                )
                watchedPromptRec = null
            },
            onDismiss = { watchedPromptRec = null }
        )
    }

    // Recommendation Extended Plot Details, Expressive AI "LEGGI" Narration, 2 Trailers & Interactive Gemini Q&A
    if (recommendationDetailState.recommendation != null) {
        RecommendationDetailSheet(
            uiState = recommendationDetailState,
            hasMicPermission = hasMicPermission,
            onRequestMicPermission = {
                startRecordingAfterPermission = false
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onRetryDetails = { viewModel.retryRecommendationDetails() },
            onPreparePlotNarration = { rec, details -> viewModel.preparePlotNarration(rec, details) },
            onTranscribeAudio = { bytes, mime, hint ->
                viewModel.transcribeVoiceAudio(bytes, mime, hint)
            },
            onAskQuestion = { question ->
                viewModel.askQuestionAboutSelectedRecommendation(question)
            },
            onVote = { rec, vote ->
                val mode = if (vote == FeedbackVote.UP) ThumbsMode.UP else ThumbsMode.DOWN
                viewModel.openThumbsFeedbackForRecommendation(rec, mode)
            },
            onDismiss = { viewModel.closeRecommendationDetails() }
        )
    }

    // Clear Feedback Sheets:
    // Mi interessa (Lo vorrei vedere / Già visto / Non mi interessa) &
    // Scarta (Non l'ho visto / Non mi interessa / Non mi piace + Confronto Gemini)
    if (thumbsFeedbackState.target != null && thumbsFeedbackState.mode != null) {
        ThumbsFeedbackSheet(
            uiState = thumbsFeedbackState,
            hasMicPermission = hasMicPermission,
            onRequestMicPermission = {
                startRecordingAfterPermission = false
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            },
            onTranscribeAudio = { bytes, mime, hint ->
                viewModel.transcribeVoiceAudio(bytes, mime, hint)
            },
            onSelectThumbsUpChoice = { choice ->
                viewModel.handleThumbsUpChoice(
                    choice = choice,
                    onOpenWatchedPrompt = { rec -> watchedPromptRec = rec }
                )
            },
            onSelectThumbsDownChoice = { choice ->
                viewModel.handleThumbsDownChoice(choice)
            },
            onSendObjection = { objection ->
                viewModel.sendThumbsDownObjection(objection)
            },
            onGiveChanceAfterDebate = { viewModel.giveChanceAfterDebate() },
            onConfirmDiscardAfterDebate = { viewModel.confirmDiscardAfterDebate() },
            onDismiss = { viewModel.closeThumbsFeedback() }
        )
    }

    // Manual Add / Edit Media Modal Sheet
    if (showEditorSheet) {
        MediaEditorSheet(
            editingItem = editingItem,
            initialStatus = selectedStatus,
            onDismiss = {
                showEditorSheet = false
                editingItem = null
            },
            onLookupPoster = { title, type -> viewModel.lookupPosterPreview(title, type) },
            onLookupTrailers = { title, type, thumb -> viewModel.lookupTrailers(title, type, thumb) },
            onThumbsUpClick = { item ->
                showEditorSheet = false
                editingItem = null
                viewModel.openThumbsFeedbackForMediaItem(item, ThumbsMode.UP)
            },
            onThumbsDownClick = { item ->
                showEditorSheet = false
                editingItem = null
                viewModel.openThumbsFeedbackForMediaItem(item, ThumbsMode.DOWN)
            },
            onSave = { id, title, type, status, curEp, totEp, rating, genres, posterUrl, notes, year ->
                viewModel.saveMediaItem(
                    editingId = id,
                    title = title,
                    mediaType = type,
                    watchStatus = status,
                    currentEpisode = curEp,
                    totalEpisodes = totEp,
                    rating = rating,
                    genres = genres,
                    posterUrl = posterUrl,
                    notes = notes,
                    releaseYear = year
                )
            },
            onDelete = if (editingItem != null) {
                { item -> viewModel.deleteMediaItem(item) }
            } else null
        )
    }
}

@Composable
private fun MinimalTopBar(
    userDisplayName: String?,
    userEmail: String?,
    showProfileMenu: Boolean,
    onAddManualClick: () -> Unit,
    onProfileMenuToggle: (Boolean) -> Unit,
    onSignOutClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "KOMALIST",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onAddManualClick,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("add_manual_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.action_add_manual),
                    tint = MaterialTheme.colorScheme.onBackground
                )
            }

            Box {
                IconButton(
                    onClick = { onProfileMenuToggle(true) },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("profile_menu_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = stringResource(R.string.cd_profile_menu),
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }

                DropdownMenu(
                    expanded = showProfileMenu,
                    onDismissRequest = { onProfileMenuToggle(false) },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surface)
                ) {
                    if (!userDisplayName.isNullOrBlank() || !userEmail.isNullOrBlank()) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    if (!userDisplayName.isNullOrBlank()) {
                                        Text(
                                            text = userDisplayName,
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                    }
                                    if (!userEmail.isNullOrBlank()) {
                                        Text(
                                            text = userEmail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            },
                            onClick = { onProfileMenuToggle(false) }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.sign_out)) },
                        leadingIcon = {
                            Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null)
                        },
                        onClick = {
                            onProfileMenuToggle(false)
                            onSignOutClick()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeModeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(38.dp)
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface
            )
            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
            .clickable { onClick() }
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Compact horizontal single-screen view of the user's tracked list (same height as Suggestions)
 * so switching between CONSIGLI and MIA LISTA never scrolls or disturbs the central Gemini orb.
 */
@Composable
private fun CompactMyListStage(
    itemsState: UiState<List<MediaItem>>,
    selectedStatus: WatchStatus,
    countsByStatus: Map<WatchStatus, Int>,
    filteredItems: List<MediaItem>,
    onSelectStatus: (WatchStatus) -> Unit,
    onOpenItem: (MediaItem) -> Unit,
    onIncrementEpisode: (MediaItem) -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            WatchStatus.entries.forEach { status ->
                val selected = selectedStatus == status
                val count = countsByStatus[status] ?: 0
                val shortLabel = when (status) {
                    WatchStatus.WATCHING -> "IN CORSO"
                    WatchStatus.WATCHED -> "VISTI"
                    WatchStatus.PLAN_TO_WATCH -> "DA VEDERE"
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surface
                        )
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                        .clickable { onSelectStatus(status) }
                        .testTag("status_tab_${status.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "$shortLabel ($count)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selected) MaterialTheme.colorScheme.onPrimary
                        else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        when (itemsState) {
            is UiState.Loading -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(156.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            is UiState.Error -> {
                MangaPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(156.dp)
                        .padding(horizontal = 16.dp),
                    shadowOffset = 3.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = itemsState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            is UiState.Success -> {
                if (filteredItems.isEmpty()) {
                    MangaPanel(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(156.dp)
                            .padding(horizontal = 16.dp),
                        shadowOffset = 3.dp
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(18.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Nessun titolo qui. Tocca il cerchio Gemini qui sotto e dì \"Aggiungi…\" oppure premi + in alto.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(156.dp)
                    ) {
                        items(filteredItems, key = { it.id }) { item ->
                            CompactTrackedCard(
                                item = item,
                                onClick = { onOpenItem(item) },
                                onIncrementEpisode = { onIncrementEpisode(item) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactTrackedCard(
    item: MediaItem,
    onClick: () -> Unit,
    onIncrementEpisode: () -> Unit
) {
    val type = item.resolvedType()
    MangaPanel(
        modifier = Modifier
            .width(260.dp)
            .height(152.dp)
            .clickable { onClick() }
            .testTag("media_item_card_${item.id}"),
        shadowOffset = 3.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ColorPosterFrame(
                title = item.title,
                posterUrl = item.posterUrl,
                mediaType = type,
                badgeText = null,
                modifier = Modifier
                    .width(86.dp)
                    .height(130.dp)
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(130.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = type.shortBadge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.rating > 0L) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "${item.rating}/10",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                if (type != MediaType.MOVIE) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val epLabel = if (item.totalEpisodes > 0L) {
                            "EP ${item.currentEpisode}/${item.totalEpisodes}"
                        } else {
                            "EP ${item.currentEpisode}"
                        }
                        Text(
                            text = epLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            modifier = Modifier
                                .height(36.dp)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                .clickable { onIncrementEpisode() }
                                .padding(horizontal = 10.dp)
                                .testTag("ep_inc_${item.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.cd_increment_ep),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "1",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                } else {
                    Text(
                        text = item.resolvedStatus().labelIt.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
