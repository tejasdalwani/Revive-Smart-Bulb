package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.MonoFontFamily
import com.example.ui.util.ColorUtils
import kotlin.math.roundToInt

/**
 * Interactive Warm-to-Cool CCT slider mapped strictly from CT 500 (Warmest, left) to CT 153 (Coolest, right).
 */
@Composable
fun CtGradientSlider(
    ctValue: Int,
    onCtChanged: (Int) -> Unit,
    onCtChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnChanged by rememberUpdatedState(onCtChanged)
    val currentOnFinished by rememberUpdatedState(onCtChangeFinished)

    val fraction = ColorUtils.ctToSliderFraction(ctValue)
    val activeColor = ColorUtils.ctToColor(ctValue)
    val kelvin = ColorUtils.ctToKelvin(ctValue)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "${stringResource(R.string.warm_label)} (500)",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFFFB266)
            )
            Text(
                text = "CT $ctValue • ${kelvin}K",
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${stringResource(R.string.cool_label)} (153)",
                style = MaterialTheme.typography.labelMedium,
                color = Color(0xFFB5E3FF)
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("ct_slider")
                .semantics {
                    contentDescription = "White color temperature slider, CT $ctValue, ${kelvin} Kelvin"
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val usableWidth = size.width.toFloat().coerceAtLeast(1f)
                            val newFraction = (offset.x / usableWidth).coerceIn(0f, 1f)
                            currentOnChanged(ColorUtils.sliderFractionToCt(newFraction))
                            currentOnFinished()
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val usableWidth = size.width.toFloat().coerceAtLeast(1f)
                                val newFraction = (offset.x / usableWidth).coerceIn(0f, 1f)
                                currentOnChanged(ColorUtils.sliderFractionToCt(newFraction))
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val usableWidth = size.width.toFloat().coerceAtLeast(1f)
                                val newFraction = (change.position.x / usableWidth).coerceIn(0f, 1f)
                                currentOnChanged(ColorUtils.sliderFractionToCt(newFraction))
                            },
                            onDragEnd = { currentOnFinished() },
                            onDragCancel = { currentOnFinished() }
                        )
                    }
            ) {
                val trackHeight = 14.dp.toPx()
                val thumbRadius = 13.dp.toPx()
                val trackTop = (size.height - trackHeight) / 2f
                val trackBrush = Brush.horizontalGradient(
                    colors = listOf(
                        Color(0xFFFF9333),
                        Color(0xFFFFC77D),
                        Color(0xFFFFF0DB),
                        Color(0xFFD1ECFF)
                    )
                )

                drawRoundRect(
                    brush = trackBrush,
                    topLeft = Offset(thumbRadius, trackTop),
                    size = Size((size.width - thumbRadius * 2f).coerceAtLeast(1f), trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
                )

                drawRoundRect(
                    color = Color.White.copy(alpha = 0.16f),
                    topLeft = Offset(thumbRadius, trackTop),
                    size = Size((size.width - thumbRadius * 2f).coerceAtLeast(1f), trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f),
                    style = Stroke(width = 1.dp.toPx())
                )

                val thumbX = thumbRadius + fraction * (size.width - thumbRadius * 2f).coerceAtLeast(0f)
                val thumbCenter = Offset(thumbX, size.height / 2f)

                drawCircle(
                    color = Color.Black.copy(alpha = 0.45f),
                    radius = thumbRadius + 2.dp.toPx(),
                    center = thumbCenter + Offset(0f, 2.dp.toPx())
                )
                drawCircle(
                    color = Color.White,
                    radius = thumbRadius,
                    center = thumbCenter
                )
                drawCircle(
                    color = activeColor,
                    radius = thumbRadius - 3.5.dp.toPx(),
                    center = thumbCenter
                )
            }
        }
    }
}

/**
 * Custom tactile 0-100% Brightness slider glowing in the active bulb color.
 */
@Composable
fun LuminousBrightnessSlider(
    dimmer: Int,
    glowColor: Color,
    isPoweredOn: Boolean,
    onDimmerChanged: (Int) -> Unit,
    onDimmerChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnChanged by rememberUpdatedState(onDimmerChanged)
    val currentOnFinished by rememberUpdatedState(onDimmerChangeFinished)
    val fraction = (dimmer.coerceIn(0, 100) / 100f)
    val effectiveGlow = if (isPoweredOn) glowColor else Color(0xFF56627D)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .testTag("brightness_slider")
            .semantics { contentDescription = "Master brightness slider, $dimmer percent" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val usableWidth = size.width.toFloat().coerceAtLeast(1f)
                        val pct = ((offset.x / usableWidth).coerceIn(0f, 1f) * 100f).roundToInt()
                        currentOnChanged(pct)
                        currentOnFinished()
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val usableWidth = size.width.toFloat().coerceAtLeast(1f)
                            val pct = ((offset.x / usableWidth).coerceIn(0f, 1f) * 100f).roundToInt()
                            currentOnChanged(pct)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            val usableWidth = size.width.toFloat().coerceAtLeast(1f)
                            val pct = ((change.position.x / usableWidth).coerceIn(0f, 1f) * 100f).roundToInt()
                            currentOnChanged(pct)
                        },
                        onDragEnd = { currentOnFinished() },
                        onDragCancel = { currentOnFinished() }
                    )
                }
        ) {
            val trackHeight = 14.dp.toPx()
            val thumbRadius = 13.dp.toPx()
            val trackTop = (size.height - trackHeight) / 2f
            val trackWidth = (size.width - thumbRadius * 2f).coerceAtLeast(1f)

            // Inactive obsidian track
            drawRoundRect(
                color = Color(0xFF22293D),
                topLeft = Offset(thumbRadius, trackTop),
                size = Size(trackWidth, trackHeight),
                cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
            )

            // Active luminous fill
            val activeWidth = (trackWidth * fraction).coerceAtLeast(0f)
            if (activeWidth > 0f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(effectiveGlow.copy(alpha = 0.55f), effectiveGlow),
                        startX = thumbRadius,
                        endX = thumbRadius + activeWidth
                    ),
                    topLeft = Offset(thumbRadius, trackTop),
                    size = Size(activeWidth, trackHeight),
                    cornerRadius = CornerRadius(trackHeight / 2f, trackHeight / 2f)
                )
            }

            val thumbX = thumbRadius + activeWidth
            val thumbCenter = Offset(thumbX, size.height / 2f)

            // Glow ring around thumb
            if (isPoweredOn) {
                drawCircle(
                    color = effectiveGlow.copy(alpha = 0.28f),
                    radius = thumbRadius + 6.dp.toPx(),
                    center = thumbCenter
                )
            }
            drawCircle(
                color = Color.White,
                radius = thumbRadius,
                center = thumbCenter
            )
            drawCircle(
                color = effectiveGlow,
                radius = thumbRadius - 4.dp.toPx(),
                center = thumbCenter
            )
        }
    }
}
