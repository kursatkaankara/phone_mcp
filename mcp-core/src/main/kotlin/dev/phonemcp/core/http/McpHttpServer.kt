package dev.phonemcp.core.http

import dev.phonemcp.core.McpJson
import dev.phonemcp.core.jsonrpc.JsonRpc
import dev.phonemcp.core.jsonrpc.JsonRpcErrors
import dev.phonemcp.core.protocol.ProtocolVersions
import dev.phonemcp.core.server.McpServer
import dev.phonemcp.core.util.SecureTokens
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.cio.CIOApplicationEngine
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.IgnoreTrailingSlash
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.options
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.application.serverConfig
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class McpHttpConfig(
    /** `127.0.0.1` for this device only, `0.0.0.0` to accept connections from the local network. */
    val host: String = "127.0.0.1",
    val port: Int = 8765,
    /** Read on every request, so the token can be rotated without restarting the server. */
    val accessToken: () -> String,
    val maxRequestBytes: Long = 1_000_000L,
    val serverName: String = "Phone MCP",
    /** Receives errors from request handling that escaped Ktor (never thrown to the caller). */
    val onError: (Throwable) -> Unit = {},
)

/**
 * MCP "Streamable HTTP" transport (spec 2025-03-26 and later) in stateless mode:
 *
 * - `POST /mcp` — JSON-RPC message(s) in, `application/json` response out (202 for notifications).
 * - `GET /mcp` / `DELETE /mcp` — 405: no server initiated stream, no sessions to delete.
 * - `/mcp/{token}` — same endpoint with the token in the path, for clients that cannot send
 *   an `Authorization` header (e.g. custom connectors that only take a URL).
 * - `GET /health` — unauthenticated liveness probe (useful to test tunnels).
 */
class McpHttpServer(
    private val server: McpServer,
    private val config: McpHttpConfig,
) {
    private var engine: EmbeddedServer<CIOApplicationEngine, CIOApplicationEngine.Configuration>? = null

    /** Starts listening. Throws (e.g. [java.net.BindException]) when the port cannot be bound. */
    @Synchronized
    fun start() {
        check(engine == null) { "Already started" }
        // Ktor reports bind failures as uncaught coroutine exceptions (fatal on Android), so the
        // engine runs under our own handler and the real cause is rethrown from here instead.
        val startupFailure = AtomicReference<Throwable?>(null)
        val started = AtomicBoolean(false)
        val handler = CoroutineExceptionHandler { _, error ->
            if (started.get()) config.onError(error) else startupFailure.compareAndSet(null, error)
        }
        val rootConfig = serverConfig {
            parentCoroutineContext = handler
            developmentMode = false
            watchPaths = emptyList()
            module { mcpModule(server, config) }
        }
        val created = embeddedServer(CIO, rootConfig) {
            connector {
                host = config.host
                port = config.port
            }
            reuseAddress = true
            connectionIdleTimeoutSeconds = 60
        }
        try {
            created.start(wait = false)
        } catch (e: Throwable) {
            runCatching { created.stop(0, 0) }
            throw meaningfulCause(startupFailure.get() ?: e)
        }
        started.set(true)
        engine = created
    }

    @Synchronized
    fun stop() {
        engine?.stop(gracePeriodMillis = 300, timeoutMillis = 2_000)
        engine = null
    }

    /** The bound port (differs from the configured one when that was 0). */
    suspend fun boundPort(): Int? = engine?.engine?.resolvedConnectors()?.firstOrNull()?.port
}

private fun meaningfulCause(error: Throwable): Throwable {
    var current: Throwable? = error
    while (current != null) {
        if (current !is CancellationException) return current
        current = current.cause
    }
    return error
}

/** Installs the MCP routes into a Ktor application (also used directly by tests). */
fun Application.mcpModule(server: McpServer, config: McpHttpConfig) {
    install(IgnoreTrailingSlash)
    routing {
        get("/") { call.respondHealth(config) }
        get("/health") { call.respondHealth(config) }
        route("/mcp") { mcpEndpoint(server, config, tokenInPath = false) }
        route("/mcp/{token}") { mcpEndpoint(server, config, tokenInPath = true) }
    }
}

private fun Route.mcpEndpoint(server: McpServer, config: McpHttpConfig, tokenInPath: Boolean) {
    options {
        call.applyCors()
        call.response.header("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS")
        call.response.header(
            "Access-Control-Allow-Headers",
            "Authorization, Content-Type, Accept, Mcp-Session-Id, MCP-Protocol-Version, Last-Event-ID",
        )
        call.response.header("Access-Control-Max-Age", "86400")
        call.respond(HttpStatusCode.NoContent)
    }
    post {
        call.applyCors()
        if (!call.isAuthorized(config, tokenInPath)) return@post call.respondUnauthorized()
        call.handleMcpPost(server, config)
    }
    get {
        call.applyCors()
        if (!call.isAuthorized(config, tokenInPath)) return@get call.respondUnauthorized()
        call.response.header(HttpHeaders.Allow, "POST, OPTIONS")
        call.respondText(
            JsonRpc.error(JsonNull, JsonRpcErrors.INVALID_REQUEST, "This server does not offer an SSE stream; use POST").toString(),
            ContentType.Application.Json,
            HttpStatusCode.MethodNotAllowed,
        )
    }
    delete {
        call.applyCors()
        if (!call.isAuthorized(config, tokenInPath)) return@delete call.respondUnauthorized()
        call.response.header(HttpHeaders.Allow, "POST, OPTIONS")
        call.respond(HttpStatusCode.MethodNotAllowed)
    }
}

private suspend fun ApplicationCall.handleMcpPost(server: McpServer, config: McpHttpConfig) {
    val declaredLength = request.contentLength()
    if (declaredLength != null && declaredLength > config.maxRequestBytes) {
        return respondRpcError(HttpStatusCode.PayloadTooLarge, JsonRpcErrors.INVALID_REQUEST, "Request too large")
    }
    val bytes = receiveChannel().readRemaining(config.maxRequestBytes + 1).readByteArray()
    if (bytes.size > config.maxRequestBytes) {
        return respondRpcError(HttpStatusCode.PayloadTooLarge, JsonRpcErrors.INVALID_REQUEST, "Request too large")
    }

    val protocolVersion = request.headers["MCP-Protocol-Version"]
    if (protocolVersion != null && protocolVersion !in ProtocolVersions.SUPPORTED) {
        return respondRpcError(
            HttpStatusCode.BadRequest,
            JsonRpcErrors.INVALID_REQUEST,
            "Unsupported MCP-Protocol-Version: $protocolVersion (supported: ${ProtocolVersions.SUPPORTED.joinToString()})",
        )
    }

    val payload = try {
        McpJson.parseToJsonElement(bytes.decodeToString())
    } catch (e: SerializationException) {
        return respondRpcError(HttpStatusCode.BadRequest, JsonRpcErrors.PARSE_ERROR, "Parse error: invalid JSON")
    }

    val response = server.handle(payload)
    if (response == null) {
        respond(HttpStatusCode.Accepted)
    } else {
        respondText(McpJson.encodeToString(JsonElement.serializer(), response), ContentType.Application.Json)
    }
}

private fun ApplicationCall.isAuthorized(config: McpHttpConfig, tokenInPath: Boolean): Boolean {
    val expected = config.accessToken()
    if (expected.isBlank()) return false
    val presented = if (tokenInPath) {
        parameters["token"]
    } else {
        request.headers[HttpHeaders.Authorization]
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring("Bearer ".length)
            ?.trim()
    }
    return presented != null && SecureTokens.constantTimeEquals(presented, expected)
}

private suspend fun ApplicationCall.respondUnauthorized() {
    response.header(HttpHeaders.WWWAuthenticate, "Bearer realm=\"phone-mcp\"")
    respondRpcError(HttpStatusCode.Unauthorized, UNAUTHORIZED, "Unauthorized: missing or invalid access token")
}

private suspend fun ApplicationCall.respondRpcError(status: HttpStatusCode, code: Int, message: String) {
    respondText(JsonRpc.error(JsonNull, code, message).toString(), ContentType.Application.Json, status)
}

private suspend fun ApplicationCall.respondHealth(config: McpHttpConfig) {
    val body = buildJsonObject {
        put("name", config.serverName)
        put("status", "ok")
        put("endpoint", "/mcp")
    }
    respondText(body.toString(), ContentType.Application.Json)
}

private fun ApplicationCall.applyCors() {
    response.header("Access-Control-Allow-Origin", "*")
    response.header("Access-Control-Expose-Headers", "Mcp-Session-Id, WWW-Authenticate")
}

private const val UNAUTHORIZED = -32001
