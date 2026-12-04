package com.example.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.LockClock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.FeedbackVote
import com.example.data.model.MediaType
import com.example.data.model.Recommendation
import com.example.ui.theme.MangaInkBlack
import com.example.ui.theme.MangaWhite
import com.example.viewmodel.CategoryDailyQuota
import com.example.viewmodel.DailyRecommendationQuota
import com.example.viewmodel.UiState

@Composable
fun TopSuggestionsSection(
    recommendationsState: UiState<List<Recommendation>>,
    categoryQuotas: Map<MediaType, CategoryDailyQuota>,
    nowMs: Long,
    isRefreshingAll: Boolean,
    refreshingSlots: Set<Int>,
    activeAnchor: String?,
    errorMessage: String?,
    onRefreshAll: () -> Unit,
    onVote: (Recommendation, FeedbackVote) -> Unit,
    onAlreadyWatched: (Recommendation) -> Unit,
    onOpenDetails: (Recommendation) -> Unit,
    onAddToPlan: (Recommendation) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Manga Chapter Section Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MangaStampBadge(
                        text = stringResource(R.string.section_suggestions_badge),
                        inverted = true
                    )
                    Text(
                        text = stringResource(R.string.section_suggestions_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }
                if (!activeAnchor.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "ISPIRATI A: ${activeAnchor.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                    .clickable(enabled = !isRefreshingAll) { onRefreshAll() }
                    .testTag("refresh_suggestions_button"),
                contentAlignment = Alignment.Center
            ) {
                if (isRefreshingAll) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.Refresh,
                        contentDescription = stringResource(R.string.suggestions_refresh),
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        if (!errorMessage.isNullOrBlank()) {
            MangaPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                shadowOffset = 2.dp
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = errorMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    MangaStampBadge(
                        text = "RIPROVA",
                        inverted = true,
                        modifier = Modifier.clickable { onRefreshAll() }
                    )
                }
            }
        }

        val rawItems = (recommendationsState as? UiState.Success)?.data.orEmpty()
        val recBySlot = remember(rawItems) { rawItems.associateBy { it.slotIndex.toInt() } }
        val rowState = rememberLazyListState()
        val scope = rememberCoroutineScope()
        val focusedSlotIndex by remember {
            derivedStateOf { rowState.firstVisibleItemIndex.coerceIn(0, 2) }
        }

        // Always-visible 3-Category Manga Tab Bar: [01 ANIME] [02 SERIE TV] [03 FILM]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .testTag("suggestion_category_tabs"),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            DailyRecommendationQuota.canonicalSlots.forEach { (slotIdx, category) ->
                val quota = categoryQuotas[category]
                    ?: CategoryDailyQuota(mediaType = category, usedCount = 0)
                val selected = focusedSlotIndex == slotIdx
                val counterText = if (quota.isLocked) {
                    "24H"
                } else {
                    "${quota.remaining}/${quota.maxPerDay}"
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surface
                        )
                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                        .clickable {
                            scope.launch { rowState.animateScrollToItem(slotIdx) }
                        }
                        .testTag("suggestion_tab_${category.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = category.shortBadge,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = counterText,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        when {
            recommendationsState is UiState.Loading || (isRefreshingAll && rawItems.isEmpty()) -> {
                MangaPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shadowOffset = 4.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.suggestions_loading),
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }

            recommendationsState is UiState.Error -> {
                MangaPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shadowOffset = 3.dp
                ) {
                    Text(
                        text = recommendationsState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            else -> {
                LazyRow(
                    state = rowState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("top_suggestions_row")
                ) {
                    items(
                        items = DailyRecommendationQuota.canonicalSlots,
                        key = { (slotIdx, _) -> "canonical_slot_$slotIdx" }
                    ) { (slotIdx, requiredType) ->
                        val quota = categoryQuotas[requiredType]
                            ?: CategoryDailyQuota(mediaType = requiredType, usedCount = 0)
                        val rec = recBySlot[slotIdx]?.takeIf { it.resolvedType() == requiredType }

                        when {
                            quota.isLocked -> {
                                LockedCategoryMangaCard(
                                    slotIndex = slotIdx,
                                    mediaType = requiredType,
                                    remainingCooldownMs = quota.remainingCooldownMs(nowMs)
                                )
                            }

                            rec == null -> {
                                LoadingCategoryMangaCard(
                                    slotIndex = slotIdx,
                                    mediaType = requiredType,
                                    remainingToday = quota.remaining,
                                    maxPerDay = quota.maxPerDay
                                )
                            }

                            else -> {
                                SuggestionMangaCard(
                                    recommendation = rec,
                                    remainingToday = quota.remaining,
                                    maxPerDay = quota.maxPerDay,
                                    isUpdating = isRefreshingAll || slotIdx in refreshingSlots,
                                    onThumbUp = { onVote(rec, FeedbackVote.UP) },
                                    onAlreadyWatched = { onAlreadyWatched(rec) },
                                    onThumbDown = { onVote(rec, FeedbackVote.DOWN) },
                                    onOpenDetails = { onOpenDetails(rec) },
                                    onAddToPlan = { onAddToPlan(rec) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingCategoryMangaCard(
    slotIndex: Int,
    mediaType: MediaType,
    remainingToday: Int,
    maxPerDay: Int
) {
    val slotNumber = "0${slotIndex + 1}"
    MangaPanel(
        modifier = Modifier
            .width(248.dp)
            .height(360.dp)
            .testTag("suggestion_loading_$slotIndex"),
        backgroundColor = MaterialTheme.colorScheme.surface,
        shadowOffset = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MangaStampBadge(
                    text = "$slotNumber • ${mediaType.shortBadge}",
                    inverted = true
                )
                MangaStampBadge(
                    text = "$remainingToday/$maxPerDay OGGI",
                    inverted = false
                )
            }

            Spacer(modifier = Modifier.height(48.dp))

            CircularProgressIndicator(
                modifier = Modifier.size(32.dp),
                strokeWidth = 2.5.dp,
                color = MaterialTheme.colorScheme.primary
            )

            Text(
                text = "PREPARO UN CONSIGLIO ${mediaType.shortBadge}…",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Text(
                text = "Sto selezionando un titolo ${mediaType.labelIt} adatto ai tuoi gusti.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LockedCategoryMangaCard(
    slotIndex: Int,
    mediaType: MediaType,
    remainingCooldownMs: Long
) {
    val slotNumber = "0${slotIndex + 1}"
    val waitText = DailyRecommendationQuota.formatCooldownItalian(remainingCooldownMs)
    MangaPanel(
        modifier = Modifier
            .width(248.dp)
            .height(360.dp)
            .testTag("suggestion_locked_$slotIndex"),
        backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
        shadowOffset = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MangaStampBadge(
                    text = "$slotNumber • ${mediaType.shortBadge}",
                    inverted = true
                )
                MangaStampBadge(
                    text = "0/3 OGGI",
                    inverted = false
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            Box(
                modifier = Modifier
                    .size(64.dp)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(BorderStroke(2.5.dp, MaterialTheme.colorScheme.outline)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.LockClock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(34.dp)
                )
            }

            Text(
                text = "PAUSA 24H • ${mediaType.labelIt.uppercase()}",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )

            Text(
                text = "Hai usato i 3 scarta/accetta giornalieri per ${mediaType.labelIt}. Al termine del conto alla rovescia avrai 3 nuovi consigli!",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primary)
                    .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "NUOVI TRA ${waitText.uppercase()}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            }
        }
    }
}

@Composable
private fun SuggestionMangaCard(
    recommendation: Recommendation,
    remainingToday: Int,
    maxPerDay: Int,
    isUpdating: Boolean,
    onThumbUp: () -> Unit,
    onAlreadyWatched: () -> Unit,
    onThumbDown: () -> Unit,
    onOpenDetails: () -> Unit,
    onAddToPlan: () -> Unit
) {
    val slotNumber = "0${recommendation.slotIndex + 1}"
    MangaPanel(
        modifier = Modifier
            .width(248.dp)
            .testTag("suggestion_card_${recommendation.slotIndex}"),
        shadowOffset = 4.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Full-Color Poster Frame inside stark B&W Manga panel (tapping opens plot & AI Q&A)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !isUpdating) { onOpenDetails() }
                    .testTag("suggestion_open_details_${recommendation.slotIndex}")
            ) {
                ColorPosterFrame(
                    title = recommendation.title,
                    posterUrl = recommendation.posterUrl,
                    mediaType = recommendation.resolvedType(),
                    badgeText = "$slotNumber • ${recommendation.resolvedType().shortBadge}",
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3.2f)
                )

                // Quick add-to-plan bookmark stamp in top-right
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp)
                        .size(40.dp)
                        .background(MangaWhite)
                        .border(BorderStroke(1.5.dp, MangaInkBlack))
                        .clickable(enabled = !isUpdating) { onAddToPlan() }
                        .testTag("suggestion_add_${recommendation.slotIndex}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.BookmarkAdd,
                        contentDescription = stringResource(R.string.add_suggestion_cd),
                        tint = MangaInkBlack,
                        modifier = Modifier.size(20.dp)
                    )
                }

                if (isUpdating) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(MangaInkBlack.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = MangaWhite,
                            strokeWidth = 2.5.dp
                        )
                    }
                }
            }

            // Monochrome Manga Copy & 3-Button Row: [SÌ 👍] [VISTO ✊] [NO 👎]
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !isUpdating) { onOpenDetails() },
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = recommendation.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        MangaStampBadge(
                            text = "$remainingToday/$maxPerDay OGGI",
                            inverted = false
                        )
                    }

                    if (!recommendation.basedOn.isNullOrBlank()) {
                        Text(
                            text = recommendation.basedOn.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Text(
                        text = recommendation.pitch,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        minLines = 2,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = stringResource(R.string.detail_tap_more),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Spacer(modifier = Modifier.height(2.dp))

                // 3-Button Manga Action Row (>=48dp height each!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // 1. Pollice in su (SÌ)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .background(MaterialTheme.colorScheme.primary)
                            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                            .clickable(enabled = !isUpdating) { onThumbUp() }
                            .testTag("suggestion_thumb_up_${recommendation.slotIndex}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ThumbUp,
                                contentDescription = stringResource(R.string.thumb_up_cd),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "SÌ",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }

                    // 2. Pugno (VISTO) — center button between SÌ and NO
                    Box(
                        modifier = Modifier
                            .weight(1.25f)
                            .height(50.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                            .clickable(enabled = !isUpdating) { onAlreadyWatched() }
                            .testTag("suggestion_watched_${recommendation.slotIndex}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            MangaFistIcon(
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "VISTO",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    // 3. Pollice in giù (NO)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                            .clickable(enabled = !isUpdating) { onThumbDown() }
                            .testTag("suggestion_thumb_down_${recommendation.slotIndex}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ThumbDown,
                                contentDescription = stringResource(R.string.thumb_down_cd),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "NO",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Ultra-minimal single-screen Top Suggestions stage for the redesigned Home screen.
 * Swipe horizontally (right-to-left) just like the News strip to move across the 3 canonical
 * slots: ANIME -> SERIE TV -> FILM, with zero top category tabs and just two unmistakable
 * actions on each card: [👍 MI INTERESSA] and [👎 SCARTA]. Tapping the poster or title opens Details.
 */
@Composable
fun CompactSuggestionsStage(
    recommendationsState: UiState<List<Recommendation>>,
    categoryQuotas: Map<MediaType, CategoryDailyQuota>,
    nowMs: Long,
    isRefreshingAll: Boolean,
    refreshingSlots: Set<Int>,
    errorMessage: String?,
    onRefreshAll: () -> Unit,
    onThumbsUp: (Recommendation) -> Unit,
    onThumbsDown: (Recommendation) -> Unit,
    onOpenDetails: (Recommendation) -> Unit,
    modifier: Modifier = Modifier
) {
    val rawItems = (recommendationsState as? UiState.Success)?.data.orEmpty()
    val recBySlot = remember(rawItems) { rawItems.associateBy { it.slotIndex.toInt() } }
    val rowState = rememberLazyListState()
    val snapBehavior = rememberSnapFlingBehavior(lazyListState = rowState)

    val activeSlotIndex by remember {
        derivedStateOf {
            val layoutInfo = rowState.layoutInfo
            val visibleItems = layoutInfo.visibleItemsInfo
            if (visibleItems.isEmpty()) {
                rowState.firstVisibleItemIndex.coerceIn(0, 2)
            } else {
                val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                visibleItems.minByOrNull { item ->
                    kotlin.math.abs((item.offset + item.size / 2) - viewportCenter)
                }?.index?.coerceIn(0, 2) ?: 0
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            // Leave ~26dp peek of the next card on the right edge so horizontal swiping is obvious
            val cardWidth = (maxWidth - 52.dp).coerceIn(272.dp, 368.dp)

            LazyRow(
                state = rowState,
                flingBehavior = snapBehavior,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("top_suggestions_row")
            ) {
                items(
                    items = DailyRecommendationQuota.canonicalSlots,
                    key = { (slotIdx, _) -> "compact_slot_$slotIdx" }
                ) { (slotIdx, requiredType) ->
                    val quota = categoryQuotas[requiredType]
                        ?: CategoryDailyQuota(mediaType = requiredType, usedCount = 0)
                    val activeRec = recBySlot[slotIdx]?.takeIf { it.resolvedType() == requiredType }
                    val isSlotUpdating = isRefreshingAll || slotIdx in refreshingSlots
                    val quotaLabel = if (quota.isLocked) {
                        "PAUSA 24H"
                    } else {
                        "${quota.remaining}/${quota.maxPerDay} OGGI"
                    }

                    MangaPanel(
                        modifier = Modifier
                            .width(cardWidth)
                            .height(176.dp)
                            .testTag("suggestion_card_$slotIdx"),
                        shadowOffset = 3.dp
                    ) {
                        when {
                            quota.isLocked -> {
                                val waitText = DailyRecommendationQuota.formatCooldownItalian(
                                    quota.remainingCooldownMs(nowMs)
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(176.dp)
                                        .padding(16.dp)
                                        .testTag("suggestion_locked_$slotIdx"),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.LockClock,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        MangaStampBadge(
                                            text = requiredType.shortBadge,
                                            inverted = true
                                        )
                                        Text(
                                            text = "PAUSA 24H • ${requiredType.labelIt.uppercase()}",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Nuovi 3 consigli tra $waitText. Intanto chiedi a Gemini qui sotto senza limiti!",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            !errorMessage.isNullOrBlank() && activeRec == null -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(176.dp)
                                        .padding(16.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        MangaStampBadge(
                                            text = requiredType.shortBadge,
                                            inverted = true
                                        )
                                        Text(
                                            text = errorMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 3,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    MangaStampBadge(
                                        text = "RIPROVA",
                                        inverted = true,
                                        modifier = Modifier.clickable { onRefreshAll() }
                                    )
                                }
                            }

                            recommendationsState is UiState.Loading || activeRec == null -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(176.dp)
                                        .padding(18.dp)
                                        .testTag("suggestion_loading_$slotIdx"),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.5.dp,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        MangaStampBadge(
                                            text = requiredType.shortBadge,
                                            inverted = true
                                        )
                                        Text(
                                            text = "CERCO UN ${requiredType.shortBadge} PER TE…",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Un attimo, seleziono un titolo su misura.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            else -> {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(176.dp)
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    // Full-Color Real Preview Frame (tap -> Details)
                                    Box(
                                        modifier = Modifier
                                            .width(102.dp)
                                            .height(154.dp)
                                            .clickable(enabled = !isSlotUpdating) { onOpenDetails(activeRec) }
                                            .testTag("suggestion_open_details_$slotIdx")
                                    ) {
                                        ColorPosterFrame(
                                            title = activeRec.title,
                                            posterUrl = activeRec.posterUrl,
                                            mediaType = activeRec.resolvedType(),
                                            badgeText = null,
                                            modifier = Modifier
                                                .width(102.dp)
                                                .height(154.dp)
                                        )
                                        if (isSlotUpdating) {
                                            Box(
                                                modifier = Modifier
                                                    .matchParentSize()
                                                    .background(MangaInkBlack.copy(alpha = 0.55f)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(24.dp),
                                                    color = MangaWhite,
                                                    strokeWidth = 2.5.dp
                                                )
                                            }
                                        }
                                    }

                                    // Clean Content + Category Header + ONLY TWO buttons: [👍 MI INTERESSA] & [👎 SCARTA]
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(154.dp),
                                        verticalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = !isSlotUpdating) { onOpenDetails(activeRec) },
                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                MangaStampBadge(
                                                    text = requiredType.shortBadge,
                                                    inverted = true
                                                )
                                                Text(
                                                    text = quotaLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                            Text(
                                                text = activeRec.title,
                                                style = MaterialTheme.typography.titleMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = activeRec.pitch,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = stringResource(R.string.detail_tap_more_minimal),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            // Clear Button 1: MI INTERESSA (👍)
                                            Row(
                                                modifier = Modifier
                                                    .weight(1.3f)
                                                    .height(48.dp)
                                                    .background(MaterialTheme.colorScheme.primary)
                                                    .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                                    .clickable(enabled = !isSlotUpdating) { onThumbsUp(activeRec) }
                                                    .padding(horizontal = 6.dp)
                                                    .testTag("suggestion_thumb_up_$slotIdx"),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.ThumbUp,
                                                    contentDescription = stringResource(R.string.thumb_up_cd),
                                                    tint = MaterialTheme.colorScheme.onPrimary,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = stringResource(R.string.action_interested_short),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }

                                            // Clear Button 2: SCARTA (👎)
                                            Row(
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(48.dp)
                                                    .background(MaterialTheme.colorScheme.surface)
                                                    .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                                    .clickable(enabled = !isSlotUpdating) { onThumbsDown(activeRec) }
                                                    .padding(horizontal = 6.dp)
                                                    .testTag("suggestion_thumb_down_$slotIdx"),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.ThumbDown,
                                                    contentDescription = stringResource(R.string.thumb_down_cd),
                                                    tint = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = stringResource(R.string.action_discard_short),
                                                    style = MaterialTheme.typography.labelSmall,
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
                    }
                }
            }
        }

        // Minimal non-clickable manga ink swipe progress dashes (0 = Anime, 1 = Serie TV, 2 = Film)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("suggestions_swipe_indicator"),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DailyRecommendationQuota.canonicalSlots.forEach { (slotIdx, _) ->
                val isCurrent = activeSlotIndex == slotIdx
                val barWidth by animateDpAsState(
                    targetValue = if (isCurrent) 24.dp else 8.dp,
                    label = "suggestion_dash_$slotIdx"
                )
                Box(
                    modifier = Modifier
                        .width(barWidth)
                        .height(4.dp)
                        .background(
                            if (isCurrent) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline.copy(alpha = 0.28f)
                        )
                )
            }
        }
    }
}

/**
 * Crisp Japanese manga-style clenched fist icon (sumi-ink geometric silhouette) for the "VISTO" action.
 */
@Composable
fun MangaFistIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val stroke = Stroke(width = (w * 0.085f).coerceAtLeast(1.4f))
        val corner = CornerRadius(w * 0.1f, w * 0.1f)

        // 4 curled knuckles across top
        val fingerW = w * 0.18f
        val fingerH = h * 0.34f
        val startX = w * 0.14f
        for (i in 0 until 4) {
            val topY = if (i == 1 || i == 2) h * 0.08f else h * 0.13f
            val x = startX + i * fingerW
            drawRoundRect(
                color = tint,
                topLeft = Offset(x, topY),
                size = Size(fingerW * 0.88f, fingerH),
                cornerRadius = corner
            )
        }

        // Palm body
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.15f, h * 0.38f),
            size = Size(w * 0.70f, h * 0.36f),
            cornerRadius = CornerRadius(w * 0.12f, w * 0.12f)
        )

        // Thumb tucked across lower knuckles (white divider outline + ink fill)
        drawRoundRect(
            color = MangaWhite,
            topLeft = Offset(w * 0.10f, h * 0.37f),
            size = Size(w * 0.48f, h * 0.21f),
            cornerRadius = CornerRadius(w * 0.10f, w * 0.10f)
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.12f, h * 0.39f),
            size = Size(w * 0.44f, h * 0.17f),
            cornerRadius = CornerRadius(w * 0.09f, w * 0.09f),
            style = stroke
        )
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.14f, h * 0.41f),
            size = Size(w * 0.40f, h * 0.13f),
            cornerRadius = CornerRadius(w * 0.07f, w * 0.07f)
        )

        // Wrist cuff
        drawRoundRect(
            color = tint,
            topLeft = Offset(w * 0.27f, h * 0.75f),
            size = Size(w * 0.46f, h * 0.18f),
            cornerRadius = CornerRadius(w * 0.06f, w * 0.06f)
        )
    }
}
