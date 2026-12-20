package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.ActivityLogEntry
import com.example.AppSettings
import com.example.LicenseManager
import com.example.LogSeverity
import com.example.OrderPriorityMode
import com.example.ParsedRideOffer
import com.example.RideEvaluation
import com.example.SettingsState
import com.example.SmartEngineSnapshot
import com.example.SmartOptimizationEngine
import com.example.SmartOptimizationTip
import com.example.SmartTipType
import com.example.TTSManager
import com.example.TargetRideOffer
import com.example.TextAnalysisEngine
import com.example.data.OrderEntity
import com.example.data.OrderRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

enum class HistoryFilter {
    ALL,
    ACCEPTED,
    IGNORED,
    HIGH_TIP
}

class OrderMasterViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = OrderRepository.getInstance(application)
    private val _ttsStatus = MutableStateFlow("TTS Ready")
    val ttsStatus: StateFlow<String> = _ttsStatus.asStateFlow()

    // AppSettings & Smart Engine states
    val settingsState: StateFlow<SettingsState> = AppSettings.settingsState
    val liveLogs: StateFlow<List<ActivityLogEntry>> = AppSettings.logsFlow
    val smartEngineSnapshot: StateFlow<SmartEngineSnapshot> = SmartOptimizationEngine.snapshot

    // History search and filter state
    private val _historySearchQuery = MutableStateFlow("")
    val historySearchQuery: StateFlow<String> = _historySearchQuery.asStateFlow()

    private val _historyStatusFilter = MutableStateFlow(HistoryFilter.ALL)
    val historyStatusFilter: StateFlow<HistoryFilter> = _historyStatusFilter.asStateFlow()

    // Filtered order history from Room Database
    val orderHistory: StateFlow<List<OrderEntity>> = combine(
        repository.allOrders,
        _historySearchQuery,
        _historyStatusFilter
    ) { orders, query, filter ->
        orders.filter { order ->
            val matchesFilter = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.ACCEPTED -> order.isAccepted
                HistoryFilter.IGNORED -> !order.isAccepted
                HistoryFilter.HIGH_TIP -> {
                    order.decisionReason.contains("tip", ignoreCase = true) ||
                        order.decisionReason.contains("boost", ignoreCase = true) ||
                        order.decisionReason.contains("surge", ignoreCase = true) ||
                        order.fare >= 120.0
                }
            }
            val matchesQuery = if (query.isBlank()) {
                true
            } else {
                order.pickupLocation.contains(query, ignoreCase = true) ||
                order.dropLocation.contains(query, ignoreCase = true) ||
                order.decisionReason.contains(query, ignoreCase = true) ||
                order.fare.toString().contains(query)
            }
            matchesFilter && matchesQuery
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Historical statistics
    val totalOrdersCount = repository.allOrders
        .map { it.size }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val acceptedOrdersCount = repository.allOrders
        .map { list -> list.count { it.isAccepted } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val acceptedEarningsInr: StateFlow<Int> = repository.allOrders
        .map { list -> list.filter { it.isAccepted }.sumOf { it.fare.toInt() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    init {
        AppSettings.init(application)
        TTSManager.init(application)
        _ttsStatus.value = "TTS Active (${settingsState.value.voiceLanguage.uppercase(Locale.ROOT)})"
    }

    // --- Master Toggle ---
    fun toggleMasterAutomation() {
        val app = getApplication<Application>()
        val nextState = !settingsState.value.isAutoAcceptEnabled
        AppSettings.setAutoAcceptEnabled(app, nextState)
        val actualState = AppSettings.isAutoAcceptEnabled(app)
        if (nextState && !actualState) {
            AppSettings.addLog(
                title = "Automation Restricted",
                message = "Unable to enable Master Automation: Service is offline, verifying status, or locked by Admin.",
                severity = LogSeverity.WARNING
            )
            return
        }
        AppSettings.addLog(
            title = if (actualState) "Master Automation ACTIVE" else "Master Automation PAUSED",
            message = if (actualState) "Accessibility listener active. Evaluating screen overlay cards."
                     else "Screen overlay processing paused by captain.",
            severity = if (actualState) LogSeverity.INFO else LogSeverity.WARNING
        )
    }

    // --- Modular Filter Controls ---
    fun toggleMinFareFilter(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setMinFareEnabled(app, enabled)
    }

    fun setMinFare(value: Float) {
        val app = getApplication<Application>()
        AppSettings.setMinFare(app, value)
    }

    fun toggleMaxFareFilter(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setMaxFareEnabled(app, enabled)
    }

    fun setMaxFare(value: Float) {
        val app = getApplication<Application>()
        AppSettings.setMaxFare(app, value)
    }

    fun toggleMaxPickupDistFilter(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setMaxPickupDistanceEnabled(app, enabled)
    }

    fun setMaxPickupDistance(value: Float) {
        val app = getApplication<Application>()
        AppSettings.setMaxPickupDistance(app, value)
    }

    fun toggleMaxDropDistFilter(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setMaxDropDistanceEnabled(app, enabled)
    }

    fun setMaxDropDistance(value: Float) {
        val app = getApplication<Application>()
        AppSettings.setMaxDropDistance(app, value)
    }

    // --- Per-Km Rate Controls ---
    fun toggleMinPerKmRate(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setMinPerKmRateEnabled(app, enabled)
    }

    fun setMinPerKmRate(value: Float) {
        val app = getApplication<Application>()
        AppSettings.setMinPerKmRate(app, value)
    }

    // --- Destination Blacklist Controls ---
    fun toggleDestinationBlacklist(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setDestinationBlacklistEnabled(app, enabled)
    }

    fun addBlockedLocation(location: String) {
        val app = getApplication<Application>()
        AppSettings.addBlockedLocation(app, location)
    }

    fun removeBlockedLocation(location: String) {
        val app = getApplication<Application>()
        AppSettings.removeBlockedLocation(app, location)
    }

    fun toggleVoiceAnnouncer(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setVoiceAnnouncerEnabled(app, enabled)
    }

    // --- Floating Overlay Controls ---
    fun toggleFloatingOverlay(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setFloatingOverlayEnabled(app, enabled)
    }

    // --- Auto Click Controls (Full Automation vs Voice-Only) ---
    fun toggleAutoClick(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setAutoClickEnabled(app, enabled)
    }

    // --- Smart Order Engine Controls (Priority, Passive Skip, Self-Learning) ---
    fun toggleAutoReject(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setAutoRejectEnabled(app, enabled)
        AppSettings.addLog(
            title = if (enabled) "Auto-Dismiss Reject ON" else "Smart Passive Skip ON",
            message = if (enabled) {
                "Invalid order cards will be tapped Reject."
            } else {
                "Invalid cards skipped in 0ms without tapping Reject so best orders are never delayed."
            },
            severity = LogSeverity.INFO
        )
    }

    fun setOrderPriorityMode(mode: OrderPriorityMode) {
        val app = getApplication<Application>()
        AppSettings.setOrderPriorityMode(app, mode)
        AppSettings.addLog(
            title = "Priority Mode: ${mode.title}",
            message = "Multi-order ranking updated to ${mode.title} (${mode.subtitle}).",
            severity = LogSeverity.INFO
        )
    }

    fun toggleAdaptiveClick(enabled: Boolean) {
        val app = getApplication<Application>()
        AppSettings.setAdaptiveClickEnabled(app, enabled)
    }

    fun resetAdaptiveLearning() {
        val app = getApplication<Application>()
        SmartOptimizationEngine.resetLearning(app)
        AppSettings.addLog(
            title = "Smart Learning Reset",
            message = "Adaptive click telemetry & win-rate stats cleared.",
            severity = LogSeverity.INFO
        )
    }

    fun applySmartTip(tip: SmartOptimizationTip) {
        val app = getApplication<Application>()
        when (tip.tipType) {
            SmartTipType.DISABLE_AUTO_REJECT -> toggleAutoReject(false)
            SmartTipType.REDUCE_ACCEPT_DELAY -> {
                tip.suggestedLongValue?.let { AppSettings.setClickDelayMs(app, it) }
            }
            SmartTipType.LOWER_MIN_FARE -> {
                tip.suggestedFloatValue?.let { AppSettings.setMinFare(app, it) }
            }
            SmartTipType.RAISE_PICKUP_LIMIT -> {
                tip.suggestedFloatValue?.let { AppSettings.setMaxPickupDistance(app, it) }
            }
            SmartTipType.ADAPTIVE_GESTURE_LEARNED -> Unit
        }
        SmartOptimizationEngine.dismissTip(tip.id)
        AppSettings.addLog(
            title = "Smart Optimization Applied",
            message = tip.title,
            severity = LogSeverity.INFO
        )
    }

    fun dismissSmartTip(tipId: String) {
        SmartOptimizationEngine.dismissTip(tipId)
    }

    fun setVoiceLanguage(lang: String) {
        val app = getApplication<Application>()
        AppSettings.setVoiceLanguage(app, lang)
        TTSManager.applySettings(app)
        _ttsStatus.value = "TTS Active (${lang.uppercase(Locale.ROOT)})"
    }

    fun testTtsAnnouncement() {
        val app = getApplication<Application>()
        TTSManager.testAnnouncement(app)
    }

    fun applyPreset(presetName: String): Boolean {
        val app = getApplication<Application>()
        val applied = AppSettings.applyPreset(app, presetName)
        if (applied) {
            AppSettings.addLog(
                title = "Preset Applied: $presetName",
                message = "All modular filter thresholds updated according to $presetName profile.",
                severity = LogSeverity.INFO
            )
        }
        return applied
    }

    fun applySmartMode(mode: AppSettings.SmartMode): AppSettings.SmartModeApplyResult {
        val app = getApplication<Application>()
        val result = AppSettings.applySmartMode(app, mode)
        if (result.appliedCount > 0) {
            val label = when (mode) {
                AppSettings.SmartMode.SAFE -> "Safe Mode"
                AppSettings.SmartMode.ZYADA_KAMAI -> "Zyada Kamai"
                AppSettings.SmartMode.CUSTOM -> "Custom"
            }
            AppSettings.addLog(
                title = "Smart Mode Applied: $label",
                message = "Updated ${result.appliedCount} filter rules for $label.",
                severity = LogSeverity.INFO
            )
        }
        return result
    }

    fun resetToSafeDefaults(): Int {
        val app = getApplication<Application>()
        val resetCount = AppSettings.resetAllFiltersToSafeDefault(app)
        AppSettings.addLog(
            title = "Filters Reset to Safe Default",
            message = "Restored $resetCount unlocked filter rules to Safe Mode defaults.",
            severity = LogSeverity.INFO
        )
        return resetCount
    }

    fun speakFilterExplanation(text: String) {
        val app = getApplication<Application>()
        TTSManager.speakGuide(app, text, flush = true)
    }

    // --- Order History Actions ---
    fun setHistorySearchQuery(query: String) {
        _historySearchQuery.value = query
    }

    fun setHistoryStatusFilter(filter: HistoryFilter) {
        _historyStatusFilter.value = filter
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
        }
    }

    fun deleteOrder(orderId: Long) {
        viewModelScope.launch {
            repository.deleteOrder(orderId)
        }
    }

    fun clearLiveFeed() {
        AppSettings.clearLogs()
    }

    // --- Sandbox Simulation for Quick Testing ---
    fun simulateRideOffer(
        fare: Double = 45.0,
        pickupDist: Double = 0.6,
        dropDist: Double = 2.4,
        pickupLoc: String = "City Centre • Premji's Park, 9, Subhash Road, opp. Aalap-A, Limda Chowk, Panchnath Plot, Sadar, 360001",
        dropLoc: String = "Rajkot railway station • Rajkot Junction, Railway Station Road, Junction Plot, Rajkot, Gujarat, India"
    ) {
        val app = getApplication<Application>()
        val state = settingsState.value
        val parsedOffer = ParsedRideOffer(
            rawText = "Auto Boost\n₹${fare.toInt()} 1\n₹57 AUTO\n${pickupDist} km 2\n$pickupLoc 3\n${dropDist} km 4\n$dropLoc 5\nAccept",
            totalFare = fare,
            fareBreakdown = listOf(fare),
            pickupDistanceKm = pickupDist,
            dropDistanceKm = dropDist,
            hasAcceptButton = true,
            targetOffer = TargetRideOffer(
                fare = fare,
                pickupDistance = pickupDist,
                pickupLocation = pickupLoc,
                dropDistance = dropDist,
                dropLocation = dropLoc
            )
        )

        val evaluation = com.example.RapidoAccessibilityService.evaluateOfferWithEffectiveLicensing(
            context = app,
            offer = parsedOffer
        )

        val logSeverity = if (evaluation.isAccepted) LogSeverity.MATCH_ACCEPTED else LogSeverity.REJECTED
        AppSettings.addLog(
            title = if (evaluation.isAccepted) "Simulated: Offer Accepted" else "Simulated: Offer Filtered",
            message = "${if (evaluation.isAccepted) "ACCEPTED" else "IGNORED"}: ₹${fare.toInt()} | Pickup: ${pickupDist}km | Drop: ${dropDist}km (${evaluation.decisionReason})",
            severity = logSeverity,
            evaluation = evaluation
        )

        // Persist to Room Database via AppSettings
        AppSettings.recordEvaluation(app, evaluation)

        // Update session last accepted fare for floating overlay badge
        if (evaluation.isAccepted) {
            AppSettings.updateLastAcceptedFare(app, fare)
        }

        // Voice announcement for all 5 fields (only when TTS Voice is unlocked & enabled)
        if (AppSettings.isVoiceAnnouncerEnabled(app)) {
            val announcement = if (evaluation.isAccepted) {
                parsedOffer.targetOffer?.let {
                    TTSManager.formatCleanVoiceAnnouncement(it, state.voiceLanguage)
                } ?: "Ride Accepted: ₹${evaluation.offer.totalFare?.toInt() ?: 0}"
            } else {
                "Ride Ignored: ${evaluation.decisionReason}"
            }
            TTSManager.speak(app, announcement, flush = true)
        }
    }

    override fun onCleared() {
        super.onCleared()
    }
}
