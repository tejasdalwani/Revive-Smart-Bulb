package com.example.dance

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

@Immutable
data class DancePartyFrame(
    val colorHex: String,
    val dimmer: Int
)

enum class DancePartyVibe(
    val id: String,
    val displayName: String,
    val intervalMs: Long,
    val accentHex: Long,
    val frames: List<DancePartyFrame>
) {
    NEON_STROBE(
        id = "neon_strobe",
        displayName = "Neon Strobe",
        intervalMs = 180L,
        accentHex = 0xFF00FFFF,
        frames = listOf(
            DancePartyFrame("FF0080", 100),
            DancePartyFrame("00FFFF", 95),
            DancePartyFrame("8A2BE2", 100),
            DancePartyFrame("39FF14", 90),
            DancePartyFrame("FF4500", 100)
        )
    ),
    MAGENTA_FLICKER(
        id = "magenta_flicker",
        displayName = "Magenta Flicker",
        intervalMs = 160L,
        accentHex = 0xFFFF00CC,
        frames = listOf(
            DancePartyFrame("FF0080", 65),
            DancePartyFrame("FF00CC", 35),
            DancePartyFrame("FF0080", 35),
            DancePartyFrame("FF00CC", 65)
        )
    ),
    CYBERPUNK(
        id = "cyberpunk",
        displayName = "Cyberpunk",
        intervalMs = 220L,
        accentHex = 0xFF00F0FF,
        frames = listOf(
            DancePartyFrame("FF007F", 85),
            DancePartyFrame("00F0FF", 85),
            DancePartyFrame("8A2BE2", 85)
        )
    ),
    HYPER_FLASH(
        id = "hyper_flash",
        displayName = "Hyper Flash",
        intervalMs = 160L,
        accentHex = 0xFFFF1A4B,
        frames = listOf(
            DancePartyFrame("FF0000", 100),
            DancePartyFrame("0000FF", 100)
        )
    );

    fun frameAt(step: Int): DancePartyFrame = frames[Math.floorMod(step, frames.size)]
}

@Immutable
data class DancePartyState(
    val isActive: Boolean = false,
    val activeVibe: DancePartyVibe = DancePartyVibe.NEON_STROBE,
    val currentHex: String = "FF0080",
    val currentDimmer: Int = 100
)

object DancePartyStateHolder {
    private val _state = MutableStateFlow(DancePartyState())
    val state: StateFlow<DancePartyState> = _state.asStateFlow()

    fun markStarted(vibe: DancePartyVibe) {
        val first = vibe.frameAt(0)
        _state.update {
            it.copy(
                isActive = true,
                activeVibe = vibe,
                currentHex = first.colorHex,
                currentDimmer = first.dimmer
            )
        }
    }

    fun selectVibe(vibe: DancePartyVibe) {
        _state.update { it.copy(activeVibe = vibe) }
    }

    fun updateFrame(frame: DancePartyFrame) {
        _state.update {
            if (!it.isActive) it
            else it.copy(currentHex = frame.colorHex, currentDimmer = frame.dimmer)
        }
    }

    fun markStopped() {
        _state.update { it.copy(isActive = false) }
    }
}
