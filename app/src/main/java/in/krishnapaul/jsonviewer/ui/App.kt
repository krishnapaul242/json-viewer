package `in`.krishnapaul.jsonviewer.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.krishnapaul.jsonviewer.MainViewModel
import `in`.krishnapaul.jsonviewer.ViewTab
import `in`.krishnapaul.jsonviewer.json.Json
import kotlinx.coroutines.launch

private const val MAX_MINIFY_COPY_CHARS = 4_000_000

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JsonViewerApp(vm: MainViewModel, onShare: (Uri) -> Unit) {
    if (vm.mergeSession != null) {
        MergeScreen(vm)
        return
    }

    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        for (message in vm.messages) {
            snackbar.currentSnackbarData?.dismiss()
            launch { snackbar.showSnackbar(message) }
        }
    }
    val say: (String) -> Unit = { vm.messages.trySend(it) }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openFile(uri)
    }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) vm.saveAs(uri)
    }
    val mergeFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.startMerge(uris)
    }

    // An action that replaces the document waits here while the user confirms losing unsaved changes.
    var pendingDiscard by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guarded(action: () -> Unit) {
        if (vm.dirty) pendingDiscard = action else action()
    }

    var showAbout by remember { mutableStateOf(false) }
    val textList = rememberLazyListState()
    val treeList = rememberLazyListState()
    val editing = vm.editorValue != null

    val actions = remember(vm) {
        object {
            fun open() = guarded { openFile.launch(arrayOf("*/*")) }
            fun new() = guarded { vm.newDocument() }
            fun paste() {
                val text = readClipboard(context)
                if (text == null) say("The clipboard has no text") else guarded { vm.openText(text) }
            }
            fun merge() = mergeFiles.launch(arrayOf("*/*"))
            fun save() {
                if (!vm.save()) saveAs.launch(vm.fileName)
            }
        }
    }

    BackHandler(enabled = vm.findActive && !editing) { vm.closeFind() }
    BackHandler(enabled = editing) { vm.finishEditing() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            when {
                editing -> TopAppBar(
                    title = { Text("Editing") },
                    navigationIcon = {
                        IconButton(onClick = vm::finishEditing) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Done editing")
                        }
                    },
                    actions = {
                        TextButton(onClick = { actions.save() }) { Text("Save") }
                        TextButton(onClick = vm::finishEditing) { Text("Done") }
                    },
                )
                vm.findActive -> FindBar(vm)
                else -> TopAppBar(
                    title = {
                        Text(
                            if (!vm.hasDoc) "Free JSON Viewer" else if (vm.dirty) "${vm.fileName} •" else vm.fileName,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        if (vm.hasDoc) {
                            IconButton(onClick = vm::openFind) { Icon(Icons.Default.Search, contentDescription = "Find") }
                            if (vm.tab == ViewTab.TEXT) {
                                IconButton(onClick = {
                                    val first = vm.doc.index.start(textList.firstVisibleItemIndex.coerceIn(0, vm.doc.index.size - 1))
                                    vm.startEditing(first)
                                }) { Icon(Icons.Default.Edit, contentDescription = "Edit text") }
                            }
                            var menu by remember { mutableStateOf(false) }
                            IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                @Composable
                                fun item(text: String, enabled: Boolean = true, onClick: () -> Unit) {
                                    DropdownMenuItem(
                                        text = { Text(text) },
                                        enabled = enabled,
                                        onClick = {
                                            menu = false
                                            onClick()
                                        },
                                    )
                                }
                                item("Save") { actions.save() }
                                item("Save as…") { saveAs.launch(vm.fileName) }
                                item("Share") { vm.prepareShare(onShare) }
                                HorizontalDivider()
                                item("Undo", enabled = vm.canUndo) { vm.undo() }
                                item("Redo", enabled = vm.canRedo) { vm.redo() }
                                HorizontalDivider()
                                item("Copy all") { copyToClipboard(context, "JSON", vm.doc.text)?.let(say) }
                                item("Copy on one line", enabled = vm.doc.root != null) {
                                    val root = vm.doc.root
                                    if (root != null) {
                                        if (vm.doc.text.length > MAX_MINIFY_COPY_CHARS) say("Too large for the clipboard. Use Share or Save as instead.")
                                        else copyToClipboard(context, "JSON", Json.write(root, 0))?.let(say)
                                    }
                                }
                                HorizontalDivider()
                                item("Format with 2 spaces") { vm.reformat(2) }
                                item("Format with 4 spaces") { vm.reformat(4) }
                                item("Put on one line") { vm.reformat(0) }
                                if (vm.tab == ViewTab.TREE) {
                                    HorizontalDivider()
                                    item("Expand all") { vm.expandAll() }
                                    item("Collapse all") { vm.collapseAll() }
                                }
                                HorizontalDivider()
                                item("Merge files into this…") { actions.merge() }
                                item("Merge from clipboard") {
                                    val text = readClipboard(context)
                                    if (text == null) say("The clipboard has no text") else vm.startMergeFromText(text, "Clipboard")
                                }
                                HorizontalDivider()
                                item("Open…") { actions.open() }
                                item("New") { actions.new() }
                                item("Paste as new document") { actions.paste() }
                                item("Close") { guarded { vm.closeDocument() } }
                                HorizontalDivider()
                                item("About") { showAbout = true }
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        Box(
            Modifier
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .fillMaxSize()
        ) {
            if (!vm.hasDoc) {
                if (!vm.busy) {
                    StartScreen(
                        vm = vm,
                        onOpen = { actions.open() },
                        onPaste = { actions.paste() },
                        onNew = { actions.new() },
                        onMerge = { actions.merge() },
                        onAbout = { showAbout = true },
                    )
                }
            } else {
                Column {
                    if (!editing) {
                        PrimaryTabRow(selectedTabIndex = vm.tab.ordinal) {
                            Tab(selected = vm.tab == ViewTab.TEXT, onClick = { vm.tab = ViewTab.TEXT }, text = { Text("Text") })
                            Tab(selected = vm.tab == ViewTab.TREE, onClick = { vm.tab = ViewTab.TREE }, text = { Text("Tree") })
                        }
                    }
                    when {
                        editing -> EditorPane(vm)
                        vm.tab == ViewTab.TEXT -> TextPane(vm, textList)
                        else -> TreePane(vm, treeList, onMessage = say)
                    }
                }
            }
            if (vm.busy) BusyOverlay()
        }
    }

    if (showAbout) AboutDialog(onDismiss = { showAbout = false })
    pendingDiscard?.let { action ->
        DiscardDialog(
            name = vm.fileName,
            onDismiss = { pendingDiscard = null },
            onDiscard = {
                pendingDiscard = null
                action()
            },
        )
    }
    if (vm.pendingOpen != null) {
        DiscardDialog(
            name = vm.fileName,
            onDismiss = { vm.pendingOpen = null },
            onDiscard = vm::confirmPendingOpen,
        )
    }
}

@Composable
private fun DiscardDialog(name: String, onDismiss: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Discard unsaved changes?") },
        text = { Text("Your changes to $name haven't been saved.") },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep editing") } },
    )
}

/** A progress bar that also swallows touches, so nothing changes under a running operation. */
@Composable
fun BusyOverlay() {
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
    ) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FindBar(vm: MainViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    TopAppBar(
        navigationIcon = {
            IconButton(onClick = vm::closeFind) { Icon(Icons.Default.Close, contentDescription = "Close find") }
        },
        title = {
            TextField(
                value = vm.findQuery,
                onValueChange = vm::updateFindQuery,
                placeholder = { Text(if (vm.tab == ViewTab.TEXT) "Find in text" else "Find keys and values") },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { vm.findStep(1) }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        },
        actions = {
            if (vm.findQuery.isNotEmpty()) {
                Text(
                    if (vm.findCount == 0) "0" else "${vm.findPosition + 1}/${vm.findCount}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = vm::toggleFindCase) {
                Text(
                    "Aa",
                    fontWeight = if (vm.findCaseSensitive) FontWeight.Bold else FontWeight.Normal,
                    color = if (vm.findCaseSensitive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { vm.findStep(-1) }, enabled = vm.findCount > 0) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = "Previous match")
            }
            IconButton(onClick = { vm.findStep(1) }, enabled = vm.findCount > 0) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Next match")
            }
        },
    )
}

@Composable
private fun StartScreen(
    vm: MainViewModel,
    onOpen: () -> Unit,
    onPaste: () -> Unit,
    onNew: () -> Unit,
    onMerge: () -> Unit,
    onAbout: () -> Unit,
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(24.dp))
        Text(
            "Open a JSON file to view it as text or as a tree, search it, edit it, or merge it with others.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(24.dp))
        Column(Modifier.widthIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpen, modifier = Modifier.fillMaxWidth()) { Text("Open file") }
            OutlinedButton(onClick = onPaste, modifier = Modifier.fillMaxWidth()) { Text("Paste from clipboard") }
            OutlinedButton(onClick = onMerge, modifier = Modifier.fillMaxWidth()) { Text("Merge files") }
            OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text("New document") }
            TextButton(onClick = onAbout, modifier = Modifier.fillMaxWidth()) { Text("About") }
        }
        if (vm.recents.isNotEmpty()) {
            Spacer(Modifier.height(32.dp))
            Column(Modifier.widthIn(max = 420.dp)) {
                Text(
                    "Recent",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                vm.recents.toList().forEach { recent ->
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.openFile(Uri.parse(recent.uri)) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            recent.name,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
                        )
                        IconButton(onClick = { vm.removeRecent(recent) }) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "Remove ${recent.name} from recent files",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

private const val DEVELOPER_SITE = "https://krishnapaul.in"
private const val DEVELOPER_GITHUB = "https://github.com/krishnapaul242"
private const val SOURCE_CODE = "https://github.com/krishnapaul242/json-viewer"

@Composable
private fun AboutDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val version = remember {
        try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        } catch (e: Exception) {
            null
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Free JSON Viewer") },
        text = {
            Column {
                if (version != null) {
                    Text("Version $version", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(12.dp))
                }
                Text("Developed by Krishna Paul, a software developer from India.")
                Spacer(Modifier.height(8.dp))
                Text("Free and open source under the MIT license. No ads, and it works offline.")
                Spacer(Modifier.height(8.dp))
                @Composable
                fun link(label: String, url: String) {
                    TextButton(
                        onClick = {
                            try {
                                uriHandler.openUri(url)
                            } catch (e: Exception) {
                                // No browser is installed.
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                url.removePrefix("https://"),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                link("Developer website", DEVELOPER_SITE)
                link("Developer on GitHub", DEVELOPER_GITHUB)
                link("Source code", SOURCE_CODE)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
