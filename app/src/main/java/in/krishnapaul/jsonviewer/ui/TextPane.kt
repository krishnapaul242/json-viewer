package `in`.krishnapaul.jsonviewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.krishnapaul.jsonviewer.Doc
import `in`.krishnapaul.jsonviewer.MainViewModel
import `in`.krishnapaul.jsonviewer.ParseError
import `in`.krishnapaul.jsonviewer.json.JsonLexer

private const val MAX_HIGHLIGHTED_EDITOR_CHARS = 60_000

/** The read-only text view: syntax-coloured, line-numbered, with find matches marked. */
@Composable
fun TextPane(vm: MainViewModel, listState: LazyListState, modifier: Modifier = Modifier) {
    val doc = vm.doc
    val target = vm.textScroll
    val topGap = with(LocalDensity.current) { 96.dp.roundToPx() }
    LaunchedEffect(target) {
        if (target != null) {
            listState.scrollToItem(doc.index.segmentAt(target.offset), -topGap)
            vm.textScroll = null
        }
    }
    Column(modifier.fillMaxSize()) {
        JsonTextList(
            doc = doc,
            listState = listState,
            matches = vm.textMatches,
            matchLength = vm.findQuery.length,
            currentMatch = vm.textCurrent,
            modifier = Modifier.weight(1f),
        )
        doc.error?.let { error ->
            ErrorBar(error) { vm.textScroll = `in`.krishnapaul.jsonviewer.ScrollTarget(error.offset) }
        }
    }
}

@Composable
fun ErrorBar(error: ParseError, onClick: () -> Unit) {
    Text(
        text = "Not valid JSON. ${error.summary}",
        color = MaterialTheme.colorScheme.onErrorContainer,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .clickable(onClickLabel = "Go to the error", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

@Composable
fun JsonTextList(
    doc: Doc,
    listState: LazyListState,
    matches: IntArray,
    matchLength: Int,
    currentMatch: Int,
    modifier: Modifier = Modifier,
) {
    val index = doc.index
    val colors = LocalSyntaxColors.current
    val digits = index.lineCount.toString().length
    val gutter = with(LocalDensity.current) { (digits * 8).sp.toDp() } + 20.dp
    val gutterColor = MaterialTheme.colorScheme.outline
    val textColor = MaterialTheme.colorScheme.onSurface
    SelectionContainer(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 8.dp, bottom = 48.dp),
        ) {
            items(index.size) { i ->
                val line = index.lineNumber(i)
                val current = if (currentMatch in matches.indices) matches[currentMatch] else -1
                val text = remember(doc, i, matches, matchLength, current, colors) {
                    buildSegment(doc, i, colors, matches, matchLength, current)
                }
                Row(Modifier.fillMaxWidth().padding(end = 8.dp)) {
                    DisableSelection {
                        Text(
                            text = if (line > 0) line.toString() else "",
                            style = CodeStyle,
                            color = gutterColor,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            modifier = Modifier.width(gutter).padding(end = 10.dp),
                        )
                    }
                    Text(text = text, style = CodeStyle, color = textColor, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

private fun buildSegment(
    doc: Doc,
    segment: Int,
    colors: SyntaxColors,
    matches: IntArray,
    matchLength: Int,
    currentMatchStart: Int,
): AnnotatedString {
    val start = doc.index.start(segment)
    val end = doc.index.end(segment)
    val builder = AnnotatedString.Builder(doc.text.substring(start, end))
    JsonLexer.lex(doc.text, start, end, doc.index.startsInString(segment)) { type, from, to ->
        builder.addStyle(SpanStyle(color = colors.forToken(type)), from - start, to - start)
    }
    if (matches.isNotEmpty() && matchLength > 0) {
        // First match that could reach into this segment.
        var lo = 0
        var hi = matches.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (matches[mid] + matchLength <= start) lo = mid + 1 else hi = mid
        }
        while (lo < matches.size && matches[lo] < end) {
            val from = maxOf(matches[lo], start) - start
            val to = minOf(matches[lo] + matchLength, end) - start
            val color = if (matches[lo] == currentMatchStart) colors.currentMatch else colors.match
            if (to > from) builder.addStyle(SpanStyle(background = color), from, to)
            lo++
        }
    }
    return builder.toAnnotatedString()
}

/** The editable text view. Typing is validated as you go; the result is kept when you leave. */
@Composable
fun EditorPane(vm: MainViewModel, modifier: Modifier = Modifier) {
    val value = vm.editorValue ?: return
    val colors = LocalSyntaxColors.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val highlight = remember(colors) {
        VisualTransformation { text ->
            val builder = AnnotatedString.Builder(text.text)
            JsonLexer.lex(text.text, 0, text.text.length, false) { type, from, to ->
                builder.addStyle(SpanStyle(color = colors.forToken(type)), from, to)
            }
            TransformedText(builder.toAnnotatedString(), OffsetMapping.Identity)
        }
    }
    Column(modifier.fillMaxSize()) {
        BasicTextField(
            value = value,
            onValueChange = vm::onEditorChange,
            textStyle = CodeStyle.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
            ),
            visualTransformation = if (value.text.length <= MAX_HIGHLIGHTED_EDITOR_CHARS) highlight else VisualTransformation.None,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .focusRequester(focus),
        )
        val error = vm.editorError
        when {
            vm.editorChecking -> StatusBar("Checking…")
            error != null -> ErrorBar(error) { vm.moveEditorCursor(error.offset) }
            else -> StatusBar("Valid JSON")
        }
    }
}

@Composable
private fun StatusBar(text: String) {
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}
