package `in`.krishnapaul.jsonviewer

import `in`.krishnapaul.jsonviewer.json.ArrayPolicy
import `in`.krishnapaul.jsonviewer.json.ChangeKind
import `in`.krishnapaul.jsonviewer.json.ConflictPolicy
import `in`.krishnapaul.jsonviewer.json.JArray
import `in`.krishnapaul.jsonviewer.json.JNumber
import `in`.krishnapaul.jsonviewer.json.JObject
import `in`.krishnapaul.jsonviewer.json.JString
import `in`.krishnapaul.jsonviewer.json.Json
import `in`.krishnapaul.jsonviewer.json.JsonLexer
import `in`.krishnapaul.jsonviewer.json.JsonMerge
import `in`.krishnapaul.jsonviewer.json.JsonParseException
import `in`.krishnapaul.jsonviewer.json.MergeOptions
import `in`.krishnapaul.jsonviewer.json.MergeReport
import `in`.krishnapaul.jsonviewer.json.TextIndex
import `in`.krishnapaul.jsonviewer.json.appendChild
import `in`.krishnapaul.jsonviewer.json.at
import `in`.krishnapaul.jsonviewer.json.duplicateAt
import `in`.krishnapaul.jsonviewer.json.findInText
import `in`.krishnapaul.jsonviewer.json.findInTree
import `in`.krishnapaul.jsonviewer.json.pathString
import `in`.krishnapaul.jsonviewer.json.removeAt
import `in`.krishnapaul.jsonviewer.json.renameKeyAt
import `in`.krishnapaul.jsonviewer.json.replaceAt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class JsonTest {
    private fun min(text: String) = Json.write(Json.parse(text), 0)

    @Test
    fun roundTripKeepsOrderNumbersAndEscapes() {
        val text = """{"z":1,"a":[1.50,-0,1e+10,12345678901234567890123],"s":"q\"\\\né\u0001😀","t":true,"f":false,"n":null,"e":{},"l":[]}"""
        assertEquals(
            """{"z":1,"a":[1.50,-0,1e+10,12345678901234567890123],"s":"q\"\\\né\u0001😀","t":true,"f":false,"n":null,"e":{},"l":[]}""",
            min(text),
        )
    }

    @Test
    fun prettyPrintIsStable() {
        val pretty = Json.write(Json.parse("""{"a":{"b":[1,{"c":null}]},"d":[]}"""), 2)
        assertEquals(
            "{\n  \"a\": {\n    \"b\": [\n      1,\n      {\n        \"c\": null\n      }\n    ]\n  },\n  \"d\": []\n}",
            pretty,
        )
        assertEquals(pretty, Json.write(Json.parse(pretty), 2))
    }

    @Test
    fun surrogatePairEscapesDecode() {
        assertEquals(JString("😀"), Json.parse("\"\\ud83d\\ude00\""))
    }

    @Test
    fun rejectsInvalidDocumentsWithOffsets() {
        val cases = mapOf(
            "" to 0,
            "{\"a\":1,}" to 7,
            "[1,]" to 3,
            "{\"a\" 1}" to 5,
            "[1 2]" to 3,
            "01" to 0,
            "1." to 2,
            "\"abc" to 0,
            "{'a':1}" to 1,
            "[1] x" to 4,
            "tru" to 0,
            "\"a\tb\"" to 2,
            "{\"a\":" to 5,
        )
        for ((text, offset) in cases) {
            try {
                Json.parse(text)
                fail("Expected a parse error for: $text")
            } catch (e: JsonParseException) {
                assertEquals("offset for: $text", offset, e.offset)
            }
        }
    }

    @Test
    fun deepNestingFailsCleanly() {
        val deep = "[".repeat(5000) + "]".repeat(5000)
        try {
            Json.parse(deep)
            fail("Expected a depth error")
        } catch (e: JsonParseException) {
            assertTrue(e.message!!.contains("deeper"))
        }
    }

    @Test
    fun numberValidation() {
        listOf("0", "-0", "12", "1.5", "1e9", "-1.2E-3").forEach { assertTrue(it, Json.isValidNumber(it)) }
        listOf("", "-", "01", "1.", ".5", "1e", "0x1", "1 ", "NaN").forEach { assertFalse(it, Json.isValidNumber(it)) }
    }

    @Test
    fun pathEdits() {
        val root = Json.parse("""{"users":[{"first name":"A","age":1},{"first name":"B"}],"ok":true}""")
        assertEquals("$.users[1][\"first name\"]", root.pathString(listOf(0, 1, 0)))
        assertEquals(JString("B"), root.at(listOf(0, 1, 0)))
        assertNull(root.at(listOf(5)))

        assertEquals(
            """{"users":[{"first name":"A","age":2},{"first name":"B"}],"ok":true}""",
            Json.write(root.replaceAt(listOf(0, 0, 1), JNumber("2")), 0),
        )
        assertEquals(
            """{"users":[{"first name":"B"}],"ok":true}""",
            Json.write(root.removeAt(listOf(0, 0)), 0),
        )
        assertEquals(
            """{"people":[{"first name":"A","age":1},{"first name":"B"}],"ok":true}""",
            Json.write(root.renameKeyAt(listOf(0), "people"), 0),
        )
        assertEquals(
            """{"users":[{"first name":"A","age":1},{"first name":"B","x":null}],"ok":true}""",
            Json.write(root.appendChild(listOf(0, 1), "x", Json.parse("null")), 0),
        )
        assertEquals(
            """{"users":[{"first name":"A","age":1},{"first name":"B"}],"ok":true,"ok_copy":true}""",
            Json.write(root.duplicateAt(listOf(1)), 0),
        )
        // The original is untouched.
        assertEquals(JNumber("1"), root.at(listOf(0, 0, 1)))
    }

    private fun merge(base: String, incoming: String, options: MergeOptions = MergeOptions(), report: MergeReport = MergeReport()) =
        Json.write(JsonMerge.merge(Json.parse(base), Json.parse(incoming), options, report), 0)

    @Test
    fun mergeObjectsDeeply() {
        val report = MergeReport()
        assertEquals(
            """{"a":1,"b":{"c":9,"d":3,"e":4},"f":5}""",
            merge("""{"a":1,"b":{"c":2,"d":3}}""", """{"b":{"c":9,"e":4},"f":5}""", report = report),
        )
        assertEquals(1, report.count(ChangeKind.REPLACED))
        assertEquals(2, report.count(ChangeKind.ADDED))
        assertEquals(listOf("$.b.c", "$.b.e", "$.f"), report.changes.map { it.path })
    }

    @Test
    fun mergeKeepCurrent() {
        val report = MergeReport()
        assertEquals(
            """{"a":1,"b":[1],"c":3}""",
            merge("""{"a":1,"b":[1]}""", """{"a":2,"b":{"x":1},"c":3}""", MergeOptions(conflict = ConflictPolicy.CURRENT_WINS), report),
        )
        assertEquals(2, report.count(ChangeKind.KEPT))
        assertEquals(1, report.count(ChangeKind.ADDED))
    }

    @Test
    fun mergeArrayPolicies() {
        val base = """{"a":[1,2,{"x":1}]}"""
        val incoming = """{"a":[2,3,{"y":2},4]}"""
        assertEquals("""{"a":[2,3,{"y":2},4]}""", merge(base, incoming))
        assertEquals("""{"a":[1,2,{"x":1},2,3,{"y":2},4]}""", merge(base, incoming, MergeOptions(arrays = ArrayPolicy.APPEND)))
        assertEquals("""{"a":[1,2,{"x":1},3,{"y":2},4]}""", merge(base, incoming, MergeOptions(arrays = ArrayPolicy.APPEND_UNIQUE)))
        assertEquals("""{"a":[2,3,{"x":1,"y":2},4]}""", merge(base, incoming, MergeOptions(arrays = ArrayPolicy.BY_INDEX)))
    }

    @Test
    fun mergeNullRemoves() {
        val report = MergeReport()
        assertEquals("""{"b":2}""", merge("""{"a":1,"b":2}""", """{"a":null,"zz":null}""", MergeOptions(nullRemoves = true), report))
        assertEquals(1, report.count(ChangeKind.REMOVED))
        assertEquals("""{"a":null,"b":2,"zz":null}""", merge("""{"a":1,"b":2}""", """{"a":null,"zz":null}"""))
    }

    @Test
    fun mergeIdenticalReportsNothing() {
        val report = MergeReport()
        val text = """{"a":[1,{"b":2}],"c":"x"}"""
        assertEquals(text, merge(text, text, report = report))
        assertEquals(0, report.counts.sum())
    }

    @Test
    fun textIndexLines() {
        val index = TextIndex("{\r\n  \"a\": 1\n}\n")
        assertEquals(4, index.size)
        assertEquals(4, index.lineCount)
        assertEquals("{", index.text.substring(index.start(0), index.end(0)))
        assertEquals("  \"a\": 1", index.text.substring(index.start(1), index.end(1)))
        assertEquals(2, index.lineNumber(1))
        assertEquals("", index.text.substring(index.start(3), index.end(3)))
        assertEquals(1, index.segmentAt(5))
        assertEquals(0, index.segmentAt(0))
        assertEquals(3, index.segmentAt(index.text.length))
        assertEquals(1, TextIndex("").size)
    }

    @Test
    fun textIndexSplitsLongLinesWithoutLosingText() {
        val items = (0 until 3000).joinToString(",") { "{\"id\":$it,\"name\":\"item, number $it\"}" }
        val longString = "\"" + "x\\\"y😀".repeat(3000) + "\""
        val text = "[$items,$longString]\nnext"
        val index = TextIndex(text)
        assertTrue(index.size > 10)
        val rebuilt = StringBuilder()
        for (i in 0 until index.size) {
            val segment = text.substring(index.start(i), index.end(i))
            assertTrue(segment.length <= TextIndex.HARD_LIMIT + 1)
            assertFalse(segment.isNotEmpty() && Character.isHighSurrogate(segment.last()))
            if (i > 0 && index.lineNumber(i) > 0) rebuilt.append('\n')
            rebuilt.append(segment)
            if (i > 0) assertEquals(index.end(i - 1) + (if (index.lineNumber(i) > 0) 1 else 0), index.start(i))
        }
        assertEquals(text, rebuilt.toString())
        assertEquals(1, index.lineNumber(0))
        assertEquals(0, index.lineNumber(1))
        assertEquals(2, index.lineNumber(index.size - 1))
        // Soft breaks never land inside a string; only the one huge string is cut hard.
        val cutInString = (0 until index.size).count { index.startsInString(it) }
        assertTrue(cutInString in 1..10)
    }

    @Test
    fun lexerClassifiesTokens() {
        val text = """{"key": "va\"lue", "n": -1.5e3, "b": true, "z": null}"""
        val tokens = ArrayList<Pair<Int, String>>()
        JsonLexer.lex(text, 0, text.length, false) { type, from, to -> tokens.add(type to text.substring(from, to)) }
        val words = tokens.filter { it.first != JsonLexer.PUNCTUATION }
        assertEquals(
            listOf(
                JsonLexer.KEY to "\"key\"", JsonLexer.STRING to "\"va\\\"lue\"",
                JsonLexer.KEY to "\"n\"", JsonLexer.NUMBER to "-1.5e3",
                JsonLexer.KEY to "\"b\"", JsonLexer.LITERAL to "true",
                JsonLexer.KEY to "\"z\"", JsonLexer.LITERAL to "null",
            ),
            words,
        )
        val continued = ArrayList<Pair<Int, String>>()
        val tail = """rest of string", 5"""
        JsonLexer.lex(tail, 0, tail.length, true) { type, from, to -> continued.add(type to tail.substring(from, to)) }
        assertEquals(JsonLexer.STRING to "rest of string\"", continued.first())
        assertEquals(JsonLexer.NUMBER to "5", continued.last())
    }

    @Test
    fun findInTextAndTree() {
        val text = """{"Name":"anna","tags":["Ann","b"],"n":42}"""
        assertEquals(listOf(9, 24), findInText(text, "ann", caseSensitive = false).toList())
        assertEquals(listOf(9), findInText(text, "ann", caseSensitive = true).toList())
        assertEquals(0, findInText(text, "", false).size)
        val root = Json.parse(text)
        assertEquals(listOf(listOf(0), listOf(1, 0)), findInTree(root, "ann", false))
        assertEquals(listOf(listOf(0)), findInTree(root, "name", false))
        assertEquals(emptyList<List<Int>>(), findInTree(root, "name", true))
        assertEquals(listOf(listOf(2)), findInTree(root, "42", false))
    }

    @Test
    fun flattenTreeFollowsExpansion() {
        val root = Json.parse("""{"a":{"b":[1,2]},"c":3}""") as JObject
        val collapsed = MainViewModel.flattenTree(root, emptySet())
        assertEquals(1, collapsed.size)
        val top = MainViewModel.flattenTree(root, setOf(emptyList()))
        assertEquals(listOf(emptyList(), listOf(0), listOf(1)), top.map { it.path })
        val all = MainViewModel.flattenTree(root, setOf(emptyList(), listOf(0), listOf(0, 0)))
        assertEquals(6, all.size)
        assertEquals(listOf(0, 1, 2, 3, 3, 1), all.map { it.depth })
        assertTrue(all[2].value is JArray)
        assertEquals(1, all[4].index)
    }

    @Test
    fun docReportsLineAndColumn() {
        val doc = Doc.build("{\n  \"a\": 1,\n  \"b\" 2\n}")
        assertNull(doc.root)
        assertEquals(3, doc.error!!.line)
        assertEquals(7, doc.error!!.column)
    }
}
