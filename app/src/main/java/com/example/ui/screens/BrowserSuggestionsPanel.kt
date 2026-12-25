package com.example.ui.screens

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalHiPalette

/**
 * The list over the page while the address bar is being typed in: what was typed, places already
 * visited, then predicted searches. It starts at the top, so later results never push a line
 * out from under the finger.
 */
@Composable
internal fun BrowserSuggestionsPanel(
    suggestions: List<BrowserSuggestion>,
    typed: String,
    provider: String,
    /** Opens an address, or searches when it isn't one. */
    onOpen: (String) -> Unit,
    /** Always searches, even for words with a dot such as "node.js". */
    onSearch: (String) -> Unit,
    onTab: (Int) -> Unit,
    /** Puts the text in the address bar to keep typing. */
    onFill: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val canPaste = remember { hasTextToPaste(context) }
    val offerPaste = typed.isBlank() && canPaste
    if (suggestions.isEmpty() && !offerPaste) return
    val palette = LocalHiPalette.current
    var copied by remember(typed) { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier.background(palette.background).testTag("browser_suggestions"),
        contentPadding = PaddingValues(vertical = 8.dp),
    ) {
        // The copied text is only read when this is tapped.
        if (offerPaste) item(key = "paste") {
            SuggestionRow(Icons.Default.ContentPaste, AnnotatedString("Paste and go"), "Open or search what you copied") {
                clipboard.getText()?.text?.replace(Regex("\\s+"), " ")?.trim()?.take(2_000)?.takeIf { it.isNotEmpty() }?.let(onOpen)
            }
        }
        if (typed.isBlank() && suggestions.isNotEmpty()) item(key = "visited") {
            Text("Visited websites", color = palette.textSecondary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 4.dp).semantics { heading() })
        }
        items(suggestions, key = { it.key }) { item ->
            when (item.kind) {
                BrowserSuggestion.Kind.ANSWER -> SuggestionRow(Icons.Default.Calculate, AnnotatedString(item.title),
                    if (copied) "Copied" else "Tap to copy", large = true) {
                    clipboard.setText(AnnotatedString(item.value))
                    copied = true
                }
                BrowserSuggestion.Kind.SEARCH -> SuggestionRow(Icons.Default.Search, AnnotatedString(item.title),
                    "Search with $provider") { onSearch(item.value) }
                BrowserSuggestion.Kind.ADDRESS -> SuggestionRow(Icons.Default.Language, AnnotatedString(item.title),
                    "Open website") { onOpen(item.value) }
                BrowserSuggestion.Kind.TAB -> SuggestionRow(Icons.Default.Tab, AnnotatedString(item.title),
                    "Switch to this open tab") { item.tabId?.let(onTab) }
                BrowserSuggestion.Kind.BOOKMARK -> SuggestionRow(Icons.Default.Bookmark, AnnotatedString(item.title),
                    hiBrowserDisplayAddress(item.value)) { onOpen(item.value) }
                BrowserSuggestion.Kind.VISITED -> SuggestionRow(null, AnnotatedString(item.title),
                    item.value.substringAfter("://"), site = item) { onOpen(item.value) }
                BrowserSuggestion.Kind.PREDICTION -> SuggestionRow(Icons.Default.Search, prediction(item.title, typed.trim()),
                    onFill = { onFill(item.value + " ") }) { onSearch(item.value) }
            }
        }
    }
}

/** What the search engine adds to the typed words stands out, as in other browsers. */
private fun prediction(text: String, typed: String): AnnotatedString = buildAnnotatedString {
    if (typed.isNotEmpty() && text.startsWith(typed, ignoreCase = true)) {
        append(text.take(typed.length))
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(text.drop(typed.length)) }
    } else append(text)
}

/** Looks only at what kind of thing was copied. Text marked as sensitive, such as a password, is never offered. */
private fun hasTextToPaste(context: Context): Boolean = runCatching {
    val description = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClipDescription
        ?: return@runCatching false
    val sensitive = description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
    !sensitive && (description.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) ||
        description.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML))
}.getOrDefault(false)

@Composable
private fun SuggestionRow(
    icon: ImageVector?,
    title: AnnotatedString,
    detail: String? = null,
    site: BrowserSuggestion? = null,
    large: Boolean = false,
    onFill: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val palette = LocalHiPalette.current
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 52.dp).padding(start = 20.dp, end = if (onFill == null) 20.dp else 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            if (site != null) HiSiteIcon(site.value, site.title, 24.dp)
            else if (icon != null) Icon(icon, contentDescription = null, tint = palette.textSecondary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, color = palette.textPrimary, fontSize = if (large) 22.sp else 16.sp, lineHeight = if (large) 28.sp else 21.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, color = palette.textSecondary, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onFill != null) IconButton(onClick = onFill) {
            Icon(Icons.Default.NorthWest, contentDescription = "Add ${title.text} to the search", tint = palette.textSecondary,
                modifier = Modifier.size(20.dp))
        }
    }
}
