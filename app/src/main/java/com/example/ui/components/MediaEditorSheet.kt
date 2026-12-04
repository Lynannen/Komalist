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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ImageSearch
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.WatchStatus
import com.example.data.remote.ResolvedMediaMeta
import com.example.data.remote.SeriesTrailerPair
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaEditorSheet(
    editingItem: MediaItem?,
    initialStatus: WatchStatus,
    onDismiss: () -> Unit,
    onLookupPoster: suspend (String, MediaType) -> ResolvedMediaMeta,
    onLookupTrailers: (suspend (String, MediaType, String?) -> SeriesTrailerPair)? = null,
    onThumbsUpClick: ((MediaItem) -> Unit)? = null,
    onThumbsDownClick: ((MediaItem) -> Unit)? = null,
    onSave: (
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
    ) -> Unit,
    onDelete: ((MediaItem) -> Unit)?
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var title by remember(editingItem?.id) { mutableStateOf(editingItem?.title.orEmpty()) }
    var mediaType by remember(editingItem?.id) {
        mutableStateOf(editingItem?.resolvedType() ?: MediaType.ANIME)
    }
    var watchStatus by remember(editingItem?.id) {
        mutableStateOf(editingItem?.resolvedStatus() ?: initialStatus)
    }
    var currentEpisode by remember(editingItem?.id) {
        mutableLongStateOf(editingItem?.currentEpisode ?: 0L)
    }
    var totalEpisodesText by remember(editingItem?.id) {
        mutableStateOf(editingItem?.totalEpisodes?.takeIf { it > 0L }?.toString().orEmpty())
    }
    var ratingSlider by remember(editingItem?.id) {
        mutableFloatStateOf((editingItem?.rating ?: 0L).toFloat())
    }
    var notes by remember(editingItem?.id) { mutableStateOf(editingItem?.notes.orEmpty()) }
    var genres by remember(editingItem?.id) { mutableStateOf(editingItem?.genres.orEmpty()) }
    var posterUrl by remember(editingItem?.id) { mutableStateOf(editingItem?.posterUrl) }
    var releaseYear by remember(editingItem?.id) { mutableStateOf(editingItem?.releaseYear) }
    var isSearchingPoster by remember { mutableStateOf(false) }
    var trailers by remember(editingItem?.id) { mutableStateOf<SeriesTrailerPair?>(null) }
    var isLoadingTrailers by remember(editingItem?.id) { mutableStateOf(false) }

    LaunchedEffect(editingItem?.id, onLookupTrailers) {
        val existing = editingItem
        if (existing != null && onLookupTrailers != null && existing.title.isNotBlank()) {
            isLoadingTrailers = true
            trailers = runCatching {
                onLookupTrailers(existing.title, existing.resolvedType(), existing.posterUrl)
            }.getOrNull()
            isLoadingTrailers = false
        }
    }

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
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (editingItem == null) "NUOVO TITOLO" else "MODIFICA TITOLO",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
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

            // Live Color Poster Preview + Auto Lookup
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ColorPosterFrame(
                    title = title.ifBlank { "Anteprima" },
                    posterUrl = posterUrl,
                    mediaType = mediaType,
                    badgeText = mediaType.shortBadge,
                    modifier = Modifier.size(width = 76.dp, height = 108.dp)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { if (it.length <= 160) title = it },
                        label = { Text("Titolo (es. Attack on Titan)") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("editor_title_input")
                    )
                    OutlinedButton(
                        onClick = {
                            if (title.isNotBlank() && !isSearchingPoster) {
                                scope.launch {
                                    isSearchingPoster = true
                                    val meta = onLookupPoster(title, mediaType)
                                    if (!meta.posterUrl.isNullOrBlank()) posterUrl = meta.posterUrl
                                    if (totalEpisodesText.isBlank() && meta.totalEpisodes != null) {
                                        totalEpisodesText = meta.totalEpisodes.toString()
                                    }
                                    if (genres.isEmpty() && meta.genres.isNotEmpty()) genres = meta.genres
                                    if (releaseYear == null && meta.releaseYear != null) releaseYear = meta.releaseYear
                                    isSearchingPoster = false
                                    if (onLookupTrailers != null) {
                                        isLoadingTrailers = true
                                        trailers = runCatching {
                                            onLookupTrailers(title, mediaType, posterUrl)
                                        }.getOrNull()
                                        isLoadingTrailers = false
                                    }
                                }
                            }
                        },
                        enabled = title.isNotBlank() && !isSearchingPoster,
                        shape = RoundedCornerShape(2.dp),
                        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (isSearchingPoster) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                imageVector = Icons.Filled.ImageSearch,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("CERCA COVER E TRAILER", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }

            // 2 Real Series Trailers (Italian + Japanese Sub ITA) when viewing a series or after lookup
            if (isLoadingTrailers || trailers != null) {
                TrailersMangaSection(
                    trailers = trailers,
                    isLoading = isLoadingTrailers
                )
            }

            // Quick Thumbs Up / Thumbs Down + AI Argumentation bar for any existing series
            if (editingItem != null && (onThumbsUpClick != null || onThumbsDownClick != null)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onThumbsUpClick != null) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .background(MaterialTheme.colorScheme.primary)
                                .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                .clickable { onThumbsUpClick(editingItem) }
                                .testTag("editor_thumbs_up_button"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ThumbUp,
                                contentDescription = stringResource(R.string.thumb_up_cd),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "POLLICE SU",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }

                    if (onThumbsDownClick != null) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .background(MaterialTheme.colorScheme.surface)
                                .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                .clickable { onThumbsDownClick(editingItem) }
                                .testTag("editor_thumbs_down_button"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ThumbDown,
                                contentDescription = stringResource(R.string.thumb_down_cd),
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "POLLICE GIÙ / AI",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Media Type Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("CATEGORIA", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    MediaType.entries.forEach { option ->
                        val selected = mediaType == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surface
                                )
                                .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                .clickable { mediaType = option },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = option.labelIt.uppercase(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Watch Status Selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("STATO", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    WatchStatus.entries.forEach { option ->
                        val selected = watchStatus == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .background(
                                    if (selected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surface
                                )
                                .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
                                .clickable { watchStatus = option },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = option.labelIt,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary
                                else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            // Episode Progress Controls
            if (mediaType != MediaType.MOVIE) {
                MangaPanel(
                    modifier = Modifier.fillMaxWidth(),
                    shadowOffset = 3.dp
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("EPISODIO ATTUALE", style = MaterialTheme.typography.labelMedium)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                IconButton(
                                    onClick = { if (currentEpisode > 0) currentEpisode-- },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                ) {
                                    Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.cd_decrement_ep))
                                }
                                Text(
                                    text = currentEpisode.toString(),
                                    style = MaterialTheme.typography.headlineSmall
                                )
                                IconButton(
                                    onClick = { if (currentEpisode < 10_000) currentEpisode++ },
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
                        }

                        OutlinedTextField(
                            value = totalEpisodesText,
                            onValueChange = { raw ->
                                totalEpisodesText = raw.filter { it.isDigit() }.take(4)
                            },
                            label = { Text("Tot. EP") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(104.dp)
                        )
                    }
                }
            }

            // Rating 0..10
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("VOTO PERSONALE", style = MaterialTheme.typography.labelLarge)
                    val scoreInt = ratingSlider.toInt()
                    Text(
                        text = if (scoreInt == 0) "Senza voto" else "$scoreInt / 10",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                Slider(
                    value = ratingSlider,
                    onValueChange = { ratingSlider = it },
                    valueRange = 0f..10f,
                    steps = 9,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.outlineVariant
                    )
                )
            }

            // Notes
            OutlinedTextField(
                value = notes,
                onValueChange = { if (it.length <= 500) notes = it },
                label = { Text("Note personali (opzionale)") },
                minLines = 2,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (editingItem != null && onDelete != null) {
                    OutlinedButton(
                        onClick = {
                            onDelete(editingItem)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(2.dp),
                        border = BorderStroke(2.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .height(52.dp)
                            .testTag("editor_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.action_delete)
                        )
                    }
                }

                Button(
                    onClick = {
                        val cleanTitle = title.trim()
                        if (cleanTitle.isNotEmpty()) {
                            val totalEp = if (mediaType == MediaType.MOVIE) {
                                1L
                            } else {
                                totalEpisodesText.toLongOrNull() ?: 0L
                            }
                            onSave(
                                editingItem?.id,
                                cleanTitle,
                                mediaType,
                                watchStatus,
                                if (mediaType == MediaType.MOVIE && watchStatus == WatchStatus.WATCHED) 1L else currentEpisode,
                                totalEp,
                                ratingSlider.toLong(),
                                genres,
                                posterUrl,
                                notes.trim().takeIf { it.isNotEmpty() },
                                releaseYear
                            )
                            onDismiss()
                        }
                    },
                    enabled = title.trim().isNotEmpty(),
                    shape = RoundedCornerShape(2.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("editor_save_button")
                ) {
                    Text(
                        text = stringResource(R.string.action_save),
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
            }
        }
    }
}
