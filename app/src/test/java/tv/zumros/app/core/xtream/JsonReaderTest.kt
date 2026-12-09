package tv.zumros.app.core.xtream

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader

class JsonReaderTest {

    private fun read(json: String): Any? = JsonReader(StringReader(json)).readValue()

    @Test
    fun `reads objects, arrays and scalars, with numbers and booleans as text`() {
        val value = read("""{"a": 1, "b": [true, null, -2.5e3], "c": {"d": "x"}, "e": false}""")

        assertEquals(
            mapOf("a" to "1", "b" to listOf("true", null, "-2.5e3"), "c" to mapOf("d" to "x"), "e" to "false"),
            value,
        )
    }

    @Test
    fun `decodes string escapes`() {
        assertEquals("a\"b\\c/d\ne\tf ç", read(""""a\"b\\c\/d\ne\tf ç""""))
    }

    @Test
    fun `skips a byte order mark and surrounding whitespace`() {
        assertEquals(emptyMap<String, Any?>(), read("﻿ \r\n {} "))
    }

    @Test
    fun `malformed documents are rejected`() {
        listOf("", "{", """{"a" 1}""", "[1 2]", """{"a": tru}""", "<html>", """"unterminated""", "[01x]").forEach { json ->
            assertThrows("for $json", JsonFormatException::class.java) { read(json) }
        }
    }

    @Test
    fun `deep nesting is refused instead of overflowing the stack`() {
        assertThrows(JsonFormatException::class.java) { read("[".repeat(10_000) + "]".repeat(10_000)) }
    }

    @Test
    fun `very long strings are cut to the limit`() {
        val value = read("\"" + "x".repeat(JsonReader.MAX_STRING_LENGTH + 100) + "\"") as String

        assertEquals(JsonReader.MAX_STRING_LENGTH, value.length)
    }

    @Test
    fun `streams the elements of a top-level array one at a time`() {
        val seen = mutableListOf<Any?>()

        val isArray = JsonReader(StringReader("""[{"id": "1"}, {"id": 2}, []]""")).forEachInArray { seen += it }

        assertTrue(isArray)
        assertEquals(listOf(mapOf("id" to "1"), mapOf("id" to "2"), emptyList<Any?>()), seen)
    }

    @Test
    fun `a document that is not an array is reported, not streamed`() {
        assertFalse(JsonReader(StringReader("""{"user_info": {"auth": 0}}""")).forEachInArray { error("not called") })
        assertTrue(JsonReader(StringReader(" [ ] ")).forEachInArray { error("not called") })
    }
}
