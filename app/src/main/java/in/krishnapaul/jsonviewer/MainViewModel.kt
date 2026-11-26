package `in`.krishnapaul.jsonviewer

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import `in`.krishnapaul.jsonviewer.json.JArray
import `in`.krishnapaul.jsonviewer.json.JObject
import `in`.krishnapaul.jsonviewer.json.JString
import `in`.krishnapaul.jsonviewer.json.Json
import `in`.krishnapaul.jsonviewer.json.JsonMerge
import `in`.krishnapaul.jsonviewer.json.JsonParseException
import `in`.krishnapaul.jsonviewer.json.JsonValue
import `in`.krishnapaul.jsonviewer.json.MergeOptions
import `in`.krishnapaul.jsonviewer.json.MergeReport
import `in`.krishnapaul.jsonviewer.json.NodePath
import `in`.krishnapaul.jsonviewer.json.TextIndex
import `in`.krishnapaul.jsonviewer.json.at
import `in`.krishnapaul.jsonviewer.json.findInText
import `in`.krishnapaul.jsonviewer.json.findInTree
import `in`.krishnapaul.jsonviewer.json.isContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

enum class ViewTab { TEXT, TREE }

data class ParseError(val message: String, val offset: Int, val line: Int, val column: Int) {
    val summary: String get() = "Line $line, column $column: $message"
}

/** One version of the open document: its text, and the parsed tree when the text is valid JSON. */
class Doc(val text: String, val index: TextIndex, val root: JsonValue?, val error: ParseError?) {
    companion object {
        val EMPTY = Doc("", TextIndex(""), null, null)

        fun build(text: String, knownRoot: JsonValue? = null): Doc {
            val index = TextIndex(text)
            if (knownRoot != null) return Doc(text, index, knownRoot, null)
            return try {
                Doc(text, index, Json.parse(text), null)
            } catch (e: JsonParseException) {
                Doc(text, index, null, parseError(text, e))
            }
        }

        fun parseError(text: String, e: JsonParseException): ParseError {
            var line = 1
            var lineStart = 0
            for (i in 0 until e.offset.coerceAtMost(text.length)) {
                if (text[i] == '\n') {
                    line++
                    lineStart = i + 1
                }
            }
            return ParseError(e.message ?: "Invalid JSON", e.offset, line, e.offset - lineStart + 1)
        }
    }
}

class TreeRow(
    val path: NodePath,
    val depth: Int,
    val key: String?,
    val index: Int,
    val value: JsonValue,
    val expanded: Boolean,
)

class ScrollTarget(val offset: Int)
class TreeScrollTarget(val path: NodePath)
class Recent(val uri: String, val name: String)

sealed interface PendingOpen {
    class FromFile(val uri: Uri) : PendingOpen
    class FromText(val text: String) : PendingOpen
}

class MergeSource(val name: String, val value: JsonValue)
class MergeSession(val baseName: String, val base: JsonValue, val incoming: List<MergeSource>)
class MergeOutcome(val doc: Doc, val report: MergeReport)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val resolver get() = getApplication<Application>().contentResolver
    private val prefs = app.getSharedPreferences("state", Context.MODE_PRIVATE)
    private val sessionFile = File(app.filesDir, "session.json")

    var hasDoc by mutableStateOf(false); private set
    var doc by mutableStateOf(Doc.EMPTY); private set
    var fileName by mutableStateOf(DEFAULT_NAME); private set
    var fileUri by mutableStateOf<Uri?>(null); private set
    var dirty by mutableStateOf(false); private set
    var indent by mutableIntStateOf(prefs.getInt("indent", 2)); private set
    var tab by mutableStateOf(ViewTab.TEXT)

    private var busyCount by mutableIntStateOf(0)
    val busy: Boolean get() = busyCount > 0

    /** One-line messages for the snackbar. */
    val messages = Channel<String>(Channel.BUFFERED)

    val recents = mutableStateListOf<Recent>()
    var pendingOpen by mutableStateOf<PendingOpen?>(null)

    // ---- undo ----
    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    // ---- tree ----
    var expanded by mutableStateOf<Set<NodePath>>(setOf(emptyList())); private set
    val rows: List<TreeRow> by derivedStateOf { flattenTree(doc.root, expanded) }
    var treeScroll by mutableStateOf<TreeScrollTarget?>(null)

    // ---- text ----
    var textScroll by mutableStateOf<ScrollTarget?>(null)
    var editorValue by mutableStateOf<TextFieldValue?>(null); private set
    var editorError by mutableStateOf<ParseError?>(null); private set
    var editorChecking by mutableStateOf(false); private set
    private var validateJob: Job? = null

    // ---- find ----
    var findActive by mutableStateOf(false); private set
    var findQuery by mutableStateOf(""); private set
    var findCaseSensitive by mutableStateOf(false); private set
    var textMatches by mutableStateOf(IntArray(0)); private set
    var treeMatches by mutableStateOf<List<NodePath>>(emptyList()); private set
    var textCurrent by mutableIntStateOf(-1); private set
    var treeCurrent by mutableIntStateOf(-1); private set
    private var findJob: Job? = null

    // ---- merge ----
    var mergeSession by mutableStateOf<MergeSession?>(null); private set
    var mergeOptions by mutableStateOf(MergeOptions()); private set
    var mergeOutcome by mutableStateOf<MergeOutcome?>(null); private set
    private var mergeJob: Job? = null

    private var docJob: Job? = null
    private val restoreJob: Job

    init {
        loadRecents()
        restoreJob = viewModelScope.launch { restoreSession() }
        // Keep the saved session current, so the document also survives the app being killed.
        viewModelScope.launch {
            restoreJob.join()
            snapshotFlow { Triple(doc, dirty, fileName) }.collectLatest {
                delay(800)
                persistSession()
            }
        }
    }

    // ------------------------------------------------------------------
    // Opening documents
    // ------------------------------------------------------------------

    /** Opens a file handed to the app from outside, asking first if there are unsaved changes. */
    fun requestOpen(request: PendingOpen) {
        viewModelScope.launch {
            restoreJob.join()
            if (dirty) pendingOpen = request else open(request)
        }
    }

    fun confirmPendingOpen() {
        val request = pendingOpen ?: return
        pendingOpen = null
        open(request)
    }

    private fun open(request: PendingOpen) = when (request) {
        is PendingOpen.FromFile -> openFile(request.uri)
        is PendingOpen.FromText -> openText(request.text)
    }

    fun openFile(uri: Uri) {
        docJob?.cancel()
        docJob = viewModelScope.launch {
            busyCount++
            try {
                val persisted = takePermission(uri)
                val name = withContext(Dispatchers.IO) { displayName(uri) }
                val newDoc = withContext(Dispatchers.IO) { Doc.build(readText(uri)) }
                install(newDoc, name, uri, isDirty = false)
                if (persisted) addRecent(uri, name)
            } catch (e: OutOfMemoryError) {
                messages.trySend("This file is too large to open")
            } catch (e: Exception) {
                messages.trySend("Couldn't open the file: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                busyCount--
            }
        }
    }

    /** Opens pasted or shared text as a new, unsaved document. */
    fun openText(text: String, name: String = DEFAULT_NAME) {
        docJob?.cancel()
        docJob = viewModelScope.launch {
            busyCount++
            try {
                val newDoc = withContext(Dispatchers.Default) { Doc.build(text) }
                install(newDoc, name, null, isDirty = true)
            } finally {
                busyCount--
            }
        }
    }

    fun newDocument() = openText("{}")

    private fun install(newDoc: Doc, name: String, uri: Uri?, isDirty: Boolean) {
        undoStack.clear()
        redoStack.clear()
        syncUndo()
        editorValue = null
        doc = newDoc
        hasDoc = true
        fileName = name
        fileUri = uri
        dirty = isDirty
        expanded = setOf(emptyList())
        refreshFind(jump = false)
    }

    private fun takePermission(uri: Uri): Boolean {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        return try {
            resolver.takePersistableUriPermission(uri, read or write)
            true
        } catch (e: SecurityException) {
            try {
                resolver.takePersistableUriPermission(uri, read)
                true
            } catch (e2: SecurityException) {
                false
            }
        }
    }

    private fun displayName(uri: Uri): String {
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getString(0)
            }
        } catch (e: Exception) {
            // Fall through to the path.
        }
        return uri.lastPathSegment?.substringAfterLast('/') ?: DEFAULT_NAME
    }

    private fun readText(uri: Uri): String {
        val input = resolver.openInputStream(uri) ?: throw IOException("the file can't be read")
        val bytes = input.use {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = it.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > MAX_FILE_BYTES) throw IOException("it is larger than ${MAX_FILE_BYTES / (1024 * 1024)} MB")
            }
            out.toByteArray()
        }
        return decode(bytes)
    }

    private fun decode(b: ByteArray): String = when {
        b.size >= 3 && b[0] == 0xEF.toByte() && b[1] == 0xBB.toByte() && b[2] == 0xBF.toByte() ->
            String(b, 3, b.size - 3, Charsets.UTF_8)
        b.size >= 2 && b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16LE)
        b.size >= 2 && b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte() -> String(b, 2, b.size - 2, Charsets.UTF_16BE)
        else -> String(b, Charsets.UTF_8)
    }

    // ------------------------------------------------------------------
    // Changing the document
    // ------------------------------------------------------------------

    /**
     * Replaces the document with what [produce] returns (text, plus the tree if
     * it is already known). [produce] runs off the main thread.
     */
    private fun update(after: () -> Unit = {}, produce: () -> Pair<String, JsonValue?>) {
        val previous = doc.text
        docJob?.cancel()
        docJob = viewModelScope.launch {
            busyCount++
            try {
                val newDoc = withContext(Dispatchers.Default) {
                    val (text, root) = produce()
                    Doc.build(text, root)
                }
                if (newDoc.text != previous) {
                    pushUndo(previous)
                    doc = newDoc
                    dirty = true
                    refreshFind(jump = false)
                }
                after()
            } catch (e: OutOfMemoryError) {
                messages.trySend("Not enough memory for this change")
            } catch (e: IllegalArgumentException) {
                messages.trySend(e.message ?: "That change isn't possible")
            } finally {
                busyCount--
            }
        }
    }

    /** Applies a structural edit made in the tree view. */
    fun editTree(transform: (JsonValue) -> JsonValue) {
        val root = doc.root ?: return
        val spaces = indent
        update {
            val newRoot = transform(root)
            Json.write(newRoot, spaces) to newRoot
        }
    }

    /** Re-writes the document with [spaces] of indentation; 0 puts it on one line. */
    fun reformat(spaces: Int) {
        val root = doc.root
        if (root == null) {
            messages.trySend("Fix the JSON error first")
            return
        }
        if (spaces > 0) {
            indent = spaces
            prefs.edit().putInt("indent", spaces).apply()
        }
        update { Json.write(root, spaces) to root }
    }

    private fun pushUndo(text: String) {
        undoStack.addLast(text)
        redoStack.clear()
        trim(undoStack)
        syncUndo()
    }

    private fun trim(stack: ArrayDeque<String>) {
        var chars = stack.sumOf { it.length.toLong() }
        while (stack.size > 1 && (stack.size > MAX_UNDO || chars > MAX_UNDO_CHARS)) {
            chars -= stack.removeFirst().length
        }
    }

    private fun syncUndo() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    fun undo() = stepHistory(undoStack, redoStack)
    fun redo() = stepHistory(redoStack, undoStack)

    private fun stepHistory(from: ArrayDeque<String>, to: ArrayDeque<String>) {
        if (busy || from.isEmpty()) return
        val text = from.removeLast()
        to.addLast(doc.text)
        trim(to)
        syncUndo()
        docJob = viewModelScope.launch {
            busyCount++
            try {
                doc = withContext(Dispatchers.Default) { Doc.build(text) }
                dirty = true
                refreshFind(jump = false)
            } finally {
                busyCount--
            }
        }
    }

    // ------------------------------------------------------------------
    // Text editing
    // ------------------------------------------------------------------

    fun startEditing(selectionStart: Int, selectionEnd: Int = selectionStart) {
        val text = doc.text
        if (text.length > MAX_EDITOR_CHARS) {
            messages.trySend("This document is too large for the text editor. Edit values in the Tree tab instead.")
            return
        }
        editorValue = TextFieldValue(
            text,
            TextRange(selectionStart.coerceIn(0, text.length), selectionEnd.coerceIn(0, text.length)),
        )
        editorError = doc.error
        editorChecking = false
    }

    fun onEditorChange(value: TextFieldValue) {
        val old = editorValue ?: return
        editorValue = value
        if (value.text == old.text) return
        validateJob?.cancel()
        editorChecking = true
        val text = value.text
        validateJob = viewModelScope.launch {
            delay(350)
            editorError = withContext(Dispatchers.Default) {
                try {
                    Json.parse(text)
                    null
                } catch (e: JsonParseException) {
                    Doc.parseError(text, e)
                }
            }
            editorChecking = false
        }
    }

    fun moveEditorCursor(offset: Int) {
        val value = editorValue ?: return
        editorValue = value.copy(selection = TextRange(offset.coerceIn(0, value.text.length)))
    }

    /** Leaves the text editor, keeping what was typed (even if it is not valid JSON yet). */
    fun finishEditing() {
        val value = editorValue ?: return
        validateJob?.cancel()
        editorValue = null
        val cursor = value.selection.start
        update(after = { textScroll = ScrollTarget(cursor.coerceIn(0, doc.text.length)) }) { value.text to null }
    }

    // ------------------------------------------------------------------
    // Tree
    // ------------------------------------------------------------------

    fun toggle(path: NodePath) {
        expanded = if (path in expanded) expanded - setOf(path) else expanded + setOf(path)
    }

    /** Expands every container at or below [from], up to a safety limit. */
    fun expandAll(from: NodePath = emptyList()) {
        val start = doc.root?.at(from) ?: return
        val result = HashSet(expanded)
        var added = 0
        fun visit(node: JsonValue, path: NodePath) {
            if (!node.isContainer || added >= MAX_EXPAND) return
            result.add(path)
            added++
            when (node) {
                is JObject -> node.entries.forEachIndexed { i, (_, child) -> visit(child, path + i) }
                is JArray -> node.items.forEachIndexed { i, child -> visit(child, path + i) }
                else -> {}
            }
        }
        visit(start, from)
        expanded = result
        if (added >= MAX_EXPAND) messages.trySend("Expanded the first $MAX_EXPAND objects and arrays")
    }

    fun collapseAll() {
        expanded = setOf(emptyList())
    }

    /** Collapses the container at [path] and everything inside it. */
    fun collapseBelow(path: NodePath) {
        expanded = expanded.filterTo(HashSet()) { it.size < path.size || it.subList(0, path.size) != path }
    }

    // ------------------------------------------------------------------
    // Find
    // ------------------------------------------------------------------

    fun openFind() {
        findActive = true
        refreshFind(jump = true)
    }

    fun closeFind() {
        findActive = false
        findJob?.cancel()
        textMatches = IntArray(0)
        treeMatches = emptyList()
        textCurrent = -1
        treeCurrent = -1
    }

    fun updateFindQuery(query: String) {
        findQuery = query
        refreshFind(jump = true)
    }

    fun toggleFindCase() {
        findCaseSensitive = !findCaseSensitive
        refreshFind(jump = true)
    }

    val findCount: Int get() = if (tab == ViewTab.TEXT) textMatches.size else treeMatches.size
    val findPosition: Int get() = if (tab == ViewTab.TEXT) textCurrent else treeCurrent

    private fun refreshFind(jump: Boolean) {
        findJob?.cancel()
        if (!findActive) return
        val query = findQuery
        val caseSensitive = findCaseSensitive
        val current = doc
        findJob = viewModelScope.launch {
            if (jump) delay(150)
            val (inText, inTree) = withContext(Dispatchers.Default) {
                findInText(current.text, query, caseSensitive) to
                    (current.root?.let { findInTree(it, query, caseSensitive) } ?: emptyList())
            }
            textMatches = inText
            treeMatches = inTree
            textCurrent = if (jump) minOf(0, inText.size - 1) else textCurrent.coerceIn(minOf(0, inText.size - 1), inText.size - 1)
            treeCurrent = if (jump) minOf(0, inTree.size - 1) else treeCurrent.coerceIn(minOf(0, inTree.size - 1), inTree.size - 1)
            if (jump) jumpToCurrentMatch()
        }
    }

    fun findStep(delta: Int) {
        if (tab == ViewTab.TEXT) {
            val n = textMatches.size
            if (n == 0) return
            textCurrent = ((textCurrent + delta) % n + n) % n
        } else {
            val n = treeMatches.size
            if (n == 0) return
            treeCurrent = ((treeCurrent + delta) % n + n) % n
        }
        jumpToCurrentMatch()
    }

    fun jumpToCurrentMatch() {
        if (tab == ViewTab.TEXT) {
            if (textCurrent in textMatches.indices) textScroll = ScrollTarget(textMatches[textCurrent])
        } else {
            val path = treeMatches.getOrNull(treeCurrent) ?: return
            revealInTree(path)
        }
    }

    fun revealInTree(path: NodePath) {
        val ancestors = (0 until path.size).map { path.subList(0, it).toList() }
        expanded = expanded + ancestors
        treeScroll = TreeScrollTarget(path)
    }

    // ------------------------------------------------------------------
    // Saving and sharing
    // ------------------------------------------------------------------

    /** Saves to the file the document came from. Returns false when there is none, so the caller can ask for a location. */
    fun save(): Boolean {
        val uri = fileUri ?: return false
        writeTo(uri, saveAs = false)
        return true
    }

    fun saveAs(uri: Uri) = writeTo(uri, saveAs = true)

    private fun writeTo(uri: Uri, saveAs: Boolean) {
        val text = editorValue?.text ?: doc.text
        if (editorValue != null) finishEditing()
        val pendingEdit = docJob
        viewModelScope.launch {
            busyCount++
            try {
                pendingEdit?.join()
                withContext(Dispatchers.IO) { writeText(uri, text) }
                if (saveAs) {
                    val persisted = takePermission(uri)
                    fileUri = uri
                    fileName = withContext(Dispatchers.IO) { displayName(uri) }
                    if (persisted) addRecent(uri, fileName)
                }
                if ((editorValue?.text ?: doc.text) == text) dirty = false
                messages.trySend("Saved $fileName")
            } catch (e: Exception) {
                messages.trySend(
                    if (saveAs) "Couldn't save: ${e.message ?: e.javaClass.simpleName}"
                    else "This file can't be written to. Use Save as to pick a location."
                )
            } finally {
                busyCount--
            }
        }
    }

    private fun writeText(uri: Uri, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        var failure: Exception? = null
        // "wt" truncates; a few providers only accept the other spellings.
        for (mode in arrayOf("wt", "rwt", "w")) {
            try {
                val out = resolver.openOutputStream(uri, mode) ?: continue
                out.use { it.write(bytes) }
                return
            } catch (e: Exception) {
                failure = e
            }
        }
        throw failure ?: IOException("the file can't be written")
    }

    /** Writes the document to a private cache file and hands back a shareable URI. */
    fun prepareShare(onReady: (Uri) -> Unit) {
        val text = editorValue?.text ?: doc.text
        val name = fileName.ifBlank { DEFAULT_NAME }.replace('/', '_')
        val app = getApplication<Application>()
        viewModelScope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "shared").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    val file = File(dir, name)
                    file.writeText(text)
                    FileProvider.getUriForFile(app, app.packageName + ".files", file)
                }
                onReady(uri)
            } catch (e: Exception) {
                messages.trySend("Couldn't share: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    // ------------------------------------------------------------------
    // Merge
    // ------------------------------------------------------------------

    /** Starts a merge of [uris] into the open document, or into the first file when nothing is open. */
    fun startMerge(uris: List<Uri>) {
        viewModelScope.launch {
            busyCount++
            try {
                val sources = withContext(Dispatchers.IO) {
                    uris.map { uri ->
                        val name = displayName(uri)
                        val value = try {
                            Json.parse(readText(uri))
                        } catch (e: JsonParseException) {
                            throw IOException("$name is not valid JSON (${e.message})")
                        }
                        MergeSource(name, value)
                    }
                }
                beginMerge(sources)
            } catch (e: OutOfMemoryError) {
                messages.trySend("These files are too large to merge")
            } catch (e: Exception) {
                messages.trySend("Couldn't merge: ${e.message ?: e.javaClass.simpleName}")
            } finally {
                busyCount--
            }
        }
    }

    fun startMergeFromText(text: String, name: String) {
        try {
            beginMerge(listOf(MergeSource(name, Json.parse(text))))
        } catch (e: JsonParseException) {
            messages.trySend("$name is not valid JSON (${e.message})")
        }
    }

    private fun beginMerge(sources: List<MergeSource>) {
        val session = if (hasDoc) {
            val root = doc.root
            if (root == null) {
                messages.trySend("Fix the JSON error in the open document before merging")
                return
            }
            MergeSession(fileName, root, sources)
        } else {
            if (sources.size < 2) {
                messages.trySend("Pick two or more files to merge")
                return
            }
            MergeSession(sources[0].name, sources[0].value, sources.drop(1))
        }
        mergeOutcome = null
        mergeSession = session
        recomputeMerge()
    }

    fun updateMergeOptions(options: MergeOptions) {
        mergeOptions = options
        recomputeMerge()
    }

    private fun recomputeMerge() {
        val session = mergeSession ?: return
        val options = mergeOptions
        val spaces = indent
        mergeJob?.cancel()
        mergeJob = viewModelScope.launch {
            busyCount++
            try {
                mergeOutcome = withContext(Dispatchers.Default) {
                    val report = MergeReport()
                    var value = session.base
                    for (source in session.incoming) value = JsonMerge.merge(value, source.value, options, report)
                    MergeOutcome(Doc.build(Json.write(value, spaces), value), report)
                }
            } catch (e: OutOfMemoryError) {
                messages.trySend("These files are too large to merge")
                cancelMerge()
            } finally {
                busyCount--
            }
        }
    }

    fun applyMerge() {
        val outcome = mergeOutcome ?: return
        val session = mergeSession ?: return
        if (hasDoc) {
            if (outcome.doc.text != doc.text) {
                pushUndo(doc.text)
                doc = outcome.doc
                dirty = true
                refreshFind(jump = false)
            }
        } else {
            install(outcome.doc, "merged.json", null, isDirty = true)
        }
        messages.trySend("Merged ${session.incoming.size} ${if (session.incoming.size == 1) "document" else "documents"}")
        cancelMerge()
    }

    fun cancelMerge() {
        mergeJob?.cancel()
        mergeSession = null
        mergeOutcome = null
    }

    // ------------------------------------------------------------------
    // Recent files and session restore
    // ------------------------------------------------------------------

    private fun loadRecents() {
        val stored = prefs.getString("recents", null) ?: return
        try {
            val list = Json.parse(stored) as? JArray ?: return
            for (item in list.items) {
                val o = item as? JObject ?: continue
                val uri = (o["uri"] as? JString)?.value ?: continue
                val name = (o["name"] as? JString)?.value ?: continue
                recents.add(Recent(uri, name))
            }
        } catch (e: JsonParseException) {
            // Ignore a corrupt list.
        }
    }

    private fun addRecent(uri: Uri, name: String) {
        val key = uri.toString()
        recents.removeAll { it.uri == key }
        recents.add(0, Recent(key, name))
        while (recents.size > MAX_RECENTS) recents.removeAt(recents.size - 1)
        saveRecents()
    }

    fun removeRecent(recent: Recent) {
        recents.remove(recent)
        saveRecents()
    }

    private fun saveRecents() {
        val json = JArray(recents.map { JObject(listOf("uri" to JString(it.uri), "name" to JString(it.name))) })
        prefs.edit().putString("recents", Json.write(json, 0)).apply()
    }

    /** Keeps the open document (including unsaved edits) so it survives the app being closed. */
    fun persistSession() {
        if (!hasDoc) {
            prefs.edit().putBoolean("session", false).apply()
            return
        }
        val editing = editorValue
        val text = editing?.text ?: doc.text
        val isDirty = dirty || (editing != null && editing.text != doc.text)
        val name = fileName
        val uri = fileUri?.toString()
        thread {
            try {
                synchronized(sessionFile) {
                    val tmp = File(sessionFile.path + ".tmp")
                    tmp.writeText(text)
                    tmp.renameTo(sessionFile)
                }
                prefs.edit()
                    .putBoolean("session", true)
                    .putString("sessionName", name)
                    .putString("sessionUri", uri)
                    .putBoolean("sessionDirty", isDirty)
                    .apply()
            } catch (e: IOException) {
                // Restoring is best effort.
            }
        }
    }

    private suspend fun restoreSession() {
        if (!prefs.getBoolean("session", false)) return
        busyCount++
        try {
            val newDoc = withContext(Dispatchers.IO) {
                if (!sessionFile.exists()) null else Doc.build(sessionFile.readText())
            } ?: return
            if (hasDoc) return
            install(
                newDoc,
                prefs.getString("sessionName", null) ?: DEFAULT_NAME,
                prefs.getString("sessionUri", null)?.let(Uri::parse),
                prefs.getBoolean("sessionDirty", false),
            )
        } catch (e: Exception) {
            // Start empty.
        } catch (e: OutOfMemoryError) {
            // Start empty.
        } finally {
            busyCount--
        }
    }

    /** Closes the document and returns to the start screen. */
    fun closeDocument() {
        docJob?.cancel()
        editorValue = null
        closeFind()
        undoStack.clear()
        redoStack.clear()
        syncUndo()
        doc = Doc.EMPTY
        hasDoc = false
        dirty = false
        fileUri = null
        fileName = DEFAULT_NAME
    }

    companion object {
        const val DEFAULT_NAME = "Untitled.json"
        const val MAX_FILE_BYTES = 16 * 1024 * 1024
        const val MAX_EDITOR_CHARS = 1_000_000
        const val MAX_UNDO = 50
        const val MAX_UNDO_CHARS = 24_000_000L
        const val MAX_EXPAND = 20_000
        const val MAX_RECENTS = 8

        fun flattenTree(root: JsonValue?, expanded: Set<NodePath>): List<TreeRow> {
            if (root == null) return emptyList()
            val out = ArrayList<TreeRow>()
            fun visit(node: JsonValue, path: NodePath, depth: Int, key: String?, index: Int) {
                val open = node.isContainer && path in expanded
                out.add(TreeRow(path, depth, key, index, node, open))
                if (!open) return
                when (node) {
                    is JObject -> node.entries.forEachIndexed { i, (k, child) -> visit(child, path + i, depth + 1, k, -1) }
                    is JArray -> node.items.forEachIndexed { i, child -> visit(child, path + i, depth + 1, null, i) }
                    else -> {}
                }
            }
            visit(root, emptyList(), 0, null, -1)
            return out
        }
    }
}
