package com.example.data.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume

data class ResolvedLocation(
    val displayName: String,
    val latitude: String,
    val longitude: String
)

object LocationResolver {

    private const val LOCATION_TIMEOUT_MS = 6_000L
    private const val GEOCODE_TIMEOUT_MS = 8_000L

    fun hasCoarseLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    /**
     * Fetches the phone's coarse coordinates via Android's LocationManager (no cloud/Play Services required)
     * and reverse-geocodes them into a friendly city/area label when Geocoder is available.
     */
    @SuppressLint("MissingPermission")
    suspend fun fetchCurrentLocation(context: Context): Result<ResolvedLocation> =
        withContext(Dispatchers.IO) {
            if (!hasCoarseLocationPermission(context)) {
                return@withContext Result.failure(
                    SecurityException("Location permission is required to detect your current location.")
                )
            }

            val locationManager =
                context.applicationContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                    ?: return@withContext Result.failure(IllegalStateException("Location service unavailable."))

            val location = requestFreshCoarseLocation(context, locationManager)
                ?: findBestLastKnownLocation(locationManager)
                ?: return@withContext Result.failure(
                    IOException("Unable to detect current location. Ensure device Location is turned on.")
                )

            val latStr = formatCoordinate(location.latitude)
            val lonStr = formatCoordinate(location.longitude)
            val friendlyName = reverseGeocodeName(context, location.latitude, location.longitude)
                ?: "Current Location"

            Result.success(
                ResolvedLocation(
                    displayName = friendlyName,
                    latitude = latStr,
                    longitude = lonStr
                )
            )
        }

    /**
     * Resolves a user-entered city or area name (e.g., "Nagpur", "Mumbai", "Andheri")
     * using Android's built-in Geocoder (API 33+ async GeocodeListener with pre-33 fallback).
     */
    suspend fun searchCityOrArea(context: Context, query: String): Result<ResolvedLocation> =
        withContext(Dispatchers.IO) {
            val trimmed = query.trim()
            if (trimmed.length < 2) {
                return@withContext Result.failure(
                    IllegalArgumentException("Enter a city or area name (at least 2 characters).")
                )
            }
            if (!Geocoder.isPresent()) {
                return@withContext Result.failure(
                    IOException("City search (Geocoder) is unavailable on this device.")
                )
            }

            val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
            val address = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    withTimeoutOrNull(GEOCODE_TIMEOUT_MS) {
                        suspendCancellableCoroutine<Address?> { cont ->
                            geocoder.getFromLocationName(
                                trimmed,
                                1,
                                object : Geocoder.GeocodeListener {
                                    override fun onGeocode(addresses: MutableList<Address>) {
                                        if (cont.isActive) {
                                            cont.resume(addresses.firstOrNull())
                                        }
                                    }

                                    override fun onError(errorMessage: String?) {
                                        if (cont.isActive) {
                                            cont.resume(null)
                                        }
                                    }
                                }
                            )
                        }
                    }
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocationName(trimmed, 1)?.firstOrNull()
                }
            } catch (e: Exception) {
                return@withContext Result.failure(
                    IOException("Could not look up \"$trimmed\". Check internet access for city search.")
                )
            }

            if (address == null) {
                return@withContext Result.failure(
                    IOException("No location found for \"$trimmed\". Try a nearby city or area name.")
                )
            }

            val displayName = formatAddressDisplayName(
                subLocality = address.subLocality,
                locality = address.locality,
                adminArea = address.adminArea,
                countryName = address.countryName,
                fallbackQuery = trimmed
            )

            Result.success(
                ResolvedLocation(
                    displayName = displayName,
                    latitude = formatCoordinate(address.latitude),
                    longitude = formatCoordinate(address.longitude)
                )
            )
        }

    @SuppressLint("MissingPermission")
    private suspend fun requestFreshCoarseLocation(
        context: Context,
        locationManager: LocationManager
    ): Location? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return null
        }

        val candidateProviders = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }

        val provider = candidateProviders.firstOrNull { p ->
            try {
                locationManager.isProviderEnabled(p)
            } catch (_: Exception) {
                false
            }
        } ?: return null

        return withTimeoutOrNull(LOCATION_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                try {
                    locationManager.getCurrentLocation(
                        provider,
                        signal,
                        ContextCompat.getMainExecutor(context.applicationContext)
                    ) { loc ->
                        if (cont.isActive) {
                            cont.resume(loc)
                        }
                    }
                } catch (_: Exception) {
                    if (cont.isActive) {
                        cont.resume(null)
                    }
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun findBestLastKnownLocation(locationManager: LocationManager): Location? {
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(LocationManager.FUSED_PROVIDER)
            }
            add(LocationManager.NETWORK_PROVIDER)
            add(LocationManager.PASSIVE_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
        }

        var best: Location? = null
        for (provider in providers) {
            val loc = try {
                locationManager.getLastKnownLocation(provider)
            } catch (_: Exception) {
                null
            } ?: continue
            if (best == null || loc.time > best.time) {
                best = loc
            }
        }
        return best
    }

    private suspend fun reverseGeocodeName(
        context: Context,
        latitude: Double,
        longitude: Double
    ): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = Geocoder(context.applicationContext, Locale.getDefault())
        val address = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                withTimeoutOrNull(4_000L) {
                    suspendCancellableCoroutine<Address?> { cont ->
                        geocoder.getFromLocation(
                            latitude,
                            longitude,
                            1,
                            object : Geocoder.GeocodeListener {
                                override fun onGeocode(addresses: MutableList<Address>) {
                                    if (cont.isActive) cont.resume(addresses.firstOrNull())
                                }

                                override fun onError(errorMessage: String?) {
                                    if (cont.isActive) cont.resume(null)
                                }
                            }
                        )
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(latitude, longitude, 1)?.firstOrNull()
            }
        } catch (_: Exception) {
            null
        } ?: return null

        return formatAddressDisplayName(
            subLocality = address.subLocality,
            locality = address.locality,
            adminArea = address.adminArea,
            countryName = address.countryName,
            fallbackQuery = "Current Location"
        )
    }

    fun formatCoordinate(value: Double): String = String.format(Locale.US, "%.4f", value)

    fun formatAddressDisplayName(
        subLocality: String?,
        locality: String?,
        adminArea: String?,
        countryName: String?,
        fallbackQuery: String
    ): String {
        val parts = LinkedHashSet<String>()
        subLocality?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        locality?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        if (parts.size < 2) {
            adminArea?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        }
        if (parts.isEmpty()) {
            countryName?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        }
        return if (parts.isNotEmpty()) {
            parts.take(2).joinToString(", ")
        } else {
            fallbackQuery.trim().replaceFirstChar { it.uppercase() }
        }
    }
}
