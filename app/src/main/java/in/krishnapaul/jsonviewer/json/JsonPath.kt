package `in`.krishnapaul.jsonviewer.json

/**
 * Address of a node: the child index to follow at each level, starting at the
 * root. Indices (rather than keys) keep paths unambiguous when an object has
 * duplicate keys.
 */
typealias NodePath = List<Int>

val JsonValue.isContainer: Boolean get() = this is JObject || this is JArray

fun JsonValue.childCount(): Int = when (this) {
    is JObject -> entries.size
    is JArray -> items.size
    else -> 0
}

fun JsonValue.childAt(index: Int): JsonValue? = when (this) {
    is JObject -> entries.getOrNull(index)?.second
    is JArray -> items.getOrNull(index)
    else -> null
}

fun JsonValue.at(path: NodePath): JsonValue? {
    var node: JsonValue = this
    for (i in path) node = node.childAt(i) ?: return null
    return node
}

/** Returns a copy of the tree with the node at [path] replaced by `transform(node)`. */
fun JsonValue.updateAt(path: NodePath, depth: Int = 0, transform: (JsonValue) -> JsonValue): JsonValue {
    if (depth == path.size) return transform(this)
    val i = path[depth]
    return when (this) {
        is JObject -> {
            val (key, child) = entries[i]
            JObject(entries.toMutableList().also { it[i] = key to child.updateAt(path, depth + 1, transform) })
        }
        is JArray -> JArray(items.toMutableList().also { it[i] = items[i].updateAt(path, depth + 1, transform) })
        else -> throw IllegalArgumentException("Path does not exist")
    }
}

fun JsonValue.replaceAt(path: NodePath, value: JsonValue): JsonValue = updateAt(path) { value }

fun JsonValue.removeAt(path: NodePath): JsonValue {
    require(path.isNotEmpty()) { "The root can't be removed" }
    val index = path.last()
    return updateAt(path.dropLast(1)) { parent ->
        when (parent) {
            is JObject -> JObject(parent.entries.toMutableList().also { it.removeAt(index) })
            is JArray -> JArray(parent.items.toMutableList().also { it.removeAt(index) })
            else -> throw IllegalArgumentException("Path does not exist")
        }
    }
}

fun JsonValue.renameKeyAt(path: NodePath, newKey: String): JsonValue {
    require(path.isNotEmpty())
    val index = path.last()
    return updateAt(path.dropLast(1)) { parent ->
        require(parent is JObject) { "Only object properties have names" }
        JObject(parent.entries.toMutableList().also { it[index] = newKey to it[index].second })
    }
}

/** Appends a child to the container at [parentPath]. [key] is used when the parent is an object. */
fun JsonValue.appendChild(parentPath: NodePath, key: String?, value: JsonValue): JsonValue =
    updateAt(parentPath) { parent ->
        when (parent) {
            is JObject -> JObject(parent.entries + ((key ?: "") to value))
            is JArray -> JArray(parent.items + value)
            else -> throw IllegalArgumentException("Only objects and arrays can have children")
        }
    }

/** Inserts a copy of the node at [path] right after it. Object keys get a "_copy" suffix. */
fun JsonValue.duplicateAt(path: NodePath): JsonValue {
    require(path.isNotEmpty())
    val index = path.last()
    return updateAt(path.dropLast(1)) { parent ->
        when (parent) {
            is JObject -> {
                val (key, value) = parent.entries[index]
                val taken = parent.entries.mapTo(HashSet()) { it.first }
                var copyKey = key + "_copy"
                var n = 2
                while (copyKey in taken) copyKey = key + "_copy" + n++
                JObject(parent.entries.toMutableList().also { it.add(index + 1, copyKey to value) })
            }
            is JArray -> JArray(parent.items.toMutableList().also { it.add(index + 1, parent.items[index]) })
            else -> throw IllegalArgumentException("Path does not exist")
        }
    }
}

private val IDENTIFIER = Regex("[A-Za-z_$][A-Za-z0-9_$]*")

fun pathSegment(key: String): String = if (IDENTIFIER.matches(key)) ".$key" else "[${Json.quote(key)}]"

/** A JSONPath-style string such as `$.users[0]["first name"]`. */
fun JsonValue.pathString(path: NodePath): String {
    val sb = StringBuilder("$")
    var node: JsonValue = this
    for (i in path) {
        when (node) {
            is JObject -> sb.append(pathSegment(node.entries[i].first))
            is JArray -> sb.append('[').append(i).append(']')
            else -> return sb.toString()
        }
        node = node.childAt(i) ?: return sb.toString()
    }
    return sb.toString()
}
