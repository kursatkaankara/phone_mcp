package dev.phonemcp.app.server

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import dev.phonemcp.app.settings.SettingsStore
import dev.phonemcp.core.protocol.CallToolResult
import dev.phonemcp.core.protocol.Content
import dev.phonemcp.core.server.CapabilityCatalog
import dev.phonemcp.core.server.Connector
import dev.phonemcp.core.server.Tool
import dev.phonemcp.core.server.ToolCallInterceptor
import dev.phonemcp.core.server.ToolResults
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.atomic.AtomicLong

/** Exposes the connectors and tools the user enabled in the app, read live on every request. */
class HostCatalog(
    private val connectors: List<Connector>,
    private val settings: SettingsStore,
    private val deviceName: String,
) : CapabilityCatalog {
    private fun enabled(): List<Connector> {
        val disabled = settings.current.disabledConnectors
        return connectors.filter { it.id !in disabled }
    }

    override fun tools(): List<Tool> {
        val disabled = settings.current.disabledTools
        return enabled().flatMap { it.tools() }.filter { it.name !in disabled }
    }

    override fun resources() = enabled().flatMap { it.resources() }

    override fun resourceTemplates() = enabled().flatMap { it.resourceTemplates() }

    override fun prompts() = enabled().flatMap { it.prompts() }

    override fun instructions(): String = buildString {
        append("You are connected to the user's own Android phone ($deviceName) through the Phone MCP app. ")
        append("Tools act directly on that phone. Some tools may be disabled by the user in the app.")
        enabled().mapNotNull { it.instructions }.forEach { append("\n\n").append(it) }
    }
}

/** Last MCP client that initialized a connection. */
data class ClientInfo(
    val name: String,
    val version: String?,
    val protocolVersion: String,
    val atMillis: Long,
)

data class ActivityEntry(
    val id: Long,
    val atMillis: Long,
    val tool: String,
    val arguments: String,
    val durationMillis: Long,
    val success: Boolean,
    val message: String?,
)

/** In-memory log of recent tool calls, shown in the app so the user sees what the AI accessed. */
class ActivityLog(private val capacity: Int = 200) {
    private val ids = AtomicLong()
    private val state = MutableStateFlow<List<ActivityEntry>>(emptyList())
    val entries: StateFlow<List<ActivityEntry>> = state.asStateFlow()

    fun record(tool: String, arguments: String, durationMillis: Long, success: Boolean, message: String?) {
        val entry = ActivityEntry(ids.incrementAndGet(), System.currentTimeMillis(), tool, arguments, durationMillis, success, message)
        state.update { (listOf(entry) + it).take(capacity) }
    }

    fun clear() {
        state.value = emptyList()
    }
}

/** Enforces Android permissions declared by tools and records every call in the [ActivityLog]. */
class HostToolInterceptor(
    private val context: Context,
    private val log: ActivityLog,
) : ToolCallInterceptor {
    override suspend fun intercept(
        tool: Tool,
        arguments: JsonObject,
        proceed: suspend () -> CallToolResult,
    ): CallToolResult {
        val started = SystemClock.elapsedRealtime()
        val missing = tool.requiredPermissions.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        val result = if (missing.isEmpty()) {
            proceed()
        } else {
            ToolResults.error(
                "Permission not granted on the phone: ${missing.joinToString { it.substringAfterLast('.') }}. " +
                    "Ask the user to open the Phone MCP app, go to Connectors and grant it.",
            )
        }
        val message = if (result.isError) (result.content.firstOrNull() as? Content.Text)?.text?.take(300) else null
        log.record(
            tool = tool.name,
            arguments = arguments.toString().take(300),
            durationMillis = SystemClock.elapsedRealtime() - started,
            success = !result.isError,
            message = message,
        )
        return result
    }
}
