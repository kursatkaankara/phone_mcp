package dev.phonemcp.app.server

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.phonemcp.app.appGraph

/** Restores the server after a reboot (when auto-start is on) or after an app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = context.appGraph.settings.current
        if (!settings.serverEnabled) return
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> if (settings.autoStart) ServerController.start(context)
            Intent.ACTION_MY_PACKAGE_REPLACED -> ServerController.start(context)
        }
    }
}
