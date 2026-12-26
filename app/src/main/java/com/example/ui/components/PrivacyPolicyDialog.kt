package com.example.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.example.ui.theme.AppAlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The privacy policy packed inside HiOne, so it opens without the internet or a web page. */
@Composable
internal fun PrivacyPolicyDialog(onClose: () -> Unit) {
    val assets = LocalContext.current.applicationContext.assets
    var policy by remember { mutableStateOf<AnnotatedString?>(null) }
    LaunchedEffect(assets) {
        policy = withContext(Dispatchers.IO) {
            runCatching { privacyPolicyText(assets.open("privacy_policy.md").bufferedReader().use { it.readText() }) }
                .getOrDefault(AnnotatedString("The privacy policy couldn't be opened. Close HiOne and try again."))
        }
    }
    AppAlertDialog(
        onDismissRequest = onClose,
        title = { Text("Privacy policy") },
        text = {
            val shown = policy
            if (shown == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else SelectionContainer { Text(shown) }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Close") } },
    )
}

/** The policy file as readable text: no heading, **bold** words bold, [name](mailto:address) as "name (address)". */
internal fun privacyPolicyText(markdown: String): AnnotatedString = buildAnnotatedString {
    val body = markdown.lines().filterNot { it.startsWith("# ") }.joinToString("\n").trim()
        .replace(Regex("\\[([^\\]]+)\\]\\((?:mailto:)?([^)]+)\\)")) { "${it.groupValues[1]} (${it.groupValues[2]})" }
    body.split("**").forEachIndexed { index, part ->
        if (index % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(part) } else append(part)
    }
}
