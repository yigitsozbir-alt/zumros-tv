package tv.zumros.app.core.json

import java.io.BufferedReader
import java.io.Reader

internal class JsonFormatException(message: String) : Exception(message)

/**
 * A small, strict JSON reader with no dependency, for the Xtream Codes API and the app's own
 * backend. Values come back
 * as `Map<String, Any?>`, `List<Any?>`, `String` (numbers and booleans as their literal
 * text) or `null`. [forEachInArray] streams a top-level array, so a channel list of many
 * megabytes is read one element at a time instead of being held whole.
 */
internal class JsonReader(
    input: Reader,
    private val maxMembers: Int = MAX_MEMBERS,
    private val maxStringLength: Int = MAX_STRING_LENGTH,
) {
    private val reader = input as? BufferedReader ?: BufferedReader(input)
    private var peeked = NOTHING

    fun readValue(): Any? = readValue(depth = 0).also {
        if (nextNonSpace() != EOF) throw JsonFormatException("trailing content")
    }

    /** Calls [onElement] for each element of a top-level array; false if the document is not an array. */
    fun forEachInArray(onElement: (Any?) -> Unit): Boolean {
        if (nextNonSpace() != '['.code) return false
        if (peekNonSpace() == ']'.code) {
            read()
            return true
        }
        while (true) {
            onElement(readValue(depth = 1))
            when (nextNonSpace()) {
                ','.code -> continue
                ']'.code -> return true
                else -> throw JsonFormatException("expected , or ]")
            }
        }
    }

    private fun readValue(depth: Int): Any? {
        if (depth > MAX_DEPTH) throw JsonFormatException("nested too deeply")
        return when (val c = nextNonSpace()) {
            '{'.code -> readObject(depth)
            '['.code -> readArray(depth)
            '"'.code -> readString()
            EOF -> throw JsonFormatException("unexpected end")
            else -> readLiteral(c)
        }
    }

    private fun readObject(depth: Int): Map<String, Any?> {
        val members = LinkedHashMap<String, Any?>()
        if (peekNonSpace() == '}'.code) {
            read()
            return members
        }
        while (true) {
            if (nextNonSpace() != '"'.code) throw JsonFormatException("expected a name")
            val name = readString()
            if (nextNonSpace() != ':'.code) throw JsonFormatException("expected :")
            val value = readValue(depth + 1)
            if (members.size < maxMembers) members[name] = value
            when (nextNonSpace()) {
                ','.code -> continue
                '}'.code -> return members
                else -> throw JsonFormatException("expected , or }")
            }
        }
    }

    private fun readArray(depth: Int): List<Any?> {
        val elements = ArrayList<Any?>()
        if (peekNonSpace() == ']'.code) {
            read()
            return elements
        }
        while (true) {
            val value = readValue(depth + 1)
            if (elements.size < maxMembers) elements += value
            when (nextNonSpace()) {
                ','.code -> continue
                ']'.code -> return elements
                else -> throw JsonFormatException("expected , or ]")
            }
        }
    }

    /** After the opening quote. Strings longer than [maxStringLength] are cut, not rejected. */
    private fun readString(): String {
        val text = StringBuilder()
        while (true) {
            val c = read()
            val decoded = when (c) {
                EOF -> throw JsonFormatException("unterminated string")
                '"'.code -> return text.toString()
                '\\'.code -> readEscape()
                else -> c.toChar()
            }
            if (text.length < maxStringLength) text.append(decoded)
        }
    }

    private fun readEscape(): Char = when (val c = read()) {
        '"'.code, '\\'.code, '/'.code -> c.toChar()
        'b'.code -> '\b'
        'f'.code -> '\u000C'
        'n'.code -> '\n'
        'r'.code -> '\r'
        't'.code -> '\t'
        'u'.code -> {
            var code = 0
            repeat(4) {
                val digit = Character.digit(read(), HEX_RADIX)
                if (digit < 0) throw JsonFormatException("bad unicode escape")
                code = code * HEX_RADIX + digit
            }
            code.toChar()
        }
        else -> throw JsonFormatException("bad escape")
    }

    private fun readLiteral(first: Int): String? {
        val text = StringBuilder().append(first.toChar())
        while (true) {
            val c = peekChar()
            if (c == EOF || !(c.toChar().isLetterOrDigit() || c == '-'.code || c == '+'.code || c == '.'.code)) break
            if (text.length > MAX_LITERAL_LENGTH) throw JsonFormatException("literal too long")
            text.append(read().toChar())
        }
        return when (val literal = text.toString()) {
            "null" -> null
            "true", "false" -> literal
            else -> if (NUMBER.matches(literal)) literal else throw JsonFormatException("unexpected literal")
        }
    }

    private fun read(): Int {
        if (peeked != NOTHING) return peeked.also { peeked = NOTHING }
        return reader.read()
    }

    private fun peekChar(): Int {
        if (peeked == NOTHING) peeked = reader.read()
        return peeked
    }

    private fun nextNonSpace(): Int {
        while (true) {
            val c = read()
            if (c != ' '.code && c != '\t'.code && c != '\n'.code && c != '\r'.code && c != BYTE_ORDER_MARK) return c
        }
    }

    private fun peekNonSpace(): Int = nextNonSpace().also { peeked = it }

    companion object {
        const val MAX_STRING_LENGTH = 4_096
        private const val MAX_DEPTH = 32
        const val MAX_MEMBERS = 10_000
        private const val MAX_LITERAL_LENGTH = 64
        private const val HEX_RADIX = 16
        private const val EOF = -1
        private const val NOTHING = -2
        private const val BYTE_ORDER_MARK = 0xFEFF
        private val NUMBER = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")
    }
}
