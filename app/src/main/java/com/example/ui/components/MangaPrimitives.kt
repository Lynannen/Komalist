package com.example.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.R
import com.example.data.model.MediaType
import com.example.ui.theme.MangaInkBlack
import com.example.ui.theme.MangaScreenToneDark
import com.example.ui.theme.MangaWhite
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Draws a crisp Japanese manga panel with a thick sumi-ink border and a hard offset ink shadow.
 */
@Composable
fun MangaPanel(
    modifier: Modifier = Modifier,
    backgroundColor: Color = MaterialTheme.colorScheme.surface,
    borderWidth: Dp = 2.dp,
    shadowOffset: Dp = 4.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val inkColor = MaterialTheme.colorScheme.outline
    Box(
        modifier = modifier
            .drawBehind {
                val offsetPx = shadowOffset.toPx()
                drawRect(
                    color = inkColor,
                    topLeft = Offset(offsetPx, offsetPx),
                    size = Size(size.width, size.height)
                )
            }
            .background(backgroundColor)
            .border(BorderStroke(borderWidth, inkColor)),
        content = content
    )
}

/**
 * Draws authentic Japanese manga Ben-Day halftone screentone dots using a cached repeating
 * ImageShader tile so the entire screen renders in a single GPU drawRect call without stalling UI frames.
 */
@Composable
fun HalftoneBackdrop(
    modifier: Modifier = Modifier,
    dotColor: Color = MangaScreenToneDark,
    spacingDp: Dp = 9.dp,
    dotRadiusDp: Dp = 1.15.dp
) {
    val density = LocalDensity.current
    val halftoneBrush = remember(dotColor, spacingDp, dotRadiusDp, density) {
        val spacingPx = with(density) { spacingDp.toPx() }.roundToInt().coerceAtLeast(8)
        val radiusPx = with(density) { dotRadiusDp.toPx() }.coerceAtLeast(1f)
        val tileWidth = spacingPx
        val tileHeight = spacingPx * 2
        val tileBitmap = ImageBitmap(tileWidth, tileHeight)
        val tileCanvas = ComposeCanvas(tileBitmap)
        val paint = Paint().apply {
            color = dotColor
            isAntiAlias = true
        }
        // Row 0 dot
        tileCanvas.drawCircle(
            center = Offset(spacingPx * 0.25f, spacingPx * 0.5f),
            radius = radiusPx,
            paint = paint
        )
        // Row 1 staggered dot
        tileCanvas.drawCircle(
            center = Offset(spacingPx * 0.75f, spacingPx * 1.5f),
            radius = radiusPx,
            paint = paint
        )
        ShaderBrush(
            ImageShader(
                image = tileBitmap,
                tileModeX = TileMode.Repeated,
                tileModeY = TileMode.Repeated
            )
        )
    }

    Canvas(modifier = modifier) {
        drawRect(brush = halftoneBrush)
    }
}

/**
 * Draws radiating manga focus speedlines (集中線 / Shūchūsen) for voice listening & dramatic moments.
 */
@Composable
fun MangaSpeedlinesOverlay(
    modifier: Modifier = Modifier,
    intensity: Float = 0.5f,
    lineColor: Color = MangaInkBlack
) {
    Canvas(modifier = modifier) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxRadius = maxOf(size.width, size.height) * 0.85f
        val innerRadius = minOf(size.width, size.height) * (0.34f - intensity * 0.08f)
        val rayCount = 44
        for (i in 0 until rayCount) {
            val angle = (i * (360.0 / rayCount)) * (Math.PI / 180.0)
            val wobble = if (i % 3 == 0) 0.92f else 1.0f
            val startR = innerRadius * wobble
            val start = Offset(
                x = cx + (cos(angle) * startR).toFloat(),
                y = cy + (sin(angle) * startR).toFloat()
            )
            val end = Offset(
                x = cx + (cos(angle) * maxRadius).toFloat(),
                y = cy + (sin(angle) * maxRadius).toFloat()
            )
            drawLine(
                color = lineColor.copy(alpha = 0.14f + intensity * 0.18f),
                start = start,
                end = end,
                strokeWidth = if (i % 4 == 0) 3f else 1.5f
            )
        }
    }
}

/**
 * Full-color authentic scene/poster preview from the real anime, movie, or TV series,
 * framed strictly in thick black manga ink borders.
 * Never displays unrelated fake artwork; renders a crisp monochrome manga title slate while loading.
 */
@Composable
fun ColorPosterFrame(
    title: String,
    posterUrl: String?,
    mediaType: MediaType,
    modifier: Modifier = Modifier,
    badgeText: String? = null
) {
    val context = LocalContext.current
    val contentDesc = stringResource(R.string.cd_poster, title)
    val cleanUrl = posterUrl?.trim()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    var imageLoaded by androidx.compose.runtime.remember(cleanUrl) { androidx.compose.runtime.mutableStateOf(false) }

    val imageRequest = remember(context, cleanUrl) {
        if (cleanUrl != null) {
            ImageRequest.Builder(context)
                .data(cleanUrl)
                .addHeader("User-Agent", "KomaListAndroid/1.0 (https://komalist.app)")
                .crossfade(true)
                .build()
        } else null
    }

    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(BorderStroke(2.dp, MangaInkBlack))
    ) {
        if (!imageLoaded) {
            HalftoneBackdrop(
                modifier = Modifier.fillMaxSize(),
                spacingDp = 8.dp,
                dotRadiusDp = 1.dp
            )
            androidx.compose.foundation.layout.Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = mediaType.shortBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = title.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                )
            }
        }

        if (imageRequest != null) {
            AsyncImage(
                model = imageRequest,
                contentDescription = contentDesc,
                contentScale = ContentScale.Crop,
                onSuccess = { imageLoaded = true },
                onError = { imageLoaded = false },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (!badgeText.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .background(MangaInkBlack)
                    .border(BorderStroke(1.dp, MangaWhite))
                    .padding(horizontal = 5.dp, vertical = 2.dp)
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MangaWhite
                )
            }
        }
    }
}

/**
 * Inverted black-on-white or white-on-black manga editorial stamp badge.
 */
@Composable
fun MangaStampBadge(
    text: String,
    inverted: Boolean = true,
    modifier: Modifier = Modifier
) {
    val bg = if (inverted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (inverted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = modifier
            .background(bg)
            .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline))
            .padding(horizontal = 7.dp, vertical = 3.dp)
    ) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = fg
        )
    }
}

/**
 * Manga speech bubble container with sharp tail pointer for AI responses and voice status.
 */
@Composable
fun MangaSpeechBubble(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val ink = MaterialTheme.colorScheme.outline
    val surface = MaterialTheme.colorScheme.surface
    Surface(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .drawBehind {
                val tailPath = Path().apply {
                    moveTo(28f, size.height)
                    lineTo(16f, size.height + 14f)
                    lineTo(44f, size.height)
                    close()
                }
                drawPath(tailPath, color = surface)
                drawPath(tailPath, color = ink, style = Stroke(width = 4f))
            },
        color = surface,
        border = BorderStroke(2.dp, ink),
        shape = RoundedCornerShape(4.dp)
    ) {
        Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            content()
        }
    }
}
