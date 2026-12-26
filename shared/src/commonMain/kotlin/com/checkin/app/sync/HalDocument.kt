package com.checkin.app.sync

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/** One HAL link: an `href`, which is a URI template when [templated]. */
data class HalLink(val href: String, val templated: Boolean = false)

/**
 * A HAL representation (`application/hal+json`): its own members, its `_links` keyed by relation,
 * and the resources it carries in `_embedded`. Relations written with a CURIE (`sync:account`) are
 * expanded through the document's `curies`, so callers ask by the full relation URI
 * ([SyncRelations]) and never depend on the prefix. An embedded resource without CURIEs of its own
 * uses its parent's.
 *
 * A link's `href` is as the server sent it, often relative; the app resolves it against the URI of
 * the response it came in, which this pure code does not know.
 */
class HalDocument private constructor(val json: JsonObject, private val curies: Map<String, String>) {

    private val links: Map<String, List<HalLink>> = (json["_links"] as? JsonObject).orEmpty()
        .filterKeys { it != "curies" }
        .entries
        .associate { (rel, value) -> expand(rel) to linksOf(value) }

    /** The first link for [rel], or null when the document does not carry it: the operation is not allowed now. */
    fun link(rel: String): HalLink? = links[rel]?.firstOrNull()

    fun has(rel: String): Boolean = link(rel) != null

    /** Every relation this document links, expanded. */
    val relations: Set<String> get() = links.keys

    /** The resources embedded under [rel], each a document of its own. */
    fun embedded(rel: String): List<HalDocument> {
        val embedded = json["_embedded"] as? JsonObject ?: return emptyList()
        val value = embedded.entries.firstOrNull { expand(it.key) == rel }?.value ?: return emptyList()
        val objects = when (value) {
            is JsonArray -> value.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(value)
            else -> emptyList()
        }
        return objects.map { of(it, curies) }
    }

    fun string(name: String): String? = (json[name] as? JsonPrimitive)?.takeIf { it.isString }?.content

    fun long(name: String): Long? = (json[name] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    fun boolean(name: String): Boolean? = (json[name] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun expand(rel: String): String {
        val colon = rel.indexOf(':')
        if (colon <= 0 || rel.startsWith("http")) return rel
        val template = curies[rel.substring(0, colon)] ?: return rel
        // A CURIE template the contract does not use leaves the relation as written, which matches nothing.
        return runCatching { UriTemplate.expand(template, mapOf("rel" to rel.substring(colon + 1))) }.getOrDefault(rel)
    }

    companion object {
        private val parser = Json { ignoreUnknownKeys = true }

        /** Decodes [text]; throws [IllegalArgumentException] when it is not a JSON object. */
        @Throws(IllegalArgumentException::class)
        fun parse(text: String): HalDocument {
            val element = try {
                parser.parseToJsonElement(text)
            } catch (e: SerializationException) {
                throw IllegalArgumentException("not JSON: ${e.message}", e)
            }
            val obj = element as? JsonObject ?: throw IllegalArgumentException("a representation is an object")
            return of(obj, emptyMap())
        }

        private fun of(obj: JsonObject, inherited: Map<String, String>): HalDocument {
            val own = ((obj["_links"] as? JsonObject)?.get("curies")).let(::curiesOf)
            return HalDocument(obj, inherited + own)
        }

        private fun curiesOf(value: JsonElement?): Map<String, String> {
            val items = when (value) {
                is JsonArray -> value.mapNotNull { it as? JsonObject }
                is JsonObject -> listOf(value)
                else -> emptyList()
            }
            return items.mapNotNull { curie ->
                val name = (curie["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val href = (curie["href"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                name to href
            }.toMap()
        }

        private fun linksOf(value: JsonElement): List<HalLink> {
            val items = when (value) {
                is JsonArray -> value.mapNotNull { it as? JsonObject }
                is JsonObject -> listOf(value)
                else -> emptyList()
            }
            return items.mapNotNull { link ->
                val href = (link["href"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                HalLink(href, (link["templated"] as? JsonPrimitive)?.booleanOrNull == true)
            }
        }
    }
}
