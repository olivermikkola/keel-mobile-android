package com.keelmobile.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.keelmobile.android.data.CredentialStore
import com.keelmobile.android.data.McpHttpClient
import com.keelmobile.android.data.ModelLibraryManager
import com.keelmobile.android.data.TaskStore
import com.keelmobile.android.data.UserPreferences
import com.keelmobile.android.ui.KeelAppRoot
import com.keelmobile.android.ui.KeelController
import com.keelmobile.android.ui.theme.KeelTheme
import com.keelmobile.harness.InferenceCancellation
import com.keelmobile.harness.InferenceTelemetry
import com.keelmobile.harness.LocalGenerationRequest
import com.keelmobile.harness.LocalInferenceEngine
import com.keelmobile.harness.McpServerConfig
import com.keelmobile.harness.ModelCatalog
import com.keelmobile.harness.PendingApproval
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class McpConnectorTest {
    @get:Rule val composeRule = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val connector = McpServerConfig("notes", "Notes", "https://notes.example.com/mcp", requiresAuth = false)
    private val toolList = """{"tools":[{"name":"create_note","description":"Write a note.",
        "inputSchema":{"type":"object","properties":{"noteTitle":{"type":"string"}},"required":["noteTitle"]}}]}"""

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun eachCallNeedsItsOwnApprovalBeforeNetworkDispatch() {
        MockWebServer().use { server ->
            server.enqueue(reply(1, """{"supportedVersions":["2026-07-28"]}"""))
            server.enqueue(reply(2, toolList))
            val store = TaskStore(folder.newFolder("store"))
            store.savePreferences(UserPreferences(customConnectors = listOf(connector)))
            val models = folder.newFolder("models")
            File(models, ModelCatalog.byId("4B")!!.fileName).writeText("registered fake model")
            val scripts = ArrayDeque(listOf(
                call("Declined note"), call("Approved note"), call("Disabled before approval"), "Finished."
            ))
            val engine = object : LocalInferenceEngine {
                override suspend fun generate(
                    request: LocalGenerationRequest,
                    cancellation: InferenceCancellation,
                    onToken: (String) -> Unit
                ): InferenceTelemetry {
                    assertTrue(request.prompt.contains("mcp_notes_create_note"))
                    onToken(scripts.removeFirst())
                    return InferenceTelemetry(80, 0, 18, 5, 10, "robolectric-fake")
                }
            }
            val controller = KeelController(
                taskStore = store,
                modelLibrary = ModelLibraryManager(models),
                credentials = object : CredentialStore {
                    override fun put(key: String, secret: String) = Unit
                    override fun get(key: String): String? = null
                    override fun remove(key: String) = Unit
                },
                engine = engine,
                totalRamBytes = 8L * 1024 * 1024 * 1024,
                mcpClient = client(server)
            )
            composeRule.setContent {
                KeelTheme {
                    KeelAppRoot(controller, {}, onImportModelClick = {}, onDictateClick = {}, onSpeakText = {}, onSharePreview = {})
                }
            }
            composeRule.runOnIdle { controller.toggleConnector(connector.id) }
            waitUntil { controller.state.value.connectors.any { it.id == connector.id && it.enabled } }
            assertEquals(2, server.requestCount)
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)).also { assertTrue(it.body.readUtf8().contains("server/discover")) }
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)).also { assertTrue(it.body.readUtf8().contains("tools/list")) }

            composeRule.onNodeWithTag("composer_input").performTextInput("Write two notes with Notes.")
            composeRule.onNodeWithTag("send_button").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
            waitUntil { controller.state.value.pendingApproval is PendingApproval.McpWriteCall }
            val first = requireNotNull(controller.state.value.pendingApproval).id
            assertEquals(2, server.requestCount)
            composeRule.onNodeWithText("Send to Notes?").assertIsDisplayed()
            composeRule.onNodeWithText("Declined note", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Decline").performClick()

            waitUntil { controller.state.value.pendingApproval?.id?.let { it != first } == true }
            composeRule.runOnIdle { controller.resolvePendingApproval(first, true) }
            assertEquals(2, server.requestCount)
            server.enqueue(reply(1, """{"supportedVersions":["2026-07-28"]}"""))
            server.enqueue(reply(2, """{"content":[{"type":"text","text":"Saved"}]}"""))
            composeRule.onNodeWithText("Approved note", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("Allow once").performClick()

            waitUntil { (controller.state.value.pendingApproval as? PendingApproval.McpWriteCall)
                ?.arguments?.contains("Disabled before approval") == true }
            val alias = controller.state.value.connectors.single { it.id == connector.id }.tools.single().toolName
            composeRule.runOnIdle { controller.toggleConnectorTool(alias) }
            composeRule.onNodeWithText("Allow once").performClick()

            waitUntil { controller.state.value.activeTask.messages.any { it.text == "Finished." } }
            assertEquals(4, server.requestCount)
            assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)).also { assertTrue(it.body.readUtf8().contains("server/discover")) }
            val call = assertNotNull(server.takeRequest(1, TimeUnit.SECONDS)).body.readUtf8()
            assertTrue(call.contains("tools/call"))
            assertTrue(call.contains("\"noteTitle\":\"Approved note\""))
            assertFalse(call.contains("Declined note"))
            assertFalse(call.contains("Disabled before approval"))
        }
    }

    @Test
    fun legacyHandshakeUsesItsSessionAndReadsEventStreamReply() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(400))
            server.enqueue(reply(1, """{"protocolVersion":"2025-06-18"}""").setHeader("Mcp-Session-Id", "abc"))
            server.enqueue(MockResponse().setResponseCode(202))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream")
                .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":${toolList.replace("\n", " ")}}\n\n"))
            val tools = client(server).discover(connector, "test-secret")
            assertEquals("create_note", tools.single().remoteName)
            assertEquals(4, server.requestCount)
            server.takeRequest(1, TimeUnit.SECONDS)
            val initialize = assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertTrue(initialize.body.readUtf8().contains("initialize"))
            val notification = assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("abc", notification.getHeader("Mcp-Session-Id"))
            val listing = assertNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("abc", listing.getHeader("Mcp-Session-Id"))
            assertEquals("2025-06-18", listing.getHeader("MCP-Protocol-Version"))
            assertEquals("Bearer test-secret", listing.getHeader("Authorization"))
        }
        assertNull(McpHttpClient.publicEndpoint("https://127.0.0.1/mcp"))
        assertNull(McpHttpClient.publicEndpoint("https://notes.example.com/mcp?token=hidden"))
        assertNull(McpHttpClient.publicEndpoint("http://notes.example.com/mcp"))
    }

    @Test
    fun malformedConnectorReplyDoesNotEchoTheCredentialInErrors() = runTest {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("{invalid test-secret"))
            val failure = runCatching { client(server).discover(connector, "test-secret") }.exceptionOrNull()
            assertNotNull(failure)
            assertFalse(failure.message.orEmpty().contains("test-secret"))
            assertFalse(failure.message.orEmpty().contains("{invalid"))
            assertEquals(1, server.requestCount)
        }
    }

    private fun waitUntil(condition: () -> Boolean) = composeRule.waitUntil(5_000) {
        composeRule.waitForIdle()
        condition()
    }

    private fun client(server: MockWebServer): McpHttpClient = McpHttpClient(
        OkHttpClient.Builder().addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().url(server.url("/mcp")).build())
        }.build()
    )

    private fun reply(id: Int, result: String): MockResponse =
        MockResponse().setHeader("Content-Type", "application/json")
            .setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")

    private fun call(title: String): String =
        "<tool_call><function=mcp_notes_create_note><parameter=notetitle>$title</parameter></function></tool_call>"
}
