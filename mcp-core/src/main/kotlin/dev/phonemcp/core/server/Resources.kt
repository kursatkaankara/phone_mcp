package dev.phonemcp.core.server

import dev.phonemcp.core.protocol.GetPromptResult
import dev.phonemcp.core.protocol.PromptDescriptor
import dev.phonemcp.core.protocol.ResourceContents
import dev.phonemcp.core.protocol.ResourceDescriptor
import dev.phonemcp.core.protocol.ResourceTemplateDescriptor
import java.net.URLDecoder

/** A resource with a fixed URI. */
class Resource(
    val descriptor: ResourceDescriptor,
    val requiredPermissions: Set<String> = emptySet(),
    val read: suspend () -> List<ResourceContents>,
)

/** A parameterized resource, e.g. `messages://thread/{threadId}`. */
class ResourceTemplate(
    val descriptor: ResourceTemplateDescriptor,
    val requiredPermissions: Set<String> = emptySet(),
    val read: suspend (uri: String, params: Map<String, String>) -> List<ResourceContents>,
) {
    private val template = UriTemplate(descriptor.uriTemplate)

    fun match(uri: String): Map<String, String>? = template.match(uri)
}

/** A prompt template the user can pick in the client UI. */
class Prompt(
    val descriptor: PromptDescriptor,
    val get: suspend (arguments: Map<String, String>) -> GetPromptResult,
)

/** Minimal RFC 6570 level-1 matcher: `{name}` matches one non-empty path segment. */
class UriTemplate(template: String) {
    private val names = mutableListOf<String>()
    private val regex: Regex

    init {
        val pattern = StringBuilder("^")
        var index = 0
        val variable = Regex("\\{([A-Za-z0-9_]+)}")
        for (match in variable.findAll(template)) {
            pattern.append(Regex.escape(template.substring(index, match.range.first)))
            pattern.append("([^/?#]+)")
            names += match.groupValues[1]
            index = match.range.last + 1
        }
        pattern.append(Regex.escape(template.substring(index))).append("$")
        regex = Regex(pattern.toString())
    }

    fun match(uri: String): Map<String, String>? {
        val result = regex.matchEntire(uri) ?: return null
        return names.withIndex().associate { (i, name) ->
            name to URLDecoder.decode(result.groupValues[i + 1], Charsets.UTF_8.name())
        }
    }
}
