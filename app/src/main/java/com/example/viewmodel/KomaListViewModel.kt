package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.ConversationalChoice
import com.example.data.ai.MangaAiService
import com.example.data.ai.ParsedVoiceCommand
import com.example.data.ai.PlotNarrationResult
import com.example.data.ai.RecommendationDeepDetails
import com.example.data.ai.TitleQaTurn
import com.example.data.ai.VoiceActionType
import com.example.data.ai.VoiceChatTurn
import com.example.voice.ItalianVoiceIntentExtractor
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.data.model.SuggestionFeedback
import com.example.data.model.WatchStatus
import com.example.data.remote.PosterSearchService
import com.example.data.remote.ResolvedMediaMeta
import com.example.data.remote.SeriesNewsItem
import com.example.data.remote.SeriesNewsService
import com.example.data.remote.SeriesTrailerPair
import com.example.data.remote.TrailerSearchService
import com.example.data.repository.KomaListRepository
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.example.data.ai.AiRecommendationDraft

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

data class BannerMessage(
    val id: Long = System.currentTimeMillis(),
    val text: String,
    val isError: Boolean = false,
    val quickAddRecommendation: Recommendation? = null
)

data class VoiceUiState(
    val isProcessing: Boolean = false,
    val lastTranscript: String = "",
    val lastResponse: String? = null,
    val extractedCommandLabel: String? = null,
    val extractedEntities: List<String> = emptyList(),
    val error: String? = null
)

data class RecommendationDetailUiState(
    val recommendation: Recommendation? = null,
    val isLoadingDetails: Boolean = false,
    val details: RecommendationDeepDetails? = null,
    val detailsError: String? = null,
    val trailers: SeriesTrailerPair? = null,
    val isLoadingTrailers: Boolean = false,
    val qaHistory: List<TitleQaTurn> = emptyList(),
    val isAnsweringQuestion: Boolean = false,
    val streamingQaText: String = "",
    val qaError: String? = null
)

data class FeedbackTarget(
    val title: String,
    val mediaType: MediaType,
    val posterUrl: String?,
    val pitchOrNotes: String?,
    val genres: List<String> = emptyList(),
    val estimatedEpisodes: Long = 0L,
    val recommendation: Recommendation? = null,
    val existingMediaItem: MediaItem? = null
)

enum class ThumbsMode { UP, DOWN }

enum class ThumbsUpChoice {
    WATCHED,
    WANT_TO_WATCH,
    NOT_INTERESTED
}

enum class ThumbsDownChoice(val labelIt: String, val reasonText: String) {
    NOT_SEEN("NON L'HO VISTO", "Non l'ho visto"),
    NOT_INTERESTED("NON MI INTERESSA", "Non mi interessa"),
    DISLIKE("NON MI PIACE", "Non mi piace")
}

data class ThumbsFeedbackUiState(
    val target: FeedbackTarget? = null,
    val mode: ThumbsMode? = null,
    val debateHistory: List<TitleQaTurn> = emptyList(),
    val isDebating: Boolean = false,
    val streamingDebateText: String = "",
    val debateError: String? = null
)

class KomaListViewModel(
    private val repository: KomaListRepository,
    private val aiService: MangaAiService,
    private val posterService: PosterSearchService,
    private val currentUserId: String,
    private val trailerService: TrailerSearchService = TrailerSearchService(),
    private val newsService: SeriesNewsService = SeriesNewsService()
) : ViewModel() {

    val mediaItemsState: StateFlow<UiState<List<MediaItem>>> = repository
        .observeMediaItems(currentUserId)
        .map<List<MediaItem>, UiState<List<MediaItem>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing media items", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Impossibile caricare la tua lista."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val recommendationsState: StateFlow<UiState<List<Recommendation>>> = repository
        .observeRecommendations(currentUserId)
        .map<List<Recommendation>, UiState<List<Recommendation>>> { UiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing recommendations", rootError)
            emit(UiState.Error(rootError.localizedMessage ?: "Impossibile caricare i consigli."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = UiState.Loading
        )

    val feedbackHistory: StateFlow<List<SuggestionFeedback>> = repository
        .observeSuggestionFeedback(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing feedback history", firestoreError ?: error)
            emit(emptyList())
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
            initialValue = emptyList()
        )

    private val _selectedStatus = MutableStateFlow(WatchStatus.WATCHING)
    val selectedStatus: StateFlow<WatchStatus> = _selectedStatus.asStateFlow()

    private val _selectedTypeFilter = MutableStateFlow<MediaType?>(null)
    val selectedTypeFilter: StateFlow<MediaType?> = _selectedTypeFilter.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isRefreshingRecommendations = MutableStateFlow(false)
    val isRefreshingRecommendations: StateFlow<Boolean> = _isRefreshingRecommendations.asStateFlow()

    private val _refreshingSlotIndices = MutableStateFlow<Set<Int>>(emptySet())
    val refreshingSlotIndices: StateFlow<Set<Int>> = _refreshingSlotIndices.asStateFlow()

    private val _recommendationsError = MutableStateFlow<String?>(null)
    val recommendationsError: StateFlow<String?> = _recommendationsError.asStateFlow()

    private val _activeRecommendationAnchor = MutableStateFlow<String?>(null)
    val activeRecommendationAnchor: StateFlow<String?> = _activeRecommendationAnchor.asStateFlow()

    private val _voiceUiState = MutableStateFlow(VoiceUiState())
    val voiceUiState: StateFlow<VoiceUiState> = _voiceUiState.asStateFlow()

    private val _voiceChatHistory = MutableStateFlow<List<VoiceChatTurn>>(emptyList())
    val voiceChatHistory: StateFlow<List<VoiceChatTurn>> = _voiceChatHistory.asStateFlow()

    private val _recommendationDetailState = MutableStateFlow(RecommendationDetailUiState())
    val recommendationDetailState: StateFlow<RecommendationDetailUiState> =
        _recommendationDetailState.asStateFlow()

    private val _thumbsFeedbackState = MutableStateFlow(ThumbsFeedbackUiState())
    val thumbsFeedbackState: StateFlow<ThumbsFeedbackUiState> = _thumbsFeedbackState.asStateFlow()

    private val _bannerMessage = MutableStateFlow<BannerMessage?>(null)
    val bannerMessage: StateFlow<BannerMessage?> = _bannerMessage.asStateFlow()

    private val _newsState = MutableStateFlow<UiState<List<SeriesNewsItem>>>(UiState.Success(emptyList()))
    val newsState: StateFlow<UiState<List<SeriesNewsItem>>> = _newsState.asStateFlow()

    private val _isRefreshingNews = MutableStateFlow(false)
    val isRefreshingNews: StateFlow<Boolean> = _isRefreshingNews.asStateFlow()

    private var lastNewsSignature: String? = null

    private val _optimisticQuotaTimestamps = MutableStateFlow<Map<MediaType, List<Long>>>(emptyMap())
    private val _clockTickMs = MutableStateFlow(System.currentTimeMillis())
    val clockTickMs: StateFlow<Long> = _clockTickMs.asStateFlow()

    val categoryQuotas: StateFlow<Map<MediaType, CategoryDailyQuota>> = combine(
        feedbackHistory,
        _optimisticQuotaTimestamps,
        _clockTickMs
    ) { history, optimistic, nowMs ->
        DailyRecommendationQuota.computeAll(
            feedbackHistory = history,
            optimisticActionTimestamps = optimistic,
            nowMs = nowMs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = DailyRecommendationQuota.computeAll(emptyList())
    )

    private val detailsCache = mutableMapOf<String, RecommendationDeepDetails>()
    private val qaHistoryCache = mutableMapOf<String, List<TitleQaTurn>>()
    private val plotNarrationCache = mutableMapOf<String, PlotNarrationResult>()
    private var detailsFetchJob: Job? = null
    private val backfilledRecKeys = mutableSetOf<String>()
    private val backfilledMediaIds = mutableSetOf<String>()
    private val prefetchedByCategory = mutableMapOf<MediaType, ArrayDeque<Pair<AiRecommendationDraft, ResolvedMediaMeta>>>()
    private val prewarmingCategories = mutableSetOf<MediaType>()
    private val repairingSlotIndices = mutableSetOf<Int>()

    private var initialBootstrapAttempted = false

    init {
        // Tick every 30s so 24h cooldown timers stay accurate and unlock automatically.
        viewModelScope.launch {
            while (true) {
                delay(30_000L)
                _clockTickMs.value = System.currentTimeMillis()
            }
        }

        // Automatically generate initial 3 recommendations (Anime, Serie TV, Film) once when empty,
        // auto-repair any legacy/mismatched Firestore slots (e.g. missing Anime in slot 0),
        // backfill missing real previews, and pre-warm 1 instant replacement per unlocked category.
        viewModelScope.launch {
            recommendationsState.collect { state ->
                if (state is UiState.Success) {
                    if (state.data.isEmpty() && !initialBootstrapAttempted) {
                        initialBootstrapAttempted = true
                        refreshTop3Recommendations()
                    } else if (state.data.isNotEmpty()) {
                        repairMismatchedCanonicalSlots(state.data)
                        val validRecs = state.data.filter { rec ->
                            val idx = rec.slotIndex.toInt().coerceIn(0, 2)
                            rec.resolvedType() == DailyRecommendationQuota.mediaTypeForSlot(idx)
                        }
                        ensureRealRecommendationPreviews(validRecs)
                        DailyRecommendationQuota.canonicalSlots.forEach { (_, cat) ->
                            if (!quotaFor(cat).isLocked) {
                                prewarmCategoryReplacement(cat)
                            }
                        }
                    }
                }
            }
        }

        // Silently backfill missing real previews for any tracked media items in the user's library.
        viewModelScope.launch {
            mediaItemsState.collect { state ->
                if (state is UiState.Success && state.data.isNotEmpty()) {
                    ensureRealMediaItemPreviews(state.data)
                }
            }
        }

        // Automatically fetch live release news (new episodes, new seasons, sequel movies)
        // whenever the user's tracked list or interested feedback set changes.
        viewModelScope.launch {
            combine(mediaItemsState, feedbackHistory) { mediaState, history ->
                mediaState to history
            }.collect { (mediaState, history) ->
                if (mediaState is UiState.Success) {
                    val items = mediaState.data
                    val interested = history.filter { it.resolvedVote() == FeedbackVote.UP }
                    val signature = buildString {
                        items.sortedBy { it.title.lowercase() }.forEach {
                            append(it.title.trim().lowercase()).append('|')
                                .append(it.mediaType).append('|')
                                .append(it.watchStatus).append(';')
                        }
                        append('#')
                        interested.take(15).forEach {
                            append(it.title.trim().lowercase()).append('|').append(it.mediaType).append(';')
                        }
                    }
                    if (items.isEmpty() && interested.isEmpty()) {
                        lastNewsSignature = signature
                        _newsState.value = UiState.Success(emptyList())
                    } else if (signature != lastNewsSignature) {
                        lastNewsSignature = signature
                        fetchSeriesNewsInternal(
                            trackedItems = items,
                            feedback = history,
                            forceRefresh = false
                        )
                    }
                }
            }
        }
    }

    fun refreshSeriesNews() {
        val items = currentTrackedList()
        val history = feedbackHistory.value
        val hasInterested = history.any { it.resolvedVote() == FeedbackVote.UP }
        if (items.isEmpty() && !hasInterested) {
            _newsState.value = UiState.Success(emptyList())
            return
        }
        viewModelScope.launch {
            fetchSeriesNewsInternal(
                trackedItems = items,
                feedback = history,
                forceRefresh = true
            )
        }
    }

    private suspend fun fetchSeriesNewsInternal(
        trackedItems: List<MediaItem>,
        feedback: List<SuggestionFeedback>,
        forceRefresh: Boolean
    ) {
        if (_isRefreshingNews.value && !forceRefresh) return
        _isRefreshingNews.value = true
        val hadExisting = (_newsState.value as? UiState.Success)?.data?.isNotEmpty() == true
        if (!hadExisting) {
            _newsState.value = UiState.Loading
        }
        try {
            val news = newsService.fetchNewsForUser(
                trackedItems = trackedItems,
                feedbackHistory = feedback,
                forceRefresh = forceRefresh
            )
            _newsState.value = UiState.Success(news)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Failed loading series news", e)
            if (!hadExisting) {
                _newsState.value = UiState.Error(
                    e.localizedMessage ?: "Impossibile caricare le news al momento."
                )
            }
        } finally {
            _isRefreshingNews.value = false
        }
    }

    fun addNewsReleaseToPlan(news: SeriesNewsItem) {
        viewModelScope.launch {
            val existing = findMatchingItem(null, news.newReleaseTitle)
            if (existing != null) {
                showBanner("\"${existing.title}\" è già nella tua lista (${existing.resolvedStatus().labelIt})!")
                return@launch
            }
            val result = repository.addMediaItem(
                userId = currentUserId,
                title = news.newReleaseTitle,
                mediaType = news.mediaType,
                watchStatus = WatchStatus.PLAN_TO_WATCH,
                currentEpisode = 0L,
                totalEpisodes = news.totalEpisodes.coerceAtLeast(if (news.mediaType == MediaType.MOVIE) 1L else 0L),
                rating = 0L,
                genres = emptyList(),
                posterUrl = news.posterUrl,
                notes = "${news.kind.badgeIt}: ${news.dateLabel} • ${news.summary}"
            )
            if (result.isSuccess) {
                val newId = result.getOrNull()
                if (news.posterUrl.isNullOrBlank() && !newId.isNullOrBlank()) {
                    enrichItemMetadataInBackground(newId, news.newReleaseTitle, news.mediaType)
                }
                _selectedStatus.value = WatchStatus.PLAN_TO_WATCH
                showBanner("\"${news.newReleaseTitle}\" aggiunto in Da guardare!")
            } else {
                showBanner(
                    text = result.exceptionOrNull()?.localizedMessage ?: "Errore salvataggio titolo.",
                    isError = true
                )
            }
        }
    }

    private fun quotaFor(mediaType: MediaType): CategoryDailyQuota {
        val nowMs = System.currentTimeMillis()
        val currentMap = DailyRecommendationQuota.computeAll(
            feedbackHistory = feedbackHistory.value,
            optimisticActionTimestamps = _optimisticQuotaTimestamps.value,
            nowMs = nowMs
        )
        return currentMap[mediaType] ?: CategoryDailyQuota(mediaType = mediaType, usedCount = 0)
    }

    private fun recordOptimisticQuotaAction(mediaType: MediaType): CategoryDailyQuota {
        val nowMs = System.currentTimeMillis()
        _optimisticQuotaTimestamps.update { current ->
            val updatedList = (current[mediaType].orEmpty() + nowMs).takeLast(12)
            current + (mediaType to updatedList)
        }
        _clockTickMs.value = nowMs
        return quotaFor(mediaType)
    }

    private fun prewarmCategoryReplacement(mediaType: MediaType) {
        val queue = prefetchedByCategory.getOrPut(mediaType) { ArrayDeque() }
        if (queue.isNotEmpty() || mediaType in prewarmingCategories) return
        if (quotaFor(mediaType).isLocked) return

        prewarmingCategories.add(mediaType)
        viewModelScope.launch {
            try {
                val drafts = aiService.generateRecommendations(
                    count = 2,
                    trackedItems = currentTrackedList(),
                    feedbackHistory = feedbackHistory.value,
                    currentRecommendations = currentRecList(),
                    basedOnTitle = _activeRecommendationAnchor.value,
                    preferredType = mediaType
                )
                val resolved = drafts.map { draft ->
                    async {
                        val meta = posterService.lookup(
                            title = draft.title,
                            mediaType = mediaType,
                            preferSceneStill = true
                        )
                        draft.copy(mediaType = mediaType) to meta
                    }
                }.awaitAll()

                val targetQueue = prefetchedByCategory.getOrPut(mediaType) { ArrayDeque() }
                resolved.forEach { pair ->
                    if (targetQueue.none { it.first.title.equals(pair.first.title, ignoreCase = true) }) {
                        targetQueue.addLast(pair)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Background prewarm skipped for $mediaType: ${e.message}")
            } finally {
                prewarmingCategories.remove(mediaType)
            }
        }
    }

    private fun popValidPrefetched(
        mediaType: MediaType,
        excludedTitlesLower: Set<String>
    ): Pair<AiRecommendationDraft, ResolvedMediaMeta>? {
        val queue = prefetchedByCategory[mediaType] ?: return null
        while (queue.isNotEmpty()) {
            val candidate = queue.removeFirst()
            if (candidate.first.title.trim().lowercase() !in excludedTitlesLower) {
                return candidate
            }
        }
        return null
    }

    /**
     * Ensures Firestore slots strictly hold:
     * Slot 0 = ANIME, Slot 1 = TV_SERIES, Slot 2 = MOVIE.
     * Repairs any missing or legacy mismatched slot automatically WITHOUT consuming the 3/day quota.
     */
    private fun repairMismatchedCanonicalSlots(recs: List<Recommendation>) {
        if (_isRefreshingRecommendations.value) return
        val bySlot = recs.associateBy { it.slotIndex.toInt() }

        DailyRecommendationQuota.canonicalSlots.forEach { (slotIdx, requiredType) ->
            val current = bySlot[slotIdx]
            if (current != null && current.resolvedType() == requiredType) return@forEach
            if (slotIdx in repairingSlotIndices || slotIdx in _refreshingSlotIndices.value) return@forEach

            repairingSlotIndices.add(slotIdx)
            viewModelScope.launch {
                _refreshingSlotIndices.update { it + slotIdx }
                try {
                    // Reuse an existing valid item of requiredType that happened to sit in another wrong slot
                    // (e.g., MOVIE migrating from old slot 1 -> canonical slot 2) for instant zero-latency repair.
                    val misplacedMatch = recs.firstOrNull { candidate ->
                        candidate.resolvedType() == requiredType &&
                            candidate.slotIndex.toInt() != slotIdx &&
                            DailyRecommendationQuota.mediaTypeForSlot(candidate.slotIndex.toInt()) != requiredType
                    }

                    if (misplacedMatch != null) {
                        repository.saveRecommendationSlot(
                            userId = currentUserId,
                            slotIndex = slotIdx,
                            title = misplacedMatch.title,
                            mediaType = requiredType,
                            pitch = misplacedMatch.pitch,
                            basedOn = misplacedMatch.basedOn.orEmpty(),
                            genres = misplacedMatch.genres,
                            estimatedEpisodes = misplacedMatch.estimatedEpisodes,
                            posterUrl = misplacedMatch.posterUrl,
                            alreadyExists = current != null
                        )
                    } else {
                        val excludedLower = (
                            currentTrackedList().map { it.title.trim().lowercase() } +
                                feedbackHistory.value.map { it.title.trim().lowercase() } +
                                currentRecList().map { it.title.trim().lowercase() }
                            ).toSet()

                        val cachedPair = popValidPrefetched(requiredType, excludedLower)
                        val (draft, meta) = if (cachedPair != null) {
                            cachedPair
                        } else {
                            val generated = aiService.generateRecommendations(
                                count = 1,
                                trackedItems = currentTrackedList(),
                                feedbackHistory = feedbackHistory.value,
                                currentRecommendations = currentRecList(),
                                basedOnTitle = null,
                                preferredType = requiredType
                            ).firstOrNull()?.copy(mediaType = requiredType) ?: return@launch

                            val resolvedMeta = posterService.lookup(
                                title = generated.title,
                                mediaType = requiredType,
                                preferSceneStill = true
                            )
                            generated to resolvedMeta
                        }

                        repository.saveRecommendationSlot(
                            userId = currentUserId,
                            slotIndex = slotIdx,
                            title = draft.title,
                            mediaType = requiredType,
                            pitch = draft.pitch,
                            basedOn = draft.basedOn,
                            genres = draft.genres.ifEmpty { meta.genres },
                            estimatedEpisodes = meta.totalEpisodes ?: draft.estimatedEpisodes,
                            posterUrl = meta.posterUrl,
                            alreadyExists = current != null
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Auto-repair failed for slot $slotIdx ($requiredType)", e)
                } finally {
                    _refreshingSlotIndices.update { it - slotIdx }
                    repairingSlotIndices.remove(slotIdx)
                }
            }
        }
    }

    private fun ensureRealRecommendationPreviews(recs: List<Recommendation>) {
        recs.forEach { rec ->
            val key = "${rec.slotIndex}|${rec.title.trim().lowercase()}"
            if (key in backfilledRecKeys) return@forEach
            backfilledRecKeys.add(key)

            viewModelScope.launch {
                val meta = posterService.lookup(
                    title = rec.title,
                    mediaType = rec.resolvedType(),
                    preferSceneStill = true
                )
                val preferredUrl = meta.sceneUrl ?: meta.posterUrl
                val needsUpdate = !preferredUrl.isNullOrBlank() && (
                    rec.posterUrl.isNullOrBlank() ||
                        (!meta.sceneUrl.isNullOrBlank() && rec.posterUrl != meta.sceneUrl)
                    )
                if (needsUpdate) {
                    repository.saveRecommendationSlot(
                        userId = currentUserId,
                        slotIndex = rec.slotIndex.toInt().coerceIn(0, 2),
                        title = rec.title,
                        mediaType = rec.resolvedType(),
                        pitch = rec.pitch,
                        basedOn = rec.basedOn.orEmpty(),
                        genres = rec.genres.ifEmpty { meta.genres },
                        estimatedEpisodes = rec.estimatedEpisodes.takeIf { it > 0L }
                            ?: meta.totalEpisodes
                            ?: 12L,
                        posterUrl = preferredUrl
                    )
                }
            }
        }
    }

    private fun ensureRealMediaItemPreviews(items: List<MediaItem>) {
        items.filter { it.posterUrl.isNullOrBlank() && it.id.isNotBlank() }.forEach { item ->
            if (item.id in backfilledMediaIds) return@forEach
            backfilledMediaIds.add(item.id)

            viewModelScope.launch {
                val meta = posterService.lookup(
                    title = item.title,
                    mediaType = item.resolvedType(),
                    preferSceneStill = false
                )
                if (!meta.posterUrl.isNullOrBlank()) {
                    repository.updateMediaItem(
                        userId = currentUserId,
                        itemId = item.id,
                        title = item.title,
                        mediaType = item.resolvedType(),
                        watchStatus = item.resolvedStatus(),
                        currentEpisode = item.currentEpisode,
                        totalEpisodes = item.totalEpisodes.takeIf { it > 0L }
                            ?: meta.totalEpisodes
                            ?: item.totalEpisodes,
                        rating = item.rating,
                        genres = item.genres.ifEmpty { meta.genres },
                        posterUrl = meta.posterUrl,
                        notes = item.notes,
                        releaseYear = item.releaseYear ?: meta.releaseYear
                    )
                }
            }
        }
    }

    fun selectStatus(status: WatchStatus) {
        _selectedStatus.value = status
    }

    fun selectTypeFilter(type: MediaType?) {
        _selectedTypeFilter.value = type
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun dismissBanner() {
        _bannerMessage.value = null
    }

    fun clearVoiceFeedback() {
        _voiceUiState.update {
            it.copy(
                lastResponse = null,
                extractedCommandLabel = null,
                extractedEntities = emptyList(),
                error = null
            )
        }
    }

    fun clearVoiceChat() {
        _voiceChatHistory.value = emptyList()
        _voiceUiState.value = VoiceUiState()
    }

    private fun currentTrackedList(): List<MediaItem> =
        (mediaItemsState.value as? UiState.Success)?.data.orEmpty()

    private fun currentRecList(): List<Recommendation> =
        (recommendationsState.value as? UiState.Success)?.data.orEmpty()

    // --- RECOMMENDATIONS ENGINE ---

    fun refreshTop3Recommendations(
        basedOnTitle: String? = null,
        preferredType: MediaType? = null
    ) {
        if (_isRefreshingRecommendations.value) return
        val existingSlots = currentRecList()
        val isBootstrap = existingSlots.isEmpty()

        // Enforce 24h per-category cooldown on manual refreshes once slots already exist.
        val unlockedSlotIndices = if (isBootstrap) {
            listOf(0, 1, 2)
        } else {
            (0..2).filter { idx ->
                val cat = DailyRecommendationQuota.mediaTypeForSlot(idx)
                !quotaFor(cat).isLocked
            }
        }

        if (unlockedSlotIndices.isEmpty()) {
            val nowMs = System.currentTimeMillis()
            val minWait = MediaType.entries
                .map { quotaFor(it).remainingCooldownMs(nowMs) }
                .filter { it > 0L }
                .minOrNull() ?: DailyRecommendationQuota.COOLDOWN_MILLIS
            showBanner(
                "Hai esaurito i 3 consigli giornalieri per tutte le categorie! Nuovi consigli tra ${DailyRecommendationQuota.formatCooldownItalian(minWait)}."
            )
            return
        }

        viewModelScope.launch {
            _isRefreshingRecommendations.value = true
            _recommendationsError.value = null
            _activeRecommendationAnchor.value = basedOnTitle?.takeIf { it.isNotBlank() }

            try {
                val existingBySlot = existingSlots.associateBy { it.slotIndex.toInt() }
                val targetDrafts: List<Pair<Int, AiRecommendationDraft>> = if (unlockedSlotIndices.size == 3) {
                    val rawDrafts = aiService.generateRecommendations(
                        count = 3,
                        trackedItems = currentTrackedList(),
                        feedbackHistory = feedbackHistory.value,
                        currentRecommendations = existingSlots,
                        basedOnTitle = basedOnTitle,
                        preferredType = null
                    )
                    // Align strictly to canonical slots: 0 = ANIME, 1 = TV_SERIES, 2 = MOVIE.
                    val remainingPool = rawDrafts.toMutableList()
                    val matchedBySlot = mutableMapOf<Int, AiRecommendationDraft>()
                    for ((slotIdx, reqType) in DailyRecommendationQuota.canonicalSlots) {
                        val matchIdx = remainingPool.indexOfFirst { it.mediaType == reqType }
                        if (matchIdx >= 0) {
                            matchedBySlot[slotIdx] = remainingPool.removeAt(matchIdx)
                        }
                    }
                    // If the model missed any canonical category, fetch that exact category in parallel.
                    val missingSlots = (0..2).filter { it !in matchedBySlot }
                    if (missingSlots.isNotEmpty()) {
                        val filled = missingSlots.map { slotIdx ->
                            async {
                                val reqType = DailyRecommendationQuota.mediaTypeForSlot(slotIdx)
                                val single = aiService.generateRecommendations(
                                    count = 1,
                                    trackedItems = currentTrackedList(),
                                    feedbackHistory = feedbackHistory.value,
                                    currentRecommendations = existingSlots,
                                    basedOnTitle = basedOnTitle,
                                    preferredType = reqType
                                ).firstOrNull()
                                slotIdx to single
                            }
                        }.awaitAll()
                        filled.forEach { (slotIdx, draft) ->
                            if (draft != null) matchedBySlot[slotIdx] = draft.copy(
                                mediaType = DailyRecommendationQuota.mediaTypeForSlot(slotIdx)
                            )
                        }
                    }
                    (0..2).mapNotNull { slotIdx ->
                        matchedBySlot[slotIdx]?.let { slotIdx to it }
                    }
                } else {
                    unlockedSlotIndices.map { slotIdx ->
                        async {
                            val reqType = DailyRecommendationQuota.mediaTypeForSlot(slotIdx)
                            val single = aiService.generateRecommendations(
                                count = 1,
                                trackedItems = currentTrackedList(),
                                feedbackHistory = feedbackHistory.value,
                                currentRecommendations = existingSlots,
                                basedOnTitle = basedOnTitle,
                                preferredType = reqType
                            ).firstOrNull()
                            single?.let { slotIdx to it.copy(mediaType = reqType) }
                        }
                    }.awaitAll().filterNotNull()
                }

                // Clear stale buffers for refreshed categories so prewarm matches new anchor.
                targetDrafts.forEach { (_, draft) -> prefetchedByCategory.remove(draft.mediaType) }

                val enriched = targetDrafts.map { (slotIdx, draft) ->
                    async {
                        val meta = posterService.lookup(
                            title = draft.title,
                            mediaType = draft.mediaType,
                            preferSceneStill = true
                        )
                        Triple(slotIdx, draft, meta)
                    }
                }.awaitAll()

                // Write all updated slots in parallel!
                val saveResults = enriched.map { (slotIdx, draft, meta) ->
                    async {
                        repository.saveRecommendationSlot(
                            userId = currentUserId,
                            slotIndex = slotIdx,
                            title = draft.title,
                            mediaType = draft.mediaType,
                            pitch = draft.pitch,
                            basedOn = draft.basedOn,
                            genres = draft.genres.ifEmpty { meta.genres },
                            estimatedEpisodes = meta.totalEpisodes ?: draft.estimatedEpisodes,
                            posterUrl = meta.posterUrl,
                            alreadyExists = slotIdx in existingBySlot
                        )
                    }
                }.awaitAll()

                saveResults.firstOrNull { it.isFailure }?.let { failed ->
                    throw failed.exceptionOrNull()
                        ?: IllegalStateException("Salvataggio consiglio fallito.")
                }

                // Pre-warm instant replacements for unlocked categories in the background.
                targetDrafts.forEach { (_, draft) -> prewarmCategoryReplacement(draft.mediaType) }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Recommendation generation timed out", e)
                _recommendationsError.value = "Tempo scaduto per l'AI. Riprova tra un attimo."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to generate top 3 recommendations", e)
                _recommendationsError.value = e.localizedMessage
                    ?: "Errore durante la generazione dei consigli AI."
            } finally {
                _isRefreshingRecommendations.value = false
            }
        }
    }

    fun voteRecommendation(
        recommendation: Recommendation,
        vote: FeedbackVote,
        customReason: String? = null,
        preferFreshGeneration: Boolean = false
    ) {
        val slotIndex = recommendation.slotIndex.toInt().coerceIn(0, 2)
        if (slotIndex in _refreshingSlotIndices.value) return
        val requiredType = DailyRecommendationQuota.mediaTypeForSlot(slotIndex)

        // Enforce 3 actions per day per category (Anime / Film / Serie TV) with 24h cooldown.
        val currentQuota = quotaFor(requiredType)
        if (currentQuota.isLocked) {
            val waitText = DailyRecommendationQuota.formatCooldownItalian(
                currentQuota.remainingCooldownMs(System.currentTimeMillis())
            )
            showBanner(
                "Hai già usato i 3 consigli di oggi per ${requiredType.labelIt}. Riprova tra $waitText!"
            )
            return
        }

        val reasonToStore = customReason?.trim()?.takeIf { it.isNotEmpty() }?.take(280)
            ?: recommendation.pitch

        // Update daily quota counter optimistically in <1ms!
        val updatedQuota = recordOptimisticQuotaAction(requiredType)
        if (preferFreshGeneration) {
            prefetchedByCategory.remove(requiredType)
        }

        viewModelScope.launch {
            _refreshingSlotIndices.update { it + slotIndex }
            _recommendationsError.value = null
            try {
                // Save feedback to Firestore in parallel instead of blocking the card swap!
                val fbDeferred = async {
                    repository.recordSuggestionFeedback(
                        userId = currentUserId,
                        title = recommendation.title,
                        mediaType = requiredType,
                        vote = vote,
                        reason = reasonToStore,
                        posterUrl = recommendation.posterUrl
                    )
                }

                // If this was the 3rd action of the day for this category, lock for 24h immediately!
                if (updatedQuota.isLocked) {
                    val fbRes = fbDeferred.await()
                    if (fbRes.isFailure) {
                        showBanner(
                            text = fbRes.exceptionOrNull()?.localizedMessage ?: "Impossibile salvare il voto.",
                            isError = true
                        )
                        return@launch
                    }
                    showBanner(
                        "Hai completato i 3 consigli di oggi per ${requiredType.labelIt}! Nuovi consigli disponibili tra 24 ore."
                    )
                    return@launch
                }

                val remainingLabel = "${updatedQuota.remaining}/3 rimasti oggi per ${requiredType.labelIt}"
                if (vote == FeedbackVote.UP) {
                    showBanner(
                        text = "\"${recommendation.title}\" approvato ($remainingLabel)!",
                        quickAddRecommendation = recommendation
                    )
                } else {
                    val label = customReason?.trim()?.takeIf { it.isNotEmpty() }
                    showBanner(
                        text = if (label != null) {
                            "\"${recommendation.title}\" scartato ($label) • $remainingLabel."
                        } else {
                            "\"${recommendation.title}\" scartato • $remainingLabel."
                        }
                    )
                }

                replaceRecommendationSlotSameCategory(
                    slotIndex = slotIndex,
                    requiredType = requiredType,
                    justVotedTitle = recommendation.title,
                    vote = vote,
                    reasonToStore = reasonToStore,
                    preferFreshGeneration = preferFreshGeneration
                )

                val fbRes = fbDeferred.await()
                if (fbRes.isFailure) {
                    Log.w(TAG, "Feedback write failed", fbRes.exceptionOrNull())
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Replacement recommendation timed out", e)
                _recommendationsError.value = "Sostituzione consiglio scaduta. Premi aggiorna."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed voting on recommendation", e)
                _recommendationsError.value = e.localizedMessage ?: "Errore aggiornamento consiglio."
            } finally {
                _refreshingSlotIndices.update { it - slotIndex }
            }
        }
    }

    private suspend fun replaceRecommendationSlotSameCategory(
        slotIndex: Int,
        requiredType: MediaType,
        justVotedTitle: String,
        vote: FeedbackVote,
        reasonToStore: String,
        preferFreshGeneration: Boolean
    ) {
        val updatedHistory = feedbackHistory.value + SuggestionFeedback(
            userId = currentUserId,
            title = justVotedTitle,
            mediaType = requiredType.name,
            vote = vote.name,
            reason = reasonToStore
        )

        val excludedLower = (
            currentTrackedList().map { it.title.trim().lowercase() } +
                updatedHistory.map { it.title.trim().lowercase() } +
                currentRecList().map { it.title.trim().lowercase() }
            ).toSet()

        // Fast-path: use pre-warmed same-category candidate + real poster for <150ms instant swap!
        val cachedPair = if (!preferFreshGeneration) {
            popValidPrefetched(requiredType, excludedLower)
        } else null

        val (replacement, meta) = if (cachedPair != null) {
            cachedPair
        } else {
            // Request 2 candidates of the EXACT same category: #1 goes live immediately, #2 pre-warms the buffer!
            val drafts = aiService.generateRecommendations(
                count = 2,
                trackedItems = currentTrackedList(),
                feedbackHistory = updatedHistory,
                currentRecommendations = currentRecList(),
                basedOnTitle = _activeRecommendationAnchor.value,
                preferredType = requiredType
            )
            val first = drafts.firstOrNull()?.copy(mediaType = requiredType) ?: return
            val firstMeta = posterService.lookup(
                title = first.title,
                mediaType = requiredType,
                preferSceneStill = true
            )
            // Asynchronously resolve backup draft #2 into buffer if still unlocked.
            drafts.drop(1).firstOrNull()?.let { backupDraft ->
                viewModelScope.launch {
                    val backupMeta = posterService.lookup(
                        title = backupDraft.title,
                        mediaType = requiredType,
                        preferSceneStill = true
                    )
                    prefetchedByCategory.getOrPut(requiredType) { ArrayDeque() }
                        .addLast(backupDraft.copy(mediaType = requiredType) to backupMeta)
                }
            }
            first to firstMeta
        }

        repository.saveRecommendationSlot(
            userId = currentUserId,
            slotIndex = slotIndex,
            title = replacement.title,
            mediaType = requiredType,
            pitch = replacement.pitch,
            basedOn = replacement.basedOn,
            genres = replacement.genres.ifEmpty { meta.genres },
            estimatedEpisodes = meta.totalEpisodes ?: replacement.estimatedEpisodes,
            posterUrl = meta.posterUrl,
            alreadyExists = true
        )

        // Keep the instant-swap buffer topped up in the background if quota remains.
        if (!quotaFor(requiredType).isLocked) {
            prewarmCategoryReplacement(requiredType)
        }
    }

    fun addRecommendationToPlan(recommendation: Recommendation) {
        val slotIndex = recommendation.slotIndex.toInt().coerceIn(0, 2)
        val requiredType = DailyRecommendationQuota.mediaTypeForSlot(slotIndex)
        val currentQuota = quotaFor(requiredType)
        if (currentQuota.isLocked) {
            val waitText = DailyRecommendationQuota.formatCooldownItalian(
                currentQuota.remainingCooldownMs(System.currentTimeMillis())
            )
            showBanner(
                "Hai già usato i 3 consigli di oggi per ${requiredType.labelIt}. Riprova tra $waitText!"
            )
            return
        }

        viewModelScope.launch {
            val existing = findMatchingItem(null, recommendation.title)
            if (existing != null) {
                showBanner("\"${existing.title}\" è già nella tua lista!")
                return@launch
            }
            val result = repository.addMediaItem(
                userId = currentUserId,
                title = recommendation.title,
                mediaType = requiredType,
                watchStatus = WatchStatus.PLAN_TO_WATCH,
                currentEpisode = 0L,
                totalEpisodes = recommendation.estimatedEpisodes,
                rating = 0L,
                genres = recommendation.genres,
                posterUrl = recommendation.posterUrl,
                notes = recommendation.pitch
            )
            if (result.isSuccess) {
                showBanner("\"${recommendation.title}\" aggiunto a Da guardare!")
                voteRecommendation(recommendation, FeedbackVote.UP, customReason = "Lo vorrei vedere")
            } else {
                showBanner(
                    text = result.exceptionOrNull()?.localizedMessage ?: "Errore salvataggio titolo.",
                    isError = true
                )
            }
        }
    }

    // --- RECOMMENDATION DETAILS & TITLE-SPECIFIC AI Q&A ---

    fun openRecommendationDetails(recommendation: Recommendation) {
        val cacheKey = recommendation.title.trim().lowercase()
        val cachedDetails = detailsCache[cacheKey]
        val cachedQa = qaHistoryCache[cacheKey].orEmpty()

        _recommendationDetailState.value = RecommendationDetailUiState(
            recommendation = recommendation,
            isLoadingDetails = cachedDetails == null,
            details = cachedDetails,
            detailsError = null,
            trailers = null,
            isLoadingTrailers = true,
            qaHistory = cachedQa,
            isAnsweringQuestion = false,
            qaError = null
        )

        if (cachedDetails == null) {
            fetchRecommendationDetails(recommendation)
        }
        fetchRecommendationTrailers(recommendation)
    }

    private fun fetchRecommendationTrailers(recommendation: Recommendation) {
        viewModelScope.launch {
            try {
                val pair = trailerService.fetchTrailers(
                    title = recommendation.title,
                    mediaType = recommendation.resolvedType(),
                    fallbackThumbnailUrl = recommendation.posterUrl
                )
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(recommendation.title, ignoreCase = true)) {
                        it.copy(trailers = pair, isLoadingTrailers = false)
                    } else it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Failed fetching trailers for ${recommendation.title}", e)
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(recommendation.title, ignoreCase = true)) {
                        it.copy(isLoadingTrailers = false)
                    } else it
                }
            }
        }
    }

    fun retryRecommendationDetails() {
        val rec = _recommendationDetailState.value.recommendation ?: return
        fetchRecommendationDetails(rec)
    }

    suspend fun preparePlotNarration(
        recommendation: Recommendation,
        details: RecommendationDeepDetails?
    ): PlotNarrationResult {
        val key = "${recommendation.title.trim().lowercase()}|${details != null}"
        plotNarrationCache[key]?.let { return it }
        val result = aiService.generateExpressivePlotNarration(
            recommendation = recommendation,
            details = details
        )
        plotNarrationCache[key] = result
        return result
    }

    private fun fetchRecommendationDetails(recommendation: Recommendation) {
        val cacheKey = recommendation.title.trim().lowercase()
        detailsFetchJob?.cancel()
        detailsFetchJob = viewModelScope.launch {
            _recommendationDetailState.update {
                if (it.recommendation?.title.equals(recommendation.title, ignoreCase = true)) {
                    it.copy(isLoadingDetails = true, detailsError = null)
                } else it
            }
            try {
                val details = aiService.generateRecommendationDetails(
                    recommendation = recommendation,
                    trackedItems = currentTrackedList()
                )
                detailsCache[cacheKey] = details
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(recommendation.title, ignoreCase = true)) {
                        it.copy(isLoadingDetails = false, details = details, detailsError = null)
                    } else it
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Recommendation details timed out", e)
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(recommendation.title, ignoreCase = true)) {
                        it.copy(
                            isLoadingDetails = false,
                            detailsError = "Tempo scaduto nel caricamento della trama. Tocca Riprova!"
                        )
                    } else it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed generating recommendation details", e)
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(recommendation.title, ignoreCase = true)) {
                        it.copy(
                            isLoadingDetails = false,
                            detailsError = e.localizedMessage ?: "Impossibile caricare i dettagli."
                        )
                    } else it
                }
            }
        }
    }

    fun askQuestionAboutSelectedRecommendation(rawQuestion: String) {
        val question = rawQuestion.trim()
        val current = _recommendationDetailState.value
        val rec = current.recommendation ?: return
        if (question.isEmpty() || current.isAnsweringQuestion) return

        val cacheKey = rec.title.trim().lowercase()
        val priorHistory = current.qaHistory
        val updatedWithUser = (priorHistory + TitleQaTurn(isUser = true, text = question)).takeLast(24)
        qaHistoryCache[cacheKey] = updatedWithUser

        _recommendationDetailState.update {
            it.copy(
                qaHistory = updatedWithUser,
                isAnsweringQuestion = true,
                streamingQaText = "",
                qaError = null
            )
        }

        viewModelScope.launch {
            try {
                val answer = aiService.askAboutRecommendation(
                    recommendation = rec,
                    question = question,
                    qaHistory = priorHistory,
                    details = _recommendationDetailState.value.details,
                    trackedItems = currentTrackedList(),
                    onPartialText = { partial ->
                        _recommendationDetailState.update { state ->
                            if (state.recommendation?.title.equals(rec.title, ignoreCase = true)) {
                                state.copy(streamingQaText = partial)
                            } else state
                        }
                    }
                )
                val finalHistory = (updatedWithUser + TitleQaTurn(isUser = false, text = answer)).takeLast(24)
                qaHistoryCache[cacheKey] = finalHistory
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(rec.title, ignoreCase = true)) {
                        it.copy(
                            qaHistory = finalHistory,
                            isAnsweringQuestion = false,
                            streamingQaText = "",
                            qaError = null
                        )
                    } else it
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Title Q&A timed out", e)
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(rec.title, ignoreCase = true)) {
                        it.copy(
                            isAnsweringQuestion = false,
                            streamingQaText = "",
                            qaError = "Risposta AI scaduta. Riprova a fare la domanda!"
                        )
                    } else it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed answering question about recommendation", e)
                _recommendationDetailState.update {
                    if (it.recommendation?.title.equals(rec.title, ignoreCase = true)) {
                        it.copy(
                            isAnsweringQuestion = false,
                            streamingQaText = "",
                            qaError = e.localizedMessage ?: "Errore nella risposta AI."
                        )
                    } else it
                }
            }
        }
    }

    fun closeRecommendationDetails() {
        _recommendationDetailState.value = RecommendationDetailUiState()
    }

    // --- THUMBS UP / THUMBS DOWN INTERACTIVE FEEDBACK & AI OBJECTION DEBATE ---

    fun openThumbsFeedbackForRecommendation(recommendation: Recommendation, mode: ThumbsMode) {
        val slotIndex = recommendation.slotIndex.toInt().coerceIn(0, 2)
        val cat = DailyRecommendationQuota.mediaTypeForSlot(slotIndex)
        val quota = quotaFor(cat)
        if (quota.isLocked) {
            val waitText = DailyRecommendationQuota.formatCooldownItalian(
                quota.remainingCooldownMs(System.currentTimeMillis())
            )
            showBanner(
                "Hai già usato i 3 consigli di oggi per ${cat.labelIt}. Nuovi disponibili tra $waitText!"
            )
            return
        }
        _thumbsFeedbackState.value = ThumbsFeedbackUiState(
            target = FeedbackTarget(
                title = recommendation.title,
                mediaType = cat,
                posterUrl = recommendation.posterUrl,
                pitchOrNotes = recommendation.pitch,
                genres = recommendation.genres,
                estimatedEpisodes = recommendation.estimatedEpisodes,
                recommendation = recommendation
            ),
            mode = mode
        )
    }

    fun openThumbsFeedbackForMediaItem(item: MediaItem, mode: ThumbsMode) {
        _thumbsFeedbackState.value = ThumbsFeedbackUiState(
            target = FeedbackTarget(
                title = item.title,
                mediaType = item.resolvedType(),
                posterUrl = item.posterUrl,
                pitchOrNotes = item.notes,
                genres = item.genres,
                estimatedEpisodes = item.totalEpisodes,
                existingMediaItem = item
            ),
            mode = mode
        )
    }

    fun closeThumbsFeedback() {
        _thumbsFeedbackState.value = ThumbsFeedbackUiState()
    }

    fun handleThumbsUpChoice(
        choice: ThumbsUpChoice,
        onOpenWatchedPrompt: (Recommendation) -> Unit
    ) {
        val target = _thumbsFeedbackState.value.target ?: return
        closeThumbsFeedback()

        when (choice) {
            ThumbsUpChoice.WATCHED -> {
                if (target.recommendation != null) {
                    onOpenWatchedPrompt(target.recommendation)
                } else if (target.existingMediaItem != null) {
                    val item = target.existingMediaItem
                    viewModelScope.launch {
                        val finalEp = item.totalEpisodes.takeIf { it > 0L }
                            ?: item.currentEpisode.coerceAtLeast(1L)
                        repository.updateMediaItem(
                            userId = currentUserId,
                            itemId = item.id,
                            title = item.title,
                            mediaType = item.resolvedType(),
                            watchStatus = WatchStatus.WATCHED,
                            currentEpisode = finalEp,
                            totalEpisodes = item.totalEpisodes,
                            rating = item.rating,
                            genres = item.genres,
                            posterUrl = item.posterUrl,
                            notes = item.notes,
                            releaseYear = item.releaseYear
                        )
                        repository.recordSuggestionFeedback(
                            userId = currentUserId,
                            title = item.title,
                            mediaType = item.resolvedType(),
                            vote = FeedbackVote.UP,
                            reason = "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}Visto",
                            posterUrl = item.posterUrl
                        )
                        _selectedStatus.value = WatchStatus.WATCHED
                        showBanner("\"${item.title}\" segnato come Visto!")
                    }
                }
            }

            ThumbsUpChoice.WANT_TO_WATCH -> {
                if (target.recommendation != null) {
                    addRecommendationToPlan(target.recommendation)
                } else if (target.existingMediaItem != null) {
                    val item = target.existingMediaItem
                    viewModelScope.launch {
                        repository.updateMediaItem(
                            userId = currentUserId,
                            itemId = item.id,
                            title = item.title,
                            mediaType = item.resolvedType(),
                            watchStatus = WatchStatus.PLAN_TO_WATCH,
                            currentEpisode = item.currentEpisode,
                            totalEpisodes = item.totalEpisodes,
                            rating = item.rating,
                            genres = item.genres,
                            posterUrl = item.posterUrl,
                            notes = item.notes,
                            releaseYear = item.releaseYear
                        )
                        repository.recordSuggestionFeedback(
                            userId = currentUserId,
                            title = item.title,
                            mediaType = item.resolvedType(),
                            vote = FeedbackVote.UP,
                            reason = "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}Lo vorrei vedere",
                            posterUrl = item.posterUrl
                        )
                        _selectedStatus.value = WatchStatus.PLAN_TO_WATCH
                        showBanner("\"${item.title}\" spostato in Da guardare!")
                    }
                }
            }

            ThumbsUpChoice.NOT_INTERESTED -> {
                if (target.recommendation != null) {
                    voteRecommendation(
                        recommendation = target.recommendation,
                        vote = FeedbackVote.DOWN,
                        customReason = "Non mi interessa"
                    )
                } else {
                    recordMediaFeedbackOnly(target, FeedbackVote.DOWN, "Non mi interessa")
                }
            }
        }
    }

    fun handleThumbsDownChoice(choice: ThumbsDownChoice) {
        val target = _thumbsFeedbackState.value.target ?: return
        closeThumbsFeedback()

        if (target.recommendation != null) {
            voteRecommendation(
                recommendation = target.recommendation,
                vote = FeedbackVote.DOWN,
                customReason = choice.reasonText
            )
        } else {
            recordMediaFeedbackOnly(target, FeedbackVote.DOWN, choice.reasonText)
        }
    }

    fun sendThumbsDownObjection(rawObjection: String) {
        val objection = rawObjection.trim()
        val current = _thumbsFeedbackState.value
        val target = current.target ?: return
        if (objection.isEmpty() || current.isDebating) return

        val priorHistory = current.debateHistory
        val withUser = (priorHistory + TitleQaTurn(isUser = true, text = objection)).takeLast(20)
        _thumbsFeedbackState.update {
            it.copy(
                debateHistory = withUser,
                isDebating = true,
                streamingDebateText = "",
                debateError = null
            )
        }

        viewModelScope.launch {
            try {
                val reply = aiService.discussThumbsDownObjection(
                    title = target.title,
                    mediaType = target.mediaType,
                    pitchOrNotes = target.pitchOrNotes,
                    userObjection = objection,
                    history = priorHistory,
                    trackedItems = currentTrackedList(),
                    onPartialText = { partial ->
                        _thumbsFeedbackState.update { state ->
                            if (state.target?.title == target.title) {
                                state.copy(streamingDebateText = partial)
                            } else state
                        }
                    }
                )
                val finalHistory = (withUser + TitleQaTurn(isUser = false, text = reply)).takeLast(20)
                _thumbsFeedbackState.update {
                    if (it.target?.title == target.title) {
                        it.copy(
                            debateHistory = finalHistory,
                            isDebating = false,
                            streamingDebateText = "",
                            debateError = null
                        )
                    } else it
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Thumbs down debate AI timed out", e)
                _thumbsFeedbackState.update {
                    if (it.target?.title == target.title) {
                        it.copy(
                            isDebating = false,
                            streamingDebateText = "",
                            debateError = "Risposta AI scaduta. Riprova a inviare il messaggio!"
                        )
                    } else it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Thumbs down debate AI failed", e)
                _thumbsFeedbackState.update {
                    if (it.target?.title == target.title) {
                        it.copy(
                            isDebating = false,
                            streamingDebateText = "",
                            debateError = e.localizedMessage ?: "Errore nella risposta AI."
                        )
                    } else it
                }
            }
        }
    }

    fun giveChanceAfterDebate() {
        val target = _thumbsFeedbackState.value.target ?: return
        closeThumbsFeedback()

        if (target.recommendation != null) {
            addRecommendationToPlan(target.recommendation)
        } else if (target.existingMediaItem != null) {
            val item = target.existingMediaItem
            viewModelScope.launch {
                if (item.resolvedStatus() != WatchStatus.WATCHING) {
                    repository.updateMediaItem(
                        userId = currentUserId,
                        itemId = item.id,
                        title = item.title,
                        mediaType = item.resolvedType(),
                        watchStatus = WatchStatus.PLAN_TO_WATCH,
                        currentEpisode = item.currentEpisode,
                        totalEpisodes = item.totalEpisodes,
                        rating = item.rating,
                        genres = item.genres,
                        posterUrl = item.posterUrl,
                        notes = item.notes,
                        releaseYear = item.releaseYear
                    )
                    _selectedStatus.value = WatchStatus.PLAN_TO_WATCH
                }
                repository.recordSuggestionFeedback(
                    userId = currentUserId,
                    title = item.title,
                    mediaType = item.resolvedType(),
                    vote = FeedbackVote.UP,
                    reason = "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}Gli do una chance dopo confronto AI",
                    posterUrl = item.posterUrl
                )
                showBanner("Ottimo! \"${item.title}\" salvato per dargli una chance!")
            }
        }
    }

    fun confirmDiscardAfterDebate() {
        val state = _thumbsFeedbackState.value
        val target = state.target ?: return
        val arguedReason = state.debateHistory
            .filter { it.isUser }
            .joinToString(" / ") { it.text }
            .trim()
            .take(280)
            .ifBlank { "Non mi interessa" }
        closeThumbsFeedback()

        if (target.recommendation != null) {
            voteRecommendation(
                recommendation = target.recommendation,
                vote = FeedbackVote.DOWN,
                customReason = arguedReason,
                preferFreshGeneration = true
            )
        } else {
            recordMediaFeedbackOnly(target, FeedbackVote.DOWN, arguedReason)
        }
    }

    private fun recordMediaFeedbackOnly(
        target: FeedbackTarget,
        vote: FeedbackVote,
        reason: String
    ) {
        viewModelScope.launch {
            val taggedReason = "${DailyRecommendationQuota.LIBRARY_FEEDBACK_PREFIX}$reason".take(280)
            val res = repository.recordSuggestionFeedback(
                userId = currentUserId,
                title = target.title,
                mediaType = target.mediaType,
                vote = vote,
                reason = taggedReason,
                posterUrl = target.posterUrl
            )
            if (res.isSuccess) {
                showBanner("Feedback salvato per \"${target.title}\": $reason.")
            } else {
                showBanner(
                    text = res.exceptionOrNull()?.localizedMessage ?: "Errore salvataggio feedback.",
                    isError = true
                )
            }
        }
    }

    fun markRecommendationAlreadyWatched(
        recommendation: Recommendation,
        completedAll: Boolean,
        reachedEpisode: Long = 0L
    ) {
        val slotIndex = recommendation.slotIndex.toInt().coerceIn(0, 2)
        val requiredType = DailyRecommendationQuota.mediaTypeForSlot(slotIndex)
        val currentQuota = quotaFor(requiredType)
        if (currentQuota.isLocked) {
            val waitText = DailyRecommendationQuota.formatCooldownItalian(
                currentQuota.remainingCooldownMs(System.currentTimeMillis())
            )
            showBanner(
                "Hai già usato i 3 consigli di oggi per ${requiredType.labelIt}. Riprova tra $waitText!"
            )
            return
        }

        val updatedQuota = recordOptimisticQuotaAction(requiredType)

        viewModelScope.launch {
            val targetStatus = if (completedAll) WatchStatus.WATCHED else WatchStatus.WATCHING
            val targetTotal = recommendation.estimatedEpisodes.coerceAtLeast(
                if (requiredType == MediaType.MOVIE) 1L else 0L
            )
            val targetEpisode = if (completedAll) {
                targetTotal.coerceAtLeast(1L)
            } else {
                reachedEpisode.coerceIn(1L, 10_000L)
            }

            val existing = findMatchingItem(null, recommendation.title)
            val saveResult = if (existing == null) {
                repository.addMediaItem(
                    userId = currentUserId,
                    title = recommendation.title,
                    mediaType = requiredType,
                    watchStatus = targetStatus,
                    currentEpisode = targetEpisode,
                    totalEpisodes = targetTotal,
                    rating = 0L,
                    genres = recommendation.genres,
                    posterUrl = recommendation.posterUrl,
                    notes = recommendation.pitch
                ).map { Unit }
            } else {
                repository.updateMediaItem(
                    userId = currentUserId,
                    itemId = existing.id,
                    title = existing.title,
                    mediaType = existing.resolvedType(),
                    watchStatus = targetStatus,
                    currentEpisode = targetEpisode,
                    totalEpisodes = existing.totalEpisodes.takeIf { it > 0L } ?: targetTotal,
                    rating = existing.rating,
                    genres = existing.genres.ifEmpty { recommendation.genres },
                    posterUrl = existing.posterUrl ?: recommendation.posterUrl,
                    notes = existing.notes ?: recommendation.pitch,
                    releaseYear = existing.releaseYear
                )
            }

            if (saveResult.isFailure) {
                showBanner(
                    text = saveResult.exceptionOrNull()?.localizedMessage ?: "Errore salvataggio titolo.",
                    isError = true
                )
                return@launch
            }

            _selectedStatus.value = targetStatus
            val reasonText = if (completedAll) "Già visto tutto" else "Già visto fino a episodio $targetEpisode"

            if (slotIndex in _refreshingSlotIndices.value) return@launch
            _refreshingSlotIndices.update { it + slotIndex }
            _recommendationsError.value = null
            try {
                val fbDeferred = async {
                    repository.recordSuggestionFeedback(
                        userId = currentUserId,
                        title = recommendation.title,
                        mediaType = requiredType,
                        vote = FeedbackVote.UP,
                        reason = reasonText,
                        posterUrl = recommendation.posterUrl
                    )
                }

                if (updatedQuota.isLocked) {
                    fbDeferred.await()
                    showBanner(
                        "\"${recommendation.title}\" salvato! Hai completato i 3 consigli di oggi per ${requiredType.labelIt} (nuovi tra 24 ore)."
                    )
                    return@launch
                }

                showBanner(
                    if (completedAll) {
                        "\"${recommendation.title}\" segnato come Visto (${updatedQuota.remaining}/3 rimasti oggi)!"
                    } else {
                        "\"${recommendation.title}\" salvato in Sto guardando (EP. $targetEpisode • ${updatedQuota.remaining}/3 rimasti oggi)!"
                    }
                )

                replaceRecommendationSlotSameCategory(
                    slotIndex = slotIndex,
                    requiredType = requiredType,
                    justVotedTitle = recommendation.title,
                    vote = FeedbackVote.UP,
                    reasonToStore = reasonText,
                    preferFreshGeneration = false
                )
                fbDeferred.await()
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Replacement after Visto timed out", e)
                _recommendationsError.value = "Sostituzione consiglio scaduta. Premi aggiorna."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed replacing recommendation after Visto", e)
                _recommendationsError.value = e.localizedMessage ?: "Errore aggiornamento consiglio."
            } finally {
                _refreshingSlotIndices.update { it - slotIndex }
            }
        }
    }

    fun addConversationalChoice(choice: ConversationalChoice, status: WatchStatus) {
        viewModelScope.launch {
            val existing = findMatchingItem(null, choice.title)
            if (existing != null) {
                val msg = "\"${existing.title}\" è già nella tua lista (${existing.resolvedStatus().labelIt})."
                showBanner(msg)
                _voiceChatHistory.update { turns ->
                    turns + VoiceChatTurn(
                        isUser = false,
                        text = msg,
                        commandLabel = "GIÀ IN LISTA"
                    )
                }
                return@launch
            }

            val currentEp = if (status == WatchStatus.WATCHING) 1L else 0L
            // Save immediately without waiting for poster HTTP lookup!
            val res = repository.addMediaItem(
                userId = currentUserId,
                title = choice.title,
                mediaType = choice.mediaType,
                watchStatus = status,
                currentEpisode = currentEp,
                totalEpisodes = choice.estimatedEpisodes,
                rating = 0L,
                genres = emptyList(),
                posterUrl = null,
                notes = choice.reason,
                releaseYear = null
            )
            if (res.isSuccess) {
                val newItemId = res.getOrNull()
                if (!newItemId.isNullOrBlank()) {
                    enrichItemMetadataInBackground(newItemId, choice.title, choice.mediaType)
                }
                _selectedStatus.value = status
                val confirm = "Perfetto! Ho aggiunto \"${choice.title}\" in ${status.labelIt}."
                showBanner(confirm)
                _voiceChatHistory.update { turns ->
                    turns + VoiceChatTurn(
                        isUser = false,
                        text = confirm,
                        commandLabel = "AGGIUNTO",
                        entityTags = listOf("TITOLO: ${choice.title}", "LISTA: ${status.labelIt}")
                    )
                }
            } else {
                showBanner(
                    text = res.exceptionOrNull()?.localizedMessage ?: "Errore salvataggio titolo.",
                    isError = true
                )
            }
        }
    }

    private fun enrichItemMetadataInBackground(
        itemId: String,
        title: String,
        mediaType: MediaType
    ) {
        backfilledMediaIds.add(itemId)
        viewModelScope.launch {
            try {
                val meta = posterService.lookup(title, mediaType, preferSceneStill = false)
                if (!meta.posterUrl.isNullOrBlank() || meta.totalEpisodes != null || meta.genres.isNotEmpty() || meta.releaseYear != null) {
                    repository.updatePosterMetadata(
                        userId = currentUserId,
                        itemId = itemId,
                        posterUrl = meta.posterUrl,
                        totalEpisodes = meta.totalEpisodes,
                        genres = meta.genres,
                        releaseYear = meta.releaseYear
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.d(TAG, "Background metadata enrichment skipped for '$title': ${e.message}")
            }
        }
    }

    // --- VOICE COMMAND AI EXECUTION ---

    fun executeVoiceCommand(spokenText: String) {
        val clean = spokenText.trim()
        if (clean.isEmpty()) return

        viewModelScope.launch {
            val historySnapshot = _voiceChatHistory.value
            _voiceChatHistory.update { turns ->
                (turns + VoiceChatTurn(isUser = true, text = clean)).takeLast(30)
            }
            _voiceUiState.value = VoiceUiState(
                isProcessing = true,
                lastTranscript = clean,
                lastResponse = null,
                error = null
            )

            try {
                val tracked = currentTrackedList()
                val recs = currentRecList()

                val localCandidate = ItalianVoiceIntentExtractor.extract(
                    rawTranscript = clean,
                    trackedItems = tracked,
                    currentRecommendations = recs
                )
                val refersToChatChoice = historySnapshot.lastOrNull { !it.isUser }?.choices?.isNotEmpty() == true &&
                    FOLLOW_UP_REFERENCE_REGEX.containsMatchIn(clean)

                val cmd = if (
                    localCandidate != null &&
                    localCandidate.action != VoiceActionType.RECOMMEND &&
                    !refersToChatChoice
                ) {
                    localCandidate
                } else {
                    aiService.converseWithVoice(
                        spokenText = clean,
                        chatHistory = historySnapshot,
                        trackedItems = tracked,
                        feedbackHistory = feedbackHistory.value,
                        currentRecommendations = recs
                    )
                }

                applyParsedVoiceCommand(
                    cmd = cmd,
                    userTranscript = clean,
                    tracked = tracked,
                    recs = recs
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Voice AI command timed out", e)
                val msg = "Tempo scaduto nell'elaborazione vocale. Riprova!"
                _voiceUiState.value = VoiceUiState(isProcessing = false, lastTranscript = clean, error = msg)
                showBanner(msg, isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice AI command failed", e)
                val msg = e.localizedMessage ?: "Errore elaborazione comando vocale."
                _voiceUiState.value = VoiceUiState(isProcessing = false, lastTranscript = clean, error = msg)
                showBanner(msg, isError = true)
            }
        }
    }

    /**
     * Processes a complete manual-stop M4A voice recording directly through Gemini multimodal audio.
     * Supports long thinking pauses and accurate recognition of Italian speech + anime/movie/TV titles.
     */
    fun executeVoiceAudio(
        audioBytes: ByteArray,
        mimeType: String = "audio/mp4",
        onHasSuggestedChoices: () -> Unit = {}
    ) {
        if (audioBytes.isEmpty()) return

        viewModelScope.launch {
            val historySnapshot = _voiceChatHistory.value
            val placeholderId = System.nanoTime()
            _voiceChatHistory.update { turns ->
                (turns + VoiceChatTurn(id = placeholderId, isUser = true, text = "Messaggio vocale…")).takeLast(30)
            }
            _voiceUiState.value = VoiceUiState(
                isProcessing = true,
                lastTranscript = "",
                lastResponse = null,
                error = null
            )

            try {
                val tracked = currentTrackedList()
                val recs = currentRecList()

                val cmd = aiService.converseWithAudio(
                    audioBytes = audioBytes,
                    mimeType = mimeType,
                    chatHistory = historySnapshot,
                    trackedItems = tracked,
                    feedbackHistory = feedbackHistory.value,
                    currentRecommendations = recs
                )

                val heard = cmd.heardTranscript?.trim().orEmpty()
                if (heard.isBlank() && cmd.action == VoiceActionType.UNKNOWN && cmd.title.isNullOrBlank()) {
                    _voiceChatHistory.update { turns -> turns.filterNot { it.id == placeholderId } }
                    val msg = "Non ho sentito nessuna voce nell'audio. Riprova parlando vicino al microfono."
                    _voiceUiState.value = VoiceUiState(isProcessing = false, error = msg)
                    showBanner(msg, isError = true)
                    return@launch
                }

                val displayTranscript = heard.ifBlank { "Comando vocale" }
                _voiceChatHistory.update { turns ->
                    turns.map { turn ->
                        if (turn.id == placeholderId) turn.copy(text = displayTranscript) else turn
                    }
                }

                val choicesCount = applyParsedVoiceCommand(
                    cmd = cmd,
                    userTranscript = displayTranscript,
                    tracked = tracked,
                    recs = recs
                )
                if (choicesCount > 0) {
                    onHasSuggestedChoices()
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Voice audio AI timed out", e)
                _voiceChatHistory.update { turns -> turns.filterNot { it.id == placeholderId } }
                val msg = "Gemini ha impiegato troppo tempo ad ascoltare l'audio. Riprova!"
                _voiceUiState.value = VoiceUiState(isProcessing = false, error = msg)
                showBanner(msg, isError = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice audio AI failed", e)
                _voiceChatHistory.update { turns -> turns.filterNot { it.id == placeholderId } }
                val msg = e.localizedMessage ?: "Errore durante l'ascolto dell'audio."
                _voiceUiState.value = VoiceUiState(isProcessing = false, error = msg)
                showBanner(msg, isError = true)
            }
        }
    }

    suspend fun transcribeVoiceAudio(
        audioBytes: ByteArray,
        mimeType: String = "audio/mp4",
        contextHint: String = ""
    ): Result<String> {
        return try {
            val text = aiService.transcribeVoiceAudio(
                audioBytes = audioBytes,
                mimeType = mimeType,
                contextHint = contextHint
            )
            if (text.isBlank()) {
                Result.failure(IllegalStateException("Nessuna parola rilevata nell'audio. Riprova!"))
            } else {
                Result.success(text)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Audio transcription failed", e)
            Result.failure(e)
        }
    }

    private suspend fun applyParsedVoiceCommand(
        cmd: com.example.data.ai.ParsedVoiceCommand,
        userTranscript: String,
        tracked: List<MediaItem>,
        recs: List<Recommendation>
    ): Int {
        var resolvedChoices = cmd.suggestedChoices
        val outcomeMessage = when (cmd.action) {
            VoiceActionType.ADD_ITEM -> handleVoiceAdd(cmd)
            VoiceActionType.UPDATE_EPISODE -> handleVoiceEpisodeUpdate(cmd)
            VoiceActionType.EDIT_ITEM -> handleVoiceEdit(cmd)
            VoiceActionType.DELETE_ITEM -> handleVoiceDelete(cmd)
            VoiceActionType.RECOMMEND -> {
                if (resolvedChoices.isEmpty()) {
                    val drafts = aiService.generateRecommendations(
                        count = 3,
                        trackedItems = tracked,
                        feedbackHistory = feedbackHistory.value,
                        currentRecommendations = recs,
                        basedOnTitle = cmd.basedOnTitle ?: cmd.title,
                        preferredType = cmd.mediaType
                    )
                    resolvedChoices = drafts.map { d ->
                        ConversationalChoice(
                            title = d.title,
                            mediaType = d.mediaType,
                            reason = d.pitch,
                            estimatedEpisodes = d.estimatedEpisodes
                        )
                    }
                }
                cmd.assistantReply.ifBlank {
                    val anchor = cmd.basedOnTitle ?: cmd.title
                    if (!anchor.isNullOrBlank()) {
                        "Ecco 3 proposte perfette ispirate a $anchor! Quale vuoi aggiungere?"
                    } else {
                        "Ecco alcune proposte perfette per quello che stai cercando! Quale ti ispira?"
                    }
                }
            }
            VoiceActionType.VOTE_SUGGESTION -> handleVoiceVoteSuggestion(cmd)
            VoiceActionType.ADD_SUGGESTION -> handleVoiceAddSuggestion(cmd)
            VoiceActionType.CHAT_RESPONSE -> cmd.assistantReply.ifBlank {
                "Dimmi pure che genere o atmosfera ti ispira e troviamo subito qualcosa di forte!"
            }
            VoiceActionType.UNKNOWN -> cmd.assistantReply.ifBlank {
                "Dimmi pure cosa cerchi o quale titolo vuoi aggiungere alla tua lista!"
            }
        }

        val commandLabel = formatCommandLabel(cmd.action)
        val entityTags = buildEntityTags(cmd)

        _voiceChatHistory.update { turns ->
            (turns + VoiceChatTurn(
                isUser = false,
                text = outcomeMessage,
                commandLabel = commandLabel,
                entityTags = entityTags,
                choices = resolvedChoices
            )).takeLast(30)
        }

        _voiceUiState.value = VoiceUiState(
            isProcessing = false,
            lastTranscript = userTranscript,
            lastResponse = outcomeMessage,
            extractedCommandLabel = commandLabel,
            extractedEntities = entityTags,
            error = null
        )
        if (cmd.action != VoiceActionType.CHAT_RESPONSE && cmd.action != VoiceActionType.RECOMMEND) {
            showBanner(outcomeMessage)
        }
        return resolvedChoices.size
    }

    private suspend fun handleVoiceAdd(cmd: com.example.data.ai.ParsedVoiceCommand): String {
        val existing = findMatchingItem(cmd.existingItemId, cmd.title)
        if (existing != null) {
            return handleVoiceEdit(cmd.copy(existingItemId = existing.id))
        }
        val title = cmd.title?.takeIf { it.isNotBlank() }
            ?: return "Dimmi il titolo da aggiungere alla lista!"
        val type = cmd.mediaType ?: MediaType.ANIME
        val status = cmd.watchStatus ?: if ((cmd.episodeNumber ?: 0L) > 0L) {
            WatchStatus.WATCHING
        } else {
            WatchStatus.PLAN_TO_WATCH
        }
        val total = cmd.totalEpisodes ?: if (type == MediaType.MOVIE) 1L else 0L
        val currentEp = when {
            cmd.episodeNumber != null -> cmd.episodeNumber.coerceAtLeast(0L)
            status == WatchStatus.WATCHED && total > 0L -> total
            else -> 0L
        }

        // Persist immediately without blocking on external poster HTTP APIs (<200ms response!).
        val res = repository.addMediaItem(
            userId = currentUserId,
            title = title,
            mediaType = type,
            watchStatus = status,
            currentEpisode = currentEp,
            totalEpisodes = total,
            rating = cmd.rating ?: 0L,
            genres = emptyList(),
            posterUrl = null,
            notes = cmd.notes,
            releaseYear = null
        )
        return if (res.isSuccess) {
            val newId = res.getOrNull()
            if (!newId.isNullOrBlank()) {
                enrichItemMetadataInBackground(newId, title, type)
            }
            _selectedStatus.value = status
            cmd.assistantReply.ifBlank { "Aggiunto \"$title\" in ${status.labelIt}!" }
        } else {
            throw res.exceptionOrNull() ?: IllegalStateException("Errore salvataggio titolo.")
        }
    }

    private suspend fun handleVoiceEpisodeUpdate(cmd: com.example.data.ai.ParsedVoiceCommand): String {
        val target = findMatchingItem(cmd.existingItemId, cmd.title)
            ?: return handleVoiceAdd(
                cmd.copy(
                    watchStatus = cmd.watchStatus ?: WatchStatus.WATCHING,
                    episodeNumber = cmd.episodeNumber ?: cmd.episodeDelta ?: 1L
                )
            )

        val newEp = when {
            cmd.episodeNumber != null -> cmd.episodeNumber.coerceAtLeast(0L)
            cmd.episodeDelta != null -> (target.currentEpisode + cmd.episodeDelta).coerceAtLeast(0L)
            else -> target.currentEpisode + 1L
        }
        val total = cmd.totalEpisodes ?: target.totalEpisodes
        val nextStatus = when {
            cmd.watchStatus != null -> cmd.watchStatus
            total > 0L && newEp >= total -> WatchStatus.WATCHED
            newEp > 0L && target.resolvedStatus() == WatchStatus.PLAN_TO_WATCH -> WatchStatus.WATCHING
            else -> target.resolvedStatus()
        }

        val res = repository.updateEpisodeProgress(
            userId = currentUserId,
            itemId = target.id,
            currentEpisode = newEp,
            totalEpisodes = total,
            newStatus = nextStatus
        )
        return if (res.isSuccess) {
            _selectedStatus.value = nextStatus
            cmd.assistantReply.ifBlank { "\"${target.title}\" aggiornato all'episodio $newEp!" }
        } else {
            throw res.exceptionOrNull() ?: IllegalStateException("Errore aggiornamento episodio.")
        }
    }

    private suspend fun handleVoiceEdit(cmd: com.example.data.ai.ParsedVoiceCommand): String {
        val target = findMatchingItem(cmd.existingItemId, cmd.title)
            ?: return "Non ho trovato \"${cmd.title.orEmpty()}\" nella tua lista."

        val newType = cmd.mediaType ?: target.resolvedType()
        val newStatus = cmd.watchStatus ?: target.resolvedStatus()
        val newTotal = cmd.totalEpisodes ?: target.totalEpisodes
        val newEp = when {
            cmd.episodeNumber != null -> cmd.episodeNumber.coerceAtLeast(0L)
            cmd.episodeDelta != null -> (target.currentEpisode + cmd.episodeDelta).coerceAtLeast(0L)
            newStatus == WatchStatus.WATCHED && newTotal > 0L -> newTotal
            else -> target.currentEpisode
        }
        val newRating = cmd.rating ?: target.rating
        val newNotes = cmd.notes ?: target.notes

        val res = repository.updateMediaItem(
            userId = currentUserId,
            itemId = target.id,
            title = target.title,
            mediaType = newType,
            watchStatus = newStatus,
            currentEpisode = newEp,
            totalEpisodes = newTotal,
            rating = newRating,
            genres = target.genres,
            posterUrl = target.posterUrl,
            notes = newNotes,
            releaseYear = target.releaseYear
        )
        return if (res.isSuccess) {
            _selectedStatus.value = newStatus
            cmd.assistantReply.ifBlank { "\"${target.title}\" aggiornato!" }
        } else {
            throw res.exceptionOrNull() ?: IllegalStateException("Errore modifica elemento.")
        }
    }

    private suspend fun handleVoiceDelete(cmd: com.example.data.ai.ParsedVoiceCommand): String {
        val target = findMatchingItem(cmd.existingItemId, cmd.title)
            ?: return "Non ho trovato \"${cmd.title.orEmpty()}\" da eliminare."
        val res = repository.deleteMediaItem(currentUserId, target.id)
        return if (res.isSuccess) {
            cmd.assistantReply.ifBlank { "\"${target.title}\" rimosso dalla lista." }
        } else {
            throw res.exceptionOrNull() ?: IllegalStateException("Errore eliminazione elemento.")
        }
    }

    private fun handleVoiceVoteSuggestion(cmd: com.example.data.ai.ParsedVoiceCommand): String {
        val recs = currentRecList()
        val target = cmd.suggestionSlotIndex?.let { idx -> recs.firstOrNull { it.slotIndex.toInt() == idx } }
            ?: cmd.title?.let { t -> recs.firstOrNull { it.title.contains(t, ignoreCase = true) } }
            ?: recs.firstOrNull()
            ?: return "Nessun consiglio disponibile da valutare al momento."
        val vote = cmd.vote ?: FeedbackVote.UP
        voteRecommendation(target, vote)
        return cmd.assistantReply.ifBlank {
            val label = if (vote == FeedbackVote.UP) "Pollice in su" else "Pollice in giù"
            "$label registrato per \"${target.title}\"!"
        }
    }

    private fun handleVoiceAddSuggestion(cmd: com.example.data.ai.ParsedVoiceCommand): String {
        val recs = currentRecList()
        val target = cmd.suggestionSlotIndex?.let { idx -> recs.firstOrNull { it.slotIndex.toInt() == idx } }
            ?: cmd.title?.let { t -> recs.firstOrNull { it.title.contains(t, ignoreCase = true) } }
            ?: recs.firstOrNull()
            ?: return "Nessun consiglio disponibile da aggiungere."
        addRecommendationToPlan(target)
        return cmd.assistantReply.ifBlank { "Aggiungo \"${target.title}\" a Da guardare!" }
    }

    private fun findMatchingItem(existingItemId: String?, title: String?): MediaItem? {
        val items = currentTrackedList()
        if (!existingItemId.isNullOrBlank()) {
            items.firstOrNull { it.id == existingItemId }?.let { return it }
        }
        val query = title?.trim()?.lowercase().orEmpty()
        if (query.isEmpty()) return null
        return items.firstOrNull { it.title.trim().lowercase() == query }
            ?: items.firstOrNull { it.title.lowercase().contains(query) || query.contains(it.title.lowercase()) }
    }

    // --- MANUAL CRUD ---

    fun saveMediaItem(
        editingId: String?,
        title: String,
        mediaType: MediaType,
        watchStatus: WatchStatus,
        currentEpisode: Long,
        totalEpisodes: Long,
        rating: Long,
        genres: List<String>,
        posterUrl: String?,
        notes: String?,
        releaseYear: Long?
    ) {
        viewModelScope.launch {
            val resolvedPoster = posterUrl?.takeIf { it.isNotBlank() }

            // Save immediately; if poster wasn't resolved yet, enrich asynchronously right after!
            val result: Result<String?> = if (editingId == null) {
                repository.addMediaItem(
                    userId = currentUserId,
                    title = title,
                    mediaType = mediaType,
                    watchStatus = watchStatus,
                    currentEpisode = currentEpisode,
                    totalEpisodes = totalEpisodes,
                    rating = rating,
                    genres = genres,
                    posterUrl = resolvedPoster,
                    notes = notes,
                    releaseYear = releaseYear
                ).map { it }
            } else {
                repository.updateMediaItem(
                    userId = currentUserId,
                    itemId = editingId,
                    title = title,
                    mediaType = mediaType,
                    watchStatus = watchStatus,
                    currentEpisode = currentEpisode,
                    totalEpisodes = totalEpisodes,
                    rating = rating,
                    genres = genres,
                    posterUrl = resolvedPoster,
                    notes = notes,
                    releaseYear = releaseYear
                ).map { editingId }
            }

            if (result.isSuccess) {
                val targetId = result.getOrNull()
                if (resolvedPoster == null && !targetId.isNullOrBlank()) {
                    enrichItemMetadataInBackground(targetId, title, mediaType)
                }
                _selectedStatus.value = watchStatus
                showBanner(if (editingId == null) "\"$title\" aggiunto!" else "\"$title\" aggiornato!")
            } else {
                showBanner(
                    text = result.exceptionOrNull()?.localizedMessage ?: "Errore nel salvataggio.",
                    isError = true
                )
            }
        }
    }

    fun stepEpisode(item: MediaItem, delta: Long) {
        viewModelScope.launch {
            val nextEp = (item.currentEpisode + delta).coerceIn(0L, 10_000L)
            val nextStatus = when {
                item.totalEpisodes > 0L && nextEp >= item.totalEpisodes -> WatchStatus.WATCHED
                nextEp > 0L && item.resolvedStatus() == WatchStatus.PLAN_TO_WATCH -> WatchStatus.WATCHING
                else -> item.resolvedStatus()
            }
            val result = repository.updateEpisodeProgress(
                userId = currentUserId,
                itemId = item.id,
                currentEpisode = nextEp,
                newStatus = nextStatus
            )
            if (result.isFailure) {
                showBanner(
                    text = result.exceptionOrNull()?.localizedMessage ?: "Errore aggiornamento episodio.",
                    isError = true
                )
            } else if (nextStatus == WatchStatus.WATCHED && item.resolvedStatus() != WatchStatus.WATCHED) {
                showBanner("\"${item.title}\" completato! Spostato in Visti.")
            }
        }
    }

    fun deleteMediaItem(item: MediaItem) {
        viewModelScope.launch {
            val result = repository.deleteMediaItem(currentUserId, item.id)
            if (result.isSuccess) {
                showBanner("\"${item.title}\" eliminato.")
            } else {
                showBanner(
                    text = result.exceptionOrNull()?.localizedMessage ?: "Errore eliminazione.",
                    isError = true
                )
            }
        }
    }

    suspend fun lookupPosterPreview(title: String, mediaType: MediaType): ResolvedMediaMeta =
        posterService.lookup(title, mediaType)

    suspend fun lookupTrailers(
        title: String,
        mediaType: MediaType,
        fallbackThumbnailUrl: String?
    ): SeriesTrailerPair = trailerService.fetchTrailers(title, mediaType, fallbackThumbnailUrl)

    private fun showBanner(
        text: String,
        isError: Boolean = false,
        quickAddRecommendation: Recommendation? = null
    ) {
        _bannerMessage.value = BannerMessage(
            id = System.currentTimeMillis(),
            text = text,
            isError = isError,
            quickAddRecommendation = quickAddRecommendation
        )
    }

    private fun formatCommandLabel(action: VoiceActionType): String = when (action) {
        VoiceActionType.ADD_ITEM -> "AGGIUNGI"
        VoiceActionType.UPDATE_EPISODE -> "AGGIORNA EPISODIO"
        VoiceActionType.EDIT_ITEM -> "MODIFICA"
        VoiceActionType.DELETE_ITEM -> "ELIMINA"
        VoiceActionType.RECOMMEND -> "CONSIGLI AI"
        VoiceActionType.VOTE_SUGGESTION -> "VOTO CONSIGLIO"
        VoiceActionType.ADD_SUGGESTION -> "SALVA CONSIGLIO"
        VoiceActionType.CHAT_RESPONSE -> "CONSIGLIO AI"
        VoiceActionType.UNKNOWN -> "RISPOSTA"
    }

    private fun buildEntityTags(cmd: ParsedVoiceCommand): List<String> = buildList {
        cmd.title?.takeIf { it.isNotBlank() }?.let { add("TITOLO: $it") }
        cmd.basedOnTitle?.takeIf { it.isNotBlank() }?.let { add("SIMILE A: $it") }
        cmd.mediaType?.let { add("TIPO: ${it.labelIt}") }
        cmd.watchStatus?.let { add("LISTA: ${it.labelIt}") }
        cmd.episodeNumber?.let { add("EP: $it") }
        cmd.episodeDelta?.let { delta -> add("EP: ${if (delta >= 0) "+$delta" else "$delta"}") }
        cmd.rating?.let { add("VOTO: $it/10") }
        cmd.suggestionSlotIndex?.let { add("CONSIGLIO #${it + 1}") }
        cmd.vote?.let { add(if (it == FeedbackVote.UP) "POLLICE SU" else "POLLICE GIÙ") }
    }

    private companion object {
        const val TAG = "KomaListVM"
        const val STOP_TIMEOUT_MILLIS = 5000L
        val FOLLOW_UP_REFERENCE_REGEX = Regex(
            """(?i)\b(il\s+primo|la\s+prima|il\s+secondo|la\s+seconda|il\s+terzo|la\s+terza|quello|quella|questo|questa|l['’]ultimo|di\s+pi[uù])\b"""
        )
    }
}
