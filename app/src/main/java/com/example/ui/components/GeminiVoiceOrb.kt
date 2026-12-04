package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.voice.AudioRecordingState
import com.example.voice.ManualAudioRecorder
import kotlin.math.cos
import kotlin.math.sin

/**
 * Minimal sculptural centerpiece circle for the Gemini Voice Assistant on the single-screen Home.
 *
 * - Idle: Tap once to start operator-controlled recording (never cuts off on silence).
 * - Recording: Live audio-reactive concentric ink rings + elapsed timer; tap the circle again
 *   to manually STOP and send the complete audio to Gemini, or tap Cancel (X) to discard.
 * - Processing: Smooth orbital progress arc while Gemini listens & answers.
 */
@Composable
fun GeminiVoiceOrb(
    recordingState: AudioRecordingState,
    isProcessing: Boolean,
    lastReplyPreview: String?,
    errorMessage: String?,
    onOrbClick: () -> Unit,
    onCancelRecording: () -> Unit,
    onOpenChatClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isRecording = recordingState is AudioRecordingState.Recording
    val elapsedSeconds = (recordingState as? AudioRecordingState.Recording)?.elapsedSeconds ?: 0
    val rawRms = (recordingState as? AudioRecordingState.Recording)?.rmsLevel ?: 0.08f
    val animatedRms by animateFloatAsState(
        targetValue = if (isRecording) rawRms else 0.08f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 360f),
        label = "orbRms"
    )

    val infinite = rememberInfiniteTransition(label = "geminiOrbAmbient")
    val idleBreath by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "idleBreath"
    )
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isProcessing) 1400 else 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "orbitAngle"
    )

    val ink = MaterialTheme.colorScheme.outline
    val primary = MaterialTheme.colorScheme.primary
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val surface = MaterialTheme.colorScheme.surface
    val onSurface = MaterialTheme.colorScheme.onSurface
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        // Sculptural Central Circle with Concentric Breathing / Audio-Reactive Rings
        Box(
            modifier = Modifier.size(164.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val coreRadius = 57.dp.toPx()

                when {
                    isRecording -> {
                        // Two live audio-reactive ink pulse waves
                        val pulse1 = coreRadius + 8.dp.toPx() + animatedRms * 16.dp.toPx()
                        val pulse2 = coreRadius + 15.dp.toPx() + animatedRms * 22.dp.toPx()
                        drawCircle(
                            color = ink.copy(alpha = 0.22f + animatedRms * 0.35f),
                            radius = pulse1,
                            center = center,
                            style = Stroke(width = 2.dp.toPx())
                        )
                        drawCircle(
                            color = ink.copy(alpha = 0.10f + animatedRms * 0.20f),
                            radius = pulse2,
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                    }

                    isProcessing -> {
                        // Crisp rotating Gemini orbital arc
                        val arcRadius = coreRadius + 11.dp.toPx()
                        drawCircle(
                            color = ink.copy(alpha = 0.14f),
                            radius = arcRadius,
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx())
                        )
                        drawArc(
                            color = ink,
                            startAngle = orbitAngle,
                            sweepAngle = 115f,
                            useCenter = false,
                            topLeft = Offset(center.x - arcRadius, center.y - arcRadius),
                            size = Size(arcRadius * 2f, arcRadius * 2f),
                            style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }

                    else -> {
                        // Minimal Zen breathing outer ring + orbiting 4-point Gemini star
                        val outerRadius = coreRadius + 9.dp.toPx() + idleBreath * 4.dp.toPx()
                        drawCircle(
                            color = ink.copy(alpha = 0.16f + idleBreath * 0.12f),
                            radius = outerRadius,
                            center = center,
                            style = Stroke(width = 1.25.dp.toPx())
                        )
                        val rad = Math.toRadians(orbitAngle.toDouble())
                        val starCenter = Offset(
                            x = center.x + (outerRadius * cos(rad)).toFloat(),
                            y = center.y + (outerRadius * sin(rad)).toFloat()
                        )
                        val starSize = 4.5.dp.toPx()
                        val starPath = Path().apply {
                            moveTo(starCenter.x, starCenter.y - starSize)
                            quadraticTo(starCenter.x, starCenter.y, starCenter.x + starSize, starCenter.y)
                            quadraticTo(starCenter.x, starCenter.y, starCenter.x, starCenter.y + starSize)
                            quadraticTo(starCenter.x, starCenter.y, starCenter.x - starSize, starCenter.y)
                            quadraticTo(starCenter.x, starCenter.y, starCenter.x, starCenter.y - starSize)
                            close()
                        }
                        drawPath(path = starPath, color = ink)
                    }
                }
            }

            // Core Interactive Circle (114.dp diameter)
            Box(
                modifier = Modifier
                    .size(114.dp)
                    .clip(CircleShape)
                    .background(if (isRecording) surface else primary)
                    .border(
                        BorderStroke(if (isRecording) 3.dp else 2.5.dp, ink),
                        CircleShape
                    )
                    .clickable(enabled = !isProcessing) { onOrbClick() }
                    .testTag("voice_mic_button"),
                contentAlignment = Alignment.Center
            ) {
                when {
                    isRecording -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Stop,
                                contentDescription = stringResource(R.string.voice_stop_and_send),
                                tint = onSurface,
                                modifier = Modifier.size(34.dp)
                            )
                            Text(
                                text = ManualAudioRecorder.formatTimer(elapsedSeconds),
                                style = MaterialTheme.typography.labelMedium,
                                color = onSurface
                            )
                        }
                    }

                    isProcessing -> {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = stringResource(R.string.voice_processing),
                            tint = onPrimary,
                            modifier = Modifier.size(32.dp)
                        )
                    }

                    else -> {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    tint = onPrimary.copy(alpha = 0.85f),
                                    modifier = Modifier.size(15.dp)
                                )
                                Icon(
                                    imageVector = Icons.Filled.Mic,
                                    contentDescription = stringResource(R.string.voice_mic_cd),
                                    tint = onPrimary,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                            Text(
                                text = "GEMINI",
                                style = MaterialTheme.typography.labelSmall,
                                color = onPrimary
                            )
                        }
                    }
                }
            }

            // Clean cancel pill right beside the circle ONLY while recording
            if (isRecording) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(surface)
                        .border(BorderStroke(1.5.dp, ink), CircleShape)
                        .clickable { onCancelRecording() }
                        .testTag("home_cancel_recording_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.voice_cancel_recording),
                        tint = onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // Concise single-line guidance or status directly beneath the orb
        val statusText = when {
            isRecording -> stringResource(R.string.gemini_orb_stop_hint)
            isProcessing -> stringResource(R.string.gemini_orb_thinking)
            !errorMessage.isNullOrBlank() -> errorMessage
            else -> stringResource(R.string.gemini_orb_idle_hint)
        }
        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = if (isRecording) onSurface else muted,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .padding(horizontal = 16.dp)
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Discreet minimal pill: opens full Gemini chat or shows latest response preview
        if (!isRecording) {
            Row(
                modifier = Modifier
                    .widthIn(max = 310.dp)
                    .height(36.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(surface)
                    .border(BorderStroke(1.dp, ink.copy(alpha = 0.45f)), RoundedCornerShape(18.dp))
                    .clickable { onOpenChatClick() }
                    .padding(horizontal = 14.dp)
                    .testTag("open_gemini_chat_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.ChatBubbleOutline,
                    contentDescription = null,
                    tint = onSurface,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = lastReplyPreview?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.gemini_chat_pill_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
