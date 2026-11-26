package `in`.krishnapaul.jsonviewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import `in`.krishnapaul.jsonviewer.json.JsonLexer

class SyntaxColors(
    val key: Color,
    val string: Color,
    val number: Color,
    val literal: Color,
    val punctuation: Color,
    val match: Color,
    val currentMatch: Color,
) {
    fun forToken(type: Int): Color = when (type) {
        JsonLexer.KEY -> key
        JsonLexer.STRING -> string
        JsonLexer.NUMBER -> number
        JsonLexer.LITERAL -> literal
        else -> punctuation
    }
}

private val LightSyntax = SyntaxColors(
    key = Color(0xFF0B57D0),
    string = Color(0xFF137333),
    number = Color(0xFFB05A00),
    literal = Color(0xFF8430CE),
    punctuation = Color(0xFF5F6368),
    match = Color(0xFFFFE28A),
    currentMatch = Color(0xFFFF9D3B),
)

private val DarkSyntax = SyntaxColors(
    key = Color(0xFF8AB4F8),
    string = Color(0xFF81C995),
    number = Color(0xFFFCAD70),
    literal = Color(0xFFC58AF9),
    punctuation = Color(0xFF9AA0A6),
    match = Color(0xFF6B5600),
    currentMatch = Color(0xFFB85F00),
)

val LocalSyntaxColors = staticCompositionLocalOf { LightSyntax }

val CodeStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(LocalSyntaxColors provides if (dark) DarkSyntax else LightSyntax, content = content)
    }
}

/** The clipboard is handed over in one binder transaction, which caps how much text it can take. */
const val MAX_CLIPBOARD_CHARS = 400_000

/** Copies [text]; returns a message to show the user, or null when the system shows its own confirmation. */
fun copyToClipboard(context: Context, label: String, text: String): String? {
    if (text.length > MAX_CLIPBOARD_CHARS) return "Too large for the clipboard. Use Share or Save as instead."
    return try {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) null else "Copied $label"
    } catch (e: RuntimeException) {
        "Couldn't copy to the clipboard"
    }
}

fun readClipboard(context: Context): String? = try {
    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
    if (clip == null || clip.itemCount == 0) null
    else clip.getItemAt(0).coerceToText(context)?.toString()?.takeIf { it.isNotBlank() }
} catch (e: RuntimeException) {
    null
}
