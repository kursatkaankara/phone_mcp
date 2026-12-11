package dev.phonemcp.core

import dev.phonemcp.core.http.McpHttpConfig
import dev.phonemcp.core.http.McpHttpServer
import dev.phonemcp.core.http.mcpModule
import dev.phonemcp.core.protocol.Implementation
import dev.phonemcp.core.server.ConnectorCatalog
import dev.phonemcp.core.server.McpServer
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.options
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.net.BindException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HttpTransportTest {
    private val token = "test-token-123"
    private val mcp = McpServer(Implementation("phone-mcp", "1"), ConnectorCatalog(listOf(EchoConnector())), toolDispatcher = Dispatchers.Default)
    private val config = McpHttpConfig(accessToken = { token }, maxRequestBytes = 10_000)
    private val ping = """{"jsonrpc":"2.0","id":1,"method":"ping"}"""

    @Test
    fun `health is public`() = testApplication {
        application { mcpModule(mcp, config) }
        val response = client.get("/health")
        assertEquals(HttpStatusCode.OK, response.status)
        assertTrue(response.bodyAsText().contains("\"status\":\"ok\""))
    }

    @Test
    fun `requests without a valid token are rejected`() = testApplication {
        application { mcpModule(mcp, config) }
        val noToken = client.post("/mcp") { contentType(ContentType.Application.Json); setBody(ping) }
        assertEquals(HttpStatusCode.Unauthorized, noToken.status)
        assertNotNull(noToken.headers[HttpHeaders.WWWAuthenticate])

        val wrong = client.post("/mcp") { header(HttpHeaders.Authorization, "Bearer nope"); setBody(ping) }
        assertEquals(HttpStatusCode.Unauthorized, wrong.status)

        val wrongPath = client.post("/mcp/nope") { setBody(ping) }
        assertEquals(HttpStatusCode.Unauthorized, wrongPath.status)
    }

    @Test
    fun `bearer and path tokens are accepted`() = testApplication {
        application { mcpModule(mcp, config) }
        val bearer = client.post("/mcp") {
            header(HttpHeaders.Authorization, "Bearer $token")
            header(HttpHeaders.Accept, "application/json, text/event-stream")
            contentType(ContentType.Application.Json)
            setBody(ping)
        }
        assertEquals(HttpStatusCode.OK, bearer.status)
        assertEquals("""{"jsonrpc":"2.0","id":1,"result":{}}""", bearer.bodyAsText())
        assertTrue(bearer.headers[HttpHeaders.ContentType]!!.startsWith("application/json"))

        val path = client.post("/mcp/$token/") { contentType(ContentType.Application.Json); setBody(ping) }
        assertEquals(HttpStatusCode.OK, path.status)
    }

    @Test
    fun `transport level behaviour`() = testApplication {
        application { mcpModule(mcp, config) }
        val auth = "Bearer $token"
        val notification = client.post("/mcp") { header(HttpHeaders.Authorization, auth); setBody("""{"jsonrpc":"2.0","method":"notifications/initialized"}""") }
        assertEquals(HttpStatusCode.Accepted, notification.status)

        val get = client.get("/mcp") { header(HttpHeaders.Authorization, auth) }
        assertEquals(HttpStatusCode.MethodNotAllowed, get.status)

        val parseError = client.post("/mcp") { header(HttpHeaders.Authorization, auth); setBody("{not json") }
        assertEquals(HttpStatusCode.BadRequest, parseError.status)
        assertTrue(parseError.bodyAsText().contains("-32700"))

        val badVersion = client.post("/mcp") {
            header(HttpHeaders.Authorization, auth); header("MCP-Protocol-Version", "1999-01-01"); setBody(ping)
        }
        assertEquals(HttpStatusCode.BadRequest, badVersion.status)

        val tooBig = client.post("/mcp") { header(HttpHeaders.Authorization, auth); setBody("x".repeat(20_000)) }
        assertEquals(HttpStatusCode.PayloadTooLarge, tooBig.status)

        val preflight = client.options("/mcp")
        assertEquals(HttpStatusCode.NoContent, preflight.status)
        assertEquals("*", preflight.headers["Access-Control-Allow-Origin"])
    }

    @Test
    fun `real server binds, serves and reports port conflicts`() {
        val server = McpHttpServer(mcp, config.copy(port = 0))
        server.start()
        try {
            val port = runBlocking { server.boundPort() }!!
            val http = HttpClient.newBuilder().proxy(java.net.ProxySelector.of(null)).build()
            val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/mcp"))
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"jsonrpc":"2.0","id":7,"method":"tools/call","params":{"name":"echo_say","arguments":{"text":"Çok güzel"}}}"""))
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofString())
            assertEquals(200, response.statusCode())
            assertTrue(response.body().contains("Çok güzel"), response.body())

            val clash = McpHttpServer(mcp, config.copy(port = port))
            assertFailsWith<BindException> { clash.start() }
        } finally {
            server.stop()
        }
    }
}
