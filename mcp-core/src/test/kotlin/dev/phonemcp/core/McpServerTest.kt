package dev.phonemcp.core

import dev.phonemcp.core.jsonrpc.JsonRpcErrors
import dev.phonemcp.core.protocol.Implementation
import dev.phonemcp.core.protocol.ProtocolVersions
import dev.phonemcp.core.server.ConnectorCatalog
import dev.phonemcp.core.server.McpServer
import dev.phonemcp.core.server.ToolCallInterceptor
import dev.phonemcp.core.server.ToolResults
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class McpServerTest {
    private val connector = EchoConnector()
    private var initializedClient: Implementation? = null
    private val server = McpServer(
        serverInfo = Implementation("phone-mcp", "1.0"),
        catalog = ConnectorCatalog(listOf(connector), preamble = "Preamble."),
        listener = { client, _ -> initializedClient = client },
        toolDispatcher = Dispatchers.Default,
    )

    private fun call(json: String): JsonElement? = runBlocking { server.handle(McpJson.parseToJsonElement(json)) }

    private fun result(json: String): JsonObject = call(json)!!.jsonObject["result"]!!.jsonObject

    private fun errorCode(json: String): Int = call(json)!!.jsonObject["error"]!!.jsonObject["code"]!!.jsonPrimitive.int

    @Test
    fun `initialize negotiates version and reports capabilities`() {
        val r = result(
            """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26",
               "capabilities":{},"clientInfo":{"name":"claude-ai","version":"0.1.0"}}}""",
        )
        assertEquals("2025-03-26", r["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals("phone-mcp", r["serverInfo"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertNotNull(r["capabilities"]!!.jsonObject["tools"])
        assertEquals("Preamble.\n\nEcho connector instructions.", r["instructions"]!!.jsonPrimitive.content)
        assertEquals("claude-ai", initializedClient?.name)
    }

    @Test
    fun `initialize with unknown version answers with latest`() {
        val r = result("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"1999-01-01"}}""")
        assertEquals(ProtocolVersions.LATEST, r["protocolVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun `tools list exposes schema and annotations`() {
        val tools = result("""{"jsonrpc":"2.0","id":"a","method":"tools/list"}""")["tools"]!!.jsonArray
        val say = tools.first { it.jsonObject["name"]!!.jsonPrimitive.content == "echo_say" }.jsonObject
        assertEquals("object", say["inputSchema"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("[\"text\"]", say["inputSchema"]!!.jsonObject["required"].toString())
        assertEquals("true", say["annotations"]!!.jsonObject["readOnlyHint"]!!.jsonPrimitive.content)
        assertEquals(4, tools.size)
    }

    @Test
    fun `tools call returns text content`() {
        val r = result("""{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"echo_say","arguments":{"text":"hi","times":"2"}}}""")
        assertFalse(r["isError"]!!.jsonPrimitive.content.toBoolean())
        val content = r["content"]!!.jsonArray.single().jsonObject
        assertEquals("text", content["type"]!!.jsonPrimitive.content)
        assertEquals("""{"echo":"hihi"}""", content["text"]!!.jsonPrimitive.content)
    }

    @Test
    fun `tool errors are reported as isError results`() {
        val missingArg = result("""{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":"echo_say","arguments":{}}}""")
        assertEquals("true", missingArg["isError"]!!.jsonPrimitive.content)

        val fail = result("""{"jsonrpc":"2.0","id":4,"method":"tools/call","params":{"name":"echo_fail"}}""")
        assertEquals("true", fail["isError"]!!.jsonPrimitive.content)
        assertEquals("nope", fail["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)

        val crash = result("""{"jsonrpc":"2.0","id":5,"method":"tools/call","params":{"name":"echo_crash"}}""")
        assertEquals("true", crash["isError"]!!.jsonPrimitive.content)
        assertTrue(crash["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content.contains("boom"))
    }

    @Test
    fun `protocol errors`() {
        assertEquals(JsonRpcErrors.INVALID_PARAMS, errorCode("""{"jsonrpc":"2.0","id":6,"method":"tools/call","params":{"name":"nope"}}"""))
        assertEquals(JsonRpcErrors.METHOD_NOT_FOUND, errorCode("""{"jsonrpc":"2.0","id":7,"method":"does/not/exist"}"""))
        assertEquals(JsonRpcErrors.INVALID_REQUEST, errorCode("""{"jsonrpc":"1.0","id":8,"method":"ping"}"""))
        assertEquals(JsonRpcErrors.INVALID_PARAMS, errorCode("""{"jsonrpc":"2.0","id":9,"method":"ping","params":[1]}"""))
    }

    @Test
    fun `notifications and responses produce no output`() {
        assertNull(call("""{"jsonrpc":"2.0","method":"notifications/initialized"}"""))
        assertNull(call("""{"jsonrpc":"2.0","id":99,"result":{}}"""))
    }

    @Test
    fun `batch requests are answered in a batch`() {
        val response = call(
            """[{"jsonrpc":"2.0","id":1,"method":"ping"},{"jsonrpc":"2.0","method":"notifications/initialized"},
                {"jsonrpc":"2.0","id":2,"method":"tools/list"}]""",
        ) as JsonArray
        assertEquals(2, response.size)
        assertNull(call("""[{"jsonrpc":"2.0","method":"notifications/initialized"}]"""))
    }

    @Test
    fun `resources and prompts`() {
        val contents = result("""{"jsonrpc":"2.0","id":1,"method":"resources/read","params":{"uri":"echo://item/42"}}""")["contents"]!!.jsonArray
        assertEquals("item 42", contents[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(JsonRpcErrors.RESOURCE_NOT_FOUND, errorCode("""{"jsonrpc":"2.0","id":2,"method":"resources/read","params":{"uri":"echo://other"}}"""))

        val templates = result("""{"jsonrpc":"2.0","id":3,"method":"resources/templates/list"}""")["resourceTemplates"]!!.jsonArray
        assertEquals("echo://item/{id}", templates[0].jsonObject["uriTemplate"]!!.jsonPrimitive.content)

        val prompt = result("""{"jsonrpc":"2.0","id":4,"method":"prompts/get","params":{"name":"greet","arguments":{"name":"Ada"}}}""")
        assertEquals("Hello Ada", prompt["messages"]!!.jsonArray[0].jsonObject["content"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(JsonRpcErrors.INVALID_PARAMS, errorCode("""{"jsonrpc":"2.0","id":5,"method":"prompts/get","params":{"name":"greet"}}"""))
    }

    @Test
    fun `cancelled notification cancels a running request`() = runBlocking {
        val pending = async(Dispatchers.Default) {
            server.handle(McpJson.parseToJsonElement("""{"jsonrpc":"2.0","id":"slow-1","method":"tools/call","params":{"name":"echo_slow"}}"""))
        }
        connector.slowStarted.await()
        server.handle(McpJson.parseToJsonElement("""{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":"slow-1"}}"""))
        val response = pending.await()!!.jsonObject
        assertEquals(McpServer.REQUEST_CANCELLED, response["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
    }

    @Test
    fun `interceptor can short circuit tool calls`() {
        val guarded = McpServer(
            serverInfo = Implementation("x", "1"),
            catalog = ConnectorCatalog(listOf(connector)),
            interceptor = ToolCallInterceptor { tool, _, proceed ->
                if (tool.requiredPermissions.isEmpty() && tool.name == "echo_say") ToolResults.error("blocked") else proceed()
            },
            toolDispatcher = Dispatchers.Default,
        )
        val r = runBlocking {
            guarded.handle(McpJson.parseToJsonElement("""{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"echo_say","arguments":{"text":"x"}}}"""))
        }!!.jsonObject["result"]!!.jsonObject
        assertEquals("blocked", r["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content)
    }
}
