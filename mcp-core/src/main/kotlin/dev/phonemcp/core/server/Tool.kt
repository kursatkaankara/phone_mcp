package dev.phonemcp.core.server

import dev.phonemcp.core.McpJson
import dev.phonemcp.core.protocol.CallToolResult
import dev.phonemcp.core.protocol.Content
import dev.phonemcp.core.protocol.ToolAnnotations
import dev.phonemcp.core.protocol.ToolDescriptor
import dev.phonemcp.core.schema.ObjectSchemaBuilder
import dev.phonemcp.core.schema.objectSchema
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

/**
 * A callable MCP tool.
 *
 * [requiredPermissions] are opaque capability strings (on Android: manifest permission names).
 * The host checks them before [handler] runs, so handlers can assume they are granted.
 */
class Tool(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    val title: String? = null,
    val annotations: ToolAnnotations? = null,
    val requiredPermissions: Set<String> = emptySet(),
    val handler: suspend ToolArguments.() -> CallToolResult,
) {
    init {
        require(NAME_PATTERN.matches(name)) { "Invalid tool name '$name'" }
    }

    fun descriptor(): ToolDescriptor = ToolDescriptor(
        name = name,
        title = title,
        description = description,
        inputSchema = inputSchema,
        annotations = annotations,
    )

    private companion object {
        val NAME_PATTERN = Regex("^[A-Za-z0-9_\\-.]{1,64}$")
    }
}

/** Error that is reported back to the model as a tool result with `isError = true`. */
class ToolException(override val message: String) : Exception(message)

object ToolResults {
    fun text(text: String): CallToolResult = CallToolResult(listOf(Content.Text(text)))

    fun json(element: JsonElement): CallToolResult =
        CallToolResult(listOf(Content.Text(McpJson.encodeToString(JsonElement.serializer(), element))))

    inline fun <reified T> json(value: T): CallToolResult = json(McpJson.encodeToJsonElement(value))

    fun error(message: String): CallToolResult = CallToolResult(listOf(Content.Text(message)), isError = true)

    fun image(base64Data: String, mimeType: String, caption: String? = null): CallToolResult = CallToolResult(
        buildList {
            if (caption != null) add(Content.Text(caption))
            add(Content.Image(base64Data, mimeType))
        },
    )
}

@DslMarker
annotation class ToolDsl

@ToolDsl
class ToolBuilder internal constructor(private val name: String) {
    var title: String? = null
    var description: String = ""

    /** The tool does not modify its environment. */
    var readOnly: Boolean? = null

    /** The tool may perform destructive updates (only meaningful when not read-only). */
    var destructive: Boolean? = null

    /** Calling the tool repeatedly with the same arguments has no additional effect. */
    var idempotent: Boolean? = null

    /** The tool interacts with an "open world" of external entities (e.g. sends an SMS). */
    var openWorld: Boolean? = null

    private var schema: JsonObject = objectSchema()
    private val permissions = LinkedHashSet<String>()
    private var handler: (suspend ToolArguments.() -> CallToolResult)? = null

    fun input(block: ObjectSchemaBuilder.() -> Unit) {
        schema = objectSchema(block)
    }

    fun requires(vararg permission: String) {
        permissions += permission
    }

    fun handle(block: suspend ToolArguments.() -> CallToolResult) {
        handler = block
    }

    internal fun build(): Tool {
        require(description.isNotBlank()) { "Tool '$name' needs a description" }
        val annotations = if (listOf(title, readOnly, destructive, idempotent, openWorld).any { it != null }) {
            ToolAnnotations(title, readOnly, destructive, idempotent, openWorld)
        } else {
            null
        }
        return Tool(
            name = name,
            description = description.trimIndent().trim(),
            inputSchema = schema,
            title = title,
            annotations = annotations,
            requiredPermissions = permissions.toSet(),
            handler = handler ?: error("Tool '$name' has no handler"),
        )
    }
}

fun tool(name: String, block: ToolBuilder.() -> Unit): Tool = ToolBuilder(name).apply(block).build()
