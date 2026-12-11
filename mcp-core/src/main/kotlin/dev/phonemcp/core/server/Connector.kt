package dev.phonemcp.core.server

/**
 * A connector exposes one phone app / data source (messages, calendar, notifications, ...)
 * to MCP clients. Every connector lives in its own module and contributes tools, resources
 * and prompts. The host app decides which connectors are enabled and enforces permissions.
 */
interface Connector {
    /** Stable identifier, also used as the tool name prefix (e.g. "messages"). */
    val id: String

    /** Human readable name shown in the app UI. */
    val displayName: String

    /** Short description shown in the app UI. */
    val description: String

    /** Permissions this connector may use. Tools declare the subset they need. */
    val permissions: List<PermissionSpec>

    /** Text appended to the server instructions sent to the model during initialization. */
    val instructions: String? get() = null

    fun tools(): List<Tool>

    fun resources(): List<Resource> = emptyList()

    fun resourceTemplates(): List<ResourceTemplate> = emptyList()

    fun prompts(): List<Prompt> = emptyList()
}

/**
 * A permission (or other grant) a connector needs.
 *
 * @param permission Android manifest permission name, e.g. `android.permission.READ_SMS`.
 * @param optional when true the connector works without it, with reduced functionality.
 */
data class PermissionSpec(
    val permission: String,
    val label: String,
    val rationale: String,
    val optional: Boolean = false,
)
