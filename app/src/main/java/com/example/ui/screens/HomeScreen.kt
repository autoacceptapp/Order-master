package com.example.ui.screens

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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.ElectricBolt
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.widget.Toast
import kotlinx.coroutines.launch
import com.example.PassManager
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.AccessStatus
import com.example.ActivityLogEntry
import com.example.AppSettings
import com.example.LicenseManager
import com.example.LogSeverity
import com.example.PermissionOemHealthChecklistCard
import com.example.PermissionUtils
import com.example.R
import com.example.TTSManager
import com.example.auth.GoogleAuthManager
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SupportAgent
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material.icons.filled.Tune
import com.example.FeatureIds
import com.example.OrderPriorityMode
import com.example.SmartEngineSnapshot
import com.example.SmartOptimizationTip
import com.example.data.PaymentVerificationRepository
import com.example.data.PaymentVerificationState
import com.example.ui.OrderMasterViewModel
import com.example.ui.components.CockpitKpiTile
import com.example.ui.components.CockpitPresetChip
import com.example.ui.components.CockpitQuickTogglePill
import com.example.ui.components.CockpitSectionHeader
import com.example.ui.components.CockpitStatusPill
import com.example.ui.components.CockpitSurfaceCard
import com.example.ui.components.launchRapidoCaptainApp
import com.example.ui.theme.AmberAccent
import com.example.ui.theme.AmberBright
import com.example.ui.theme.BlueAccent
import com.example.ui.theme.CardGlassSurface
import com.example.ui.theme.DarkElevatedSurface
import com.example.ui.theme.DarkSurface
import com.example.ui.theme.ErrorLight
import com.example.ui.theme.IndigoAccent
import com.example.ui.theme.PrimaryEmerald
import com.example.ui.theme.SuccessBright
import com.example.ui.theme.SurfaceStroke
import com.example.ui.components.AppTutorialGuideDialog
import com.example.ui.components.AppGuideBannerCard
import java.util.Locale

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
    var showTutorialDialog by remember { mutableStateOf(false) }
    val settingsState by viewModel.settingsState.collectAsState()
    val acceptedEarningsInr by viewModel.acceptedEarningsInr.collectAsState()
    val totalOrdersCount by viewModel.totalOrdersCount.collectAsState()
    val acceptedOrdersCount by viewModel.acceptedOrdersCount.collectAsState()
    val smartSnapshot by viewModel.smartEngineSnapshot.collectAsState()
    val userAuthState by GoogleAuthManager.userAuthState.collectAsState()
    val accessStatus by LicenseManager.accessStatus.collectAsState()
    val unlockedFeatures by LicenseManager.unlockedFeatures.collectAsState()
    val lockedFeatures by LicenseManager.lockedFeatures.collectAsState()
    val removeAdsExpiryMs by LicenseManager.removeAdsExpiryMs.collectAsState()
    val isAdsRemoved = remember(accessStatus, unlockedFeatures, removeAdsExpiryMs) { LicenseManager.isAdsRemoved() }
    val pointsBalance by LicenseManager.pointsBalance.collectAsState()

    val lifecycleOwner = LocalLifecycleOwner.current
    var isServiceRunningInSystem by remember {
        mutableStateOf(AppSettings.isAccessibilityServiceEnabled(context))
    }
    var isOverlayEnabled by remember {
        mutableStateOf(PermissionUtils.canDrawOverlays(context))
    }
    var isBatteryUnrestricted by remember {
        mutableStateOf(PermissionUtils.isIgnoringBatteryOptimizations(context))
    }
    var showAllPermissionsChecklist by remember { mutableStateOf(false) }
    var awaitingAccessibilityReturn by remember { mutableStateOf(false) }

    val coroutineScope = rememberCoroutineScope()
    val pendingVerificationState by PaymentVerificationRepository.defaultInstance.verificationState.collectAsState()
    var persistedPendingUtr by remember {
        mutableStateOf(PaymentVerificationRepository.defaultInstance.loadPersistedPendingUtr(context))
    }

    // Live-refresh permission health + silent background UTR verification check on ON_RESUME
    // and auto-surface Restricted Settings Guide if Accessibility remains OFF on Android 13/14+.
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
                            "🎉 Payment verified! ${activatedTier.title} ab chalu ho gaya hai.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isAutomationActive = settingsState.isAutoAcceptEnabled && isServiceRunningInSystem

    // 3. Server-Side / Expiry Date + Silent Persisted UTR Check on opening HomeScreen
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
                "🎉 Payment verified! ${activatedTier.title} ab chalu ho gaya hai.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    val launchAccessibilitySettingsWithGuideFallback: () -> Unit = {
        awaitingAccessibilityReturn = true
        PermissionUtils.openAccessibilitySettings(context)
    }

    val handleOpenAccessibilityService: () -> Unit = {
        if (!isServiceRunningInSystem) {
            launchAccessibilitySettingsWithGuideFallback()
        } else {
            viewModel.toggleMasterAutomation()
        }
    }

    // Pulse animation only runs while automation is active; read in graphicsLayer to avoid recomposition
    val pulseScaleState = if (isAutomationActive) {
        val infiniteTransition = rememberInfiniteTransition(label = "pulse")
        infiniteTransition.animateFloat(
            initialValue = 0.95f,
            targetValue = 1.05f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "pulse_scale"
        )
    } else {
        remember { mutableFloatStateOf(1f) }
    }
    val pulseScaleProvider = remember(pulseScaleState) { { pulseScaleState.value } }

    val isProMode = remember(accessStatus) {
        when (val s = accessStatus) {
            is AccessStatus.PassActive -> s.passTier.isProPass && s.remainingTimeMs > 0
            is AccessStatus.TrialActive -> s.remainingTimeMs > 0
            else -> false
        }
    }
    val hasAutoClickFast = remember(accessStatus, unlockedFeatures, lockedFeatures) {
        LicenseManager.isFeatureUnlocked(FeatureIds.AUTO_CLICK) &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)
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

    val rejectedOrdersCount = remember(totalOrdersCount, acceptedOrdersCount) {
        (totalOrdersCount - acceptedOrdersCount).coerceAtLeast(0)
    }
    val acceptRatePct = remember(totalOrdersCount, acceptedOrdersCount) {
        if (totalOrdersCount > 0) ((acceptedOrdersCount * 100f) / totalOrdersCount).toInt() else 0
    }
    val activeSmartMode = remember(settingsState) {
        AppSettings.detectActiveSmartMode(settingsState)
    }

    val guidedSetupState = remember(isServiceRunningInSystem, settingsState, isAutomationActive) {
        computeGuidedSetupState(
            isAccessibilityEnabled = isServiceRunningInSystem,
            settingsState = settingsState,
            isAutomationActive = isAutomationActive
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // =========================================================================================
        // PRIORITY ALERTS: SELF-HEALING 1-TAP SETUP & PENDING UTR
        // =========================================================================================
        val missingPermissionsCount = listOf(
            isServiceRunningInSystem,
            isOverlayEnabled,
            isBatteryUnrestricted
        ).count { !it }
        if (missingPermissionsCount > 0) {
            val hapticsTop = androidx.compose.ui.platform.LocalHapticFeedback.current
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = AmberAccent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, AmberAccent.copy(alpha = 0.55f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        hapticsTop.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        when {
                            !isServiceRunningInSystem -> launchAccessibilitySettingsWithGuideFallback()
                            !isOverlayEnabled -> PermissionUtils.openOverlaySettings(context)
                            else -> PermissionUtils.openBatteryOptimizationSettings(context)
                        }
                    }
                    .testTag("home_permission_health_pill")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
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
                            contentDescription = "Permission Needed",
                            tint = AmberAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (missingPermissionsCount == 1) {
                                "Fix 1 Permission →"
                            } else {
                                "Fix $missingPermissionsCount Permissions →"
                            },
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = AmberAccent
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = when {
                            !isServiceRunningInSystem -> "Accessibility"
                            !isOverlayEnabled -> "Overlay"
                            else -> "Battery"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        val activePendingUtr = when (val pv = pendingVerificationState) {
            is PaymentVerificationState.Pending -> pv.utr
            is PaymentVerificationState.PendingBackgroundReview -> pv.utr
            else -> persistedPendingUtr?.utr
        }
        if (activePendingUtr != null && pendingVerificationState !is PaymentVerificationState.Success) {
            HomePendingVerificationCard(
                utr = activePendingUtr,
                onCheckStatus = onNavigateToPaymentVerification
            )
        }

        // =========================================================================================
        // HERO AUTOMATION COCKPIT: MASTER TOGGLE + SPEED TIER + 1-TAP QUICK CONTROLS
        // =========================================================================================
        CockpitSectionHeader(
            title = "CAPTAIN COCKPIT",
            subtitle = if (isProMode) "Pro Priority Scan • 300-800ms" else "Free Mode Scan • 1-2s"
        )

        MasterToggleCard(
            isAutomationActive = isAutomationActive,
            isServiceRunningInSystem = isServiceRunningInSystem,
            isAutoAcceptEnabled = settingsState.isAutoAcceptEnabled,
            isProMode = isProMode,
            hasAutoClickFast = hasAutoClickFast,
            isAutoClickEnabled = settingsState.isAutoClickEnabled && hasAnyAutoCapability,
            isVoiceEnabled = settingsState.isVoiceAnnouncerEnabled && hasVoiceUnlocked,
            isOverlayEnabled = settingsState.isFloatingOverlayEnabled && hasOverlayUnlocked && isOverlayEnabled,
            isAutoRejectEnabled = settingsState.isAutoRejectEnabled,
            pulseScaleProvider = pulseScaleProvider,
            onToggle = handleOpenAccessibilityService,
            onFixService = launchAccessibilitySettingsWithGuideFallback,
            onToggleAutoClick = {
                if (hasAnyAutoCapability) {
                    viewModel.toggleAutoClick(!settingsState.isAutoClickEnabled)
                } else {
                    Toast.makeText(context, "Filters me jakar Auto-Click kholein", Toast.LENGTH_SHORT).show()
                    onNavigateToFilters()
                }
            },
            onToggleVoice = {
                if (hasVoiceUnlocked) {
                    viewModel.toggleVoiceAnnouncer(!settingsState.isVoiceAnnouncerEnabled)
                } else {
                    Toast.makeText(context, "Voice Alert unlock karne ke liye Filters kholein", Toast.LENGTH_SHORT).show()
                    onNavigateToFilters()
                }
            },
            onToggleOverlay = {
                if (!hasOverlayUnlocked) {
                    Toast.makeText(context, "Floating Button unlock karne ke liye Filters kholein", Toast.LENGTH_SHORT).show()
                    onNavigateToFilters()
                } else if (!PermissionUtils.canDrawOverlays(context)) {
                    PermissionUtils.openOverlaySettings(context)
                } else {
                    viewModel.toggleFloatingOverlay(!settingsState.isFloatingOverlayEnabled)
                }
            },
            onToggleAutoReject = {
                viewModel.toggleAutoReject(!settingsState.isAutoRejectEnabled)
            },
            onLaunchRapido = { launchRapidoCaptainApp(context) }
        )

        // =========================================================================================
        // SHIFT TELEMETRY KPI STRIP
        // =========================================================================================
        CockpitSectionHeader(
            title = "LIVE SHIFT STRIP",
            subtitle = "Real-time riding HUD metrics"
        )

        val avgFareText = remember(acceptedEarningsInr, acceptedOrdersCount) {
            if (acceptedOrdersCount > 0) "₹${acceptedEarningsInr / acceptedOrdersCount}" else "--"
        }
        val botSpeedMsText = remember(isProMode, hasAutoClickFast, settingsState.clickDelayMs) {
            if (isProMode || hasAutoClickFast) {
                "${settingsState.clickDelayMs.coerceIn(300L, 800L)}ms"
            } else {
                "${settingsState.clickDelayMs.coerceIn(1000L, 2000L)}ms"
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("home_shift_telemetry_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CockpitKpiTile(
                label = "Today Accepted",
                value = "$acceptedOrdersCount",
                subtitle = "$rejectedOrdersCount skipped",
                accentColor = MaterialTheme.colorScheme.primary,
                icon = Icons.Default.CheckCircle,
                modifier = Modifier.weight(1f)
            )
            CockpitKpiTile(
                label = "Avg Fare",
                value = avgFareText,
                subtitle = "Total ₹$acceptedEarningsInr",
                accentColor = MaterialTheme.colorScheme.secondary,
                icon = Icons.Default.TrendingUp,
                modifier = Modifier.weight(1f)
            )
            CockpitKpiTile(
                label = "Bot Speed",
                value = botSpeedMsText,
                subtitle = if (isProMode || hasAutoClickFast) "Pro Mode" else "Free Mode",
                accentColor = BlueAccent,
                icon = Icons.Default.Speed,
                modifier = Modifier.weight(1f)
            )
        }

        // =========================================================================================
        // SMART SELF-LEARNING ENGINE & WIN RATE COCKPIT
        // =========================================================================================
        CockpitSectionHeader(
            title = "SMART SELF-OPTIMIZER",
            actionLabel = "Tune",
            onAction = onNavigateToFilters
        )

        SmartEngineCockpitCard(
            snapshot = smartSnapshot,
            priorityMode = settingsState.orderPriorityMode,
            isAutoRejectEnabled = settingsState.isAutoRejectEnabled,
            onApplyTip = { tip ->
                viewModel.applySmartTip(tip)
                Toast.makeText(context, "Applied: ${tip.title}", Toast.LENGTH_SHORT).show()
            },
            onDismissTip = { tipId -> viewModel.dismissSmartTip(tipId) },
            onOpenFilters = onNavigateToFilters
        )

        // =========================================================================================
        // 1-TAP STRATEGY PRESETS
        // =========================================================================================
        CockpitSectionHeader(
            title = "1-TAP SMART PRESETS",
            subtitle = "Ek thumb se strategy badlein",
            actionLabel = "Filters",
            onAction = onNavigateToFilters
        )

        val isShortCitySelected = settingsState.isMaxDropDistanceEnabled && settingsState.maxDropDistance <= 4.5f &&
            settingsState.isMaxPickupDistanceEnabled && settingsState.maxPickupDistance <= 1.2f
        val isHighFareSelected = settingsState.isMinFareEnabled && settingsState.minFare >= 95f
        val isNoLongPickupSelected = settingsState.isMaxPickupDistanceEnabled && settingsState.maxPickupDistance <= 2.0f &&
            !isShortCitySelected && !isHighFareSelected

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .testTag("home_strategy_presets_row"),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CockpitPresetChip(
                title = "Short City",
                subtitle = "Drop ≤ 4km",
                icon = Icons.Default.DirectionsCar,
                isSelected = isShortCitySelected,
                accentColor = MaterialTheme.colorScheme.primary,
                onClick = {
                    val ok = viewModel.applyPreset("short")
                    if (!ok) {
                        val result = viewModel.applySmartMode(AppSettings.SmartMode.SAFE)
                        Toast.makeText(context, "Short City (${result.appliedCount} rules set)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "Short City preset ON", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            CockpitPresetChip(
                title = "High Fare Only",
                subtitle = "₹100+ Rides",
                icon = Icons.Default.TrendingUp,
                isSelected = isHighFareSelected,
                accentColor = MaterialTheme.colorScheme.secondary,
                onClick = {
                    val ok = viewModel.applyPreset("high")
                    if (!ok) {
                        val result = viewModel.applySmartMode(AppSettings.SmartMode.ZYADA_KAMAI)
                        Toast.makeText(context, "High Fare Only (${result.appliedCount} rules set)", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(context, "High Fare Only preset ON", Toast.LENGTH_SHORT).show()
                    }
                }
            )
            CockpitPresetChip(
                title = "No Long Pickup",
                subtitle = "Pickup ≤ 1.5km",
                icon = Icons.Default.Speed,
                isSelected = isNoLongPickupSelected,
                accentColor = BlueAccent,
                onClick = {
                    val ok = viewModel.applyPreset("peak")
                    if (!ok) {
                        onNavigateToFilters()
                    } else {
                        Toast.makeText(context, "No Long Pickup preset ON", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }

        // =========================================================================================
        // ACTIVE FILTER RULES SNAPSHOT
        // =========================================================================================
        CockpitSectionHeader(
            title = "ACTIVE FILTER RULES",
            actionLabel = "Edit Rules",
            onAction = onNavigateToFilters
        )

        ActiveRulesSnapshotCard(
            settingsState = settingsState,
            activeSmartMode = activeSmartMode,
            onOpenFilters = onNavigateToFilters
        )

        // =========================================================================================
        // GUIDED SETUP & COLLAPSIBLE PERMISSIONS HEALTH
        // =========================================================================================
        if (guidedSetupState.nextIncompleteStep != 0) {
            GuidedSetupBanner(
                state = guidedSetupState,
                onFixNow = {
                    when (guidedSetupState.nextIncompleteStep) {
                        1 -> launchAccessibilitySettingsWithGuideFallback()
                        2 -> onNavigateToFilters()
                        3 -> handleOpenAccessibilityService()
                    }
                }
            )
        }

        val readyCoreCount = listOf(
            isServiceRunningInSystem,
            isOverlayEnabled,
            isBatteryUnrestricted
        ).count { it }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = DarkElevatedSurface,
            border = BorderStroke(1.dp, SurfaceStroke.copy(alpha = 0.85f)),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable { showAllPermissionsChecklist = !showAllPermissionsChecklist }
                .testTag("home_permissions_expand_toggle")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = if (readyCoreCount == 3) PrimaryEmerald else AmberAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "System & OEM Permissions",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (readyCoreCount == 3) "All core permissions active" else "Tap to review & fix background kills",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CockpitStatusPill(
                        text = if (readyCoreCount == 3) "3/3 READY" else "$readyCoreCount/3",
                        color = if (readyCoreCount == 3) PrimaryEmerald else AmberAccent
                    )
                    Icon(
                        imageVector = if (showAllPermissionsChecklist) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = if (showAllPermissionsChecklist) "Collapse Permissions" else "Expand Permissions",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        AnimatedVisibility(visible = showAllPermissionsChecklist) {
            PermissionOemHealthChecklistCard(
                isAccessibilityEnabled = isServiceRunningInSystem,
                isOverlayEnabled = isOverlayEnabled,
                isBatteryUnrestricted = isBatteryUnrestricted,
                onClickAccessibility = launchAccessibilitySettingsWithGuideFallback,
                onClickOverlay = { PermissionUtils.openOverlaySettings(context) },
                onClickBattery = { PermissionUtils.openBatteryOptimizationSettings(context) },
                onClickOemAutoStart = { PermissionUtils.openOemAutoStartSettings(context) },
                onOpenRestrictedGuide = onOpenRestrictedSettingsGuide,
                defaultExpanded = true
            )
        }

        // =========================================================================================
        // ACCOUNT, PASS & SUPPORT HUB
        // =========================================================================================
        CockpitSectionHeader(title = "ACCOUNT, PASS & SUPPORT")

        GoogleAuthStatusCard(
            isLoggedIn = userAuthState.isLoggedIn,
            userName = userAuthState.userName,
            userEmail = userAuthState.userEmail,
            onTriggerSignIn = onTriggerGoogleSignIn
        )

        LicenseStatusHomeCard(
            accessStatus = accessStatus,
            pointsBalance = pointsBalance,
            isAdsRemoved = isAdsRemoved,
            onOpenStore = onNavigateToSubscription
        )

        HomeHelpSupportCard(
            onOpenHelpSupport = onNavigateToHelpSupport
        )

        AppGuideBannerCard(
            onOpenGuide = { showTutorialDialog = true }
        )

        if (showTutorialDialog) {
            AppTutorialGuideDialog(
                initialStep = 0,
                onDismiss = {
                    showTutorialDialog = false
                    AppSettings.setHomeTutorialCompleted(context, true)
                }
            )
        }

        // =========================================================================================
        // LIVE MONITOR FEED SECTION
        // =========================================================================================
        CockpitSectionHeader(title = "LIVE MONITOR")

        LiveFeedSection(
            viewModel = viewModel,
            isAutomationActive = isAutomationActive,
            pulseScaleProvider = pulseScaleProvider,
            onClearLogs = { viewModel.clearLiveFeed() },
            onSimulateOffer = { viewModel.simulateRideOffer() },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 320.dp, max = 420.dp)
        )
    }
}

@Composable
private fun HomeHelpSupportCard(
    onOpenHelpSupport: () -> Unit
) {
    Card(
        onClick = onOpenHelpSupport,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_help_support_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = DarkSurface
        ),
        border = BorderStroke(1.dp, SurfaceStroke.copy(alpha = 0.8f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = PrimaryEmerald.copy(alpha = 0.14f),
                    modifier = Modifier.size(42.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.SupportAgent,
                            contentDescription = "Help & Support",
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Help & Support",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Auto Health-Check, UTR / Overlay madad aur Support Ticket",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Open Help & Support",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartEngineCockpitCard(
    snapshot: SmartEngineSnapshot,
    priorityMode: OrderPriorityMode,
    isAutoRejectEnabled: Boolean,
    onApplyTip: (SmartOptimizationTip) -> Unit,
    onDismissTip: (String) -> Unit,
    onOpenFilters: () -> Unit
) {
    val outcomeTotal = snapshot.confirmedCount + snapshot.missedTakenCount
    CockpitSurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_smart_engine_card"),
        borderColor = (if (!isAutoRejectEnabled) PrimaryEmerald else AmberBright).copy(alpha = 0.45f)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Speed,
                        contentDescription = null,
                        tint = PrimaryEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = snapshot.learnedStatusSummary,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CockpitStatusPill(
                    text = "Rank: ${priorityMode.title}",
                    color = BlueAccent
                )
                CockpitStatusPill(
                    text = if (!isAutoRejectEnabled) "Passive Skip: 0ms" else "Auto-Reject ON",
                    color = if (!isAutoRejectEnabled) PrimaryEmerald else AmberBright
                )
                CockpitStatusPill(
                    text = if (outcomeTotal > 0) "${snapshot.winRatePercent}% Win Rate" else "Learning Speed",
                    color = if (outcomeTotal > 0 && snapshot.winRatePercent < 60) AmberBright else PrimaryEmerald
                )
                CockpitStatusPill(
                    text = "${snapshot.efficiencyScore}% Efficiency",
                    color = if (snapshot.efficiencyScore >= 80) PrimaryEmerald else AmberBright
                )
                CockpitStatusPill(
                    text = snapshot.marketDemandStatus,
                    color = BlueAccent
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Evaluated: ${snapshot.totalEvaluated}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Won: ${snapshot.confirmedCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = PrimaryEmerald
                )
                Text(
                    text = "Missed: ${snapshot.missedTakenCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (snapshot.missedTakenCount > 0) AmberBright else MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Stalls: ${snapshot.stalledCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (snapshot.stalledCount > 0) ErrorLight else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            val tip = snapshot.activeRecommendation
            if (tip != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberBright.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, AmberBright.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("home_smart_tip_banner")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = tip.title,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { onDismissTip(tip.id) },
                                modifier = Modifier.testTag("smart_tip_dismiss_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss Smart Tip",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Text(
                            text = tip.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilledTonalButton(
                                onClick = { onApplyTip(tip) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("smart_tip_apply_button")
                            ) {
                                Text(
                                    text = tip.actionLabel,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenFilters,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Filters")
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Prominent, tactile Hero Automation Cockpit card with real-time status, speed tier,
 * 1-tap operational quick toggles, and direct Rapido launcher.
 */
@Composable
private fun MasterToggleCard(
    isAutomationActive: Boolean,
    isServiceRunningInSystem: Boolean,
    isAutoAcceptEnabled: Boolean,
    isProMode: Boolean,
    hasAutoClickFast: Boolean,
    isAutoClickEnabled: Boolean,
    isVoiceEnabled: Boolean,
    isOverlayEnabled: Boolean,
    isAutoRejectEnabled: Boolean = false,
    pulseScaleProvider: () -> Float,
    onToggle: () -> Unit,
    onFixService: () -> Unit,
    onToggleAutoClick: () -> Unit,
    onToggleVoice: () -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleAutoReject: (() -> Unit)? = null,
    onLaunchRapido: () -> Unit
) {
    val context = LocalContext.current
    val activeColor = MaterialTheme.colorScheme.primary
    val pausedColor = MaterialTheme.colorScheme.secondary
    val disabledColor = ErrorLight

    val cardBgColor by animateColorAsState(
        targetValue = when {
            !isServiceRunningInSystem -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
            isAutoAcceptEnabled -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
            else -> MaterialTheme.colorScheme.surface
        },
        label = "cardBgColor"
    )

    val borderColor by animateColorAsState(
        targetValue = when {
            !isServiceRunningInSystem -> disabledColor.copy(alpha = 0.5f)
            isAutoAcceptEnabled -> activeColor.copy(alpha = 0.65f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
        },
        label = "borderColor"
    )

    val speedTierLabel = when {
        !isAutoClickEnabled -> "VOICE ONLY"
        isProMode || hasAutoClickFast -> "PRO 300-800ms"
        else -> "FREE 1-2s"
    }
    val speedTierColor = when {
        !isAutoClickEnabled -> BlueAccent
        isProMode || hasAutoClickFast -> PrimaryEmerald
        else -> AmberBright
    }

    val statusSpeech = when {
        !isServiceRunningInSystem -> "Abhi permission baaki hai. Neeche laal button dabakar Order Master ki permission ON karein."
        isAutoAcceptEnabled -> "Auto Accept chalu hai. Rapido par aane wali har ride aapke filters ke hisaab se check ho rahi hai."
        else -> "Auto Accept abhi band hai. Shuru karne ke liye hara button dabayein."
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("master_toggle_card"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = Brush.horizontalGradient(listOf(borderColor, borderColor.copy(alpha = 0.22f))),
            width = 1.75.dp
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(cardBgColor, DarkSurface)
                    )
                )
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header Row: Pulsing Status Dot + Title + Speed Badge + Voice + Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .graphicsLayer {
                                val s = if (isAutomationActive) pulseScaleProvider() else 1f
                                scaleX = s
                                scaleY = s
                            }
                            .clip(CircleShape)
                            .background(
                                when {
                                    !isServiceRunningInSystem -> disabledColor
                                    isAutoAcceptEnabled -> activeColor
                                    else -> pausedColor
                                }
                            )
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "ENGINE",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.9.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                            CockpitStatusPill(
                                text = speedTierLabel,
                                color = speedTierColor
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = when {
                                !isServiceRunningInSystem -> "PERMISSION BAAKI HAI"
                                isAutoAcceptEnabled -> "CHALU HAI • Live Scan"
                                else -> "ABHI BAND HAI"
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = when {
                                    !isServiceRunningInSystem -> disabledColor
                                    isAutoAcceptEnabled -> activeColor
                                    else -> pausedColor
                                }
                            )
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = { TTSManager.speakGuide(context, statusSpeech, flush = true) },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("master_card_speak_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Sunke Samjho",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }

                    Switch(
                        checked = isAutoAcceptEnabled && isServiceRunningInSystem,
                        onCheckedChange = { onToggle() },
                        modifier = Modifier.testTag("master_toggle_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = activeColor,
                            uncheckedThumbColor = Color.White,
                            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    )
                }
            }

            // Alert or Status Summary
            if (!isServiceRunningInSystem) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = disabledColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, disabledColor.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { onFixService() }
                        .testTag("accessibility_alert_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = disabledColor,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = "App ko screen padhne ki permission nahi mili hai. Chalu karne ke liye button dabayein.",
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontWeight = FontWeight.Medium,
                                color = disabledColor
                            ),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                Text(
                    text = if (isAutoAcceptEnabled)
                        "Rapido par aane wali har ride aapke active filters aur mode ke hisaab se check ho rahi hai."
                    else
                        "Auto-Accept abhi paused hai. Shuru karne ke liye neeche button dabayein.",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                )
            }

            // 1-Tap Quick Control Pills (Auto-Click, Voice Alert, Bubble Overlay, Passive Skip)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QuickControlPill(
                    label = if (isAutoClickEnabled) "Auto-Click" else "Voice-Only",
                    active = isAutoClickEnabled,
                    activeColor = PrimaryEmerald,
                    icon = if (isAutoClickEnabled) Icons.Default.TouchApp else Icons.Default.RecordVoiceOver,
                    onClick = onToggleAutoClick,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_quick_autoclick_pill")
                )
                QuickControlPill(
                    label = if (isVoiceEnabled) "Voice ON" else "Voice OFF",
                    active = isVoiceEnabled,
                    activeColor = BlueAccent,
                    icon = Icons.Default.VolumeUp,
                    onClick = onToggleVoice,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_quick_voice_pill")
                )
                QuickControlPill(
                    label = if (isOverlayEnabled) "Bubble ON" else "Bubble OFF",
                    active = isOverlayEnabled,
                    activeColor = AmberBright,
                    icon = Icons.Default.Layers,
                    onClick = onToggleOverlay,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("home_quick_overlay_pill")
                )
                if (onToggleAutoReject != null) {
                    QuickControlPill(
                        label = if (!isAutoRejectEnabled) "Passive 0ms" else "Reject ON",
                        active = !isAutoRejectEnabled,
                        activeColor = PrimaryEmerald,
                        icon = Icons.Default.FlashOn,
                        onClick = onToggleAutoReject,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("home_quick_passiveskip_pill")
                    )
                }
            }

            // Primary Action Row: Hero 64dp 1-Tap Power Control Pill + Open Rapido Captain
            val hapticsHero = androidx.compose.ui.platform.LocalHapticFeedback.current
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        hapticsHero.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                        if (!isServiceRunningInSystem) onFixService() else onToggle()
                    },
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when {
                            !isServiceRunningInSystem -> disabledColor
                            isAutoAcceptEnabled -> activeColor
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = when {
                            !isServiceRunningInSystem -> Color.White
                            isAutoAcceptEnabled -> Color.Black
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    ),
                    border = if (isServiceRunningInSystem && !isAutoAcceptEnabled) {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    } else null,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = if (isAutoAcceptEnabled && isServiceRunningInSystem) 6.dp else 0.dp
                    ),
                    modifier = Modifier
                        .weight(1.45f)
                        .heightIn(min = 64.dp)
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
                            isAutoAcceptEnabled -> Icons.Default.PauseCircle
                            else -> Icons.Default.PlayArrow
                        },
                        contentDescription = null,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = when {
                            !isServiceRunningInSystem -> "FIX PERMISSION"
                            isAutoAcceptEnabled -> "LIVE • TAP TO PAUSE"
                            else -> "START • ON"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = com.example.ui.theme.OutfitFontFamily,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp
                        )
                    )
                }

                FilledTonalButton(
                    onClick = onLaunchRapido,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 52.dp)
                        .testTag("home_open_rapido_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.DirectionsCar,
                        contentDescription = null,
                        tint = PrimaryEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Open Rapido",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickControlPill(
    label: String,
    active: Boolean,
    activeColor: Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (active) activeColor.copy(alpha = 0.14f) else CardGlassSurface,
        border = BorderStroke(
            width = 1.dp,
            color = if (active) activeColor.copy(alpha = 0.55f) else SurfaceStroke.copy(alpha = 0.8f)
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (active) activeColor else MaterialTheme.colorScheme.onSurfaceVariant
                )
            )
        }
    }
}

@Composable
private fun ActiveRulesSnapshotCard(
    settingsState: com.example.SettingsState,
    activeSmartMode: AppSettings.SmartMode,
    onOpenFilters: () -> Unit
) {
    val modeTitle = when (activeSmartMode) {
        AppSettings.SmartMode.SAFE -> "Safe Mode"
        AppSettings.SmartMode.ZYADA_KAMAI -> "Zyada Kamai"
        AppSettings.SmartMode.CUSTOM -> "Custom Rules"
    }

    val ruleChips = remember(settingsState) {
        buildList {
            if (settingsState.isMinFareEnabled) add("Min ₹${settingsState.minFare.toInt()}")
            if (settingsState.isMaxFareEnabled) add("Max ₹${settingsState.maxFare.toInt()}")
            if (settingsState.isMaxPickupDistanceEnabled) {
                add("Pickup ≤ ${String.format(Locale.US, "%.1f", settingsState.maxPickupDistance)}km")
            }
            if (settingsState.isMaxDropDistanceEnabled) {
                add("Drop ≤ ${String.format(Locale.US, "%.1f", settingsState.maxDropDistance)}km")
            }
            if (settingsState.isMinPerKmRateEnabled) {
                add("₹${settingsState.minPerKmRate.toInt()}/km+")
            }
            if (settingsState.isDestinationBlacklistEnabled && settingsState.blockedLocations.isNotEmpty()) {
                add("${settingsState.blockedLocations.size} Blocked")
            }
        }
    }

    CockpitSurfaceCard(
        onClick = onOpenFilters,
        borderColor = PrimaryEmerald.copy(alpha = 0.35f),
        modifier = Modifier.testTag("home_active_rules_snapshot_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = PrimaryEmerald,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = modeTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                CockpitStatusPill(
                    text = if (ruleChips.isEmpty()) "ALL RIDES PASS" else "${ruleChips.size} ACTIVE",
                    color = if (ruleChips.isEmpty()) AmberBright else PrimaryEmerald
                )
            }

            if (ruleChips.isEmpty()) {
                Text(
                    text = "Koi strict filter active nahi hai — pasand ki filters lagane ke liye tap karein.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ruleChips.forEach { chipLabel ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = DarkElevatedSurface,
                            border = BorderStroke(1.dp, SurfaceStroke)
                        ) {
                            Text(
                                text = chipLabel,
                                maxLines = 1,
                                softWrap = false,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                ),
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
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
    settingsState: com.example.SettingsState,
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

@Composable
private fun GuidedSetupBanner(
    state: GuidedSetupState,
    onFixNow: () -> Unit
) {
    val allDone = state.nextIncompleteStep == 0
    val accentColor = if (allDone) PrimaryEmerald else AmberAccent

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (allDone) {
                PrimaryEmerald.copy(alpha = 0.12f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        border = BorderStroke(1.5.dp, accentColor.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("guided_setup_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (allDone) {
                            "✅ Sab Taiyar Hai! Rapido Chalu Karein"
                        } else {
                            "3 Aasan Step Me Shuru Karein"
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold),
                        color = if (allDone) PrimaryEmerald else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = when (state.nextIncompleteStep) {
                            1 -> "Agla kaam: Step 1 — Permission On karein"
                            2 -> "Agla kaam: Step 2 — Filter Mode chunein"
                            3 -> "Agla kaam: Step 3 — Auto-Accept Start karein"
                            else -> "Har step complete hai. Aapki ride auto-check ho rahi hai."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!allDone) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onFixNow,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = Color.Black
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("guided_setup_fix_now_btn")
                    ) {
                        Text(
                            text = "Theek Karein",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.ExtraBold)
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                GuidedStepChip(
                    stepNumber = 1,
                    label = "Permission On",
                    done = state.step1PermissionDone,
                    isActive = state.nextIncompleteStep == 1,
                    modifier = Modifier.weight(1f)
                )
                GuidedStepChip(
                    stepNumber = 2,
                    label = "Filter Mode",
                    done = state.step2FilterDone,
                    isActive = state.nextIncompleteStep == 2,
                    modifier = Modifier.weight(1f)
                )
                GuidedStepChip(
                    stepNumber = 3,
                    label = "Start",
                    done = state.step3StartDone,
                    isActive = state.nextIncompleteStep == 3,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun GuidedStepChip(
    stepNumber: Int,
    label: String,
    done: Boolean,
    isActive: Boolean,
    modifier: Modifier = Modifier
) {
    val color = when {
        done -> PrimaryEmerald
        isActive -> AmberAccent
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = if (done || isActive) 0.14f else 0.06f),
        border = BorderStroke(1.dp, color.copy(alpha = if (isActive) 0.7f else 0.35f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = if (done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = "$stepNumber. $label",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = if (done || isActive) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 10.sp
                ),
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Real-time logging card and list showing live events, detected overlay nodes,
 * parsed ride details, decision results, and active TTS status.
 */
@Composable
private fun LiveFeedSection(
    viewModel: OrderMasterViewModel,
    isAutomationActive: Boolean,
    pulseScaleProvider: () -> Float,
    onClearLogs: () -> Unit,
    onSimulateOffer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val logs by viewModel.liveLogs.collectAsState()
    val ttsStatus by viewModel.ttsStatus.collectAsState()
    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("live_feed_section"),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = DarkSurface),
        border = BorderStroke(1.dp, SurfaceStroke.copy(alpha = 0.8f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        ) {
            // Section Header Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Sensors,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Live Ride Check",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.Bold
                        )
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // TTS Status Chip
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.VolumeUp,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = ttsStatus,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            )
                        }
                    }

                    // Clear Logs Button
                    if (logs.isNotEmpty()) {
                        IconButton(
                            onClick = onClearLogs,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ClearAll,
                                contentDescription = "Clear Feed",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Feed Content: List vs Empty State
            if (logs.isEmpty()) {
                EmptyMonitorDisplay(
                    isAutomationActive = isAutomationActive,
                    pulseScaleProvider = pulseScaleProvider,
                    onSimulateOffer = onSimulateOffer,
                    modifier = Modifier.weight(1f)
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .testTag("logs_lazy_column"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(logs, key = { it.id }) { log ->
                        LiveEventItem(log = log)
                    }
                }

                // Sandbox shortcut bar (debug builds only)
                if (com.example.BuildConfig.DEBUG) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = onSimulateOffer,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Demo Ride Test Karein",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Clean, minimalistic empty-state radar scanner display when waiting for incoming ride offers.
 */
@Composable
private fun EmptyMonitorDisplay(
    isAutomationActive: Boolean,
    pulseScaleProvider: () -> Float,
    onSimulateOffer: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            // Radar Icon with gentle pulse
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .graphicsLayer {
                        val s = if (isAutomationActive) pulseScaleProvider() else 1f
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .background(
                        if (isAutomationActive)
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        else
                            MaterialTheme.colorScheme.surfaceVariant
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Radar,
                    contentDescription = null,
                    tint = if (isAutomationActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(32.dp)
                )
            }

            Text(
                text = if (isAutomationActive)
                    "Nayi ride ka intezar hai..."
                else
                    "Auto-Accept Abhi Band Hai",
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )

            Text(
                text = if (isAutomationActive)
                    "Rapido par ride aate hi uska kiraya aur doori yahan live dikhegi."
                else
                    "Ride check shuru karne ke liye upar wala bada button ON karein.",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 16.sp
                ),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )

            if (com.example.BuildConfig.DEBUG) {
                Spacer(modifier = Modifier.height(4.dp))

                FilledTonalButton(
                    onClick = onSimulateOffer,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ElectricBolt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Demo Ride Test Karein", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * Individual live event item in the feed.
 */
@Composable
private fun LiveEventItem(log: ActivityLogEntry) {
    val isAccepted = log.severity == LogSeverity.MATCH_ACCEPTED || log.severity == LogSeverity.CLICK_EXECUTED
    val isRejected = log.severity == LogSeverity.REJECTED

    val badgeColor = when {
        isAccepted -> SuccessBright
        isRejected -> ErrorLight
        log.severity == LogSeverity.WARNING -> AmberBright
        else -> MaterialTheme.colorScheme.primary
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CardGlassSurface,
        border = BorderStroke(1.dp, SurfaceStroke.copy(alpha = 0.6f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Row: Time + Title + Result Badge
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
                        text = log.timeFormatted,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 10.sp
                        )
                    )
                    Text(
                        text = "•",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    )
                    Text(
                        text = log.title,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    )
                }

                if (isAccepted || isRejected) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = badgeColor.copy(alpha = 0.15f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = if (isAccepted) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                contentDescription = null,
                                tint = badgeColor,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = if (isAccepted) "LI GAYI" else "CHHODI GAYI",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 10.sp,
                                    color = badgeColor
                                )
                            )
                        }
                    }
                }
            }

            // Message text
            Text(
                text = log.message,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            )

            // Optional parsed details chip row if evaluation is attached
            log.evaluation?.let { eval ->
                val offer = eval.offer
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    offer.totalFare?.let { fare ->
                        EvaluationChip(label = "Kiraya", value = "₹${fare.toInt()}")
                    }
                    offer.pickupDistanceKm?.let { dist ->
                        EvaluationChip(label = "Pickup", value = "${String.format(Locale.US, "%.1f", dist)}km")
                    }
                    offer.dropDistanceKm?.let { dist ->
                        EvaluationChip(label = "Drop", value = "${String.format(Locale.US, "%.1f", dist)}km")
                    }
                }
            }
        }
    }
}

@Composable
private fun EvaluationChip(label: String, value: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Text(
            text = "$label: $value",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun GoogleAuthStatusCard(
    isLoggedIn: Boolean,
    userName: String?,
    userEmail: String?,
    onTriggerSignIn: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("google_auth_status_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isLoggedIn) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        ),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = Brush.horizontalGradient(
                if (isLoggedIn) {
                    listOf(Color(0xFF10B981).copy(alpha = 0.5f), Color(0xFF10B981).copy(alpha = 0.15f))
                } else {
                    listOf(
                        Color(0xFF4285F4).copy(alpha = 0.4f),
                        Color(0xFF34A853).copy(alpha = 0.3f),
                        Color(0xFFFBBC05).copy(alpha = 0.3f),
                        Color(0xFFEA4335).copy(alpha = 0.3f)
                    )
                }
            ),
            width = 1.5.dp
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f)
            ) {
                if (isLoggedIn) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF10B981).copy(alpha = 0.15f),
                        modifier = Modifier.size(38.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = Color(0xFF10B981),
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = userName ?: "Google Account Link Hai",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = userEmail ?: "Aapka data safe sync me hai",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Surface(
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier.size(38.dp),
                        shadowElevation = 1.dp
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_google_logo),
                                contentDescription = "Google Logo",
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Google Account Jodein",
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Apne filters aur points safe rakhein",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            if (!isLoggedIn) {
                FilledTonalButton(
                    onClick = onTriggerSignIn,
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("home_google_sign_in_button")
                ) {
                    Text(
                        text = "Sign In",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF10B981).copy(alpha = 0.15f)
                ) {
                    Text(
                        text = "Link Hai",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = PrimaryEmerald
                        ),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
    }
}

/**
 * Compact, interactive card displaying the Captain's Active Pass / Trial countdown and Points Wallet.
 */
@Composable
private fun LicenseStatusHomeCard(
    accessStatus: AccessStatus,
    pointsBalance: Int,
    isAdsRemoved: Boolean = false,
    onOpenStore: () -> Unit
) {
    val currentAccess = accessStatus

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("home_license_status_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = Brush.horizontalGradient(
                listOf(
                    when (currentAccess) {
                        is AccessStatus.PassActive -> PrimaryEmerald.copy(alpha = 0.6f)
                        is AccessStatus.TrialActive -> BlueAccent.copy(alpha = 0.6f)
                        else -> AmberAccent.copy(alpha = 0.55f)
                    },
                    SurfaceStroke.copy(alpha = 0.6f)
                )
            ),
            width = 1.25.dp
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = when (currentAccess) {
                        is AccessStatus.PassActive -> PrimaryEmerald.copy(alpha = 0.15f)
                        is AccessStatus.TrialActive -> BlueAccent.copy(alpha = 0.15f)
                        else -> AmberAccent.copy(alpha = 0.18f)
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = when (currentAccess) {
                                is AccessStatus.PassActive -> Icons.Default.CardGiftcard
                                is AccessStatus.TrialActive -> Icons.Default.FlashOn
                                is AccessStatus.Expired -> Icons.Default.Lock
                                AccessStatus.Loading -> Icons.Default.CheckCircle
                            },
                            contentDescription = null,
                            tint = when (currentAccess) {
                                is AccessStatus.PassActive -> PrimaryEmerald
                                is AccessStatus.TrialActive -> BlueAccent
                                is AccessStatus.Expired -> AmberBright
                                AccessStatus.Loading -> PrimaryEmerald
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = when (currentAccess) {
                                is AccessStatus.PassActive -> currentAccess.passTier.title
                                is AccessStatus.TrialActive -> "2-Din Free Trial"
                                is AccessStatus.Expired -> "Free Mode Chalu"
                                AccessStatus.Loading -> "Check ho raha hai..."
                            },
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "• $pointsBalance Pts",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = AmberBright
                            )
                        )
                        if (isAdsRemoved) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = IndigoAccent.copy(alpha = 0.18f)
                            ) {
                                Text(
                                    text = "AD FREE",
                                    maxLines = 1,
                                    softWrap = false,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 9.sp,
                                        color = IndigoAccent
                                    ),
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = when (currentAccess) {
                            is AccessStatus.PassActive -> "Samay baaki: ${currentAccess.formattedRemaining}"
                            is AccessStatus.TrialActive -> "Trial baaki: ${currentAccess.formattedRemaining}"
                            is AccessStatus.Expired -> "Points se filter kholein ya Pass lein"
                            AccessStatus.Loading -> "Account check ho raha hai..."
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (currentAccess !is AccessStatus.Loading) {
                Button(
                    onClick = onOpenStore,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = when (currentAccess) {
                            is AccessStatus.PassActive -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = when (currentAccess) {
                            is AccessStatus.PassActive -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSecondaryContainer
                        }
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("home_store_pass_button")
                ) {
                    Text(
                        text = if (currentAccess is AccessStatus.PassActive) "Dekhein" else "Store",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
            }
        }
    }
}

@Composable
private fun FixSetupTopCard(
    isAccessibilityEnabled: Boolean,
    isOverlayEnabled: Boolean,
    isBatteryUnrestricted: Boolean,
    onFixPriority: () -> Unit,
    onOpenRestrictedGuide: () -> Unit
) {
    val missingTitle = when {
        !isAccessibilityEnabled -> "Accessibility Service Band Hai"
        !isOverlayEnabled -> "Floating Overlay Permission Band Hai"
        else -> "Battery Saver Service Ko Kill Kar Sakta Hai"
    }
    val missingHint = when {
        !isAccessibilityEnabled ->
            "Auto-accept aur ride detection ke liye Accessibility ON karein."
        !isOverlayEnabled ->
            "Rapido ke upar 1-tap toggle rakhne ke liye Overlay permission dein."
        else ->
            "Background me app chalta rahe, isliye Battery Unrestricted karein."
    }

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("fix_setup_top_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = AmberAccent.copy(alpha = 0.14f)
        ),
        border = BorderStroke(1.5.dp, AmberAccent.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = AmberAccent.copy(alpha = 0.22f),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Build,
                            contentDescription = "Setup fix needed",
                            tint = AmberBright,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = missingTitle,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = missingHint,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onFixPriority,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AmberAccent,
                        contentColor = Color.Black
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("fix_setup_1tap_button")
                ) {
                    Text(
                        text = "Fix Setup (1-Tap)",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!isAccessibilityEnabled && PermissionUtils.isAndroid13OrHigher()) {
                    OutlinedButton(
                        onClick = onOpenRestrictedGuide,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("fix_setup_restricted_guide_button")
                    ) {
                        Text(
                            text = "Restricted Guide",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutonomousHealthTopCard(
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("fix_setup_top_card"),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = DarkElevatedSurface
        ),
        border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    shape = CircleShape,
                    color = PrimaryEmerald.copy(alpha = 0.16f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = "System fully operational",
                            tint = PrimaryEmerald,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Autonomous System Health: 100%",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Zero-Crash & Anti-Kill Shield Active • All Permissions Ready",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            CockpitStatusPill(
                text = "OPERATIONAL",
                color = PrimaryEmerald
            )
        }
    }
}

@Composable
private fun HomePendingVerificationCard(
    utr: String,
    onCheckStatus: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckStatus() }
            .testTag("home_pending_utr_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = PrimaryEmerald.copy(alpha = 0.1f)
        ),
        border = BorderStroke(1.dp, PrimaryEmerald.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Bank SMS verification background me chal raha hai",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "UTR $utr safe hai — confirm hote hi pass chalu ho jayega",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalButton(
                onClick = onCheckStatus,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("home_check_pending_utr_button")
            ) {
                Text(
                    text = "Check Status",
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
