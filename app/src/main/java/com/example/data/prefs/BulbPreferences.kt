package com.example.data.prefs

import android.content.Context
import android.content.SharedPreferences

class BulbPreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBulbIp(): String {
        val stored = prefs.getString(KEY_BULB_IP, DEFAULT_BULB_IP)
        return stored?.takeIf { it.isNotBlank() } ?: DEFAULT_BULB_IP
    }

    fun saveBulbIp(ip: String) {
        prefs.edit().putString(KEY_BULB_IP, ip.trim()).apply()
    }

    fun isCircadianEnabled(): Boolean = prefs.getBoolean(KEY_CIRCADIAN_ENABLED, false)

    fun setCircadianEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CIRCADIAN_ENABLED, enabled).apply()
    }

    fun isSunTimersEnabled(): Boolean = prefs.getBoolean(KEY_SUN_TIMERS_ENABLED, false)

    fun setSunTimersEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SUN_TIMERS_ENABLED, enabled).apply()
    }

    fun didAppEnableGlobalTimers(): Boolean = prefs.getBoolean(KEY_APP_ENABLED_GLOBAL_TIMERS, false)

    fun setAppEnabledGlobalTimers(appEnabled: Boolean) {
        prefs.edit().putBoolean(KEY_APP_ENABLED_GLOBAL_TIMERS, appEnabled).apply()
    }

    fun getLatitude(): String =
        prefs.getString(KEY_LATITUDE, DEFAULT_LATITUDE)?.takeIf { it.isNotBlank() } ?: DEFAULT_LATITUDE

    fun getLongitude(): String =
        prefs.getString(KEY_LONGITUDE, DEFAULT_LONGITUDE)?.takeIf { it.isNotBlank() } ?: DEFAULT_LONGITUDE

    fun getLocationName(): String =
        prefs.getString(KEY_LOCATION_NAME, DEFAULT_LOCATION_NAME)?.takeIf { it.isNotBlank() }
            ?: DEFAULT_LOCATION_NAME

    fun saveLocation(displayName: String, latitude: String, longitude: String) {
        prefs.edit()
            .putString(KEY_LOCATION_NAME, displayName.trim().ifBlank { DEFAULT_LOCATION_NAME })
            .putString(KEY_LATITUDE, latitude.trim())
            .putString(KEY_LONGITUDE, longitude.trim())
            .apply()
    }

    fun saveCoordinates(latitude: String, longitude: String) {
        prefs.edit()
            .putString(KEY_LATITUDE, latitude.trim())
            .putString(KEY_LONGITUDE, longitude.trim())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "tasmota_bulb_prefs"
        private const val KEY_BULB_IP = "bulb_ip"
        private const val KEY_CIRCADIAN_ENABLED = "circadian_enabled"
        private const val KEY_SUN_TIMERS_ENABLED = "sun_timers_enabled"
        private const val KEY_APP_ENABLED_GLOBAL_TIMERS = "app_enabled_global_timers"
        private const val KEY_LATITUDE = "sun_latitude"
        private const val KEY_LONGITUDE = "sun_longitude"
        private const val KEY_LOCATION_NAME = "sun_location_name"

        const val DEFAULT_BULB_IP = "192.168.1.7"
        const val DEFAULT_LOCATION_NAME = "Nagpur"
        const val DEFAULT_LATITUDE = "21.1458"
        const val DEFAULT_LONGITUDE = "79.0882"

        private val IPV4_REGEX = Regex(
            "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$"
        )
        private val HOSTNAME_REGEX = Regex("^[a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(\\.[a-zA-Z0-9-]+)*$")

        fun isValidHostOrIp(input: String): Boolean {
            val trimmed = input.trim()
            if (trimmed.isEmpty() || trimmed.length > 253) return false
            if (trimmed.contains(" ") || trimmed.contains("/") || trimmed.contains("@") || trimmed.contains("?")) {
                return false
            }
            return IPV4_REGEX.matches(trimmed) || HOSTNAME_REGEX.matches(trimmed)
        }

        fun isValidCoordinates(lat: String, lon: String): Boolean {
            val latNum = lat.trim().toDoubleOrNull() ?: return false
            val lonNum = lon.trim().toDoubleOrNull() ?: return false
            return latNum in -90.0..90.0 && lonNum in -180.0..180.0
        }
    }
}
