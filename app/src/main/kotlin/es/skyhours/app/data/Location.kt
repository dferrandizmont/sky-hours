package es.skyhours.app.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

object LocationReader {
    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    /** One fix, read now with the app open: no background access, no updates kept. Null when unavailable. */
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .firstOrNull { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
        if (provider != null) {
            val fix = suspendCancellableCoroutine { cont ->
                val cancel = CancellationSignal()
                cont.invokeOnCancellation { cancel.cancel() }
                runCatching {
                    lm.getCurrentLocation(provider, cancel, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
                }.onFailure { if (cont.isActive) cont.resume(null) }
            }
            if (fix != null) return fix
        }
        return runCatching {
            freshest(
                listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
                    .map { lm.getLastKnownLocation(it) },
                SystemClock.elapsedRealtimeNanos(),
            )
        }.getOrNull()
    }

    /** A remembered position older than this is not "where I am": the place would be wrong. */
    const val MAX_FALLBACK_AGE_MS = 60 * 60 * 1000L

    /** The newest of [candidates] that is at most [maxAgeMs] old at [nowElapsedNanos] (elapsed-realtime clock). */
    internal fun freshest(candidates: List<Location?>, nowElapsedNanos: Long, maxAgeMs: Long = MAX_FALLBACK_AGE_MS): Location? =
        candidates.filterNotNull()
            .filter { nowElapsedNanos - it.elapsedRealtimeNanos in 0..maxAgeMs * 1_000_000L }
            .maxByOrNull { it.elapsedRealtimeNanos }
}
