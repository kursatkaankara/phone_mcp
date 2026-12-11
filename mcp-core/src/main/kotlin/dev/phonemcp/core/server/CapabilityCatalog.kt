package dev.phonemcp.core.server

import dev.phonemcp.core.protocol.CallToolResult
import kotlinx.serialization.json.JsonObject

/**
 * Supplies the server with what is currently exposed. Queried on every request, so
 * implementations can reflect live settings (enabled connectors, disabled tools, ...).
 */
interface CapabilityCatalog {
    fun tools(): List<Tool>
    fun resources(): List<Resource> = emptyList()
    fun resourceTemplates(): List<ResourceTemplate> = emptyList()
    fun prompts(): List<Prompt> = emptyList()
    fun instructions(): String? = null
}

/** Catalog over a fixed list of connectors with everything enabled. */
class ConnectorCatalog(private val connectors: List<Connector>, private val preamble: String? = null) : CapabilityCatalog {
    override fun tools() = connectors.flatMap { it.tools() }
    override fun resources() = connectors.flatMap { it.resources() }
    override fun resourceTemplates() = connectors.flatMap { it.resourceTemplates() }
    override fun prompts() = connectors.flatMap { it.prompts() }
    override fun instructions(): String? =
        (listOfNotNull(preamble) + connectors.mapNotNull { it.instructions }).joinToString("\n\n").ifBlank { null }
}

/**
 * Wraps every tool invocation. Used by the host for permission checks, activity logging,
 * confirmation prompts, etc. Call [proceed] to run the tool.
 */
fun interface ToolCallInterceptor {
    suspend fun intercept(tool: Tool, arguments: JsonObject, proceed: suspend () -> CallToolResult): CallToolResult
}
