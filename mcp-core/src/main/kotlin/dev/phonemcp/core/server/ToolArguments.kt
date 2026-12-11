package dev.phonemcp.core.server

import dev.phonemcp.core.util.TimeExpressions
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.ZoneId

/**
 * Typed, lenient access to tool call arguments.
 *
 * Models sometimes send numbers and booleans as strings, so both forms are accepted.
 * Invalid input raises [ToolException], which is reported back to the model.
 */
class ToolArguments(
    val raw: JsonObject,
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    fun has(name: String): Boolean = raw[name].let { it != null && it !is JsonNull }

    private fun primitive(name: String): JsonPrimitive? {
        val element = raw[name] ?: return null
        if (element is JsonNull) return null
        return element as? JsonPrimitive ?: throw ToolException("Argument '$name' must be a single value")
    }

    /** Returns the trimmed string, or null when absent or blank. */
    fun stringOrNull(name: String): String? = primitive(name)?.content?.trim()?.takeIf { it.isNotEmpty() }

    fun string(name: String): String = stringOrNull(name) ?: throw ToolException("Missing required argument '$name'")

    fun longOrNull(name: String): Long? {
        val p = primitive(name) ?: return null
        val text = p.content.trim()
        if (text.isEmpty()) return null
        return text.toLongOrNull() ?: text.toDoubleOrNull()?.toLong()
            ?: throw ToolException("Argument '$name' must be an integer, got '$text'")
    }

    /** Integer argument with a default, clamped to [min]..[max]. */
    fun int(name: String, default: Int, min: Int = Int.MIN_VALUE, max: Int = Int.MAX_VALUE): Int =
        (longOrNull(name) ?: default.toLong()).coerceIn(min.toLong(), max.toLong()).toInt()

    fun boolean(name: String, default: Boolean): Boolean {
        val p = primitive(name) ?: return default
        return when (p.content.trim().lowercase()) {
            "true", "1", "yes" -> true
            "false", "0", "no" -> false
            "" -> default
            else -> throw ToolException("Argument '$name' must be true or false")
        }
    }

    /** Parses a time expression (ISO-8601, date, relative duration like "2h", epoch millis). */
    fun timeOrNull(name: String): Instant? {
        val text = stringOrNull(name) ?: return null
        return try {
            TimeExpressions.parse(text, now(), zone())
        } catch (e: IllegalArgumentException) {
            throw ToolException("Argument '$name': ${e.message}")
        }
    }

    fun choice(name: String, allowed: Collection<String>, default: String): String {
        val value = stringOrNull(name)?.lowercase() ?: return default
        if (value !in allowed) throw ToolException("Argument '$name' must be one of ${allowed.joinToString()}")
        return value
    }
}
