package com.example

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import kotlin.math.roundToInt

enum class ClickStrategyPreference(val title: String, val shortLabel: String) {
    AUTO_ADAPTIVE("Auto-Adaptive", "Auto-Adaptive"),
    ACTION_CLICK_FIRST("Accessibility Click First", "Standard Click"),
    GESTURE_FIRST("Direct Fast Gesture First", "Fast Gesture");

    companion object {
        fun fromName(raw: String?): ClickStrategyPreference {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: AUTO_ADAPTIVE
        }
    }
}

enum class ClickAttemptStrategy {
    ACTION_CLICK,
    COMPOSE_GESTURE,
    COORDINATE_TAP
}

enum class SmartTipType {
    LOWER_MIN_FARE,
    RAISE_PICKUP_LIMIT,
    DISABLE_AUTO_REJECT,
    REDUCE_ACCEPT_DELAY,
    ADAPTIVE_GESTURE_LEARNED
}

@Immutable
data class SmartOptimizationTip(
    val id: String,
    val title: String,
    val message: String,
    val actionLabel: String,
    val tipType: SmartTipType,
    val suggestedFloatValue: Float? = null,
    val suggestedLongValue: Long? = null
)

@Immutable
data class SmartEngineSnapshot(
    val totalEvaluated: Int = 0,
    val matchedCount: Int = 0,
    val skippedCount: Int = 0,
    val confirmedCount: Int = 0,
    val missedTakenCount: Int = 0,
    val stalledCount: Int = 0,
    val clickFailedCount: Int = 0,
    val avgAcceptedFare: Int = 0,
    val avgRatePerKm: Float = 0f,
    val winRatePercent: Int = 0,
    val learnedStrategy: ClickStrategyPreference = ClickStrategyPreference.AUTO_ADAPTIVE,
    val consecutiveActionClickStalls: Int = 0,
    val consecutiveActionClickFailures: Int = 0,
    val consecutiveGestureStalls: Int = 0,
    val activeRecommendation: SmartOptimizationTip? = null,
    val learnedStatusSummary: String = "Auto-Adaptive • Monitoring device speed",
    val efficiencyScore: Int = 100,
    val marketDemandStatus: String = "Monitoring Market"
)

/**
 * Self-Independent & Self-Improving On-Device Intelligence Engine (100% offline, Rs. 0).
 *
 * Capabilities:
 * 1. Learns the fastest, most reliable Accept click method per device/Rapido UI update:
 *    automatically promotes Direct Gesture First when accessibility ACTION_CLICK repeatedly stalls
 *    (saving ~450ms per order), and self-heals back if direct gestures stall.
 * 2. Tracks real-time skip reasons (Min Fare, Pickup Distance, Rate/km, Blacklist) and Win Rate
 *    to generate actionable 1-tap self-improvement recommendations for the captain.
 */
object SmartOptimizationEngine {
    private const val PREFS_NAME = "order_master_smart_engine"
    private const val KEY_LEARNED_STRATEGY = "learned_strategy"
    private const val KEY_TOTAL_EVALUATED = "total_evaluated"
    private const val KEY_MATCHED_COUNT = "matched_count"
    private const val KEY_CONFIRMED_COUNT = "confirmed_count"
    private const val KEY_MISSED_TAKEN_COUNT = "missed_taken_count"
    private const val KEY_STALLED_COUNT = "stalled_count"
    private const val KEY_CLICK_FAILED_COUNT = "click_failed_count"
    private const val KEY_CONFIRMED_FARE_SUM = "confirmed_fare_sum"
    private const val KEY_CONFIRMED_DIST_SUM = "confirmed_dist_sum"
    private const val KEY_CONFIRMED_DIST_COUNT = "confirmed_dist_count"
    private const val KEY_SKIP_LOW_FARE = "skip_low_fare"
    private const val KEY_SKIP_HIGH_PICKUP = "skip_high_pickup"
    private const val KEY_SKIP_LOW_RATE = "skip_low_rate"
    private const val KEY_SKIP_HIGH_DROP = "skip_high_drop"
    private const val KEY_SKIP_BLACKLIST = "skip_blacklist"

    private const val ACTION_CLICK_STALL_PROMOTE_THRESHOLD = 2
    private const val ACTION_CLICK_FAIL_PROMOTE_THRESHOLD = 3
    private const val GESTURE_STALL_DEMOTE_THRESHOLD = 3

    private val lock = Any()

    @Volatile
    private var appContextRef: Context? = null

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var learnedStrategy: ClickStrategyPreference = ClickStrategyPreference.AUTO_ADAPTIVE

    private var totalEvaluated: Int = 0
    private var matchedCount: Int = 0
    private var skippedCount: Int = 0
    private var confirmedCount: Int = 0
    private var missedTakenCount: Int = 0
    private var stalledCount: Int = 0
    private var clickFailedCount: Int = 0
    private var confirmedFareSum: Double = 0.0
    private var confirmedDistSum: Double = 0.0
    private var confirmedDistCount: Int = 0

    private var skipLowFare: Int = 0
    private var skipHighPickup: Int = 0
    private var skipLowRate: Int = 0
    private var skipHighDrop: Int = 0
    private var skipBlacklist: Int = 0

    private var consecutiveActionClickStalls: Int = 0
    private var consecutiveActionClickFailures: Int = 0
    private var consecutiveGestureStalls: Int = 0
    private val dismissedTipIds = HashSet<String>()

    private val _snapshot = MutableStateFlow(SmartEngineSnapshot())
    val snapshot: StateFlow<SmartEngineSnapshot> = _snapshot.asStateFlow()

    fun init(context: Context) {
        val appCtx = runCatching { context.applicationContext }.getOrNull() ?: context
        synchronized(lock) {
            appContextRef = appCtx
            if (!initialized) {
                val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                learnedStrategy = ClickStrategyPreference.fromName(prefs.getString(KEY_LEARNED_STRATEGY, null))
                totalEvaluated = prefs.getInt(KEY_TOTAL_EVALUATED, 0)
                matchedCount = prefs.getInt(KEY_MATCHED_COUNT, 0)
                confirmedCount = prefs.getInt(KEY_CONFIRMED_COUNT, 0)
                missedTakenCount = prefs.getInt(KEY_MISSED_TAKEN_COUNT, 0)
                stalledCount = prefs.getInt(KEY_STALLED_COUNT, 0)
                clickFailedCount = prefs.getInt(KEY_CLICK_FAILED_COUNT, 0)
                confirmedFareSum = prefs.getFloat(KEY_CONFIRMED_FARE_SUM, 0f).toDouble()
                confirmedDistSum = prefs.getFloat(KEY_CONFIRMED_DIST_SUM, 0f).toDouble()
                confirmedDistCount = prefs.getInt(KEY_CONFIRMED_DIST_COUNT, 0)
                skipLowFare = prefs.getInt(KEY_SKIP_LOW_FARE, 0)
                skipHighPickup = prefs.getInt(KEY_SKIP_HIGH_PICKUP, 0)
                skipLowRate = prefs.getInt(KEY_SKIP_LOW_RATE, 0)
                skipHighDrop = prefs.getInt(KEY_SKIP_HIGH_DROP, 0)
                skipBlacklist = prefs.getInt(KEY_SKIP_BLACKLIST, 0)
                skippedCount = (totalEvaluated - matchedCount).coerceAtLeast(0)
                initialized = true
            }
            publishLocked(AppSettings.settingsState.value)
        }
    }

    fun shouldPreferDirectGesture(isAdaptiveEnabled: Boolean = true): Boolean {
        if (!isAdaptiveEnabled) return false
        return learnedStrategy == ClickStrategyPreference.GESTURE_FIRST
    }

    fun recordEvaluationOutcome(context: Context?, evaluation: RideEvaluation) {
        val ctx = runCatching { context?.applicationContext }.getOrNull() ?: appContextRef
        synchronized(lock) {
            if (ctx != null && !initialized) {
                init(ctx)
            }
            totalEvaluated++
            if (evaluation.isAccepted) {
                matchedCount++
            } else {
                skippedCount++
                val reason = evaluation.decisionReason.lowercase(Locale.ROOT)
                when {
                    reason.contains("blacklisted") -> skipBlacklist++
                    reason.contains("per-km") -> skipLowRate++
                    reason.contains("min limit") -> skipLowFare++
                    reason.contains("pickup distance") -> skipHighPickup++
                    reason.contains("drop distance") -> skipHighDrop++
                }
            }
            persistCountersLocked(ctx)
            publishLocked(AppSettings.settingsState.value)
        }
    }

    fun recordClickAttempt(
        context: Context?,
        strategyUsed: ClickAttemptStrategy,
        acceptanceState: RapidoAccessibilityService.AcceptanceState?,
        clicked: Boolean,
        fare: Double? = null,
        pickupKm: Double? = null,
        dropKm: Double? = null,
        isAdaptiveEnabled: Boolean = true
    ) {
        val ctx = runCatching { context?.applicationContext }.getOrNull() ?: appContextRef
        synchronized(lock) {
            if (ctx != null && !initialized) {
                init(ctx)
            }

            if (!clicked || acceptanceState == null) {
                clickFailedCount++
                if (strategyUsed == ClickAttemptStrategy.ACTION_CLICK) {
                    consecutiveActionClickFailures++
                }
                maybeAdaptStrategyLocked(isAdaptiveEnabled)
                persistCountersLocked(ctx)
                publishLocked(AppSettings.settingsState.value)
                return
            }

            when (acceptanceState) {
                RapidoAccessibilityService.AcceptanceState.CONFIRMED_ACCEPTED -> {
                    confirmedCount++
                    consecutiveActionClickStalls = 0
                    consecutiveActionClickFailures = 0
                    consecutiveGestureStalls = 0
                    if (fare != null && fare > 0.0) {
                        confirmedFareSum += fare
                        val totalKm = (pickupKm ?: 0.0) + (dropKm ?: 0.0)
                        if (totalKm > 0.0) {
                            confirmedDistSum += totalKm
                            confirmedDistCount++
                        }
                    }
                }
                RapidoAccessibilityService.AcceptanceState.REJECTED_OR_TAKEN -> {
                    missedTakenCount++
                    if (strategyUsed == ClickAttemptStrategy.ACTION_CLICK) {
                        // A slow ACTION_CLICK (including 450ms post-check) can lose fast races; count toward adaptive speed promotion
                        consecutiveActionClickFailures++
                    }
                }
                RapidoAccessibilityService.AcceptanceState.STALLED_OR_TIMED_OUT -> {
                    stalledCount++
                    if (strategyUsed == ClickAttemptStrategy.ACTION_CLICK) {
                        consecutiveActionClickStalls++
                    } else {
                        consecutiveGestureStalls++
                    }
                }
            }

            maybeAdaptStrategyLocked(isAdaptiveEnabled)
            persistCountersLocked(ctx)
            publishLocked(AppSettings.settingsState.value)
        }
    }

    private fun maybeAdaptStrategyLocked(isAdaptiveEnabled: Boolean) {
        if (!isAdaptiveEnabled) return
        when (learnedStrategy) {
            ClickStrategyPreference.AUTO_ADAPTIVE,
            ClickStrategyPreference.ACTION_CLICK_FIRST -> {
                if (consecutiveActionClickStalls >= ACTION_CLICK_STALL_PROMOTE_THRESHOLD ||
                    consecutiveActionClickFailures >= ACTION_CLICK_FAIL_PROMOTE_THRESHOLD
                ) {
                    learnedStrategy = ClickStrategyPreference.GESTURE_FIRST
                    consecutiveActionClickStalls = 0
                    consecutiveActionClickFailures = 0
                }
            }
            ClickStrategyPreference.GESTURE_FIRST -> {
                if (consecutiveGestureStalls >= GESTURE_STALL_DEMOTE_THRESHOLD) {
                    // Self-heal back if direct gesture repeatedly stalled
                    learnedStrategy = ClickStrategyPreference.ACTION_CLICK_FIRST
                    consecutiveGestureStalls = 0
                }
            }
        }
    }

    fun refreshRecommendations(settings: SettingsState) {
        synchronized(lock) {
            publishLocked(settings)
        }
    }

    fun dismissTip(tipId: String) {
        synchronized(lock) {
            dismissedTipIds.add(tipId)
            publishLocked(AppSettings.settingsState.value)
        }
    }

    fun resetLearning(context: Context?) {
        val ctx = runCatching { context?.applicationContext }.getOrNull() ?: appContextRef
        synchronized(lock) {
            totalEvaluated = 0
            matchedCount = 0
            skippedCount = 0
            confirmedCount = 0
            missedTakenCount = 0
            stalledCount = 0
            clickFailedCount = 0
            confirmedFareSum = 0.0
            confirmedDistSum = 0.0
            confirmedDistCount = 0
            skipLowFare = 0
            skipHighPickup = 0
            skipLowRate = 0
            skipHighDrop = 0
            skipBlacklist = 0
            consecutiveActionClickStalls = 0
            consecutiveActionClickFailures = 0
            consecutiveGestureStalls = 0
            learnedStrategy = ClickStrategyPreference.AUTO_ADAPTIVE
            dismissedTipIds.clear()
            ctx?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)?.edit()?.clear()?.apply()
            publishLocked(AppSettings.settingsState.value)
        }
    }

    private fun publishLocked(settings: SettingsState) {
        val outcomeDenom = confirmedCount + missedTakenCount
        val winRate = if (outcomeDenom > 0) {
            ((confirmedCount * 100f) / outcomeDenom).roundToInt().coerceIn(0, 100)
        } else {
            0
        }
        val avgFare = if (confirmedCount > 0 && confirmedFareSum > 0.0) {
            (confirmedFareSum / confirmedCount).roundToInt()
        } else {
            0
        }
        val avgPerKm = if (confirmedDistCount > 0 && confirmedDistSum > 0.0 && confirmedFareSum > 0.0) {
            (confirmedFareSum / confirmedDistSum).toFloat()
        } else {
            0f
        }

        val summary = when (learnedStrategy) {
            ClickStrategyPreference.GESTURE_FIRST ->
                "Fast Gesture Learned • Direct tap active (450ms faster)"
            ClickStrategyPreference.ACTION_CLICK_FIRST ->
                "Standard Click Active • Self-healed fallback"
            ClickStrategyPreference.AUTO_ADAPTIVE ->
                if (!settings.isAutoRejectEnabled) {
                    "Auto-Adaptive • Passive Skip ON (0ms block)"
                } else {
                    "Auto-Adaptive • Monitoring speed & win rate"
                }
        }

        val recommendation = buildRecommendationLocked(settings, outcomeDenom, winRate)

        val efficiency = when {
            outcomeDenom == 0 -> 98
            else -> {
                var score = winRate
                if (!settings.isAutoRejectEnabled) score += 10
                if (learnedStrategy == ClickStrategyPreference.GESTURE_FIRST) score += 10
                score.coerceIn(35, 100)
            }
        }
        val demand = when {
            totalEvaluated >= 15 -> "High Rush Density"
            totalEvaluated >= 5 -> "Active Market Flow"
            else -> "Market Scan Active"
        }

        _snapshot.value = SmartEngineSnapshot(
            totalEvaluated = totalEvaluated,
            matchedCount = matchedCount,
            skippedCount = skippedCount,
            confirmedCount = confirmedCount,
            missedTakenCount = missedTakenCount,
            stalledCount = stalledCount,
            clickFailedCount = clickFailedCount,
            avgAcceptedFare = avgFare,
            avgRatePerKm = avgPerKm,
            winRatePercent = winRate,
            learnedStrategy = learnedStrategy,
            consecutiveActionClickStalls = consecutiveActionClickStalls,
            consecutiveActionClickFailures = consecutiveActionClickFailures,
            consecutiveGestureStalls = consecutiveGestureStalls,
            activeRecommendation = recommendation,
            learnedStatusSummary = summary,
            efficiencyScore = efficiency,
            marketDemandStatus = demand
        )
    }

    private fun buildRecommendationLocked(
        settings: SettingsState,
        outcomeDenom: Int,
        winRate: Int
    ): SmartOptimizationTip? {
        if (settings.isAutoRejectEnabled && "tip_disable_auto_reject" !in dismissedTipIds) {
            return SmartOptimizationTip(
                id = "tip_disable_auto_reject",
                title = "Reject Click Band Karein (0ms Passive Skip)",
                message = "Bad orders par Reject dabane me 0.5-1.5 sec kharab hote hain jisse best orders miss ho sakte hain. Passive Skip chalu karein.",
                actionLabel = "Passive Skip ON Karein",
                tipType = SmartTipType.DISABLE_AUTO_REJECT
            )
        }

        if (outcomeDenom >= 3 && winRate < 60 && settings.clickDelayMs > 350L &&
            "tip_reduce_delay" !in dismissedTipIds
        ) {
            val targetDelay = 300L
            return SmartOptimizationTip(
                id = "tip_reduce_delay",
                title = "Accept Speed Tez Karein ($winRate% Win Rate)",
                message = "$missedTakenCount orders dusre captains ne pehle utha liye. Click delay ko ${targetDelay}ms karne se win rate badhega.",
                actionLabel = "300ms Karein",
                tipType = SmartTipType.REDUCE_ACCEPT_DELAY,
                suggestedLongValue = targetDelay
            )
        }

        if (totalEvaluated >= 8) {
            val lowFareRatio = skipLowFare.toFloat() / totalEvaluated.toFloat()
            if (settings.isMinFareEnabled && lowFareRatio >= 0.6f && settings.minFare > AppSettings.MIN_FARE_RANGE_START &&
                "tip_lower_min_fare" !in dismissedTipIds
            ) {
                val suggested = ((settings.minFare * 0.85f) / 5f).roundToInt() * 5f
                val clamped = suggested.coerceIn(AppSettings.MIN_FARE_RANGE_START, settings.minFare - 5f)
                if (clamped >= AppSettings.MIN_FARE_RANGE_START) {
                    return SmartOptimizationTip(
                        id = "tip_lower_min_fare",
                        title = "Zyada Orders Pane Ke Liye Min Fare Ghataein",
                        message = "${(lowFareRatio * 100).roundToInt()}% orders Min Fare (₹${settings.minFare.toInt()}) ki wajah se skip hue. ₹${clamped.toInt()} try karein.",
                        actionLabel = "₹${clamped.toInt()} Set Karein",
                        tipType = SmartTipType.LOWER_MIN_FARE,
                        suggestedFloatValue = clamped
                    )
                }
            }

            val pickupRatio = skipHighPickup.toFloat() / totalEvaluated.toFloat()
            if (settings.isMaxPickupDistanceEnabled && pickupRatio >= 0.6f && settings.maxPickupDistance < AppSettings.MAX_PICKUP_DISTANCE_KM &&
                "tip_raise_pickup" !in dismissedTipIds
            ) {
                val suggested = (settings.maxPickupDistance + 0.5f).coerceAtMost(AppSettings.MAX_PICKUP_DISTANCE_KM)
                return SmartOptimizationTip(
                    id = "tip_raise_pickup",
                    title = "Pickup Range Thoda Badhaein",
                    message = "${(pickupRatio * 100).roundToInt()}% orders Pickup Distance (${settings.maxPickupDistance} km) ke bahar the. ${suggested} km try karein.",
                    actionLabel = "${suggested} km Karein",
                    tipType = SmartTipType.RAISE_PICKUP_LIMIT,
                    suggestedFloatValue = suggested
                )
            }
        }

        return null
    }

    private fun persistCountersLocked(context: Context?) {
        val prefs: SharedPreferences = context?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) ?: return
        prefs.edit()
            .putString(KEY_LEARNED_STRATEGY, learnedStrategy.name)
            .putInt(KEY_TOTAL_EVALUATED, totalEvaluated)
            .putInt(KEY_MATCHED_COUNT, matchedCount)
            .putInt(KEY_CONFIRMED_COUNT, confirmedCount)
            .putInt(KEY_MISSED_TAKEN_COUNT, missedTakenCount)
            .putInt(KEY_STALLED_COUNT, stalledCount)
            .putInt(KEY_CLICK_FAILED_COUNT, clickFailedCount)
            .putFloat(KEY_CONFIRMED_FARE_SUM, confirmedFareSum.toFloat())
            .putFloat(KEY_CONFIRMED_DIST_SUM, confirmedDistSum.toFloat())
            .putInt(KEY_CONFIRMED_DIST_COUNT, confirmedDistCount)
            .putInt(KEY_SKIP_LOW_FARE, skipLowFare)
            .putInt(KEY_SKIP_HIGH_PICKUP, skipHighPickup)
            .putInt(KEY_SKIP_LOW_RATE, skipLowRate)
            .putInt(KEY_SKIP_HIGH_DROP, skipHighDrop)
            .putInt(KEY_SKIP_BLACKLIST, skipBlacklist)
            .apply()
    }
}
