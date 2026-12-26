package com.example.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.billing.PremiumStore
import com.example.ui.components.PrivacyPolicyDialog
import com.example.ui.theme.LocalHiPalette
import com.example.ui.theme.contrastContentColor

/**
 * Full-screen Premium page: a header card, three plans to choose from (monthly, every 3 months,
 * lifetime), the features Premium unlocks, and one button that opens Google Play's own sheet.
 * Prices come from Google Play in the buyer's currency; until Play answers, the plan's list
 * price is shown and the button stays off, so nothing can be charged from a guessed price.
 */
@Composable
internal fun PremiumPlansScreen(onDismiss: () -> Unit) {
    val palette = LocalHiPalette.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val state by PremiumStore.state.collectAsState()
    val prices by PremiumStore.prices.collectAsState()
    val message by PremiumStore.message.collectAsState()
    val opening by PremiumStore.purchaseInProgress.collectAsState()
    val subscription by PremiumStore.subscription.collectAsState()
    var showPrivacy by rememberSaveable { mutableStateOf(false) }
    var selectedName by rememberSaveable { mutableStateOf(PremiumStore.Plan.QUARTERLY.name) }
    val selected = PremiumStore.Plan.valueOf(selectedName)
    LaunchedEffect(Unit) { PremiumStore.refresh(context) }

    // Saving on the 3-month plan against paying monthly for 3 months, from Play's prices when both are in.
    val monthlyMicros = prices[PremiumStore.Plan.MONTHLY]?.micros ?: PremiumStore.Plan.MONTHLY.listMicros
    val quarterlyMicros = prices[PremiumStore.Plan.QUARTERLY]?.micros ?: PremiumStore.Plan.QUARTERLY.listMicros
    val savePercent = if (monthlyMicros > 0) (100 - (quarterlyMicros * 100 / (monthlyMicros * 3))).toInt() else 0

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(palette.background).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = palette.textPrimary)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            ) {
                // Header card
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp))
                        .background(palette.primary.copy(alpha = 0.16f))
                        .border(1.dp, palette.primary.copy(alpha = 0.35f), RoundedCornerShape(28.dp))
                        .padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(56.dp).clip(CircleShape).background(palette.primary), contentAlignment = Alignment.Center) {
                        Icon(
                            if (state is PremiumStore.State.Owned) Icons.Default.Check else Icons.Default.Lock,
                            contentDescription = null,
                            tint = contrastContentColor(palette.primary, palette.surface),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            if (state is PremiumStore.State.Owned) "Premium is on" else "Unlock Premium",
                            color = palette.textPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "No ads · MP3 converter · Equalizer · Colourful themes · Private folder · Drive backup",
                            color = palette.textSecondary, fontSize = 14.sp, lineHeight = 20.sp,
                        )
                    }
                }

                if (state !is PremiumStore.State.Owned) {
                    Spacer(Modifier.height(24.dp))
                    Text("Choose your plan", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(12.dp))
                    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        PremiumStore.Plan.entries.forEach { plan ->
                            val playPrice = prices[plan]
                            val price = playPrice?.formatted ?: plan.listPrice
                            val (badge, subtitle, detail) = when (plan) {
                                PremiumStore.Plan.MONTHLY -> Triple("MOST POPULAR", "Billed every month", null)
                                PremiumStore.Plan.QUARTERLY -> Triple(
                                    if (savePercent > 0) "BEST VALUE · Save $savePercent%" else "BEST VALUE",
                                    "Billed every 3 months",
                                    playPrice?.let { perMonth(it, 3) }?.let { "≈ $it / month" },
                                )
                                PremiumStore.Plan.LIFETIME -> Triple("LIFETIME ACCESS", "Pay once, keep it forever", null)
                            }
                            PremiumPlanCard(
                                title = if (plan == PremiumStore.Plan.QUARTERLY) "Quarterly" else plan.title,
                                subtitle = subtitle,
                                detail = detail,
                                price = price,
                                badge = badge,
                                selected = plan == selected,
                                onSelect = { selectedName = plan.name },
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
                Text("Features", color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(12.dp))
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                        .background(palette.surface)
                        .border(1.dp, palette.surfaceBorder, RoundedCornerShape(24.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    PremiumFeatureLine(Icons.Default.Block, "Enjoy without ads", "No banners or pop-up ads anywhere in HiOne")
                    PremiumFeatureLine(Icons.Default.NewReleases, "Early access", "Try new features before everyone else")
                    PremiumFeatureLine(Icons.Default.Lock, "Private folder", "Hide videos behind your PIN or fingerprint")
                    PremiumFeatureLine(Icons.Default.CloudUpload, "Backup to Google Drive", "Save watch progress, favorites and playlists to your Drive")
                    PremiumFeatureLine(Icons.Default.MusicNote, "MP3 converter", "Save the sound of any video as an MP3")
                    PremiumFeatureLine(Icons.Default.GraphicEq, "Powerful equalizer", "Presets and custom bands for videos and music")
                    PremiumFeatureLine(Icons.Default.Palette, "Colourful themes", "Brighter colours and a wallpaper for every theme")
                }
                Spacer(Modifier.height(16.dp))
            }

            // Bottom bar
            Column(
                Modifier.fillMaxWidth().background(palette.surface).padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val buttonModifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
                val buttonShape = RoundedCornerShape(28.dp)
                val colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primary,
                    contentColor = contrastContentColor(palette.primary, palette.surface),
                )
                val canBuy = state is PremiumStore.State.ForSale && prices[selected] != null && !opening
                val label = when (state) {
                    is PremiumStore.State.Owned -> "Premium is on"
                    is PremiumStore.State.Pending -> "Payment pending"
                    is PremiumStore.State.Loading -> "Checking Google Play…"
                    is PremiumStore.State.ForSale -> when {
                        prices[selected] == null -> "Plan coming soon"
                        selected.subscription -> "Subscribe"
                        else -> "Buy lifetime"
                    }
                    else -> "Coming soon"
                }
                Button(
                    onClick = {
                        val activity = context.premiumPlansActivity()
                        if (activity == null || !PremiumStore.buy(activity, selected)) {
                            Toast.makeText(context, "Google Play couldn't open the purchase. Try again in a moment.", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = canBuy,
                    shape = buttonShape,
                    colors = colors,
                    modifier = buttonModifier,
                ) { Text(label, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                val note = when (state) {
                    is PremiumStore.State.Owned -> null
                    is PremiumStore.State.Pending -> "Premium turns on once Google Play confirms your payment."
                    is PremiumStore.State.Unavailable -> "Premium can be bought in HiOne installed from Google Play. Nothing is charged here."
                    is PremiumStore.State.NotSetUp -> "Premium isn't on sale yet. Nothing is charged."
                    else -> if (selected.subscription) "Cancel anytime in Google Play · Billed securely by Google Play"
                    else "One-time payment · Billed securely by Google Play"
                }
                note?.let {
                    Text(it, color = palette.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
                }
                message?.let {
                    Text(it, color = palette.textPrimary, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (state !is PremiumStore.State.Owned) {
                        TextButton(onClick = { PremiumStore.clearMessage(); PremiumStore.refresh(context) }) {
                            Text("Restore purchase", color = palette.textPrimary)
                        }
                        Text("·", color = palette.textSecondary)
                    }
                    subscription?.let { plan ->
                        TextButton(onClick = {
                            runCatching { uriHandler.openUri(PremiumStore.manageSubscriptionUrl(context, plan)) }
                                .onFailure { Toast.makeText(context, "Open Google Play, then Payments & subscriptions, to manage or cancel.", Toast.LENGTH_LONG).show() }
                        }) { Text("Manage or cancel", color = palette.textPrimary) }
                        Text("·", color = palette.textSecondary)
                    }
                    TextButton(onClick = { showPrivacy = true }) { Text("Privacy policy", color = palette.textPrimary) }
                }
            }
        }
    }
    if (showPrivacy) PrivacyPolicyDialog(onClose = { showPrivacy = false })
}

/** A rough per-month figure for a plan billed every [months] months, in Play's own currency text. */
private fun perMonth(price: PremiumStore.PlanPrice, months: Int): String? {
    val amount = price.micros / 1_000_000.0 / months
    // Keep Play's currency symbol or code by swapping only the number part of its formatted price.
    // If Play wrote the number in a way this can't find, the per-month line is left out.
    val number = Regex("[0-9][0-9.,\u00A0 ]*[0-9]|[0-9]").find(price.formatted) ?: return null
    return price.formatted.replaceRange(number.range, "%.2f".format(java.util.Locale.US, amount))
}

@Composable
private fun PremiumPlanCard(
    title: String,
    subtitle: String,
    detail: String?,
    price: String,
    badge: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    val palette = LocalHiPalette.current
    val shape = RoundedCornerShape(24.dp)
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp)
                .clip(shape)
                .background(if (selected) palette.primary.copy(alpha = 0.10f) else palette.surface)
                .border(if (selected) 2.dp else 1.dp, if (selected) palette.primary else palette.surfaceBorder, shape)
                .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
                .heightIn(min = 88.dp)
                .padding(start = 8.dp, end = 18.dp, top = 18.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(selectedColor = palette.primary, unselectedColor = palette.textSecondary),
                modifier = Modifier.padding(horizontal = 12.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(title, color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = palette.textSecondary, fontSize = 14.sp)
                detail?.let { Text(it, color = palette.textSecondary, fontSize = 13.sp) }
            }
            Spacer(Modifier.width(8.dp))
            Text(price, color = palette.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Box(
            Modifier.align(Alignment.TopEnd)
                .clip(RoundedCornerShape(topEnd = 24.dp, bottomStart = 16.dp, topStart = 16.dp, bottomEnd = 16.dp))
                .background(palette.primary)
                .padding(horizontal = 14.dp, vertical = 5.dp),
        ) {
            Text(badge, color = contrastContentColor(palette.primary, palette.surface), fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun PremiumFeatureLine(icon: ImageVector, title: String, subtitle: String) {
    val palette = LocalHiPalette.current
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = palette.primary, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = palette.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = palette.textSecondary, fontSize = 14.sp, lineHeight = 19.sp)
        }
        Spacer(Modifier.width(8.dp))
        com.example.ui.components.PremiumMark()
    }
}

private tailrec fun android.content.Context.premiumPlansActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.premiumPlansActivity()
    else -> null
}
