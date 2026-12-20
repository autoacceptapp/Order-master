package com.example.ui.screens

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.AccessStatus
import com.example.ActivityLogEntry
import com.example.AppSettings
import com.example.FeatureIds
import com.example.LicenseManager
import com.example.LogSeverity
import com.example.PassManager
import com.example.PermissionUtils
import com.example.SettingsState
import com.example.SmartOptimizationTip
import com.example.data.PaymentVerificationRepository
import com.example.data.PaymentVerificationState
import com.example.ui.OrderMasterViewModel
import com.example.ui.components.AppTutorialGuideDialog
import com.example.ui.components.CockpitKpiTile
import com.example.ui.components.CockpitSectionHeader
import com.example.ui.components.CockpitStatusPill
import com.example.ui.components.launchRapidoCaptainApp
import com.example.ui.theme.OutfitFontFamily
import kotlinx.coroutines.launch

@Composable
fun HomeScreen(
    viewModel: OrderMasterViewModel,
    onNavigateToSettings: () -> Unit,
    onOpenRestrictedSettingsGuide: () -> Unit,
    onNavigateToFilters: () -> Unit = {},
    onTriggerGoogleSignIn: () -> Unit = {},
    onNavigateToSubscription: () -> Unit = {},
    onNavigateToPaymentVerification: () -> Unit = {},
    onNavigateToHelpSupport: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val settingsState by viewModel.settingsState.collectAsState()
    val acceptedEarningsInr by viewModel.acceptedEarningsInr.collectAsState()
    val totalOrdersCount by viewModel.totalOrdersCount.collectAsState()
    val acceptedOrdersCount by viewModel.acceptedOrdersCount.collectAsState()
    val smartSnapshot by viewModel.smartEngineSnapshot.collectAsState()
    val liveLogs by viewModel.liveLogs.collectAsState()
    val accessStatus by LicenseManager.accessStatus.collectAsState()
    val unlockedFeatures by LicenseManager.unlockedFeatures.collectAsState()
    val lockedFeatures by LicenseManager.lockedFeatures.collectAsState()

    var showTutorialDialog by remember { mutableStateOf(false) }
    var expandLogs by remember { mutableStateOf(false) }
    var isServiceRunningInSystem by remember {
        mutableStateOf(AppSettings.isAccessibilityServiceEnabled(context))
    }
    var isOverlayEnabled by remember {
        mutableStateOf(PermissionUtils.canDrawOverlays(context))
    }
    var isBatteryUnrestricted by remember {
        mutableStateOf(PermissionUtils.isIgnoringBatteryOptimizations(context))
    }
    var awaitingAccessibilityReturn by remember { mutableStateOf(false) }

    val pendingVerificationState by PaymentVerificationRepository.defaultInstance.verificationState.collectAsState()
    var persistedPendingUtr by remember {
        mutableStateOf(PaymentVerificationRepository.defaultInstance.loadPersistedPendingUtr(context))
    }

    // Refresh permissions + check pending UPI payment on resume
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val accessibilityNow = AppSettings.isAccessibilityServiceEnabled(context)
                isServiceRunningInSystem = accessibilityNow
                isOverlayEnabled = PermissionUtils.canDrawOverlays(context)
                isBatteryUnrestricted = PermissionUtils.isIgnoringBatteryOptimizations(context)

                if (awaitingAccessibilityReturn) {
                    awaitingAccessibilityReturn = false
                    if (!accessibilityNow && PermissionUtils.isAndroid13OrHigher()) {
                        onOpenRestrictedSettingsGuide()
                    }
                }

                coroutineScope.launch {
                    val activatedTier = PaymentVerificationRepository.defaultInstance
                        .checkPersistedPendingSilentlyForHome(context)
                    persistedPendingUtr = PaymentVerificationRepository.defaultInstance
                        .loadPersistedPendingUtr(context)
                    if (activatedTier != null) {
                        Toast.makeText(
                            context,
                            "Payment verified! ${activatedTier.title} active.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        if (!LicenseManager.hasLoadedLicensing) {
            PassManager.verifyServerPassStatus(context)
        }
        val activatedTier = PaymentVerificationRepository.defaultInstance
            .checkPersistedPendingSilentlyForHome(context)
        persistedPendingUtr = PaymentVerificationRepository.defaultInstance
            .loadPersistedPendingUtr(context)
        if (activatedTier != null) {
            Toast.makeText(
                context,
                "Payment verified! ${activatedTier.title} active.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val isAutomationActive = settingsState.isAutoAcceptEnabled && isServiceRunningInSystem
    val isProMode = remember(accessStatus) {
        when (val s = accessStatus) {
            is AccessStatus.PassActive -> s.passTier.isProPass && s.remainingTimeMs > 0
            is AccessStatus.TrialActive -> s.remainingTimeMs > 0
            else -> false
        }
    }
    val hasAnyAutoCapability = remember(accessStatus, unlockedFeatures, lockedFeatures) {
        LicenseManager.hasAnyAutoAcceptCapability() &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)
    }
    val hasVoiceUnlocked = remember(accessStatus, unlockedFeatures, lockedFeatures) {
        LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE) &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.TTS_VOICE)
    }
    val hasOverlayUnlocked = remember(accessStatus, unlockedFeatures, lockedFeatures) {
        LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY) &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.FLOATING_OVERLAY)
    }

    val missingPermissionsCount = listOf(
        isServiceRunningInSystem,
        isOverlayEnabled,
        isBatteryUnrestricted
    ).count { !it }

    val pulseScaleState = if (isAutomationActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "hero_pulse")
        infiniteTransition.animateFloat(
            initialValue = 0.985f,
            targetValue = 1.015f,
            animationSpec = infiniteRepeatable(
                animation = tween(1250, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "hero_pulse_scale"
        )
    } else {
        remember { mutableFloatStateOf(1f) }
    }
    val pulseScaleProvider = remember(pulseScaleState) { { pulseScaleState.value } }

    val openAccessibilityWithGuide: () -> Unit = {
        awaitingAccessibilityReturn = true
        PermissionUtils.openAccessibilitySettings(context)
    }

    val rejectedOrdersCount = remember(totalOrdersCount, acceptedOrdersCount) {
        (totalOrdersCount - acceptedOrdersCount).coerceAtLeast(0)
    }
    val avgFareText = remember(acceptedEarningsInr, acceptedOrdersCount) {
        if (acceptedOrdersCount > 0) "₹${acceptedEarningsInr / acceptedOrdersCount}" else "--"
    }
    val botSpeedMsText = remember(isProMode, settingsState.clickDelayMs) {
        if (isProMode) "${settingsState.clickDelayMs.coerceIn(300L, 800L)}ms"
        else "${settingsState.clickDelayMs.coerceIn(1000L, 2000L)}ms"
    }

    val isShortCitySelected = settingsState.isMaxDropDistanceEnabled && settingsState.maxDropDistance <= 4.5f &&
        settingsState.isMaxPickupDistanceEnabled && settingsState.maxPickupDistance <= 1.2f
    val isHighFareSelected = settingsState.isMinFareEnabled && settingsState.minFare >= 95f
    val isNoLongPickupSelected = settingsState.isMaxPickupDistanceEnabled && settingsState.maxPickupDistance <= 2.0f &&
        !isShortCitySelected && !isHighFareSelected

    val activePendingUtr = when (val pv = pendingVerificationState) {
        is PaymentVerificationState.Pending -> pv.utr
        is PaymentVerificationState.PendingBackgroundReview -> pv.utr
        else -> persistedPendingUtr?.utr
    }

    val colors = MaterialTheme.colorScheme
    val liveGreen = colors.secondary
    val warnAmber = colors.primary

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Sticky Permission Alert Pill (only when something is OFF)
        if (missingPermissionsCount > 0) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = warnAmber.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, warnAmber.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        when {
                            !isServiceRunningInSystem -> openAccessibilityWithGuide()
                            !isOverlayEnabled -> PermissionUtils.openOverlaySettings(context)
                            else -> PermissionUtils.openBatteryOptimizationSettings(context)
                        }
                    }
                    .testTag("home_permission_health_pill")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Fix Permission",
                            tint = warnAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (missingPermissionsCount == 1) "Fix 1 Permission"
                            else "Fix $missingPermissionsCount Permissions",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                color = warnAmber
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = when {
                                !isServiceRunningInSystem -> "Accessibility"
                                !isOverlayEnabled -> "Overlay"
                                else -> "Battery"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSurfaceVariant
                            )
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = warnAmber,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // 2. Slim Pending UTR Payment Pill (only when a UPI verification is pending)
        if (activePendingUtr != null && pendingVerificationState !is PaymentVerificationState.Success) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.tertiary.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, colors.tertiary.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onNavigateToPaymentVerification)
                    .testTag("home_pending_utr_pill")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Payment check pending • UTR ${activePendingUtr.takeLast(6)}",
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.Bold,
                            color = colors.onSurface
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Status →",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = OutfitFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.tertiary
                        )
                    )
                }
            }
        }

        // 3. HERO POWER COCKPIT
        val stageBg by animateColorAsState(
            targetValue = when {
                !isServiceRunningInSystem -> colors.errorContainer.copy(alpha = 0.25f)
                isAutomationActive -> liveGreen.copy(alpha = 0.10f)
                else -> colors.surface
            },
            label = "stage_bg"
        )
        val stageAccent = when {
            !isServiceRunningInSystem -> colors.error
            isAutomationActive -> liveGreen
            else -> colors.onSurfaceVariant
        }

        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isAutomationActive) 8.dp else 2.dp,
            border = BorderStroke(
                width = if (isAutomationActive) 1.25.dp else 0.75.dp,
                color = if (isAutomationActive) liveGreen.copy(alpha = 0.55f)
                else colors.outlineVariant.copy(alpha = 0.35f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(stageBg, Color.Transparent)
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 18.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Header row: status dot + mode badge + quick guide icon
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(stageAccent)
                            )
                            Text(
                                text = when {
                                    !isServiceRunningInSystem -> "SETUP NEEDED"
                                    isAutomationActive -> "BOT LIVE"
                                    else -> "STANDBY"
                                },
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.5.sp,
                                    color = colors.onSurface
                                )
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            CockpitStatusPill(
                                text = if (isProMode) "PRO" else "FREE",
                                color = if (isProMode) liveGreen else warnAmber,
                                icon = if (isProMode) Icons.Default.Bolt else null
                            )
                            IconButton(
                                onClick = { showTutorialDialog = true },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("home_guide_icon_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.HelpOutline,
                                    contentDescription = "Quick guide",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // 1-line subtitle
                    Text(
                        text = when {
                            !isServiceRunningInSystem -> "Accessibility permission ON karein taaki bot rides detect kar sake."
                            isAutomationActive -> if (isProMode) "Fast priority scan chalu (${botSpeedMsText})." else "Free mode scan chalu (${botSpeedMsText})."
                            else -> "Start dabao aur Rapido Captain open karo."
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = colors.onSurfaceVariant
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )

                    // Huge 1-Thumb Power Pill + Launch Rapido Button
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val buttonContainer = when {
                            !isServiceRunningInSystem -> colors.error
                            isAutomationActive -> liveGreen
                            else -> colors.primary
                        }
                        val buttonContent = when {
                            !isServiceRunningInSystem -> colors.onError
                            isAutomationActive -> colors.onSecondary
                            else -> colors.onPrimary
                        }

                        Button(
                            onClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                if (!isServiceRunningInSystem) openAccessibilityWithGuide()
                                else viewModel.toggleMasterAutomation()
                            },
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = buttonContainer,
                                contentColor = buttonContent
                            ),
                            elevation = ButtonDefaults.buttonElevation(
                                defaultElevation = if (isAutomationActive) 6.dp else 1.dp
                            ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                            modifier = Modifier
                                .weight(1.45f)
                                .heightIn(min = 66.dp)
                                .graphicsLayer {
                                    val s = if (isAutomationActive) pulseScaleProvider() else 1f
                                    scaleX = s
                                    scaleY = s
                                }
                                .testTag("master_toggle_action_button")
                        ) {
                            Icon(
                                imageVector = when {
                                    !isServiceRunningInSystem -> Icons.Default.Security
                                    isAutomationActive -> Icons.Default.PauseCircle
                                    else -> Icons.Default.PlayArrow
                                },
                                contentDescription = null,
                                modifier = Modifier.size(26.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = when {
                                    !isServiceRunningInSystem -> "FIX ACCESS"
                                    isAutomationActive -> "PAUSE BOT"
                                    else -> "START BOT"
                                },
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 0.6.sp
                                ),
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = colors.surfaceVariant,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 66.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    launchRapidoCaptainApp(context)
                                }
                                .testTag("home_open_rapido_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.DirectionsCar,
                                    contentDescription = "Open Rapido Captain",
                                    tint = colors.onSurface,
                                    modifier = Modifier.size(19.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Rapido",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontFamily = OutfitFontFamily,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = colors.onSurface
                                    ),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        // 4. Compact 4-Tile Control Dock
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ControlDockTile(
                label = "Auto Tap",
                isActive = settingsState.isAutoClickEnabled && hasAnyAutoCapability,
                icon = Icons.Default.TouchApp,
                activeColor = liveGreen,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (hasAnyAutoCapability) {
                        viewModel.toggleAutoClick(!settingsState.isAutoClickEnabled)
                    } else {
                        Toast.makeText(context, "Filters me Auto-Click unlock karein", Toast.LENGTH_SHORT).show()
                        onNavigateToFilters()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("home_quick_autoclick_pill")
            )
            ControlDockTile(
                label = "Voice",
                isActive = settingsState.isVoiceAnnouncerEnabled && hasVoiceUnlocked,
                icon = Icons.Default.RecordVoiceOver,
                activeColor = colors.tertiary,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (hasVoiceUnlocked) {
                        viewModel.toggleVoiceAnnouncer(!settingsState.isVoiceAnnouncerEnabled)
                    } else {
                        Toast.makeText(context, "Filters me Voice unlock karein", Toast.LENGTH_SHORT).show()
                        onNavigateToFilters()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("home_quick_voice_pill")
            )
            ControlDockTile(
                label = "HUD",
                isActive = settingsState.isFloatingOverlayEnabled && hasOverlayUnlocked && isOverlayEnabled,
                icon = Icons.Default.Layers,
                activeColor = warnAmber,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    if (!hasOverlayUnlocked) {
                        Toast.makeText(context, "Filters me HUD unlock karein", Toast.LENGTH_SHORT).show()
                        onNavigateToFilters()
                    } else if (!PermissionUtils.canDrawOverlays(context)) {
                        PermissionUtils.openOverlaySettings(context)
                    } else {
                        viewModel.toggleFloatingOverlay(!settingsState.isFloatingOverlayEnabled)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("home_quick_overlay_pill")
            )
            ControlDockTile(
                label = if (!settingsState.isAutoRejectEnabled) "Skip 0ms" else "Reject",
                isActive = !settingsState.isAutoRejectEnabled,
                icon = Icons.Default.FlashOn,
                activeColor = liveGreen,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.toggleAutoReject(!settingsState.isAutoRejectEnabled)
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("home_quick_passiveskip_pill")
            )
        }

        // 5. 3-Tile Live Shift Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_shift_telemetry_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CockpitKpiTile(
                label = "Accepted",
                value = "$acceptedOrdersCount",
                subtitle = "$rejectedOrdersCount skip",
                accentColor = liveGreen,
                icon = Icons.Default.CheckCircle,
                modifier = Modifier.weight(1f)
            )
            CockpitKpiTile(
                label = "Avg Fare",
                value = avgFareText,
                subtitle = "₹$acceptedEarningsInr total",
                accentColor = warnAmber,
                icon = Icons.Default.TrendingUp,
                modifier = Modifier.weight(1f)
            )
            CockpitKpiTile(
                label = "Bot Speed",
                value = botSpeedMsText,
                subtitle = if (isProMode) "Pro Mode" else "Free Mode",
                accentColor = colors.tertiary,
                icon = Icons.Default.Speed,
                modifier = Modifier.weight(1f)
            )
        }

        // 6. Smart Road Presets
        CockpitSectionHeader(
            title = "QUICK PRESETS",
            actionLabel = "Filters",
            onAction = onNavigateToFilters
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("home_strategy_presets_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RoadPresetPill(
                title = "Short City",
                subtitle = "Drop ≤ 4km",
                icon = Icons.Default.DirectionsCar,
                selected = isShortCitySelected,
                accentColor = liveGreen,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val ok = viewModel.applyPreset("short")
                    if (!ok) {
                        val res = viewModel.applySmartMode(AppSettings.SmartMode.SAFE)
                        Toast.makeText(context, "Short City (${res.appliedCount} rules)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Short City ON", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            RoadPresetPill(
                title = "High Fare",
                subtitle = "₹100+ Only",
                icon = Icons.Default.TrendingUp,
                selected = isHighFareSelected,
                accentColor = warnAmber,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val ok = viewModel.applyPreset("high")
                    if (!ok) {
                        val res = viewModel.applySmartMode(AppSettings.SmartMode.ZYADA_KAMAI)
                        Toast.makeText(context, "High Fare (${res.appliedCount} rules)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "High Fare ON", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            RoadPresetPill(
                title = "Near Pickup",
                subtitle = "≤ 1.5km",
                icon = Icons.Default.Speed,
                selected = isNoLongPickupSelected,
                accentColor = colors.tertiary,
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    val ok = viewModel.applyPreset("peak")
                    if (!ok) onNavigateToFilters()
                    else Toast.makeText(context, "Near Pickup ON", Toast.LENGTH_SHORT).show()
                }
            )
        }

        // 7. Optional Slim Dismissible Smart Tip Chip (only when engine has an active tip)
        val activeTip = smartSnapshot.activeRecommendation
        AnimatedVisibility(visible = activeTip != null) {
            activeTip?.let { tip ->
                SmartTipBanner(
                    tip = tip,
                    onApply = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        viewModel.applySmartTip(tip)
                        Toast.makeText(context, "Applied: ${tip.title}", Toast.LENGTH_SHORT).show()
                    },
                    onDismiss = { viewModel.dismissSmartTip(tip.id) }
                )
            }
        }

        // 8. Compact Live Activity Strip (latest 3 logs, expandable)
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            tonalElevation = 1.dp,
            border = BorderStroke(0.75.dp, colors.outlineVariant.copy(alpha = 0.30f)),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("live_feed_section")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Sensors,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(17.dp)
                        )
                        Text(
                            text = "LIVE ACTIVITY",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp,
                                color = colors.onSurfaceVariant
                            )
                        )
                        if (liveLogs.isNotEmpty()) {
                            CockpitStatusPill(
                                text = "${liveLogs.size}",
                                color = colors.primary
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = { viewModel.simulateRideOffer() },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "Test",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                        if (liveLogs.isNotEmpty()) {
                            IconButton(
                                onClick = { viewModel.clearLiveFeed() },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ClearAll,
                                    contentDescription = "Clear activity",
                                    tint = colors.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                if (liveLogs.isEmpty()) {
                    Text(
                        text = "Rapido ride aate hi yahan live decision dikhega.",
                        style = MaterialTheme.typography.bodySmall.copy(color = colors.onSurfaceVariant),
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                } else {
                    val visibleLogs = if (expandLogs) liveLogs.take(10) else liveLogs.take(3)
                    visibleLogs.forEachIndexed { idx, entry ->
                        CompactLogRow(entry = entry)
                        if (idx < visibleLogs.lastIndex) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = colors.outlineVariant.copy(alpha = 0.25f)
                            )
                        }
                    }

                    if (liveLogs.size > 3) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { expandLogs = !expandLogs },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = if (expandLogs) "Show less" else "View all (${liveLogs.size})",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = OutfitFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.primary
                                )
                            )
                            Icon(
                                imageVector = if (expandLogs) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }

        // 9. Slim Upgrade Strip (only in Free Mode)
        if (!isProMode) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.primary.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.40f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClick = onNavigateToSubscription)
                    .testTag("home_upgrade_pro_banner")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ElectricBolt,
                            contentDescription = null,
                            tint = colors.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "Upgrade to Pro • Fast 300ms Scan",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontFamily = OutfitFontFamily,
                                fontWeight = FontWeight.ExtraBold,
                                color = colors.onSurface
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "View plans",
                        tint = colors.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
    }

    if (showTutorialDialog) {
        AppTutorialGuideDialog(onDismiss = { showTutorialDialog = false })
    }
}

@Composable
private fun ControlDockTile(
    label: String,
    isActive: Boolean,
    icon: ImageVector,
    activeColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isActive) activeColor.copy(alpha = 0.14f) else colors.surface,
        tonalElevation = if (isActive) 2.dp else 1.dp,
        border = BorderStroke(
            width = if (isActive) 1.dp else 0.75.dp,
            color = if (isActive) activeColor.copy(alpha = 0.55f)
            else colors.outlineVariant.copy(alpha = 0.30f)
        ),
        modifier = modifier
            .heightIn(min = 66.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(contentAlignment = Alignment.TopEnd) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = if (isActive) activeColor else colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = OutfitFontFamily,
                    fontWeight = if (isActive) FontWeight.ExtraBold else FontWeight.SemiBold,
                    color = if (isActive) colors.onSurface else colors.onSurfaceVariant,
                    fontSize = 11.sp
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
            Box(
                modifier = Modifier
                    .width(18.dp)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(if (isActive) activeColor else colors.outlineVariant.copy(alpha = 0.35f))
            )
        }
    }
}

@Composable
private fun RoadPresetPill(
    title: String,
    subtitle: String,
    icon: ImageVector,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) accentColor.copy(alpha = 0.16f) else colors.surface,
        tonalElevation = 1.dp,
        border = BorderStroke(
            width = if (selected) 1.25.dp else 0.75.dp,
            color = if (selected) accentColor else colors.outlineVariant.copy(alpha = 0.32f)
        ),
        modifier = Modifier
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = if (selected) 0.24f else 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp)
                )
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.onSurface
                    ),
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = colors.onSurfaceVariant,
                        fontSize = 10.5.sp
                    ),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun SmartTipBanner(
    tip: SmartOptimizationTip,
    onApply: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.tertiary.copy(alpha = 0.10f),
        border = BorderStroke(0.75.dp, colors.tertiary.copy(alpha = 0.38f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Tune,
                contentDescription = null,
                tint = colors.tertiary,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = tip.title,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = tip.message,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = colors.onSurfaceVariant,
                        fontSize = 11.5.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            TextButton(
                onClick = onApply,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = tip.actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = OutfitFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        color = colors.tertiary
                    ),
                    maxLines = 1
                )
            }
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Dismiss tip",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun CompactLogRow(entry: ActivityLogEntry) {
    val colors = MaterialTheme.colorScheme
    val dotColor = when (entry.severity) {
        LogSeverity.MATCH_ACCEPTED, LogSeverity.CLICK_EXECUTED -> colors.secondary
        LogSeverity.REJECTED -> colors.error
        LogSeverity.WARNING -> colors.primary
        LogSeverity.INFO -> colors.tertiary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = colors.onSurface
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = colors.onSurfaceVariant,
                    fontSize = 11.5.sp
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = entry.timeFormatted,
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = OutfitFontFamily,
                fontFeatureSettings = "tnum",
                color = colors.onSurfaceVariant
            ),
            maxLines = 1,
            softWrap = false
        )
    }
}

@androidx.annotation.VisibleForTesting
internal data class GuidedSetupState(
    val step1PermissionDone: Boolean,
    val step2FilterDone: Boolean,
    val step3StartDone: Boolean,
    val nextIncompleteStep: Int
)

@androidx.annotation.VisibleForTesting
internal fun computeGuidedSetupState(
    isAccessibilityEnabled: Boolean,
    settingsState: SettingsState,
    isAutomationActive: Boolean
): GuidedSetupState {
    val step1Done = isAccessibilityEnabled
    val step2Done = AppSettings.detectActiveSmartMode(settingsState) != AppSettings.SmartMode.CUSTOM ||
        settingsState.isMinFareEnabled ||
        settingsState.isMaxFareEnabled ||
        settingsState.isMaxPickupDistanceEnabled ||
        settingsState.isMaxDropDistanceEnabled ||
        settingsState.isMinPerKmRateEnabled
    val step3Done = isAutomationActive
    val nextStep = when {
        !step1Done -> 1
        !step2Done -> 2
        !step3Done -> 3
        else -> 0
    }
    return GuidedSetupState(
        step1PermissionDone = step1Done,
        step2FilterDone = step2Done,
        step3StartDone = step3Done,
        nextIncompleteStep = nextStep
    )
}
