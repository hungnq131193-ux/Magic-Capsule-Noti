package com.horigin.app.sources

import com.horigin.app.R
import com.horigin.app.core.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * The ONLY place in the app that uses the network. It talks to Open-Meteo (open-meteo.com) using
 * the ECMWF IFS forecast model, and sends nothing except the coordinates of the place the user
 * picked (or the place name while searching). No account, no key, no device or notification data.
 */
object WeatherSource {
    data class Weather(
        val place: String,
        val tempC: Int,
        val feelsC: Int,
        /** WMO weather interpretation code. */
        val code: Int,
        val humidity: Int,
        /** Hours until rain becomes likely (0 = this hour), or null when none in the next hours. */
        val rainInHours: Int?,
        /** Highest rain probability over the next hours, percent. */
        val rainProbability: Int,
        val isDay: Boolean = true,
        val windKmh: Int = 0,
    )

    data class Place(val name: String, val detail: String, val latitude: Double, val longitude: Double)

    private const val FORECAST = "https://api.open-meteo.com/v1/forecast"
    private const val GEOCODING = "https://geocoding-api.open-meteo.com/v1/search"
    private const val MODEL = "ecmwf_ifs025"
    private const val RAIN_LIKELY = 50

    /** The user asked for a 30 s refresh; Open-Meteo itself renews "current" every 15 min. */
    const val REFRESH_MS = 30_000L

    private val _current = MutableStateFlow<Weather?>(null)
    val current: StateFlow<Weather?> = _current

    @Volatile
    private var fetchedAt = 0L

    @Volatile
    private var fetchedFor = ""

    fun clear() {
        _current.value = null
        fetchedAt = 0L
        fetchedFor = ""
    }

    /** Downloads the forecast unless a fresh one for the same place is already held. */
    suspend fun refresh(place: String, latitude: String, longitude: String) {
        val key = "$latitude,$longitude"
        val now = System.currentTimeMillis()
        if (key == fetchedFor && _current.value != null && now - fetchedAt < REFRESH_MS) return
        val url = "$FORECAST?latitude=$latitude&longitude=$longitude" +
            "&current=temperature_2m,apparent_temperature,weather_code,relative_humidity_2m,is_day,wind_speed_10m" +
            "&hourly=precipitation_probability&forecast_hours=6&timezone=auto&models=$MODEL"
        val json = get(url) ?: return
        try {
            val cur = json.getJSONObject("current")
            val probs = json.optJSONObject("hourly")?.optJSONArray("precipitation_probability")
            var rainIn: Int? = null
            var maxProb = 0
            if (probs != null) {
                for (i in 0 until probs.length()) {
                    val p = if (probs.isNull(i)) 0 else probs.getInt(i)
                    if (p > maxProb) maxProb = p
                    if (rainIn == null && p >= RAIN_LIKELY) rainIn = i
                }
            }
            _current.value = Weather(
                place = place,
                tempC = cur.getDouble("temperature_2m").roundToInt(),
                feelsC = cur.getDouble("apparent_temperature").roundToInt(),
                code = cur.getInt("weather_code"),
                humidity = cur.getDouble("relative_humidity_2m").roundToInt(),
                rainInHours = rainIn,
                rainProbability = maxProb,
                isDay = cur.optInt("is_day", 1) == 1,
                windKmh = cur.optDouble("wind_speed_10m", 0.0).let { if (it.isNaN()) 0 else it.roundToInt() },
            )
            fetchedAt = now
            fetchedFor = key
            DebugLog.log("Weather", "updated")
        } catch (e: Exception) {
            DebugLog.log("Weather", "bad response: ${e.javaClass.simpleName}")
        }
    }

    /** Looks a place up by name. Returns an empty list on any failure. */
    suspend fun search(query: String): List<Place> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        if (q.isEmpty()) return emptyList()
        val json = get("$GEOCODING?name=$q&count=8&language=vi&format=json") ?: return emptyList()
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            try {
                val r = results.getJSONObject(i)
                Place(
                    name = r.getString("name"),
                    detail = listOf(r.optString("admin1"), r.optString("country")).filter { it.isNotBlank() }
                        .joinToString(", "),
                    latitude = r.getDouble("latitude"),
                    longitude = r.getDouble("longitude"),
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Emoji for the capsule's left picture. */
    fun emoji(w: Weather): String = when (w.code) {
        0, 1 -> if (w.isDay) "☀️" else "🌙"
        2 -> if (w.isDay) "⛅" else "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57, 80, 81, 82 -> "🌦️"
        61, 63, 65, 66, 67 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "❄️"
        95, 96, 99 -> "⛈️"
        else -> "☁️"
    }

    /** Vietnamese label resource for a WMO weather code. */
    fun label(code: Int): Int = when (code) {
        0 -> R.string.weather_clear
        1 -> R.string.weather_mostly_clear
        2 -> R.string.weather_partly_cloudy
        3 -> R.string.weather_cloudy
        45, 48 -> R.string.weather_fog
        51, 53, 55, 56, 57 -> R.string.weather_drizzle
        61, 63, 65, 66, 67 -> R.string.weather_rain
        71, 73, 75, 77, 85, 86 -> R.string.weather_snow
        80, 81, 82 -> R.string.weather_showers
        95, 96, 99 -> R.string.weather_thunder
        else -> R.string.weather_cloudy
    }

    private suspend fun get(url: String): JSONObject? = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
            }
            if (connection.responseCode != 200) {
                DebugLog.log("Weather", "http ${connection.responseCode}")
                return@withContext null
            }
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } catch (e: Exception) {
            DebugLog.log("Weather", "request failed: ${e.javaClass.simpleName}")
            null
        } finally {
            connection?.disconnect()
        }
    }
}
