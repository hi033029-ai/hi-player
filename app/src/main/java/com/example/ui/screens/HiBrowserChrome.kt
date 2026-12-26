package com.example.ui.screens

import com.example.ui.theme.hiContainerBorder

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.horizontalScroll
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VisibilityOff
import com.example.ui.theme.AppAlertDialog as AlertDialog
import com.example.ui.theme.AppDropdownMenu as DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import com.example.ui.theme.AppModalBottomSheet as ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.AppDialog as Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.LocalHiPalette
import com.example.ui.components.HiPlayerLogoBadge
import com.example.ui.components.rememberHiPlayerLogoPainter
import androidx.compose.ui.graphics.FilterQuality
import coil.compose.AsyncImage
import kotlin.math.abs

/** True while the on-screen keyboard is showing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun hiImeVisible(): Boolean = WindowInsets.isImeVisible

/** Shows just the site ("m.youtube.com") for a web address, like a real browser. */
internal fun hiBrowserDisplayAddress(url: String): String {
    if (!url.startsWith("http://") && !url.startsWith("https://")) return url
    val host = runCatching { Uri.parse(url).host }.getOrNull()
    return host?.removePrefix("www.")?.takeIf { it.isNotBlank() } ?: url
}

private fun hiHost(url: String): String =
    runCatching { Uri.parse(url).host.orEmpty() }.getOrDefault("").removePrefix("www.")

@Composable
private fun HiTabCountBox(count: Int, color: Color) {
    Box(
        modifier = Modifier.size(24.dp).border(2.dp, color, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else count.toString(),
            color = color,
            fontSize = if (count > 99) 8.sp else 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * Hi Browser's bottom chrome. The address bar has a line of its own, so there is always room to
 * read and type, with the buttons under it (beside it on a wide screen). While typing, the address
 * bar is all that stays. The keyboard's Go/Search/Enter key opens what was typed.
 */
@Composable
internal fun HiBrowserToolbar(
    address: String,
    onAddressChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit = {},
    onSubmit: (String) -> Unit,
    isPrivate: Boolean,
    isSecure: Boolean,
    isLoading: Boolean,
    showReload: Boolean,
    tabCount: Int,
    providers: List<String>,
    selectedProvider: String,
    onProviderSelect: (Int) -> Unit,
    onHome: () -> Unit,
    onVoiceSearch: () -> Unit,
    onReloadOrStop: () -> Unit,
    onShowTabs: () -> Unit,
    onMenu: () -> Unit,
    modifier: Modifier = Modifier,
    onDownloads: (() -> Unit)? = null,
    /** Browser engines with add-ons put their extensions button beside the others. */
    extensionsButton: (@Composable () -> Unit)? = null,
    /** Sliding a finger along the address bar: 1 for the next tab, -1 for the one before. */
    onSwipeTab: ((Int) -> Unit)? = null,
    /** Shown when the tabs button is held. */
    tabActions: List<HiMenuAction> = emptyList(),
    /** Goes up when [address] was replaced by a suggestion instead of the keyboard. */
    addressFills: Int = 0,
    /** The search engine button, where a keyboard's or remote's focus goes when typing ends. */
    besideAddress: FocusRequester = remember { FocusRequester() },
    /** Puts the cursor in the address bar, as a tap on it does. */
    addressFocus: FocusRequester = remember { FocusRequester() },
) {
    val palette = LocalHiPalette.current
    val focusManager = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    fun stopTyping() = hiLeaveAddressBar(inputMode, focusManager, besideAddress)
    var focused by remember { mutableStateOf(false) }
    // The page's full address when editing started; shown in full for copying until edited.
    var pageLink by remember { mutableStateOf("") }
    var providerMenu by remember { mutableStateOf(false) }
    var field by remember { mutableStateOf(TextFieldValue(hiBrowserDisplayAddress(address))) }
    val imeVisible = hiImeVisible()
    var imeSeen by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) {
            imeSeen = true
        } else if (imeSeen) {
            // Back closed the keyboard: leave typing mode so Home, tabs and the menu come back.
            // A keyboard handed over from the quick start page can blink; that one is back at once.
            kotlinx.coroutines.delay(150)
            imeSeen = false
            stopTyping()
        }
    }

    LaunchedEffect(address, focused) {
        if (!focused) field = TextFieldValue(hiBrowserDisplayAddress(address))
    }
    LaunchedEffect(addressFills) {
        if (focused && addressFills > 0) field = TextFieldValue(address, TextRange(address.length))
    }

    fun submit() {
        val text = field.text
        stopTyping()
        if (text.isNotBlank()) onSubmit(text)
    }

    var swipe by remember { mutableFloatStateOf(0f) }
    val slide by animateFloatAsState(swipe, if (swipe == 0f) spring() else snap(), label = "address-bar-slide")
    BoxWithConstraints(modifier.fillMaxWidth().background(palette.background)) {
    val wide = maxWidth >= 600.dp
    val buttons: @Composable (Modifier) -> Unit = { place ->
        HiToolbarButtons(place, tabCount, tabActions, onHome, onDownloads, extensionsButton, onShowTabs, onMenu)
    }
    Column(Modifier.fillMaxWidth()) {
    if (focused && pageLink.isNotBlank() && field.text == pageLink) {
        HiBrowserPageLinkCard(pageLink, Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp))
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = if (wide || focused) 6.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val shape = RoundedCornerShape(26.dp)
        Row(
            modifier = Modifier
                .weight(1f)
                .hiTabSwipe(enabled = !focused && onSwipeTab != null, onMove = { swipe = it }) { direction ->
                    swipe = 0f
                    if (direction != 0) onSwipeTab?.invoke(direction)
                }
                .graphicsLayer { translationX = slide * 0.4f }
                .height(52.dp)
                .clip(shape)
                .background(palette.surface)
                .border(1.dp, if (focused) palette.primary else palette.surfaceBorder, shape)
                .padding(horizontal = 4.dp)
                .testTag("browser_address_capsule"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .focusRequester(besideAddress)
                        .clickable(
                            onClickLabel = "Change search engine",
                            role = androidx.compose.ui.semantics.Role.Button,
                        ) { providerMenu = true }
                        .clearAndSetSemantics {
                            contentDescription = if (isPrivate) "Private tab, search with $selectedProvider" else "Search with $selectedProvider"
                            role = androidx.compose.ui.semantics.Role.Button
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isPrivate) {
                        Box(
                            modifier = Modifier.size(34.dp).clip(CircleShape).background(palette.surfaceElevated),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Default.VisibilityOff, contentDescription = "Private tab", tint = palette.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    } else {
                        HiProviderIcon(selectedProvider, 28.dp)
                    }
                }
                DropdownMenu(expanded = providerMenu, onDismissRequest = { providerMenu = false }, title = "Search engine") {
                    // Search engines are shown by their logos.
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        providers.forEachIndexed { index, name ->
                            val selected = name == selectedProvider
                            Box(
                                modifier = Modifier
                                    .size(52.dp)
                                    .clip(CircleShape)
                                    .background(if (selected) palette.selectionSurface else Color.Transparent)
                                    .border(if (selected) 2.dp else 0.dp, if (selected) palette.primary else Color.Transparent, CircleShape)
                                    .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.RadioButton) {
                                        providerMenu = false
                                        onProviderSelect(index)
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                HiProviderIcon(name, 34.dp)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            if (!focused && isSecure && address.isNotBlank()) {
                Icon(Icons.Default.Lock, contentDescription = "Secure", tint = palette.textTertiary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
            }
            BasicTextField(
                value = field,
                onValueChange = { value ->
                    field = value
                    if (focused) onAddressChange(value.text)
                },
                singleLine = true,
                textStyle = TextStyle(color = palette.textPrimary, fontSize = 16.sp),
                cursorBrush = SolidColor(palette.primary),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(
                    onGo = { submit() },
                    onSearch = { submit() },
                    onDone = { submit() },
                    onSend = { submit() },
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("browser_address_input")
                    .focusRequester(addressFocus)
                    .onFocusChanged {
                        if (it.isFocused && !focused) {
                            field = TextFieldValue(address, selection = TextRange(0, address.length))
                            pageLink = address
                        }
                        focused = it.isFocused
                        onFocusChange(it.isFocused)
                    },
                // The whole height of the bar opens the keyboard, not just the line of text.
                decorationBox = { text ->
                    Box(Modifier.fillMaxWidth().height(52.dp), contentAlignment = Alignment.CenterStart) {
                        if (field.text.isEmpty()) Text(
                            if (isPrivate) "Search privately or type web address" else "Search or type web address",
                            color = palette.textTertiary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        text()
                    }
                },
            )
            when {
                focused && field.text.isNotEmpty() -> IconButton(onClick = {
                    field = TextFieldValue("")
                    onAddressChange("")
                }) {
                    Icon(Icons.Default.Close, contentDescription = "Clear", tint = palette.textSecondary)
                }
                focused || !showReload -> IconButton(onClick = onVoiceSearch) {
                    Icon(Icons.Default.Mic, contentDescription = "Voice search", tint = palette.primary)
                }
                else -> IconButton(onClick = onReloadOrStop) {
                    Icon(
                        if (isLoading) Icons.Default.Close else Icons.Default.Refresh,
                        contentDescription = if (isLoading) "Stop" else "Reload",
                        tint = palette.textSecondary,
                    )
                }
            }
        }
        if (wide && !focused) buttons(Modifier.width(280.dp))
    }
    if (!wide && !focused) buttons(Modifier.fillMaxWidth().padding(horizontal = 10.dp))
    }
    }
}

/**
 * Ends typing in the address bar. Without touch, Android gives cleared focus to the first control
 * it finds, which can be the address bar again; so there the focus moves to [beside] instead.
 */
internal fun hiLeaveAddressBar(inputMode: InputModeManager, focusManager: FocusManager, beside: FocusRequester) {
    if (inputMode.inputMode == InputMode.Keyboard) beside.requestFocus() else focusManager.clearFocus(force = true)
}

/** Home, downloads, extensions, tabs and the menu, evenly spaced. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HiToolbarButtons(
    modifier: Modifier,
    tabCount: Int,
    tabActions: List<HiMenuAction>,
    onHome: () -> Unit,
    onDownloads: (() -> Unit)?,
    extensionsButton: (@Composable () -> Unit)?,
    onShowTabs: () -> Unit,
    onMenu: () -> Unit,
) {
    val palette = LocalHiPalette.current
    val haptics = LocalHapticFeedback.current
    var tabMenu by remember { mutableStateOf(false) }
    Row(
        modifier = modifier.height(48.dp).testTag("browser_tabs_capsule"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onHome) {
            Icon(Icons.Default.Home, contentDescription = "Browser home", tint = palette.textPrimary)
        }
        if (onDownloads != null) IconButton(onClick = onDownloads) {
            Icon(Icons.Default.Download, contentDescription = "Downloads", tint = palette.textPrimary)
        }
        extensionsButton?.invoke()
        Box(
            modifier = Modifier.size(48.dp)
                .semantics { contentDescription = "Open tabs, $tabCount ${if (tabCount == 1) "tab" else "tabs"}" }
                .clip(CircleShape)
                .combinedClickable(
                    role = androidx.compose.ui.semantics.Role.Button,
                    onLongClickLabel = if (tabActions.isEmpty()) null else "Tab actions",
                    onLongClick = if (tabActions.isEmpty()) null else ({
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        tabMenu = true
                    }),
                    onClick = onShowTabs,
                ),
            contentAlignment = Alignment.Center,
        ) {
            HiTabCountBox(tabCount, palette.textPrimary)
        }
        IconButton(onClick = onMenu) {
            Icon(Icons.Default.MoreVert, contentDescription = "Browser menu", tint = palette.textPrimary)
        }
    }
    DropdownMenu(expanded = tabMenu, onDismissRequest = { tabMenu = false }, title = "Tabs") {
        tabActions.forEach { action ->
            DropdownMenuItem(
                text = {
                    Column {
                        Text(action.label, fontSize = 16.sp)
                        if (!action.enabled && action.disabledReason != null) Text(action.disabledReason, fontSize = 13.sp)
                    }
                },
                leadingIcon = { Icon(action.icon, contentDescription = null) },
                enabled = action.enabled,
                onClick = { tabMenu = false; action.onClick() },
            )
        }
    }
}

/** Follows a sideways slide without getting in the way of taps, or of the upward swipe for the app's tabs. */
@Composable
private fun Modifier.hiTabSwipe(enabled: Boolean, onMove: (Float) -> Unit, onEnd: (Int) -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    if (!enabled) return this
    return pointerInput(Unit) {
        val far = 56.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var sliding = false
            var moved = 0f
            var lifted = false
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                val offset = change.position - down.position
                if (!sliding) {
                    if (abs(offset.y) > viewConfiguration.touchSlop && abs(offset.y) >= abs(offset.x)) break
                    sliding = abs(offset.x) > viewConfiguration.touchSlop * 1.5f
                }
                if (sliding) {
                    change.consume()
                    moved = offset.x
                }
                if (!change.pressed) { lifted = true; break }
                if (sliding) move(moved)
            }
            if (sliding) end(if (!lifted || abs(moved) < far) 0 else if (moved < 0) 1 else -1)
        }
    }
}

/** The full page address, wrapped so it can be read and copied whole. */
@Composable
private fun HiBrowserPageLinkCard(link: String, modifier: Modifier = Modifier) {
    val palette = LocalHiPalette.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember(link) { mutableStateOf(false) }
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(palette.surface)
            .padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(if (copied) "Link copied" else "Page link", color = if (copied) palette.primary else palette.textTertiary, fontSize = 11.sp)
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(link, color = palette.textPrimary, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(link))
            copied = true
        }) {
            Icon(if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                contentDescription = if (copied) "Link copied" else "Copy link", tint = palette.primary)
        }
    }
}

/** One action in the browser menu sheet. */
internal data class HiMenuAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val checked: Boolean? = null,
    val imageUrl: String? = null,
    /** Shown when an unavailable action is tapped, so the tap is never silently ignored. */
    val disabledReason: String? = null,
    val onClick: () -> Unit,
)

/** Browser menu as a bottom sheet: two left-to-right scrollable rows of tiles and a quick-action row. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiBrowserMenuSheet(
    tiles: List<HiMenuAction>,
    onSetDefaultBrowser: (() -> Unit)?,
    tools: List<HiMenuAction>,
    rows: List<HiMenuAction> = emptyList(),
    bottomRow: List<HiMenuAction>,
    onDismiss: () -> Unit,
) {
    val palette = LocalHiPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val context = androidx.compose.ui.platform.LocalContext.current
    fun run(action: HiMenuAction) {
        if (!action.enabled) {
            action.disabledReason?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
            return
        }
        // Commit the selected action before removing the sheet from composition.
        // Dismissing first can dispose the captured action during the same frame
        // on newer Compose runtimes, leaving bookmark and tab actions unapplied.
        action.onClick()
        onDismiss()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheetState, contentColor = palette.textPrimary, containerColor = palette.background) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HiMenuTileRow(items = tiles + rows, onClick = { run(it) })
            if (onSetDefaultBrowser != null) {
                Row(
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp)).hiContainerBorder(RoundedCornerShape(16.dp))
                        .background(palette.primary.copy(alpha = 0.12f))
                        .clickable {
                            onDismiss()
                            onSetDefaultBrowser()
                        }
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, tint = palette.primary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Set HiOne as default browser", color = palette.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (tools.isNotEmpty()) {
                HiMenuTileRow(items = tools, onClick = { run(it) })
            }
            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .fillMaxWidth()
                    .padding(vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                bottomRow.forEach { action ->
                    IconButton(onClick = { run(action) }, enabled = action.enabled || action.disabledReason != null) {
                        Icon(
                            action.icon,
                            contentDescription = action.label,
                            tint = when {
                                !action.enabled -> palette.textTertiary
                                action.checked == true -> palette.primary
                                else -> palette.textPrimary
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HiMenuTileRow(items: List<HiMenuAction>, onClick: (HiMenuAction) -> Unit) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        val gap = 8.dp
        val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val minimumTileWidth = 84.dp * fontScale
        val columns = ((maxWidth.value + gap.value) / (minimumTileWidth.value + gap.value))
            .toInt()
            .coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            items.chunked(columns).forEach { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    rowItems.forEach { item ->
                        HiMenuTile(
                            item = item,
                            onClick = { onClick(item) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(columns - rowItems.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun HiMenuTile(item: HiMenuAction, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalHiPalette.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(if (item.checked == true) palette.primary.copy(alpha = 0.12f) else Color.Transparent)
            .clickable(enabled = item.enabled || item.disabledReason != null, onClick = onClick)
            .semantics {
                // On/off actions (desktop site, ad blocking…) announce their state, not just a tint.
                item.checked?.let { checked ->
                    toggleableState = androidx.compose.ui.state.ToggleableState(checked)
                    role = androidx.compose.ui.semantics.Role.Switch
                }
            }
            .padding(top = 14.dp, bottom = 10.dp, start = 4.dp, end = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            Icon(item.icon, contentDescription = null, tint = if (item.enabled) palette.primary else palette.textTertiary)
            item.imageUrl?.let { url ->
                AsyncImage(url, contentDescription = null, modifier = Modifier.fillMaxSize().clip(CircleShape))
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(modifier = Modifier.heightIn(min = 30.dp), contentAlignment = Alignment.TopCenter) {
            Text(
                item.label,
                color = if (item.enabled) palette.textPrimary else palette.textTertiary,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun HiSegment(selected: Boolean, label: String, onClick: () -> Unit, content: @Composable (Color) -> Unit) {
    val palette = LocalHiPalette.current
    Box(
        modifier = Modifier
            .height(40.dp)
            .width(60.dp)
            .clip(RoundedCornerShape(20.dp)).hiContainerBorder(RoundedCornerShape(20.dp))
            .background(if (selected) palette.primary else Color.Transparent)
            .selectable(selected = selected, role = androidx.compose.ui.semantics.Role.Tab, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = label
                this.selected = selected
                role = androidx.compose.ui.semantics.Role.Tab
            },
        contentAlignment = Alignment.Center,
    ) {
        content(if (selected) com.example.ui.theme.contrastContentColor(palette.primary, palette.surface) else palette.textPrimary)
    }
}

internal data class HiBrowserTabCard(
    val id: Int,
    val title: String,
    val url: String,
    val privateTab: Boolean,
    val thumbnail: ImageBitmap? = null,
    val favicon: ImageBitmap? = null,
)

/**
 * Full-screen tab switcher: search, normal/private switch and a menu on top; a two-column
 * grid of page previews with the open tab highlighted; close all, new tab and back to the page below.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HiBrowserTabSwitcher(
    tabs: List<HiBrowserTabCard>,
    activeTabId: Int,
    startPrivate: Boolean,
    onSelect: (Int) -> Unit,
    onClose: (Int) -> Unit,
    onNewTab: (Boolean) -> Unit,
    onCloseAll: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalHiPalette.current
    var privateMode by remember { mutableStateOf(startPrivate) }
    var confirmCloseAll by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }
    val modeTabs = tabs.filter { it.privateTab == privateMode }
    val needle = query.trim()
    val shown = if (needle.isEmpty()) modeTabs else modeTabs.filter {
        it.title.contains(needle, ignoreCase = true) || it.url.contains(needle, ignoreCase = true)
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(modifier = Modifier.fillMaxSize().background(palette.background)) {
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (searching) {
                    IconButton(onClick = { searching = false; query = "" }) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Close search", tint = palette.textPrimary)
                    }
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text("Search tabs", color = palette.textSecondary) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = palette.textSecondary) },
                        shape = RoundedCornerShape(24.dp),
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = palette.textPrimary, unfocusedTextColor = palette.textPrimary,
                            focusedContainerColor = palette.surface, unfocusedContainerColor = palette.surface,
                            focusedBorderColor = palette.primary, unfocusedBorderColor = palette.surfaceBorder,
                            cursorColor = palette.primary,
                        ),
                        modifier = Modifier.weight(1f).padding(end = 8.dp).testTag("browser_tab_search"),
                    )
                } else {
                    IconButton(onClick = { searching = true }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Default.Search, contentDescription = "Search tabs", tint = palette.textPrimary, modifier = Modifier.size(26.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    Row(modifier = Modifier.clip(RoundedCornerShape(28.dp)).hiContainerBorder(RoundedCornerShape(28.dp)).background(palette.surface).padding(6.dp)) {
                        val normalCount = tabs.count { !it.privateTab }
                        HiSegment(
                            selected = !privateMode,
                            label = if (normalCount == 1) "Tabs, 1 open" else "Tabs, $normalCount open",
                            onClick = { privateMode = false },
                        ) { color ->
                            HiTabCountBox(normalCount, color)
                        }
                        val privateCount = tabs.count { it.privateTab }
                        HiSegment(
                            selected = privateMode,
                            label = if (privateCount == 1) "Private tabs, 1 open" else "Private tabs, $privateCount open",
                            onClick = { privateMode = true },
                        ) { color ->
                            Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = color)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Box {
                        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Default.MoreVert, contentDescription = "More tab options", tint = palette.textPrimary)
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("New tab") }, onClick = { menuOpen = false; onNewTab(false) })
                            DropdownMenuItem(text = { Text("New private tab") }, onClick = { menuOpen = false; onNewTab(true) })
                            DropdownMenuItem(
                                text = { Text(if (privateMode) "Close all private tabs" else "Close all tabs") },
                                enabled = modeTabs.isNotEmpty(),
                                onClick = { menuOpen = false; confirmCloseAll = true },
                            )
                        }
                    }
                }
            }
            if (modeTabs.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        if (privateMode) Icons.Default.VisibilityOff else Icons.Default.Language,
                        contentDescription = null,
                        tint = palette.textTertiary,
                        modifier = Modifier.size(40.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (privateMode) "No private tabs" else "No tabs open",
                        color = palette.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        if (privateMode) "Pages in private tabs aren't saved to history." else "Open a tab to start browsing.",
                        color = palette.textSecondary,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    OutlinedButton(
                        onClick = { onNewTab(privateMode) },
                        colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = palette.primary),
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (privateMode) "Open private tab" else "Open new tab")
                    }
                }
                }
            } else if (shown.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("No tabs match \"$needle\"", color = palette.textSecondary, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 152.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(shown, key = { it.id }) { tab ->
                        val swipe = rememberSwipeToDismissBoxState()
                        LaunchedEffect(swipe.currentValue) {
                            if (swipe.currentValue != SwipeToDismissBoxValue.Settled) onClose(tab.id)
                        }
                        SwipeToDismissBox(
                            state = swipe,
                            backgroundContent = {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = palette.textSecondary)
                                }
                            },
                        ) {
                            HiBrowserTabCardView(
                                tab = tab,
                                active = tab.id == activeTabId,
                                onSelect = { onSelect(tab.id) },
                                onClose = { onClose(tab.id) },
                            )
                        }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { confirmCloseAll = true }, enabled = modeTabs.isNotEmpty(), modifier = Modifier.size(56.dp)) {
                    Icon(
                        Icons.Default.ClearAll,
                        contentDescription = if (privateMode) "Close all private tabs" else "Close all tabs",
                        tint = if (modeTabs.isEmpty()) palette.textTertiary else palette.textPrimary,
                        modifier = Modifier.size(28.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .height(64.dp)
                        .width(96.dp)
                        .clip(RoundedCornerShape(20.dp)).hiContainerBorder(RoundedCornerShape(20.dp))
                        .background(palette.primary)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button) { onNewTab(privateMode) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = if (privateMode) "New private tab" else "New tab",
                        tint = com.example.ui.theme.contrastContentColor(palette.primary, palette.surface),
                        modifier = Modifier.size(34.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier.size(56.dp).clip(CircleShape)
                        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Back to page", onClick = onDismiss)
                        .clearAndSetSemantics { contentDescription = "Back to page" },
                    contentAlignment = Alignment.Center,
                ) {
                    HiTabCountBox(modeTabs.size, palette.textPrimary)
                }
            }
        }
    }
    // Composed after the switcher so it opens above it.
    if (confirmCloseAll) {
        val count = modeTabs.size
        AlertDialog(
            onDismissRequest = { confirmCloseAll = false },
            title = { Text(if (privateMode) "Close all private tabs?" else "Close all tabs?") },
            text = { Text(if (count == 1) "1 tab will be closed." else "$count tabs will be closed.") },
            confirmButton = {
                TextButton(onClick = { confirmCloseAll = false; onCloseAll(privateMode) }) { Text("Close all") }
            },
            dismissButton = { TextButton(onClick = { confirmCloseAll = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun HiBrowserTabCardView(
    tab: HiBrowserTabCard,
    active: Boolean,
    onSelect: () -> Unit,
    onClose: () -> Unit,
) {
    val palette = LocalHiPalette.current
    val host = hiHost(tab.url)
    val shape = RoundedCornerShape(24.dp)
    val favicon = tab.favicon
    val thumbnail = tab.thumbnail
    // The open tab takes the theme colour: a filled title strip and a thick frame round the preview.
    val headerColor = if (active) palette.primary else Color.Transparent
    val headerContent = if (active) com.example.ui.theme.contrastContentColor(palette.primary, palette.surface) else palette.textPrimary
    val headerIcon = if (active) headerContent else palette.textSecondary
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("browser_tab_${tab.id}")
            .height(240.dp)
            .clip(shape)
            .background(if (active) palette.primary else palette.surface)
            .border(if (active) 0.dp else 1.dp, if (active) Color.Transparent else palette.surfaceBorder, shape)
            .clickable(onClick = onSelect),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).background(headerColor).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                favicon != null -> Image(favicon, contentDescription = null, modifier = Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).hiContainerBorder(RoundedCornerShape(6.dp)))
                tab.privateTab -> Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = headerIcon, modifier = Modifier.size(22.dp))
                tab.url.isBlank() -> Image(
                    painter = rememberHiPlayerLogoPainter(),
                    contentDescription = null,
                    colorFilter = com.example.ui.components.HiOneLogoTint(),
                    modifier = Modifier.size(22.dp),
                )
                else -> Icon(Icons.Default.Language, contentDescription = null, tint = headerIcon, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(10.dp))
            Text(
                if (tab.url.isBlank()) "Start page" else tab.title.ifBlank { host },
                color = headerContent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Default.Close, contentDescription = "Close tab", tint = headerIcon, modifier = Modifier.size(22.dp))
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .then(if (active) Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp).clip(RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp, topStart = 4.dp, topEnd = 4.dp)) else Modifier)
                .background(palette.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            if (thumbnail != null && tab.url.isNotBlank()) {
                Image(
                    thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (tab.url.isBlank()) {
                HiPlayerLogoBadge(size = 64.dp)
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    HiSiteIcon(tab.url, host.ifBlank { tab.title }, 48.dp, allowWebPreview = !tab.privateTab)
                    Spacer(Modifier.height(6.dp))
                    Text(host, color = palette.textSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Start page: browser identity, saved bookmarks, and editable quick links. */
@Composable
internal fun HiBrowserHome(
    isPrivate: Boolean,
    shortcuts: List<Pair<String, String>>,
    bookmarks: List<Pair<String, String>> = emptyList(),
    onVisit: (String) -> Unit,
    onAddShortcut: (String, String) -> Unit,
    onRemoveShortcut: (String) -> Unit,
    modifier: Modifier = Modifier,
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
    /** Browser engines that support add-ons show their extensions row here. */
    extensions: (@Composable () -> Unit)? = null,
    /** Sites visited often (see HiBrowserStore.frequentSites); empty hides the section. */
    frequentSites: List<HiBrowserEntry> = emptyList(),
    onForgetFrequentSite: (String) -> Unit = {},
) {
    val palette = LocalHiPalette.current
    var editing by remember { mutableStateOf(false) }
    var editingFrequent by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(palette.background),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                // On a wide screen the sections stay together in the middle.
                .wrapContentWidth(Alignment.CenterHorizontally)
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(horizontal = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(72.dp))
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("HiBrowser", color = palette.textPrimary, fontSize = 30.sp, fontWeight = FontWeight.Bold,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics { heading() })
                if (isPrivate) {
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(palette.primary.copy(alpha = 0.08f)).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = palette.primary, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text("Private browsing", color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text("Pages you open here aren't saved to history", color = palette.textSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
            if (bookmarks.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                    HiHomeHeading("Saved bookmarks")
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        bookmarks.take(12).forEachIndexed { index, (title, url) ->
                            HiBrowserBookmarkTile(title, url, index, onVisit)
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Column(
                modifier = Modifier.fillMaxWidth()
                    .animateContentSize(animationSpec = tween(durationMillis = 180))
                    .padding(horizontal = 4.dp),
            ) {
                HiHomeHeading("Quick links", if (editing) "Done" else "Edit",
                    if (editing) "Finish editing quick links" else "Edit quick links") { editing = !editing }
                val cells: List<Pair<String, String>?> = buildList {
                    addAll(shortcuts)
                    if (shortcuts.size < 12) add(null)
                }
                cells.chunked(4).forEach { row ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        row.forEach { cell ->
                            if (cell == null) {
                                HiShortcutTile("Add", null, false, Modifier.weight(1f)) { adding = true }
                            } else {
                                HiShortcutTile(cell.first, cell.second, editing, Modifier.weight(1f)) {
                                    if (editing) onRemoveShortcut(cell.second) else onVisit(cell.second)
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
                AnimatedVisibility(
                    visible = editing,
                    enter = fadeIn(animationSpec = tween(150)),
                    exit = fadeOut(animationSpec = tween(100)),
                ) {
                    Text("Tap a quick link to remove it", color = palette.textTertiary, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                }
            }
            if (extensions != null) {
                Spacer(Modifier.height(20.dp))
                extensions()
            }
            // Sites already in Quick links aren't repeated here.
            val shortcutHosts = remember(shortcuts) { shortcuts.mapNotNull { hostOf(it.second) }.toSet() }
            val frequent = remember(frequentSites, shortcutHosts) {
                frequentSites.filterNot { hostOf(it.url) in shortcutHosts }.take(8)
            }
            LaunchedEffect(frequent.isEmpty()) { if (frequent.isEmpty()) editingFrequent = false }
            if (!isPrivate && frequent.isNotEmpty()) {
                Spacer(Modifier.height(20.dp))
                Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag("browser_frequent_sites")) {
                    HiHomeHeading("Frequently visited", if (editingFrequent) "Done" else "Edit",
                        if (editingFrequent) "Finish editing visited sites" else "Edit visited sites") { editingFrequent = !editingFrequent }
                    frequent.chunked(4).forEach { row ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            row.forEach { site ->
                                HiShortcutTile(site.title, site.url, editingFrequent, Modifier.weight(1f)) {
                                    if (editingFrequent) onForgetFrequentSite(site.url) else onVisit(site.url)
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    AnimatedVisibility(visible = editingFrequent, enter = fadeIn(tween(150)), exit = fadeOut(tween(100))) {
                        Text("Tap a site to remove it from this list", color = palette.textTertiary, fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            Spacer(Modifier.height(bottomInset + 24.dp))
        }
    }
    if (adding) {
        HiAddShortcutDialog(
            onAdd = { name, url ->
                adding = false
                onAddShortcut(name, url)
            },
            onDismiss = { adding = false },
        )
    }
}

/** One heading style for every section of the start page, with its action at the end of the line. */
@Composable
internal fun HiHomeHeading(title: String, action: String? = null, actionLabel: String? = null, onAction: () -> Unit = {}) {
    val palette = LocalHiPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f).semantics { heading() })
        if (action != null) TextButton(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)
            .semantics { if (actionLabel != null) contentDescription = actionLabel }) {
            Text(action, color = palette.primary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun hostOf(url: String): String? = runCatching {
    java.net.URI(url).host?.lowercase()?.removePrefix("www.")?.removePrefix("m.")
}.getOrNull()

@Composable
private fun HiBrowserBookmarkTile(
    title: String,
    url: String,
    index: Int,
    onVisit: (String) -> Unit,
) {
    val palette = LocalHiPalette.current
    Column(
        modifier = Modifier.width(82.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable { onVisit(url) }
            .testTag("browser_bookmark_$index")
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier.size(58.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(palette.surfaceElevated),
            contentAlignment = Alignment.Center,
        ) {
            HiSiteIcon(url, title, 40.dp, rounded = true)
        }
        Spacer(Modifier.height(6.dp))
        Text(title, color = palette.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HiShortcutTile(
    label: String,
    url: String?,
    editing: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val palette = LocalHiPalette.current
    Column(
        modifier = modifier.clip(RoundedCornerShape(16.dp))
            .clickable(
                onClickLabel = when {
                    url == null -> "Add a quick link"
                    editing -> "Remove $label"
                    else -> null
                },
                role = androidx.compose.ui.semantics.Role.Button,
                onClick = onClick,
            )
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.size(66.dp)) {
            if (url == null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(18.dp))
                        .background(palette.surfaceElevated)
,
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = palette.textPrimary, modifier = Modifier.size(28.dp))
                }
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    HiSiteIcon(url, label, 52.dp, rounded = true)
                }
            }
            if (editing && url != null) {
                Box(
                    modifier = Modifier.align(Alignment.TopEnd).size(22.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onError, modifier = Modifier.size(14.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(label, color = palette.textPrimary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HiAddShortcutDialog(onAdd: (String, String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add shortcut") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Web address") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = url.isNotBlank(),
                onClick = {
                    val trimmed = url.trim()
                    val full = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
                    onAdd(name.trim().ifBlank { hiHost(full).ifBlank { full } }, full)
                },
            ) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

internal enum class HiLibrarySection(val label: String, val icon: ImageVector) {
    BOOKMARKS("Bookmarks", Icons.Default.Bookmark),
    HISTORY("History", Icons.Default.History),
    DOWNLOADS("Downloads", Icons.Default.Download),
}

/** Full-screen library with Bookmarks, History and Downloads, each searchable. */
@Composable
internal fun HiBrowserLibrary(
    initialSection: HiLibrarySection,
    appNavigation: @Composable () -> Unit = {},
    bookmarks: List<Pair<String, String>>,
    history: List<Pair<String, String>>,
    onOpen: (String) -> Unit,
    onRemove: (HiLibrarySection, String) -> Unit,
    onClearHistory: () -> Unit,
    downloadsContent: @Composable (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalHiPalette.current
    var section by remember(initialSection) { mutableStateOf(initialSection) }
    var query by remember(section) { mutableStateOf("") }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        CompositionLocalProvider(LocalHiPalette provides palette) {
        BrowserNavigationHost(revealButtonBottomInset = 12.dp, navigation = appNavigation) {
        com.example.ui.components.HidingBars(modifier = Modifier.fillMaxSize().background(palette.background), bars = {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Close", tint = palette.textPrimary)
                }
                Spacer(Modifier.weight(1f))
                Row(modifier = Modifier.clip(RoundedCornerShape(24.dp)).hiContainerBorder(RoundedCornerShape(24.dp)).background(palette.surface).padding(4.dp)) {
                    HiLibrarySection.entries.forEach { entry ->
                        HiSegment(selected = section == entry, label = entry.label, onClick = { section = entry }) { color ->
                            Icon(entry.icon, contentDescription = null, tint = color)
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                if (section == HiLibrarySection.HISTORY && history.isNotEmpty()) {
                    TextButton(onClick = onClearHistory) { Text("Clear") }
                } else {
                    Spacer(Modifier.width(48.dp))
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .height(50.dp)
                    .clip(RoundedCornerShape(25.dp)).hiContainerBorder(RoundedCornerShape(25.dp))
                    .background(palette.surfaceElevated)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = palette.textTertiary)
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) Text("Search ${section.label}", color = palette.textTertiary, fontSize = 15.sp)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = TextStyle(color = palette.textPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(palette.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search", tint = palette.textTertiary)
                    }
                }
            }
            Text(
                section.label.uppercase(),
                color = palette.textTertiary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 28.dp, top = 14.dp, bottom = 8.dp),
            )
        }) {
            Box(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                if (section == HiLibrarySection.DOWNLOADS) {
                    downloadsContent(query)
                } else {
                    val source = if (section == HiLibrarySection.BOOKMARKS) bookmarks else history
                    val items = source.filter { (title, url) ->
                        query.isBlank() || title.contains(query, ignoreCase = true) || url.contains(query, ignoreCase = true)
                    }
                    if (items.isEmpty()) {
                        Text(
                            when {
                                query.isNotBlank() -> "Nothing matches \"$query\""
                                section == HiLibrarySection.BOOKMARKS -> "No bookmarks yet. Tap the star in the menu to add one."
                                else -> "No browsing history"
                            },
                            color = palette.textSecondary,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(12.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).hiContainerBorder(RoundedCornerShape(20.dp)).background(palette.surface),
                        ) {
                            itemsIndexed(items) { _, entry ->
                                val title = entry.first
                                val url = entry.second
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            onDismiss()
                                            onOpen(url)
                                        }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    HiSiteIcon(url, hiHost(url).ifBlank { title }, 40.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(title, color = palette.textPrimary, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(hiHost(url), color = palette.textTertiary, fontSize = 12.sp, maxLines = 1)
                                    }
                                    IconButton(onClick = { onRemove(section, url) }) {
                                        Icon(Icons.Default.Close, contentDescription = "Remove", tint = palette.textTertiary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    }
}
}
