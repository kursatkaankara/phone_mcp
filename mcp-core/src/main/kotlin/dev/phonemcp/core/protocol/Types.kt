package dev.phonemcp.core.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** MCP protocol revisions this server can speak, newest first. */
object ProtocolVersions {
    val SUPPORTED: List<String> = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
    val LATEST: String = SUPPORTED.first()

    /** Returns the client's version when supported, otherwise our latest (the client then decides). */
    fun negotiate(requested: String?): String =
        if (requested != null && requested in SUPPORTED) requested else LATEST
}

@Serializable
data class Implementation(
    val name: String,
    val version: String,
    val title: String? = null,
)

@Serializable
data class ToolAnnotations(
    val title: String? = null,
    val readOnlyHint: Boolean? = null,
    val destructiveHint: Boolean? = null,
    val idempotentHint: Boolean? = null,
    val openWorldHint: Boolean? = null,
)

@Serializable
data class ToolDescriptor(
    val name: String,
    val title: String? = null,
    val description: String,
    val inputSchema: JsonObject,
    val outputSchema: JsonObject? = null,
    val annotations: ToolAnnotations? = null,
)

/** Content blocks returned by tools and prompts. Serialized with a "type" discriminator. */
@Serializable
sealed class Content {
    @Serializable
    @SerialName("text")
    data class Text(val text: String) : Content()

    @Serializable
    @SerialName("image")
    data class Image(val data: String, val mimeType: String) : Content()

    @Serializable
    @SerialName("audio")
    data class Audio(val data: String, val mimeType: String) : Content()

    @Serializable
    @SerialName("resource")
    data class EmbeddedResource(val resource: ResourceContents) : Content()
}

@Serializable
data class CallToolResult(
    val content: List<Content>,
    val structuredContent: JsonObject? = null,
    val isError: Boolean = false,
)

@Serializable
data class ResourceDescriptor(
    val uri: String,
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val mimeType: String? = null,
)

@Serializable
data class ResourceTemplateDescriptor(
    val uriTemplate: String,
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val mimeType: String? = null,
)

/** Either [text] or [blob] (base64) is set. */
@Serializable
data class ResourceContents(
    val uri: String,
    val mimeType: String? = null,
    val text: String? = null,
    val blob: String? = null,
)

@Serializable
data class PromptArgument(
    val name: String,
    val description: String? = null,
    val required: Boolean = false,
)

@Serializable
data class PromptDescriptor(
    val name: String,
    val title: String? = null,
    val description: String? = null,
    val arguments: List<PromptArgument> = emptyList(),
)

@Serializable
data class PromptMessage(
    val role: String,
    val content: Content,
)

@Serializable
data class GetPromptResult(
    val description: String? = null,
    val messages: List<PromptMessage>,
)
