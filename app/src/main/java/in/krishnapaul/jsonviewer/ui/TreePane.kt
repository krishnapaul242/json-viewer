package `in`.krishnapaul.jsonviewer.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.krishnapaul.jsonviewer.MainViewModel
import `in`.krishnapaul.jsonviewer.ScrollTarget
import `in`.krishnapaul.jsonviewer.TreeRow
import `in`.krishnapaul.jsonviewer.ViewTab
import `in`.krishnapaul.jsonviewer.json.JArray
import `in`.krishnapaul.jsonviewer.json.JBool
import `in`.krishnapaul.jsonviewer.json.JNull
import `in`.krishnapaul.jsonviewer.json.JNumber
import `in`.krishnapaul.jsonviewer.json.JObject
import `in`.krishnapaul.jsonviewer.json.JString
import `in`.krishnapaul.jsonviewer.json.Json
import `in`.krishnapaul.jsonviewer.json.JsonParseException
import `in`.krishnapaul.jsonviewer.json.JsonValue
import `in`.krishnapaul.jsonviewer.json.NodePath
import `in`.krishnapaul.jsonviewer.json.appendChild
import `in`.krishnapaul.jsonviewer.json.at
import `in`.krishnapaul.jsonviewer.json.duplicateAt
import `in`.krishnapaul.jsonviewer.json.isContainer
import `in`.krishnapaul.jsonviewer.json.pathString
import `in`.krishnapaul.jsonviewer.json.removeAt
import `in`.krishnapaul.jsonviewer.json.renameKeyAt
import `in`.krishnapaul.jsonviewer.json.replaceAt

private const val MAX_PREVIEW_CHARS = 300
private const val MAX_INDENT_LEVELS = 20

private sealed interface NodeDialog {
    class EditValue(val path: NodePath, val value: JsonValue) : NodeDialog
    class Rename(val path: NodePath, val key: String) : NodeDialog
    class AddChild(val parent: NodePath, val toObject: Boolean) : NodeDialog
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TreePane(vm: MainViewModel, listState: LazyListState, onMessage: (String) -> Unit, modifier: Modifier = Modifier) {
    val doc = vm.doc
    val root = doc.root
    if (root == null) {
        Column(
            modifier.fillMaxSize().padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("The tree needs valid JSON", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Text(
                doc.error?.summary ?: "The document is empty",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = {
                vm.tab = ViewTab.TEXT
                doc.error?.let { vm.textScroll = ScrollTarget(it.offset) }
            }) { Text("Show in text") }
        }
        return
    }

    val rows = vm.rows
    val target = vm.treeScroll
    val topGap = with(LocalDensity.current) { 96.dp.roundToPx() }
    LaunchedEffect(target) {
        if (target != null) {
            val row = vm.rows.indexOfFirst { it.path == target.path }
            if (row >= 0) listState.scrollToItem(row, -topGap)
            vm.treeScroll = null
        }
    }

    var sheetRow by remember { mutableStateOf<TreeRow?>(null) }
    var dialog by remember { mutableStateOf<NodeDialog?>(null) }
    val colors = LocalSyntaxColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val query = if (vm.findActive) vm.findQuery else ""
    val currentPath = if (vm.findActive) vm.treeMatches.getOrNull(vm.treeCurrent) else null
    val currentBackground = MaterialTheme.colorScheme.secondaryContainer

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 4.dp, bottom = 48.dp),
    ) {
        items(rows.size) { i ->
            val row = rows[i]
            val container = row.value.isContainer
            val label = remember(row, query, vm.findCaseSensitive, colors, muted) {
                rowLabel(row, colors, muted, query, vm.findCaseSensitive)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(if (row.path == currentPath) currentBackground else Color.Transparent)
                    .combinedClickable(
                        onClickLabel = if (container) (if (row.expanded) "Collapse" else "Expand") else "Show actions",
                        onLongClickLabel = "Show actions",
                        onLongClick = { sheetRow = row },
                        onClick = { if (container) vm.toggle(row.path) else sheetRow = row },
                    )
                    .padding(
                        start = (4 + minOf(row.depth, MAX_INDENT_LEVELS) * 14).dp,
                        end = 12.dp,
                        top = 7.dp,
                        bottom = 7.dp,
                    ),
            ) {
                if (container) {
                    Icon(
                        if (row.expanded) Icons.Default.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = muted,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Spacer(Modifier.size(20.dp))
                }
                Text(
                    text = label,
                    style = CodeStyle,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp),
                )
            }
        }
    }

    val context = LocalContext.current
    fun copy(label: String, text: String) {
        copyToClipboard(context, label, text)?.let(onMessage)
    }

    sheetRow?.let { row ->
        val path = row.path
        val value = row.value
        ModalBottomSheet(
            onDismissRequest = { sheetRow = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                Text(
                    root.pathString(path),
                    style = CodeStyle,
                    color = muted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 24.dp).padding(bottom = 8.dp),
                )
                SheetAction("Copy value") {
                    copy("value", (value as? JString)?.value ?: Json.write(value, vm.indent))
                    sheetRow = null
                }
                if (row.key != null) SheetAction("Copy key") { copy("key", row.key); sheetRow = null }
                SheetAction("Copy path") { copy("path", root.pathString(path)); sheetRow = null }
                SheetAction("Edit value") { dialog = NodeDialog.EditValue(path, value); sheetRow = null }
                if (row.key != null) SheetAction("Rename key") { dialog = NodeDialog.Rename(path, row.key); sheetRow = null }
                if (value.isContainer) {
                    SheetAction(if (value is JObject) "Add property" else "Add item") {
                        dialog = NodeDialog.AddChild(path, value is JObject)
                        sheetRow = null
                    }
                    SheetAction("Expand everything inside") { vm.expandAll(path); sheetRow = null }
                    SheetAction("Collapse everything inside") { vm.collapseBelow(path); sheetRow = null }
                }
                if (path.isNotEmpty()) {
                    SheetAction("Duplicate") { vm.editTree { it.duplicateAt(path) }; sheetRow = null }
                    SheetAction("Delete", color = MaterialTheme.colorScheme.error) {
                        vm.editTree { it.removeAt(path) }
                        onMessage("Deleted. Undo is in the menu.")
                        sheetRow = null
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        is NodeDialog.EditValue -> ValueDialog(
            title = "Edit value",
            askKey = false,
            initial = d.value,
            onDismiss = { dialog = null },
            onConfirm = { _, newValue ->
                dialog = null
                vm.editTree { it.replaceAt(d.path, newValue) }
            },
        )
        is NodeDialog.AddChild -> ValueDialog(
            title = if (d.toObject) "Add property" else "Add item",
            askKey = d.toObject,
            initial = null,
            onDismiss = { dialog = null },
            onConfirm = { key, newValue ->
                dialog = null
                vm.editTree { it.appendChild(d.parent, key, newValue) }
                if (d.parent !in vm.expanded) vm.toggle(d.parent)
            },
        )
        is NodeDialog.Rename -> RenameDialog(
            initial = d.key,
            onDismiss = { dialog = null },
            onConfirm = { newKey ->
                dialog = null
                vm.editTree { it.renameKeyAt(d.path, newKey) }
            },
        )
        null -> {}
    }
}

@Composable
private fun SheetAction(text: String, color: Color = Color.Unspecified, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
    ) {
        Text(
            text,
            color = if (color == Color.Unspecified) MaterialTheme.colorScheme.onSurface else color,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        )
    }
}

private fun rowLabel(row: TreeRow, colors: SyntaxColors, muted: Color, query: String, caseSensitive: Boolean): AnnotatedString {
    val b = AnnotatedString.Builder()
    fun mark(text: String, offset: Int) {
        if (query.isEmpty()) return
        var i = text.indexOf(query, 0, !caseSensitive)
        while (i >= 0) {
            b.addStyle(SpanStyle(background = colors.match), offset + i, offset + i + query.length)
            i = text.indexOf(query, i + query.length, !caseSensitive)
        }
    }
    fun colored(text: String, color: Color) {
        val start = b.length
        b.append(text)
        b.addStyle(SpanStyle(color = color), start, b.length)
    }
    when {
        row.key != null -> {
            val shown = row.key.take(MAX_PREVIEW_CHARS)
            val start = b.length
            colored(shown, colors.key)
            mark(shown, start)
            colored(": ", muted)
        }
        row.index >= 0 -> colored("${row.index}: ", muted)
        else -> colored("$ ", muted)
    }
    when (val v = row.value) {
        is JObject -> colored(if (v.entries.size == 1) "{ 1 property }" else "{ ${v.entries.size} properties }", muted)
        is JArray -> colored(if (v.items.size == 1) "[ 1 item ]" else "[ ${v.items.size} items ]", muted)
        is JString -> {
            val shown = if (v.value.length > MAX_PREVIEW_CHARS) v.value.take(MAX_PREVIEW_CHARS) + "…" else v.value
            colored("\"", colors.string)
            val start = b.length
            colored(shown, colors.string)
            mark(shown, start)
            colored("\"", colors.string)
        }
        is JNumber -> {
            val start = b.length
            colored(v.raw, colors.number)
            mark(v.raw, start)
        }
        is JBool, JNull -> {
            val text = if (v is JBool) v.value.toString() else "null"
            val start = b.length
            colored(text, colors.literal)
            mark(text, start)
        }
    }
    return b.toAnnotatedString()
}

private enum class ValueType(val label: String) {
    STRING("Text"), NUMBER("Number"), BOOLEAN("True / false"), NULL("Null"), JSON("Object / array")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueDialog(
    title: String,
    askKey: Boolean,
    initial: JsonValue?,
    onDismiss: () -> Unit,
    onConfirm: (key: String?, value: JsonValue) -> Unit,
) {
    var key by remember { mutableStateOf("") }
    var type by remember {
        mutableStateOf(
            when (initial) {
                null, is JString -> ValueType.STRING
                is JNumber -> ValueType.NUMBER
                is JBool -> ValueType.BOOLEAN
                JNull -> ValueType.NULL
                else -> ValueType.JSON
            }
        )
    }
    var text by remember {
        mutableStateOf(
            when (initial) {
                null, JNull, is JBool -> ""
                is JString -> initial.value
                is JNumber -> initial.raw
                else -> Json.write(initial, 2)
            }
        )
    }
    var bool by remember { mutableStateOf((initial as? JBool)?.value ?: true) }
    var error by remember { mutableStateOf<String?>(null) }

    fun build(): JsonValue? = when (type) {
        ValueType.STRING -> JString(text)
        ValueType.NUMBER ->
            if (Json.isValidNumber(text.trim())) JNumber(text.trim())
            else null.also { error = "Enter a number such as 42, -3.5 or 1e6" }
        ValueType.BOOLEAN -> JBool(bool)
        ValueType.NULL -> JNull
        ValueType.JSON -> try {
            Json.parse(text.ifBlank { "{}" })
        } catch (e: JsonParseException) {
            error = e.message
            null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (askKey) {
                    OutlinedTextField(
                        value = key,
                        onValueChange = { key = it },
                        label = { Text("Name") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ValueType.entries.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t; error = null }, label = { Text(t.label) })
                    }
                }
                Spacer(Modifier.height(8.dp))
                when (type) {
                    ValueType.BOOLEAN -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = bool, onClick = { bool = true }, label = { Text("true") })
                        FilterChip(selected = !bool, onClick = { bool = false }, label = { Text("false") })
                    }
                    ValueType.NULL -> Text("The value will be null.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> OutlinedTextField(
                        value = text,
                        onValueChange = { text = it; error = null },
                        label = { Text(if (type == ValueType.JSON) "JSON" else "Value") },
                        isError = error != null,
                        supportingText = error?.let { message -> { Text(message) } },
                        textStyle = if (type == ValueType.STRING) MaterialTheme.typography.bodyLarge else CodeStyle,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = type == ValueType.STRING,
                            keyboardType = if (type == ValueType.NUMBER) KeyboardType.Decimal else KeyboardType.Text,
                        ),
                        singleLine = type == ValueType.NUMBER,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { build()?.let { onConfirm(if (askKey) key else null, it) } }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun RenameDialog(initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var key by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Rename key") },
        text = {
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text("Name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(key) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
