package `in`.krishnapaul.jsonviewer.json

/** A growable int array, to avoid boxing when indexing large documents. */
class IntList(capacity: Int = 16) {
    private var data = IntArray(capacity)
    var size = 0
        private set

    fun add(value: Int) {
        if (size == data.size) data = data.copyOf(maxOf(16, size * 2))
        data[size++] = value
    }

    fun toArray(): IntArray = data.copyOf(size)
}

/**
 * Splits a document into display segments so the text view can render any
 * file as a lazy list. A segment is normally one line; very long lines (for
 * example minified JSON) are cut into several segments, preferably after a
 * comma outside a string.
 */
class TextIndex(val text: String) {
    private val starts: IntArray
    private val ends: IntArray
    private val lineNumbers: IntArray
    private val inString: BooleanArray

    val size: Int get() = starts.size
    val lineCount: Int

    init {
        val s = IntList()
        val e = IntList()
        val ln = IntList()
        val str = IntList()
        var segStart = 0
        var line = 1
        var first = true
        var inStr = false
        var escaped = false
        var segInStr = false
        val n = text.length
        for (i in 0 until n) {
            val c = text[i]
            if (c == '\n') {
                val end = if (i > segStart && text[i - 1] == '\r') i - 1 else i
                if (first || end > segStart) {
                    s.add(segStart); e.add(end); ln.add(if (first) line else 0); str.add(if (segInStr) 1 else 0)
                }
                segStart = i + 1
                line++
                first = true
                inStr = false
                escaped = false
                segInStr = false
                continue
            }
            if (inStr) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inStr = false
            } else if (c == '"') {
                inStr = true
            }
            val length = i + 1 - segStart
            val soft = length >= SOFT_LIMIT && !inStr && c == ','
            val hard = length >= HARD_LIMIT && !escaped && !Character.isHighSurrogate(c)
            if (soft || hard) {
                s.add(segStart); e.add(i + 1); ln.add(if (first) line else 0); str.add(if (segInStr) 1 else 0)
                segStart = i + 1
                first = false
                segInStr = inStr
            }
        }
        if (first || segStart < n) {
            s.add(segStart); e.add(n); ln.add(if (first) line else 0); str.add(if (segInStr) 1 else 0)
        }
        starts = s.toArray()
        ends = e.toArray()
        lineNumbers = ln.toArray()
        val flags = str.toArray()
        inString = BooleanArray(flags.size) { flags[it] == 1 }
        lineCount = line
    }

    fun start(segment: Int): Int = starts[segment]
    fun end(segment: Int): Int = ends[segment]

    /** The 1-based line number, or 0 when the segment continues a long line. */
    fun lineNumber(segment: Int): Int = lineNumbers[segment]

    /** True when the segment begins in the middle of a string. */
    fun startsInString(segment: Int): Boolean = inString[segment]

    /** The segment that contains (or is closest before) the character at [offset]. */
    fun segmentAt(offset: Int): Int {
        var lo = 0
        var hi = starts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (starts[mid] <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    companion object {
        const val SOFT_LIMIT = 1500
        const val HARD_LIMIT = 6000
    }
}

/** Token scanner used for syntax colouring. It is forgiving: invalid JSON still gets coloured. */
object JsonLexer {
    const val KEY = 0
    const val STRING = 1
    const val NUMBER = 2
    const val LITERAL = 3
    const val PUNCTUATION = 4

    inline fun lex(
        s: CharSequence,
        start: Int,
        end: Int,
        startsInString: Boolean,
        emit: (type: Int, from: Int, to: Int) -> Unit,
    ) {
        var i = start
        if (startsInString) {
            val e = stringEnd(s, i, end)
            emit(STRING, i, e)
            i = e
        }
        while (i < end) {
            val c = s[i]
            when {
                c == '"' -> {
                    val e = stringEnd(s, i + 1, end)
                    var j = e
                    while (j < end && (s[j] == ' ' || s[j] == '\t')) j++
                    emit(if (j < end && s[j] == ':') KEY else STRING, i, e)
                    i = e
                }
                c == '-' || c in '0'..'9' -> {
                    var j = i + 1
                    while (j < end && (s[j] in '0'..'9' || s[j] == '.' || s[j] == 'e' || s[j] == 'E' || s[j] == '+' || s[j] == '-')) j++
                    emit(NUMBER, i, j)
                    i = j
                }
                c in 'a'..'z' -> {
                    var j = i + 1
                    while (j < end && s[j] in 'a'..'z') j++
                    emit(LITERAL, i, j)
                    i = j
                }
                c == '{' || c == '}' || c == '[' || c == ']' || c == ':' || c == ',' -> {
                    emit(PUNCTUATION, i, i + 1)
                    i++
                }
                else -> i++
            }
        }
    }

    /** Index just past the closing quote of a string whose content starts at [from]. */
    fun stringEnd(s: CharSequence, from: Int, end: Int): Int {
        var i = from
        while (i < end) {
            val c = s[i]
            if (c == '\\') i += 2
            else if (c == '"') return i + 1
            else if (c == '\n') return i
            else i++
        }
        return minOf(i, end)
    }
}

/** Offsets of every occurrence of [query] in [text], capped at [limit]. */
fun findInText(text: String, query: String, caseSensitive: Boolean, limit: Int = 20_000): IntArray {
    if (query.isEmpty()) return IntArray(0)
    val out = IntList()
    var i = text.indexOf(query, 0, !caseSensitive)
    while (i >= 0 && out.size < limit) {
        out.add(i)
        i = text.indexOf(query, i + query.length, !caseSensitive)
    }
    return out.toArray()
}

/** The text a scalar is searched (and shown) by; null for containers. */
fun JsonValue.scalarText(): String? = when (this) {
    is JString -> value
    is JNumber -> raw
    is JBool -> if (value) "true" else "false"
    JNull -> "null"
    else -> null
}

/** Paths of every node whose key or scalar value contains [query], in document order. */
fun findInTree(root: JsonValue, query: String, caseSensitive: Boolean, limit: Int = 5_000): List<NodePath> {
    if (query.isEmpty()) return emptyList()
    val out = ArrayList<NodePath>()
    val stack = ArrayList<Int>()
    fun visit(node: JsonValue, key: String?) {
        if (out.size >= limit) return
        val hit = (key != null && key.contains(query, !caseSensitive)) ||
            node.scalarText()?.contains(query, !caseSensitive) == true
        if (hit) out.add(stack.toList())
        when (node) {
            is JObject -> node.entries.forEachIndexed { i, (k, child) ->
                stack.add(i); visit(child, k); stack.removeAt(stack.size - 1)
            }
            is JArray -> node.items.forEachIndexed { i, child ->
                stack.add(i); visit(child, null); stack.removeAt(stack.size - 1)
            }
            else -> {}
        }
    }
    visit(root, null)
    return out
}
