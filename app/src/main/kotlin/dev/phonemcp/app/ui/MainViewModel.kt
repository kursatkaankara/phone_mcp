package dev.phonemcp.app.ui

import android.app.Application
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.phonemcp.app.appGraph
import dev.phonemcp.app.server.ActivityEntry
import dev.phonemcp.app.server.ClientInfo
import dev.phonemcp.app.server.ServerController
import dev.phonemcp.app.server.ServerState
import dev.phonemcp.app.server.ServerStatus
import dev.phonemcp.app.settings.Settings
import dev.phonemcp.app.util.Network
import dev.phonemcp.app.util.Urls
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class PermissionUi(
    val permission: String,
    val label: String,
    val rationale: String,
    val optional: Boolean,
    val granted: Boolean,
)

data class ToolUi(
    val name: String,
    val title: String?,
    val summary: String,
    val enabled: Boolean,
    val readOnly: Boolean,
    val missingPermissions: List<String>,
)

data class ConnectorUi(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val permissions: List<PermissionUi>,
    val tools: List<ToolUi>,
)

data class DeviceUi(
    val localAddresses: List<String> = emptyList(),
    val ignoringBatteryOptimizations: Boolean = true,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = app.appGraph
    private val refreshTick = MutableStateFlow(0)

    val settings: StateFlow<Settings> = graph.settings.settings
    val serverState: StateFlow<ServerState> = ServerStatus.state
    val activity: StateFlow<List<ActivityEntry>> = graph.activityLog.entries
    val lastClient: StateFlow<ClientInfo?> = graph.lastClient

    val connectors: StateFlow<List<ConnectorUi>> = combine(settings, refreshTick) { s, _ -> buildConnectors(s) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, buildConnectors(settings.value))

    val device: StateFlow<DeviceUi> = refreshTick.combine(serverState) { _, _ -> readDevice() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, readDevice())

    /** Re-reads permission and device state; call when returning to the app. */
    fun refresh() {
        refreshTick.value++
    }

    fun startServer() = ServerController.start(getApplication<Application>())

    fun stopServer() = ServerController.stop(getApplication<Application>())

    fun setConnectorEnabled(id: String, enabled: Boolean) = graph.settings.update {
        it.copy(disabledConnectors = if (enabled) it.disabledConnectors - id else it.disabledConnectors + id)
    }

    fun setToolEnabled(name: String, enabled: Boolean) = graph.settings.update {
        it.copy(disabledTools = if (enabled) it.disabledTools - name else it.disabledTools + name)
    }

    fun regenerateToken() = graph.settings.regenerateToken()

    fun setPublicUrl(url: String) = graph.settings.update { it.copy(publicUrl = url.trim()) }

    fun setAutoStart(enabled: Boolean) = graph.settings.update { it.copy(autoStart = enabled) }

    fun setKeepAwake(enabled: Boolean) {
        graph.settings.update { it.copy(keepAwake = enabled) }
        restartIfRunning()
    }

    /** Applies port / LAN changes; restarts the server when it is running. Returns false for an invalid port. */
    fun applyNetwork(port: Int, allowLan: Boolean): Boolean {
        if (port !in 1024..65535) return false
        graph.settings.update { it.copy(port = port, allowLan = allowLan) }
        restartIfRunning()
        return true
    }

    fun clearActivity() = graph.activityLog.clear()

    fun connectorUrl(s: Settings): String? =
        s.publicUrl.takeIf { it.isNotBlank() }?.let { Urls.connectorUrl(it, s.token) }

    private fun restartIfRunning() {
        val state = serverState.value
        if (state is ServerState.Running || state is ServerState.Starting) ServerController.restart(getApplication<Application>())
    }

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(getApplication<Application>(), permission) == PackageManager.PERMISSION_GRANTED

    private fun buildConnectors(s: Settings): List<ConnectorUi> = graph.connectors.map { connector ->
        ConnectorUi(
            id = connector.id,
            name = connector.displayName,
            description = connector.description,
            enabled = connector.id !in s.disabledConnectors,
            permissions = connector.permissions.map { p ->
                PermissionUi(p.permission, p.label, p.rationale, p.optional, isGranted(p.permission))
            },
            tools = connector.tools().map { tool ->
                ToolUi(
                    name = tool.name,
                    title = tool.title,
                    summary = tool.description.substringBefore("\n").substringBefore(". ").trimEnd('.') + ".",
                    enabled = tool.name !in s.disabledTools,
                    readOnly = tool.annotations?.readOnlyHint == true,
                    missingPermissions = tool.requiredPermissions.filterNot(::isGranted).map { it.substringAfterLast('.') },
                )
            },
        )
    }

    private fun readDevice(): DeviceUi {
        val app = getApplication<Application>()
        val power = app.getSystemService(PowerManager::class.java)
        return DeviceUi(
            localAddresses = Network.localAddresses(),
            ignoringBatteryOptimizations = power?.isIgnoringBatteryOptimizations(app.packageName) ?: true,
        )
    }
}
