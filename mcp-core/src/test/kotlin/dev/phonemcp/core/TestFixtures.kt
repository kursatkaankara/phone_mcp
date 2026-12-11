package dev.phonemcp.core

import dev.phonemcp.core.protocol.Content
import dev.phonemcp.core.protocol.GetPromptResult
import dev.phonemcp.core.protocol.PromptArgument
import dev.phonemcp.core.protocol.PromptDescriptor
import dev.phonemcp.core.protocol.PromptMessage
import dev.phonemcp.core.protocol.ResourceContents
import dev.phonemcp.core.protocol.ResourceTemplateDescriptor
import dev.phonemcp.core.server.Connector
import dev.phonemcp.core.server.PermissionSpec
import dev.phonemcp.core.server.Prompt
import dev.phonemcp.core.server.ResourceTemplate
import dev.phonemcp.core.server.Tool
import dev.phonemcp.core.server.ToolException
import dev.phonemcp.core.server.ToolResults
import dev.phonemcp.core.server.tool
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A small connector used across tests. */
class EchoConnector : Connector {
    val slowStarted = CompletableDeferred<Unit>()

    override val id = "echo"
    override val displayName = "Echo"
    override val description = "Test connector"
    override val permissions = listOf(PermissionSpec("test.permission.ECHO", "Echo", "Needed to echo"))
    override val instructions = "Echo connector instructions."

    override fun tools(): List<Tool> = listOf(
        tool("echo_say") {
            title = "Say"
            description = "Echoes the text back."
            readOnly = true
            input {
                string("text", "Text to echo", required = true)
                integer("times", "Repeat count", minimum = 1, maximum = 3, default = 1)
            }
            handle {
                val text = string("text")
                ToolResults.json(buildJsonObject { put("echo", text.repeat(int("times", 1, 1, 3))) })
            }
        },
        tool("echo_fail") {
            description = "Always fails."
            handle { throw ToolException("nope") }
        },
        tool("echo_crash") {
            description = "Throws an unexpected exception."
            handle { error("boom") }
        },
        tool("echo_slow") {
            description = "Never finishes unless cancelled."
            handle {
                slowStarted.complete(Unit)
                awaitCancellation()
            }
        },
    )

    override fun resourceTemplates() = listOf(
        ResourceTemplate(ResourceTemplateDescriptor("echo://item/{id}", "item")) { uri, params ->
            listOf(ResourceContents(uri = uri, mimeType = "text/plain", text = "item ${params["id"]}"))
        },
    )

    override fun prompts() = listOf(
        Prompt(PromptDescriptor("greet", description = "Greets", arguments = listOf(PromptArgument("name", required = true)))) { args ->
            GetPromptResult(messages = listOf(PromptMessage("user", Content.Text("Hello ${args["name"]}"))))
        },
    )
}
