package dev.phonemcp.core

import kotlinx.serialization.json.Json

/** Shared JSON configuration used for every MCP payload. */
val McpJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}
