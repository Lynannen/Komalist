package com.example.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.remote.SeriesTrailer
import com.example.data.remote.SeriesTrailerPair
import com.example.ui.theme.MangaInkBlack
import com.example.ui.theme.MangaWhite

/**
 * Manga-styled 2-Trailer Preview panel showing:
 * 1. Italian Trailer (when available)
 * 2. Japanese Trailer with Italian subtitles (Sub ITA / Official Japanese PV)
 * Strictly monochrome ink chrome with ONLY the real video thumbnails in full color.
 */
@Composable
fun TrailersMangaSection(
    trailers: SeriesTrailerPair?,
    isLoading: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current

    MangaPanel(
        modifier = modifier
            .fillMaxWidth()
            .testTag("trailers_manga_section"),
        shadowOffset = 4.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                MangaStampBadge(
                    text = stringResource(R.string.trailers_section_badge),
                    inverted = true
                )
                Text(
                    text = stringResource(R.string.trailers_section_subtitle),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isLoading && trailers == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.5.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.trailers_loading),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else if (trailers != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TrailerPreviewCard(
                        trailer = trailers.italianTrailer,
                        onClick = { openTrailerUrl(context, trailers.italianTrailer.watchUrl) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trailer_card_italian")
                    )
                    TrailerPreviewCard(
                        trailer = trailers.japaneseSubItaTrailer,
                        onClick = { openTrailerUrl(context, trailers.japaneseSubItaTrailer.watchUrl) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trailer_card_japanese_sub_ita")
                    )
                }
            }
        }
    }
}

@Composable
private fun TrailerPreviewCard(
    trailer: SeriesTrailer,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val thumbUrl = trailer.thumbnailUrl?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    var thumbLoaded by remember(thumbUrl) { mutableStateOf(false) }

    val imageRequest = remember(context, thumbUrl) {
        if (thumbUrl != null) {
            ImageRequest.Builder(context)
                .data(thumbUrl)
                .addHeader("User-Agent", "KomaListAndroid/1.0 (https://komalist.app)")
                .crossfade(true)
                .build()
        } else null
    }

    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surface)
            .border(BorderStroke(2.dp, MaterialTheme.colorScheme.outline))
            .clickable { onClick() }
    ) {
        // 16:9 Full-Color Real Video Thumbnail with crisp Manga Play Overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(BorderStroke(1.dp, MangaInkBlack))
        ) {
            if (!thumbLoaded) {
                HalftoneBackdrop(
                    modifier = Modifier.fillMaxSize(),
                    spacingDp = 7.dp,
                    dotRadiusDp = 1.dp
                )
            }

            if (imageRequest != null) {
                AsyncImage(
                    model = imageRequest,
                    contentDescription = trailer.videoTitle,
                    contentScale = ContentScale.Crop,
                    onSuccess = { thumbLoaded = true },
                    onError = { thumbLoaded = false },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Subtle dark scrim so the manga play stamp pops cleanly over any frame
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MangaInkBlack.copy(alpha = 0.24f))
            )

            // Top-left language badge ("ITA" / "JAP • SUB ITA")
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(5.dp)
                    .background(MangaInkBlack)
                    .border(BorderStroke(1.dp, MangaWhite))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = trailer.variant.badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MangaWhite
                )
            }

            // Center Manga Play Button Stamp
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(MangaInkBlack.copy(alpha = 0.9f))
                    .border(BorderStroke(2.dp, MangaWhite), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.trailer_play_cd, trailer.variant.headingIt),
                    tint = MangaWhite,
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        // Monochrome Manga Caption Footer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Text(
                text = trailer.variant.headingIt,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = trailer.videoTitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = trailer.note.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun openTrailerUrl(context: Context, url: String) {
    try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(
            context,
            "Impossibile aprire il trailer su questo dispositivo.",
            Toast.LENGTH_SHORT
        ).show()
    }
}
