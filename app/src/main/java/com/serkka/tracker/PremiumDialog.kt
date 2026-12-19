package com.serkka.tracker

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** The Premium offer: pay once with PayPal, then the developer unlocks the Google account. */
@Composable
fun PremiumDialog(
    onDismiss: () -> Unit,
    onPay: () -> Unit,
    primaryColor: Color
) {
    TrackerDialog(
        title = "Unlock Premium",
        onDismiss = onDismiss,
        confirmLabel = "Pay with PayPal",
        onConfirm = onPay,
        dismissLabel = "Maybe later",
        icon = Icons.Default.Star
    ) {
        PremiumFeatureRow(Icons.Default.Cloud, "Google Drive backups", "Automatic, once a week, to your own Drive")
        Text(
            text = "${PremiumManager.MIN_PRICE} or more, once",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = primaryColor
        )
        Text(
            "In the PayPal payment note, write the Google account you use on this phone. " +
                "I'll unlock it, usually within a day. Then go to Settings → Premium → Already paid? " +
                "and sign in with that account.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun PremiumFeatureRow(icon: ImageVector, title: String, subtitle: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            icon, null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp)
        )
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
