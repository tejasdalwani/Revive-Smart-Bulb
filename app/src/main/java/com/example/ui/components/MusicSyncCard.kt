package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.audio.AudioSyncSource
import com.example.audio.MusicSyncState
import com.example.ui.theme.MonoFontFamily
import com.example.ui.theme.StatusCoral
import com.example.ui.util.ColorUtils
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun MusicSyncCard(
    musicSyncState: MusicSyncState,
    onRequestStart: () -> Unit,
    onStop: () -> Unit,
    onSensitivityChanged: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val beatColor = ColorUtils.hexToColor(musicSyncState.lastBeatHex)
    val animatedAccent by animateColorAsState(
        targetValue = if (musicSyncState.isActive) beatColor else MaterialTheme.colorScheme.secondary,
        animationSpec = spring(stiffness = 320f),
        label = "musicSyncAccent"
    )
    val animatedLevel by animateFloatAsState(
        targetValue = if (musicSyncState.isActive) musicSyncState.currentLevel else 0f,
        animationSpec = spring(stiffness = 480f),
        label = "musicSyncLevel"
    )

    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = if (musicSyncState.isActive) 1.5.dp else 1.dp,
            color = if (musicSyncState.isActive) animatedAccent.copy(alpha = 0.7f)
            else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (musicSyncState.isActive) {
                        Brush.horizontalGradient(
                            colors = listOf(
                                animatedAccent.copy(alpha = 0.16f),
                                Color.Transparent
                            )
                        )
                    } else {
                        Brush.horizontalGradient(listOf(Color.Transparent, Color.Transparent))
                    }
                )
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(animatedAccent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.GraphicEq,
                            contentDescription = null,
                            tint = animatedAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.music_sync_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (musicSyncState.isActive) {
                                val srcLabel = when (musicSyncState.source) {
                                    AudioSyncSource.PHONE_AUDIO -> "Phone Audio"
                                    AudioSyncSource.MICROPHONE -> "Microphone"
                                    null -> "Active"
                                }
                                "$srcLabel • #${musicSyncState.lastBeatHex} • ${musicSyncState.lastBeatDimmer}%"
                            } else {
                                stringResource(R.string.music_sync_subtitle)
                            },
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = if (musicSyncState.isActive) MonoFontFamily else null
                            ),
                            color = if (musicSyncState.isActive) animatedAccent
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!musicSyncState.isActive) {
                    FilledTonalButton(
                        onClick = onRequestStart,
                        modifier = Modifier.testTag("music_sync_start_button")
                    ) {
                        Text(stringResource(R.string.music_sync_start))
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = animatedAccent.copy(alpha = 0.2f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (musicSyncState.source == AudioSyncSource.PHONE_AUDIO) {
                                    Icons.Filled.Headphones
                                } else {
                                    Icons.Filled.Mic
                                },
                                contentDescription = null,
                                tint = animatedAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "LIVE",
                                style = MaterialTheme.typography.labelSmall,
                                color = animatedAccent
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = musicSyncState.isActive) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Live RMS Beat Equalizer Bar
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                    ) {
                        val barCount = 16
                        val gap = 6.dp.toPx()
                        val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(3f)
                        val pulsePhase = (musicSyncState.beatCount % 12L).toFloat()

                        for (i in 0 until barCount) {
                            val centerWeight = 1f - (kotlin.math.abs(i - (barCount - 1) / 2f) / (barCount / 2f)) * 0.45f
                            val wave = 0.65f + 0.35f * sin((i * 0.7f + pulsePhase).toDouble()).toFloat()
                            val barHeightFrac = (0.14f + animatedLevel * centerWeight * wave).coerceIn(0.12f, 1f)
                            val barHeight = size.height * barHeightFrac
                            val x = i * (barWidth + gap)
                            val y = (size.height - barHeight) / 2f

                            drawRoundRect(
                                color = animatedAccent.copy(alpha = 0.35f + 0.65f * barHeightFrac),
                                topLeft = Offset(x, y),
                                size = Size(barWidth, barHeight),
                                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                            )
                        }
                    }

                    // Sensitivity Slider
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.music_sync_sensitivity),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "${(musicSyncState.sensitivity * 100f).roundToInt()}%",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                                color = animatedAccent
                            )
                        }
                        Slider(
                            value = musicSyncState.sensitivity,
                            onValueChange = onSensitivityChanged,
                            valueRange = 0f..1f,
                            colors = SliderDefaults.colors(
                                thumbColor = animatedAccent,
                                activeTrackColor = animatedAccent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("music_sync_sensitivity_slider")
                        )
                    }

                    // Stop Music Sync Button
                    Button(
                        onClick = onStop,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StatusCoral.copy(alpha = 0.18f),
                            contentColor = StatusCoral
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("music_sync_stop_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.music_sync_stop))
                    }
                }
            }
        }
    }
}
