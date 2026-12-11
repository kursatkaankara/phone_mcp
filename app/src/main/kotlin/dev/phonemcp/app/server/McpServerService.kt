package dev.phonemcp.app.server

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.ServiceCompat
import dev.phonemcp.app.R
import dev.phonemcp.app.appGraph
import dev.phonemcp.core.http.McpHttpConfig
import dev.phonemcp.core.http.McpHttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.net.BindException

/**
 * Foreground service that owns the MCP HTTP server. The service stays alive while the server
 * runs, keeps a partial wake lock (optional) and shows a persistent notification.
 */
class McpServerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycle = Mutex()
    private var http: McpHttpServer? = null
    private var runningConfig: Pair<String, Int>? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannel(this)
        scope.launch {
            appGraph.activityLog.entries.collectLatest { refreshNotification() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val graph = appGraph
        if (intent?.action == ACTION_STOP) {
            graph.settings.update { it.copy(serverEnabled = false) }
            scope.launch {
                shutdown()
                withContext(Dispatchers.Main) {
                    ServiceCompat.stopForeground(this@McpServerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
            return START_NOT_STICKY
        }

        if (!enterForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        graph.settings.update { it.copy(serverEnabled = true) }
        val force = intent?.action == ACTION_RESTART
        scope.launch { startServer(force) }
        return START_STICKY
    }

    private fun enterForeground(): Boolean = try {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, Notifications.SERVER_ID, buildNotification(), type)
        true
    } catch (e: Exception) {
        Log.w(TAG, "Could not enter the foreground", e)
        ServerStatus.set(ServerState.Failed(e.message ?: e.javaClass.simpleName))
        false
    }

    private suspend fun startServer(force: Boolean) = lifecycle.withLock {
        val settings = appGraph.settings.current
        val host = if (settings.allowLan) ANY_HOST else LOCALHOST
        val desired = host to settings.port
        if (http != null && !force && runningConfig == desired) {
            refreshNotification()
            return@withLock
        }
        http?.stop()
        http = null
        runningConfig = null

        ServerStatus.set(ServerState.Starting)
        refreshNotification()
        try {
            val server = McpHttpServer(
                appGraph.mcpServer,
                McpHttpConfig(
                    host = host,
                    port = settings.port,
                    accessToken = { appGraph.settings.current.token },
                    onError = { Log.w(TAG, "Request failed", it) },
                ),
            )
            server.start()
            http = server
            runningConfig = desired
            updateWakeLock(settings.keepAwake)
            ServerStatus.set(ServerState.Running(host, settings.port, System.currentTimeMillis()))
            refreshNotification()
        } catch (e: Exception) {
            Log.w(TAG, "Server failed to start", e)
            val message = if (e is BindException) {
                getString(R.string.error_port_in_use, settings.port)
            } else {
                e.message ?: e.javaClass.simpleName
            }
            ServerStatus.set(ServerState.Failed(message))
            updateWakeLock(false)
            withContext(Dispatchers.Main) {
                ServiceCompat.stopForeground(this@McpServerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private suspend fun shutdown() = lifecycle.withLock {
        http?.stop()
        http = null
        runningConfig = null
        updateWakeLock(false)
        ServerStatus.set(ServerState.Stopped)
    }

    override fun onDestroy() {
        val server = http
        http = null
        scope.cancel()
        if (server != null) Thread { runCatching { server.stop() } }.start()
        updateWakeLock(false)
        if (ServerStatus.state.value !is ServerState.Failed) ServerStatus.set(ServerState.Stopped)
        super.onDestroy()
    }

    @Synchronized
    private fun updateWakeLock(keepAwake: Boolean) {
        if (keepAwake) {
            if (wakeLock?.isHeld == true) return
            val power = getSystemService(PowerManager::class.java) ?: return
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneMcp:server").apply {
                setReferenceCounted(false)
                acquire()
            }
        } else {
            wakeLock?.takeIf { it.isHeld }?.release()
            wakeLock = null
        }
    }

    private fun buildNotification() = Notifications.server(
        this,
        ServerStatus.state.value,
        appGraph.activityLog.entries.value.firstOrNull(),
        appGraph.lastClient.value,
    )

    private fun refreshNotification() {
        if (http == null && ServerStatus.state.value !is ServerState.Starting) return
        Notifications.notify(this, Notifications.SERVER_ID, buildNotification())
    }

    companion object {
        const val ACTION_START = "dev.phonemcp.action.START"
        const val ACTION_RESTART = "dev.phonemcp.action.RESTART"
        const val ACTION_STOP = "dev.phonemcp.action.STOP"
        const val LOCALHOST = "127.0.0.1"
        const val ANY_HOST = "0.0.0.0"
        private const val TAG = "McpServerService"
    }
}
