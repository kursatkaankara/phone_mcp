package dev.phonemcp.core.schema

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Small builder for the JSON Schema objects used as tool input schemas.
 *
 * ```
 * objectSchema {
 *     string("query", "Text to search for", required = true)
 *     integer("limit", "Maximum results", minimum = 1, maximum = 100, default = 20)
 * }
 * ```
 */
class ObjectSchemaBuilder {
    private val properties = LinkedHashMap<String, JsonObject>()
    private val required = mutableListOf<String>()

    fun string(
        name: String,
        description: String,
        required: Boolean = false,
        enum: List<String>? = null,
        default: String? = null,
        maxLength: Int? = null,
    ) = property(name, required, buildJsonObject {
        put("type", "string")
        put("description", description)
        if (enum != null) put("enum", buildJsonArray { enum.forEach { add(JsonPrimitive(it)) } })
        if (default != null) put("default", default)
        if (maxLength != null) put("maxLength", maxLength)
    })

    fun integer(
        name: String,
        description: String,
        required: Boolean = false,
        minimum: Long? = null,
        maximum: Long? = null,
        default: Long? = null,
    ) = property(name, required, buildJsonObject {
        put("type", "integer")
        put("description", description)
        if (minimum != null) put("minimum", minimum)
        if (maximum != null) put("maximum", maximum)
        if (default != null) put("default", default)
    })

    fun boolean(
        name: String,
        description: String,
        required: Boolean = false,
        default: Boolean? = null,
    ) = property(name, required, buildJsonObject {
        put("type", "boolean")
        put("description", description)
        if (default != null) put("default", default)
    })

    /** Adds a property with a hand written schema. */
    fun property(name: String, required: Boolean, schema: JsonObject) {
        require(name !in properties) { "Duplicate property '$name'" }
        properties[name] = schema
        if (required) this.required += name
    }

    fun build(): JsonObject = buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(properties))
        if (required.isNotEmpty()) put("required", buildJsonArray { required.forEach { add(JsonPrimitive(it)) } })
    }
}

fun objectSchema(block: ObjectSchemaBuilder.() -> Unit = {}): JsonObject = ObjectSchemaBuilder().apply(block).build()
