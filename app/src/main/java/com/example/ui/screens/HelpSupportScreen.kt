package com.example.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MarkChatRead
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.GlobalAdminManager
import com.example.PermissionUtils
import com.example.RestrictedSettingsGuideDialog
import com.example.support.AutoReplyResult
import com.example.support.DiagnosticCheckItem
import com.example.support.PointsPassSummary
import com.example.support.SupportCategory
import com.example.support.SupportConstants
import com.example.support.SupportTicketItem
import com.example.support.SupportViewModel
import com.example.support.UtrDiagnosticSummary
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.PrimaryEmerald

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HelpSupportScreen(
    onNavigateToSubscription: () -> Unit = {},
    onNavigateToPaymentVerification: () -> Unit = {},
    supportViewModel: SupportViewModel = viewModel(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by supportViewModel.uiState.collectAsState()
    var showRestrictedDialog by remember { mutableStateOf(false) }

    // Zero-permission Android Photo Picker (ImageOnly)
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            supportViewModel.onScreenshotSelected(context, uri)
        }
    }

    // Toast any screenshot compression error clearly
    LaunchedEffect(uiState.screenshotError) {
        val err = uiState.screenshotError
        if (!err.isNullOrBlank()) {
            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
            supportViewModel.clearScreenshotError()
        }
    }

    // Toast ticket submission confirmation
    LaunchedEffect(uiState.ticketSubmitFeedback) {
        val msg = uiState.ticketSubmitFeedback
        if (!msg.isNullOrBlank()) {
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    // Auto-refresh permission diagnostics & points/pass snapshot when returning from Android Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                supportViewModel.runAutoAcceptDiagnostics(context)
                supportViewModel.refreshPointsPassSnapshot()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .testTag("help_support_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Privacy-Safe Help Header Banner
        item {
            ElevatedCard(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.elevatedCardColors(
                    containerColor = MaterialTheme.colorScheme.surface
                ),
                elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = PrimaryEmerald.copy(alpha = 0.14f),
                        modifier = Modifier.size(46.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.SupportAgent,
                                contentDescription = "Help & Support",
                                tint = PrimaryEmerald,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Smart Help & Auto Health-Check",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Apni samasya chunein ya likhein — turant auto-check aur Hinglish solution milega. Zaroorat padne par Admin ko in-app ticket bhejein.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 2. Question Input + Quick-Tap Issue Chips
        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = CardDefaults.outlinedCardBorder(),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = "Apna Sawal Likhein ya Topic Chunein",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    OutlinedTextField(
                        value = uiState.queryInput,
                        onValueChange = { supportViewModel.onQueryChanged(it) },
                        placeholder = {
                            Text("Jaise: utr pending, auto accept, bubble gayab, points, update...")
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = "Search Help"
                            )
                        },
                        trailingIcon = {
                            if (uiState.queryInput.isNotEmpty()) {
                                IconButton(
                                    onClick = { supportViewModel.onQueryChanged("") },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Clear Question"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                focusManager.clearFocus()
                                supportViewModel.submitSearchQuery(context)
                            }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("support_query_input")
                    )

                    Button(
                        onClick = {
                            focusManager.clearFocus()
                            supportViewModel.submitSearchQuery(context)
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("support_ask_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Turant Jawab & Check Dekhein",
                            fontWeight = FontWeight.Bold
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

                    Text(
                        text = "Aam Samasyayein (1-Tap Check)",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    val quickChips = remember {
                        listOf(
                            SupportCategory.AUTO_ACCEPT,
                            SupportCategory.PAYMENT_UTR,
                            SupportCategory.OVERLAY_BUBBLE,
                            SupportCategory.POINTS_PASS,
                            SupportCategory.RESTRICTED_UPDATE
                        )
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        quickChips.forEach { category ->
                            val isSelected = uiState.selectedCategory == category
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    focusManager.clearFocus()
                                    supportViewModel.onSelectIssueChip(context, category)
                                },
                                label = {
                                    Text(
                                        text = category.chipText,
                                        style = MaterialTheme.typography.labelMedium.copy(
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    )
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("support_chip_${category.id.lowercase()}")
                            )
                        }
                    }
                }
            }
        }

        // 3. Smart Auto-Reply & Live Diagnostic Section
        uiState.autoReply?.let { reply ->
            item {
                SmartAutoReplyCard(
                    reply = reply,
                    diagnosticChecks = uiState.diagnosticChecks,
                    utrSummary = uiState.utrSummary,
                    isRefreshingUtr = uiState.isRefreshingUtr,
                    pointsPassSummary = uiState.pointsPassSummary,
                    isSyncingPointsPass = uiState.isSyncingPointsPass,
                    isCheckingUpdates = uiState.isCheckingUpdates,
                    updateStatusMessage = uiState.updateStatusMessage,
                    onFixDiagnostic = { item ->
                        when (item.id) {
                            "accessibility" -> PermissionUtils.openAccessibilitySettings(context)
                            "overlay" -> PermissionUtils.openOverlaySettings(context)
                            "battery" -> PermissionUtils.openBatteryOptimizationSettings(context)
                            "master_switch" -> supportViewModel.enableMasterAutomation(context)
                            "pass_mode" -> onNavigateToSubscription()
                        }
                    },
                    onRefreshDiagnostics = { supportViewModel.runAutoAcceptDiagnostics(context) },
                    onRefreshUtr = { supportViewModel.refreshPaymentUtrDiagnostic(context) },
                    onOpenPaymentCheck = onNavigateToPaymentVerification,
                    onOpenOemAutoStart = { PermissionUtils.openOemAutoStartSettings(context) },
                    onOpenBattery = { PermissionUtils.openBatteryOptimizationSettings(context) },
                    onOpenOverlay = { PermissionUtils.openOverlaySettings(context) },
                    onSyncPointsPass = { supportViewModel.syncPointsAndPass(context) },
                    onOpenStore = onNavigateToSubscription,
                    onOpenRestrictedGuide = { showRestrictedDialog = true },
                    onCheckUpdates = { supportViewModel.checkAppUpdates(context) },
                    onOpenInstallUnknownApps = { PermissionUtils.openInstallUnknownAppsSettings(context) },
                    onEscalateToAdmin = { supportViewModel.openEscalationForm(reply.category) }
                )
            }
        }

        // Direct escalation button even before picking a chip
        if (uiState.autoReply == null && !uiState.showEscalationForm) {
            item {
                OutlinedButton(
                    onClick = { supportViewModel.openEscalationForm(SupportCategory.OTHER) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("support_direct_escalate_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SupportAgent,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Still need help? Admin ko bhejein",
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // 4. Escalation Ticket Submission Card
        if (uiState.showEscalationForm) {
            item {
                SupportTicketFormCard(
                    selectedCategory = uiState.ticketCategory,
                    message = uiState.ticketMessage,
                    screenshotPreviewBitmap = uiState.screenshotPreviewBitmap,
                    screenshotInfoLabel = uiState.screenshotInfoLabel,
                    isCompressingScreenshot = uiState.isCompressingScreenshot,
                    isSubmittingTicket = uiState.isSubmittingTicket,
                    activeTicketCount = uiState.activeTicketCount,
                    canSubmitMoreTickets = uiState.canSubmitMoreTickets,
                    submitError = uiState.ticketSubmitError,
                    onSelectCategory = { supportViewModel.onTicketCategoryChanged(it) },
                    onMessageChanged = { supportViewModel.onTicketMessageChanged(it) },
                    onPickScreenshot = {
                        photoPickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    onRemoveScreenshot = { supportViewModel.clearScreenshot() },
                    onSubmitTicket = {
                        focusManager.clearFocus()
                        supportViewModel.submitSupportTicket(context)
                    },
                    onCloseForm = { supportViewModel.closeEscalationForm() }
                )
            }
        }

        // Ticket submission success feedback banner
        uiState.ticketSubmitFeedback?.let { feedback ->
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = PrimaryEmerald.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("support_ticket_success_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "Submitted",
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = feedback,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        // 5. Real-Time "Mere Support Tickets" Section
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Mere Support Tickets",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = (if (uiState.canSubmitMoreTickets) PrimaryEmerald else AmberAccent).copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${uiState.activeTicketCount}/${SupportConstants.MAX_ACTIVE_TICKETS} Active",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = if (uiState.canSubmitMoreTickets) PrimaryEmerald else AmberAccent
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (uiState.isLoadingTickets) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp))
                }
            }
        } else if (!uiState.ticketsError.isNullOrBlank()) {
            item {
                OutlinedCard(
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = uiState.ticketsError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else if (uiState.tickets.isEmpty()) {
            item {
                OutlinedCard(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.outlinedCardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("support_tickets_empty_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = "Abhi tak koi support ticket nahi bheja gaya hai",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Pehle upar Smart Auto-Help try karein. Samasya na solve ho to Admin ko ticket bhej sakte hain.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(
                items = uiState.tickets,
                key = { it.ticketId }
            ) { ticket ->
                SupportTicketCard(ticket = ticket)
            }
        }

        item {
            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showRestrictedDialog) {
        RestrictedSettingsGuideDialog(
            onDismiss = { showRestrictedDialog = false }
        )
    }
}

@Composable
private fun SmartAutoReplyCard(
    reply: AutoReplyResult,
    diagnosticChecks: List<DiagnosticCheckItem>,
    utrSummary: UtrDiagnosticSummary,
    isRefreshingUtr: Boolean,
    pointsPassSummary: PointsPassSummary,
    isSyncingPointsPass: Boolean,
    isCheckingUpdates: Boolean,
    updateStatusMessage: String?,
    onFixDiagnostic: (DiagnosticCheckItem) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onRefreshUtr: () -> Unit,
    onOpenPaymentCheck: () -> Unit,
    onOpenOemAutoStart: () -> Unit,
    onOpenBattery: () -> Unit,
    onOpenOverlay: () -> Unit,
    onSyncPointsPass: () -> Unit,
    onOpenStore: () -> Unit,
    onOpenRestrictedGuide: () -> Unit,
    onCheckUpdates: () -> Unit,
    onOpenInstallUnknownApps: () -> Unit,
    onEscalateToAdmin: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_auto_reply_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = "Auto Reply",
                    tint = PrimaryEmerald,
                    modifier = Modifier.size(22.dp)
                )
                Text(
                    text = reply.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Text(
                text = reply.answerHinglish,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (reply.steps.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    reply.steps.forEachIndexed { index, step ->
                        Text(
                            text = "${index + 1}. $step",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // (a) Auto-Accept Live 5-Point Health Check
            AnimatedVisibility(visible = reply.showAutoAcceptDiagnostics) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Live System Health Check",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        TextButton(
                            onClick = onRefreshDiagnostics,
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh Diagnostics",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Re-check")
                        }
                    }

                    diagnosticChecks.forEach { check ->
                        DiagnosticStatusRow(
                            item = check,
                            onFixClick = { onFixDiagnostic(check) }
                        )
                    }
                }
            }

            // (b) Payment / UTR Live Diagnostic
            AnimatedVisibility(visible = reply.showPaymentDiagnostics) {
                PaymentDiagnosticBox(
                    summary = utrSummary,
                    isRefreshing = isRefreshingUtr,
                    onRefresh = onRefreshUtr,
                    onOpenPaymentCheck = onOpenPaymentCheck
                )
            }

            // (c) Overlay Bubble OEM / Battery Actions
            AnimatedVisibility(visible = reply.showOverlayOemHelp) {
                val brand = remember { PermissionUtils.getDeviceBrandName() }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = AmberAccent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Aapka device: $brand. Bubble stable rakhne ke liye teeno settings allow karein:",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    OutlinedButton(
                        onClick = onOpenOemAutoStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("support_fix_autostart_button")
                    ) {
                        Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("OEM Auto-Start Settings Kholein")
                    }
                    OutlinedButton(
                        onClick = onOpenBattery,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("support_fix_battery_button")
                    ) {
                        Icon(Icons.Default.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Battery Unrestricted Karein")
                    }
                    OutlinedButton(
                        onClick = onOpenOverlay,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("support_fix_overlay_button")
                    ) {
                        Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Overlay Permission Check Karein")
                    }
                }
            }

            // (d) Live Points / Ads / Pass Status Card
            AnimatedVisibility(visible = reply.showPointsPassHelp) {
                PointsPassDiagnosticBox(
                    summary = pointsPassSummary,
                    isSyncing = isSyncingPointsPass,
                    onSyncRefresh = onSyncPointsPass,
                    onOpenStore = onOpenStore
                )
            }

            // (e) Restricted Settings & App Update Actions
            AnimatedVisibility(visible = reply.showRestrictedAndUpdateActions) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onOpenRestrictedGuide,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("support_open_restricted_guide_button")
                    ) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Restricted Settings Guide Kholein", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onCheckUpdates,
                        enabled = !isCheckingUpdates,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("support_check_updates_button")
                    ) {
                        if (isCheckingUpdates) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (isCheckingUpdates) "Checking Updates..." else "Latest App Update Check Karein")
                    }
                    OutlinedButton(
                        onClick = onOpenInstallUnknownApps,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        Text("Install Unknown Apps Permission Check Karein")
                    }
                    if (!updateStatusMessage.isNullOrBlank()) {
                        Text(
                            text = updateStatusMessage,
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            OutlinedButton(
                onClick = onEscalateToAdmin,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("support_escalate_button")
            ) {
                Icon(
                    imageVector = Icons.Default.SupportAgent,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Still need help? Admin ko bhejein",
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun DiagnosticStatusRow(
    item: DiagnosticCheckItem,
    onFixClick: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val okBg = if (isDark) Color(0xFF102A22) else Color(0xFFECFDF5)
    val badBg = if (isDark) Color(0xFF2B181A) else Color(0xFFFEF2F2)
    val okColor = PrimaryEmerald
    val badColor = MaterialTheme.colorScheme.error

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (item.isHealthy) okBg else badBg,
        border = BorderStroke(
            width = 1.dp,
            color = (if (item.isHealthy) okColor else badColor).copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_diag_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (item.isHealthy) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = if (item.isHealthy) "Healthy" else "Needs Fix",
                tint = if (item.isHealthy) okColor else badColor,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = item.statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!item.isHealthy && !item.actionLabel.isNullOrBlank()) {
                Button(
                    onClick = onFixClick,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = badColor),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("support_diag_fix_${item.id}")
                ) {
                    Text(
                        text = item.actionLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun PaymentDiagnosticBox(
    summary: UtrDiagnosticSummary,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenPaymentCheck: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_utr_diagnostic_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Payment,
                        contentDescription = null,
                        tint = PrimaryEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (!summary.lastUtr.isNullOrBlank()) "Last UTR: ${summary.lastUtr}" else "Payment Status",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = when (summary.status) {
                        "APPROVED", "VERIFIED" -> PrimaryEmerald.copy(alpha = 0.16f)
                        "REJECTED", "ERROR" -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
                        else -> AmberAccent.copy(alpha = 0.18f)
                    }
                ) {
                    Text(
                        text = summary.status,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        color = when (summary.status) {
                            "APPROVED", "VERIFIED" -> PrimaryEmerald
                            "REJECTED", "ERROR" -> MaterialTheme.colorScheme.error
                            else -> Color(0xFFB45309)
                        },
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = summary.explanation,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = "Note: Bank SMS confirmation ke baad verification me lagbhag 2 minute lagte hain.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onRefresh,
                    enabled = !isRefreshing,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("support_utr_refresh_button")
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Refresh", maxLines = 1)
                }
                FilledTonalButton(
                    onClick = onOpenPaymentCheck,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("support_open_payment_screen_button")
                ) {
                    Text("Payment Check", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun PointsPassDiagnosticBox(
    summary: PointsPassSummary,
    isSyncing: Boolean,
    onSyncRefresh: () -> Unit,
    onOpenStore: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_points_pass_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Live Account Balance & Pass",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = "• Points Balance: ${summary.pointsBalance} Pts",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = "• Active Pass: ${summary.activePassType} (${summary.passStatusLabel})",
                style = MaterialTheme.typography.bodySmall
            )
            val expiryText = if (summary.passExpiryTimestamp > 0L) {
                GlobalAdminManager.formatDateTime(summary.passExpiryTimestamp)
            } else {
                "N/A"
            }
            Text(
                text = "• Pass Expiry: $expiryText",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                text = "• Remove Ads: ${if (summary.isRemoveAdsActive) "Active" else "Off"}",
                style = MaterialTheme.typography.bodySmall
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onSyncRefresh,
                    enabled = !isSyncing,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("support_sync_points_button")
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Sync Refresh", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenStore,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Pass & Store", maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SupportTicketFormCard(
    selectedCategory: SupportCategory,
    message: String,
    screenshotPreviewBitmap: android.graphics.Bitmap?,
    screenshotInfoLabel: String?,
    isCompressingScreenshot: Boolean,
    isSubmittingTicket: Boolean,
    activeTicketCount: Int,
    canSubmitMoreTickets: Boolean,
    submitError: String?,
    onSelectCategory: (SupportCategory) -> Unit,
    onMessageChanged: (String) -> Unit,
    onPickScreenshot: () -> Unit,
    onRemoveScreenshot: () -> Unit,
    onSubmitTicket: () -> Unit,
    onCloseForm: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_ticket_form_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Admin Ko Support Ticket Bhejein",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
                IconButton(
                    onClick = onCloseForm,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Close Ticket Form")
                }
            }

            if (!canSubmitMoreTickets) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberAccent.copy(alpha = 0.15f),
                    border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Aapke pehle se $activeTicketCount active tickets open hain (max ${SupportConstants.MAX_ACTIVE_TICKETS}). Purane ticket resolve hone ke baad naya bhejein.",
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Text(
                text = "Category Chunein",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SupportCategory.entries.forEach { cat ->
                    AssistChip(
                        onClick = { onSelectCategory(cat) },
                        label = {
                            Text(
                                text = cat.label,
                                fontWeight = if (selectedCategory == cat) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        colors = AssistChipDefaults.assistChipColors(
                            containerColor = if (selectedCategory == cat) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surface
                            }
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }

            OutlinedTextField(
                value = message,
                onValueChange = onMessageChanged,
                label = { Text("Apni samasya detail me likhein") },
                placeholder = { Text("Jaise: Maine ₹49 pay kiya aur UTR 4267... daala hai, abhi tak pass active nahi hua.") },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("support_ticket_message_input")
            )

            // Zero-permission Photo Picker Screenshot Upload
            OutlinedButton(
                onClick = onPickScreenshot,
                enabled = !isCompressingScreenshot && !isSubmittingTicket,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("support_pick_screenshot_button")
            ) {
                if (isCompressingScreenshot) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("Screenshot Compress Ho Raha Hai...")
                } else {
                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (screenshotPreviewBitmap != null) "Screenshot Badlein (Optional)"
                        else "Screenshot Jodein (Optional)"
                    )
                }
            }

            if (screenshotPreviewBitmap != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Image(
                            bitmap = screenshotPreviewBitmap.asImageBitmap(),
                            contentDescription = "Selected Screenshot Preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(10.dp))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Screenshot Taiyaar Hai",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = PrimaryEmerald
                            )
                            if (!screenshotInfoLabel.isNullOrBlank()) {
                                Text(
                                    text = screenshotInfoLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        IconButton(
                            onClick = onRemoveScreenshot,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("support_remove_screenshot_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Remove Screenshot",
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            Text(
                text = "Auto-Diagnostics Included: App version, Android SDK, phone model, permissions aur active pass status automatically attach hoga taaki jaldi help mil sake.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (!submitError.isNullOrBlank()) {
                Text(
                    text = submitError,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.error
                )
            }

            Button(
                onClick = onSubmitTicket,
                enabled = canSubmitMoreTickets && !isSubmittingTicket && !isCompressingScreenshot,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("support_submit_ticket_button")
            ) {
                if (isSubmittingTicket) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Bheja Ja Raha Hai...")
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Ticket Submit Karein", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun SupportTicketCard(ticket: SupportTicketItem) {
    val statusColor = when (ticket.status) {
        "RESOLVED", "AUTO_RESOLVED" -> PrimaryEmerald
        "NEEDS_ADMIN", "OPEN" -> AmberAccent
        "CLOSED" -> MaterialTheme.colorScheme.onSurfaceVariant
        else -> MaterialTheme.colorScheme.primary
    }

    OutlinedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("support_ticket_card_${ticket.ticketId}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = ticket.category.label,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = statusColor.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = ticket.status,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = statusColor
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (ticket.createdAtMs > 0L) {
                Text(
                    text = "Submitted: ${GlobalAdminManager.formatDateTime(ticket.createdAtMs)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Text(
                text = ticket.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!ticket.screenshotBase64.isNullOrBlank()) {
                Text(
                    text = "Screenshot attached",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            val hasAdminReply = !ticket.adminReply.isNullOrBlank() || ticket.replies.isNotEmpty()
            if (hasAdminReply) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = PrimaryEmerald.copy(alpha = 0.1f),
                    border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.MarkChatRead,
                                contentDescription = "Support Reply",
                                tint = PrimaryEmerald,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = when {
                                    ticket.status == "AUTO_RESOLVED" -> "Auto-Resolved Solution"
                                    !ticket.resolvedBy.isNullOrBlank() -> "Admin Reply (${ticket.resolvedBy})"
                                    else -> "Admin Reply"
                                },
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = PrimaryEmerald
                            )
                        }

                        if (!ticket.adminReply.isNullOrBlank()) {
                            Text(
                                text = ticket.adminReply,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        ticket.replies.forEach { replyItem ->
                            Text(
                                text = "${replyItem.sender}: ${replyItem.message}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}
