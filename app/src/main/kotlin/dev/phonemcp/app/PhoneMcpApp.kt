package dev.phonemcp.app

import android.app.Application
import android.content.Context
import android.os.Build
import dev.phonemcp.app.server.ActivityLog
import dev.phonemcp.app.server.ClientInfo
import dev.phonemcp.app.server.HostCatalog
import dev.phonemcp.app.server.HostToolInterceptor
import dev.phonemcp.app.settings.SettingsStore
import dev.phonemcp.connectors.messages.MessagesConnector
import dev.phonemcp.core.protocol.Implementation
import dev.phonemcp.core.server.Connector
import dev.phonemcp.core.server.McpServer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class PhoneMcpApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = AppGraph(this)
    }
}

val Context.appGraph: AppGraph get() = (applicationContext as PhoneMcpApp).graph

/**
 * The registry of phone app integrations. To add one: create a module under `connectors/`
 * implementing [Connector], depend on it from `app/build.gradle.kts` and list it here.
 */
object ConnectorRegistry {
    fun create(context: Context): List<Connector> = listOf(
        MessagesConnector(context),
    )
}

/** Process-wide singletons (manual dependency injection). */
class AppGraph(context: Context) {
    val settings = SettingsStore(context)
    val activityLog = ActivityLog()
    val connectors: List<Connector> = ConnectorRegistry.create(context)

    private val _lastClient = MutableStateFlow<ClientInfo?>(null)
    val lastClient: StateFlow<ClientInfo?> = _lastClient.asStateFlow()

    val mcpServer = McpServer(
        serverInfo = Implementation(name = "phone-mcp", version = BuildConfig.VERSION_NAME, title = "Phone MCP"),
        catalog = HostCatalog(connectors, settings, deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"),
        interceptor = HostToolInterceptor(context.applicationContext, activityLog),
        listener = { client, protocolVersion ->
            _lastClient.value = ClientInfo(
                name = client?.title ?: client?.name ?: "unknown",
                version = client?.version,
                protocolVersion = protocolVersion,
                atMillis = System.currentTimeMillis(),
            )
        },
    )
}
