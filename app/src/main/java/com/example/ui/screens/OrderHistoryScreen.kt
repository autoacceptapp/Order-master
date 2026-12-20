package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NearMe
import androidx.compose.material.icons.filled.PinDrop
import android.app.Activity
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.example.RewardedAdManager
import com.example.LicenseManager
import com.example.ui.theme.AmberAccent
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.VolumeUp
import com.example.AppSettings
import com.example.TTSManager
import com.example.TargetRideOffer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.OrderEntity
import com.example.ui.HistoryFilter
import androidx.compose.foundation.BorderStroke
import com.example.ui.OrderMasterViewModel
import com.example.ui.components.CockpitKpiTile
import com.example.ui.components.CockpitSectionHeader
import com.example.ui.components.CockpitStatusPill
import com.example.ui.theme.AmberBright
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.CardGlassSurface
import com.example.ui.theme.DarkElevatedSurface
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.ErrorLight
import com.example.ui.theme.PrimaryEmerald
import com.example.ui.theme.SuccessBright
import com.example.ui.theme.SurfaceStroke
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderHistoryScreen(
    viewModel: OrderMasterViewModel,
    modifier: Modifier = Modifier
) {
    val orders by viewModel.orderHistory.collectAsState()
    val totalOrdersCount by viewModel.totalOrdersCount.collectAsState()
    val searchQuery by viewModel.historySearchQuery.collectAsState()
    val statusFilter by viewModel.historyStatusFilter.collectAsState()
    var showClearConfirmDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val isAdLoading by RewardedAdManager.isLoadingState.collectAsState()
    val isAdNoFill by RewardedAdManager.isNoFillState.collectAsState()
    val isAdFailed by RewardedAdManager.isAdFailedState.collectAsState()
    val adErrorMessage by RewardedAdManager.lastErrorMessage.collectAsState()
    val hasAdFailure = (isAdNoFill || isAdFailed) && !isAdLoading && !RewardedAdManager.isAdLoaded()

    var isClaimingReward by remember { mutableStateOf(false) }

    val handleWatchAd: () -> Unit = {
        var act: Activity? = null
        var ctx = context
        while (ctx is android.content.ContextWrapper) {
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
                        Toast.makeText(context, "Video completed! Claiming 5 Points...", Toast.LENGTH_SHORT).show()
                        val result = LicenseManager.claimAdReward()
                        result.fold(
                            onSuccess = { newBal ->
                                Toast.makeText(
                                    context,
                                    "🎉 5 Points claimed successfully! New Balance: $newBal pts",
                                    Toast.LENGTH_LONG
                                ).show()
                            },
                            onFailure = { err ->
                                Toast.makeText(
                                    context,
                                    "Failed to claim points: ${err.message ?: "Unknown error"}",
                                    Toast.LENGTH_SHORT
                                ).show()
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

    val dateFormat = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }
    val acceptedInView = remember(orders) { orders.count { it.isAccepted } }
    val totalKamaiInr = remember(orders) { orders.filter { it.isAccepted }.sumOf { it.fare.toInt() } }
    val avgFarePerAccepted = remember(totalKamaiInr, acceptedInView) {
        if (acceptedInView > 0) "₹${totalKamaiInr / acceptedInView}" else "--"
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
        // Earnings & Acceptance Telemetry Card
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = DarkSurface),
            border = BorderStroke(1.dp, SurfaceStroke),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CockpitSectionHeader(
                    title = "SHIFT RIDES & EARNINGS",
                    trailing = {
                        CockpitStatusPill(
                            text = "${(acceptRatio * 100).toInt()}% ACCEPT",
                            color = PrimaryEmerald
                        )
                    }
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("history_kamai_summary_bar"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CockpitKpiTile(
                        value = "₹$totalKamaiInr",
                        label = "Total Kamai",
                        accentColor = AmberBright,
                        modifier = Modifier.weight(1f)
                    )
                    CockpitKpiTile(
                        value = "$acceptedInView/${orders.size}",
                        label = "Li Gayi",
                        accentColor = PrimaryEmerald,
                        modifier = Modifier.weight(1f)
                    )
                    CockpitKpiTile(
                        value = avgFarePerAccepted,
                        label = "Avg / Ride",
                        accentColor = BlueAccent,
                        modifier = Modifier.weight(1f)
                    )
                }

                LinearProgressIndicator(
                    progress = { acceptRatio.coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = PrimaryEmerald,
                    trackColor = DarkElevatedSurface
                )
            }
        }

        // Search Bar & Clear Button Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { viewModel.setHistorySearchQuery(it) },
                placeholder = { Text("Jagah, kiraya ya wajah likhein...", fontSize = 13.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { viewModel.setHistorySearchQuery("") },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear search",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("history_search_input"),
                shape = RoundedCornerShape(16.dp),
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = DarkSurface,
                    unfocusedContainerColor = DarkSurface,
                    focusedBorderColor = PrimaryEmerald,
                    unfocusedBorderColor = SurfaceStroke
                )
            )

            if (orders.isNotEmpty() || searchQuery.isNotEmpty()) {
                IconButton(
                    onClick = { showClearConfirmDialog = true },
                    modifier = Modifier
                        .size(48.dp)
                        .background(
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
                            RoundedCornerShape(14.dp)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteSweep,
                        contentDescription = "Clear History",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // Status Filter Chips Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = statusFilter == HistoryFilter.ALL,
                onClick = { viewModel.setHistoryStatusFilter(HistoryFilter.ALL) },
                label = {
                    Text(
                        "All ($totalOrdersCount)",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            )
            FilterChip(
                selected = statusFilter == HistoryFilter.ACCEPTED,
                onClick = { viewModel.setHistoryStatusFilter(HistoryFilter.ACCEPTED) },
                label = {
                    Text(
                        "Accepted",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            )
            FilterChip(
                selected = statusFilter == HistoryFilter.IGNORED,
                onClick = { viewModel.setHistoryStatusFilter(HistoryFilter.IGNORED) },
                label = {
                    Text(
                        "Skipped",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            )
            FilterChip(
                selected = statusFilter == HistoryFilter.HIGH_TIP,
                onClick = { viewModel.setHistoryStatusFilter(HistoryFilter.HIGH_TIP) },
                label = {
                    Text(
                        "High Tip",
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.CardGiftcard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(16.dp)
                    )
                },
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            )
        }

        // Earn Free Points Banner in History
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = CardGlassSurface
            ),
            border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.35f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("history_reward_ad_card")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.CardGiftcard,
                        contentDescription = null,
                        tint = AmberBright,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Points Kam Hai? Free +5 Pts",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (hasAdFailure) {
                            Text(
                                text = adErrorMessage ?: RewardedAdManager.NO_FILL_USER_MESSAGE,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = AmberBright
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = handleWatchAd,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberAccent,
                        contentColor = Color.Black
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("history_watch_ad_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = when {
                            isAdLoading && !RewardedAdManager.isAdLoaded() -> "Load Ho Raha..."
                            hasAdFailure -> "Retry (+5 Pts)"
                            else -> "Ad Dekhein (+5 Pts)"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Order List or Empty State
        if (orders.isEmpty()) {
            EmptyHistoryView(
                searchQuery = searchQuery,
                onSimulate = { viewModel.simulateRideOffer() },
                modifier = Modifier.weight(1f)
            )
        } else {
            val dayKeyFormat = remember { SimpleDateFormat("yyyyMMdd", Locale.US) }
            val dayLabelFormat = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }
            val todayKey = remember { dayKeyFormat.format(Date()) }
            val yesterdayKey = remember {
                val cal = java.util.Calendar.getInstance()
                cal.add(java.util.Calendar.DAY_OF_YEAR, -1)
                dayKeyFormat.format(cal.time)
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                groupedOrders.forEach { (dayHeader, dayOrders) ->
                    item(key = "day_header_$dayHeader") {
                        CockpitSectionHeader(
                            title = dayHeader,
                            subtitle = "${dayOrders.count { it.isAccepted }} accepted • ₹${dayOrders.filter { it.isAccepted }.sumOf { it.fare.toInt() }}",
                            accentColor = MaterialTheme.colorScheme.secondary
                        )
                    }
                    items(dayOrders, key = { it.id }) { order ->
                        OrderHistoryCard(
                            order = order,
                            formattedDate = dateFormat.format(Date(order.timestamp)),
                            onDelete = { viewModel.deleteOrder(order.id) }
                        )
                    }
                }
            }
        }
    }

    // Confirmation dialog before wiping history
    if (showClearConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showClearConfirmDialog = false },
            title = { Text("Saari Ride History Hatayein?") },
            text = { Text("Isse aapke phone me save saari purani rides ka record hamesha ke liye delete ho jayega.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.clearHistory()
                        showClearConfirmDialog = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("Sab Hatayein")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearConfirmDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Rukhein")
                }
            }
        )
    }
}

/**
 * Individual historical order evaluation card showing full complete details:
 * 1. Fare Amount (₹)
 * 2. Pickup Distance (km)
 * 3. Pickup Landmark & Full Address
 * 4. Drop Distance (km)
 * 5. Drop Landmark & Full Address
 * Plus calculated Rate/KM, order type tag, voice re-announcer, and raw text modal.
 */
@Composable
private fun OrderHistoryCard(
    order: OrderEntity,
    formattedDate: String,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    val isAccepted = order.isAccepted
    val badgeBg = if (isAccepted) SuccessBright else ErrorLight
    var showDetailsDialog by remember { mutableStateOf(false) }

    // Parse landmark and full address components
    val (pickupLandmark, pickupAddress) = remember(order.pickupLocation) {
        if (order.pickupLocation.contains(" • ")) {
            order.pickupLocation.substringBefore(" • ").trim() to order.pickupLocation.substringAfter(" • ").trim()
        } else {
            order.pickupLocation.trim().ifBlank { "Pickup Point" } to ""
        }
    }

    val (dropLandmark, dropAddress) = remember(order.dropLocation) {
        if (order.dropLocation.contains(" • ")) {
            order.dropLocation.substringBefore(" • ").trim() to order.dropLocation.substringAfter(" • ").trim()
        } else {
            order.dropLocation.trim().ifBlank { "Drop Destination" } to ""
        }
    }

    val orderType = remember(order.decisionReason) {
        when {
            order.decisionReason.contains("Auto Boost", ignoreCase = true) -> "Auto Boost"
            order.decisionReason.contains("Auto", ignoreCase = true) -> "Auto"
            order.decisionReason.contains("Bike", ignoreCase = true) -> "Bike"
            else -> "Rapido Ride"
        }
    }

    val ratePerKm = remember(order.fare, order.dropDistanceKm) {
        val drop = order.dropDistanceKm
        if (drop != null && drop > 0.0) {
            String.format(Locale.US, "₹%.1f / KM", order.fare / drop)
        } else null
    }

    val handleAnnounce = {
        val target = TargetRideOffer(
            fare = order.fare,
            pickupDistance = order.pickupDistanceKm ?: 0.0,
            pickupLocation = order.pickupLocation,
            dropDistance = order.dropDistanceKm ?: 0.0,
            dropLocation = order.dropLocation
        )
        val lang = AppSettings.getVoiceLanguage(context)
        val speech = TTSManager.formatCleanVoiceAnnouncement(target, lang)
        TTSManager.speak(context, speech, flush = true)
        Toast.makeText(context, "🔊 $speech", Toast.LENGTH_SHORT).show()
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("order_card_${order.id}")
            .clickable { showDetailsDialog = true },
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        border = BorderStroke(1.dp, SurfaceStroke.copy(alpha = 0.8f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Row 1: Timestamp + Order Type Tag + Status Badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = formattedDate,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    // Order Type Pill (e.g. Auto Boost)
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = AmberAccent.copy(alpha = 0.18f)
                    ) {
                        Text(
                            text = orderType,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 10.sp
                            ),
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }

                // Decision Status Badge
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = badgeBg.copy(alpha = 0.12f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = if (isAccepted) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = badgeBg,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = if (isAccepted) "LI GAYI" else "CHHODI GAYI",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = badgeBg,
                                fontSize = 11.sp
                            )
                        )
                    }
                }
            }

            // Row 2: Fare, Rate per KM, Distance Badges & Voice Replay
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "₹${order.fare.toInt()}",
                        style = MaterialTheme.typography.headlineMedium.copy(
                            fontWeight = FontWeight.Black,
                            color = MaterialTheme.colorScheme.primary
                        )
                    )
                    ratePerKm?.let { rate ->
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                        ) {
                            Text(
                                text = rate,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontSize = 11.sp
                                ),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Quick Voice Re-announcer button
                    IconButton(
                        onClick = handleAnnounce,
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant,
                                CircleShape
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Hear announcement",
                            tint = AmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    // Delete button
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete record",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Row 3: Structured Route (Pickup & Drop complete details)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = CardGlassSurface,
                border = BorderStroke(1.dp, SurfaceStroke.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Pickup Section
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                                .background(PrimaryEmerald.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.NearMe,
                                contentDescription = "Pickup Location",
                                tint = SuccessBright,
                                modifier = Modifier.size(12.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = pickupLandmark,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                                order.pickupDistanceKm?.let { dist ->
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = PrimaryEmerald.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "${String.format(Locale.US, "%.1f", dist)} km",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = SuccessBright,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp
                                            ),
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }

                            if (pickupAddress.isNotBlank()) {
                                Text(
                                    text = pickupAddress,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Route connector line
                    Row(modifier = Modifier.padding(start = 8.dp)) {
                        Box(
                            modifier = Modifier
                                .width(2.dp)
                                .height(14.dp)
                                .background(SurfaceStroke)
                        )
                    }

                    // Drop Section
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(18.dp)
                                .background(ErrorLight.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.PinDrop,
                                contentDescription = "Drop Location",
                                tint = ErrorLight,
                                modifier = Modifier.size(12.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = dropLandmark,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                                order.dropDistanceKm?.let { dist ->
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = ErrorLight.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "${String.format(Locale.US, "%.1f", dist)} km",
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = ErrorLight,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp
                                            ),
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }

                            if (dropAddress.isNotBlank()) {
                                Text(
                                    text = dropAddress,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // Row 4: Exact Decision Reason & Details Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = order.decisionReason,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (isAccepted) SuccessBright else ErrorLight,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp
                    ),
                    modifier = Modifier.weight(1f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                TextButton(
                    onClick = { showDetailsDialog = true },
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Poori Jaankari",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }

    // Comprehensive Order Detail Dialog
    if (showDetailsDialog) {
        AlertDialog(
            onDismissRequest = { showDetailsDialog = false },
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Ride Jaankari • ₹${order.fare.toInt()}",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Black)
                    )
                }
            },
            text = {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    // Summary row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Status:", style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = if (isAccepted) "LI GAYI" else "CHHODI GAYI",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = badgeBg
                            )
                        )
                    }

                    ratePerKm?.let { rate ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "Rate:", style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = rate,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }

                    // Detailed Pickup
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "🟢 Grahak Tak (Pickup): ${order.pickupDistanceKm?.let { "$it km" } ?: "N/A"}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = SuccessBright
                            )
                        )
                        Text(
                            text = pickupLandmark,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                        )
                        if (pickupAddress.isNotBlank()) {
                            Text(
                                text = pickupAddress,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                            )
                        }
                    }

                    // Detailed Drop
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "🔴 Drop Jagah: ${order.dropDistanceKm?.let { "$it km" } ?: "N/A"}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = ErrorLight
                            )
                        )
                        Text(
                            text = dropLandmark,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                        )
                        if (dropAddress.isNotBlank()) {
                            Text(
                                text = dropAddress,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                            )
                        }
                    }

                    // Decision Reason
                    Text(
                        text = "Faisla: ${order.decisionReason}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Medium,
                            color = if (isAccepted) SuccessBright else ErrorLight
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { showDetailsDialog = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Band Karein")
                }
            },
            dismissButton = {
                FilledTonalButton(
                    onClick = handleAnnounce,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Sunke Samjho")
                }
            }
        )
    }
}

@Composable
private fun EmptyHistoryView(
    searchQuery: String,
    onSimulate: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(30.dp)
                )
            }

            Text(
                text = if (searchQuery.isNotBlank()) "'$searchQuery' Ki Koi Ride Nahi Mili" else "Abhi Koi Ride Record Nahi Hai",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )

            Text(
                text = if (searchQuery.isNotBlank())
                    "Search clear karke ya 'Sabhi' filter chunein."
                else
                    "Screen par jo bhi ride offer aayega, uska poora hisaab yahan save hoga.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            if (searchQuery.isBlank() && com.example.BuildConfig.DEBUG) {
                Spacer(modifier = Modifier.height(4.dp))
                FilledTonalButton(
                    onClick = onSimulate,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Demo Ride Test Karein")
                }
            }
        }
    }
}
