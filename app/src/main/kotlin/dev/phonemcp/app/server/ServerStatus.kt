package dev.phonemcp.app.server

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ServerState {
    data object Stopped : ServerState
    data object Starting : ServerState
    data class Running(val host: String, val port: Int, val sinceMillis: Long) : ServerState
    data class Failed(val message: String) : ServerState
}

/** Process-wide server state, written by [McpServerService] and observed by the UI. */
object ServerStatus {
    private val mutable = MutableStateFlow<ServerState>(ServerState.Stopped)
    val state: StateFlow<ServerState> = mutable.asStateFlow()

    internal fun set(value: ServerState) {
        mutable.value = value
    }
}

/** Starts / stops the foreground server service. */
object ServerController {
    fun start(context: Context) = startForeground(context, McpServerService.ACTION_START)

    fun restart(context: Context) = startForeground(context, McpServerService.ACTION_RESTART)

    fun stop(context: Context) {
        runCatching { context.startService(intent(context, McpServerService.ACTION_STOP)) }
            .onFailure { ServerStatus.set(ServerState.Stopped) }
    }

    private fun startForeground(context: Context, action: String) {
        runCatching { ContextCompat.startForegroundService(context, intent(context, action)) }
            .onFailure { ServerStatus.set(ServerState.Failed(it.message ?: it.javaClass.simpleName)) }
    }

    private fun intent(context: Context, action: String) =
        Intent(context, McpServerService::class.java).setAction(action)
}
