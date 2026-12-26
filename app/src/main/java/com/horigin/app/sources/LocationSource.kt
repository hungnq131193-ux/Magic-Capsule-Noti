package com.horigin.app.sources

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Lang
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Place for the weather from the phone's approximate position. Only the position rounded to about a kilometre is kept,
 * and only the weather service gets it. Uses the system's own location service, so it works without Google's.
 */
internal object LocationSource {
    enum class State { IDLE, LOOKING, SWITCHED_OFF, NOT_FOUND }

    private const val EVERY_MS = 30 * 60_000L
    private const val RETRY_MS = 5 * 60_000L
    private const val FIX_MS = 15_000L
    private const val NAME_MS = 8_000L

    /** Closer than this is the same weather, so the capsule keeps its place. */
    private const val SAME_PLACE_KM = 3.0

    private val _state = MutableStateFlow(State.IDLE)
    val state: StateFlow<State> = _state

    private val one = Mutex()
    private var foundAt = 0L
    private var triedAt = 0L

    fun allowed(context: Context): Boolean = has(context, Manifest.permission.ACCESS_COARSE_LOCATION)

    /** Android reads no position for an app that is not open, unless the user allows it always. */
    fun allowedAlways(context: Context): Boolean = has(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION)

    private fun has(context: Context, permission: String) =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Times since boot, 0 = never. [retry] = do not wait after a failure. */
    fun isDue(now: Long, foundAt: Long, triedAt: Long, retry: Boolean): Boolean =
        (foundAt == 0L || now - foundAt >= EVERY_MS) && (retry || triedAt == 0L || now - triedAt >= RETRY_MS)

    /** Moves the weather to where the phone is. [force] = the user has just asked for it. */
    suspend fun update(context: Context, retry: Boolean = false, force: Boolean = false) = one.withLock {
        val now = SystemClock.elapsedRealtime()
        if (!allowed(context) || !force && !isDue(now, foundAt, triedAt, retry)) return@withLock
        triedAt = now
        val lm = context.getSystemService(LocationManager::class.java)
        if (lm == null || !lm.isLocationEnabled) {
            _state.value = State.SWITCHED_OFF
            return@withLock
        }
        var next = State.NOT_FOUND
        _state.value = State.LOOKING
        try {
            val spot = find(context, lm)
            DebugLog.log("Place") { if (spot == null) "no position" else "position found" }
            if (spot != null) {
                take(context, spot)
                foundAt = now
                next = State.IDLE
            }
        } finally {
            // Also when the screen went off half way.
            _state.value = next
        }
    }

    private suspend fun take(context: Context, spot: Location) {
        val here = context.getString(R.string.weather_here)
        val s = AppSettings.state.value
        val lat = s.weatherLat.toDoubleOrNull()
        val lon = s.weatherLon.toDoubleOrNull()
        val same = lat != null && lon != null && km(lat, lon, spot.latitude, spot.longitude) < SAME_PLACE_KM
        if (same && s.weatherPlace.isNotEmpty() && s.weatherPlace != here) return
        val name = placeName(context, spot) ?: here
        AppSettings.edit {
            // Switched off, or a place picked by hand, while this was looking.
            if (!weatherAuto) {
                this
            } else {
                copy(
                    weatherPlace = name,
                    weatherLat = if (same) weatherLat else "%.2f".format(Locale.US, spot.latitude),
                    weatherLon = if (same) weatherLon else "%.2f".format(Locale.US, spot.longitude),
                )
            }
        }
    }

    private suspend fun find(context: Context, lm: LocationManager): Location? {
        val providers = listOfNotNull(
            LocationManager.FUSED_PROVIDER.takeIf { Build.VERSION.SDK_INT >= 31 },
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER,
        ).filter { p -> quietly { p in lm.allProviders && lm.isProviderEnabled(p) } == true }
        val last = providers.mapNotNull { p -> lastKnown(lm, p) }.maxByOrNull { it.elapsedRealtimeNanos }
        val age = if (last == null) Long.MAX_VALUE else SystemClock.elapsedRealtime() - last.elapsedRealtimeNanos / 1_000_000
        // Some other app has asked a moment ago: costs no battery at all.
        if (age < EVERY_MS) return last
        for (p in providers) withTimeoutOrNull(FIX_MS) { fix(context, lm, p) }?.let { return it }
        return null
    }

    @SuppressLint("MissingPermission") // update() has checked it; a provider that wants more throws.
    private fun lastKnown(lm: LocationManager, provider: String): Location? = quietly { lm.getLastKnownLocation(provider) }

    @SuppressLint("MissingPermission")
    private suspend fun fix(context: Context, lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { c ->
        val signal = CancellationSignal()
        c.invokeOnCancellation { signal.cancel() }
        val asked = quietly {
            lm.getCurrentLocation(provider, signal, context.mainExecutor) { if (c.isActive) c.resume(it) }
            true
        }
        if (asked == null && c.isActive) c.resume(null)
    }

    /** Name of the town, or null when the phone cannot tell. */
    private suspend fun placeName(context: Context, at: Location): String? {
        if (!Geocoder.isPresent()) return null
        val coder = Geocoder(context, Lang.locale)
        val found = withTimeoutOrNull(NAME_MS) {
            if (Build.VERSION.SDK_INT >= 33) {
                suspendCancellableCoroutine { c ->
                    coder.getFromLocation(at.latitude, at.longitude, 1, object : Geocoder.GeocodeListener {
                        override fun onGeocode(list: MutableList<android.location.Address>) {
                            if (c.isActive) c.resume(list.firstOrNull())
                        }

                        override fun onError(errorMessage: String?) {
                            if (c.isActive) c.resume(null)
                        }
                    })
                }
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        @Suppress("DEPRECATION")
                        coder.getFromLocation(at.latitude, at.longitude, 1)?.firstOrNull()
                    } catch (_: java.io.IOException) {
                        null
                    }
                }
            }
        }
        return listOf(found?.locality, found?.subAdminArea, found?.adminArea).firstOrNull { !it.isNullOrBlank() }
    }

    private fun <T> quietly(block: () -> T): T? = try {
        block()
    } catch (e: RuntimeException) {
        DebugLog.log("Place") { "refused: ${e.javaClass.simpleName}" }
        null
    }

    /** Distance over the ground. */
    fun km(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * 6371.0 * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }
}
