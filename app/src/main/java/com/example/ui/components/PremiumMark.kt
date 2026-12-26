package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.billing.PremiumStore

/** True until Premium is bought: Premium features then carry a [PremiumMark]. */
@Composable
fun premiumMarksShown(): Boolean {
    val owned by PremiumStore.isPremium.collectAsState()
    return !owned
}

/**
 * The small gold lock beside every Premium feature. It is only a mark: whether the feature opens is
 * decided where it is tapped, so the test version shows the lock and still lets the feature be tried.
 */
@Composable
fun PremiumMark(modifier: Modifier = Modifier) {
    if (!premiumMarksShown()) return
    Box(
        modifier.size(16.dp).background(Color(0xFFFFC107), CircleShape).testTag("premium_mark"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Default.Lock, contentDescription = "Premium", tint = Color(0xFF241A00), modifier = Modifier.size(10.dp))
    }
}
