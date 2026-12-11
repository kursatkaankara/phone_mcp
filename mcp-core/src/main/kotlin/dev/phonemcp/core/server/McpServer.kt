package dev.phonemcp.core.server

import dev.phonemcp.core.McpJson
import dev.phonemcp.core.jsonrpc.IncomingMessage
import dev.phonemcp.core.jsonrpc.JsonRpc
import dev.phonemcp.core.jsonrpc.JsonRpcErrors
import dev.phonemcp.core.jsonrpc.JsonRpcException
import dev.phonemcp.core.protocol.CallToolResult
import dev.phonemcp.core.protocol.Implementation
import dev.phonemcp.core.protocol.ProtocolVersions
import dev.phonemcp.core.protocol.PromptDescriptor
import dev.phonemcp.core.protocol.ResourceContents
import dev.phonemcp.core.protocol.ResourceDescriptor
import dev.phonemcp.core.protocol.ResourceTemplateDescriptor
import dev.phonemcp.core.protocol.ToolDescriptor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Transport independent MCP server. Feed it decoded JSON-RPC payloads with [handle]; it returns
 * the payload to send back, or null when nothing must be sent (notifications / responses).
 *
 * The server is stateless: every request is answered from the [catalog] as it is at that moment,
 * which keeps it robust when the phone restarts the service or the client reconnects.
 */
class McpServer(
    private val serverInfo: Implementation,
    private val catalog: CapabilityCatalog,
    private val interceptor: ToolCallInterceptor? = null,
    private val listener: Listener? = null,
    private val toolTimeoutMillis: Long = 5 * 60_000L,
    private val toolDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    /** Observes protocol level events, e.g. to show connected clients in the UI. */
    fun interface Listener {
        fun onInitialize(client: Implementation?, protocolVersion: String)
    }

    private val inFlight = ConcurrentHashMap<String, Job>()

    suspend fun handle(payload: JsonElement): JsonElement? = when (payload) {
        is JsonArray -> handleBatch(payload)
        else -> handleSingle(payload)
    }

    private suspend fun handleBatch(batch: JsonArray): JsonElement? {
        if (batch.isEmpty()) return JsonRpc.error(JsonNull, JsonRpcErrors.INVALID_REQUEST, "Empty batch")
        val responses = coroutineScope { batch.map { async { handleSingle(it) } }.awaitAll() }.filterNotNull()
        return if (responses.isEmpty()) null else JsonArray(responses)
    }

    private suspend fun handleSingle(element: JsonElement): JsonObject? = when (val message = JsonRpc.parse(element)) {
        is IncomingMessage.Invalid -> JsonRpc.error(message.id, message.error)
        is IncomingMessage.Response -> null
        is IncomingMessage.Notification -> {
            onNotification(message)
            null
        }
        is IncomingMessage.Request -> handleRequest(message)
    }

    private suspend fun handleRequest(request: IncomingMessage.Request): JsonObject {
        val key = request.id.toString()
        return try {
            coroutineScope {
                val job = async { dispatch(request.method, request.params) }
                inFlight[key] = job
                try {
                    JsonRpc.result(request.id, job.await())
                } finally {
                    inFlight.remove(key, job)
                }
            }
        } catch (e: JsonRpcException) {
            JsonRpc.error(request.id, e)
        } catch (e: CancellationException) {
            // Either the transport went away (rethrow) or the client cancelled this request.
            currentCoroutineContext().ensureActive()
            JsonRpc.error(request.id, REQUEST_CANCELLED, "Request cancelled")
        } catch (e: Exception) {
            JsonRpc.error(request.id, JsonRpcErrors.INTERNAL_ERROR, e.message ?: e.javaClass.simpleName)
        }
    }

    private fun onNotification(notification: IncomingMessage.Notification) {
        if (notification.method == "notifications/cancelled") {
            val requestId = notification.params["requestId"] as? JsonPrimitive ?: return
            inFlight[requestId.toString()]?.cancel()
        }
        // notifications/initialized and others need no action.
    }

    private suspend fun dispatch(method: String, params: JsonObject): JsonElement = when (method) {
        "initialize" -> initialize(params)
        "ping" -> EMPTY
        "tools/list" -> buildJsonObject {
            put("tools", encode(ListSerializer(ToolDescriptor.serializer()), catalog.tools().map { it.descriptor() }))
        }
        "tools/call" -> callTool(params)
        "resources/list" -> buildJsonObject {
            put("resources", encode(ListSerializer(ResourceDescriptor.serializer()), catalog.resources().map { it.descriptor }))
        }
        "resources/templates/list" -> buildJsonObject {
            put(
                "resourceTemplates",
                encode(ListSerializer(ResourceTemplateDescriptor.serializer()), catalog.resourceTemplates().map { it.descriptor }),
            )
        }
        "resources/read" -> readResource(params)
        "prompts/list" -> buildJsonObject {
            put("prompts", encode(ListSerializer(PromptDescriptor.serializer()), catalog.prompts().map { it.descriptor }))
        }
        "prompts/get" -> getPrompt(params)
        "logging/setLevel" -> EMPTY
        "completion/complete" -> buildJsonObject {
            putJsonObject("completion") {
                put("values", JsonArray(emptyList()))
                put("hasMore", false)
            }
        }
        else -> throw JsonRpcException(JsonRpcErrors.METHOD_NOT_FOUND, "Method not found: $method")
    }

    private fun initialize(params: JsonObject): JsonElement {
        val requested = (params["protocolVersion"] as? JsonPrimitive)?.contentOrNull
        val version = ProtocolVersions.negotiate(requested)
        val client = (params["clientInfo"] as? JsonObject)?.let {
            runCatching { McpJson.decodeFromJsonElement(Implementation.serializer(), it) }.getOrNull()
        }
        listener?.onInitialize(client, version)
        return buildJsonObject {
            put("protocolVersion", version)
            putJsonObject("capabilities") {
                putJsonObject("tools") { put("listChanged", false) }
                putJsonObject("resources") {
                    put("subscribe", false)
                    put("listChanged", false)
                }
                putJsonObject("prompts") { put("listChanged", false) }
            }
            put("serverInfo", encode(Implementation.serializer(), serverInfo))
            catalog.instructions()?.let { put("instructions", it) }
        }
    }

    private suspend fun callTool(params: JsonObject): JsonElement {
        val name = params.string("name") ?: throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Missing tool name")
        val arguments = when (val a = params["arguments"]) {
            null, is JsonNull -> JsonObject(emptyMap())
            is JsonObject -> a
            else -> throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Tool arguments must be an object")
        }
        val tool = catalog.tools().firstOrNull { it.name == name }
            ?: throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Unknown tool: $name")
        val result = runTool(tool, arguments)
        return encode(CallToolResult.serializer(), result)
    }

    private suspend fun runTool(tool: Tool, arguments: JsonObject): CallToolResult {
        val invoke: suspend () -> CallToolResult = {
            try {
                withTimeout(toolTimeoutMillis) {
                    withContext(toolDispatcher) { tool.handler(ToolArguments(arguments)) }
                }
            } catch (e: ToolException) {
                ToolResults.error(e.message)
            } catch (e: TimeoutCancellationException) {
                ToolResults.error("Tool '${tool.name}' timed out after ${toolTimeoutMillis / 1000}s")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolResults.error("Tool '${tool.name}' failed: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        return interceptor?.intercept(tool, arguments, invoke) ?: invoke()
    }

    private suspend fun readResource(params: JsonObject): JsonElement {
        val uri = params.string("uri") ?: throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Missing uri")
        val contents: List<ResourceContents> = catalog.resources().firstOrNull { it.descriptor.uri == uri }
            ?.let { resource -> withContext(toolDispatcher) { resource.read() } }
            ?: catalog.resourceTemplates().firstNotNullOfOrNull { template ->
                template.match(uri)?.let { values -> template to values }
            }?.let { (template, values) -> withContext(toolDispatcher) { template.read(uri, values) } }
            ?: throw JsonRpcException(
                JsonRpcErrors.RESOURCE_NOT_FOUND,
                "Resource not found",
                buildJsonObject { put("uri", uri) },
            )
        return buildJsonObject { put("contents", encode(ListSerializer(ResourceContents.serializer()), contents)) }
    }

    private suspend fun getPrompt(params: JsonObject): JsonElement {
        val name = params.string("name") ?: throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Missing prompt name")
        val prompt = catalog.prompts().firstOrNull { it.descriptor.name == name }
            ?: throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Unknown prompt: $name")
        val arguments = (params["arguments"] as? JsonObject)
            ?.mapNotNull { (key, value) -> (value as? JsonPrimitive)?.contentOrNull?.let { key to it } }
            ?.toMap()
            .orEmpty()
        val missing = prompt.descriptor.arguments.filter { it.required && arguments[it.name].isNullOrBlank() }
        if (missing.isNotEmpty()) {
            throw JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "Missing prompt arguments: ${missing.joinToString { it.name }}")
        }
        return McpJson.encodeToJsonElement(
            dev.phonemcp.core.protocol.GetPromptResult.serializer(),
            withContext(toolDispatcher) { prompt.get(arguments) },
        )
    }

    private fun <T> encode(serializer: kotlinx.serialization.KSerializer<T>, value: T): JsonElement =
        McpJson.encodeToJsonElement(serializer, value)

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** Same code LSP uses for cancelled requests. */
        const val REQUEST_CANCELLED = -32800
        private val EMPTY = JsonObject(emptyMap())
    }
}
