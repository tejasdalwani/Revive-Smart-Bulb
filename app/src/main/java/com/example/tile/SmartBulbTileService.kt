package com.example.tile

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.data.model.PowerCommand
import com.example.data.network.TasmotaApiClient
import com.example.data.prefs.BulbPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Android Quick Settings Tile ("Smart Bulb") for one-tap local Wi-Fi Power TOGGLE
 * directly from the system notification shade.
 */
class SmartBulbTileService : TileService() {

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val apiClient = TasmotaApiClient()

    override fun onStartListening() {
        super.onStartListening()
        val ip = BulbPreferences(applicationContext).getBulbIp()
        tileScope.launch {
            apiClient.evictStaleConnections()
            apiClient.syncStatus(ip).fold(
                onSuccess = { (patch, _) ->
                    val isOn = patch.isPoweredOn == true
                    val subtitle = if (isOn) {
                        patch.dimmer?.let { "$it%" } ?: "On"
                    } else {
                        "Off"
                    }
                    updateTileUi(
                        state = if (isOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
                        subtitle = subtitle
                    )
                },
                onFailure = {
                    updateTileUi(state = Tile.STATE_INACTIVE, subtitle = "Offline")
                }
            )
        }
    }

    override fun onClick() {
        super.onClick()
        val ip = BulbPreferences(applicationContext).getBulbIp()
        tileScope.launch {
            apiClient.evictStaleConnections()
            apiClient.setPower(ip, PowerCommand.TOGGLE).fold(
                onSuccess = { (patch, _) ->
                    val resolvedOn = patch.isPoweredOn ?: run {
                        kotlinx.coroutines.delay(450L)
                        apiClient.syncStatus(ip).getOrNull()?.first?.isPoweredOn
                    }
                    if (resolvedOn != null) {
                        updateTileUi(
                            state = if (resolvedOn) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
                            subtitle = if (resolvedOn) "On" else "Off"
                        )
                    } else {
                        val flipped = qsTile?.state != Tile.STATE_ACTIVE
                        updateTileUi(
                            state = if (flipped) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE,
                            subtitle = if (flipped) "On" else "Off"
                        )
                    }
                },
                onFailure = {
                    updateTileUi(state = Tile.STATE_INACTIVE, subtitle = "Offline")
                }
            )
        }
    }

    private fun updateTileUi(state: Int, subtitle: String) {
        val tile = qsTile ?: return
        tile.state = state
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = subtitle
        }
        tile.updateTile()
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }
}
