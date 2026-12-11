package dev.phonemcp.app.util

import java.net.Inet4Address
import java.net.NetworkInterface

object Network {
    /** IPv4 addresses of active non-loopback interfaces (Wi-Fi, hotspot, VPNs such as Tailscale). */
    fun localAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .mapNotNull { it.hostAddress }
            .distinct()
    }.getOrDefault(emptyList())
}

object Urls {
    /**
     * Normalizes what the user pasted as the public tunnel address to a base URL without a
     * trailing slash or MCP path (accepts "abc.trycloudflare.com", ".../mcp", ".../mcp/<token>").
     */
    fun normalizeBase(input: String): String {
        var url = input.trim()
        if (url.isEmpty()) return ""
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            url = "https://$url"
        }
        url = url.trimEnd('/')
        val mcpIndex = url.indexOf("/mcp", startIndex = url.indexOf("://") + 3)
        if (mcpIndex >= 0) url = url.substring(0, mcpIndex)
        return url.trimEnd('/')
    }

    fun connectorUrl(base: String, token: String): String = "${normalizeBase(base)}/mcp/$token"
}
