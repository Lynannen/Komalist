package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.remote.NewsKind
import com.example.data.remote.SeriesNewsItem
import com.example.viewmodel.UiState

private enum class NewsFilterTab(val labelIt: String) {
    ALL("TUTTE"),
    EPISODES("EPISODI"),
    RELEASES("FILM & STAGIONI")
}

@Composable
fun NewsSection(
    newsState: UiState<List<SeriesNewsItem>>,
    hasTrackedOrInterestedTitles: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onAddNewsReleaseToPlan: (SeriesNewsItem) -> Unit,
    onOpenTrackedItem: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedFilter by remember { mutableStateOf(NewsFilterTab.ALL) }
    var showAllNewsSheet by remember { mutableStateOf(false) }

    val allNews = (newsState as? UiState.Success)?.data.orEmpty()
    val filteredNews = remember(allNews, selectedFilter) {
        when (selectedFilter) {
            NewsFilterTab.ALL -> allNews
            NewsFilterTab.EPISODES -> allNews.filter {
                it.kind == NewsKind.NEW_EPISODE || it.kind == NewsKind.UPCOMING_EPISODE
            }
            NewsFilterTab.RELEASES -> allNews.filter {
                it.kind == NewsKind.NEW_MOVIE ||
                    it.kind == NewsKind.NEW_SEASON ||
                    it.kind == NewsKind.IN_PRODUCTION
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("news_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Manga Divider line separating Top Suggestions from News Flash
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(2.dp)
                .background(MaterialTheme.colorScheme.outline)
        )

        // Header: [NEWS] NOVITÀ SUI TUOI TITOLI + [VEDI TUTTE] + [REFRESH]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                MangaStampBadge(
                    text = stringResource(R.string.section_news_badge),
                    inverted = true
                )
                Text(
                    text = stringResource(R.string.section_news_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (allNews.size > 2) {
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .background(MaterialTheme.colorScheme.surface)
                            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                            .clickable { showAllNewsSheet = true }
                            .padding(horizontal = 10.dp)
                            .testTag("news_see_all_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${stringResource(R.string.news_see_all)} (${allNews.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                        .clickable(enabled = !isRefreshing) { onRefresh() }
                        .testTag("refresh_news_button"),
                    contentAlignment = Alignment.Center
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.news_refresh_cd),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // Compact News Filter Tabs when there are updates
        if (allNews.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                NewsFilterTab.entries.forEach { tab ->
                    val selected = selectedFilter == tab
                    Box(
                        modifier = Modifier
                            .height(38.dp)
                            .background(
                                if (selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.surface
                            )
                            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                            .clickable { selectedFilter = tab }
                            .padding(horizontal = 12.dp)
                            .testTag("news_filter_${tab.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = tab.labelIt,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        when {
            newsState is UiState.Loading || (isRefreshing && allNews.isEmpty()) -> {
                MangaPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shadowOffset = 3.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.news_loading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            newsState is UiState.Error -> {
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
                            text = newsState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        MangaStampBadge(
                            text = "RIPROVA",
                            inverted = true,
                            modifier = Modifier.clickable { onRefresh() }
                        )
                    }
                }
            }

            allNews.isEmpty() -> {
                MangaPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    backgroundColor = MaterialTheme.colorScheme.surfaceVariant,
                    shadowOffset = 3.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Newspaper,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(26.dp)
                        )
                        Text(
                            text = if (!hasTrackedOrInterestedTitles) {
                                stringResource(R.string.news_empty_no_items)
                            } else {
                                stringResource(R.string.news_empty_no_updates)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            filteredNews.isEmpty() -> {
                MangaPanel(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    shadowOffset = 2.dp
                ) {
                    Text(
                        text = "Nessuna novità in questa categoria al momento.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("news_cards_row")
                ) {
                    items(filteredNews, key = { it.id }) { item ->
                        NewsMangaCard(
                            news = item,
                            onAddToPlan = { onAddNewsReleaseToPlan(item) },
                            onOpenTracked = { item.existingMediaItemId?.let(onOpenTrackedItem) },
                            modifier = Modifier.width(304.dp)
                        )
                    }
                }
            }
        }
    }

    if (showAllNewsSheet) {
        AllNewsModalSheet(
            newsList = allNews,
            onAddToPlan = onAddNewsReleaseToPlan,
            onOpenTracked = { id ->
                showAllNewsSheet = false
                onOpenTrackedItem(id)
            },
            onDismiss = { showAllNewsSheet = false }
        )
    }
}

@Composable
private fun NewsMangaCard(
    news: SeriesNewsItem,
    onAddToPlan: () -> Unit,
    onOpenTracked: () -> Unit,
    modifier: Modifier = Modifier
) {
    val canAddNewRelease = news.isNewSequelOrMovie || news.existingMediaItemId == null

    MangaPanel(
        modifier = modifier.testTag("news_card_${news.id}"),
        shadowOffset = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top badges: News Kind + Source List Origin
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MangaStampBadge(
                    text = news.kind.badgeIt,
                    inverted = true
                )
                MangaStampBadge(
                    text = "DA: ${news.origin.badgeIt}",
                    inverted = false
                )
            }

            // Full-Color Real Poster (left) + Crisp Monochrome Manga News Copy (right)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top
            ) {
                ColorPosterFrame(
                    title = news.newReleaseTitle,
                    posterUrl = news.posterUrl,
                    mediaType = news.mediaType,
                    badgeText = news.mediaType.shortBadge,
                    modifier = Modifier
                        .width(82.dp)
                        .height(114.dp)
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = news.relatedSeriesTitle.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = news.headline,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = news.dateLabel.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Text(
                        text = news.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Action CTA Row (>=48dp touch target)
            if (canAddNewRelease) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(MaterialTheme.colorScheme.primary)
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                        .clickable { onAddToPlan() }
                        .padding(horizontal = 12.dp)
                        .testTag("news_add_plan_${news.id}"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "AGGIUNGI A DA GUARDARE",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                        .clickable { onOpenTracked() }
                        .padding(horizontal = 12.dp)
                        .testTag("news_open_item_${news.id}"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.OpenInNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "APRI SCHEDA IN LISTA",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AllNewsModalSheet(
    newsList: List<SeriesNewsItem>,
    onAddToPlan: (SeriesNewsItem) -> Unit,
    onOpenTracked: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MangaStampBadge(
                        text = stringResource(R.string.section_news_badge),
                        inverted = true
                    )
                    Text(
                        text = "TUTTE LE NOVITÀ (${newsList.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground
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

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .background(MaterialTheme.colorScheme.outline)
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(newsList, key = { "sheet_${it.id}" }) { item ->
                    NewsMangaCard(
                        news = item,
                        onAddToPlan = { onAddToPlan(item) },
                        onOpenTracked = { item.existingMediaItemId?.let(onOpenTracked) },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Ultra-minimal, single-row News strip pinned cleanly at the bottom of the single-screen Home.
 * Keeps vertical height tight (~138dp) while exposing real episode/sequel/movie release news
 * and a one-tap "Tutte" sheet for browsing the full feed.
 */
@Composable
fun CompactHomeNewsStrip(
    newsState: UiState<List<SeriesNewsItem>>,
    hasTrackedOrInterestedTitles: Boolean,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onAddNewsReleaseToPlan: (SeriesNewsItem) -> Unit,
    onOpenTrackedItem: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAllNewsSheet by remember { mutableStateOf(false) }
    val allNews = (newsState as? UiState.Success)?.data.orEmpty()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("news_section"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Minimal Hairline + Compact Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                MangaStampBadge(
                    text = stringResource(R.string.section_news_badge),
                    inverted = true
                )
                Text(
                    text = stringResource(R.string.section_news_minimal_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (allNews.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .height(36.dp)
                            .clickable { showAllNewsSheet = true }
                            .padding(horizontal = 8.dp)
                            .testTag("news_see_all_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "TUTTE (${allNews.size})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                IconButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("refresh_news_button")
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.news_refresh_cd),
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        when {
            newsState is UiState.Loading || (isRefreshing && allNews.isEmpty()) -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .padding(horizontal = 16.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.news_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            allNews.isEmpty() -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .padding(horizontal = 16.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.55f)))
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Newspaper,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = if (!hasTrackedOrInterestedTitles) {
                            stringResource(R.string.news_empty_compact)
                        } else {
                            stringResource(R.string.news_empty_no_updates)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            else -> {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("news_cards_row")
                ) {
                    items(allNews, key = { "compact_${it.id}" }) { item ->
                        CompactNewsCard(
                            news = item,
                            onAddToPlan = { onAddNewsReleaseToPlan(item) },
                            onOpenTracked = {
                                item.existingMediaItemId?.let(onOpenTrackedItem)
                                    ?: run { showAllNewsSheet = true }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showAllNewsSheet) {
        AllNewsModalSheet(
            newsList = allNews,
            onAddToPlan = onAddNewsReleaseToPlan,
            onOpenTracked = { id ->
                showAllNewsSheet = false
                onOpenTrackedItem(id)
            },
            onDismiss = { showAllNewsSheet = false }
        )
    }
}

@Composable
private fun CompactNewsCard(
    news: SeriesNewsItem,
    onAddToPlan: () -> Unit,
    onOpenTracked: () -> Unit
) {
    val canAdd = news.isNewSequelOrMovie || news.existingMediaItemId == null
    Row(
        modifier = Modifier
            .width(268.dp)
            .height(84.dp)
            .background(MaterialTheme.colorScheme.surface)
            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
            .clickable {
                if (canAdd) onAddToPlan() else onOpenTracked()
            }
            .padding(8.dp)
            .testTag("news_card_${news.id}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ColorPosterFrame(
            title = news.newReleaseTitle,
            posterUrl = news.posterUrl,
            mediaType = news.mediaType,
            badgeText = null,
            modifier = Modifier
                .width(48.dp)
                .height(68.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = "${news.kind.badgeIt} • ${news.dateLabel.uppercase()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = news.headline,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier
                .size(40.dp)
                .background(
                    if (canAdd) MaterialTheme.colorScheme.primary
                    else MaterialTheme.colorScheme.surfaceVariant
                )
                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                .clickable {
                    if (canAdd) onAddToPlan() else onOpenTracked()
                }
                .testTag(if (canAdd) "news_add_plan_${news.id}" else "news_open_item_${news.id}"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = if (canAdd) Icons.Filled.Add else Icons.Filled.OpenInNew,
                contentDescription = if (canAdd) stringResource(R.string.add_suggestion_cd) else null,
                tint = if (canAdd) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

