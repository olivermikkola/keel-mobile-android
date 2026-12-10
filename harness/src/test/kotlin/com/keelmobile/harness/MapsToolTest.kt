package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapsToolTest {
    @Test
    fun parseArgumentsValidatesQueryAndCount() {
        assertEquals("coffee near Dam Square" to 5, MapsTool.parseArguments(mapOf("query" to "  coffee near Dam Square  ")))
        assertEquals("pharmacy" to 3, MapsTool.parseArguments(mapOf("query" to "pharmacy", "count" to "3")))

        assertFailsWith<MapsTool.Problem.BadArguments> {
            MapsTool.parseArguments(mapOf("query" to "cafe", "extra" to "1"))
        }
        assertFailsWith<MapsTool.Problem.Query> {
            MapsTool.parseArguments(mapOf("query" to ""))
        }
        assertFailsWith<MapsTool.Problem.Query> {
            MapsTool.parseArguments(mapOf("query" to "line1\nline2"))
        }
        assertFailsWith<MapsTool.Problem.Count> {
            MapsTool.parseArguments(mapOf("query" to "cafe", "count" to "0"))
        }
        assertFailsWith<MapsTool.Problem.Count> {
            MapsTool.parseArguments(mapOf("query" to "cafe", "count" to "6"))
        }
    }

    @Test
    fun parseResultsExtractsNominatimPlacesAndLinks() {
        val payload = """
            [
              {
                "osm_type": "node",
                "osm_id": 12345,
                "name": "Cafe Winkel 43",
                "type": "cafe",
                "display_name": "Cafe Winkel 43, Noordermarkt 43, Amsterdam, Netherlands",
                "lat": "52.37961",
                "lon": "4.88565"
              },
              {
                "osm_type": "way",
                "osm_id": 999,
                "name": "",
                "type": "museum",
                "display_name": "Rijksmuseum, Museumstraat 1, Amsterdam",
                "lat": "52.36000",
                "lon": "4.88522"
              }
            ]
        """.trimIndent().toByteArray(Charsets.UTF_8)

        val places = MapsTool.parseResults(payload, 200)
        assertEquals(2, places.size)
        assertEquals("Cafe Winkel 43", places[0].name)
        assertEquals("cafe", places[0].category)
        assertEquals("https://www.openstreetmap.org/node/12345", places[0].mapLink)
        assertTrue(places[0].geoUri!!.startsWith("geo:52.37961,4.88565?q=52.37961,4.88565("))

        assertEquals("Rijksmuseum", places[1].name)
        assertEquals("museum", places[1].category)
        assertEquals("https://www.openstreetmap.org/way/999", places[1].mapLink)

        val rendered = MapsTool.render(places, "Amsterdam")
        assertTrue(rendered.contains("untrusted place listings"))
        assertTrue(rendered.contains("1. Cafe Winkel 43 (cafe)"))
        assertTrue(rendered.contains("2. Rijksmuseum (museum)"))
        assertTrue(rendered.contains("https://www.openstreetmap.org/node/12345"))
    }

    @Test
    fun parseResultsRejectsNon2xxAndMalformedJson() {
        assertFailsWith<MapsTool.Problem.Unavailable> {
            MapsTool.parseResults("{}".toByteArray(), 503)
        }
        assertFailsWith<MapsTool.Problem.Unavailable> {
            MapsTool.parseResults("not json".toByteArray(), 200)
        }
        assertEquals(emptyList(), MapsTool.parseResults(ByteArray(0), 200))
        assertEquals("""No places found on OpenStreetMap for "nowhere".""", MapsTool.render(emptyList(), "nowhere"))
    }

    @Test
    fun isMentionedAndDirectorCallAllowMapsSearch() {
        assertTrue(MapsTool.isMentioned("Find a nearby pharmacy"))
        assertTrue(MapsTool.isMentioned("Where is the Rijksmuseum?"))
        assertFalse(MapsTool.isMentioned("Refactor this Kotlin class"))

        val call = requireNotNull(
            DirectorCall.parse(
                """<tool_call><function=maps_search><parameter=query>coffee near Dam</parameter><parameter=count>2</parameter></function></tool_call>"""
            )
        )
        assertEquals("maps_search", call.name)
        assertEquals("coffee near Dam", call.arguments["query"])
        assertEquals("2", call.arguments["count"])
        assertTrue(call.label.contains("Search maps"))
    }
}
