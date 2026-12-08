package com.keelmobile.harness

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Keyless weather lookup using Open-Meteo's public geocoding and forecast APIs.
 * No API key, no tracking, bounded response size and timeout.
 *
 * Pure Kotlin/JVM module with zero Android dependencies: the Android host sends
 * [geocodeUrl] and [forecastUrl] over bounded HTTP and renders the reply with [render].
 */
object WeatherTool {
    const val NAME = "weather"
    const val MAX_LOCATION_CHARS = 100
    const val MAX_DAYS = 7
    const val DEFAULT_DAYS = 3
    const val RESPONSE_LIMIT = 256 * 1024
    const val TEXT_LIMIT = 2400

    val tool: String =
        """{"type":"function","function":{"name":"weather","description":"Get current weather and a 1–7 day forecast for a city or place (no API key needed). Optional days (1–7, default 3). Results are untrusted web data.","parameters":{"type":"object","properties":{"location":{"type":"string"},"days":{"type":"integer","minimum":1,"maximum":7}},"required":["location"]}}}"""

    private val json = Json { ignoreUnknownKeys = true }

    private val IANA_PREFIXES = listOf(
        "Africa/", "America/", "Antarctica/", "Arctic/", "Asia/",
        "Atlantic/", "Australia/", "Europe/", "Indian/", "Pacific/"
    )

    private val MENTION_CUES = listOf(
        "weather", "forecast", "temperature", "raining", "rain ", "snow ", "snowing",
        "umbrella", "jacket", "sunny", "cloudy", "windy", "storm", "degrees", "how hot", "how cold"
    )

    data class Place(
        val name: String,
        val admin1: String?,
        val country: String?,
        val latitude: Double,
        val longitude: Double
    ) {
        val displayName: String
            get() {
                val unique = mutableListOf<String>()
                for (part in listOf(name, admin1, country)) {
                    if (!part.isNullOrEmpty() && part !in unique) {
                        unique += part
                    }
                }
                return unique.joinToString(", ")
            }
    }

    data class DayForecast(
        val date: String,
        val code: Int,
        val maxC: Double,
        val minC: Double,
        val precipChance: Int?
    )

    data class Forecast(
        val currentTempC: Double,
        val feelsLikeC: Double?,
        val windKmh: Double?,
        val precipitationMm: Double?,
        val currentCode: Int,
        val daily: List<DayForecast>
    )

    sealed class Problem(message: String) : IllegalArgumentException(message) {
        class BadArguments : Problem("Invalid tool call: weather accepts location and optional days (1 to 7).")
        class Location : Problem("Invalid tool call: location must be 1 to $MAX_LOCATION_CHARS characters on one line.")
        class Days : Problem("Invalid tool call: days must be a whole number from 1 to $MAX_DAYS.")
        class NotFound(val place: String) : Problem("No weather location found for \"$place\". Try a nearby city name.")
        class Unavailable(val status: Int) : Problem("Weather service is unavailable right now. Try again later.")
        class Format : Problem("Weather service returned a reply Keel could not read.")
    }

    fun isMentioned(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return MENTION_CUES.any { it in lower }
    }

    fun parseArguments(arguments: Map<String, String>): Pair<String, Int> {
        if (!arguments.keys.all { it == "location" || it == "days" }) {
            throw Problem.BadArguments()
        }
        val rawLocation = arguments["location"]?.trim().orEmpty()
        if (rawLocation.isEmpty() || rawLocation.length > MAX_LOCATION_CHARS || rawLocation.any { it.isISOControl() }) {
            throw Problem.Location()
        }
        val location = normalizeLocation(rawLocation)
        if (location.isEmpty()) throw Problem.Location()

        val rawDays = arguments["days"]?.trim().orEmpty()
        if (rawDays.isEmpty()) return location to DEFAULT_DAYS
        val days = rawDays.toIntOrNull()
        if (days == null || days !in 1..MAX_DAYS) throw Problem.Days()
        return location to days
    }

    /**
     * Turns IANA timezone strings small models read from date context
     * (e.g. "Europe/Helsinki", "America/New_York", "America/Argentina/Buenos_Aires")
     * into clean city names.
     */
    fun normalizeLocation(raw: String): String {
        if (IANA_PREFIXES.none { raw.startsWith(it) }) return raw
        val city = raw.split('/').lastOrNull { it.isNotEmpty() } ?: raw
        return city.replace('_', ' ').trim()
    }

    fun geocodeUrl(location: String): String {
        val encoded = URLEncoder.encode(location, Charsets.UTF_8.name())
        return "https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en&format=json"
    }

    fun parsePlace(body: ByteArray, status: Int, query: String): Place {
        if (status != 200) throw Problem.Unavailable(status)
        if (body.size > RESPONSE_LIMIT) throw Problem.Format()
        val root = runCatching {
            json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
        }.getOrElse { throw Problem.Format() }
        val results = root["results"]?.jsonArray ?: throw Problem.NotFound(query)
        val first = results.firstOrNull()?.jsonObject ?: throw Problem.NotFound(query)
        val name = first["name"]?.jsonPrimitive?.content ?: throw Problem.NotFound(query)
        val lat = first["latitude"]?.jsonPrimitive?.doubleOrNull ?: throw Problem.NotFound(query)
        val lon = first["longitude"]?.jsonPrimitive?.doubleOrNull ?: throw Problem.NotFound(query)
        if (!lat.isFinite() || !lon.isFinite()) throw Problem.NotFound(query)
        return Place(
            name = name,
            admin1 = first["admin1"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
            country = first["country"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
            latitude = lat,
            longitude = lon
        )
    }

    fun forecastUrl(place: Place, days: Int): String {
        val clamped = days.coerceIn(1, MAX_DAYS)
        val lat = String.format(Locale.US, "%.4f", place.latitude)
        val lon = String.format(Locale.US, "%.4f", place.longitude)
        return "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m,precipitation" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
            "&forecast_days=$clamped&timezone=auto"
    }

    fun parseForecast(body: ByteArray, status: Int): Forecast {
        if (status != 200) throw Problem.Unavailable(status)
        if (body.size > RESPONSE_LIMIT) throw Problem.Format()
        val root = runCatching {
            json.parseToJsonElement(body.toString(Charsets.UTF_8)).jsonObject
        }.getOrElse { throw Problem.Format() }
        val current = root["current"]?.jsonObject ?: throw Problem.Format()
        val temp = current["temperature_2m"]?.jsonPrimitive?.doubleOrNull ?: throw Problem.Format()
        val feels = current["apparent_temperature"]?.jsonPrimitive?.doubleOrNull
        val wind = current["wind_speed_10m"]?.jsonPrimitive?.doubleOrNull
        val precip = current["precipitation"]?.jsonPrimitive?.doubleOrNull
        val code = current["weather_code"]?.jsonPrimitive?.intOrNull ?: 0

        val dailyList = mutableListOf<DayForecast>()
        val daily = root["daily"]?.jsonObject
        if (daily != null) {
            val dates = daily["time"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content } ?: emptyList()
            val maxes = daily["temperature_2m_max"]?.jsonArray?.mapNotNull { it.jsonPrimitive.doubleOrNull } ?: emptyList()
            val mins = daily["temperature_2m_min"]?.jsonArray?.mapNotNull { it.jsonPrimitive.doubleOrNull } ?: emptyList()
            val codes = daily["weather_code"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull } ?: emptyList()
            val chances = daily["precipitation_probability_max"]?.jsonArray?.map { it.jsonPrimitive.intOrNull } ?: emptyList()
            val count = minOf(dates.size, maxes.size, mins.size)
            for (i in 0 until count) {
                dailyList += DayForecast(
                    date = dates[i],
                    code = codes.getOrElse(i) { 0 },
                    maxC = maxes[i],
                    minC = mins[i],
                    precipChance = chances.getOrNull(i)
                )
            }
        }
        return Forecast(
            currentTempC = temp,
            feelsLikeC = feels,
            windKmh = wind,
            precipitationMm = precip,
            currentCode = code,
            daily = dailyList
        )
    }

    fun render(place: Place, forecast: Forecast): String {
        val lines = mutableListOf("Weather for ${place.displayName} (Open-Meteo, untrusted web data):")
        val now = StringBuilder("Now: ${tempPair(forecast.currentTempC)}, ${describe(forecast.currentCode)}")
        forecast.feelsLikeC?.let { now.append(", feels like ${tempPair(it)}") }
        forecast.windKmh?.let { now.append(", wind ${it.roundToInt()} km/h") }
        forecast.precipitationMm?.takeIf { it > 0.0 }?.let {
            now.append(String.format(Locale.US, ", precip %.1f mm", it))
        }
        lines += now.toString()
        if (forecast.daily.isNotEmpty()) {
            lines += "Forecast:"
            for (day in forecast.daily) {
                val row = StringBuilder(
                    "- ${day.date}: ${describe(day.code)}, low ${tempPair(day.minC)} / high ${tempPair(day.maxC)}"
                )
                day.precipChance?.let { row.append(", precip $it%") }
                lines += row.toString()
            }
        }
        val text = lines.joinToString("\n")
        return if (text.toByteArray(Charsets.UTF_8).size > TEXT_LIMIT) {
            text.take(TEXT_LIMIT - 20) + "\n… (truncated)"
        } else {
            text
        }
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61, 63, 65 -> "Rain"
        66, 67 -> "Freezing rain"
        71, 73, 75, 77 -> "Snow"
        80, 81, 82 -> "Rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Code $code"
    }

    private fun tempPair(celsius: Double): String {
        val c = celsius.roundToInt()
        val f = (celsius * 9.0 / 5.0 + 32.0).roundToInt()
        return "$c°C ($f°F)"
    }
}
