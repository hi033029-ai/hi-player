package com.example.ui.theme

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Separate Android windows install their own LocalDensity. Create the window at the
// device density so moving the slider preserves its identity, then restore the chosen
// font density inside the new composition. Both densities have the same dp scale.
@Composable
private fun WindowHost(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides (LocalUnscaledDensity.current ?: LocalDensity.current), content = content)
}

@Composable
private fun WindowContent(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDensity provides (LocalAppDensity.current ?: LocalDensity.current), content = content)
}

@Composable
fun AppDialog(onDismissRequest: () -> Unit, properties: DialogProperties = DialogProperties(), content: @Composable () -> Unit) {
    WindowHost { Dialog(onDismissRequest, properties) { WindowContent(content) } }
}

/**
 * The window behind every pop-up: it slides up from the bottom edge, never floats in the middle.
 *
 * The sheet slides away before it asks the caller to close. A caller that keeps it open, such as
 * a delete still running, would be left with an invisible window that swallows every tap, so the
 * sheet comes back instead.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BottomWindow(
    onDismissRequest: () -> Unit,
    containerColor: Color,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val dismiss by rememberUpdatedState(onDismissRequest)
    var asked by remember { mutableStateOf(false) }
    var opening by remember { mutableIntStateOf(0) }
    key(opening) {
        AppModalBottomSheet(
            onDismissRequest = {
                // Back pressed twice while it slides away still asks only once.
                if (!asked) {
                    asked = true
                    dismiss()
                    scope.launch {
                        delay(KEPT_OPEN_CHECK_MS)
                        asked = false
                        opening++
                    }
                }
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = containerColor,
            content = content,
        )
    }
}

private const val KEPT_OPEN_CHECK_MS = 150L

/**
 * Scrolls a pop-up's content when it is taller than the room it has. Some callers scroll their
 * own content, which Compose only allows inside a limited height, so the height stays limited.
 */
@Composable
private fun Modifier.scrollWhenTall(): Modifier = verticalScroll(rememberScrollState()).layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(maxHeight = MAX_SCROLLED_HEIGHT_PX))
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

private const val MAX_SCROLLED_HEIGHT_PX = 30_000

@Composable
private fun WindowText(color: Color, style: TextStyle, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalContentColor provides color) { ProvideTextStyle(style, content) }
}

/** A menu's choices as full-width rows in a bottom window. [title] says what they act on. */
@Composable
fun AppDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!expanded) return
    BottomWindow(onDismissRequest, AlertDialogDefaults.containerColor) {
        if (title != null) Text(
            title, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
            style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        // 8dp here plus a menu row's own 12dp lines the rows up with the title.
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp).padding(bottom = 12.dp),
            content = content,
        )
    }
}

/** A question or message in a bottom window, with its buttons kept in view under the text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    containerColor: Color = AlertDialogDefaults.containerColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
) {
    BottomWindow(onDismissRequest, containerColor) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // A phone on its side with the keyboard open has no room to pin the title and
            // buttons, so there the whole window scrolls.
            val short = maxHeight < 280.dp
            Column(Modifier.fillMaxWidth().then(if (short) Modifier.scrollWhenTall() else Modifier).padding(bottom = 12.dp)) {
                if (title != null) Box(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
                    WindowText(titleContentColor, MaterialTheme.typography.headlineLarge, title)
                }
                if (text != null) Box(
                    Modifier.weight(1f, fill = false).fillMaxWidth().scrollWhenTall().padding(horizontal = 20.dp),
                    propagateMinConstraints = true,
                ) {
                    WindowText(textContentColor, MaterialTheme.typography.bodyMedium, text)
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    containerColor: Color = BottomSheetDefaults.ContainerColor,
    contentColor: Color = contentColorFor(containerColor),
    tonalElevation: Dp = 0.dp,
    dragHandle: (@Composable () -> Unit)? = { BottomSheetDefaults.DragHandle() },
    content: @Composable ColumnScope.() -> Unit,
) {
    WindowHost {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest, modifier = modifier, sheetState = sheetState,
            sheetMaxWidth = sheetMaxWidth, containerColor = containerColor,
            contentColor = contentColor, tonalElevation = tonalElevation,
            dragHandle = dragHandle?.let { slot -> @Composable { WindowContent(slot) } },
        ) { WindowContent { content() } }
    }
}
