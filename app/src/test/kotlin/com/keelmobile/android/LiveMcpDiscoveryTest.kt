package com.keelmobile.android

import com.keelmobile.android.data.McpHttpClient
import com.keelmobile.harness.McpConnector
import com.keelmobile.harness.McpProtocol
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.test.assertTrue

class LiveMcpDiscoveryTest {
    @Test
    fun microsoftLearnDiscoversAndCallsItsPublicSearchTool() = runBlocking {
        assumeTrue(System.getenv("KEEL_LIVE_MCP") == "1")
        val connector = McpConnector.builtinCatalog.single { it.id == "mslearn" }
        val client = McpHttpClient()
        val tools = client.discover(connector, null)
        println("Microsoft Learn listed: " + tools.joinToString { it.remoteName })
        val search = tools.single { it.remoteName == "microsoft_docs_search" }
        val arguments = McpProtocol.arguments(search, mapOf("query" to "Azure Functions HTTP trigger"))
        val result = client.call(connector, null, search, arguments)
        assertTrue(result.contains("learn.microsoft.com") && result.contains("Azure Functions", ignoreCase = true))
        println("Microsoft Learn returned documentation links for the public sample query.")
    }
}
