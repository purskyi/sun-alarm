package app.sunalarm.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

sealed interface LocationResult {
    data class Found(val latitude: Double, val longitude: Double) : LocationResult
    data object NoPermission : LocationResult
    data object TurnedOff : LocationResult
    data object TimedOut : LocationResult
}

/** One approximate position from Android itself, without Google Play Services. */
class LocationFinder(private val context: Context, private val timeoutMs: Long = 25_000) {
    private val manager = context.getSystemService(LocationManager::class.java)

    val hasPermission: Boolean
        get() = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission") // Checked on the first line. A late revoke is caught below.
    suspend fun find(): LocationResult {
        if (!hasPermission) return LocationResult.NoPermission
        if (!manager.isLocationEnabled) return LocationResult.TurnedOff
        val providers = PROVIDERS.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) return LocationResult.TurnedOff
        return try {
            val fresh = withTimeoutOrNull(timeoutMs) { providers.firstNotNullOfOrNull { current(it) } }
            (fresh ?: providers.firstNotNullOfOrNull { recent(it) })
                ?.let { LocationResult.Found(it.latitude, it.longitude) } ?: LocationResult.TimedOut
        } catch (_: SecurityException) {
            LocationResult.NoPermission
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(provider: String): Location? = withTimeoutOrNull(timeoutMs / 2) {
        suspendCancellableCoroutine { continuation ->
            val signal = CancellationSignal()
            continuation.invokeOnCancellation { signal.cancel() }
            manager.getCurrentLocation(provider, signal, context.mainExecutor) {
                if (continuation.isActive) continuation.resume(it)
            }
        }
    }

    /** A position Android already knows is good enough when it is less than a day old. */
    @SuppressLint("MissingPermission")
    private fun recent(provider: String): Location? = manager.getLastKnownLocation(provider)
        ?.takeIf { System.currentTimeMillis() - it.time in 0..86_400_000L }

    private companion object {
        val PROVIDERS = listOf(
            LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER,
        )
    }
}
