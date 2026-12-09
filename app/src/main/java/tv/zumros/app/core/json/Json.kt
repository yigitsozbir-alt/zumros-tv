package tv.zumros.app.core.json

import java.io.StringReader

/**
 * JSON text to and from the values [JsonReader] produces: `Map<String, Any?>`, `List<Any?>`,
 * `String`, `null`, and, when writing, also numbers and booleans. Reading gives numbers and
 * booleans as their literal text, so the typed accessors below read them back.
 */
internal object Json {

    /** Lists and maps up to [maxMembers] entries; a synced lineup holds one entry per channel. */
    fun parse(text: String, maxMembers: Int = JsonReader.MAX_MEMBERS, maxStringLength: Int = JsonReader.MAX_STRING_LENGTH): Any? =
        JsonReader(StringReader(text), maxMembers, maxStringLength).readValue()

    fun write(value: Any?): String = StringBuilder().also { append(it, value) }.toString()

    fun append(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> appendString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Int, is Long, is Short, is Byte -> out.append(value.toString())
            is Double -> {
                require(value.isFinite()) { "not a JSON number" }
                out.append(value.toString())
            }
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((name, member) in value) {
                    if (!first) out.append(',')
                    first = false
                    appendString(out, name as String)
                    out.append(':')
                    append(out, member)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (element in value) {
                    if (!first) out.append(',')
                    first = false
                    append(out, element)
                }
                out.append(']')
            }
            else -> throw IllegalArgumentException("not a JSON value: ${value::class.java.simpleName}")
        }
    }

    private fun appendString(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' || c == ' ' || c == ' ' -> out.append("\\u").append(String.format("%04x", c.code))
                else -> out.append(c)
            }
        }
        out.append('"')
    }
}

@Suppress("UNCHECKED_CAST")
internal fun Any?.asObject(): Map<String, Any?>? = this as? Map<String, Any?>

internal fun Any?.asList(): List<Any?>? = this as? List<Any?>

internal fun Map<String, Any?>.obj(name: String): Map<String, Any?>? = this[name].asObject()

internal fun Map<String, Any?>.list(name: String): List<Any?>? = this[name].asList()

internal fun Map<String, Any?>.string(name: String): String? = this[name] as? String

internal fun Map<String, Any?>.long(name: String): Long? = (this[name] as? String)?.toLongOrNull()

internal fun Map<String, Any?>.int(name: String): Int? = (this[name] as? String)?.toIntOrNull()

internal fun Map<String, Any?>.bool(name: String): Boolean? = when (this[name]) {
    "true" -> true
    "false" -> false
    else -> null
}
