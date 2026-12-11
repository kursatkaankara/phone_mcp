package dev.phonemcp.app.settings

import android.content.Context
import dev.phonemcp.core.util.SecureTokens
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class Settings(
    val token: String,
    val port: Int = DEFAULT_PORT,
    /** Listen on all interfaces instead of 127.0.0.1 only. */
    val allowLan: Boolean = false,
    val autoStart: Boolean = false,
    val keepAwake: Boolean = true,
    /** The user wants the server running (restored after reboot / app update). */
    val serverEnabled: Boolean = false,
    /** Public base URL of a tunnel pointing at this server, e.g. https://abc.trycloudflare.com. */
    val publicUrl: String = "",
    val disabledConnectors: Set<String> = emptySet(),
    val disabledTools: Set<String> = emptySet(),
) {
    companion object {
        const val DEFAULT_PORT = 8765
    }
}

/** SharedPreferences backed settings exposed as a [StateFlow]. */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val state = MutableStateFlow(load())

    val settings: StateFlow<Settings> = state.asStateFlow()
    val current: Settings get() = state.value

    fun update(transform: (Settings) -> Settings) {
        synchronized(this) {
            val updated = transform(state.value)
            if (updated == state.value) return
            save(updated)
            state.value = updated
        }
    }

    fun regenerateToken() = update { it.copy(token = SecureTokens.generate()) }

    private fun load(): Settings {
        // commit() so the token is on disk before the server can be reached.
        val token = prefs.getString(KEY_TOKEN, null)?.takeIf { it.isNotBlank() }
            ?: SecureTokens.generate().also { prefs.edit().putString(KEY_TOKEN, it).commit() }
        return Settings(
            token = token,
            port = prefs.getInt(KEY_PORT, Settings.DEFAULT_PORT),
            allowLan = prefs.getBoolean(KEY_ALLOW_LAN, false),
            autoStart = prefs.getBoolean(KEY_AUTO_START, false),
            keepAwake = prefs.getBoolean(KEY_KEEP_AWAKE, true),
            serverEnabled = prefs.getBoolean(KEY_SERVER_ENABLED, false),
            publicUrl = prefs.getString(KEY_PUBLIC_URL, null).orEmpty(),
            disabledConnectors = prefs.getStringSet(KEY_DISABLED_CONNECTORS, null).orEmpty().toSet(),
            disabledTools = prefs.getStringSet(KEY_DISABLED_TOOLS, null).orEmpty().toSet(),
        )
    }

    private fun save(settings: Settings) {
        prefs.edit()
            .putString(KEY_TOKEN, settings.token)
            .putInt(KEY_PORT, settings.port)
            .putBoolean(KEY_ALLOW_LAN, settings.allowLan)
            .putBoolean(KEY_AUTO_START, settings.autoStart)
            .putBoolean(KEY_KEEP_AWAKE, settings.keepAwake)
            .putBoolean(KEY_SERVER_ENABLED, settings.serverEnabled)
            .putString(KEY_PUBLIC_URL, settings.publicUrl)
            .putStringSet(KEY_DISABLED_CONNECTORS, HashSet(settings.disabledConnectors))
            .putStringSet(KEY_DISABLED_TOOLS, HashSet(settings.disabledTools))
            .apply()
    }

    private companion object {
        const val PREFS = "phone_mcp_settings"
        const val KEY_TOKEN = "token"
        const val KEY_PORT = "port"
        const val KEY_ALLOW_LAN = "allow_lan"
        const val KEY_AUTO_START = "auto_start"
        const val KEY_KEEP_AWAKE = "keep_awake"
        const val KEY_SERVER_ENABLED = "server_enabled"
        const val KEY_PUBLIC_URL = "public_url"
        const val KEY_DISABLED_CONNECTORS = "disabled_connectors"
        const val KEY_DISABLED_TOOLS = "disabled_tools"
    }
}
