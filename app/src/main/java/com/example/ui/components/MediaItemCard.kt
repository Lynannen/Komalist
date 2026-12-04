package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.MediaItem
import com.example.data.model.MediaType
import com.example.data.model.WatchStatus
import com.example.ui.theme.MangaInkBlack
import com.example.ui.theme.MangaWhite

@Composable
fun MediaItemCard(
    item: MediaItem,
    onClick: () -> Unit,
    onIncrementEpisode: () -> Unit,
    onDecrementEpisode: () -> Unit,
    panelNumber: Int? = null,
    modifier: Modifier = Modifier
) {
    val type = item.resolvedType()
    val status = item.resolvedStatus()

    MangaPanel(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .testTag("media_item_card_${item.id}"),
        shadowOffset = 4.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Top manga panel editorial header strip (monochrome ink + chapter number)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(BorderStroke(1.dp, MaterialTheme.colorScheme.outline))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val chapterLabel = if (panelNumber != null) {
                    "KOMA #${panelNumber.toString().padStart(2, '0')} • ${type.shortBadge}"
                } else {
                    type.shortBadge
                }
                Text(
                    text = chapterLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = status.labelIt.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                // Vibrant FULL-COLOR cover plate framed in a double Japanese manga ink gutter
                Box(
                    modifier = Modifier
                        .background(MangaWhite)
                        .border(BorderStroke(1.5.dp, MangaInkBlack))
                        .padding(2.dp)
                ) {
                    ColorPosterFrame(
                        title = item.title,
                        posterUrl = item.posterUrl,
                        mediaType = type,
                        badgeText = null,
                        modifier = Modifier.size(width = 78.dp, height = 112.dp)
                    )
                }

                // Strictly Monochrome Sumi-Ink Content Column
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (item.rating > 0L) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Row(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.primary)
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Star,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "${item.rating}/10",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }

                    // Metadata strip (Year + Genres)
                    val metaParts = buildList {
                        item.releaseYear?.takeIf { it > 0 }?.let { add(it.toString()) }
                        if (item.genres.isNotEmpty()) add(item.genres.take(2).joinToString(" / "))
                    }
                    if (metaParts.isNotEmpty()) {
                        Text(
                            text = metaParts.joinToString(" • ").uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!item.notes.isNullOrBlank()) {
                        Text(
                            text = "“${item.notes}”",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Episode Progress Bar with Manga Ink Tick Marks & Quick +/- Controls
                    if (type != MediaType.MOVIE) {
                        val progressFraction = if (item.totalEpisodes > 0L) {
                            (item.currentEpisode.toFloat() / item.totalEpisodes.toFloat()).coerceIn(0f, 1f)
                        } else if (status == WatchStatus.WATCHED) {
                            1f
                        } else if (item.currentEpisode > 0L) {
                            0.45f
                        } else {
                            0f
                        }

                        MangaInkProgressBar(
                            progress = progressFraction,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val epText = if (item.totalEpisodes > 0L) {
                                "EP. ${item.currentEpisode} / ${item.totalEpisodes}"
                            } else {
                                "EP. ${item.currentEpisode}"
                            }
                            Text(
                                text = epText,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(width = 48.dp, height = 38.dp)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                        .clickable(enabled = item.currentEpisode > 0L) { onDecrementEpisode() }
                                        .testTag("ep_dec_${item.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Remove,
                                        contentDescription = stringResource(R.string.cd_decrement_ep),
                                        tint = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(width = 58.dp, height = 38.dp)
                                        .background(MaterialTheme.colorScheme.primary)
                                        .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
                                        .clickable { onIncrementEpisode() }
                                        .testTag("ep_inc_${item.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Add,
                                            contentDescription = stringResource(R.string.cd_increment_ep),
                                            tint = MaterialTheme.colorScheme.onPrimary,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "EP",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        MangaStampBadge(
                            text = if (status == WatchStatus.WATCHED) "FILM COMPLETATO" else status.labelIt,
                            inverted = status == WatchStatus.WATCHED
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MangaInkProgressBar(
    progress: Float,
    modifier: Modifier = Modifier
) {
    val ink = MaterialTheme.colorScheme.outline
    val fill = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    Box(
        modifier = modifier
            .background(track)
            .border(BorderStroke(1.5.dp, ink))
    ) {
        if (progress > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(progress)
                    .background(fill)
            )
        }
        // Subtle vertical ink division ticks across the bar
        Canvas(modifier = Modifier.fillMaxSize()) {
            val divisions = 10
            val step = size.width / divisions
            for (i in 1 until divisions) {
                val x = i * step
                drawLine(
                    color = ink.copy(alpha = 0.35f),
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.dp.toPx()
                )
            }
        }
    }
}
