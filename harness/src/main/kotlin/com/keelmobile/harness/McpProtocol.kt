package com.keelmobile.harness

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

@Serializable
data class McpParameter(val alias: String, val remoteName: String, val type: String, val required: Boolean)

object McpProtocol {
    private val wireName = Regex("[A-Za-z0-9_.-]{1,128}")
    private val aliasName = Regex("[a-z_][a-z0-9_]{0,80}")
    private val supportedTypes = setOf("string", "integer", "number", "boolean", "object", "array")
    private const val MAX_ARGUMENT_BYTES = 16_000

    fun parseObject(text: String): JsonObject {
        var depth = 0
        var inString = false
        var escaped = false
        for (char in text) {
            if (inString) {
                if (escaped) escaped = false
                else if (char == '\\') escaped = true
                else if (char == '"') inString = false
            } else when (char) {
                '"' -> inString = true
                '{', '[' -> require(++depth <= 24) { "Connector JSON is nested too deeply." }
                '}', ']' -> depth--
            }
        }
        return Json.parseToJsonElement(text) as? JsonObject ?: error("Expected a connector JSON object.")
    }

    fun discover(serverId: String, result: JsonObject): List<McpToolDef> {
        require(aliasName.matches(serverId)) { "Invalid connector identifier." }
        val list = result["tools"] as? JsonArray ?: error("Connector did not return a tool list.")
        return list.mapNotNull { item -> (item as? JsonObject)?.let { tool(serverId, it) } }
            .distinctBy { it.toolName }
            .take(McpConnector.MAX_TOOLS_PER_CONNECTOR)
    }

    fun arguments(tool: McpToolDef, values: Map<String, String>): JsonObject {
        val parameters = tool.parameters.associateBy { it.alias }
        require(values.keys.all { it in parameters }) { "Unknown argument for ${tool.remoteName}." }
        require(tool.parameters.none { it.required && it.alias !in values }) { "A required argument is missing." }
        require(values.values.sumOf { it.toByteArray().size } <= MAX_ARGUMENT_BYTES) { "Connector arguments are too large." }
        return buildJsonObject {
            for ((alias, value) in values.toSortedMap()) {
                val parameter = parameters.getValue(alias)
                val parsed = when (parameter.type) {
                    "integer" -> value.toLongOrNull()?.let(::JsonPrimitive)
                    "number" -> value.toDoubleOrNull()?.takeIf(Double::isFinite)?.let(::JsonPrimitive)
                    "boolean" -> value.toBooleanStrictOrNull()?.let(::JsonPrimitive)
                    "object" -> runCatching { parseObject(value) }.getOrNull()
                    "array" -> runCatching { parseObject("{\"value\":$value}")["value"] as? JsonArray }.getOrNull()
                    else -> JsonPrimitive(value)
                }
                requireNotNull(parsed) { "${parameter.remoteName} must be of type ${parameter.type}." }
                put(parameter.remoteName, parsed)
            }
        }
    }

    private fun tool(serverId: String, item: JsonObject): McpToolDef? {
        val remote = item.string("name")?.takeIf(wireName::matches) ?: return null
        val input = item["inputSchema"] as? JsonObject ?: return null
        if (input.string("type") != "object") return null
        val properties = (input["properties"] as? JsonObject).orEmpty()
        if (properties.size > 16) return null
        val required = (input["required"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet()
        if (!properties.keys.containsAll(required)) return null
        val names = mutableSetOf<String>()
        val parameters = buildList {
            for ((name, value) in properties) {
                val property = value as? JsonObject
                val type = property?.string("type")
                if (!wireName.matches(name) || type == null || type !in supportedTypes) {
                    if (name in required) return null
                    continue
                }
                val alias = alias(name)
                val unique = if (names.add(alias)) alias else "arg_${size + 1}".also {
                    if (!names.add(it)) return null
                }
                add(McpParameter(unique, name, type, name in required))
            }
        }
        val callName = "mcp_${serverId}_${alias(remote)}"
        val description = item.string("description").orEmpty().forPrompt(300)
        val schema = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", callName)
                put("description", description.ifBlank { remote })
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        for (parameter in parameters) {
                            put(parameter.alias, buildJsonObject {
                                put("type", parameter.type)
                                val definition = properties[parameter.remoteName] as? JsonObject
                                val details = definition?.string("description").orEmpty().forPrompt(150)
                                if (details.isNotBlank()) put("description", details)
                            })
                        }
                    })
                    put("required", JsonArray(parameters.filter { it.required }.map { JsonPrimitive(it.alias) }))
                })
            })
        }
        val annotations = item["annotations"] as? JsonObject
        val readOnly = (annotations?.get("readOnlyHint") as? JsonPrimitive)?.booleanOrNull == true
        return McpToolDef(callName, remote, description, readOnly, schema.toString(), parameters)
    }

    private fun alias(name: String): String {
        val cleaned = name.lowercase().replace(Regex("[^a-z0-9_]"), "_").take(64)
        return if (cleaned.first() in '0'..'9') "arg_$cleaned" else cleaned
    }

    private fun String.forPrompt(limit: Int): String =
        replace('<', '‹').replace('>', '›').replace(Regex("\\s+"), " ").trim().take(limit)

    private fun JsonObject.string(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}
