package dev.phonemcp.core.jsonrpc

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Standard JSON-RPC 2.0 error codes plus the MCP specific ones. */
object JsonRpcErrors {
    const val PARSE_ERROR = -32700
    const val INVALID_REQUEST = -32600
    const val METHOD_NOT_FOUND = -32601
    const val INVALID_PARAMS = -32602
    const val INTERNAL_ERROR = -32603

    /** MCP: the requested resource does not exist. */
    const val RESOURCE_NOT_FOUND = -32002
}

/** Thrown by method handlers to produce a JSON-RPC error response. */
class JsonRpcException(
    val code: Int,
    override val message: String,
    val data: JsonElement? = null,
) : Exception(message)

/** A parsed, validated incoming JSON-RPC message. */
sealed interface IncomingMessage {
    /** A call that expects a response. [id] is a string or number primitive. */
    data class Request(val id: JsonPrimitive, val method: String, val params: JsonObject) : IncomingMessage

    /** A one-way message; no response must be sent. */
    data class Notification(val method: String, val params: JsonObject) : IncomingMessage

    /** A response to a server-initiated request. This server never sends any, so these are ignored. */
    data class Response(val id: JsonElement) : IncomingMessage

    /** Structurally invalid message; [id] is echoed back when it could be recovered. */
    data class Invalid(val id: JsonElement, val error: JsonRpcException) : IncomingMessage
}

object JsonRpc {
    const val VERSION = "2.0"

    fun parse(element: JsonElement): IncomingMessage {
        val obj = element as? JsonObject
            ?: return IncomingMessage.Invalid(JsonNull, JsonRpcException(JsonRpcErrors.INVALID_REQUEST, "Message must be a JSON object"))

        val rawId = obj["id"]
        val id: JsonPrimitive? = when (rawId) {
            null, is JsonNull -> null
            is JsonPrimitive -> rawId
            else -> return IncomingMessage.Invalid(JsonNull, JsonRpcException(JsonRpcErrors.INVALID_REQUEST, "id must be a string or number"))
        }

        if ((obj["jsonrpc"] as? JsonPrimitive)?.content != VERSION) {
            return IncomingMessage.Invalid(id ?: JsonNull, JsonRpcException(JsonRpcErrors.INVALID_REQUEST, "jsonrpc must be \"2.0\""))
        }

        val methodElement = obj["method"]
        if (methodElement == null) {
            // No method: this is a response (result or error) to a server request.
            return if (id != null && ("result" in obj || "error" in obj)) {
                IncomingMessage.Response(id)
            } else {
                IncomingMessage.Invalid(id ?: JsonNull, JsonRpcException(JsonRpcErrors.INVALID_REQUEST, "Missing method"))
            }
        }
        val method = (methodElement as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return IncomingMessage.Invalid(id ?: JsonNull, JsonRpcException(JsonRpcErrors.INVALID_REQUEST, "method must be a string"))

        val params = when (val p = obj["params"]) {
            null, is JsonNull -> JsonObject(emptyMap())
            is JsonObject -> p
            is JsonArray -> return IncomingMessage.Invalid(
                id ?: JsonNull,
                JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "params must be an object"),
            )
            else -> return IncomingMessage.Invalid(id ?: JsonNull, JsonRpcException(JsonRpcErrors.INVALID_PARAMS, "params must be an object"))
        }

        return if (id == null) IncomingMessage.Notification(method, params) else IncomingMessage.Request(id, method, params)
    }

    fun result(id: JsonElement, result: JsonElement): JsonObject = buildJsonObject {
        put("jsonrpc", VERSION)
        put("id", id)
        put("result", result)
    }

    fun error(id: JsonElement, code: Int, message: String, data: JsonElement? = null): JsonObject = buildJsonObject {
        put("jsonrpc", VERSION)
        put("id", id)
        put("error", buildJsonObject {
            put("code", code)
            put("message", message)
            if (data != null) put("data", data)
        })
    }

    fun error(id: JsonElement, exception: JsonRpcException): JsonObject =
        error(id, exception.code, exception.message, exception.data)
}
