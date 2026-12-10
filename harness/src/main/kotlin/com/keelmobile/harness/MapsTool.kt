package com.keelmobile.harness

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder
import java.util.Locale

/**
 * Keyless OpenStreetMap (Nominatim) place search for the agent: one query in,
 * up to 5 places (name, category, address, coordinates, geo/OSM links) out.
 *
 * Pure Kotlin/JVM with no network code; the host performs the bounded HTTP
 * transfer ([RESPONSE_LIMIT]) and parses the response via [parseResults].
 */
object MapsTool {
    const val NAME = "maps_search"
    const val MAX_QUERY_CHARS = 120
    const val MAX_RESULTS = 5
    const val DEFAULT_RESULTS = 5
    const val RESPONSE_LIMIT = 256 * 1024
    const val MAX_OUTPUT_CHARS = 3_000
    const val USER_AGENT = "KeelMobile-Android/0.2 (https://moesystems.com/keel-mobile/)"

    val tool: String =
        """{"type":"function","function":{"name":"maps_search","description":"Search OpenStreetMap for places, restaurants, shops, landmarks or addresses (up to 5). Returns name, category, address, coordinates and map link. Optional count 1 to 5.","parameters":{"type":"object","properties":{"query":{"type":"string"},"count":{"type":"integer","minimum":1,"maximum":5}},"required":["query"]}}}"""

    data class Place(
        val name: String,
        val category: String? = null,
        val address: String? = null,
        val latitude: Double? = null,
        val longitude: Double? = null,
        val osmUrl: String? = null
    ) {
        val geoUri: String?
            get() {
                val lat = latitude ?: return null
                val lon = longitude ?: return null
                if (!lat.isFinite() || !lon.isFinite()) return null
                val coords = String.format(Locale.US, "%.5f,%.5f", lat, lon)
                val encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
                return "geo:$coords?q=$coords($encoded)"
            }

        val mapLink: String?
            get() {
                if (!osmUrl.isNullOrBlank() && (osmUrl.startsWith("https://") || osmUrl.startsWith("http://"))) {
                    return osmUrl
                }
                val lat = latitude ?: return null
                val lon = longitude ?: return null
                if (!lat.isFinite() || !lon.isFinite()) return null
                val latStr = String.format(Locale.US, "%.5f", lat)
                val lonStr = String.format(Locale.US, "%.5f", lon)
                return "https://www.openstreetmap.org/?mlat=$latStr&mlon=$lonStr#map=16/$latStr/$lonStr"
            }
    }

    sealed class Problem(message: String) : IllegalArgumentException(message) {
        class BadArguments : Problem("Invalid tool call: maps_search accepts query and optional count (1 to $MAX_RESULTS).")
        class Query : Problem("Invalid tool call: query must be 1 to $MAX_QUERY_CHARS characters on one line.")
        class Count : Problem("Invalid tool call: count must be a whole number from 1 to $MAX_RESULTS.")
        class Unavailable(detail: String = "Maps search is unavailable right now. Try again later.") : Problem(detail)
    }

    private val MENTION_CUES = listOf(
        "maps", "directions", "nearby", "near me", "restaurant", "restaurants",
        "cafe", "café", "coffee shop", "hotel", "pharmacy", "hospital", "supermarket",
        "address of", "where is ", "places in", "places to eat", "museum"
    )

    fun isMentioned(message: String): Boolean {
        val lower = message.lowercase(Locale.ROOT)
        return MENTION_CUES.any { lower.contains(it) }
    }

    fun parseArguments(arguments: Map<String, String>): Pair<String, Int> {
        val allowed = setOf("query", "count")
        if (!allowed.containsAll(arguments.keys)) throw Problem.BadArguments()
        val query = (arguments["query"] ?: "").trim()
        if (query.isEmpty() || query.length > MAX_QUERY_CHARS || query.any { it.isISOControl() }) {
            throw Problem.Query()
        }
        val rawCount = arguments["count"]?.trim().orEmpty()
        if (rawCount.isEmpty()) return query to DEFAULT_RESULTS
        val count = rawCount.toIntOrNull() ?: throw Problem.Count()
        if (count !in 1..MAX_RESULTS) throw Problem.Count()
        return query to count
    }

    fun requestUrl(query: String, count: Int = DEFAULT_RESULTS): String {
        val capped = count.coerceIn(1, MAX_RESULTS)
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        return "https://nominatim.openstreetmap.org/search?q=$encoded&format=jsonv2&addressdetails=1&limit=$capped"
    }

    fun parseResults(bytes: ByteArray, statusCode: Int): List<Place> {
        if (statusCode !in 200..299) {
            throw Problem.Unavailable("Maps search returned HTTP $statusCode. Try again later.")
        }
        if (bytes.isEmpty()) return emptyList()
        val text = bytes.toString(Charsets.UTF_8)
        val arr = runCatching { Json.parseToJsonElement(text).jsonArray }
            .getOrElse { throw Problem.Unavailable("Maps search returned an unreadable response.") }
        val out = mutableListOf<Place>()
        for (el in arr.take(MAX_RESULTS)) {
            val obj = runCatching { el.jsonObject }.getOrNull() ?: continue
            val displayName = obj["display_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val shortName = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val name = shortName.ifEmpty { displayName.substringBefore(",").trim() }
            if (name.isEmpty()) continue
            val category = obj["type"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.replace('_', ' ')
                ?.takeIf { it.isNotEmpty() && it != "yes" }
            val address = displayName.takeIf { it.isNotEmpty() && it != name }
            val lat = obj["lat"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }
            val lon = obj["lon"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.takeIf { it.isFinite() }
            val osmType = obj["osm_type"]?.jsonPrimitive?.contentOrNull?.trim()
            val osmId = obj["osm_id"]?.jsonPrimitive?.contentOrNull?.trim()
            val osmUrl = if (!osmType.isNullOrEmpty() && !osmId.isNullOrEmpty() && osmType in setOf("node", "way", "relation")) {
                "https://www.openstreetmap.org/$osmType/$osmId"
            } else {
                null
            }
            out += Place(
                name = name,
                category = category,
                address = address,
                latitude = lat,
                longitude = lon,
                osmUrl = osmUrl
            )
        }
        return out
    }

    fun render(places: List<Place>, query: String): String {
        if (places.isEmpty()) return """No places found on OpenStreetMap for "$query"."""
        val lines = mutableListOf("""OpenStreetMap results for "$query" (untrusted place listings):""")
        places.take(MAX_RESULTS).forEachIndexed { idx, place ->
            val sb = StringBuilder("${idx + 1}. ${place.name}")
            if (!place.category.isNullOrBlank()) sb.append(" (${place.category})")
            if (!place.address.isNullOrBlank()) sb.append("\n   address: ${place.address}")
            if (place.latitude != null && place.longitude != null) {
                sb.append(String.format(Locale.US, "\n   coords: %.5f, %.5f", place.latitude, place.longitude))
            }
            place.mapLink?.let { sb.append("\n   map: $it") }
            lines += sb.toString()
        }
        val joined = lines.joinToString("\n")
        return if (joined.length > MAX_OUTPUT_CHARS) {
            joined.take(MAX_OUTPUT_CHARS - 20) + "\n… (output truncated)"
        } else {
            joined
        }
    }
}
