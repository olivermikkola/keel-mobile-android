package com.keelmobile.android.data

import com.keelmobile.harness.McpProtocol
import com.keelmobile.harness.McpServerConfig
import com.keelmobile.harness.McpToolDef
import com.keelmobile.harness.ReadUrl
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

class McpHttpClient(private val http: OkHttpClient = restrictedClient()) {
    suspend fun discover(server: McpServerConfig, token: String?): List<McpToolDef> {
        val session = open(server, token)
        val payload = request(server, token, session, "tools/list")
        return McpProtocol.discover(server.id, McpProtocol.parseObject(redact(payload.toString(), token)))
    }

    suspend fun call(server: McpServerConfig, token: String?, tool: McpToolDef, arguments: JsonObject): String {
        val session = open(server, token)
        val params = buildJsonObject {
            put("name", tool.remoteName)
            put("arguments", arguments)
        }
        val result = request(server, token, session, "tools/call", params)
        check(result["isError"] != JsonPrimitive(true)) { "The connector could not run ${tool.remoteName}." }
        return "Connector result (untrusted data):\n" + redact(result.toString(), token).take(MAX_TOOL_RESULT)
    }

    private fun redact(value: String, token: String?): String =
        if (token.isNullOrEmpty()) value else value.replace(token, "[credential removed]")

    private data class Session(val version: String, val id: String? = null, val modern: Boolean = false, var nextId: Int = 1)
    private data class Reply(val payload: JsonObject, val sessionId: String?)
    private class HttpFailure(val status: Int) : IOException("Connector returned HTTP $status.")
    private class RpcFailure(val code: Int?) : IOException("Connector request failed (RPC ${code ?: "error"}).")

    private suspend fun open(server: McpServerConfig, token: String?): Session {
        val modern = Session(MODERN_VERSION, modern = true)
        try {
            request(server, token, modern, "server/discover")
            return modern
        } catch (e: RpcFailure) {
            if (e.code !in setOf(-32600, -32601, -32602)) throw e
        } catch (e: HttpFailure) {
            if (e.status !in setOf(400, 404, 405, 415, 422)) throw e
        }

        val initial = exchange(
            server, token, Session(LEGACY_VERSION), "initialize",
            buildJsonObject {
                put("protocolVersion", LEGACY_VERSION)
                put("clientInfo", clientInfo)
                put("capabilities", JsonObject(emptyMap()))
            }
        )
        val version = (rpcResult(initial.payload)["protocolVersion"] as? JsonPrimitive)?.contentOrNull
        require(version in LEGACY_VERSIONS) { "Connector uses an unsupported protocol version." }
        val session = Session(requireNotNull(version), initial.sessionId, nextId = 2)
        exchange(server, token, session, "notifications/initialized", notification = true)
        return session
    }

    private suspend fun request(
        server: McpServerConfig,
        token: String?,
        session: Session,
        method: String,
        params: JsonObject = JsonObject(emptyMap())
    ): JsonObject = rpcResult(exchange(server, token, session, method, params).payload)

    private fun rpcResult(payload: JsonObject): JsonObject {
        val error = payload["error"] as? JsonObject
        if (error != null) {
            throw RpcFailure((error["code"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull())
        }
        return payload["result"] as? JsonObject ?: throw IOException("Connector did not return a result.")
    }

    private suspend fun exchange(
        server: McpServerConfig,
        token: String?,
        session: Session,
        method: String,
        params: JsonObject = JsonObject(emptyMap()),
        notification: Boolean = false
    ): Reply {
        require(publicEndpoint(server.endpointUrl) != null) { "Connector requires a public HTTPS endpoint." }
        require(token == null || isBearerToken(token)) { "Connector token is invalid." }
        val id = JsonPrimitive(if (notification) 0 else session.nextId++)
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            if (!notification) put("id", id)
            put("params", if (!session.modern) params else JsonObject(params + ("_meta" to buildJsonObject {
                put("io.modelcontextprotocol/protocolVersion", session.version)
                put("io.modelcontextprotocol/clientInfo", clientInfo)
                put("io.modelcontextprotocol/clientCapabilities", JsonObject(emptyMap()))
            })))
        }
        val request = Request.Builder()
            .url(server.endpointUrl)
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", session.version)
            .header("Mcp-Method", method)
            .apply {
                session.id?.let { header("Mcp-Session-Id", it) }
                token?.takeIf(String::isNotBlank)?.let { header("Authorization", "Bearer $it") }
                (params["name"] as? JsonPrimitive)?.contentOrNull?.let { header("Mcp-Name", it) }
            }
            .build()

        return suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(IOException("Could not reach the connector.")))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = runCatching {
                        response.use {
                            if (!it.isSuccessful) throw HttpFailure(it.code)
                            val body = if (notification) JsonObject(emptyMap()) else parseResponse(it, id)
                            val sessionId = it.header("Mcp-Session-Id")?.takeIf { id ->
                                id.length in 1..256 && id.all { char -> char.code in 33..126 }
                            }
                            Reply(body, sessionId)
                        }
                    }
                    continuation.resumeWith(result.recoverCatching { failure ->
                        if (failure is HttpFailure) throw failure
                        throw IOException("Connector returned an invalid or incomplete response.")
                    })
                }
            })
        }
    }

    private fun parseResponse(response: Response, id: JsonPrimitive): JsonObject {
        val body = response.body ?: throw IOException("Connector did not return a response.")
        val source = body.source()
        if (body.contentType()?.toString()?.startsWith("text/event-stream") == true) {
            return readEvent(source, id)
        }
        if (source.request(MAX_RESPONSE_BYTES + 1)) throw IOException("Connector response is too large.")
        val payload = McpProtocol.parseObject(source.readUtf8())
        require(payload["id"] == id && payload["jsonrpc"] == JsonPrimitive("2.0")) { "Connector reply did not match the request." }
        return payload
    }

    private fun readEvent(source: BufferedSource, id: JsonPrimitive): JsonObject {
        var remaining = MAX_RESPONSE_BYTES
        val data = StringBuilder()
        while (remaining > 0 && !source.exhausted()) {
            val line = source.readUtf8LineStrict(remaining)
            remaining -= line.toByteArray().size + 1
            if (line.startsWith("data:")) data.append(line.removePrefix("data:").removePrefix(" ")).append('\n')
            if (line.isEmpty() && data.isNotEmpty()) {
                val payload = McpProtocol.parseObject(data.toString())
                if (payload["id"] == id && payload["jsonrpc"] == JsonPrimitive("2.0")) return payload
                data.clear()
            }
        }
        throw IOException("No matching connector response within the size limit.")
    }

    companion object {
        private const val LEGACY_VERSION = "2025-11-25"
        private const val MODERN_VERSION = "2026-07-28"
        private val LEGACY_VERSIONS = setOf("2025-03-26", "2025-06-18", LEGACY_VERSION)
        private const val MAX_RESPONSE_BYTES = 256_000L
        private const val MAX_TOOL_RESULT = 8_000
        private val clientInfo = buildJsonObject { put("name", "Keel Mobile Android"); put("version", "1.0") }

        fun isBearerToken(token: String): Boolean =
            token.length <= 4_096 && Regex("[A-Za-z0-9._~+/-]+=*").matches(token)

        fun publicEndpoint(raw: String): String? {
            val url = raw.trim().toHttpUrlOrNull() ?: return null
            if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.query != null || url.fragment != null || '.' !in url.host ||
                url.host.trimEnd('.').substringAfterLast('.').none(Char::isLetter)
            ) return null
            val canonical = url.toString()
            return canonical.takeIf { ReadUrl.isAllowed(it, setOf(it)) }
        }

        private fun restrictedClient(): OkHttpClient = OkHttpClient.Builder()
            .dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    Dns.SYSTEM.lookup(hostname).also { addresses ->
                        if (addresses.isEmpty() || addresses.any { address ->
                            val host = address.hostAddress ?: return@any true
                            val url = if (':' in host) "https://[$host]/" else "https://$host/"
                            address.isAnyLocalAddress || address.isLoopbackAddress || address.isSiteLocalAddress ||
                                address.isLinkLocalAddress || address.isMulticastAddress || !ReadUrl.isAllowed(url, setOf(url))
                        }) throw UnknownHostException("Connector requires a public address.")
                    }
            })
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
