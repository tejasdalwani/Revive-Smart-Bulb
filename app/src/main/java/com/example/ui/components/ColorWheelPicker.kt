package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.ui.util.ColorUtils
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

@Composable
fun ColorWheelPicker(
    selectedHex: String,
    onColorChanged: (String) -> Unit,
    onColorChangeFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val currentOnColorChanged by rememberUpdatedState(onColorChanged)
    val currentOnFinished by rememberUpdatedState(onColorChangeFinished)

    val (selectedHue, selectedSat) = ColorUtils.hexToHueSaturation(selectedHex)
    val selectedColor = ColorUtils.hexToColor(selectedHex)

    Box(
        modifier = modifier
            .sizeIn(minWidth = 200.dp, maxWidth = 264.dp, minHeight = 200.dp, maxHeight = 264.dp)
            .aspectRatio(1f)
            .testTag("rgb_color_wheel")
            .semantics { contentDescription = "Interactive RGB color wheel, current hex #$selectedHex" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val hex = offsetToHex(offset, size.width.toFloat(), size.height.toFloat())
                        currentOnColorChanged(hex)
                        currentOnFinished()
                    }
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val hex = offsetToHex(offset, size.width.toFloat(), size.height.toFloat())
                            currentOnColorChanged(hex)
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val hex = offsetToHex(change.position, size.width.toFloat(), size.height.toFloat())
                            currentOnColorChanged(hex)
                        },
                        onDragEnd = { currentOnFinished() },
                        onDragCancel = { currentOnFinished() }
                    )
                }
        ) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val outerPadding = 14.dp.toPx()
            val radius = (min(size.width, size.height) / 2f - outerPadding).coerceAtLeast(1f)

            // Subtle ambient rim halo matching selected color
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(selectedColor.copy(alpha = 0.28f), Color.Transparent),
                    center = center,
                    radius = radius + outerPadding
                ),
                radius = radius + outerPadding,
                center = center
            )

            // Hue spectrum sweep
            val hueSweep = Brush.sweepGradient(
                colors = listOf(
                    Color(0xFFFF0000),
                    Color(0xFFFFFF00),
                    Color(0xFF00FF00),
                    Color(0xFF00FFFF),
                    Color(0xFF0000FF),
                    Color(0xFFFF00FF),
                    Color(0xFFFF0000)
                ),
                center = center
            )
            drawCircle(
                brush = hueSweep,
                radius = radius,
                center = center
            )

            // Radial white saturation blend from center outward
            val saturationGradient = Brush.radialGradient(
                colors = listOf(Color.White, Color.White.copy(alpha = 0.35f), Color.Transparent),
                center = center,
                radius = radius
            )
            drawCircle(
                brush = saturationGradient,
                radius = radius,
                center = center
            )

            // Crisp dark outer ring border
            drawCircle(
                color = Color(0xFF2B344D),
                radius = radius,
                center = center,
                style = Stroke(width = 2.dp.toPx())
            )

            // Selection puck position
            val angleRad = selectedHue * (PI / 180.0)
            val puckDist = selectedSat.coerceIn(0f, 1f) * radius
            val puckCenter = Offset(
                x = center.x + (cos(angleRad) * puckDist).toFloat(),
                y = center.y + (sin(angleRad) * puckDist).toFloat()
            )

            // Drop shadow behind puck
            drawCircle(
                color = Color.Black.copy(alpha = 0.45f),
                radius = 16.dp.toPx(),
                center = puckCenter + Offset(0f, 2.dp.toPx())
            )
            // Outer white ring
            drawCircle(
                color = Color.White,
                radius = 14.dp.toPx(),
                center = puckCenter
            )
            // Inner live color fill
            drawCircle(
                color = selectedColor,
                radius = 10.5.dp.toPx(),
                center = puckCenter
            )
        }
    }
}

private fun offsetToHex(offset: Offset, width: Float, height: Float): String {
    val cx = width / 2f
    val cy = height / 2f
    val radius = (min(width, height) / 2f * 0.88f).coerceAtLeast(1f)
    val dx = offset.x - cx
    val dy = offset.y - cy
    val distance = hypot(dx, dy)
    val saturation = (distance / radius).coerceIn(0f, 1f)
    val angleDeg = (atan2(dy, dx) * (180.0 / PI)).toFloat()
    val hue = (angleDeg + 360f) % 360f
    return ColorUtils.hsvToHex(hue = hue, saturation = saturation, value = 1f)
}
