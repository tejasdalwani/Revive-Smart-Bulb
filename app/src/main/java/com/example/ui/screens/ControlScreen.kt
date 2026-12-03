package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Celebration
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocalMovies
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ambilight.AmbilightState
import com.example.audio.MusicSyncState
import com.example.dance.DancePartyState
import com.example.dance.DancePartyVibe
import com.example.data.model.BulbState
import com.example.data.model.LightMode
import com.example.data.model.LightingScene
import com.example.data.model.TasmotaPresets
import com.example.data.network.SolarTimerConflictWarning
import com.example.ui.components.AmbilightCard
import com.example.ui.components.CircadianCard
import com.example.ui.components.ColorWheelPicker
import com.example.ui.components.CtGradientSlider
import com.example.ui.components.LuminousBrightnessSlider
import com.example.ui.components.MusicSyncCard
import com.example.ui.theme.MonoFontFamily
import com.example.ui.util.ColorUtils
import kotlin.math.roundToInt

@Composable
fun ControlScreen(
    bulbState: BulbState,
    activeSceneId: String?,
    dancePartyState: DancePartyState,
    musicSyncState: MusicSyncState,
    ambilightState: AmbilightState,
    circadianEnabled: Boolean,
    sunTimersEnabled: Boolean,
    isUpdatingSunTimers: Boolean,
    pendingSolarTimerWarning: SolarTimerConflictWarning?,
    locationName: String,
    isResolvingLocation: Boolean,
    locationStatusMessage: String?,
    onTogglePower: () -> Unit,
    onSelectMode: (LightMode) -> Unit,
    onBrightnessChanged: (Int) -> Unit,
    onBrightnessFinished: () -> Unit,
    onColorHexSelected: (String, Boolean) -> Unit,
    onColorDragFinished: () -> Unit,
    onCtChanged: (Int, Boolean) -> Unit,
    onCtFinished: () -> Unit,
    onFadeToggled: (Boolean) -> Unit,
    onTransitionSpeedChanged: (Int) -> Unit,
    onTransitionSpeedFinished: () -> Unit,
    onApplyScene: (LightingScene) -> Unit,
    onSelectDanceVibe: (DancePartyVibe) -> Unit,
    onStopDanceParty: () -> Unit,
    onRequestStartMusicSync: () -> Unit,
    onStopMusicSync: () -> Unit,
    onMusicSyncSensitivityChanged: (Float) -> Unit,
    onRequestStartAmbilight: () -> Unit,
    onStopAmbilight: () -> Unit,
    onToggleCircadian: (Boolean) -> Unit,
    onToggleSunTimers: (Boolean) -> Unit,
    onConfirmSolarTimers: () -> Unit,
    onDismissSolarTimerWarning: () -> Unit,
    onRequestCurrentLocation: () -> Unit,
    onSearchCity: (String, () -> Unit) -> Unit,
    onClearLocationStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val targetGlowColor = when (bulbState.mode) {
        LightMode.RGB -> ColorUtils.hexToColor(bulbState.rgbHex)
        LightMode.WHITE -> ColorUtils.ctToColor(bulbState.ct)
    }
    val animatedGlowColor by animateColorAsState(
        targetValue = if (bulbState.isPoweredOn) targetGlowColor else Color(0xFF2B334B),
        animationSpec = spring(stiffness = 300f),
        label = "bulbGlowColor"
    )
    val glowIntensity by animateFloatAsState(
        targetValue = if (bulbState.isPoweredOn) (0.20f + 0.40f * (bulbState.dimmer / 100f)) else 0.06f,
        animationSpec = spring(stiffness = 300f),
        label = "bulbGlowIntensity"
    )

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Hero Power Stage with Dynamic Ambient Glow
            item(key = "hero_power") {
                HeroPowerCard(
                    bulbState = bulbState,
                    glowColor = animatedGlowColor,
                    glowIntensity = glowIntensity,
                    onTogglePower = onTogglePower
                )
            }

            // 2. Master Brightness Control
            item(key = "master_brightness") {
                MasterBrightnessCard(
                    dimmer = bulbState.dimmer,
                    isPoweredOn = bulbState.isPoweredOn,
                    glowColor = targetGlowColor,
                    onBrightnessChanged = onBrightnessChanged,
                    onBrightnessFinished = onBrightnessFinished
                )
            }

            // 3. Mode Switcher (RGB Color / White CCT)
            item(key = "mode_controls") {
                ModeControlCard(
                    bulbState = bulbState,
                    onSelectMode = onSelectMode,
                    onColorHexSelected = onColorHexSelected,
                    onColorDragFinished = onColorDragFinished,
                    onCtChanged = onCtChanged,
                    onCtFinished = onCtFinished
                )
            }

            // 4. Music Sync (Bass-Only Beat Dance)
            item(key = "music_sync") {
                MusicSyncCard(
                    musicSyncState = musicSyncState,
                    onRequestStart = onRequestStartMusicSync,
                    onStop = onStopMusicSync,
                    onSensitivityChanged = onMusicSyncSensitivityChanged
                )
            }

            // 5. Screen Ambilight (Movie & Gaming Sync)
            item(key = "screen_ambilight") {
                AmbilightCard(
                    ambilightState = ambilightState,
                    onRequestStart = onRequestStartAmbilight,
                    onStop = onStopAmbilight
                )
            }

            // 6. Custom Scenes (Backlog Commands + App-Driven Dance Party Vibes)
            item(key = "scenes_section") {
                ScenesSection(
                    scenes = TasmotaPresets.scenes,
                    activeSceneId = activeSceneId,
                    dancePartyState = dancePartyState,
                    onApplyScene = onApplyScene,
                    onSelectDanceVibe = onSelectDanceVibe,
                    onStopDanceParty = onStopDanceParty
                )
            }

            // 7. Circadian Rhythm & Sunset ON / Sunrise OFF Hardware Timers
            item(key = "circadian_rhythm") {
                CircadianCard(
                    circadianEnabled = circadianEnabled,
                    sunTimersEnabled = sunTimersEnabled,
                    isUpdatingSunTimers = isUpdatingSunTimers,
                    pendingSolarTimerWarning = pendingSolarTimerWarning,
                    locationName = locationName,
                    isResolvingLocation = isResolvingLocation,
                    locationStatusMessage = locationStatusMessage,
                    onToggleCircadian = onToggleCircadian,
                    onToggleSunTimers = onToggleSunTimers,
                    onConfirmSolarTimers = onConfirmSolarTimers,
                    onDismissSolarTimerWarning = onDismissSolarTimerWarning,
                    onRequestCurrentLocation = onRequestCurrentLocation,
                    onSearchCity = onSearchCity,
                    onClearLocationStatus = onClearLocationStatus
                )
            }

            // 8. Smooth Transitions (Backlog Fade 1; Speed 1..40)
            item(key = "smooth_transitions") {
                SmoothTransitionsCard(
                    fadeEnabled = bulbState.fadeEnabled,
                    speed = bulbState.speed,
                    onFadeToggled = onFadeToggled,
                    onSpeedChanged = onTransitionSpeedChanged,
                    onSpeedFinished = onTransitionSpeedFinished
                )
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun HeroPowerCard(
    bulbState: BulbState,
    glowColor: Color,
    glowIntensity: Float,
    onTogglePower: () -> Unit
) {
    val isPoweredOn = bulbState.isPoweredOn
    val powerToggleCd = stringResource(R.string.power_toggle_cd)
    val powerStateLabel = if (isPoweredOn) {
        stringResource(R.string.power_on_label)
    } else {
        stringResource(R.string.power_off_label)
    }

    Card(
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(
            width = 1.dp,
            color = if (isPoweredOn) glowColor.copy(alpha = 0.42f) else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                glowColor.copy(alpha = glowIntensity),
                                glowColor.copy(alpha = glowIntensity * 0.25f),
                                Color.Transparent
                            ),
                            center = Offset(size.width / 2f, size.height * 0.42f),
                            radius = size.width * 0.65f
                        ),
                        center = Offset(size.width / 2f, size.height * 0.42f),
                        radius = size.width * 0.65f
                    )
                }
                .padding(horizontal = 20.dp, vertical = 22.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Large tactile Power ON/OFF toggle button
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(124.dp)
                        .clip(CircleShape)
                        .background(
                            if (isPoweredOn) glowColor.copy(alpha = 0.16f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                        .border(
                            width = 2.dp,
                            color = if (isPoweredOn) glowColor.copy(alpha = 0.72f)
                            else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                        .clickable(
                            role = Role.Switch,
                            onClick = onTogglePower
                        )
                        .testTag("power_toggle_button")
                        .semantics {
                            contentDescription = "$powerToggleCd, currently ${if (isPoweredOn) "On" else "Off"}"
                        }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(92.dp)
                            .clip(CircleShape)
                            .background(
                                if (isPoweredOn) glowColor
                                else MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PowerSettingsNew,
                            contentDescription = null,
                            tint = if (isPoweredOn) Color(0xFF0A0C12) else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = powerStateLabel,
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (bulbState.mode == LightMode.RGB) {
                            "RGB • #${bulbState.rgbHex}"
                        } else {
                            "White CCT • ${ColorUtils.ctToKelvin(bulbState.ct)}K (CT ${bulbState.ct})"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                // Telemetry chips row
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryPill(
                        label = "${bulbState.dimmer}%",
                        icon = Icons.Filled.Brightness6,
                        tint = if (isPoweredOn) glowColor else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TelemetryPill(
                        label = if (bulbState.mode == LightMode.RGB) "RGB" else "CCT",
                        icon = if (bulbState.mode == LightMode.RGB) Icons.Filled.ColorLens else Icons.Filled.WbSunny,
                        tint = MaterialTheme.colorScheme.secondary
                    )
                    bulbState.wifiRssi?.let { rssi ->
                        TelemetryPill(
                            label = "$rssi%",
                            icon = Icons.Filled.Wifi,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryPill(
    label: String,
    icon: ImageVector,
    tint: Color
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun MasterBrightnessCard(
    dimmer: Int,
    isPoweredOn: Boolean,
    glowColor: Color,
    onBrightnessChanged: (Int) -> Unit,
    onBrightnessFinished: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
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
                    Icon(
                        imageVector = Icons.Filled.Brightness6,
                        contentDescription = null,
                        tint = if (isPoweredOn) glowColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stringResource(R.string.brightness_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "$dimmer%",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = MonoFontFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (isPoweredOn) glowColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LuminousBrightnessSlider(
                dimmer = dimmer,
                glowColor = glowColor,
                isPoweredOn = isPoweredOn,
                onDimmerChanged = onBrightnessChanged,
                onDimmerChangeFinished = onBrightnessFinished
            )
        }
    }
}

@Composable
private fun ModeControlCard(
    bulbState: BulbState,
    onSelectMode: (LightMode) -> Unit,
    onColorHexSelected: (String, Boolean) -> Unit,
    onColorDragFinished: () -> Unit,
    onCtChanged: (Int, Boolean) -> Unit,
    onCtFinished: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Segmented mode switcher tabs
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ModeTabPill(
                        label = stringResource(R.string.mode_rgb),
                        icon = Icons.Filled.ColorLens,
                        selected = bulbState.mode == LightMode.RGB,
                        onClick = { onSelectMode(LightMode.RGB) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_rgb_mode")
                    )
                    ModeTabPill(
                        label = stringResource(R.string.mode_white),
                        icon = Icons.Filled.WbSunny,
                        selected = bulbState.mode == LightMode.WHITE,
                        onClick = { onSelectMode(LightMode.WHITE) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("tab_white_mode")
                    )
                }
            }

            AnimatedContent(
                targetState = bulbState.mode,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "modeContent"
            ) { mode ->
                when (mode) {
                    LightMode.RGB -> {
                        RgbModePanel(
                            selectedHex = bulbState.rgbHex,
                            onColorChanged = { hex -> onColorHexSelected(hex, false) },
                            onPresetClicked = { hex -> onColorHexSelected(hex, true) },
                            onDragFinished = onColorDragFinished
                        )
                    }
                    LightMode.WHITE -> {
                        WhiteModePanel(
                            ctValue = bulbState.ct,
                            onCtChanged = { ct -> onCtChanged(ct, false) },
                            onPresetClicked = { ct -> onCtChanged(ct, true) },
                            onCtFinished = onCtFinished
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeTabPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val bg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent,
        label = "tabBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "tabText"
    )

    Row(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else contentColor,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun RgbModePanel(
    selectedHex: String,
    onColorChanged: (String) -> Unit,
    onPresetClicked: (String) -> Unit,
    onDragFinished: () -> Unit
) {
    val activeColor = ColorUtils.hexToColor(selectedHex)
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        ColorWheelPicker(
            selectedHex = selectedHex,
            onColorChanged = onColorChanged,
            onColorChangeFinished = onDragFinished
        )

        // Live Hex Readout Chip
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(activeColor)
                        .border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape)
                )
                Text(
                    text = "#$selectedHex",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = MonoFontFamily),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = stringResource(R.string.color_presets_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(TasmotaPresets.colorSwatches, key = { it.hex }) { swatch ->
                    val isSelected = selectedHex.equals(swatch.hex, ignoreCase = true)
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(Color(swatch.argb))
                                .border(
                                    width = if (isSelected) 3.dp else 1.dp,
                                    color = if (isSelected) Color.White else Color.White.copy(alpha = 0.25f),
                                    shape = CircleShape
                                )
                                .clickable { onPresetClicked(swatch.hex) }
                                .testTag("color_preset_${swatch.hex}")
                                .semantics {
                                    contentDescription = "Set RGB color to ${swatch.name}"
                                }
                        )
                        Text(
                            text = swatch.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isSelected) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WhiteModePanel(
    ctValue: Int,
    onCtChanged: (Int) -> Unit,
    onPresetClicked: (Int) -> Unit,
    onCtFinished: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        CtGradientSlider(
            ctValue = ctValue,
            onCtChanged = onCtChanged,
            onCtChangeFinished = onCtFinished
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = stringResource(R.string.white_presets_title),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TasmotaPresets.whitePresets.forEach { preset ->
                    val isNear = kotlin.math.abs(ctValue - preset.ct) <= 18
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (isNear) MaterialTheme.colorScheme.surfaceContainerHighest
                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            width = if (isNear) 1.5.dp else 1.dp,
                            color = if (isNear) Color(preset.argb) else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onPresetClicked(preset.ct) }
                            .testTag("white_preset_${preset.ct}")
                    ) {
                        Column(
                            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color(preset.argb))
                                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape)
                            )
                            Text(
                                text = preset.name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = preset.kelvinLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenesSection(
    scenes: List<LightingScene>,
    activeSceneId: String?,
    dancePartyState: DancePartyState,
    onApplyScene: (LightingScene) -> Unit,
    onSelectDanceVibe: (DancePartyVibe) -> Unit,
    onStopDanceParty: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = stringResource(R.string.scenes_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        // Vibe Selector Row appears immediately when Dance Party is active
        AnimatedVisibility(
            visible = dancePartyState.isActive,
            enter = fadeIn() + expandVertically(),
            exit = fadeOut() + shrinkVertically()
        ) {
            DancePartyVibeBar(
                dancePartyState = dancePartyState,
                onSelectVibe = onSelectDanceVibe,
                onStop = onStopDanceParty
            )
        }

        val chunked = scenes.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            chunked.forEach { rowScenes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowScenes.forEach { scene ->
                        val isActive = if (scene.id == "dance_party") {
                            dancePartyState.isActive || activeSceneId == "dance_party"
                        } else {
                            scene.id == activeSceneId
                        }
                        SceneCard(
                            scene = scene,
                            isActive = isActive,
                            onClick = { onApplyScene(scene) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowScenes.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun DancePartyVibeBar(
    dancePartyState: DancePartyState,
    onSelectVibe: (DancePartyVibe) -> Unit,
    onStop: () -> Unit
) {
    val liveColor = ColorUtils.hexToColor(dancePartyState.currentHex)

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, liveColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("dance_party_vibe_bar")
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(liveColor)
                    )
                    Text(
                        text = stringResource(R.string.dance_party_vibe_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${dancePartyState.activeVibe.intervalMs}ms",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                        color = liveColor
                    )
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onStop)
                        .testTag("dance_party_stop_button")
                ) {
                    Text(
                        text = stringResource(R.string.dance_party_stop),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(DancePartyVibe.entries, key = { it.id }) { vibe ->
                    val selected = dancePartyState.activeVibe == vibe
                    val accent = Color(vibe.accentHex)
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) accent.copy(alpha = 0.22f)
                        else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 1.dp,
                            color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onSelectVibe(vibe) }
                            .testTag("dance_vibe_${vibe.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = vibe.displayName,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            Text(
                                text = "${vibe.intervalMs}ms",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = MonoFontFamily),
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SceneCard(
    scene: LightingScene,
    isActive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = Color(scene.accentHex)
    val secondary = Color(scene.secondaryHex)
    val icon = when (scene.id) {
        "dance_party" -> Icons.Filled.GraphicEq
        "movie_night" -> Icons.Filled.LocalMovies
        "reading" -> Icons.AutoMirrored.Filled.MenuBook
        "party" -> Icons.Filled.Celebration
        "relax" -> Icons.Filled.Spa
        "focus" -> Icons.Filled.Psychology
        else -> Icons.Filled.DarkMode
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (isActive) 1.75.dp else 1.dp,
            color = if (isActive) accent else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("scene_card_${scene.id}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            secondary.copy(alpha = if (isActive) 0.42f else 0.22f),
                            Color.Transparent
                        )
                    )
                )
                .padding(14.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.2f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    if (isActive) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = scene.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = scene.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun SmoothTransitionsCard(
    fadeEnabled: Boolean,
    speed: Int,
    onFadeToggled: (Boolean) -> Unit,
    onSpeedChanged: (Int) -> Unit,
    onSpeedFinished: () -> Unit
) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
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
                    Icon(
                        imageVector = Icons.Filled.Tune,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.transitions_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Backlog Fade ${if (fadeEnabled) 1 else 0}; Speed $speed",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = fadeEnabled,
                    onCheckedChange = onFadeToggled,
                    modifier = Modifier.testTag("fade_toggle_switch")
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "${stringResource(R.string.transitions_speed_label)} (1 Fast – 40 Slow)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "$speed",
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = MonoFontFamily),
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                Slider(
                    value = speed.toFloat(),
                    onValueChange = { onSpeedChanged(it.roundToInt()) },
                    onValueChangeFinished = onSpeedFinished,
                    valueRange = 1f..40f,
                    enabled = fadeEnabled,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.secondary,
                        activeTrackColor = MaterialTheme.colorScheme.secondary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("transition_speed_slider")
                )
            }
        }
    }
}
