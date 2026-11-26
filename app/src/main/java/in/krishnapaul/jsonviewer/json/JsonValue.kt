package `in`.krishnapaul.jsonviewer.json

/**
 * An immutable JSON document tree.
 *
 * Objects keep their properties in file order (and keep duplicates), and
 * numbers keep the exact text they were written with, so opening and saving a
 * file never changes values the user did not touch.
 */
sealed interface JsonValue

data class JObject(val entries: List<Pair<String, JsonValue>>) : JsonValue {
    operator fun get(key: String): JsonValue? = entries.lastOrNull { it.first == key }?.second
}

data class JArray(val items: List<JsonValue>) : JsonValue

data class JString(val value: String) : JsonValue

data class JNumber(val raw: String) : JsonValue

data class JBool(val value: Boolean) : JsonValue

data object JNull : JsonValue

class JsonParseException(message: String, val offset: Int) : Exception(message)

object Json {
    const val MAX_DEPTH = 512

    /** Parses strict JSON (RFC 8259). Throws [JsonParseException] with the offset of the problem. */
    fun parse(text: String): JsonValue = Parser(text).parseDocument()

    /** Serializes [value]. [indent] is the number of spaces per level; 0 writes a single line. */
    fun write(value: JsonValue, indent: Int = 2): String {
        val sb = StringBuilder()
        write(sb, value, indent, 0)
        return sb.toString()
    }

    fun quote(s: String): String = StringBuilder(s.length + 2).also { quote(it, s) }.toString()

    fun isValidNumber(s: String): Boolean {
        if (s.isEmpty()) return false
        val p = Parser(s)
        return try {
            p.number()
            p.i == s.length
        } catch (e: JsonParseException) {
            false
        }
    }

    private fun write(sb: StringBuilder, v: JsonValue, indent: Int, level: Int) {
        when (v) {
            JNull -> sb.append("null")
            is JBool -> sb.append(if (v.value) "true" else "false")
            is JNumber -> sb.append(v.raw)
            is JString -> quote(sb, v.value)
            is JArray -> {
                if (v.items.isEmpty()) {
                    sb.append("[]")
                    return
                }
                sb.append('[')
                v.items.forEachIndexed { i, child ->
                    if (i > 0) sb.append(',')
                    newline(sb, indent, level + 1)
                    write(sb, child, indent, level + 1)
                }
                newline(sb, indent, level)
                sb.append(']')
            }
            is JObject -> {
                if (v.entries.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append('{')
                v.entries.forEachIndexed { i, (key, child) ->
                    if (i > 0) sb.append(',')
                    newline(sb, indent, level + 1)
                    quote(sb, key)
                    sb.append(if (indent > 0) ": " else ":")
                    write(sb, child, indent, level + 1)
                }
                newline(sb, indent, level)
                sb.append('}')
            }
        }
    }

    private fun newline(sb: StringBuilder, indent: Int, level: Int) {
        if (indent <= 0) return
        sb.append('\n')
        repeat(indent * level) { sb.append(' ') }
    }

    private fun quote(sb: StringBuilder, s: String) {
        sb.append('"')
        var runStart = 0
        for (i in s.indices) {
            val c = s[i]
            val escape: String? = when {
                c == '"' -> "\\\""
                c == '\\' -> "\\\\"
                c == '\n' -> "\\n"
                c == '\r' -> "\\r"
                c == '\t' -> "\\t"
                c == '\b' -> "\\b"
                c == '\u000C' -> "\\f"
                c < ' ' -> "\\u" + c.code.toString(16).padStart(4, '0')
                else -> null
            }
            if (escape != null) {
                sb.append(s, runStart, i).append(escape)
                runStart = i + 1
            }
        }
        sb.append(s, runStart, s.length).append('"')
    }

    private class Parser(private val s: String) {
        var i = 0

        fun parseDocument(): JsonValue {
            if (s.isNotEmpty() && s[0] == '﻿') i = 1
            ws()
            if (i >= s.length) fail("The document is empty")
            val v = value(0)
            ws()
            if (i < s.length) fail("Unexpected text after the end of the JSON value")
            return v
        }

        private fun fail(message: String, at: Int = i): Nothing =
            throw JsonParseException(message, at.coerceIn(0, s.length))

        private fun ws() {
            while (i < s.length) {
                val c = s[i]
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++ else break
            }
        }

        private fun value(depth: Int): JsonValue {
            if (depth > MAX_DEPTH) fail("Nesting is deeper than $MAX_DEPTH levels")
            if (i >= s.length) fail("Unexpected end of the document")
            val c = s[i]
            return when {
                c == '{' -> obj(depth)
                c == '[' -> arr(depth)
                c == '"' -> JString(string())
                c == 't' -> literal("true", JBool(true))
                c == 'f' -> literal("false", JBool(false))
                c == 'n' -> literal("null", JNull)
                c == '-' || c in '0'..'9' -> number()
                c == '\'' -> fail("Strings must use double quotes")
                c == '}' || c == ']' || c == ',' -> fail("Expected a value before '$c'")
                else -> fail("Unexpected character '$c'")
            }
        }

        private fun literal(word: String, value: JsonValue): JsonValue {
            if (!s.startsWith(word, i)) fail("Expected a value: text in double quotes, a number, an object, an array, true, false or null")
            i += word.length
            return value
        }

        private fun obj(depth: Int): JsonValue {
            val open = i
            i++
            ws()
            if (i < s.length && s[i] == '}') {
                i++
                return JObject(emptyList())
            }
            val entries = ArrayList<Pair<String, JsonValue>>()
            while (true) {
                ws()
                if (i >= s.length) fail("This object is never closed with '}'", open)
                if (s[i] != '"') {
                    fail(if (s[i] == '}') "Remove the trailing comma before '}'" else "Expected a property name in double quotes")
                }
                val key = string()
                ws()
                if (i >= s.length || s[i] != ':') fail("Expected ':' after the property name")
                i++
                ws()
                entries.add(key to value(depth + 1))
                ws()
                if (i >= s.length) fail("This object is never closed with '}'", open)
                when (s[i]) {
                    ',' -> i++
                    '}' -> {
                        i++
                        return JObject(entries)
                    }
                    else -> fail("Expected ',' or '}'")
                }
            }
        }

        private fun arr(depth: Int): JsonValue {
            val open = i
            i++
            ws()
            if (i < s.length && s[i] == ']') {
                i++
                return JArray(emptyList())
            }
            val items = ArrayList<JsonValue>()
            while (true) {
                ws()
                if (i >= s.length) fail("This array is never closed with ']'", open)
                if (s[i] == ']') fail("Remove the trailing comma before ']'")
                items.add(value(depth + 1))
                ws()
                if (i >= s.length) fail("This array is never closed with ']'", open)
                when (s[i]) {
                    ',' -> i++
                    ']' -> {
                        i++
                        return JArray(items)
                    }
                    else -> fail("Expected ',' or ']'")
                }
            }
        }

        private fun string(): String {
            val start = i
            i++
            var sb: StringBuilder? = null
            var runStart = i
            while (true) {
                if (i >= s.length) fail("This string is never closed with '\"'", start)
                val c = s[i]
                when {
                    c == '"' -> {
                        val built = sb
                        val result = if (built == null) s.substring(runStart, i) else built.append(s, runStart, i).toString()
                        i++
                        return result
                    }
                    c == '\\' -> {
                        var b = sb
                        if (b == null) {
                            b = StringBuilder()
                            sb = b
                        }
                        b.append(s, runStart, i)
                        i++
                        if (i >= s.length) fail("This string is never closed with '\"'", start)
                        when (s[i]) {
                            '"' -> b.append('"')
                            '\\' -> b.append('\\')
                            '/' -> b.append('/')
                            'b' -> b.append('\b')
                            'f' -> b.append('\u000C')
                            'n' -> b.append('\n')
                            'r' -> b.append('\r')
                            't' -> b.append('\t')
                            'u' -> {
                                if (i + 4 >= s.length) fail("Incomplete \\u escape")
                                var code = 0
                                for (k in 1..4) {
                                    val d = Character.digit(s[i + k], 16)
                                    if (d < 0) fail("Invalid \\u escape", i - 1)
                                    code = code * 16 + d
                                }
                                b.append(code.toChar())
                                i += 4
                            }
                            else -> fail("Invalid escape '\\${s[i]}'", i - 1)
                        }
                        i++
                        runStart = i
                    }
                    c < ' ' -> fail(
                        if (c == '\n' || c == '\r') "This string is never closed with '\"'"
                        else "Control characters in a string must be escaped"
                    )
                    else -> i++
                }
            }
        }

        fun number(): JsonValue {
            val start = i
            if (i < s.length && s[i] == '-') i++
            if (i >= s.length) fail("Invalid number", start)
            if (s[i] == '0') {
                i++
                if (i < s.length && s[i] in '0'..'9') fail("Numbers can't have leading zeros", start)
            } else if (s[i] in '1'..'9') {
                digits()
            } else {
                fail("Invalid number", start)
            }
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || s[i] !in '0'..'9') fail("Expected a digit after the decimal point")
                digits()
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') fail("Expected a digit in the exponent")
                digits()
            }
            return JNumber(s.substring(start, i))
        }

        private fun digits() {
            while (i < s.length && s[i] in '0'..'9') i++
        }
    }
}
