package `in`.krishnapaul.jsonviewer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import `in`.krishnapaul.jsonviewer.MainViewModel
import `in`.krishnapaul.jsonviewer.json.ArrayPolicy
import `in`.krishnapaul.jsonviewer.json.ChangeKind
import `in`.krishnapaul.jsonviewer.json.ConflictPolicy
import `in`.krishnapaul.jsonviewer.json.MergeReport

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MergeScreen(vm: MainViewModel) {
    val session = vm.mergeSession ?: return
    val outcome = vm.mergeOutcome
    val options = vm.mergeOptions
    var tab by remember { mutableIntStateOf(0) }
    val resultList = rememberLazyListState()
    BackHandler { vm.cancelMerge() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Merge") },
                navigationIcon = {
                    IconButton(onClick = vm::cancelMerge) { Icon(Icons.Default.Close, contentDescription = "Cancel merge") }
                },
                actions = {
                    TextButton(onClick = vm::applyMerge, enabled = outcome != null && !vm.busy) { Text("Apply") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            Column {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text(
                        session.baseName + session.incoming.joinToString("") { "  ←  " + it.name },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                    OptionLabel("When both have a different value")
                    ChipRow {
                        Choice("Use incoming", options.conflict == ConflictPolicy.INCOMING_WINS) {
                            vm.updateMergeOptions(options.copy(conflict = ConflictPolicy.INCOMING_WINS))
                        }
                        Choice("Keep current", options.conflict == ConflictPolicy.CURRENT_WINS) {
                            vm.updateMergeOptions(options.copy(conflict = ConflictPolicy.CURRENT_WINS))
                        }
                    }
                    OptionLabel("Arrays")
                    ChipRow {
                        Choice("Treat as one value", options.arrays == ArrayPolicy.REPLACE) {
                            vm.updateMergeOptions(options.copy(arrays = ArrayPolicy.REPLACE))
                        }
                        Choice("Append", options.arrays == ArrayPolicy.APPEND) {
                            vm.updateMergeOptions(options.copy(arrays = ArrayPolicy.APPEND))
                        }
                        Choice("Append new items only", options.arrays == ArrayPolicy.APPEND_UNIQUE) {
                            vm.updateMergeOptions(options.copy(arrays = ArrayPolicy.APPEND_UNIQUE))
                        }
                        Choice("Merge by position", options.arrays == ArrayPolicy.BY_INDEX) {
                            vm.updateMergeOptions(options.copy(arrays = ArrayPolicy.BY_INDEX))
                        }
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = options.nullRemoves,
                                role = Role.Switch,
                                onValueChange = { vm.updateMergeOptions(options.copy(nullRemoves = it)) },
                            )
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "An incoming null removes the key",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f),
                        )
                        Switch(checked = options.nullRemoves, onCheckedChange = null)
                    }
                }
                PrimaryTabRow(selectedTabIndex = tab) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = {
                        Text(if (outcome == null) "Changes" else "Changes (${outcome.report.counts.sum()})")
                    })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Result") })
                }
                when {
                    outcome == null -> {}
                    tab == 0 -> ChangeList(outcome.report, Modifier.weight(1f))
                    else -> JsonTextList(outcome.doc, resultList, IntArray(0), 0, -1, Modifier.weight(1f))
                }
            }
            if (vm.busy) BusyOverlay()
        }
    }
}

@Composable
private fun OptionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label) })
}

@Composable
private fun ChangeList(report: MergeReport, modifier: Modifier = Modifier) {
    val total = report.counts.sum()
    if (total == 0) {
        Box(modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Text(
                "Nothing changes. The incoming data is already in the current document.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }
    val syntax = LocalSyntaxColors.current
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Text(
                ChangeKind.entries.filter { report.count(it) > 0 }
                    .joinToString(" · ") { "${report.count(it)} ${it.label.lowercase()}" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        items(report.changes.size) { i ->
            val change = report.changes[i]
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(
                    change.kind.label,
                    style = MaterialTheme.typography.labelLarge,
                    color = when (change.kind) {
                        ChangeKind.ADDED -> syntax.string
                        ChangeKind.REPLACED -> syntax.number
                        ChangeKind.REMOVED -> MaterialTheme.colorScheme.error
                        ChangeKind.KEPT -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.width(92.dp),
                )
                Text(change.path, style = CodeStyle, color = MaterialTheme.colorScheme.onSurface)
            }
        }
        if (total > report.changes.size) {
            item {
                Text(
                    "and ${total - report.changes.size} more",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
        }
    }
}

private val ChangeKind.label: String
    get() = when (this) {
        ChangeKind.ADDED -> "Added"
        ChangeKind.REPLACED -> "Replaced"
        ChangeKind.KEPT -> "Kept current"
        ChangeKind.REMOVED -> "Removed"
    }
