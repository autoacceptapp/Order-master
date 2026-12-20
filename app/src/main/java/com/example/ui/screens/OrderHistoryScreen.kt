package com.example.ui.screens

import android.app.Activity
import android.content.ContextWrapper
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.AppSettings
import com.example.LicenseManager
import com.example.RewardedAdManager
import com.example.TTSManager
import com.example.TargetRideOffer
import com.example.data.OrderEntity
import com.example.ui.HistoryFilter
import com.example.ui.OrderMasterViewModel
import com.example.ui.components.CockpitEmptyState
import com.example.ui.components.CockpitKpiTile
import com.example.ui.components.CockpitSectionHeader
import com.example.ui.components.CockpitStatusPill
import com.example.ui.theme.OutfitFontFamily
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun OrderHistoryScreen(
    viewModel: OrderMasterViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme

    val orders by viewModel.orderHistory.collectAsState()
    val totalOrdersCount by viewModel.totalOrdersCount.collectAsState()
    val searchQuery by viewModel.historySearchQuery.collectAsState()
    val statusFilter by viewModel.historyStatusFilter.collectAsState()

    val isAdLoading by RewardedAdManager.isLoadingState.collectAsState()
    val isAdLoaded = RewardedAdManager.isAdLoaded()
    var isClaimingReward by remember { mutableStateOf(false) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    var selectedOrder by remember { mutableStateOf<OrderEntity?>(null) }

    val handleWatchAd: () -> Unit = {
        var act: Activity? = null
        var ctx = context
        while (ctx is ContextWrapper) {
            if (ctx is Activity) {
                act = ctx
                break
            }
            ctx = ctx.baseContext
        }
        if (act == null) {
            Toast.makeText(context, "Activity unavailable to display ad.", Toast.LENGTH_SHORT).show()
        } else if (RewardedAdManager.isAdLoaded()) {
            RewardedAdManager.showAd(act) {
                if (isClaimingReward) return@showAd
                isClaimingReward = true
                coroutineScope.launch {
                    try {
                        val result = LicenseManager.claimAdReward()
                        result.fold(
                            onSuccess = { newBal ->
                                Toast.makeText(context, "+5 Points claimed! Balance: $newBal pts", Toast.LENGTH_LONG).show()
                            },
                            onFailure = { err ->
                                Toast.makeText(context, "Claim failed: ${err.message ?: "Error"}", Toast.LENGTH_SHORT).show()
                            }
                        )
                    } finally {
                        isClaimingReward = false
                    }
                }
            }
        } else {
            Toast.makeText(context, RewardedAdManager.getUnavailableMessage(), Toast.LENGTH_SHORT).show()
            RewardedAdManager.forceRetryLoadAd(context)
        }
    }

    val timeOnlyFormat = remember { SimpleDateFormat("hh:mm a", Locale.getDefault()) }
    val fullDateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }
    val dayKeyFormat = remember { SimpleDateFormat("yyyyMMdd", Locale.US) }
    val dayLabelFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

    val acceptedInView = remember(orders) { orders.count { it.isAccepted } }
    val totalEarningsInr = remember(orders) { orders.filter { it.isAccepted }.sumOf { it.fare.toInt() } }
    val avgFareText = remember(totalEarningsInr, acceptedInView) {
        if (acceptedInView > 0) "₹${totalEarningsInr / acceptedInView}" else "--"
    }
    val acceptRatio = remember(acceptedInView, orders.size) {
        if (orders.isNotEmpty()) acceptedInView.toFloat() / orders.size.toFloat() else 0f
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Crisp 3-Number Earnings Strip
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            tonalElevation = 2.dp,
            border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = 0.30f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("history_kamai_summary_bar"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CockpitKpiTile(
                        value = "₹$totalEarningsInr",
                        label = "Total",
                        accentColor = colors.primary,
                        modifier = Modifier.weight(1f)
                    )
                    CockpitKpiTile(
                        value = "$acceptedInView/${orders.size}",
                        label = "Accepted",
                        accentColor = colors.secondary,
                        modifier = Modifier.weight(1f)
                    )
                    CockpitKpiTile(
                        value = avgFareText,
                        label = "Avg / Ride",
                        accentColor = colors.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                }

                LinearProgressIndicator(
                    progress = { acceptRatio.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = colors.secondary,
                    trackColor = colors.surfaceVariant
                )
            }
        }

        // 2. Slim Search Bar + Clear Action
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { viewModel.setHistorySearchQuery(it) },
                placeholder = {
                    Text(
                        text = "Search area, fare, reason...",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotBlank()) {
                        IconButton(
                            onClick = { viewModel.setHistorySearchQuery("") },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear search",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surface,
                    unfocusedContainerColor = colors.surface,
                    focusedBorderColor = colors.primary,
                    unfocusedBorderColor = colors.outlineVariant.copy(alpha = 0.4f)
                ),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 50.dp)
                    .testTag("history_search_input")
            )

            if (totalOrdersCount > 0) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.surface,
                    border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .size(50.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { showClearConfirmDialog = true }
                        .testTag("history_clear_all_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.DeleteSweep,
                            contentDescription = "Clear history",
                            tint = colors.error,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        // 3. 4 Rounded Filter Pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            HistoryFilterPill(
                label = "All",
                selected = statusFilter == HistoryFilter.ALL,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setHistoryStatusFilter(HistoryFilter.ALL)
                }
            )
            HistoryFilterPill(
                label = "Accepted",
                selected = statusFilter == HistoryFilter.ACCEPTED,
                accentColor = colors.secondary,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setHistoryStatusFilter(HistoryFilter.ACCEPTED)
                }
            )
            HistoryFilterPill(
                label = "Skipped",
                selected = statusFilter == HistoryFilter.IGNORED,
                accentColor = colors.error,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setHistoryStatusFilter(HistoryFilter.IGNORED)
                }
            )
            HistoryFilterPill(
                label = "High Tip",
                selected = statusFilter == HistoryFilter.HIGH_TIP,
                accentColor = colors.primary,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.setHistoryStatusFilter(HistoryFilter.HIGH_TIP)
                }
            )
        }

        // 4. Slim +5 Pts Reward Strip
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.primary.copy(alpha = 0.10f),
            border = BorderStroke(0.75.dp, colors.primary.copy(alpha = 0.30f)),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(enabled = !isClaimingReward, onClick = handleWatchAd)
                .testTag("history_watch_ad_strip")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CardGiftcard,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = if (isClaimingReward) "Adding +5 Pts..." else "Watch short ad • Earn +5 Pts",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                CockpitStatusPill(
                    text = if (isAdLoading) "LOAD" else "+5 PTS",
                    color = colors.primary
                )
            }
        }

        // 5. Day-Grouped Minimal Ride Rows or Empty State
        if (orders.isEmpty()) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                CockpitEmptyState(
                    icon = Icons.Default.History,
                    message = if (searchQuery.isNotBlank()) {
                        "No rides matched \"$searchQuery\"."
                    } else {
                        "No ride history yet. Test a sample ride to preview."
                    },
                    actionLabel = if (searchQuery.isNotBlank()) "Clear Search" else "Simulate Ride",
                    onAction = {
                        if (searchQuery.isNotBlank()) viewModel.setHistorySearchQuery("")
                        else viewModel.simulateRideOffer()
                    }
                )
            }
        } else {
            val todayKey = remember { dayKeyFormat.format(Date()) }
            val yesterdayKey = remember {
                Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }.let { dayKeyFormat.format(it.time) }
            }
            val groupedOrders = remember(orders, todayKey, yesterdayKey) {
                orders.groupBy { order ->
                    val k = dayKeyFormat.format(Date(order.timestamp))
                    when (k) {
                        todayKey -> "TODAY"
                        yesterdayKey -> "YESTERDAY"
                        else -> dayLabelFormat.format(Date(order.timestamp)).uppercase(Locale.getDefault())
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .testTag("orders_history_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groupedOrders.forEach { (dayHeader, dayOrders) ->
                    item(key = "day_header_$dayHeader") {
                        CockpitSectionHeader(
                            title = dayHeader,
                            subtitle = "${dayOrders.count { it.isAccepted }} accepted • ₹${dayOrders.filter { it.isAccepted }.sumOf { it.fare.toInt() }}",
                            accentColor = colors.secondary
                        )
                    }
                    itemsIndexed(
                        items = dayOrders,
                        key = { _, order -> order.id }
                    ) { index, order ->
                        CompactRideRow(
                            order = order,
                            timeLabel = timeOnlyFormat.format(Date(order.timestamp)),
                            onClick = { selectedOrder = order }
                        )
                        if (index < dayOrders.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.outlineVariant.copy(alpha = 0.18f),
                                modifier = Modifier.padding(horizontal = 8.dp)
                            )
                        }
                    }
                }
                item { Spacer(modifier = Modifier.height(10.dp)) }
            }
        }
    }

    // Minimal Ride Detail Dialog (Full addresses, decision reason, Voice Replay, Delete)
    selectedOrder?.let { order ->
        val ratePerKm = order.dropDistanceKm?.takeIf { it > 0.0 }?.let {
            String.format(Locale.US, "₹%.1f/km", order.fare / it)
        }
        val replayVoice = {
            val target = TargetRideOffer(
                fare = order.fare,
                pickupDistance = order.pickupDistanceKm ?: 0.0,
                pickupLocation = order.pickupLocation,
                dropDistance = order.dropDistanceKm ?: 0.0,
                dropLocation = order.dropLocation
            )
            val speech = TTSManager.formatCleanVoiceAnnouncement(target, AppSettings.getVoiceLanguage(context))
            TTSManager.speak(context, speech, flush = true)
            Toast.makeText(context, speech, Toast.LENGTH_SHORT).show()
        }

        AlertDialog(
            onDismissRequest = { selectedOrder = null },
            containerColor = colors.surface,
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "₹${order.fare.toInt()}",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.Black,
                            fontFeatureSettings = "tnum",
                            color = colors.onSurface
                        )
                    )
                    CockpitStatusPill(
                        text = if (order.isAccepted) "ACCEPTED" else "SKIPPED",
                        color = if (order.isAccepted) colors.secondary else colors.error
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = fullDateFormat.format(Date(order.timestamp)) + (ratePerKm?.let { " • $it" } ?: ""),
                        style = MaterialTheme.typography.labelMedium.copy(color = colors.onSurfaceVariant)
                    )
                    DetailField(label = "Pickup (${formatKm(order.pickupDistanceKm)})", value = order.pickupLocation.ifBlank { "Pickup Point" })
                    DetailField(label = "Drop (${formatKm(order.dropDistanceKm)})", value = order.dropLocation.ifBlank { "Drop Destination" })
                    DetailField(label = "Decision", value = order.decisionReason.ifBlank { if (order.isAccepted) "Accepted" else "Skipped" })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = replayVoice,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Replay")
                        }
                        TextButton(
                            onClick = {
                                viewModel.deleteOrder(order.id)
                                selectedOrder = null
                            },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = colors.error, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Delete", color = colors.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { selectedOrder = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Close")
                }
            }
        )
    }

    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            containerColor = colors.surface,
            title = { Text("Clear All History?") },
            text = { Text("This will permanently remove all saved ride records from your phone.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearHistory()
                        showClearConfirmDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Clear All")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun CompactRideRow(
    order: OrderEntity,
    timeLabel: String,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val statusColor = if (order.isAccepted) colors.secondary else colors.error
    val pickupShort = remember(order.pickupLocation) {
        order.pickupLocation.substringBefore(" • ").trim().ifBlank { "Pickup" }
    }
    val dropShort = remember(order.dropLocation) {
        order.dropLocation.substringBefore(" • ").trim().ifBlank { "Drop" }
    }
    val distanceSummary = remember(order.pickupDistanceKm, order.dropDistanceKm) {
        buildString {
            order.pickupDistanceKm?.let { append("P ${String.format(Locale.US, "%.1f", it)}km") }
            order.dropDistanceKm?.let {
                if (isNotEmpty()) append(" • ")
                append("D ${String.format(Locale.US, "%.1f", it)}km")
            }
        }.ifBlank { order.decisionReason.take(28) }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        tonalElevation = 1.dp,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("order_card_${order.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left: bold tabular ₹fare + time
            Column(
                modifier = Modifier.width(64.dp),
                horizontalAlignment = Alignment.Start
            ) {
                Text(
                    text = "₹${order.fare.toInt()}",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.Black,
                        fontFeatureSettings = "tnum",
                        color = colors.onSurface
                    ),
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        color = colors.onSurfaceVariant
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }

            // Center: Pickup → Drop + distance / reason
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "$pickupShort → $dropShort",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = distanceSummary,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = 11.5.sp,
                        color = colors.onSurfaceVariant
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Right: Status dot + OK / SKIP + chevron
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = if (order.isAccepted) "OK" else "SKIP",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        color = statusColor
                    ),
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Default.ChevronRight,
                    contentDescription = "Details",
                    tint = colors.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun HistoryFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color = MaterialTheme.colorScheme.primary
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = if (selected) accentColor else colors.surface,
        border = BorderStroke(
            width = 0.75.dp,
            color = if (selected) accentColor else colors.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 16.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = OutfitFontFamily,
                    fontWeight = if (selected) FontWeight.Black else FontWeight.SemiBold,
                    color = if (selected) {
                        when (accentColor) {
                            colors.secondary -> colors.onSecondary
                            colors.error -> colors.onError
                            else -> colors.onPrimary
                        }
                    } else {
                        colors.onSurfaceVariant
                    }
                ),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun DetailField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = OutfitFontFamily,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurface
            )
        )
    }
}

private fun formatKm(km: Double?): String =
    if (km != null) String.format(Locale.US, "%.1f km", km) else "--"
