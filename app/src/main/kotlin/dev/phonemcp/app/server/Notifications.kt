package dev.phonemcp.app.server

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.phonemcp.app.R
import dev.phonemcp.app.ui.MainActivity
import java.text.DateFormat
import java.util.Date

internal object Notifications {
    const val SERVER_ID = 1
    private const val CHANNEL_SERVER = "server"

    fun ensureChannel(context: Context) {
        val channel = NotificationChannel(
            CHANNEL_SERVER,
            context.getString(R.string.notification_channel_server),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.notification_channel_server_description)
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }

    fun server(context: Context, state: ServerState, last: ActivityEntry?, client: ClientInfo?): Notification {
        val title = when (state) {
            is ServerState.Running -> context.getString(R.string.notification_running, state.port)
            ServerState.Starting -> context.getString(R.string.status_starting)
            is ServerState.Failed -> context.getString(R.string.status_failed)
            ServerState.Stopped -> context.getString(R.string.status_stopped)
        }
        val text = when {
            last != null -> context.getString(
                R.string.notification_last_call,
                last.tool,
                DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(last.atMillis)),
            )
            client != null -> context.getString(R.string.notification_last_client, client.name)
            else -> context.getString(R.string.notification_waiting)
        }
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            context,
            1,
            Intent(context, McpServerService::class.java).setAction(McpServerService.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVER)
            .setSmallIcon(R.drawable.ic_stat_server)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, context.getString(R.string.action_stop), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun notify(context: Context, id: Int, notification: Notification) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.notify(id, notification) }
    }
}
