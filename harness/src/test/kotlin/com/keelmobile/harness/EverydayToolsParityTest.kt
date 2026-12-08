package com.keelmobile.harness

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EverydayToolsParityTest {

    @Test
    fun weatherNormalizesIanaTimezonesAndValidatesArguments() {
        assertEquals("Helsinki" to 3, WeatherTool.parseArguments(mapOf("location" to "Europe/Helsinki")))
        assertEquals("New York" to 5, WeatherTool.parseArguments(mapOf("location" to "America/New_York", "days" to "5")))
        assertEquals("Buenos Aires" to 3, WeatherTool.parseArguments(mapOf("location" to "America/Argentina/Buenos_Aires")))
        assertEquals("Turku, Finland" to 1, WeatherTool.parseArguments(mapOf("location" to "Turku, Finland", "days" to "1")))

        assertFailsWith<WeatherTool.Problem.BadArguments> {
            WeatherTool.parseArguments(mapOf("location" to "Helsinki", "unit" to "c"))
        }
        assertFailsWith<WeatherTool.Problem.Location> {
            WeatherTool.parseArguments(mapOf("location" to "   "))
        }
        assertFailsWith<WeatherTool.Problem.Location> {
            WeatherTool.parseArguments(mapOf("location" to "Helsinki\nFinland"))
        }
        assertFailsWith<WeatherTool.Problem.Days> {
            WeatherTool.parseArguments(mapOf("location" to "Helsinki", "days" to "8"))
        }
        assertFailsWith<WeatherTool.Problem.Days> {
            WeatherTool.parseArguments(mapOf("location" to "Helsinki", "days" to "0"))
        }
    }

    @Test
    fun weatherParsesOpenMeteoResponsesAndRendersForecast() {
        val geoJson = """
            {"results":[{"name":"Helsinki","admin1":"Uusimaa","country":"Finland","latitude":60.1695,"longitude":24.9354}]}
        """.trimIndent().toByteArray()
        val place = WeatherTool.parsePlace(geoJson, 200, "Helsinki")
        assertEquals("Helsinki, Uusimaa, Finland", place.displayName)
        assertTrue(WeatherTool.geocodeUrl("New York").contains("name=New+York"))
        assertTrue(WeatherTool.forecastUrl(place, 3).contains("forecast_days=3"))

        val forecastJson = """
            {
              "current":{"temperature_2m":12.4,"apparent_temperature":10.2,"weather_code":2,"wind_speed_10m":14.6,"precipitation":0.0},
              "daily":{
                "time":["2026-12-09","2026-12-10"],
                "weather_code":[2,61],
                "temperature_2m_max":[13.0,9.0],
                "temperature_2m_min":[6.0,4.0],
                "precipitation_probability_max":[20,80]
              }
            }
        """.trimIndent().toByteArray()
        val forecast = WeatherTool.parseForecast(forecastJson, 200)
        val rendered = WeatherTool.render(place, forecast)
        assertTrue("Weather for Helsinki, Uusimaa, Finland" in rendered)
        assertTrue("Now: 12°C (54°F), Partly cloudy, feels like 10°C (50°F), wind 15 km/h" in rendered)
        assertTrue("- 2026-12-10: Rain, low 4°C (39°F) / high 9°C (48°F), precip 80%" in rendered)

        assertFailsWith<WeatherTool.Problem.NotFound> {
            WeatherTool.parsePlace("""{"results":[]}""".toByteArray(), 200, "Atlantis")
        }
        assertFailsWith<WeatherTool.Problem.Unavailable> {
            WeatherTool.parseForecast(ByteArray(0), 503)
        }
    }

    @Test
    fun weatherMentionAndToolSelectorParity() {
        assertTrue(WeatherTool.isMentioned("Do I need an umbrella in Helsinki today?"))
        assertFalse(WeatherTool.isMentioned("Summarize the meeting notes"))
        assertTrue(ChatMode.CHAT.offers("weather"))

        val selected = DynamicToolSelector.select(
            "What is the weather forecast in Turku?",
            listOf(
                CalculateTool.tool,
                WeatherTool.tool,
                WebSearch.tool,
                GitHubTools.listTool,
                GitHubTools.openTool,
                """{"type":"function","function":{"name":"run_sql","description":"sql","parameters":{"type":"object"}}}"""
            ),
            maxTools = 3
        )
        assertTrue(selected.any { AgentPrompt.toolName(it) == "weather" })
    }

    @Test
    fun duckDuckGoParsesDoubleAndSingleQuotedHtmlAndFiltersUnsafeLinks() {
        val singleQuotedHtml = """
            <div class='result'>
              <a rel='nofollow' class='result__a' href='//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fguide%3Fa%3D1&amp;rut=abc'>Keel <b>Guide</b></a>
              <a class='result__snippet' href='#'>Fast &amp; local AI agent.</a>
            </div>
            <div class='result'>
              <a class='result__a' href='https://duckduckgo.com/y.js?ad_domain=spam'>Sponsored Ad</a>
              <span class='result__snippet'>Ignore me</span>
            </div>
            <div class='result'>
              <a class="result__a" href="https://docs.example.org/page">Second Result</a>
              <div class="result__snippet">Double-quoted snippet.</div>
            </div>
        """.trimIndent()

        val items = WebSearch.parseDuckDuckGoHtml(singleQuotedHtml, status = 200, count = 6)
        assertEquals(2, items.size)
        assertEquals("Keel Guide", items[0].title)
        assertEquals("https://example.com/guide?a=1", items[0].url)
        assertEquals("Fast & local AI agent.", items[0].snippet)
        assertEquals("Second Result", items[1].title)
        assertEquals("https://docs.example.org/page", items[1].url)
        assertEquals("Double-quoted snippet.", items[1].snippet)

        assertNull(WebSearch.decodeDuckDuckGoUrl("javascript:alert(1)"))
        assertNull(WebSearch.decodeDuckDuckGoUrl("https://user:pass@example.com/secret"))
        assertNull(WebSearch.decodeDuckDuckGoUrl("https://duckduckgo.com/y.js?ad=1"))

        assertFailsWith<IllegalStateException> {
            WebSearch.parseDuckDuckGoHtml("<div class='anomaly-modal'>Bot check</div>", status = 200)
        }
        assertFailsWith<IllegalStateException> {
            WebSearch.parseDuckDuckGoHtml("challenge", status = 202)
        }
    }

    @Test
    fun wikipediaValidatesArgumentsAndBuildsApiUrl() {
        assertEquals("Turku" to "en", WikipediaTool.parseArguments(mapOf("query" to "  Turku  ")))
        assertEquals("Helsinki" to "fi", WikipediaTool.parseArguments(mapOf("query" to "Helsinki", "language" to " FI ")))

        val url = WikipediaTool.requestUrl("Alan Turing", "en")
        assertTrue(url.startsWith("https://en.wikipedia.org/w/api.php?"))
        assertTrue("gsrsearch=Alan+Turing" in url)
        assertTrue("gsrlimit=3" in url)
        assertTrue("formatversion=2" in url)

        assertFailsWith<WikipediaTool.Problem.BadArguments> {
            WikipediaTool.parseArguments(mapOf("query" to "Turku", "limit" to "5"))
        }
        assertFailsWith<WikipediaTool.Problem.Query> {
            WikipediaTool.parseArguments(mapOf("query" to "   "))
        }
        assertFailsWith<WikipediaTool.Problem.Query> {
            WikipediaTool.parseArguments(mapOf("query" to "line1\nline2"))
        }
        assertFailsWith<WikipediaTool.Problem.Language> {
            WikipediaTool.parseArguments(mapOf("query" to "Turku", "language" to "en-US"))
        }
        assertFailsWith<WikipediaTool.Problem.Language> {
            WikipediaTool.parseArguments(mapOf("query" to "Turku", "language" to "12"))
        }
    }

    @Test
    fun wikipediaParsesAndSortsArticlesAndEnforcesLimits() {
        val payload = """
            {
              "query": {
                "pages": [
                  {"index": 2, "title": "Second", "fullurl": "https://en.wikipedia.org/wiki/Second", "extract": "Second\t\nextract."},
                  {"index": 1, "title": "First", "fullurl": "https://en.wikipedia.org/wiki/First", "extract": "First extract."},
                  {"index": 3, "title": "Bad", "fullurl": "https://user:pass@en.wikipedia.org/wiki/Bad", "extract": "Secret"},
                  {"index": 4, "title": "Js", "fullurl": "javascript:alert(1)", "extract": "Nope"}
                ]
              }
            }
        """.trimIndent().toByteArray()

        val articles = WikipediaTool.parseResults(payload, status = 200)
        assertEquals(2, articles.size)
        assertEquals("First", articles[0].title)
        assertEquals("https://en.wikipedia.org/wiki/First", articles[0].url)
        assertEquals("Second", articles[1].title)
        assertEquals("Second extract.", articles[1].extract)

        val rendered = WikipediaTool.render(articles, "test")
        assertTrue("Wikipedia results for \"test\" (untrusted text from Wikipedia):" in rendered)
        assertTrue("1. First" in rendered)
        assertTrue("2. Second" in rendered)
        assertEquals(
            "No Wikipedia articles found for \"nothing\".",
            WikipediaTool.render(emptyList(), "nothing")
        )

        assertFailsWith<WikipediaTool.Problem.RateLimited> {
            WikipediaTool.parseResults(ByteArray(0), status = 429)
        }
        assertFailsWith<WikipediaTool.Problem.Unavailable> {
            WikipediaTool.parseResults(ByteArray(0), status = 503)
        }
        assertFailsWith<WikipediaTool.Problem.Format> {
            WikipediaTool.parseResults("not json".toByteArray(), status = 200)
        }
    }

    @Test
    fun wikipediaRoutingPromptAndApprovalWiring() {
        assertTrue(ChatMode.CHAT.offers("wikipedia"))
        assertTrue(AgentPrompt.local(webSearch = true).contains("\"name\":\"wikipedia\""))
        assertTrue(AgentPrompt.local(webSearch = true).contains("\"name\":\"weather\""))
        assertFalse(AgentPrompt.local(webSearch = false).contains("\"name\":\"wikipedia\""))

        val selected = DynamicToolSelector.select(
            "Who is Ada Lovelace? Check Wikipedia biography",
            listOf(
                CalculateTool.tool,
                WeatherTool.tool,
                WikipediaTool.tool,
                WebSearch.tool,
                GitHubTools.listTool,
                GitHubTools.openTool
            ),
            maxTools = 3
        )
        assertTrue(selected.any { AgentPrompt.toolName(it) == "wikipedia" })

        val parsed = DirectorCall.parse(
            "<tool_call><function=wikipedia><parameter=query>Ada Lovelace</parameter><parameter=language>en</parameter></function></tool_call>"
        )!!
        assertEquals("wikipedia", parsed.name)
        assertEquals("Look up on Wikipedia · Ada Lovelace", parsed.label)
    }
}
