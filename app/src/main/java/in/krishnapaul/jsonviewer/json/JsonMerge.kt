package `in`.krishnapaul.jsonviewer.json

/** What to do when both documents have a different value at the same place. */
enum class ConflictPolicy { INCOMING_WINS, CURRENT_WINS }

/** How two arrays at the same place are combined. */
enum class ArrayPolicy { REPLACE, APPEND, APPEND_UNIQUE, BY_INDEX }

data class MergeOptions(
    val conflict: ConflictPolicy = ConflictPolicy.INCOMING_WINS,
    val arrays: ArrayPolicy = ArrayPolicy.REPLACE,
    /** When true, a `null` in the incoming document removes that key (RFC 7386 merge patch). */
    val nullRemoves: Boolean = false,
)

enum class ChangeKind { ADDED, REPLACED, KEPT, REMOVED }

data class MergeChange(val path: String, val kind: ChangeKind)

class MergeReport {
    val changes = ArrayList<MergeChange>()
    val counts = IntArray(ChangeKind.entries.size)

    fun count(kind: ChangeKind): Int = counts[kind.ordinal]

    internal fun add(path: String, kind: ChangeKind) {
        counts[kind.ordinal]++
        if (changes.size < MAX_LISTED) changes.add(MergeChange(path, kind))
    }

    companion object {
        const val MAX_LISTED = 2000
    }
}

object JsonMerge {
    /**
     * Deep-merges [incoming] into [base]. Objects are merged key by key, keeping
     * the base's key order and appending new keys; arrays follow
     * [MergeOptions.arrays]; anything else that differs is a conflict settled by
     * [MergeOptions.conflict]. Every difference is recorded in [report].
     */
    fun merge(
        base: JsonValue,
        incoming: JsonValue,
        options: MergeOptions,
        report: MergeReport = MergeReport(),
    ): JsonValue = merge(base, incoming, options, report, "$")

    private fun merge(base: JsonValue, incoming: JsonValue, o: MergeOptions, report: MergeReport, path: String): JsonValue {
        if (base is JObject && incoming is JObject) return mergeObjects(base, incoming, o, report, path)
        if (base is JArray && incoming is JArray && o.arrays != ArrayPolicy.REPLACE) {
            return mergeArrays(base, incoming, o, report, path)
        }
        if (base == incoming) return base
        return if (o.conflict == ConflictPolicy.INCOMING_WINS) {
            report.add(path, ChangeKind.REPLACED)
            incoming
        } else {
            report.add(path, ChangeKind.KEPT)
            base
        }
    }

    private fun mergeObjects(base: JObject, incoming: JObject, o: MergeOptions, report: MergeReport, path: String): JsonValue {
        val incomingByKey = LinkedHashMap<String, JsonValue>()
        for ((k, v) in incoming.entries) incomingByKey[k] = v
        val result = ArrayList<Pair<String, JsonValue>>(base.entries.size + incomingByKey.size)
        val seen = HashSet<String>()
        for ((key, value) in base.entries) {
            seen.add(key)
            val other = incomingByKey[key]
            val childPath = path + pathSegment(key)
            when {
                other == null -> result.add(key to value)
                o.nullRemoves && other == JNull -> report.add(childPath, ChangeKind.REMOVED)
                else -> result.add(key to merge(value, other, o, report, childPath))
            }
        }
        for ((key, value) in incomingByKey) {
            if (key in seen) continue
            if (o.nullRemoves && value == JNull) continue
            report.add(path + pathSegment(key), ChangeKind.ADDED)
            result.add(key to value)
        }
        return JObject(result)
    }

    private fun mergeArrays(base: JArray, incoming: JArray, o: MergeOptions, report: MergeReport, path: String): JsonValue {
        val result = ArrayList<JsonValue>(base.items.size + incoming.items.size)
        when (o.arrays) {
            ArrayPolicy.APPEND -> {
                result.addAll(base.items)
                incoming.items.forEach {
                    report.add("$path[${result.size}]", ChangeKind.ADDED)
                    result.add(it)
                }
            }
            ArrayPolicy.APPEND_UNIQUE -> {
                result.addAll(base.items)
                val present = HashSet(base.items)
                incoming.items.forEach {
                    if (present.add(it)) {
                        report.add("$path[${result.size}]", ChangeKind.ADDED)
                        result.add(it)
                    }
                }
            }
            ArrayPolicy.BY_INDEX -> {
                val shared = minOf(base.items.size, incoming.items.size)
                for (i in 0 until shared) result.add(merge(base.items[i], incoming.items[i], o, report, "$path[$i]"))
                for (i in shared until base.items.size) result.add(base.items[i])
                for (i in shared until incoming.items.size) {
                    report.add("$path[$i]", ChangeKind.ADDED)
                    result.add(incoming.items[i])
                }
            }
            ArrayPolicy.REPLACE -> error("handled by the caller")
        }
        return JArray(result)
    }
}
