package com.example

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.data.repository.AppConfigRepository
import kotlin.coroutines.resume
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Production-ready Android Accessibility Service that monitors on-screen ride/order requests
 * from driver apps (specifically Rapido Captain: com.rapido.rider) and automatically
 * executes an "Accept" action when user-configured criteria (Min Fare, Max Pickup Distance) are met.
 *
 * Implements isolated UI Tree Parsing and Grouping to prevent text cross-contamination between
 * simultaneous offers, a sequential multi-order evaluation queue, bounds-targeted click execution,
 * duplicate suppression via offer hashing, and sequential Text-to-Speech voice announcements (QUEUE_ADD).
 */
open class RapidoAccessibilityService : AccessibilityService() {

    companion object {
        const val TAG = "RapidoAccessibilityService"
        const val TARGET_PACKAGE = "com.rapido.rider"
        const val DEBOUNCE_WINDOW_MS = 100L // 100ms debounce to balance ultra-fast response with frame rate stability
        const val COOLDOWN_MS = 2000L // 2 seconds delay between order acceptance
        const val REJECT_DEBOUNCE_MS = 400L // 400ms debounce after rejecting an invalid card
        const val MAX_TRAVERSAL_TIMEOUT_MS = 250L // Generous budget to avoid mid-tree aborts on deeply nested Compose layouts on budget devices
        const val MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS = 60L // Tight Main-thread budget during active dragging or offer transitions
        const val MAX_DIAGNOSTIC_SNAPSHOT_TIMEOUT_MS = 60L // Lower snapshot budget so diagnostics never stall Main/binder threads
        const val MAX_TRAVERSAL_DEPTH = 30       // Deep traversal support for Rapido Jetpack Compose hierarchies
        const val MIN_COORDINATE_TAP_INTERVAL_MS = 200L // Guard against runaway loops while allowing fast Pro Mode (300-800ms) clicks & retries
        const val MORE_ORDERS_EXPAND_COOLDOWN_MS = 1500L // Prevent rapid re-tapping of "See N more orders"
        const val UI_SNAPSHOT_CAPTURE_INTERVAL_MS = 2000L
        const val MAX_DIAGNOSTIC_NODES = 120
        const val MAX_HOT_DIAGNOSTIC_NODES = 80
        const val SERVICE_ALERT_CHANNEL_ID = "order_master_service_alert_channel"
        const val SERVICE_KILLED_NOTIFICATION_ID = 2051
        const val PARSE_MISS_REFRESH_THRESHOLD = 3
        const val PARSE_MISS_REFRESH_COOLDOWN_MS = 10 * 60 * 1000L
        const val STUCK_PENDING_EXECUTION_HEAL_MS = 6_000L
        private const val OVERLAY_SYNC_THROTTLE_MS = 15_000L

        @Volatile
        var isServiceRunning: Boolean = false
            protected set

        @Volatile
        var instance: RapidoAccessibilityService? = null
            protected set

        @Volatile
        private var lastSanitizedUiSnapshotJson: String? = null

        @Volatile
        private var lastSnapshotCapturedAtMs: Long = 0L

        fun getLastSanitizedUiSnapshotJson(): String? = lastSanitizedUiSnapshotJson

        fun getLastSnapshotCapturedAtMs(): Long = lastSnapshotCapturedAtMs

        fun clearSanitizedUiSnapshotForTesting() {
            lastSanitizedUiSnapshotJson = null
            lastSnapshotCapturedAtMs = 0L
        }

        const val FREE_MODE_MIN_ACCEPT_DELAY_MS = 1000L
        const val FREE_MODE_DEFAULT_ACCEPT_DELAY_MS = 1200L
        const val FREE_MODE_MAX_ACCEPT_DELAY_MS = 2000L
        const val PRO_MODE_MIN_ACCEPT_DELAY_MS = 300L
        const val PRO_MODE_MAX_ACCEPT_DELAY_MS = 800L
        const val FREE_MODE_POST_CLICK_VERIFY_DELAY_MS = 120L
        const val ACCESSIBILITY_NOTIFICATION_TIMEOUT_MS = 120L
        const val TAP_JITTER_MAX_PX = 8f
        const val MIN_TAP_DURATION_MS = 45L
        const val MAX_TAP_DURATION_MS = 80L
        const val COMPOSE_TAP_MIN_DURATION_MS = 55L
        const val COMPOSE_TAP_MAX_DURATION_MS = 85L

        @androidx.annotation.VisibleForTesting
        internal fun randomTapDurationMs(): Long =
            Random.nextLong(MIN_TAP_DURATION_MS, MAX_TAP_DURATION_MS + 1L)

        @androidx.annotation.VisibleForTesting
        internal fun randomComposeTapDurationMs(): Long =
            Random.nextLong(COMPOSE_TAP_MIN_DURATION_MS, COMPOSE_TAP_MAX_DURATION_MS + 1L)

        @androidx.annotation.VisibleForTesting
        internal fun computeJitteredTapCoordinates(
            x: Float,
            y: Float,
            bounds: Rect?,
            screenWidth: Float,
            screenHeight: Float,
            jitterX: Float = ((Random.nextFloat() * 2f) - 1f) * TAP_JITTER_MAX_PX,
            jitterY: Float = ((Random.nextFloat() * 2f) - 1f) * TAP_JITTER_MAX_PX
        ): Pair<Float, Float> {
            val maxScreenX = (screenWidth - 1f).coerceAtLeast(0f)
            val maxScreenY = (screenHeight - 1f).coerceAtLeast(0f)

            val minX: Float
            val maxX: Float
            val minY: Float
            val maxY: Float
            if (bounds != null && !bounds.isEmpty && bounds.width() > 0 && bounds.height() > 0) {
                minX = bounds.left.toFloat().coerceIn(0f, maxScreenX)
                maxX = (bounds.right - 1).toFloat().coerceAtLeast(bounds.left.toFloat()).coerceIn(minX, maxScreenX)
                minY = bounds.top.toFloat().coerceIn(0f, maxScreenY)
                maxY = (bounds.bottom - 1).toFloat().coerceAtLeast(bounds.top.toFloat()).coerceIn(minY, maxScreenY)
            } else {
                minX = 0f
                maxX = maxScreenX
                minY = 0f
                maxY = maxScreenY
            }

            val finalX = (x + jitterX).coerceIn(minX, maxX)
            val finalY = (y + jitterY).coerceIn(minY, maxY)
            return finalX to finalY
        }

        /**
         * Avoids tapping directly on top of the floating overlay HUD bubble when [overlayBounds]
         * covers the center of a wide Accept button, selecting an uncovered point strictly within [bounds].
         */
        @androidx.annotation.VisibleForTesting
        internal fun computeOverlaySafeTapCoordinates(
            x: Float,
            y: Float,
            bounds: Rect?,
            overlayBounds: Rect?,
            screenWidth: Float,
            screenHeight: Float,
            safetyMarginPx: Int = 14
        ): Pair<Float, Float> {
            val maxScreenX = (screenWidth - 1f).coerceAtLeast(0f)
            val maxScreenY = (screenHeight - 1f).coerceAtLeast(0f)
            val clampedX = x.coerceIn(0f, maxScreenX)
            val clampedY = y.coerceIn(0f, maxScreenY)

            if (overlayBounds == null || overlayBounds.isEmpty || bounds == null || bounds.isEmpty) {
                return clampedX to clampedY
            }

            val dangerRect = Rect(
                overlayBounds.left - safetyMarginPx,
                overlayBounds.top - safetyMarginPx,
                overlayBounds.right + safetyMarginPx,
                overlayBounds.bottom + safetyMarginPx
            )
            if (!dangerRect.contains(clampedX.roundToIntCompat(), clampedY.roundToIntCompat())) {
                return clampedX to clampedY
            }

            val edgePadX = minOf(24, (bounds.width() / 6).coerceAtLeast(1))
            val edgePadY = minOf(12, (bounds.height() / 5).coerceAtLeast(1))
            val innerLeft = (bounds.left + edgePadX).coerceAtMost(bounds.centerX()).toFloat().coerceIn(0f, maxScreenX)
            val innerRight = (bounds.right - 1 - edgePadX).coerceAtLeast(bounds.centerX()).toFloat().coerceIn(innerLeft, maxScreenX)
            val innerTop = (bounds.top + edgePadY).coerceAtMost(bounds.centerY()).toFloat().coerceIn(0f, maxScreenY)
            val innerBottom = (bounds.bottom - 1 - edgePadY).coerceAtLeast(bounds.centerY()).toFloat().coerceIn(innerTop, maxScreenY)

            val candidates = listOf(
                ((dangerRect.right + 12).toFloat().coerceIn(innerLeft, innerRight)) to clampedY.coerceIn(innerTop, innerBottom),
                ((dangerRect.left - 12).toFloat().coerceIn(innerLeft, innerRight)) to clampedY.coerceIn(innerTop, innerBottom),
                innerRight to clampedY.coerceIn(innerTop, innerBottom),
                innerLeft to clampedY.coerceIn(innerTop, innerBottom),
                clampedX.coerceIn(innerLeft, innerRight) to ((dangerRect.bottom + 12).toFloat().coerceIn(innerTop, innerBottom)),
                clampedX.coerceIn(innerLeft, innerRight) to ((dangerRect.top - 12).toFloat().coerceIn(innerTop, innerBottom))
            )

            val safeCandidate = candidates
                .filter { (cx, cy) -> !dangerRect.contains(cx.roundToIntCompat(), cy.roundToIntCompat()) }
                .minByOrNull { (cx, cy) -> kotlin.math.hypot((cx - clampedX).toDouble(), (cy - clampedY).toDouble()) }
                ?: candidates
                    .filter { (cx, cy) -> !overlayBounds.contains(cx.roundToIntCompat(), cy.roundToIntCompat()) }
                    .maxByOrNull { (cx, cy) -> kotlin.math.hypot((cx - overlayBounds.centerX()).toDouble(), (cy - overlayBounds.centerY()).toDouble()) }

            return safeCandidate ?: (clampedX to clampedY)
        }

        private fun Float.roundToIntCompat(): Int = kotlin.math.round(this).toInt()

        @androidx.annotation.VisibleForTesting
        fun isOfferProcessedForTesting(service: RapidoAccessibilityService, offerId: String): Boolean {
            return synchronized(service.processedOfferIds) { service.processedOfferIds.contains(offerId) }
        }

        @androidx.annotation.VisibleForTesting
        fun addProcessedOfferForTesting(service: RapidoAccessibilityService, offerId: String) {
            synchronized(service.processedOfferIds) { service.processedOfferIds.add(offerId) }
        }

        @androidx.annotation.VisibleForTesting
        fun removeProcessedOfferForTesting(service: RapidoAccessibilityService, offerId: String) {
            synchronized(service.processedOfferIds) { service.processedOfferIds.remove(offerId) }
        }

        @androidx.annotation.VisibleForTesting
        fun clearProcessedOffersForTesting(service: RapidoAccessibilityService) {
            synchronized(service.processedOfferIds) { service.processedOfferIds.clear() }
        }

        @androidx.annotation.VisibleForTesting
        fun getProcessedOfferCountForTesting(service: RapidoAccessibilityService): Int {
            return synchronized(service.processedOfferIds) { service.processedOfferIds.size }
        }

        @androidx.annotation.VisibleForTesting
        fun setServiceRunningForTesting(running: Boolean) {
            isServiceRunning = running
        }

        /**
         * Computes the effective auto-accept click delay:
         * - Pro Mode (Active Trial / Daily / Weekly / Monthly Pass) or Point-unlocked AUTO_CLICK Boost:
         *   honors configured speed clamped strictly to [300ms, 800ms].
         * - Free Mode (no active Pro Pass/Trial and no AUTO_CLICK boost):
         *   strictly enforces a fast 1–2s human-safe delay in [1000ms, 2000ms] (default 1200ms when < 1000ms).
         */
        @androidx.annotation.VisibleForTesting
        fun computeEffectiveAcceptDelayMs(
            configuredDelayMs: Long,
            isProMode: Boolean,
            isAutoClickSpeedUnlocked: Boolean
        ): Long {
            return if (isProMode || isAutoClickSpeedUnlocked) {
                configuredDelayMs.coerceIn(PRO_MODE_MIN_ACCEPT_DELAY_MS, PRO_MODE_MAX_ACCEPT_DELAY_MS)
            } else {
                when {
                    configuredDelayMs in FREE_MODE_MIN_ACCEPT_DELAY_MS..FREE_MODE_MAX_ACCEPT_DELAY_MS -> configuredDelayMs
                    configuredDelayMs < FREE_MODE_MIN_ACCEPT_DELAY_MS -> FREE_MODE_DEFAULT_ACCEPT_DELAY_MS
                    else -> FREE_MODE_MAX_ACCEPT_DELAY_MS
                }
            }
        }

        /**
         * Selects which matching offer card to accept based on current access tier:
         * - Pro Mode or Point-unlocked Flash Auto-Accept (`FeatureIds.AUTO_CLICK`): highest-fare matching offer.
         * - Free Mode (no Pro Pass/Trial and Flash Auto-Accept locked): first visible order on screen (smallest `bounds.top`).
         */
        @androidx.annotation.VisibleForTesting
        internal fun selectCandidateOfferForMode(
            matchingOffers: List<Pair<ParsedRideOffer, RideEvaluation>>,
            isProMode: Boolean,
            isAutoClickSpeedUnlocked: Boolean
        ): Pair<ParsedRideOffer, RideEvaluation> {
            return if (isProMode || isAutoClickSpeedUnlocked) {
                matchingOffers.maxByOrNull { it.first.totalFare ?: 0.0 } ?: matchingOffers.first()
            } else {
                matchingOffers.minByOrNull {
                    if (it.first.bounds.isEmpty) Int.MAX_VALUE else it.first.bounds.top
                } ?: matchingOffers.first()
            }
        }

        /**
         * Computes a composite profitability score for multi-order ranking:
         * balances gross fare, earnings efficiency (₹/km), and pickup deadhead distance penalty.
         */
        @androidx.annotation.VisibleForTesting
        internal fun scoreOfferForPriority(
            offer: ParsedRideOffer,
            priorityMode: OrderPriorityMode
        ): Double {
            val fare = offer.totalFare ?: 0.0
            val pickup = offer.pickupDistanceKm ?: 1.5
            val drop = offer.dropDistanceKm ?: 0.0
            val totalKm = pickup + drop
            val ratePerKm = if (drop > 0.0 && totalKm > 0.0) fare / totalKm else 0.0
            return when (priorityMode) {
                OrderPriorityMode.HIGHEST_FARE -> (fare * 100.0) - pickup
                OrderPriorityMode.LOWEST_PICKUP -> ((100.0 - pickup) * 10_000.0) + fare
                OrderPriorityMode.SMART_PROFIT -> {
                    val quickPickupBonus = if (pickup <= 1.0) 12.0 else 0.0
                    fare + (ratePerKm * 3.0) + quickPickupBonus - (pickup * 14.0)
                }
            }
        }

        /**
         * Ranks all matching valid offers for the active tier & priority mode so `#1` is executed first
         * and remaining valid candidates stay ready as instant runner-up fallbacks.
         * Free Mode (without Pro Pass / Flash Auto-Accept boost) always prioritizes the top-most card first.
         */
        @androidx.annotation.VisibleForTesting
        internal fun rankMatchingOffersForMode(
            matchingOffers: List<Pair<ParsedRideOffer, RideEvaluation>>,
            isProMode: Boolean,
            isAutoClickSpeedUnlocked: Boolean,
            priorityMode: OrderPriorityMode = OrderPriorityMode.SMART_PROFIT
        ): List<Pair<ParsedRideOffer, RideEvaluation>> {
            if (matchingOffers.size <= 1) return matchingOffers
            return if (isProMode || isAutoClickSpeedUnlocked) {
                matchingOffers.sortedWith(
                    compareByDescending<Pair<ParsedRideOffer, RideEvaluation>> {
                        scoreOfferForPriority(it.first, priorityMode)
                    }.thenByDescending {
                        it.first.totalFare ?: 0.0
                    }.thenBy {
                        it.first.pickupDistanceKm ?: Double.MAX_VALUE
                    }
                )
            } else {
                matchingOffers.sortedWith(
                    compareBy<Pair<ParsedRideOffer, RideEvaluation>> {
                        if (it.first.bounds.isEmpty) Int.MAX_VALUE else it.first.bounds.top
                    }.thenBy {
                        if (it.first.bounds.isEmpty) Int.MAX_VALUE else it.first.bounds.left
                    }
                )
            }
        }

        /**
         * Evaluates an incoming ride offer using live server-authoritative entitlements:
         * - Free Mode (0 unlocked filters): bypasses ALL filter checks (including stale Pro/Trial thresholds)
         *   so incoming offers pass cleanly for fast 1–2s auto-accept.
         * - Free Mode (Point-unlocked filters): enforces ONLY actively unlocked & enabled filters
         *   (`expiry > now`), ignoring locked/expired filters.
         * - Pro Mode (Active Trial or Daily/Weekly/Monthly Pass): enforces ALL enabled filters.
         */
        @androidx.annotation.VisibleForTesting
        fun evaluateOfferWithEffectiveLicensing(
            context: Context,
            offer: ParsedRideOffer
        ): RideEvaluation {
            val isAutoAccept = AppSettings.isAutoAcceptEnabled(context)

            val isMinFareUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE)
            val isMaxFareUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)
            val isMinPerKmRateUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)
            val isPickupDistUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE)
            val isDropDistUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)
            val isBlacklistUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST)

            val isMinFareEnabled = isMinFareUnlocked && AppSettings.isMinFareEnabled(context)
            val isMaxFareEnabled = isMaxFareUnlocked && AppSettings.isMaxFareEnabled(context)
            val isMinPerKmRateEnabled = isMinPerKmRateUnlocked && AppSettings.isMinPerKmRateEnabled(context)
            val isMaxPickupDistEnabled = isPickupDistUnlocked && AppSettings.isMaxPickupDistanceEnabled(context)
            val isMaxDropDistEnabled = isDropDistUnlocked && AppSettings.isMaxDropDistanceEnabled(context)
            val isDestinationBlacklistEnabled = isBlacklistUnlocked && AppSettings.isDestinationBlacklistEnabled(context)
            val effectiveBlockedLocations = if (isBlacklistUnlocked && isDestinationBlacklistEnabled) {
                AppSettings.getBlockedLocations(context)
            } else {
                emptyList()
            }

            return TextAnalysisEngine.evaluateRideOffer(
                offer = offer,
                minFare = AppSettings.getMinFare(context),
                maxFare = AppSettings.getMaxFare(context),
                maxPickupDistance = AppSettings.getMaxPickupDistance(context),
                isAutoAcceptEnabled = isAutoAccept,
                isMinFareEnabled = isMinFareEnabled,
                isMaxFareEnabled = isMaxFareEnabled,
                isMaxPickupDistanceEnabled = isMaxPickupDistEnabled,
                isMaxDropDistanceEnabled = isMaxDropDistEnabled,
                maxDropDistance = AppSettings.getMaxDropDistance(context),
                minPerKmRate = AppSettings.getMinPerKmRate(context),
                isMinPerKmRateEnabled = isMinPerKmRateEnabled,
                blockedLocations = effectiveBlockedLocations,
                isDestinationBlacklistEnabled = isDestinationBlacklistEnabled
            )
        }

        private val DIAGNOSTIC_LOCATION_VIEW_ID_REGEX = Regex(
            """(?i)(?:address|location|pickup_loc|drop_loc|dest|source|street|landmark|locality|route|place|waypoint)"""
        )

        private val DIAGNOSTIC_CONTACT_VIEW_ID_REGEX = Regex(
            """(?i)(?:customer|passenger|rider_name|user_name|phone|mobile|contact|email|otp|pin|chat|message|note)"""
        )

        private val DIAGNOSTIC_PHONE_OR_PIN_REGEX = Regex(
            """(?:\+?\d[\d\s\-]{8,}\d|\b\d{6}\b)"""
        )

        private val DIAGNOSTIC_EMAIL_REGEX = Regex(
            """[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}"""
        )

        private val DIAGNOSTIC_ADDRESS_HINT_REGEX = Regex(
            """(?i)\b(?:road|rd|street|st|nagar|layout|sector|block|colony|society|lane|cross|main|phase|floor|flat|near|opp|opposite|gate|chowk|circle|hospital|station|airport|mall|market|park|apartment|apartments|residency|enclave|vihar|puram|marg|bazaar|bazar|complex|tower|plaza|heights|avenue|extn|extension|stage|ward|taluka|district)\b"""
        )

        private val DIAGNOSTIC_SAFE_CHROME_REGEX = Regex(
            """(?i)^(?:auto|bike|cab|parcel|boost|boosted|cash|online|offline|upi|wallet|cod|pickup|drop|\d+\s*orders?|new\s*order|incoming\s*order|order\s*details)$"""
        )

        private val DIAGNOSTIC_BUTTON_VIEW_ID_REGEX = Regex(
            """(?i)(?:btn|button|accept|reject|decline|skip|pass|cancel|close|more|expand|tab|action|confirm)"""
        )

        /**
         * Privacy-safe sanitizer for "Report UI Issue" diagnostic snapshots.
         * Preserves action button labels and structural tokens while strictly redacting all
         * passenger addresses, street names, landmarks, customer names, phone numbers, and free text.
         */
        fun sanitizeNodeTextForDiagnostic(
            text: String,
            desc: String,
            viewId: String,
            className: String,
            isClickable: Boolean
        ): String {
            val raw = text.trim().ifEmpty { desc.trim() }
            if (raw.isEmpty()) return ""

            // 1. Always redact nodes whose View ID indicates contact/PII or location/address data
            if (DIAGNOSTIC_CONTACT_VIEW_ID_REGEX.containsMatchIn(viewId)) {
                return "[REDACTED_CONTACT]"
            }
            if (DIAGNOSTIC_LOCATION_VIEW_ID_REGEX.containsMatchIn(viewId)) {
                return "[REDACTED_LOCATION]"
            }

            // 2. Always redact emails, phone numbers, and 6-digit postal pincodes
            if (DIAGNOSTIC_EMAIL_REGEX.containsMatchIn(raw) || DIAGNOSTIC_PHONE_OR_PIN_REGEX.containsMatchIn(raw)) {
                return "[REDACTED_CONTACT]"
            }

            // 3. Mask tip badges, fares, and distances into privacy-safe structural tokens
            if (TextAnalysisEngine.isTipBadgeNoise(raw)) {
                return "[TIP_BADGE]"
            }
            if (RideOfferParser.isFareNode(raw, viewId)) {
                return if (raw.contains("+")) "[FARE_WITH_TIP]" else "[FARE]"
            }
            if (RideOfferParser.extractDistanceValue(raw) != null) {
                return when {
                    RideOfferParser.isPickupNode(raw, viewId) -> "[PICKUP_DISTANCE]"
                    RideOfferParser.isDropNode(raw, viewId) -> "[DROP_DISTANCE]"
                    else -> "[DISTANCE]"
                }
            }

            // 4. Reject anything containing street/address cues or multi-part address commas
            val hasAddressCue = raw.contains(',') || DIAGNOSTIC_ADDRESS_HINT_REGEX.containsMatchIn(raw)
            if (hasAddressCue) {
                return "[REDACTED_LOCATION]"
            }

            // 5. Preserve known action button labels (Accept / Reject / See More Orders) verbatim
            val isActionLabel = RideOfferParser.isRapidoAcceptId(viewId) ||
                RideOfferParser.isRapidoRejectId(viewId) ||
                RideOfferParser.isAcceptAction(raw) ||
                RideOfferParser.isRejectAction(raw) ||
                RideOfferParser.isSeeMoreOrdersText(raw)
            if (isActionLabel && raw.length <= 40) {
                return raw
            }

            // 6. Preserve generic UI chrome labels (AUTO / BIKE / 3 Orders / Online)
            if (DIAGNOSTIC_SAFE_CHROME_REGEX.matches(raw)) {
                return raw
            }

            // 7. Preserve short clickable button labels explicitly backed by a Button class or button viewId
            val isButtonWidget = className.contains("Button", ignoreCase = true) ||
                DIAGNOSTIC_BUTTON_VIEW_ID_REGEX.containsMatchIn(viewId)
            val wordCount = raw.split(Regex("""\s+""")).count { it.isNotEmpty() }
            if (isClickable && isButtonWidget && raw.length <= 24 && wordCount <= 3 && !raw.any { it.isDigit() }) {
                return raw
            }

            // 8. Default fail-closed redaction for all remaining free-text, names, and locations
            return "[REDACTED_TEXT]"
        }

        /**
         * Captures a bounded, strictly privacy-sanitized JSON snapshot of the Rapido UI hierarchy
         * in memory for 1-tap troubleshooting via "Report UI Issue".
         */
        fun captureSanitizedUiSnapshot(
            rootWindows: List<AccessibilityNodeInfo>,
            packageName: String,
            screenWidthPx: Int,
            screenHeightPx: Int,
            capturedAtMs: Long = System.currentTimeMillis(),
            maxNodes: Int = MAX_HOT_DIAGNOSTIC_NODES,
            timeoutMs: Long = MAX_DIAGNOSTIC_SNAPSHOT_TIMEOUT_MS
        ): String {
            val nodesJson = JSONArray()
            val startTime = SystemClock.elapsedRealtime()
            var capturedCount = 0

            for ((windowIndex, root) in rootWindows.withIndex()) {
                if (capturedCount >= maxNodes) break
                val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
                queue.add(root to 0)

                try {
                    while (queue.isNotEmpty() && capturedCount < maxNodes) {
                        if (SystemClock.elapsedRealtime() - startTime > timeoutMs) {
                            break
                        }
                        val (node, depth) = queue.removeFirst()
                        try {
                            val bounds = Rect()
                            node.getBoundsInScreen(bounds)
                            val viewId = node.viewIdResourceName ?: ""
                            val className = node.className?.toString() ?: ""
                            val text = node.text?.toString() ?: ""
                            val desc = node.contentDescription?.toString() ?: ""
                            val sanitizedLabel = sanitizeNodeTextForDiagnostic(
                                text = text,
                                desc = desc,
                                viewId = viewId,
                                className = className,
                                isClickable = node.isClickable
                            )

                            val hasUsefulStructure = viewId.isNotEmpty() ||
                                sanitizedLabel.isNotEmpty() ||
                                node.isClickable ||
                                depth <= 1
                            if (hasUsefulStructure) {
                                val entry = JSONObject().apply {
                                    put("w", windowIndex)
                                    put("d", depth)
                                    put("bounds", "${bounds.left},${bounds.top},${bounds.right},${bounds.bottom}")
                                    if (viewId.isNotEmpty()) put("viewId", viewId)
                                    if (className.isNotEmpty()) {
                                        put("class", className.substringAfterLast('.'))
                                    }
                                    put("clickable", node.isClickable)
                                    put("enabled", node.isEnabled)
                                    if (sanitizedLabel.isNotEmpty()) put("label", sanitizedLabel)
                                }
                                nodesJson.put(entry)
                                capturedCount++
                            }

                            if (depth < MAX_TRAVERSAL_DEPTH && capturedCount < maxNodes) {
                                val childCount = node.childCount
                                for (i in 0 until childCount) {
                                    if (SystemClock.elapsedRealtime() - startTime > timeoutMs) {
                                        break
                                    }
                                    val child = node.getChild(i)
                                    if (child != null) {
                                        queue.add(child to (depth + 1))
                                    }
                                }
                            }
                        } finally {
                            if (depth > 0) {
                                try {
                                    @Suppress("DEPRECATION")
                                    node.recycle()
                                } catch (_: Exception) {
                                }
                            }
                        }
                    }
                } finally {
                    while (queue.isNotEmpty()) {
                        val (queuedNode, queuedDepth) = queue.removeFirst()
                        if (queuedDepth > 0) {
                            try {
                                @Suppress("DEPRECATION")
                                queuedNode.recycle()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            }

            val activeConfig = AppConfigRepository.currentAppConfig.value
            val rootJson = JSONObject().apply {
                put("schema", "rapido_ui_diagnostic_v1")
                put("capturedAtMs", capturedAtMs)
                put("appVersionCode", BuildConfig.APP_VERSION_CODE)
                put("androidSdk", Build.VERSION.SDK_INT)
                put("packageName", packageName)
                put("screenWidthPx", screenWidthPx)
                put("screenHeightPx", screenHeightPx)
                put("windowCount", rootWindows.size)
                put(
                    "activeConfig",
                    JSONObject().apply {
                        put("targetPackage", AppConfigRepository.effectiveRapidoTargetPackage())
                        put("leftSidebarWidthRatio", AppConfigRepository.effectiveRapidoLeftSidebarWidthRatio().toDouble())
                        put("acceptViewIds", JSONArray(AppConfigRepository.effectiveRapidoAcceptViewIds()))
                        put("acceptKeywordsCount", AppConfigRepository.effectiveRapidoAcceptKeywords().size)
                        put("rejectKeywordsCount", AppConfigRepository.effectiveRapidoRejectKeywords().size)
                        put("seeMoreKeywords", JSONArray(AppConfigRepository.effectiveRapidoSeeMoreOrdersKeywords()))
                        put("autoExpandMoreOrders", AppConfigRepository.isRapidoAutoExpandMoreOrdersEnabled())
                    }
                )
                put("nodeCount", nodesJson.length())
                put("nodes", nodesJson)
            }

            val formatted = rootJson.toString(2).replace("\\/", "/")
            lastSanitizedUiSnapshotJson = formatted
            lastSnapshotCapturedAtMs = capturedAtMs
            return formatted
        }

        /**
         * Returns the latest sanitized Rapido UI diagnostic snapshot if available, or a privacy-safe
         * fallback summary with device/permission/parser config state when no Rapido screen was captured yet.
         */
        fun buildDiagnosticClipboardPayload(context: Context): Pair<String, Boolean> {
            val existing = lastSanitizedUiSnapshotJson
            if (!existing.isNullOrBlank()) {
                return existing to true
            }
            val activeConfig = AppConfigRepository.currentAppConfig.value
            val fallback = JSONObject().apply {
                put("schema", "rapido_ui_diagnostic_v1")
                put("status", "NO_RAPIDO_SCREEN_CAPTURED_YET")
                put("generatedAtMs", System.currentTimeMillis())
                put("appVersionCode", BuildConfig.APP_VERSION_CODE)
                put("androidSdk", Build.VERSION.SDK_INT)
                put("deviceManufacturer", Build.MANUFACTURER ?: "unknown")
                put("deviceModel", Build.MODEL ?: "unknown")
                put("accessibilityServiceRunning", isServiceRunning)
                put("accessibilityEnabledInSettings", PermissionUtils.isAccessibilityServiceEnabled(context))
                put("overlayPermissionGranted", PermissionUtils.canDrawOverlays(context))
                put("batteryOptimizationIgnored", PermissionUtils.isIgnoringBatteryOptimizations(context))
                put(
                    "activeConfig",
                    JSONObject().apply {
                        put("targetPackage", AppConfigRepository.effectiveRapidoTargetPackage())
                        put("leftSidebarWidthRatio", AppConfigRepository.effectiveRapidoLeftSidebarWidthRatio().toDouble())
                        put("acceptViewIds", JSONArray(AppConfigRepository.effectiveRapidoAcceptViewIds()))
                        put("acceptKeywordsCount", AppConfigRepository.effectiveRapidoAcceptKeywords().size)
                        put("rejectKeywordsCount", AppConfigRepository.effectiveRapidoRejectKeywords().size)
                        put("seeMoreKeywords", JSONArray(AppConfigRepository.effectiveRapidoSeeMoreOrdersKeywords()))
                        put("autoExpandMoreOrders", AppConfigRepository.isRapidoAutoExpandMoreOrdersEnabled())
                    }
                )
            }.toString(2).replace("\\/", "/")
            return fallback to false
        }

        /**
         * Invokes the system accessibility configuration to activate the Rapido Accessibility Service.
         */
        fun invoke(context: Context) {
            Log.d(TAG, "Invoking RapidoAccessibilityService...")
            PermissionUtils.openAccessibilitySettings(context)
        }

        // Compiled regular expressions for resilient multi-language offer action detection.
        // Specifically tailored to match button actions without matching conversational sentences or chat messages.
        val ACCEPT_REGEX = Regex(
            pattern = """(?i)(?:^\s*(?:accept(?:\s+(?:order|ride|request))?(?:\s+(?:for\s+)?[₹\u20B9\u20A8]\s*\d+)?|auto[\s_-]*accept|confirm(?:\s+(?:order|ride))?|select|take\s*(?:the\s*)?(?:ride|order)|(?:swipe|slide)\s*to\s*(?:accept|confirm)|go|(?:(?:राइड|ऑर्डर)\s*)?स्वीकार(?:\s*करें|ें)?|कन्फर्म(?:\s*करें)?|चुनें|चुने|राइड\s*लें|ऑर्डर\s*लें|sweekar(?:ein)?|swikar(?:ein)?|accept\s*karein|confirm\s*karein)(?:\s*[\(\[]?\d+s?[\)\]]?)?\s*$|\b(?:(?:swipe|slide)\s*to\s*accept|auto[\s_-]*accept|accept\s*(?:order|ride|request)|take\s*ride|confirm\s*(?:order|ride)|accept\s*karein|confirm\s*karein)\b|(?:(?:राइड|ऑर्डर)\s*)?स्वीकार(?:\s*करें)?|कन्फर्म(?:\s*करें)?)"""
        )

        val REJECT_REGEX = Regex(
            pattern = """\b(?:reject|decline|skip|cancel|pass)\b|अस्वीकार|अस्वीकारें|छोड़ें|छोड़े|रद्द|रद्द\s*करें|मना\s*करें|नकारें|asveekar|asweekar|aswikar|chhodein|chodein|radd|cancel\s*karein|reject\s*karein|decline\s*karein|mana\s*karein""",
            options = setOf(RegexOption.IGNORE_CASE)
        )

        val RAPIDO_ACCEPT_ID_REGEX = Regex(
            pattern = """(?i)(?=.*(?:accept|confirm|auto[_-]?accept|take[_-]?ride))(?!.*(?:reject|cancel|decline|unconfirm)).*"""
        )

        val RAPIDO_REJECT_ID_REGEX = Regex(
            pattern = """(?i)(?=.*(?:reject|decline|cancel|skip|pass))(?!.*(?:accept|confirm)).*"""
        )

        // Low-cost signal detection regex for fast event pre-filtering.
        // Strictly handles Indian Rupee symbol variants ('₹', '\u20B9', '\u20A8', 'Rs', 'INR') amidst mixed Hinglish text
        // without triggering on standard system notifications, status updates, or chat messages.
        private val OFFER_SIGNAL_REGEX = Regex(
            pattern = """(?i)(?:(?:[₹\u20B9\u20A8]|(?:\b(?:Rs\.?|INR)\b))\s*\d{2,4}(?:\.\d{1,2})?|\b\d{2,4}(?:\.\d{1,2})?\s*(?:[₹\u20B9\u20A8]|(?:\b(?:Rs\.?|INR)\b))|\b\d+(?:\.\d+)?\s*(?:km|kms|kilometers?)\b|\b(?:ride\s*request|order\s*request|incoming\s*order|new\s*order|new\s*ride|incoming\s*ride|pickup\s*distance|drop\s*distance|swipe\s*to\s*accept|auto[\s_-]*accept|accept\s*(?:order|ride|request)|take\s*ride|rider\s*fare|trip\s*fare|total\s*fare|pickup\s*location|drop\s*location)\b|\b(?:राइड\s*(?:रिक्वेस्ट|ऑर्डर|स्वीकार)|ऑर्डर\s*स्वीकार|स्वीकार\s*करें|कन्फर्म\s*करें|sweekar\s*karein|accept\s*karein)\b)"""
        )

        // Conversational chat and standard notification noise patterns to reject false-positives
        val CHAT_OR_NOTIFICATION_REGEX = Regex(
            pattern = """(?i)\b(?:type\s*(?:a\s*)?message|new\s*message|chat|reply|whatsapp|notification|can\s*you|please|karo|kardo|karoge|mat\s*karo|nahi|bhaiya|bhai|sir|customer|rated|rating|completed|delivered|cancelled|history|battery|signal)\b|[?!]"""
        )

        // Class names that indicate high-frequency telemetry / map rendering events that should be dropped immediately
        private val IGNORED_EVENT_CLASS_REGEX = Regex(
            pattern = """(?i)(?:map|surfaceview|textureview|glsurface|chronometer|progressbar|compass|sensor)"""
        )

        // Indicators on screen that offer was missed, expired, or already taken by another captain
        val REJECTION_INDICATORS_REGEX = Regex(
            pattern = """(?i)(?:another\s+captain|already\s+booked|expired|missed|ride\s+taken|taken\s+by|too\s+late|could\s+not\s+be\s+assigned|assigned\s+to\s+another|ride\s+cancelled|booking\s+failed|offer\s+expired)"""
        )

        // Indicators on screen that ride acceptance succeeded and active trip/navigation has started.
        // Unambiguous trip patterns only; strictly excludes generic offer card addresses ("Pickup", "Drop", "Emergency").
        val ACTIVE_TRIP_INDICATORS_REGEX = Regex(
            pattern = """(?i)(?:\benter\s+otp\b|\botp\s*:\s*\d+|\bstart\s+(?:ride|trip)\b|\bcall\s+(?:customer|rider)\b|\bcontact\s+rider\b|\bnavigate\s+to\b|\barrived?\s+at\s+(?:passenger\s+location|pickup|location|customer)\b|\bdrop[- ]?off\s+at\b|\bpick[\s-]?up\s+(?:customer|rider|passenger)\b)"""
        )
    }

    enum class AcceptanceState {
        CONFIRMED_ACCEPTED,
        REJECTED_OR_TAKEN,
        STALLED_OR_TIMED_OUT
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile
    private var isPendingExecution: Boolean = false

    @Volatile
    internal var pendingExecutionStartedAtMs: Long = 0L

    @Volatile
    private var isPollingRetryActive: Boolean = false

    @Volatile
    private var lastProcessTime: Long = 0L

    @Volatile
    private var lastClickAttemptStrategy: ClickAttemptStrategy = ClickAttemptStrategy.ACTION_CLICK

    internal fun markPendingExecution(active: Boolean, nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        isPendingExecution = active
        pendingExecutionStartedAtMs = if (active) nowElapsedMs else 0L
    }

    @androidx.annotation.VisibleForTesting
    internal fun isPendingExecutionForTesting(): Boolean = isPendingExecution

    @androidx.annotation.VisibleForTesting
    internal fun hasPendingRejectForTesting(): Boolean = pendingRejectRunnable != null

    @Volatile
    private var lastCoordinateTapTime: Long = -MIN_COORDINATE_TAP_INTERVAL_MS

    @Volatile
    private var lastMoreOrdersExpandTime: Long = 0L

    @Volatile
    private var lastUiSnapshotCaptureElapsedMs: Long = 0L

    private val isSnapshotCaptureInFlight = AtomicBoolean(false)

    private val isEventScanInFlight = AtomicBoolean(false)

    @Volatile
    private var lastParseDiagnosticLogElapsedMs: Long = 0L

    @Volatile
    private var lastAppliedTargetPackage: String = TARGET_PACKAGE

    @Volatile
    private var pendingRetainedAcceptNode: AccessibilityNodeInfo? = null
    private var pendingAcceptRunnable: Runnable? = null
    private var pendingRejectRunnable: Runnable? = null

    private var evalWakeLock: PowerManager.WakeLock? = null

    fun getEffectiveTargetPackage(): String = AppConfigRepository.effectiveRapidoTargetPackage()

    @androidx.annotation.VisibleForTesting
    internal fun applyServiceTargetPackage(targetPkg: String) {
        try {
            val info = serviceInfo ?: AccessibilityServiceInfo()
            // Keep packageNames null at OS level so system TYPE_WINDOWS_CHANGED events (null/"android"/"com.android.systemui")
            // for floating TYPE_APPLICATION_OVERLAY popups over other apps reach onAccessibilityEvent().
            // Non-window-change events and getAllRootWindows() still filter strictly to targetPkg.
            info.packageNames = null
            info.eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                    AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                    AccessibilityEvent.TYPE_VIEW_CLICKED or
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED
            info.feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            info.notificationTimeout = ACCESSIBILITY_NOTIFICATION_TIMEOUT_MS
            info.flags = AccessibilityServiceInfo.DEFAULT or
                    AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or
                    AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                    AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            serviceInfo = info
            lastAppliedTargetPackage = targetPkg
        } catch (e: Exception) {
            Log.w(TAG, "Unable to update AccessibilityServiceInfo for target $targetPkg: ${e.message}")
        }
    }

    private fun getScreenDimensionsPx(): Pair<Float, Float> {
        return try {
            val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
                val bounds = wm.currentWindowMetrics.bounds
                bounds.width().toFloat().coerceAtLeast(1f) to bounds.height().toFloat().coerceAtLeast(1f)
            } else {
                val dm = resources.displayMetrics
                dm.widthPixels.toFloat().coerceAtLeast(1f) to dm.heightPixels.toFloat().coerceAtLeast(1f)
            }
        } catch (_: Exception) {
            val dm = try {
                resources.displayMetrics
            } catch (_: Exception) {
                Resources.getSystem().displayMetrics
            }
            dm.widthPixels.toFloat().coerceAtLeast(1f) to dm.heightPixels.toFloat().coerceAtLeast(1f)
        }
    }

    private fun clearPendingCallbacksAndNodes() {
        pendingAcceptRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingAcceptRunnable = null
        pendingRejectRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRejectRunnable = null
        val retained = pendingRetainedAcceptNode
        pendingRetainedAcceptNode = null
        recycleNode(retained)
    }

    private fun acquireBriefWakeLock(timeoutMs: Long = 4000L) {
        try {
            if (evalWakeLock == null) {
                val powerManager = getSystemService(Context.POWER_SERVICE) as? PowerManager
                evalWakeLock = powerManager?.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "OrderMaster:AccessibilityEvalWakeLock"
                )?.apply {
                    setReferenceCounted(false)
                }
            }
            evalWakeLock?.let { wl ->
                if (!wl.isHeld) {
                    wl.acquire(timeoutMs)
                    Log.d(TAG, "Acquired partial WakeLock for ${timeoutMs}ms")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to acquire WakeLock: ${e.message}")
        }
    }

    private fun releaseWakeLock() {
        try {
            evalWakeLock?.let { wl ->
                if (wl.isHeld) {
                    wl.release()
                    Log.d(TAG, "Released partial WakeLock")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error releasing WakeLock: ${e.message}")
        }
    }

    // Self-healing parse miss & overlay sync state
    @Volatile
    private var consecutiveParseMisses: Int = 0
    @Volatile
    private var lastCloudRefreshTriggerElapsedMs: Long = 0L
    @Volatile
    private var lastOverlaySyncCheckElapsedMs: Long = 0L

    @androidx.annotation.VisibleForTesting
    internal fun onOfferParseOutcome(
        hasActiveOfferWindow: Boolean,
        parsedCount: Int,
        nowElapsedMs: Long = SystemClock.elapsedRealtime()
    ): Boolean {
        if (parsedCount > 0) {
            consecutiveParseMisses = 0
            return false
        }
        if (!hasActiveOfferWindow) {
            return false
        }
        consecutiveParseMisses++
        if (consecutiveParseMisses >= PARSE_MISS_REFRESH_THRESHOLD) {
            consecutiveParseMisses = 0
            val cooldownElapsed = lastCloudRefreshTriggerElapsedMs == 0L ||
                (nowElapsedMs - lastCloudRefreshTriggerElapsedMs) >= PARSE_MISS_REFRESH_COOLDOWN_MS ||
                nowElapsedMs < lastCloudRefreshTriggerElapsedMs
            if (cooldownElapsed) {
                lastCloudRefreshTriggerElapsedMs = nowElapsedMs
                Log.w(TAG, "3 consecutive offer parse misses on active Rapido window; triggering cooldown-guarded cloud config refresh.")
                serviceScope.launch(Dispatchers.IO) {
                    runCatching { AppConfigRepository.forceRefreshFromCloud(nowElapsedMs = nowElapsedMs) }
                }
                return true
            }
        }
        return false
    }

    @androidx.annotation.VisibleForTesting
    internal fun getConsecutiveParseMissesForTesting(): Int = consecutiveParseMisses

    @androidx.annotation.VisibleForTesting
    internal fun resetParseMissStateForTesting() {
        consecutiveParseMisses = 0
        lastCloudRefreshTriggerElapsedMs = 0L
    }

    @androidx.annotation.VisibleForTesting
    internal fun getLastProcessTimeForTesting(): Long = lastProcessTime

    @androidx.annotation.VisibleForTesting
    internal fun setLastProcessTimeForTesting(time: Long) {
        lastProcessTime = time
    }

    // Cache of recently processed offer hashes to prevent re-evaluating the same order repeatedly
    private val processedOfferIds = LinkedHashSet<String>()
    private val maxProcessedHistory = 50

    private val accessCheckRunnable = object : Runnable {
        override fun run() {
            val isPro = LicenseManager.isAccessGranted()
            val canAuto = LicenseManager.hasAnyAutoAcceptCapability()
            Log.d(TAG, "Periodic 30s check: Mode = ${if (isPro) "PRO MODE" else if (canAuto) "FREE MODE (Custom Filters)" else "FREE MODE (Locked)"}")
            ensureFloatingOverlaySynced()
            mainHandler.postDelayed(this, 30_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        TTSManager.init(this)

        // Continuous 30-second background verification of licensing & pass status
        mainHandler.postDelayed(accessCheckRunnable, 30_000L)

        // Reactive listener for licensing & pass status changes
        serviceScope.launch {
            LicenseManager.accessStatus.collectLatest { status ->
                val isPro = when (status) {
                    is AccessStatus.PassActive -> status.passTier.isProPass && status.remainingTimeMs > 0
                    is AccessStatus.TrialActive -> status.remainingTimeMs > 0
                    else -> false
                }
                Log.i(TAG, "LicenseManager access status changed: $status -> Operating in ${if (isPro) "PRO MODE" else "FREE MODE"}")
            }
        }

        // Reactive listener for remote Rapido target package updates from admin_settings/app_config
        serviceScope.launch {
            AppConfigRepository.currentAppConfig.collectLatest {
                val targetPkg = getEffectiveTargetPackage()
                if (isServiceRunning && targetPkg != lastAppliedTargetPackage) {
                    applyServiceTargetPackage(targetPkg)
                    Log.i(TAG, "Updated monitored Rapido package dynamically to $targetPkg")
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isServiceRunning = true
        instance = this

        // Clear any prior OEM-kill recovery alert now that the service is active again
        cancelServiceStoppedNotification()

        // Ensure core engines are initialized in RAM if Android cold-bound this service in the background
        runCatching {
            val appCtx = applicationContext ?: this
            AppSettings.init(appCtx)
            LicenseManager.init(appCtx)
            GlobalAdminManager.init(appCtx)
            AppConfigRepository.init(appCtx)
            SmartOptimizationEngine.init(appCtx)
        }

        // Configure AccessibilityServiceInfo with unrestricted packageNames so TYPE_WINDOWS_CHANGED
        // reaches onAccessibilityEvent(); shouldAllowEventPackage() & getAllRootWindows() filter strictly to targetPkg.
        val targetPkg = getEffectiveTargetPackage()
        applyServiceTargetPackage(targetPkg)

        // Ensure FloatingOverlayService is also restored if OEM killed it while Master + Overlay are ON
        ensureFloatingOverlaySynced()

        TTSManager.init(this)
        Log.d(TAG, "Accessibility Service connected and operational for package: $targetPkg.")
        AppSettings.addLog(
            title = "Service Connected",
            message = "Rapido Captain Auto-Accept Accessibility Service active for $targetPkg.",
            severity = LogSeverity.INFO
        )
        broadcastLog("Accessibility Service started and monitoring $targetPkg.")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.w(TAG, "onTaskRemoved: App swiped from Recents — preserving AccessibilityService monitoring.")
        if (isServiceRunning) {
            applyServiceTargetPackage(getEffectiveTargetPackage())
            ensureFloatingOverlaySynced()
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        val wasMasterEnabled = runCatching { AppSettings.isAutoAcceptEnabled(this) }.getOrDefault(false)
        Log.w(TAG, "Accessibility Service unbound (wasMasterEnabled=$wasMasterEnabled).")
        isServiceRunning = false
        if (instance === this) {
            instance = null
        }
        markPendingExecution(false)
        FloatingOverlayService.setTemporarilyUntouchable(false)
        clearPendingCallbacksAndNodes()
        releaseWakeLock()

        if (shouldShowOemRecoveryNotification(wasMasterEnabled)) {
            AppSettings.addLog(
                title = "Service Band Ho Gayi (OEM/System)",
                message = "Phone ne Accessibility Service ko rok diya. Rapido auto-accept dubara chalu karne ke liye Accessibility ON karein.",
                severity = LogSeverity.WARNING
            )
            showServiceStoppedRecoveryNotification()
        }
        return super.onUnbind(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION")
        val lowThreshold = ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
        if (level >= lowThreshold) {
            shedMemoryCaches("onTrimMemory($level)")
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        shedMemoryCaches("onLowMemory")
    }

    @androidx.annotation.VisibleForTesting
    internal fun shouldShowOemRecoveryNotification(isMasterAutoAcceptEnabled: Boolean): Boolean {
        return isMasterAutoAcceptEnabled
    }

    @androidx.annotation.VisibleForTesting
    internal fun shedMemoryCaches(reason: String) {
        synchronized(processedOfferIds) {
            if (processedOfferIds.size > 10) {
                val recent = processedOfferIds.toList().takeLast(10)
                processedOfferIds.clear()
                processedOfferIds.addAll(recent)
            }
        }
        lastSanitizedUiSnapshotJson = null
        lastSnapshotCapturedAtMs = 0L
        Log.i(TAG, "Shed non-essential accessibility caches due to $reason")
    }

    private fun ensureFloatingOverlaySynced() {
        runCatching {
            val masterOn = AppSettings.isAutoAcceptEnabled(this)
            val overlayOn = AppSettings.isFloatingOverlayEnabled(this)
            val canDraw = PermissionUtils.canDrawOverlays(this)
            val isOverlayUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY)
            if (masterOn && overlayOn && canDraw && isOverlayUnlocked) {
                if (!FloatingOverlayService.isServiceRunning) {
                    FloatingOverlayService.start(this)
                } else if (!isPendingExecution) {
                    FloatingOverlayService.requestSelfHealCheck()
                }
            }
        }.onFailure {
            Log.w(TAG, "ensureFloatingOverlaySynced notice: ${it.message}")
        }
    }

    private fun ensureServiceAlertChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(SERVICE_ALERT_CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        SERVICE_ALERT_CHANNEL_ID,
                        "Service Protection Alerts",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Alerts you immediately if your phone's battery killer stops Order Master."
                        enableVibration(true)
                    }
                    nm.createNotificationChannel(channel)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to create service alert channel: ${e.message}")
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun showServiceStoppedRecoveryNotification() {
        try {
            if (!PermissionUtils.areNotificationsEnabled(this)) {
                return
            }
            ensureServiceAlertChannel()
            val settingsIntent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val tapIntent = if (settingsIntent.resolveActivity(packageManager) != null) {
                settingsIntent
            } else {
                packageManager.getLaunchIntentForPackage(packageName)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                } ?: Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                SERVICE_KILLED_NOTIFICATION_ID,
                tapIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val notification = NotificationCompat.Builder(this, SERVICE_ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_bolt)
                .setContentTitle("Order Master Service Band Ho Gayi!")
                .setContentText("Phone ne background service rok di. Auto-accept chalu karne ke liye tap karein.")
                .setStyle(
                    NotificationCompat.BigTextStyle().bigText(
                        "Phone ki battery setting ne Order Master Accessibility Service rok di hai. Rapido auto-accept dubara chalu karne ke liye yahan tap karke Order Master ON karein."
                    )
                )
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            NotificationManagerCompat.from(this).notify(SERVICE_KILLED_NOTIFICATION_ID, notification)
        } catch (se: SecurityException) {
            Log.w(TAG, "POST_NOTIFICATIONS permission not granted for recovery alert: ${se.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post OEM service recovery notification: ${e.message}")
        }
    }

    private fun cancelServiceStoppedNotification() {
        try {
            NotificationManagerCompat.from(this).cancel(SERVICE_KILLED_NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        if (instance === this) {
            instance = null
        }
        markPendingExecution(false)
        FloatingOverlayService.setTemporarilyUntouchable(false)
        clearPendingCallbacksAndNodes()
        serviceScope.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        TTSManager.shutdown()
        releaseWakeLock()
        Log.d(TAG, "Accessibility Service stopped.")
        AppSettings.addLog(
            title = "Service Stopped",
            message = "Accessibility Service has been stopped or unbound.",
            severity = LogSeverity.INFO
        )
    }

    override fun onInterrupt() {
        Log.w(TAG, "Accessibility Service interrupted.")
        markPendingExecution(false)
        FloatingOverlayService.setTemporarilyUntouchable(false)
        clearPendingCallbacksAndNodes()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        // 0. Strict Global Kill Switch & Ban Check: Block all background MacroDroid / Accessibility actions immediately
        if (!GlobalAdminManager.canExecuteActions(this)) {
            return
        }

        // 1. Monitor specified event types: TYPE_WINDOW_STATE_CHANGED, TYPE_WINDOW_CONTENT_CHANGED, TYPE_VIEW_CLICKED, TYPE_WINDOWS_CHANGED
        val eventType = event.eventType
        if (eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            eventType != AccessibilityEvent.TYPE_VIEW_CLICKED &&
            eventType != AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return
        }

        // 2. Strict Target Package Filtering (Prevent Self-Scanning & Infinite Loops)
        // Uses remote-configurable rapidoTargetPackage (default: "com.rapido.rider").
        // Never drop TYPE_WINDOWS_CHANGED when event.packageName is null, "android", or "com.android.systemui"
        // so floating TYPE_APPLICATION_OVERLAY popups over other apps reach getAllRootWindows().
        val targetPkg = getEffectiveTargetPackage()
        val eventPkg = event.packageName?.toString() ?: ""
        if (!shouldAllowEventPackage(eventType, eventPkg, targetPkg)) {
            return
        }

        // 3. Master switch check: skip if auto-accept is turned off
        if (!AppSettings.isAutoAcceptEnabled(this)) {
            return
        }

        val detectionStartElapsedMs = SystemClock.elapsedRealtime()

        // Throttled self-healing overlay check on active accessibility events
        if (detectionStartElapsedMs - lastOverlaySyncCheckElapsedMs >= OVERLAY_SYNC_THROTTLE_MS ||
            detectionStartElapsedMs < lastOverlaySyncCheckElapsedMs
        ) {
            lastOverlaySyncCheckElapsedMs = detectionStartElapsedMs
            ensureFloatingOverlaySynced()
        }

        // 3b. Operating Mode Detection (Freemium Model)
        val isProMode = PassManager.isAccessGranted(this)

        // 4. Lightweight Main-Thread Metadata Pre-Filter (ZERO tree traversal or IPC on Main Thread!)
        val className = event.className?.toString() ?: ""
        val eventContent = buildString {
            if (event.text.isNotEmpty()) {
                append(event.text.joinToString(separator = " "))
            }
            event.contentDescription?.let {
                if (isNotEmpty()) append(" ")
                append(it)
            }
        }
        val quickMetaVerdict = classifyQuickOfferEventMetadata(eventType, className, eventContent)
        if (quickMetaVerdict == false) {
            return
        }

        // 5. Self-Healing Execution Watchdog & Fast Debounce Check (Main Thread, zero IPC)
        val currentTime = SystemClock.elapsedRealtime()
        if (isPendingExecution &&
            pendingAcceptRunnable == null &&
            pendingExecutionStartedAtMs > 0L &&
            (currentTime - pendingExecutionStartedAtMs) > STUCK_PENDING_EXECUTION_HEAL_MS
        ) {
            Log.w(TAG, "Self-healing stuck isPendingExecution after ${currentTime - pendingExecutionStartedAtMs}ms")
            markPendingExecution(false)
            isPollingRetryActive = false
            FloatingOverlayService.setTemporarilyUntouchable(false)
            releaseWakeLock()
        }
        val isWindowsChanged = eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        val isImmediateTargetPopupTransition =
            (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || isWindowsChanged) &&
                (eventPkg == targetPkg || eventPkg.isEmpty()) &&
                currentTime >= lastProcessTime
        if (isPendingExecution ||
            currentTime < lastProcessTime ||
            (!isImmediateTargetPopupTransition && (currentTime - lastProcessTime < DEBOUNCE_WINDOW_MS))
        ) {
            return
        }

        // Drop duplicate concurrent scans while a background tree parse is already in flight
        if (!isEventScanInFlight.compareAndSet(false, true)) {
            return
        }

        // Snapshot event source on caller thread ONLY when needed for background root recovery or source BFS.
        // Ownership passes strictly to the Dispatchers.Default coroutine below.
        val sourceSnapshot: AccessibilityNodeInfo? = if (eventPkg == targetPkg) {
            getEventSourceNode(event)
        } else {
            null
        }
        val needsSourceCheck = (quickMetaVerdict == null)

        serviceScope.launch(Dispatchers.Default) {
            var fallbackEventRoot: AccessibilityNodeInfo? = null
            var rawRootWindows: List<AccessibilityNodeInfo> = emptyList()
            var parsedOffers: List<ParsedRideOffer>? = null
            try {
                if (needsSourceCheck) {
                    val passesSource = if (sourceSnapshot != null) {
                        hasOfferSignalInSourceSubtree(sourceSnapshot, eventType, eventPkg, targetPkg)
                    } else {
                        eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && eventPkg == targetPkg
                    }
                    if (!passesSource) {
                        return@launch
                    }
                }

                // Recover root window via event.source parent chain when OEMs (Xiaomi HyperOS / Android 11-16)
                // omit TYPE_APPLICATION_OVERLAY popups from AccessibilityService.getWindows().
                fallbackEventRoot = if (sourceSnapshot != null && eventPkg == targetPkg) {
                    walkUpToTargetRoot(sourceSnapshot, targetPkg)
                } else {
                    null
                }

                val nowElapsed = SystemClock.elapsedRealtime()
                if (isPendingExecution || nowElapsed < lastProcessTime) {
                    return@launch
                }

                // Retrieve root nodes strictly belonging to target driver app (off Main Thread!)
                rawRootWindows = getAllRootWindowsWithEventFallback(fallbackEventRoot)
                if (rawRootWindows.isEmpty()) {
                    return@launch
                }

                // Filter out floating overlay widget bubble background node trees.
                // Persistent floating bubbles never hijack lastProcessTime or block incoming popups.
                val candidateWindows = rawRootWindows.filter { !isFloatingWidgetOrBubble(it) }
                if (candidateWindows.isEmpty()) {
                    if (!isWindowsChanged) {
                        scheduleNodeRenderRetry(detectionStartElapsedMs)
                    }
                    return@launch
                }

                // Advance debounce timestamp ONLY once valid non-bubble target windows exist
                lastProcessTime = nowElapsed

                val (screenWFloat, screenHFloat) = getScreenDimensionsPx()
                val screenWidthPx = screenWFloat.toInt()
                val screenHeightPx = screenHFloat.toInt()

                // Single-pass parse: run RideOfferParser.parseCards() directly instead of running
                // a separate full hasActiveRideOfferOnScreen() scan before parsing!
                val offers = RideOfferParser.parseCards(candidateWindows, screenWidthPx)
                parsedOffers = offers

                if (offers.isEmpty()) {
                    // Only inspect for an inflating offer screen if parseCards() returned empty
                    val hasOfferContainer = hasActiveRideOfferOnScreen(
                        candidateWindows,
                        timeoutMs = MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS
                    )
                    if (hasOfferContainer) {
                        onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = nowElapsed)
                        if (nowElapsed - lastParseDiagnosticLogElapsedMs >= 10_000L) {
                            lastParseDiagnosticLogElapsedMs = nowElapsed
                            AppSettings.addLog(
                                title = "Offer Screen Retrying",
                                message = "Rapido offer window detected, waiting for fare/distance layout to finish rendering...",
                                severity = LogSeverity.INFO
                            )
                        }
                        scheduleNodeRenderRetry(detectionStartElapsedMs)
                        captureThrottledDiagnosticSnapshot(
                            nowElapsedMs = nowElapsed,
                            candidateWindows = candidateWindows,
                            targetPkg = targetPkg,
                            screenWidthPx = screenWidthPx,
                            screenHeightPx = screenHeightPx,
                            forceCapture = true
                        )
                    } else {
                        val isLikelyInflatingOffer =
                            eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                                (isWindowsChanged && candidateWindows.any { isApplicationOverlayWindow(it) }) ||
                                (quickMetaVerdict == true && !isWindowsChanged)
                        if (isLikelyInflatingOffer) {
                            scheduleNodeRenderRetry(detectionStartElapsedMs)
                        }
                    }
                    return@launch
                }

                onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = offers.size, nowElapsedMs = nowElapsed)

                val newOffers = synchronized(processedOfferIds) {
                    offers.filter { !processedOfferIds.contains(it.id) }
                }
                if (newOffers.isEmpty()) {
                    captureThrottledDiagnosticSnapshot(
                        nowElapsedMs = nowElapsed,
                        candidateWindows = candidateWindows,
                        targetPkg = targetPkg,
                        screenWidthPx = screenWidthPx,
                        screenHeightPx = screenHeightPx
                    )
                    return@launch
                }

                // Dispatch queue handling onto Main while holding coroutine suspension so nodes are recycled safely afterwards
                withContext(Dispatchers.Main) {
                    if (!isPendingExecution && isServiceRunning) {
                        processOrderQueue(offers, candidateWindows, isProMode, detectionStartElapsedMs)
                    }
                }

                captureThrottledDiagnosticSnapshot(
                    nowElapsedMs = nowElapsed,
                    candidateWindows = candidateWindows,
                    targetPkg = targetPkg,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Background onAccessibilityEvent processing error", e)
            } finally {
                parsedOffers?.forEach { offer ->
                    offer.acceptButton?.let { recycleNode(it) }
                }
                for (root in rawRootWindows) {
                    recycleNode(root)
                }
                if (fallbackEventRoot != null && fallbackEventRoot !== sourceSnapshot) {
                    recycleNode(fallbackEventRoot)
                }
                recycleNode(sourceSnapshot)
                isEventScanInFlight.set(false)
            }
        }
    }

    private fun captureThrottledDiagnosticSnapshot(
        nowElapsedMs: Long,
        candidateWindows: List<AccessibilityNodeInfo>,
        targetPkg: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        forceCapture: Boolean = false
    ) {
        if (!forceCapture && (isPollingRetryActive || (nowElapsedMs - lastUiSnapshotCaptureElapsedMs < UI_SNAPSHOT_CAPTURE_INTERVAL_MS))) {
            return
        }
        if (candidateWindows.isEmpty() || !isSnapshotCaptureInFlight.compareAndSet(false, true)) {
            return
        }

        // Obtain independent node copies before crossing threads so Main-thread recycling
        // can never race with Dispatchers.Default traversal.
        val clonedRoots = candidateWindows.mapNotNull { root ->
            try {
                @Suppress("DEPRECATION")
                AccessibilityNodeInfo.obtain(root)
            } catch (_: Exception) {
                null
            }
        }
        if (clonedRoots.isEmpty()) {
            isSnapshotCaptureInFlight.set(false)
            return
        }

        lastUiSnapshotCaptureElapsedMs = nowElapsedMs
        serviceScope.launch(Dispatchers.Default) {
            try {
                runCatching {
                    captureSanitizedUiSnapshot(
                        rootWindows = clonedRoots,
                        packageName = targetPkg,
                        screenWidthPx = screenWidthPx,
                        screenHeightPx = screenHeightPx,
                        maxNodes = MAX_HOT_DIAGNOSTIC_NODES,
                        timeoutMs = MAX_DIAGNOSTIC_SNAPSHOT_TIMEOUT_MS
                    )
                }
            } finally {
                for (cloned in clonedRoots) {
                    recycleNode(cloned)
                }
                isSnapshotCaptureInFlight.set(false)
            }
        }
    }

    /**
     * Schedules a fast retry polling loop (25ms for the first 250ms, then 65ms up to ~1.3s)
     * on Dispatchers.Default when a potential offer event arrives before the Rapido card UI has rendered.
     * Prevents missed order clicks due to asynchronous UI transitions without stalling the Main thread.
     */
    private fun scheduleNodeRenderRetry(initialDetectElapsedMs: Long = SystemClock.elapsedRealtime()) {
        if (isPollingRetryActive || isPendingExecution) return
        isPollingRetryActive = true
        acquireBriefWakeLock(3500L)

        serviceScope.launch(Dispatchers.Default) {
            try {
                var attempts = 0
                val maxAttempts = 26 // 16 x 20ms (~320ms) + 10 x 45ms (~450ms) = ~770ms crisp polling
                while (attempts < maxAttempts && !isPendingExecution && isServiceRunning) {
                    if (attempts > 0) {
                        val stepDelayMs = if (attempts < 16) 20L else 45L
                        delay(stepDelayMs)
                    }
                    attempts++

                    if (!AppSettings.isAutoAcceptEnabled(this@RapidoAccessibilityService) ||
                        !GlobalAdminManager.canExecuteActions(this@RapidoAccessibilityService)
                    ) {
                        break
                    }

                    val rawWindows = getAllRootWindows()
                    if (rawWindows.isEmpty()) continue

                    var offers: List<ParsedRideOffer>? = null
                    var foundNewOffer = false
                    try {
                        val candidate = rawWindows.filter { !isFloatingWidgetOrBubble(it) }
                        if (candidate.isEmpty()) {
                            continue
                        }

                        val isPro = PassManager.isAccessGranted(this@RapidoAccessibilityService)
                        val screenWidthPx = getScreenDimensionsPx().first.toInt()
                        // Single-pass parseCards without a redundant pre-scan
                        offers = RideOfferParser.parseCards(candidate, screenWidthPx)
                        if (offers.isNotEmpty()) {
                            onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = offers.size)
                            val newOffers = synchronized(processedOfferIds) {
                                offers.filter { !processedOfferIds.contains(it.id) }
                            }
                            if (newOffers.isNotEmpty()) {
                                Log.i(TAG, "Retry loop successfully detected ${offers.size} offer card(s) at attempt #$attempts")
                                withContext(Dispatchers.Main) {
                                    if (!isPendingExecution && isServiceRunning) {
                                        processOrderQueue(offers, candidate, isPro, initialDetectElapsedMs)
                                    }
                                }
                                foundNewOffer = true
                            }
                        }
                    } finally {
                        offers?.forEach { it.acceptButton?.let { b -> recycleNode(b) } }
                        for (w in rawWindows) recycleNode(w)
                    }
                    if (foundNewOffer) break
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Node render retry loop failed", e)
            } finally {
                isPollingRetryActive = false
                releaseWakeLock()
            }
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun shouldAllowEventPackage(
        eventType: Int,
        eventPkg: String?,
        targetPkg: String
    ): Boolean {
        val pkg = eventPkg ?: ""
        val ownPkg = try {
            packageName
        } catch (_: Exception) {
            ""
        }
        if (ownPkg.isNotEmpty() && pkg == ownPkg) {
            return false
        }
        if (eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            // Allow any non-self package for TYPE_WINDOWS_CHANGED so floating TYPE_APPLICATION_OVERLAY popups
            // appearing over any foreground app proceed to getAllRootWindows(), which strictly filters windows to targetPkg.
            return true
        }
        return pkg.isNotEmpty() && pkg == targetPkg
    }

    /**
     * Pure metadata check (zero tree traversal / zero IPC) safe to run synchronously on the Main thread.
     * Returns true to accept immediately, false to reject immediately, or null if source subtree inspection is needed.
     */
    private fun classifyQuickOfferEventMetadata(
        eventType: Int,
        className: String,
        eventContent: String
    ): Boolean? {
        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return true
        }
        if (className.isNotEmpty() && IGNORED_EVENT_CLASS_REGEX.containsMatchIn(className)) {
            return false
        }
        val classNameLower = className.lowercase(Locale.ROOT)
        if (classNameLower.contains("dialog") ||
            classNameLower.contains("bottomsheet") ||
            classNameLower.contains("popup") ||
            classNameLower.contains("alert") ||
            classNameLower.contains("banner") ||
            classNameLower.contains("sheet")
        ) {
            return true
        }
        if (eventContent.isNotEmpty()) {
            if (OFFER_SIGNAL_REGEX.containsMatchIn(eventContent) ||
                isAcceptAction(eventContent) ||
                isRejectAction(eventContent)
            ) {
                return true
            }
            if (CHAT_OR_NOTIFICATION_REGEX.containsMatchIn(eventContent) &&
                !TextAnalysisEngine.isTipBadgeNoise(eventContent)
            ) {
                return false
            }
        }
        return null
    }

    /**
     * Bounded BFS source inspection safe to execute on Dispatchers.Default.
     * Never recycles the caller-owned [source] node.
     */
    private fun hasOfferSignalInSourceSubtree(
        source: AccessibilityNodeInfo,
        eventType: Int,
        eventPkg: String,
        targetPkg: String
    ): Boolean {
        if (isApplicationOverlayWindow(source)) {
            return true
        }
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(Pair(source, 0))
        var inspectedCount = 0
        var enqueuedCount = 1
        var reachedMaxDepth = false
        var timedOut = false
        val maxDepth = 18
        val maxNodes = 120
        val bfsStartTime = SystemClock.elapsedRealtime()

        try {
            while (queue.isNotEmpty() && inspectedCount < maxNodes) {
                if (SystemClock.elapsedRealtime() - bfsStartTime > MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS) {
                    timedOut = true
                    break
                }
                val (node, depth) = queue.removeFirst()
                inspectedCount++
                try {
                    val nodeText = TextAnalysisEngine.normalizeUnicodeWhitespace(node.text?.toString() ?: "")
                    val nodeDesc = TextAnalysisEngine.normalizeUnicodeWhitespace(node.contentDescription?.toString() ?: "")
                    val nodeId = node.viewIdResourceName ?: ""

                    val match = isAcceptAction(nodeText) || isAcceptAction(nodeDesc) || isRapidoAcceptId(nodeId) ||
                        isRejectAction(nodeText) || isRejectAction(nodeDesc) || isRapidoRejectId(nodeId) ||
                        OFFER_SIGNAL_REGEX.containsMatchIn(nodeText) ||
                        OFFER_SIGNAL_REGEX.containsMatchIn(nodeDesc)
                    if (match) {
                        return true
                    }

                    val childCount = node.childCount
                    if (depth >= maxDepth && childCount > 0) {
                        reachedMaxDepth = true
                    } else if (depth < maxDepth && enqueuedCount < maxNodes) {
                        for (i in 0 until childCount) {
                            if (enqueuedCount >= maxNodes) break
                            if (SystemClock.elapsedRealtime() - bfsStartTime > MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS) {
                                timedOut = true
                                break
                            }
                            val child = node.getChild(i) ?: continue
                            queue.add(Pair(child, depth + 1))
                            enqueuedCount++
                        }
                    }
                } finally {
                    if (depth > 0) {
                        recycleNode(node)
                    }
                }
            }
            if (eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                eventPkg == targetPkg &&
                (inspectedCount >= maxNodes || enqueuedCount >= maxNodes || reachedMaxDepth || timedOut)
            ) {
                return true
            }
        } finally {
            while (queue.isNotEmpty()) {
                val (remaining, depth) = queue.removeFirst()
                if (depth > 0) {
                    recycleNode(remaining)
                }
            }
        }
        return false
    }

    /**
     * Walks upward from an already-obtained target node to locate its root without recycling [source].
     */
    private fun walkUpToTargetRoot(source: AccessibilityNodeInfo, targetPkg: String): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo = source
        var ownedCurrent = false
        return try {
            var depth = 0
            while (depth < 24) {
                val parent = current.parent ?: break
                val parentPkg = parent.packageName?.toString() ?: ""
                if (parentPkg.isNotEmpty() && parentPkg != targetPkg) {
                    recycleNode(parent)
                    break
                }
                if (ownedCurrent) recycleNode(current)
                current = parent
                ownedCurrent = true
                depth++
            }
            if (ownedCurrent) {
                current
            } else {
                @Suppress("DEPRECATION")
                AccessibilityNodeInfo.obtain(current)
            }
        } catch (e: Exception) {
            if (ownedCurrent) recycleNode(current)
            Log.w(TAG, "Error walking source parent chain: ${e.message}")
            null
        }
    }

    /**
     * Fast, low-cost pre-filtering check to eliminate battery drain and CPU spikes.
     * Prevents invoking getAllRootWindows() and deep UI tree scans on frequent non-offer events
     * such as continuous GPS map re-rendering, animations, and clock ticks.
     */
    internal fun isPotentialOfferEvent(event: AccessibilityEvent): Boolean {
        // TYPE_WINDOW_STATE_CHANGED represents new dialogs, bottom sheets, or activities popping up.
        // TYPE_WINDOWS_CHANGED represents window-stack updates including floating TYPE_APPLICATION_OVERLAY popups.
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            return true
        }

        val className = event.className?.toString() ?: ""

        // Discard high-frequency map animations, GL surfaces, and background sensor widgets immediately
        if (className.isNotEmpty() && IGNORED_EVENT_CLASS_REGEX.containsMatchIn(className)) {
            return false
        }

        // Permit presentation containers like dialogs, bottom sheets, alert cards, or popups
        val classNameLower = className.lowercase(Locale.ROOT)
        if (classNameLower.contains("dialog") ||
            classNameLower.contains("bottomsheet") ||
            classNameLower.contains("popup") ||
            classNameLower.contains("alert") ||
            classNameLower.contains("banner") ||
            classNameLower.contains("sheet")
        ) {
            return true
        }

        // 1. Fast inspection of event text and content description for offer indicators
        val eventContent = buildString {
            if (event.text.isNotEmpty()) {
                append(event.text.joinToString(separator = " "))
            }
            event.contentDescription?.let {
                if (isNotEmpty()) append(" ")
                append(it)
            }
        }

        if (eventContent.isNotEmpty()) {
            if (OFFER_SIGNAL_REGEX.containsMatchIn(eventContent) ||
                isAcceptAction(eventContent) ||
                isRejectAction(eventContent)
            ) {
                return true
            }
            if (CHAT_OR_NOTIFICATION_REGEX.containsMatchIn(eventContent) &&
                !TextAnalysisEngine.isTipBadgeNoise(eventContent)
            ) {
                return false
            }
        }

        // 2. Bounded BFS inspection of event source node (depth <= 18, capped at 120 nodes)
        // Also permit any content change originating from a floating overlay window.
        val source = getEventSourceNode(event)

        if (source != null) {
            try {
                if (isApplicationOverlayWindow(source)) {
                    return true
                }

                val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
                queue.add(Pair(source, 0))
                var inspectedCount = 0
                var enqueuedCount = 1
                var reachedMaxDepth = false
                var timedOut = false
                val maxDepth = 18
                val maxNodes = 120
                val bfsStartTime = SystemClock.elapsedRealtime()

                try {
                    while (queue.isNotEmpty() && inspectedCount < maxNodes) {
                        if (SystemClock.elapsedRealtime() - bfsStartTime > MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS) {
                            timedOut = true
                            break
                        }
                        val (node, depth) = queue.removeFirst()
                        inspectedCount++
                        try {
                            val nodeText = TextAnalysisEngine.normalizeUnicodeWhitespace(node.text?.toString() ?: "")
                            val nodeDesc = TextAnalysisEngine.normalizeUnicodeWhitespace(node.contentDescription?.toString() ?: "")
                            val nodeId = node.viewIdResourceName ?: ""

                            val match = isAcceptAction(nodeText) || isAcceptAction(nodeDesc) || isRapidoAcceptId(nodeId) ||
                                isRejectAction(nodeText) || isRejectAction(nodeDesc) || isRapidoRejectId(nodeId) ||
                                OFFER_SIGNAL_REGEX.containsMatchIn(nodeText) ||
                                OFFER_SIGNAL_REGEX.containsMatchIn(nodeDesc)
                            if (match) {
                                return true
                            }

                            val childCount = node.childCount
                            if (depth >= maxDepth && childCount > 0) {
                                reachedMaxDepth = true
                            } else if (depth < maxDepth && enqueuedCount < maxNodes) {
                                for (i in 0 until childCount) {
                                    if (enqueuedCount >= maxNodes) break
                                    if (SystemClock.elapsedRealtime() - bfsStartTime > MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS) {
                                        timedOut = true
                                        break
                                    }
                                    val child = node.getChild(i) ?: continue
                                    queue.add(Pair(child, depth + 1))
                                    enqueuedCount++
                                }
                            }
                        } finally {
                            if (depth > 0) {
                                recycleNode(node)
                            }
                        }
                    }

                    // Return true if the BFS hits maxNodes, maxDepth, or tight time budget on a targetPkg TYPE_WINDOW_CONTENT_CHANGED event
                    // so RideOfferParser.parseCards() evaluates the full screen.
                    val targetPkg = getEffectiveTargetPackage()
                    val eventPkg = event.packageName?.toString() ?: ""
                    if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                        eventPkg == targetPkg &&
                        (inspectedCount >= maxNodes || enqueuedCount >= maxNodes || reachedMaxDepth || timedOut)
                    ) {
                        return true
                    }
                } finally {
                    while (queue.isNotEmpty()) {
                        val (remaining, depth) = queue.removeFirst()
                        if (depth > 0) {
                            recycleNode(remaining)
                        }
                    }
                }
            } finally {
                recycleNode(source)
            }
        } else {
            val targetPkg = getEffectiveTargetPackage()
            val eventPkg = event.packageName?.toString() ?: ""
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED && eventPkg == targetPkg) {
                return true
            }
        }

        // If no offer signal is detected in the event text, description, or bounded source subtree, discard it.
        return false
    }

    /**
     * Sequential multi-order processing queue.
     * Evaluates multiple simultaneous order offers isolated by tree grouping, logs card-level validation,
     * speaks announcements in order (QUEUE_ADD), and executes ACTION_CLICK strictly within the bounds of the best offer.
     */
    @androidx.annotation.VisibleForTesting
    internal fun processOrderQueue(
        offers: List<ParsedRideOffer>,
        rootWindows: List<AccessibilityNodeInfo>,
        isProMode: Boolean,
        detectionStartElapsedMs: Long = SystemClock.elapsedRealtime()
    ) {
        val unprocessedOffers = synchronized(processedOfferIds) {
            offers.filter { !processedOfferIds.contains(it.id) }
        }
        if (unprocessedOffers.isEmpty()) {
            return
        }

        val isAutoAccept = AppSettings.isAutoAcceptEnabled(this)
        val isAutoClick = AppSettings.isAutoClickEnabled(this)
        val hasActiveAccess = LicenseManager.hasAnyAutoAcceptCapability()
        val shouldRecordProcessed = isAutoClick && hasActiveAccess

        // UI Logging Requirement: Log total distinct unprocessed order cards detected
        AppSettings.addLog(
            title = "Orders Detected",
            message = "Detected ${unprocessedOffers.size} distinct order card${if (unprocessedOffers.size > 1) "s" else ""} on screen (${if (isProMode) "Pro Mode" else "Free Mode"}).",
            severity = LogSeverity.INFO
        )
        broadcastLog("Detected ${unprocessedOffers.size} distinct order card${if (unprocessedOffers.size > 1) "s" else ""} [${if (isProMode) "Pro" else "Free"}]")

        val isAutoClickSpeedUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.AUTO_CLICK)
        val isTtsVoiceUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE)
        val hasAnyActiveFilterEnabled = AppSettings.hasActiveEvaluationFilter(this)

        val evaluatedOffers = mutableListOf<Pair<ParsedRideOffer, RideEvaluation>>()

        // Sequential Queue Evaluation: Evaluate & log all newly discovered cards
        unprocessedOffers.forEachIndexed { index, offer ->
            val evaluation = evaluateOfferWithEffectiveLicensing(this, offer)

            evaluatedOffers.add(offer to evaluation)
            AppSettings.recordEvaluation(this, evaluation)

            val cardNum = index + 1
            val fareVal = offer.totalFare?.toInt() ?: 0
            val distVal = String.format(Locale.US, "%.1f", offer.pickupDistanceKm ?: offer.dropDistanceKm ?: 0.0)

            if (evaluation.isAccepted) {
                AppSettings.addLog(
                    title = "Card $cardNum Valid",
                    message = "Card $cardNum: ₹$fareVal, ${distVal}km - VALID",
                    severity = LogSeverity.MATCH_ACCEPTED,
                    evaluation = evaluation
                )
                broadcastLog("Card $cardNum: ₹$fareVal, ${distVal}km - VALID")
            } else {
                AppSettings.addLog(
                    title = "Card $cardNum Filtered",
                    message = "Card $cardNum: ₹$fareVal, ${distVal}km - INVALID (${evaluation.decisionReason})",
                    severity = LogSeverity.REJECTED,
                    evaluation = evaluation
                )
                broadcastLog("Card $cardNum: ₹$fareVal, ${distVal}km - INVALID")
            }
        }

        // Find best matching valid offer + runner-ups for auto-accept
        val matchingOffers = evaluatedOffers.filter { it.second.isAccepted }
        if (matchingOffers.isNotEmpty() && isAutoAccept) {
            // Cancel any queued reject runnable immediately when a valid order arrives
            pendingRejectRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRejectRunnable = null

            val hasActiveAccessNow = LicenseManager.hasAnyAutoAcceptCapability()
            if (!hasActiveAccessNow) {
                val topOffer = matchingOffers.first().first
                AppSettings.addLog(
                    title = "Auto-Accept Restricted",
                    message = "Matching ride detected (₹${topOffer.totalFare?.toInt() ?: 0}), but automation is currently restricted or locked by Admin.",
                    severity = LogSeverity.WARNING,
                    evaluation = matchingOffers.first().second
                )
                broadcastLog("Auto-Accept paused: Service offline or restricted by Admin.")
                return
            }

            val isAutoClickNow = AppSettings.isAutoClickEnabled(this)
            if (!isAutoClickNow) {
                if (isTtsVoiceUnlocked) {
                    announceNewRide(matchingOffers.first().first, queueMode = TextToSpeech.QUEUE_ADD)
                }
                val topOffer = matchingOffers.first().first
                AppSettings.addLog(
                    title = "Voice-Only Mode Active",
                    message = "Matching ride detected (₹${topOffer.totalFare?.toInt() ?: 0}). Auto-click disabled; please tap Accept manually.",
                    severity = LogSeverity.INFO
                )
                broadcastLog("Voice-only mode: ride matches filters, auto-click skipped.")
                return
            }

            val priorityMode = AppSettings.getOrderPriorityMode(this)
            val rankedCandidates = rankMatchingOffersForMode(
                matchingOffers = matchingOffers,
                isProMode = isProMode,
                isAutoClickSpeedUnlocked = isAutoClickSpeedUnlocked,
                priorityMode = priorityMode
            )
            val bestCandidate = rankedCandidates.first()
            val bestOffer = bestCandidate.first
            val bestEvaluation = bestCandidate.second
            val runnerUpOffers = rankedCandidates.drop(1)

            val selectedFare = bestOffer.totalFare ?: bestEvaluation.totalCurrency ?: 0.0
            if (selectedFare > 0.0) {
                AppSettings.updateLastAcceptedFare(this, selectedFare)
            }

            // Record ONLY the selected bestOffer (and any already-invalid offers) in processedOfferIds;
            // keep unselected valid offers eligible in case bestOffer expires or is taken by another driver.
            if (shouldRecordProcessed) {
                synchronized(processedOfferIds) {
                    evaluatedOffers.filterNot { it.second.isAccepted }.forEach { (invalidOffer, _) ->
                        if (processedOfferIds.size >= maxProcessedHistory) {
                            processedOfferIds.remove(processedOfferIds.iterator().next())
                        }
                        processedOfferIds.add(invalidOffer.id)
                    }
                    if (processedOfferIds.size >= maxProcessedHistory) {
                        processedOfferIds.remove(processedOfferIds.iterator().next())
                    }
                    processedOfferIds.add(bestOffer.id)
                }
            }

            markPendingExecution(true)
            val configuredDelayMs = AppSettings.getClickDelayMs(this)
            val acceptDelayMs = computeEffectiveAcceptDelayMs(
                configuredDelayMs = configuredDelayMs,
                isProMode = isProMode,
                isAutoClickSpeedUnlocked = isAutoClickSpeedUnlocked
            )
            val elapsedPreProcessMs = (SystemClock.elapsedRealtime() - detectionStartElapsedMs).coerceAtLeast(0L)
            val remainingDelayMs = (acceptDelayMs - elapsedPreProcessMs).coerceAtLeast(0L)

            val clonedAcceptNode = bestOffer.acceptButton?.let {
                try {
                    @Suppress("DEPRECATION")
                    AccessibilityNodeInfo.obtain(it)
                } catch (_: Exception) {
                    null
                }
            }
            val isSingleOfferContext = offers.size <= 1

            clearPendingCallbacksAndNodes()
            pendingRetainedAcceptNode = clonedAcceptNode
            val acceptRunnable = Runnable {
                val nodeToUse = pendingRetainedAcceptNode
                pendingRetainedAcceptNode = null
                pendingAcceptRunnable = null
                serviceScope.launch {
                    executeCardAcceptClick(
                        offer = bestOffer,
                        evaluation = bestEvaluation,
                        retainedAcceptNode = nodeToUse,
                        isSingleOffer = isSingleOfferContext,
                        runnerUpOffers = runnerUpOffers
                    )
                }
            }
            pendingAcceptRunnable = acceptRunnable
            // If processing already elapsed the required delay, dispatch immediately without Looper queue delay!
            if (remainingDelayMs <= 0L) {
                serviceScope.launch {
                    val nodeToUse = pendingRetainedAcceptNode
                    pendingRetainedAcceptNode = null
                    pendingAcceptRunnable = null
                    executeCardAcceptClick(
                        offer = bestOffer,
                        evaluation = bestEvaluation,
                        retainedAcceptNode = nodeToUse,
                        isSingleOffer = isSingleOfferContext,
                        runnerUpOffers = runnerUpOffers
                    )
                }
            } else {
                mainHandler.postDelayed(acceptRunnable, remainingDelayMs)
            }

            val speedLabel = if (isProMode || isAutoClickSpeedUnlocked) {
                "Boost (${acceptDelayMs}ms)"
            } else {
                "Free Mode 1-2s (${acceptDelayMs}ms)"
            }
            val selectionLabel = if (isProMode || isAutoClickSpeedUnlocked) priorityMode.title else "First visible offer"
            AppSettings.addLog(
                title = "Auto-Accept Scheduled",
                message = "Selected [$selectionLabel]: ₹${bestOffer.totalFare?.toInt() ?: 0}, ${bestOffer.pickupDistanceKm ?: 0.0}km${if (runnerUpOffers.isNotEmpty()) " (+${runnerUpOffers.size} backup)" else ""}. Clicking in ${acceptDelayMs}ms ($speedLabel)...",
                severity = LogSeverity.MATCH_ACCEPTED,
                evaluation = bestEvaluation
            )
            broadcastLog("Auto-clicking Accept [$selectionLabel] ₹${bestOffer.totalFare?.toInt() ?: 0} in ${acceptDelayMs}ms...")

            if (isTtsVoiceUnlocked) {
                announceNewRide(bestOffer, queueMode = TextToSpeech.QUEUE_ADD)
            }
        } else if (isAutoAccept && evaluatedOffers.isNotEmpty()) {
            // Optional Expansion: When top floating popup fails filters and "See N more orders >" is visible,
            // auto-tap it to inspect the full order list instead of dismissing or blocking.
            if (tryExpandMoreOrdersIfConfigured(
                    rootWindows = rootWindows,
                    isProMode = isProMode,
                    hasAnyActiveFilterEnabled = hasAnyActiveFilterEnabled
                )
            ) {
                return
            }

            if (shouldRecordProcessed) {
                synchronized(processedOfferIds) {
                    evaluatedOffers.forEach { (invalidOffer, _) ->
                        if (processedOfferIds.size >= maxProcessedHistory) {
                            processedOfferIds.remove(processedOfferIds.iterator().next())
                        }
                        processedOfferIds.add(invalidOffer.id)
                    }
                }
            }

            if (isTtsVoiceUnlocked) {
                val firstInvalid = evaluatedOffers.first()
                val invalidOfferKey = TTSManager.getOfferDeduplicationKey(firstInvalid.first)
                if (isProMode || hasAnyActiveFilterEnabled) {
                    // Pro Mode / Custom Filters: Speak ONLY the exact rejection reason and ignore all else
                    announceRideSkipped(
                        firstInvalid.second.decisionReason,
                        queueMode = TextToSpeech.QUEUE_FLUSH,
                        offerKey = invalidOfferKey
                    )
                } else {
                    val spoke = announceNewRide(firstInvalid.first, queueMode = TextToSpeech.QUEUE_ADD)
                    if (spoke) {
                        announceRideSkipped(
                            firstInvalid.second.decisionReason,
                            queueMode = TextToSpeech.QUEUE_ADD,
                            offerKey = invalidOfferKey
                        )
                    }
                }
            }

            // Smart Passive Skip (default OFF for Auto-Reject):
            // Never waste 500-2000ms or set isPendingExecution=true tapping Reject on bad orders.
            // Let bad cards expire naturally while remaining 100% unblocked for incoming high-value rides!
            val userAutoRejectEnabled = AppSettings.isAutoRejectEnabled(this)
            val canAutoReject = userAutoRejectEnabled &&
                (isProMode || hasAnyActiveFilterEnabled) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK) &&
                LicenseManager.hasAnyAutoAcceptCapability()

            if (!userAutoRejectEnabled) {
                Log.d(TAG, "Smart Passive Skip: skipped ${evaluatedOffers.size} invalid card(s) with 0ms block.")
                broadcastLog("Passive Skip (${evaluatedOffers.size} invalid) — ready for next best order.")
            } else if (canAutoReject) {
                val isAutoClick = AppSettings.isAutoClickEnabled(this)
                if (isAutoClick) {
                    val invalidOffers = evaluatedOffers
                        .filterNot { it.second.isAccepted }
                        .sortedWith(compareBy({ it.first.bounds.top }, { it.first.bounds.left }))

                    if (invalidOffers.isNotEmpty()) {
                        val configuredDelayMs = AppSettings.getClickDelayMs(this)
                        val delayMs = computeEffectiveAcceptDelayMs(
                            configuredDelayMs = configuredDelayMs,
                            isProMode = isProMode,
                            isAutoClickSpeedUnlocked = isAutoClickSpeedUnlocked
                        )
                        pendingRejectRunnable?.let { mainHandler.removeCallbacks(it) }
                        // Do NOT block incoming valid orders with isPendingExecution=true while waiting to dismiss invalid cards!
                        val rejectRunnable = Runnable {
                            pendingRejectRunnable = null
                            serviceScope.launch {
                                for ((index, item) in invalidOffers.withIndex()) {
                                    val (rejectedOffer, rejectedEval) = item
                                    if (!isServiceRunning ||
                                        isPendingExecution ||
                                        !AppSettings.isAutoAcceptEnabled(this@RapidoAccessibilityService) ||
                                        !AppSettings.isAutoClickEnabled(this@RapidoAccessibilityService) ||
                                        !AppSettings.isAutoRejectEnabled(this@RapidoAccessibilityService) ||
                                        !GlobalAdminManager.canExecuteActions(this@RapidoAccessibilityService)
                                    ) {
                                        break
                                    }
                                    executeCardRejectClick(rejectedOffer, rejectedEval)
                                    if (index < invalidOffers.size - 1) {
                                        delay(50L)
                                    }
                                }
                            }
                        }
                        pendingRejectRunnable = rejectRunnable
                        mainHandler.postDelayed(rejectRunnable, delayMs)
                    }
                }
            } else {
                Log.d(TAG, "Auto-reject skipped: filters locked, allowing offer to time out.")
            }
        }
    }

    /**
     * When `rapidoAutoExpandMoreOrders` is enabled remotely and the current popup offer fails
     * active filters while "See N more orders >" is visible, taps that chip to inspect the full
     * order list without prematurely dismissing it.
     */
    private fun tryExpandMoreOrdersIfConfigured(
        rootWindows: List<AccessibilityNodeInfo>,
        isProMode: Boolean,
        hasAnyActiveFilterEnabled: Boolean
    ): Boolean {
        if (!AppConfigRepository.isRapidoAutoExpandMoreOrdersEnabled()) return false
        if (!AppSettings.isAutoClickEnabled(this)) return false
        if (!GlobalAdminManager.canExecuteActions(this)) return false
        if (!LicenseManager.hasAnyAutoAcceptCapability()) return false
        if (!isProMode && !hasAnyActiveFilterEnabled) return false

        val nowElapsed = SystemClock.elapsedRealtime()
        if (nowElapsed - lastMoreOrdersExpandTime < MORE_ORDERS_EXPAND_COOLDOWN_MS) {
            return false
        }

        val screenWidthPx = getScreenDimensionsPx().first.toInt()
        for (root in rootWindows) {
            val expandNode = RideOfferParser.findSeeMoreOrdersNode(root, screenWidthPx) ?: continue
            try {
                val clicked = expandNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                if (clicked) {
                    lastMoreOrdersExpandTime = nowElapsed
                    AppSettings.addLog(
                        title = "Expanded More Orders",
                        message = "Top offer failed filters; tapped 'See more orders' to inspect full order list.",
                        severity = LogSeverity.INFO
                    )
                    broadcastLog("Tapped 'See more orders' to inspect remaining rides.")
                    return true
                }
                val bounds = Rect()
                expandNode.getBoundsInScreen(bounds)
                if (!bounds.isEmpty && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    lastMoreOrdersExpandTime = nowElapsed
                    val (screenW, screenH) = getScreenDimensionsPx()
                    val cx = bounds.centerX().toFloat().coerceIn(0f, (screenW - 1f).coerceAtLeast(0f))
                    val cy = bounds.centerY().toFloat().coerceIn(0f, (screenH - 1f).coerceAtLeast(0f))
                    serviceScope.launch(Dispatchers.Main) {
                        runCatching {
                            val path = Path().apply { moveTo(cx, cy) }
                            val gesture = GestureDescription.Builder()
                                .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
                                .build()
                            dispatchGesture(gesture, null, null)
                        }.onFailure { err ->
                            Log.w(TAG, "dispatchGesture failed on 'See more orders': ${err.message}")
                        }
                    }
                    AppSettings.addLog(
                        title = "Expanded More Orders",
                        message = "Top offer failed filters; dispatched tap on 'See more orders' chip.",
                        severity = LogSeverity.INFO
                    )
                    broadcastLog("Tapped 'See more orders' to inspect remaining rides.")
                    return true
                }
            } finally {
                recycleNode(expandNode)
            }
        }
        return false
    }

    /**
     * Checks if the currently active window's package matches the effective Rapido package.
     * If not, dispatches an Intent to bring the target app to the foreground
     * so that gesture dispatches hit the correct application.
     */
    fun bringTargetAppToForeground() {
        val targetPkg = getEffectiveTargetPackage()
        try {
            val activeRoot = rootInActiveWindow
            val currentPkg = try {
                activeRoot?.packageName?.toString()
            } finally {
                if (activeRoot != null) {
                    recycleNode(activeRoot)
                }
            }
            if (currentPkg != targetPkg) {
                Log.i(TAG, "Current active window package ($currentPkg) is not $targetPkg. Bringing target app to foreground.")
                val launchIntent = packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
                if (launchIntent != null) {
                    startActivity(launchIntent)
                    Log.i(TAG, "Dispatched startActivity for $targetPkg")
                } else {
                    Log.w(TAG, "Launch intent for $targetPkg returned null.")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error in bringTargetAppToForeground: ${e.message}", e)
        }
    }

    /**
     * Executes ACTION_CLICK strictly targeting the Reject/Pass button node
     * located inside the spatial bounds of an invalid/rejected order card to clear the screen.
     */
    private suspend fun executeCardRejectClick(offer: ParsedRideOffer, evaluation: RideEvaluation): Boolean {
        acquireBriefWakeLock(4000L)
        try {
            if (!GlobalAdminManager.canExecuteActions(this)) {
                Log.w(TAG, "executeCardRejectClick blocked: Global kill switch active or user banned.")
                return false
            }
            if (!AppSettings.isAutoAcceptEnabled(this) || !AppSettings.isAutoClickEnabled(this)) {
                Log.d(TAG, "executeCardRejectClick skipped: Auto-Accept or Auto-Click disabled.")
                return false
            }
            // Security check: Active pass/trial OR at least one unlocked & enabled granular filter (and AUTO_CLICK not Admin-locked)
            val isProModeNow = LicenseManager.isAccessGranted()
            val canAutoReject = (isProModeNow || AppSettings.hasActiveEvaluationFilter(this)) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK) &&
                LicenseManager.hasAnyAutoAcceptCapability()
            if (!canAutoReject) {
                Log.w(TAG, "executeCardRejectClick: Auto-reject blocked. No active filters unlocked/enabled.")
                return false
            }

            // Debounce / Cooldown check: respect active debounce/cooldown
            val now = SystemClock.elapsedRealtime()
            if (now < lastProcessTime) {
                Log.d(TAG, "executeCardRejectClick: Suppressed due to active cooldown.")
                return false
            }

            var clicked = false
            val cardBounds = offer.bounds
            val (screenWidthF, screenHeightF) = getScreenDimensionsPx()
            val screenWidthPx = screenWidthF.toInt()
            val screenHeightPx = screenHeightF.toInt()
            val targetPkg = getEffectiveTargetPackage()

            // 1. Search strictly within card bounds across active windows
            val rootWindows = getAllRootWindows()
            try {
                for (root in rootWindows) {
                    val targetNode = findRejectNodeInBounds(root, cardBounds) ?: continue
                    try {
                        val clickable = findClickableParentWithinCard(targetNode, cardBounds)
                            ?: if (targetNode.isClickable) {
                                val b = Rect()
                                targetNode.getBoundsInScreen(b)
                                if (b.height() <= maxButtonHeightPx() && (cardBounds.isEmpty || b.height() <= cardBounds.height() * 0.45f)) {
                                    @Suppress("DEPRECATION")
                                    AccessibilityNodeInfo.obtain(targetNode)
                                } else null
                            } else null

                        if (clickable != null) {
                            clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            Log.i(TAG, "executeCardRejectClick: in-bounds ACTION_CLICK success=$clicked")
                            if (!clicked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                if (shouldBringTargetToForeground(clickable, rootWindows, targetPkg, screenWidthPx, screenHeightPx, cardBounds)) {
                                    bringTargetAppToForeground()
                                    delay(100L)
                                }
                                clicked = dispatchTapGesture(clickable)
                                Log.i(TAG, "executeCardRejectClick: fallback gesture success=$clicked")
                            }
                            if (clickable !== targetNode) {
                                recycleNode(clickable)
                            }
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            if (shouldBringTargetToForeground(targetNode, rootWindows, targetPkg, screenWidthPx, screenHeightPx, cardBounds)) {
                                bringTargetAppToForeground()
                                delay(100L)
                            }
                            clicked = dispatchTapGesture(targetNode)
                            Log.i(TAG, "executeCardRejectClick: fallback gesture on targetNode success=$clicked")
                        }
                        if (clicked) break
                    } finally {
                        recycleNode(targetNode)
                    }
                }
            } finally {
                for (root in rootWindows) {
                    recycleNode(root)
                }
            }

            // 2. Fallback coordinate tap heuristic targeting typical bottom-left area of card bounds
            if (!clicked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !cardBounds.isEmpty) {
                val rawTapX = cardBounds.left + (cardBounds.width() * 0.15f)
                val rawTapY = cardBounds.bottom - (cardBounds.height() * 0.2f)

                val tapX = rawTapX.coerceIn(cardBounds.left.toFloat(), (cardBounds.right - 1).toFloat())
                    .coerceIn(0f, screenWidthF - 1f)
                val tapY = rawTapY.coerceIn(cardBounds.top.toFloat(), (cardBounds.bottom - 1).toFloat())
                    .coerceIn(0f, screenHeightF - 1f)

                clicked = dispatchTapAtCoordinates(tapX, tapY, cardBounds)
                Log.i(TAG, "executeCardRejectClick: coordinate fallback tap at ($tapX, $tapY) success=$clicked")
            }

            // Never lock out incoming valid orders with a blind post-reject cooldown
            lastProcessTime = SystemClock.elapsedRealtime()

            AppSettings.addLog(
                title = if (clicked) "Order Auto-Dismissed" else "Reject Attempted",
                message = if (clicked) "Dismissed card via Reject action. (${evaluation.decisionReason})."
                else "Reject button not found in card bounds; letting offer time out naturally.",
                severity = if (clicked) LogSeverity.REJECTED else LogSeverity.INFO,
                evaluation = evaluation
            )
            broadcastLog("Auto-reject executed: $clicked (${evaluation.decisionReason})")
            return clicked
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error executing card reject click", e)
            lastProcessTime = SystemClock.elapsedRealtime()
            return false
        } finally {
            releaseWakeLock()
        }
    }

    /**
     * Finds an actionable reject node strictly located inside the provided screen bounding box.
     * Enforces depth-limiting (<= 12) and strict timeout (< 50ms) to prevent ANRs on heavily nested layouts.
     */
    fun findRejectNodeInBounds(root: AccessibilityNodeInfo, bounds: Rect): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        @Suppress("DEPRECATION")
        queue.add(Pair(AccessibilityNodeInfo.obtain(root), 0))

        val startTime = SystemClock.elapsedRealtime()
        try {
            while (queue.isNotEmpty()) {
                if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                    break
                }

                val (node, depth) = queue.removeFirst()
                var keepNode = false
                try {
                    val text = node.text?.toString() ?: ""
                    val desc = node.contentDescription?.toString() ?: ""
                    val viewId = node.viewIdResourceName ?: ""

                    if (isRejectAction(text) || isRejectAction(desc) || isRapidoRejectId(viewId)) {
                        val nodeBounds = Rect()
                        node.getBoundsInScreen(nodeBounds)

                        // Verify that the node has valid bounds inside the card's range
                        val isInBounds = !nodeBounds.isEmpty && (
                            bounds.contains(nodeBounds.centerX(), nodeBounds.centerY()) ||
                                (nodeBounds.top >= bounds.top - 20 && nodeBounds.bottom <= bounds.bottom + 20)
                            )

                        if ((isInBounds || nodeBounds.isEmpty) && isActionableNodeOrChild(node)) {
                            keepNode = true
                            return node
                        }
                    }

                    if (depth < MAX_TRAVERSAL_DEPTH) {
                        val childCount = node.childCount
                        for (i in 0 until childCount) {
                            if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                                break
                            }
                            val child = node.getChild(i) ?: continue
                            queue.add(Pair(child, depth + 1))
                        }
                    }
                } finally {
                    if (!keepNode) {
                        recycleNode(node)
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst().first)
            }
        }
        return null
    }

    internal fun maxButtonHeightPx(): Int {
        val density = try {
            resources?.displayMetrics?.density?.takeIf { it > 0f }
                ?: Resources.getSystem().displayMetrics.density.takeIf { it > 0f }
                ?: 1.0f
        } catch (_: Exception) {
            1.0f
        }
        return maxOf(400, (120f * density).toInt())
    }

    @androidx.annotation.VisibleForTesting
    internal open fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? {
        return try {
            event.source
        } catch (_: Exception) {
            null
        }
    }

    @androidx.annotation.VisibleForTesting
    internal open fun isApplicationOverlayWindow(node: AccessibilityNodeInfo?): Boolean {
        if (node == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        val win = try {
            node.window
        } catch (_: Exception) {
            null
        }
        if (win != null) {
            val isSystemType = try {
                win.type == AccessibilityWindowInfo.TYPE_SYSTEM
            } finally {
                @Suppress("DEPRECATION")
                try {
                    win.recycle()
                } catch (_: Exception) {
                }
            }
            if (isSystemType) return true
        }

        // Xiaomi HyperOS / MIUI and Android 11-16 often report TYPE_APPLICATION_OVERLAY popups
        // as AccessibilityWindowInfo.TYPE_APPLICATION. If this node belongs to the target driver app
        // while the primary active foreground window belongs to another app (Chrome, Gemini, Maps, etc.),
        // it is guaranteed to be a floating overlay popup.
        val targetPkg = getEffectiveTargetPackage()
        val nodePkg = node.packageName?.toString() ?: ""
        if (nodePkg == targetPkg) {
            val activeRoot = try {
                rootInActiveWindow
            } catch (_: Exception) {
                null
            }
            if (activeRoot != null) {
                try {
                    val activePkg = activeRoot.packageName?.toString() ?: ""
                    if (activePkg.isNotEmpty() && activePkg != targetPkg) {
                        return true
                    }
                } finally {
                    recycleNode(activeRoot)
                }
            }
        }
        return false
    }

    @androidx.annotation.VisibleForTesting
    internal fun findMatchingLiveOffer(
        originalOffer: ParsedRideOffer,
        liveOffers: List<ParsedRideOffer>
    ): ParsedRideOffer? {
        if (liveOffers.isEmpty()) return null

        val matching = liveOffers.filter { candidate ->
            val fareMatch = when {
                originalOffer.totalFare != null && candidate.totalFare != null ->
                    kotlin.math.abs(originalOffer.totalFare - candidate.totalFare) <= 1.0
                originalOffer.totalFare == null && candidate.totalFare == null -> true
                else -> false
            }
            val pickupMatch = when {
                originalOffer.pickupDistanceKm != null && candidate.pickupDistanceKm != null ->
                    kotlin.math.abs(originalOffer.pickupDistanceKm - candidate.pickupDistanceKm) <= 0.2
                originalOffer.pickupDistanceKm == null && candidate.pickupDistanceKm == null -> true
                else -> false
            }
            fareMatch && pickupMatch
        }

        if (matching.isNotEmpty()) {
            if (matching.size == 1 || originalOffer.bounds.isEmpty) {
                return matching.first()
            }
            val origCenterY = originalOffer.bounds.centerY()
            return matching.minByOrNull { candidate ->
                if (candidate.bounds.isEmpty) Int.MAX_VALUE
                else kotlin.math.abs(candidate.bounds.centerY() - origCenterY)
            } ?: matching.first()
        }

        if (originalOffer.cardId.isNotEmpty()) {
            liveOffers.firstOrNull { it.cardId == originalOffer.cardId }?.let { return it }
        }

        return null
    }

    @androidx.annotation.VisibleForTesting
    internal fun shouldBringTargetToForeground(
        targetNode: AccessibilityNodeInfo?,
        rootWindows: List<AccessibilityNodeInfo>,
        targetPkg: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        fallbackBounds: Rect = Rect()
    ): Boolean {
        if (isApplicationOverlayWindow(targetNode)) return false
        if (rootWindows.any { isApplicationOverlayWindow(it) }) return false

        val hasVisibleTargetWindow = rootWindows.any { root ->
            val pkg = root.packageName?.toString() ?: ""
            pkg == targetPkg
        }
        if (!hasVisibleTargetWindow) return true

        val bounds = Rect()
        if (targetNode != null) {
            targetNode.getBoundsInScreen(bounds)
        } else if (!fallbackBounds.isEmpty) {
            bounds.set(fallbackBounds)
        }
        if (bounds.isEmpty) return true

        val screenRect = Rect(0, 0, screenWidthPx.coerceAtLeast(1), screenHeightPx.coerceAtLeast(1))
        return !Rect.intersects(bounds, screenRect)
    }

    @androidx.annotation.VisibleForTesting
    internal suspend fun tryAcceptUsingTargetNode(
        targetNode: AccessibilityNodeInfo,
        liveCardBounds: Rect,
        candidateWindows: List<AccessibilityNodeInfo>,
        targetPkg: String,
        screenWidthPx: Int,
        screenHeightPx: Int,
        isOverlayTarget: Boolean,
        allowForegroundBring: Boolean
    ): Boolean {
        var clicked = false
        val maxBtnHeight = maxButtonHeightPx()
        val clickable = findClickableParentWithinCard(targetNode, liveCardBounds)
            ?: if (targetNode.isClickable) {
                val b = Rect()
                targetNode.getBoundsInScreen(b)
                if (b.height() <= maxBtnHeight && (liveCardBounds.isEmpty || b.height() <= liveCardBounds.height() * 0.55f)) {
                    @Suppress("DEPRECATION")
                    AccessibilityNodeInfo.obtain(targetNode)
                } else null
            } else null

        try {
            val isPro = PassManager.isAccessGranted(this)
            val hasAuthoritativeViewId = clickable != null && !clickable.viewIdResourceName.isNullOrBlank()
            val adaptiveGesturePreferred = isPro || (AppSettings.isAdaptiveClickEnabled(this) &&
                SmartOptimizationEngine.shouldPreferDirectGesture(isAdaptiveEnabled = true))

            // Always try native ACTION_CLICK on the clickable node first (reliable on lock screen,
            // HyperOS/MIUI, and full-screen Rapido overlays where dispatchGesture can silently miss).
            if (clickable != null) {
                lastClickAttemptStrategy = if (hasAuthoritativeViewId) {
                    ClickAttemptStrategy.ACTION_CLICK
                } else {
                    ClickAttemptStrategy.COMPOSE_GESTURE
                }
                clicked = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                Log.i(
                    TAG,
                    "executeCardAcceptClick: fresh in-bounds ACTION_CLICK success=$clicked (hasAuthoritativeViewId=$hasAuthoritativeViewId, isPro=$isPro)"
                )
            } else {
                Log.i(TAG, "executeCardAcceptClick: no clickable button widget found within button size constraints")
            }

            if (clickable == null || !hasAuthoritativeViewId) {
                val targetBounds = Rect()
                targetNode.getBoundsInScreen(targetBounds)
                val targetLabel = (targetNode.text?.toString() ?: targetNode.contentDescription?.toString() ?: "").trim()
                val isDirectAcceptLeaf = targetNode.childCount == 0 &&
                    (isAcceptAction(targetLabel) || isRapidoAcceptId(targetNode.viewIdResourceName ?: "")) &&
                    (targetBounds.isEmpty || targetBounds.height() <= maxBtnHeight)
                val targetIsOversized = clickable == null &&
                    !isDirectAcceptLeaf &&
                    isNodeOversizedForCard(targetBounds, liveCardBounds, maxBtnHeight)
                val safeChildAccept = if (targetIsOversized) {
                    findAcceptNodeInBounds(targetNode, liveCardBounds)?.takeUnless { child ->
                        val cb = Rect()
                        child.getBoundsInScreen(cb)
                        isNodeOversizedForCard(cb, liveCardBounds, maxBtnHeight)
                    }
                } else {
                    null
                }

                var skipDuplicateGesture = false
                if (clicked && clickable != null && !hasAuthoritativeViewId && candidateWindows.isNotEmpty() && !isPro && !adaptiveGesturePreferred) {
                    delay(10L)
                    val postComposeRoots = getAllRootWindows()
                    try {
                        skipDuplicateGesture = shouldSkipCoordinateFallbackAfterComposeClick(
                            postComposeRoots = postComposeRoots,
                            liveCardBounds = liveCardBounds
                        )
                    } finally {
                        for (r in postComposeRoots) recycleNode(r)
                    }
                }

                if (!skipDuplicateGesture && (!targetIsOversized || safeChildAccept != null) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    if (allowForegroundBring && !isOverlayTarget && shouldBringTargetToForeground(
                            targetNode = safeChildAccept ?: targetNode,
                            rootWindows = candidateWindows,
                            targetPkg = targetPkg,
                            screenWidthPx = screenWidthPx,
                            screenHeightPx = screenHeightPx
                        )
                    ) {
                        bringTargetAppToForeground()
                        delay(if (isPro) 40L else 100L)
                    }
                    val gestureNode = clickable ?: safeChildAccept ?: targetNode
                    lastClickAttemptStrategy = ClickAttemptStrategy.COMPOSE_GESTURE
                    val gestureDispatched = executeAutoAcceptGesture(gestureNode, randomComposeTapDurationMs())
                    clicked = gestureDispatched || clicked
                    Log.i(TAG, "executeCardAcceptClick: immediate Compose/coordinate gesture success=$gestureDispatched (overall=$clicked)")
                }
                if (safeChildAccept != null) {
                    recycleNode(safeChildAccept)
                }
            } else if (clicked) {
                val verificationDelay = if (isPro) 50L else FREE_MODE_POST_CLICK_VERIFY_DELAY_MS
                delay(verificationDelay)
                val postClickWindows = getAllRootWindows()
                var stillPresent = false
                try {
                    for (postRoot in postClickWindows) {
                        val stillNode = findAcceptNodeInBounds(postRoot, liveCardBounds)
                        if (stillNode != null) {
                            stillPresent = true
                            recycleNode(stillNode)
                            break
                        }
                    }
                    if (!stillPresent) {
                        stillPresent = hasActiveRideOfferOnScreen(postClickWindows, timeoutMs = MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS)
                    }
                } finally {
                    for (postRoot in postClickWindows) {
                        recycleNode(postRoot)
                    }
                }

                if (stillPresent) {
                    Log.w(TAG, "executeCardAcceptClick: card/accept button still on screen after ${verificationDelay}ms despite ACTION_CLICK=true. Falling back to coordinate tap on Accept button node.")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        if (allowForegroundBring && !isOverlayTarget && shouldBringTargetToForeground(
                                targetNode = targetNode,
                                rootWindows = candidateWindows,
                                targetPkg = targetPkg,
                                screenWidthPx = screenWidthPx,
                                screenHeightPx = screenHeightPx
                            )
                        ) {
                            bringTargetAppToForeground()
                            delay(60L)
                        }
                        var gestureDispatched = false
                        lastClickAttemptStrategy = ClickAttemptStrategy.COORDINATE_TAP
                        val freshRoots = getAllRootWindows()
                        try {
                            for (freshRoot in freshRoots) {
                                val freshAccept = findAcceptNodeInBounds(freshRoot, liveCardBounds) ?: continue
                                try {
                                    gestureDispatched = executeAutoAcceptGesture(freshAccept)
                                    if (gestureDispatched) break
                                } finally {
                                    recycleNode(freshAccept)
                                }
                            }
                        } finally {
                            for (freshRoot in freshRoots) {
                                recycleNode(freshRoot)
                            }
                        }
                        if (!gestureDispatched) {
                            gestureDispatched = executeAutoAcceptGesture(targetNode)
                        }
                        clicked = gestureDispatched
                        Log.i(TAG, "executeCardAcceptClick: accept button node coordinate fallback success=$clicked")
                    }
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                if (allowForegroundBring && !isOverlayTarget && shouldBringTargetToForeground(
                        targetNode = targetNode,
                        rootWindows = candidateWindows,
                        targetPkg = targetPkg,
                        screenWidthPx = screenWidthPx,
                        screenHeightPx = screenHeightPx
                    )
                ) {
                    bringTargetAppToForeground()
                    delay(80L)
                }
                lastClickAttemptStrategy = ClickAttemptStrategy.COORDINATE_TAP
                clicked = executeAutoAcceptGesture(targetNode)
                Log.i(TAG, "executeCardAcceptClick: fresh in-bounds gesture success=$clicked")
            }
        } finally {
            if (clickable != null && clickable !== targetNode) {
                recycleNode(clickable)
            }
        }
        return clicked
    }

    @androidx.annotation.VisibleForTesting
    internal fun shouldSkipCoordinateFallbackAfterComposeClick(
        postComposeRoots: List<AccessibilityNodeInfo>,
        liveCardBounds: Rect
    ): Boolean {
        if (postComposeRoots.isEmpty() || !hasActiveRideOfferOnScreen(postComposeRoots)) {
            return true
        }
        if (liveCardBounds.isEmpty) {
            return false
        }
        val cardAcceptStillEnabled = postComposeRoots.any { postRoot ->
            val remainingNode = findAcceptNodeInBounds(postRoot, liveCardBounds)
            if (remainingNode != null) {
                val stillEnabled = remainingNode.isEnabled
                recycleNode(remainingNode)
                stillEnabled
            } else {
                false
            }
        }
        return !cardAcceptStillEnabled
    }

    /**
     * Executes the acceptance click specifically within the card's bounding box and verifies transition
     * to eliminate false-positive acceptance logs and announcements.
     */
    @androidx.annotation.VisibleForTesting
    internal suspend fun executeCardAcceptClick(
        offer: ParsedRideOffer,
        evaluation: RideEvaluation,
        retainedAcceptNode: AccessibilityNodeInfo? = null,
        isSingleOffer: Boolean = false,
        runnerUpOffers: List<Pair<ParsedRideOffer, RideEvaluation>> = emptyList(),
        isFallbackAttempt: Boolean = false
    ) {
        acquireBriefWakeLock(5000L)
        markPendingExecution(true)
        lastProcessTime = SystemClock.elapsedRealtime()
        lastClickAttemptStrategy = ClickAttemptStrategy.ACTION_CLICK

        var clicked = false
        var liveCardBounds = offer.bounds
        var shouldAttemptRunnerUpFallback = false

        try {
            if (!GlobalAdminManager.canExecuteActions(this)) {
                Log.w(TAG, "executeCardAcceptClick blocked: Global kill switch active, clock drift, or user banned.")
                AppSettings.addLog(
                    title = "Auto-Accept Blocked",
                    message = "Click paused: Service offline, clock sync check failed, or account restricted.",
                    severity = LogSeverity.WARNING,
                    evaluation = evaluation
                )
                synchronized(processedOfferIds) { processedOfferIds.remove(offer.id) }
                return
            }
            if (!LicenseManager.hasAnyAutoAcceptCapability()) {
                Log.w(TAG, "executeCardAcceptClick blocked: License loading/expired or AUTO_CLICK locked by Admin.")
                AppSettings.addLog(
                    title = "Auto-Accept Restricted",
                    message = "Click paused: Account verification pending or Auto-Click restricted by Admin.",
                    severity = LogSeverity.WARNING,
                    evaluation = evaluation
                )
                synchronized(processedOfferIds) { processedOfferIds.remove(offer.id) }
                return
            }
            if (!AppSettings.isAutoAcceptEnabled(this) || !AppSettings.isAutoClickEnabled(this)) {
                Log.i(TAG, "executeCardAcceptClick skipped: Auto-Click disabled during delay (Voice-Only TTS mode).")
                synchronized(processedOfferIds) { processedOfferIds.remove(offer.id) }
                return
            }

            val (screenWFloat, screenHFloat) = getScreenDimensionsPx()
            val screenWidthPx = screenWFloat.toInt()
            val screenHeightPx = screenHFloat.toInt()
            val targetPkg = getEffectiveTargetPackage()

            var isOverlayTarget = false
            var hasVisibleTargetWindow = false
            val screenRectFast = Rect(0, 0, screenWidthPx.coerceAtLeast(1), screenHeightPx.coerceAtLeast(1))

            // Fast Path: execute strictly on Dispatchers.Default so refresh(), ACTION_CLICK,
            // and any verification IPC never block the Main thread (UI or floating bubble).
            withContext(Dispatchers.Default) {
                isOverlayTarget = isApplicationOverlayWindow(retainedAcceptNode)
                if (retainedAcceptNode != null) {
                    val refreshedOk = try {
                        retainedAcceptNode.refresh()
                    } catch (_: Exception) {
                        false
                    }
                    if (refreshedOk && retainedAcceptNode.isEnabled) {
                        val refreshedBounds = Rect()
                        retainedAcceptNode.getBoundsInScreen(refreshedBounds)
                        val isWithinCard = liveCardBounds.isEmpty ||
                            (refreshedBounds.centerY() in (liveCardBounds.top - 10)..(liveCardBounds.bottom + 10))
                        val isVisibleOnScreen = !refreshedBounds.isEmpty && Rect.intersects(refreshedBounds, screenRectFast)
                        if (isWithinCard && isVisibleOnScreen) {
                            hasVisibleTargetWindow = true
                            clicked = tryAcceptUsingTargetNode(
                                targetNode = retainedAcceptNode,
                                liveCardBounds = liveCardBounds,
                                candidateWindows = emptyList(),
                                targetPkg = targetPkg,
                                screenWidthPx = screenWidthPx,
                                screenHeightPx = screenHeightPx,
                                isOverlayTarget = isOverlayTarget,
                                allowForegroundBring = false
                            )
                        }
                    }
                }
            }

            // Fallback Path: run full window retrieval + parseCards() on Dispatchers.Default
            // only if the retained-node fast path failed, preventing Main-thread UI/overlay jank.
            if (!clicked) {
                withContext(Dispatchers.Default) {
                    val rootWindows = getAllRootWindows()
                    try {
                        val candidateWindows = rootWindows.filter { !isFloatingWidgetOrBubble(it) }
                        isOverlayTarget = isOverlayTarget || candidateWindows.any { isApplicationOverlayWindow(it) }
                        hasVisibleTargetWindow = candidateWindows.any { (it.packageName?.toString() ?: "") == targetPkg }

                        val liveOffers = if (candidateWindows.isNotEmpty()) {
                            RideOfferParser.parseCards(candidateWindows, screenWidthPx)
                        } else {
                            emptyList()
                        }
                        val matchedLiveOffer = findMatchingLiveOffer(offer, liveOffers)
                        if (matchedLiveOffer != null && !matchedLiveOffer.bounds.isEmpty) {
                            liveCardBounds = matchedLiveOffer.bounds
                        }

                        var liveAcceptButton: AccessibilityNodeInfo? = null
                        try {
                            matchedLiveOffer?.acceptButton?.let { btn ->
                                @Suppress("DEPRECATION")
                                liveAcceptButton = AccessibilityNodeInfo.obtain(btn)
                            }
                        } finally {
                            liveOffers.forEach { it.acceptButton?.let { btn -> recycleNode(btn) } }
                        }

                        val targetAcceptButton = liveAcceptButton
                        if (targetAcceptButton != null) {
                            try {
                                clicked = tryAcceptUsingTargetNode(
                                    targetNode = targetAcceptButton,
                                    liveCardBounds = liveCardBounds,
                                    candidateWindows = candidateWindows,
                                    targetPkg = targetPkg,
                                    screenWidthPx = screenWidthPx,
                                    screenHeightPx = screenHeightPx,
                                    isOverlayTarget = isOverlayTarget,
                                    allowForegroundBring = true
                                )
                            } finally {
                                recycleNode(targetAcceptButton)
                            }
                        }

                        if (!clicked) {
                            for (root in candidateWindows) {
                                val targetNode = findAcceptNodeInBounds(root, liveCardBounds) ?: continue
                                try {
                                    clicked = tryAcceptUsingTargetNode(
                                        targetNode = targetNode,
                                        liveCardBounds = liveCardBounds,
                                        candidateWindows = candidateWindows,
                                        targetPkg = targetPkg,
                                        screenWidthPx = screenWidthPx,
                                        screenHeightPx = screenHeightPx,
                                        isOverlayTarget = isOverlayTarget,
                                        allowForegroundBring = true
                                    )
                                    if (clicked) break
                                } finally {
                                    recycleNode(targetNode)
                                }
                            }
                        }
                    } finally {
                        for (root in rootWindows) {
                            recycleNode(root)
                        }
                    }
                }
            }

            if (!clicked && retainedAcceptNode != null) {
                try {
                    val maxBtnHeight = maxButtonHeightPx()
                    val clickableTarget = findClickableParentWithinCard(retainedAcceptNode, liveCardBounds)
                        ?: if (retainedAcceptNode.isClickable) {
                            val b = Rect()
                            retainedAcceptNode.getBoundsInScreen(b)
                            if (b.height() <= maxBtnHeight && (liveCardBounds.isEmpty || b.height() <= liveCardBounds.height() * 0.45f)) {
                                @Suppress("DEPRECATION")
                                AccessibilityNodeInfo.obtain(retainedAcceptNode)
                            } else null
                        } else null

                    try {
                        val isPro = PassManager.isAccessGranted(this)
                        val hasRetainedAuthoritativeViewId =
                            clickableTarget != null && !clickableTarget.viewIdResourceName.isNullOrBlank()
                        if (clickableTarget != null) {
                            lastClickAttemptStrategy = if (hasRetainedAuthoritativeViewId) {
                                ClickAttemptStrategy.ACTION_CLICK
                            } else {
                                ClickAttemptStrategy.COMPOSE_GESTURE
                            }
                            clicked = clickableTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            Log.i(
                                TAG,
                                "executeCardAcceptClick: fallback retainedAcceptNode click success=$clicked (hasAuthoritativeViewId=$hasRetainedAuthoritativeViewId, isPro=$isPro)"
                            )
                        }
                        if (clickableTarget == null || !hasRetainedAuthoritativeViewId) {
                            val rBounds = Rect()
                            retainedAcceptNode.getBoundsInScreen(rBounds)
                            val retainedOversized = clickableTarget == null &&
                                isNodeOversizedForCard(rBounds, liveCardBounds, maxBtnHeight)
                            if (!retainedOversized && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                val gestureNode = clickableTarget ?: retainedAcceptNode
                                lastClickAttemptStrategy = ClickAttemptStrategy.COMPOSE_GESTURE
                                val gestureDispatched = executeAutoAcceptGesture(gestureNode, randomComposeTapDurationMs())
                                clicked = gestureDispatched || clicked
                            }
                        } else if (clicked) {
                            val verificationDelay = if (isPro) 50L else FREE_MODE_POST_CLICK_VERIFY_DELAY_MS
                            delay(verificationDelay)
                            val postClickWindows = getAllRootWindows()
                            var stillPresent = false
                            try {
                                for (postRoot in postClickWindows) {
                                    val stillNode = findAcceptNodeInBounds(postRoot, liveCardBounds)
                                    if (stillNode != null) {
                                        stillPresent = true
                                        recycleNode(stillNode)
                                        break
                                    }
                                }
                                if (!stillPresent) {
                                    stillPresent = hasActiveRideOfferOnScreen(postClickWindows, timeoutMs = MAX_HOT_EVENT_TRAVERSAL_TIMEOUT_MS)
                                }
                            } finally {
                                for (postRoot in postClickWindows) {
                                    recycleNode(postRoot)
                                }
                            }
                            if (stillPresent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                Log.w(TAG, "executeCardAcceptClick: retainedAcceptNode still on screen after ${verificationDelay}ms. Dispatching coordinate tap on retainedAcceptNode.")
                                lastClickAttemptStrategy = ClickAttemptStrategy.COORDINATE_TAP
                                clicked = executeAutoAcceptGesture(retainedAcceptNode)
                            }
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                            lastClickAttemptStrategy = ClickAttemptStrategy.COORDINATE_TAP
                            clicked = executeAutoAcceptGesture(retainedAcceptNode)
                        }
                    } finally {
                        if (clickableTarget != null && clickableTarget !== retainedAcceptNode) {
                            recycleNode(clickableTarget)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "executeCardAcceptClick: fallback retainedAcceptNode click failed", e)
                }
            }

            if (!clicked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && !liveCardBounds.isEmpty) {
                val (screenWidth, screenHeight) = getScreenDimensionsPx()
                val rawTapX = liveCardBounds.right - (liveCardBounds.width() * 0.35f)
                val rawTapY = liveCardBounds.bottom - (liveCardBounds.height() * 0.12f)
                val tapX = rawTapX.coerceIn(liveCardBounds.left.toFloat(), (liveCardBounds.right - 1).toFloat())
                    .coerceIn(0f, screenWidth - 1f)
                val tapY = rawTapY.coerceIn(liveCardBounds.top.toFloat(), (liveCardBounds.bottom - 1).toFloat())
                    .coerceIn(0f, screenHeight - 1f)

                val screenRect = Rect(0, 0, screenWidth.toInt().coerceAtLeast(1), screenHeight.toInt().coerceAtLeast(1))
                val cardOnScreen = Rect.intersects(liveCardBounds, screenRect)
                if (!isOverlayTarget && (!hasVisibleTargetWindow || !cardOnScreen)) {
                    bringTargetAppToForeground()
                    delay(80L)
                }
                lastClickAttemptStrategy = ClickAttemptStrategy.COORDINATE_TAP
                clicked = dispatchTapAtCoordinates(tapX, tapY, liveCardBounds)
                Log.i(TAG, "executeCardAcceptClick: coordinate fallback tap at ($tapX, $tapY) success=$clicked")
            }

            val adaptiveEnabled = AppSettings.isAdaptiveClickEnabled(this)
            if (clicked) {
                broadcastLog("Accept clicked. Verifying order confirmation with Rapido...")
                val result = verifyAcceptanceTransition(offer, evaluation, liveCardBounds)
                SmartOptimizationEngine.recordClickAttempt(
                    context = this,
                    strategyUsed = lastClickAttemptStrategy,
                    acceptanceState = result,
                    clicked = true,
                    fare = offer.totalFare ?: evaluation.totalCurrency,
                    pickupKm = offer.pickupDistanceKm,
                    dropKm = offer.dropDistanceKm,
                    isAdaptiveEnabled = adaptiveEnabled
                )

                when (result) {
                    AcceptanceState.CONFIRMED_ACCEPTED -> {
                        lastProcessTime = SystemClock.elapsedRealtime() + COOLDOWN_MS
                        val fare = offer.totalFare ?: evaluation.totalCurrency ?: 0.0
                        if (fare > 0) {
                            AppSettings.updateLastAcceptedFare(this, fare)
                        }
                        AppSettings.addLog(
                            title = "Order Confirmed Accepted!",
                            message = "Order #₹${fare.toInt()} verified and confirmed accepted! Trip active. Cooldown active (2000ms).",
                            severity = LogSeverity.CLICK_EXECUTED,
                            evaluation = evaluation
                        )
                        broadcastLog("Order Confirmed Accepted! Fare ₹${fare.toInt()}")
                        announceRideAccepted(
                            evaluation.totalCurrency,
                            evaluation.distanceKm,
                            offerKey = TTSManager.getOfferDeduplicationKey(offer)
                        )
                    }
                    AcceptanceState.REJECTED_OR_TAKEN -> {
                        lastProcessTime = SystemClock.elapsedRealtime()
                        shouldAttemptRunnerUpFallback = !isFallbackAttempt && runnerUpOffers.isNotEmpty()
                        AppSettings.addLog(
                            title = "Order Missed / Already Taken",
                            message = "Accept click was dispatched for ₹${offer.totalFare?.toInt()}, but order was taken by another captain or expired.${if (shouldAttemptRunnerUpFallback) " Trying next best order..." else ""}",
                            severity = LogSeverity.WARNING,
                            evaluation = evaluation
                        )
                        broadcastLog("Order missed: Taken/expired.${if (shouldAttemptRunnerUpFallback) " Switching to next best order..." else ""}")
                    }
                    AcceptanceState.STALLED_OR_TIMED_OUT -> {
                        lastProcessTime = SystemClock.elapsedRealtime()
                        shouldAttemptRunnerUpFallback = !isFallbackAttempt && runnerUpOffers.isNotEmpty()
                        synchronized(processedOfferIds) {
                            processedOfferIds.remove(offer.id)
                        }
                        AppSettings.addLog(
                            title = "Order Acceptance Stalled",
                            message = "Accept button was clicked, but order screen did not transition. Removed from processedOfferIds for retry.",
                            severity = LogSeverity.WARNING,
                            evaluation = evaluation
                        )
                        broadcastLog("Order acceptance stalled / not responded.")
                    }
                }
            } else {
                SmartOptimizationEngine.recordClickAttempt(
                    context = this,
                    strategyUsed = lastClickAttemptStrategy,
                    acceptanceState = null,
                    clicked = false,
                    fare = offer.totalFare,
                    pickupKm = offer.pickupDistanceKm,
                    dropKm = offer.dropDistanceKm,
                    isAdaptiveEnabled = adaptiveEnabled
                )
                lastProcessTime = SystemClock.elapsedRealtime()
                shouldAttemptRunnerUpFallback = !isFallbackAttempt && runnerUpOffers.isNotEmpty()
                synchronized(processedOfferIds) {
                    processedOfferIds.remove(offer.id)
                }
                AppSettings.addLog(
                    title = "Click Attempt Failed",
                    message = "Accept button could not be clicked within card boundaries.${if (shouldAttemptRunnerUpFallback) " Trying backup order..." else ""}",
                    severity = LogSeverity.WARNING,
                    evaluation = evaluation
                )
                broadcastLog("Accept button could not be clicked.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error executing card accept click", e)
            lastProcessTime = SystemClock.elapsedRealtime()
            synchronized(processedOfferIds) {
                processedOfferIds.remove(offer.id)
            }
        } finally {
            recycleNode(retainedAcceptNode)
            markPendingExecution(false)
            releaseWakeLock()
        }

        // Instant Multi-Order Runner-Up Fallback: if #1 was taken/failed and another valid card is live on screen,
        // execute it immediately without waiting for the next accessibility event!
        if (shouldAttemptRunnerUpFallback && isServiceRunning) {
            attemptRunnerUpFallback(runnerUpOffers)
        }
    }

    @androidx.annotation.VisibleForTesting
    internal suspend fun attemptRunnerUpFallback(runnerUpOffers: List<Pair<ParsedRideOffer, RideEvaluation>>) {
        if (runnerUpOffers.isEmpty() || !isServiceRunning) return
        if (!AppSettings.isAutoAcceptEnabled(this) ||
            !AppSettings.isAutoClickEnabled(this) ||
            !GlobalAdminManager.canExecuteActions(this) ||
            !LicenseManager.hasAnyAutoAcceptCapability()
        ) {
            return
        }

        val rootWindows = getAllRootWindows()
        var chosenLiveOffer: ParsedRideOffer? = null
        var chosenEval: RideEvaluation? = null
        var chosenBtnCopy: AccessibilityNodeInfo? = null
        try {
            val candidateWindows = rootWindows.filter { !isFloatingWidgetOrBubble(it) }
            if (candidateWindows.isEmpty()) return
            val screenWidthPx = getScreenDimensionsPx().first.toInt()
            val liveOffers = RideOfferParser.parseCards(candidateWindows, screenWidthPx)
            try {
                for ((runnerOffer, runnerEval) in runnerUpOffers) {
                    val liveMatch = findMatchingLiveOffer(runnerOffer, liveOffers) ?: continue
                    val alreadyProcessed = synchronized(processedOfferIds) {
                        processedOfferIds.contains(liveMatch.id) || processedOfferIds.contains(runnerOffer.id)
                    }
                    if (alreadyProcessed) continue
                    chosenLiveOffer = liveMatch
                    chosenEval = runnerEval
                    chosenBtnCopy = liveMatch.acceptButton?.let {
                        try {
                            @Suppress("DEPRECATION")
                            AccessibilityNodeInfo.obtain(it)
                        } catch (_: Exception) {
                            null
                        }
                    }
                    break
                }
            } finally {
                liveOffers.forEach { it.acceptButton?.let { btn -> recycleNode(btn) } }
            }
        } finally {
            for (r in rootWindows) recycleNode(r)
        }

        val fallbackOffer = chosenLiveOffer ?: return
        val fallbackEval = chosenEval ?: return
        synchronized(processedOfferIds) {
            if (processedOfferIds.size >= maxProcessedHistory) {
                processedOfferIds.remove(processedOfferIds.iterator().next())
            }
            processedOfferIds.add(fallbackOffer.id)
        }
        AppSettings.addLog(
            title = "Multi-Order Backup Executing",
            message = "Switching to runner-up order ₹${fallbackOffer.totalFare?.toInt() ?: 0} immediately...",
            severity = LogSeverity.MATCH_ACCEPTED,
            evaluation = fallbackEval
        )
        executeCardAcceptClick(
            offer = fallbackOffer,
            evaluation = fallbackEval,
            retainedAcceptNode = chosenBtnCopy,
            isSingleOffer = false,
            runnerUpOffers = emptyList(),
            isFallbackAttempt = true
        )
    }

    private fun hasAcceptButtonInBounds(rootWindows: List<AccessibilityNodeInfo>, cardBounds: Rect): Boolean {
        if (cardBounds.isEmpty) return false
        for (root in rootWindows) {
            val node = findAcceptNodeInBounds(root, cardBounds)
            if (node != null) {
                recycleNode(node)
                return true
            }
        }
        return false
    }

    /**
     * Polls active screen state for up to 2.4 seconds after an accept click to verify transition.
     * Supports multi-order screens by tracking whether the SPECIFIC clicked card disappeared
     * instead of treating unrelated remaining cards as a stall.
     */
    @androidx.annotation.VisibleForTesting
    internal suspend fun verifyAcceptanceTransition(
        offer: ParsedRideOffer,
        evaluation: RideEvaluation,
        cardBounds: Rect
    ): AcceptanceState = withContext(Dispatchers.Default) {
        acquireBriefWakeLock(3500L)
        val startTime = SystemClock.elapsedRealtime()
        val timeoutMs = 2400L
        val pollIntervalMs = 200L
        val maxPolls = (timeoutMs / pollIntervalMs).toInt().coerceAtLeast(1)
        val screenWidthPx = getScreenDimensionsPx().first.toInt()

        delay(pollIntervalMs)
        var pollIndex = 1

        while (pollIndex < maxPolls &&
            (SystemClock.elapsedRealtime() - startTime) < timeoutMs &&
            isServiceRunning
        ) {
            val elapsed = maxOf(SystemClock.elapsedRealtime() - startTime, pollIndex * pollIntervalMs)
            val rootWindows = getAllRootWindows()
            try {
                if (hasRejectionOrMissedIndicators(rootWindows)) {
                    Log.w(TAG, "verifyAcceptanceTransition: detected rejection/expired toast on screen.")
                    return@withContext AcceptanceState.REJECTED_OR_TAKEN
                }

                if (hasActiveTripIndicators(rootWindows)) {
                    Log.i(TAG, "verifyAcceptanceTransition: active trip transition confirmed (OTP/Start Ride/Navigate detected).")
                    return@withContext AcceptanceState.CONFIRMED_ACCEPTED
                }

                // Multi-order fast check: if after >=600ms other cards remain live on screen
                // while OUR clicked card cleanly vanished, return immediately instead of waiting full timeout.
                if (elapsed >= 600L && !cardBounds.isEmpty) {
                    val liveOffers = RideOfferParser.parseCards(rootWindows, screenWidthPx)
                    val ourCardStillLive = findMatchingLiveOffer(offer, liveOffers) != null ||
                        hasAcceptButtonInBounds(rootWindows, cardBounds)
                    liveOffers.forEach { it.acceptButton?.let { btn -> recycleNode(btn) } }
                    if (liveOffers.isNotEmpty() && !ourCardStillLive) {
                        Log.w(TAG, "verifyAcceptanceTransition: multi-order card ₹${offer.totalFare?.toInt()} vanished cleanly while ${liveOffers.size} other card(s) remain.")
                        return@withContext AcceptanceState.REJECTED_OR_TAKEN
                    }
                }
            } finally {
                for (root in rootWindows) {
                    recycleNode(root)
                }
            }

            pollIndex++
            delay(pollIntervalMs)
        }

        val finalWindows = getAllRootWindows()
        try {
            if (hasRejectionOrMissedIndicators(finalWindows)) {
                return@withContext AcceptanceState.REJECTED_OR_TAKEN
            }
            if (hasActiveTripIndicators(finalWindows)) {
                Log.i(TAG, "verifyAcceptanceTransition: active trip transition confirmed on final check.")
                return@withContext AcceptanceState.CONFIRMED_ACCEPTED
            }
            if (!cardBounds.isEmpty) {
                val finalLiveOffers = RideOfferParser.parseCards(finalWindows, screenWidthPx)
                val ourCardStillPresent = findMatchingLiveOffer(offer, finalLiveOffers) != null ||
                    hasAcceptButtonInBounds(finalWindows, cardBounds)
                finalLiveOffers.forEach { it.acceptButton?.let { btn -> recycleNode(btn) } }
                if (!ourCardStillPresent) {
                    if (finalLiveOffers.isNotEmpty()) {
                        Log.w(TAG, "verifyAcceptanceTransition: target card disappeared cleanly while other cards remain.")
                        return@withContext AcceptanceState.REJECTED_OR_TAKEN
                    } else {
                        Log.w(TAG, "verifyAcceptanceTransition: target card disappeared without OTP/Start Ride/Navigate indicator. Marking STALLED_OR_TIMED_OUT to avoid false accept log.")
                        return@withContext AcceptanceState.STALLED_OR_TIMED_OUT
                    }
                }
            } else {
                val stillHasOffer = hasActiveRideOfferOnScreen(finalWindows)
                if (!stillHasOffer) {
                    Log.w(TAG, "verifyAcceptanceTransition: offer card disappeared without OTP/Start Ride/Navigate indicator. Marking STALLED_OR_TIMED_OUT to avoid false accept log.")
                    return@withContext AcceptanceState.STALLED_OR_TIMED_OUT
                }
            }
        } finally {
            for (root in finalWindows) {
                recycleNode(root)
            }
        }

        Log.w(TAG, "verifyAcceptanceTransition: offer card still present on screen after timeout. Accept failed.")
        return@withContext AcceptanceState.STALLED_OR_TIMED_OUT
    }

    @androidx.annotation.VisibleForTesting
    internal fun hasRejectionOrMissedIndicators(rootWindows: List<AccessibilityNodeInfo>): Boolean {
        for (root in rootWindows) {
            if (scanTreeForTextPatterns(root, REJECTION_INDICATORS_REGEX)) {
                return true
            }
        }
        return false
    }

    @androidx.annotation.VisibleForTesting
    internal fun hasActiveTripIndicators(rootWindows: List<AccessibilityNodeInfo>): Boolean {
        for (root in rootWindows) {
            if (scanTreeForTextPatterns(root, ACTIVE_TRIP_INDICATORS_REGEX)) {
                return true
            }
        }
        return false
    }

    private fun scanTreeForTextPatterns(node: AccessibilityNodeInfo, regex: Regex): Boolean {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        @Suppress("DEPRECATION")
        queue.add(Pair(AccessibilityNodeInfo.obtain(node), 0))
        val startTime = SystemClock.elapsedRealtime()

        while (queue.isNotEmpty()) {
            if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                while (queue.isNotEmpty()) recycleNode(queue.removeFirst().first)
                break
            }
            val (curr, depth) = queue.removeFirst()
            val text = curr.text?.toString() ?: ""
            val desc = curr.contentDescription?.toString() ?: ""
            val viewId = curr.viewIdResourceName ?: ""

            if (regex.containsMatchIn(text) || regex.containsMatchIn(desc) || regex.containsMatchIn(viewId)) {
                recycleNode(curr)
                while (queue.isNotEmpty()) recycleNode(queue.removeFirst().first)
                return true
            }

            if (depth < MAX_TRAVERSAL_DEPTH) {
                val count = curr.childCount
                for (i in 0 until count) {
                    val child = curr.getChild(i) ?: continue
                    queue.add(Pair(child, depth + 1))
                }
            }
            recycleNode(curr)
        }
        return false
    }

    /**
     * Finds an actionable accept node strictly located inside the provided screen bounding box.
     * Enforces depth-limiting (<= 12) and strict timeout (< 50ms) to prevent ANRs on heavily nested layouts.
     */
    fun findAcceptNodeInBounds(root: AccessibilityNodeInfo, bounds: Rect): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        @Suppress("DEPRECATION")
        queue.add(Pair(AccessibilityNodeInfo.obtain(root), 0))

        val startTime = SystemClock.elapsedRealtime()
        try {
            while (queue.isNotEmpty()) {
                if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                    break
                }

                val (node, depth) = queue.removeFirst()
                var keepNode = false
                try {
                    val text = node.text?.toString() ?: ""
                    val desc = node.contentDescription?.toString() ?: ""
                    val viewId = node.viewIdResourceName ?: ""

                    if (isAcceptAction(text) || isAcceptAction(desc) || isRapidoAcceptId(viewId)) {
                        val nodeBounds = Rect()
                        node.getBoundsInScreen(nodeBounds)

                        // Verify node bounds lie inside card bounds (or handle async 0,0,0,0 nodeBounds gracefully if actionable)
                        val isInBounds = !nodeBounds.isEmpty && (
                            bounds.contains(nodeBounds.centerX(), nodeBounds.centerY()) ||
                                (nodeBounds.top >= bounds.top - 20 && nodeBounds.bottom <= bounds.bottom + 20)
                            )

                        if ((isInBounds || nodeBounds.isEmpty) && isActionableNodeOrChild(node)) {
                            keepNode = true
                            return node
                        }
                    }

                    if (depth < MAX_TRAVERSAL_DEPTH) {
                        val childCount = node.childCount
                        for (i in 0 until childCount) {
                            if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                                break
                            }
                            val child = node.getChild(i) ?: continue
                            queue.add(Pair(child, depth + 1))
                        }
                    }
                } finally {
                    if (!keepNode) {
                        recycleNode(node)
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst().first)
            }
        }
        return null
    }

    /**
     * Walks upward from [event]'s source node to its window root when OEMs (e.g., Xiaomi HyperOS / Android 11-16)
     * omit floating TYPE_APPLICATION_OVERLAY popups from AccessibilityService.windows while another app is foreground.
     */
    @androidx.annotation.VisibleForTesting
    internal fun extractTargetRootFromEventSource(
        event: AccessibilityEvent,
        targetPkg: String
    ): AccessibilityNodeInfo? {
        val source = getEventSourceNode(event) ?: return null
        var current: AccessibilityNodeInfo = source
        var depth = 0
        try {
            while (depth < 30) {
                val parent = try {
                    current.parent
                } catch (_: Exception) {
                    null
                } ?: break
                if (parent === current) break
                recycleNode(current)
                current = parent
                depth++
            }
            val rootPkg = current.packageName?.toString() ?: ""
            val eventPkg = event.packageName?.toString() ?: ""
            val matchesTarget = rootPkg == targetPkg || (rootPkg.isEmpty() && eventPkg == targetPkg)
            if (!matchesTarget) {
                recycleNode(current)
                return null
            }
            return current
        } catch (e: Exception) {
            recycleNode(current)
            Log.w(TAG, "Error walking event.source parent chain: ${e.message}")
            return null
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun getAllRootWindowsWithEventFallback(fallbackEventRoot: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        val roots = getAllRootWindows().toMutableList()
        if (fallbackEventRoot == null) return roots

        val alreadyPresent = roots.any { existing ->
            !isFloatingWidgetOrBubble(existing) &&
                ((fallbackEventRoot.windowId != -1 && existing.windowId == fallbackEventRoot.windowId) ||
                    existing == fallbackEventRoot)
        }
        if (!alreadyPresent) {
            try {
                @Suppress("DEPRECATION")
                roots.add(AccessibilityNodeInfo.obtain(fallbackEventRoot))
            } catch (_: Exception) {
            }
        }
        return roots
    }

    /**
     * Traversal logic that checks rootInActiveWindow, windows (API 21+), and windowsOnAllDisplays (API 30+)
     * to capture floating dialogs and TYPE_APPLICATION_OVERLAY popups over other apps.
     */
    open fun getAllRootWindows(): List<AccessibilityNodeInfo> {
        val rootList = mutableListOf<AccessibilityNodeInfo>()
        val seenWindowIds = mutableSetOf<Int>()

        val targetPkg = getEffectiveTargetPackage()
        val ownPkg = try {
            packageName ?: ""
        } catch (_: Exception) {
            ""
        }

        // 1. Check primary active window root (strictly ignore own app and non-target packages)
        val activeRoot = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        }
        if (activeRoot != null) {
            val rootPkg = activeRoot.packageName?.toString() ?: ""
            if ((ownPkg.isNotEmpty() && rootPkg == ownPkg) || (rootPkg.isNotEmpty() && rootPkg != targetPkg)) {
                recycleNode(activeRoot)
            } else {
                rootList.add(activeRoot)
                seenWindowIds.add(activeRoot.windowId)
            }
        }

        // 2. Multi-Window & Overlay Support: loop through windows for system overlays and dialogs (API 21+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                val currentWindows = windows ?: emptyList()
                for (window in currentWindows) {
                    try {
                        val windowId = window.id
                        if (seenWindowIds.contains(windowId)) {
                            continue
                        }
                        val windowRoot = window.root ?: continue
                        val winPkg = windowRoot.packageName?.toString() ?: ""
                        if ((ownPkg.isNotEmpty() && winPkg == ownPkg) || (winPkg.isNotEmpty() && winPkg != targetPkg)) {
                            recycleNode(windowRoot)
                            continue
                        }
                        rootList.add(windowRoot)
                        seenWindowIds.add(windowId)
                    } finally {
                        @Suppress("DEPRECATION")
                        try {
                            window.recycle()
                        } catch (_: Exception) {
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error traversing multi-window hierarchy", e)
            }
        }

        // 3. Multi-Display / Secondary Layer Overlay Fallback (API 30+):
        // Only invoke expensive windowsOnAllDisplays IPC when no target windows were found above.
        if (rootList.isEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val displayWindowsMap = windowsOnAllDisplays
                for (i in 0 until displayWindowsMap.size()) {
                    val displayWindows = displayWindowsMap.valueAt(i) ?: continue
                    for (window in displayWindows) {
                        try {
                            val windowId = window.id
                            if (seenWindowIds.contains(windowId)) {
                                continue
                            }
                            val windowRoot = window.root ?: continue
                            val winPkg = windowRoot.packageName?.toString() ?: ""
                            if ((ownPkg.isNotEmpty() && winPkg == ownPkg) || (winPkg.isNotEmpty() && winPkg != targetPkg)) {
                                recycleNode(windowRoot)
                                continue
                            }
                            rootList.add(windowRoot)
                            seenWindowIds.add(windowId)
                        } finally {
                            @Suppress("DEPRECATION")
                            try {
                                window.recycle()
                            } catch (_: Exception) {
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error traversing windowsOnAllDisplays hierarchy", e)
            }
        }

        return rootList
    }

    /**
     * Recursive Depth-First Search (DFS) function that traverses the AccessibilityNodeInfo hierarchy.
     * Retrieves text from both node.text and node.contentDescription fields.
     */
    fun extractAllText(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val sb = StringBuilder()
        val startTime = SystemClock.elapsedRealtime()
        val timeoutMs = 150L

        fun dfs(current: AccessibilityNodeInfo?, depth: Int) {
            if (current == null || depth > 50) return
            if (SystemClock.elapsedRealtime() - startTime > timeoutMs) {
                Log.w(TAG, "extractAllText: DFS traversal timeout budget reached ($timeoutMs ms).")
                return
            }

            val text = current.text
            if (!text.isNullOrBlank()) {
                val cleanText = text.toString().trim()
                if (cleanText.isNotEmpty()) {
                    sb.append(cleanText).append(" ")
                }
            }

            val desc = current.contentDescription
            if (!desc.isNullOrBlank()) {
                val cleanDesc = desc.toString().trim()
                if (cleanDesc.isNotEmpty() && !cleanDesc.equals(text?.toString()?.trim(), ignoreCase = true)) {
                    sb.append(cleanDesc).append(" ")
                }
            }

            val childCount = current.childCount
            for (i in 0 until childCount) {
                val child = current.getChild(i) ?: continue
                try {
                    dfs(child, depth + 1)
                } finally {
                    recycleNode(child)
                }
            }
        }

        dfs(node, 0)
        return sb.toString().trim()
    }

    /**
     * Traverses all active and overlay windows, extracting and aggregating all text.
     */
    fun extractAllTextFromAllWindows(): String {
        val rootWindows = getAllRootWindows()
        val sb = StringBuilder()
        try {
            for (root in rootWindows) {
                val windowText = extractAllText(root)
                if (windowText.isNotEmpty()) {
                    sb.append(windowText).append(" ")
                }
            }
        } finally {
            for (root in rootWindows) {
                recycleNode(root)
            }
        }
        return sb.toString().trim()
    }

    /**
     * Searches for specific UI target labels and executes click on nearest clickable container.
     */
    suspend fun executeAssistiveClick(
        root: AccessibilityNodeInfo? = null,
        targetLabels: List<String> = listOf("Confirm", "Accept", "Select", "Auto Accept")
    ): Boolean {
        val rootsToSearch = if (root != null) {
            listOf(root)
        } else {
            getAllRootWindows()
        }

        var executed = false
        val shouldRecycleRoots = (root == null)

        try {
            for (r in rootsToSearch) {
                val targetNode = findTargetActionNode(r, targetLabels) ?: continue
                try {
                    val clickableNode = findClickableParentOrSelf(targetNode)
                    if (clickableNode != null) {
                        executed = clickableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        recycleNode(clickableNode)
                        if (executed) break
                    }

                    if (!executed && targetNode.isClickable) {
                        executed = targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        if (executed) break
                    }

                    if (!executed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        executed = dispatchTapGesture(targetNode)
                        if (executed) break
                    }
                } finally {
                    recycleNode(targetNode)
                }
            }
        } finally {
            if (shouldRecycleRoots) {
                for (r in rootsToSearch) {
                    recycleNode(r)
                }
            }
        }

        return executed
    }

    fun findTargetActionNode(root: AccessibilityNodeInfo, targetLabels: List<String>): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        @Suppress("DEPRECATION")
        queue.add(Pair(AccessibilityNodeInfo.obtain(root), 0))

        val startTime = SystemClock.elapsedRealtime()
        try {
            while (queue.isNotEmpty()) {
                if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                    break
                }

                val (node, depth) = queue.removeFirst()
                var keepNode = false
                try {
                    val text = node.text?.toString() ?: ""
                    val desc = node.contentDescription?.toString() ?: ""

                    val matchesLabel = targetLabels.any { label ->
                        text.equals(label, ignoreCase = true) ||
                            desc.equals(label, ignoreCase = true) ||
                            text.contains(label, ignoreCase = true) ||
                            desc.contains(label, ignoreCase = true)
                    }

                    if (matchesLabel && isActionableNodeOrChild(node)) {
                        keepNode = true
                        return node
                    }

                    if (depth < MAX_TRAVERSAL_DEPTH) {
                        val childCount = node.childCount
                        for (i in 0 until childCount) {
                            if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                                break
                            }
                            val child = node.getChild(i)
                            if (child != null) {
                                queue.add(Pair(child, depth + 1))
                            }
                        }
                    }
                } finally {
                    if (!keepNode) {
                        recycleNode(node)
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst().first)
            }
        }
        return null
    }

    /**
     * Bounds-targeted gesture execution for Accept nodes.
     * Enforces GlobalAdminManager kill-switch, LicenseManager access, Auto-Click enabled check,
     * and gracefully handles async (0,0,0,0) node bounds before calling dispatchGesture().
     */
    open suspend fun executeAutoAcceptGesture(node: AccessibilityNodeInfo): Boolean {
        return executeAutoAcceptGesture(node, null)
    }

    open suspend fun executeAutoAcceptGesture(node: AccessibilityNodeInfo, strokeDurationMs: Long?): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return false
        }
        if (!GlobalAdminManager.canExecuteActions(this)) {
            Log.w(TAG, "executeAutoAcceptGesture blocked: Global kill switch active or user banned.")
            return false
        }
        if (!LicenseManager.hasAnyAutoAcceptCapability()) {
            Log.w(TAG, "executeAutoAcceptGesture blocked: License expired or no filter/feature unlocked.")
            return false
        }
        if (!AppSettings.isAutoAcceptEnabled(this) || !AppSettings.isAutoClickEnabled(this)) {
            Log.i(TAG, "executeAutoAcceptGesture skipped: Auto-Click disabled (Voice-Only TTS fallback).")
            return false
        }

        return try {
            val rect = Rect()
            node.getBoundsInScreen(rect)

            // Handle async UI rendering where leaf node bounds may still be (0,0,0,0)
            if (rect.isEmpty || rect.width() <= 0 || rect.height() <= 0) {
                val clickableParent = findClickableParentOrSelf(node)
                if (clickableParent != null) {
                    try {
                        clickableParent.getBoundsInScreen(rect)
                    } finally {
                        if (clickableParent !== node) {
                            recycleNode(clickableParent)
                        }
                    }
                }
            }

            if (rect.isEmpty || rect.width() <= 0 || rect.height() <= 0) {
                Log.w(TAG, "executeAutoAcceptGesture aborted: target node bounds still (0,0,0,0) during async render.")
                return false
            }

            val (screenWidth, screenHeight) = getScreenDimensionsPx()
            val centerX = rect.centerX().toFloat().coerceIn(0f, (screenWidth - 1f).coerceAtLeast(0f))
            val centerY = rect.centerY().toFloat().coerceAtLeast(0f).coerceIn(0f, (screenHeight - 1f).coerceAtLeast(0f))

            dispatchTapAtCoordinates(centerX, centerY, rect, strokeDurationMs)
        } catch (e: Exception) {
            Log.e(TAG, "Error in executeAutoAcceptGesture", e)
            false
        }
    }

    suspend fun dispatchTapGesture(node: AccessibilityNodeInfo): Boolean {
        return executeAutoAcceptGesture(node)
    }

    @androidx.annotation.VisibleForTesting
    internal suspend fun dispatchTapAtCoordinates(
        x: Float,
        y: Float,
        bounds: Rect? = null,
        strokeDurationMs: Long? = null
    ): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        if (!GlobalAdminManager.canExecuteActions(this)) {
            Log.w(TAG, "dispatchTapAtCoordinates blocked: Service offline or user is banned.")
            return false
        }
        if (!LicenseManager.hasAnyAutoAcceptCapability()) {
            Log.w(TAG, "dispatchTapAtCoordinates blocked: License expired or locked.")
            return false
        }
        if (!AppSettings.isAutoAcceptEnabled(this) || !AppSettings.isAutoClickEnabled(this)) {
            Log.i(TAG, "dispatchTapAtCoordinates skipped: Auto-Click disabled.")
            return false
        }

        // Guard against rapid-fire infinite loops while permitting fast Pro Mode transitions & retries
        val now = SystemClock.uptimeMillis()
        val elapsed = now - lastCoordinateTapTime
        if (elapsed in 0L until MIN_COORDINATE_TAP_INTERVAL_MS) {
            Log.w(TAG, "dispatchTapAtCoordinates rate-limited: only ${elapsed}ms elapsed since last tap (min: ${MIN_COORDINATE_TAP_INTERVAL_MS}ms). Screen-tapping spam prevented.")
            return false
        }

        val (screenWidth, screenHeight) = getScreenDimensionsPx()
        val overlayBounds = FloatingOverlayService.getCurrentOverlayBoundsOnScreen()
        val (safeX, safeY) = computeOverlaySafeTapCoordinates(
            x = x,
            y = y,
            bounds = bounds,
            overlayBounds = overlayBounds,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
        val (jitteredX, jitteredY) = computeJitteredTapCoordinates(
            x = safeX,
            y = safeY,
            bounds = bounds,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
        val (tapX, tapY) = if (overlayBounds != null && !overlayBounds.isEmpty &&
            Rect(
                overlayBounds.left - 14,
                overlayBounds.top - 14,
                overlayBounds.right + 14,
                overlayBounds.bottom + 14
            ).contains(kotlin.math.round(jitteredX).toInt(), kotlin.math.round(jitteredY).toInt())
        ) {
            // Do not allow random jitter to push a HUD-clear point back under the overlay circle
            safeX to safeY
        } else {
            jitteredX to jitteredY
        }
        val tapDurationMs = strokeDurationMs ?: randomTapDurationMs()

        // Only make the floating overlay untouchable when the synthesized tap actually overlaps it.
        // Avoids unnecessary updateViewLayout() IPC + touch freeze on every normal order click.
        val isOverlayActive = FloatingOverlayService.isServiceRunning || overlayBounds != null
        val overlapsOverlay = overlayBounds != null && !overlayBounds.isEmpty &&
            Rect(
                overlayBounds.left - 14,
                overlayBounds.top - 14,
                overlayBounds.right + 14,
                overlayBounds.bottom + 14
            ).contains(kotlin.math.round(tapX).toInt(), kotlin.math.round(tapY).toInt())
        val shouldBypassOverlay = isOverlayActive && overlapsOverlay
        var toggledUntouchable = false
        if (shouldBypassOverlay) {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                FloatingOverlayService.setTemporarilyUntouchable(true)
            } else {
                withContext(Dispatchers.Main) {
                    FloatingOverlayService.setTemporarilyUntouchable(true)
                }
            }
            toggledUntouchable = true
            delay(15L)
        }

        return try {
            val gestureResult = withTimeoutOrNull(1500L) {
                suspendCancellableCoroutine { continuation ->
                    continuation.invokeOnCancellation {
                        if (toggledUntouchable) {
                            FloatingOverlayService.setTemporarilyUntouchable(false)
                        }
                    }
                    try {
                        // Use a 1px non-degenerate path (well within Android touchSlop) so MIUI/HyperOS
                        // and Jetpack Compose pointerInput reliably register the synthesized tap.
                        val endX = (tapX + 1f).coerceAtMost((screenWidth - 1f).coerceAtLeast(0f))
                        val clickPath = Path().apply {
                            moveTo(tapX, tapY)
                            lineTo(endX, tapY)
                        }
                        val stroke = GestureDescription.StrokeDescription(clickPath, 0L, tapDurationMs)
                        val gesture = GestureDescription.Builder().addStroke(stroke).build()

                        val dispatched = dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                super.onCompleted(gestureDescription)
                                Log.d(TAG, "dispatchTapAtCoordinates completed at ($tapX, $tapY) duration=${tapDurationMs}ms")
                                if (continuation.isActive) {
                                    continuation.resume(true)
                                }
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                super.onCancelled(gestureDescription)
                                Log.w(TAG, "dispatchTapAtCoordinates cancelled at ($x, $y)")
                                if (continuation.isActive) {
                                    continuation.resume(false)
                                }
                            }
                        }, null)

                        if (!dispatched) {
                            Log.w(TAG, "dispatchGesture returned false immediately at ($x, $y)")
                            if (continuation.isActive) {
                                continuation.resume(false)
                            }
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error in dispatchTapAtCoordinates", e)
                        if (continuation.isActive) {
                            continuation.resume(false)
                        }
                    }
                }
            } ?: run {
                Log.w(TAG, "dispatchTapAtCoordinates timed out waiting for GestureResultCallback at ($tapX, $tapY)")
                false
            }
            if (gestureResult) {
                lastCoordinateTapTime = SystemClock.uptimeMillis()
                if (toggledUntouchable) {
                    delay(15L)
                }
            }
            gestureResult
        } finally {
            if (toggledUntouchable) {
                FloatingOverlayService.setTemporarilyUntouchable(false)
            }
        }
    }

    private fun isNodeOversizedForCard(nodeBounds: Rect, cardBounds: Rect, maxBtnHeight: Int = maxButtonHeightPx()): Boolean {
        if (nodeBounds.isEmpty) return false
        if (nodeBounds.height() > maxBtnHeight) return true
        if (!cardBounds.isEmpty) {
            if (nodeBounds.height() > cardBounds.height() * 0.55f) return true
            val cardArea = cardBounds.width().toLong() * cardBounds.height()
            val nodeArea = nodeBounds.width().toLong() * nodeBounds.height()
            if (cardArea > 0 && nodeArea > (cardArea * 0.65)) return true
        }
        return false
    }

    suspend fun findAndClickAcceptButton(root: AccessibilityNodeInfo? = null): Boolean {
        val rootsToSearch = if (root != null) {
            listOf(root)
        } else {
            getAllRootWindows()
        }

        var clicked = false
        val shouldRecycleRoots = (root == null)

        try {
            for (r in rootsToSearch) {
                val acceptNode = findAcceptNode(r) ?: continue
                try {
                    val targetToClick = findClickableParentOrSelf(acceptNode) ?: acceptNode
                    clicked = targetToClick.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (!clicked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        clicked = dispatchTapGesture(targetToClick)
                    }
                    if (targetToClick !== acceptNode) {
                        recycleNode(targetToClick)
                    }
                    if (clicked) {
                        break
                    }
                } finally {
                    recycleNode(acceptNode)
                }
            }
        } finally {
            if (shouldRecycleRoots) {
                for (r in rootsToSearch) {
                    recycleNode(r)
                }
            }
        }
        return clicked
    }

    /**
     * Finds a clickable parent node for [node] within [cardBounds], strictly rejecting any
     * parent container that is larger than standard button dimensions (e.g. height > cardBounds.height() * 0.45f,
     * height > maxButtonHeightPx(), or area > 70% of the entire card area). This prevents accessibility clicks from climbing
     * onto the outer order card container (CardView / ConstraintLayout) which consumes the click without accepting.
     */
    fun findClickableParentWithinCard(node: AccessibilityNodeInfo, cardBounds: Rect): AccessibilityNodeInfo? {
        val nodeBounds = Rect()
        node.getBoundsInScreen(nodeBounds)
        val maxBtnHeight = maxButtonHeightPx()

        fun isOversized(bounds: Rect): Boolean {
            if (bounds.isEmpty) return false
            if (bounds.height() > maxBtnHeight) return true
            if (!cardBounds.isEmpty) {
                if (bounds.height() > cardBounds.height() * 0.55f) return true
                val cardArea = cardBounds.width().toLong() * cardBounds.height()
                val nodeArea = bounds.width().toLong() * bounds.height()
                if (cardArea > 0 && nodeArea > (cardArea * 0.65)) return true
            }
            return false
        }

        if (node.isClickable && node.isEnabled && !isOversized(nodeBounds)) {
            @Suppress("DEPRECATION")
            return AccessibilityNodeInfo.obtain(node)
        }

        var current: AccessibilityNodeInfo? = node.parent
        var depth = 0
        val maxDepth = 10

        while (current != null && depth < maxDepth) {
            val parentBounds = Rect()
            current.getBoundsInScreen(parentBounds)

            // If the parent is oversized (e.g. full card container), stop climbing immediately
            if (isOversized(parentBounds)) {
                recycleNode(current)
                break
            }

            if (current.isClickable && current.isEnabled) {
                return current
            }

            val parent = current.parent
            recycleNode(current)
            current = parent
            depth++
        }

        current?.let { recycleNode(it) }

        if (node.isClickable && node.isEnabled && !isOversized(nodeBounds)) {
            @Suppress("DEPRECATION")
            return AccessibilityNodeInfo.obtain(node)
        }

        return null
    }

    fun findClickableParentOrSelf(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val maxBtnHeight = maxButtonHeightPx()
        val nodeBounds = Rect()
        node.getBoundsInScreen(nodeBounds)
        if (node.isClickable && node.isEnabled && (nodeBounds.isEmpty || nodeBounds.height() <= maxBtnHeight)) {
            @Suppress("DEPRECATION")
            return AccessibilityNodeInfo.obtain(node)
        }

        var current: AccessibilityNodeInfo? = node.parent
        var depth = 0
        val maxDepth = 10

        while (current != null && depth < maxDepth) {
            val parentBounds = Rect()
            current.getBoundsInScreen(parentBounds)
            if (!parentBounds.isEmpty && parentBounds.height() > maxBtnHeight) {
                // Reject climbing onto outer screen or card containers
                recycleNode(current)
                break
            }
            if (current.isClickable && current.isEnabled) {
                return current
            }
            val parent = current.parent
            recycleNode(current)
            current = parent
            depth++
        }
        current?.let { recycleNode(it) }
        return null
    }

    fun findAcceptNode(root: AccessibilityNodeInfo, returnFirstMatch: Boolean = false): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        @Suppress("DEPRECATION")
        queue.add(Pair(AccessibilityNodeInfo.obtain(root), 0))

        val startTime = SystemClock.elapsedRealtime()
        var textFallbackNode: AccessibilityNodeInfo? = null
        try {
            while (queue.isNotEmpty()) {
                if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                    break
                }

                val (node, depth) = queue.removeFirst()
                var keepNode = false
                try {
                    val text = TextAnalysisEngine.normalizeUnicodeWhitespace(node.text?.toString() ?: "")
                    val desc = TextAnalysisEngine.normalizeUnicodeWhitespace(node.contentDescription?.toString() ?: "")
                    val viewId = node.viewIdResourceName ?: ""

                    val isRejectNode = isRapidoRejectId(viewId) || isRejectAction(text) || isRejectAction(desc)
                    if (!isRejectNode) {
                        // Priority 1: Authoritative viewIdResourceName match (language-independent)
                        if (isRapidoAcceptId(viewId) && isActionableNodeOrChild(node)) {
                            textFallbackNode?.let { recycleNode(it) }
                            textFallbackNode = null
                            keepNode = true
                            return node
                        }
                        // Priority 2: Localized/English text keyword match fallback
                        if (textFallbackNode == null &&
                            (isAcceptAction(text) || isAcceptAction(desc)) &&
                            isActionableNodeOrChild(node)
                        ) {
                            if (returnFirstMatch) {
                                keepNode = true
                                return node
                            }
                            @Suppress("DEPRECATION")
                            textFallbackNode = AccessibilityNodeInfo.obtain(node)
                        }
                    }

                    if (depth < MAX_TRAVERSAL_DEPTH) {
                        val childCount = node.childCount
                        for (i in 0 until childCount) {
                            if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                                break
                            }
                            val child = node.getChild(i)
                            if (child != null) {
                                queue.add(Pair(child, depth + 1))
                            }
                        }
                    }
                } finally {
                    if (!keepNode) {
                        recycleNode(node)
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst().first)
            }
        }
        return textFallbackNode
    }

    fun isAcceptAction(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.isEmpty() || trimmed.length > 50) return false
        if (isRejectAction(trimmed)) return false
        if (CHAT_OR_NOTIFICATION_REGEX.containsMatchIn(trimmed)) return false
        if (ACCEPT_REGEX.containsMatchIn(trimmed)) return true
        return AppConfigRepository.effectiveRapidoAcceptKeywords().any { kw ->
            trimmed.equals(kw, ignoreCase = true)
        }
    }

    fun isRapidoAcceptId(viewId: String): Boolean {
        return RideOfferParser.isRapidoAcceptId(viewId)
    }

    fun isRejectAction(content: String): Boolean {
        return RideOfferParser.isRejectAction(content)
    }

    fun isRapidoRejectId(viewId: String): Boolean {
        return RideOfferParser.isRapidoRejectId(viewId)
    }

    fun findRejectNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        @Suppress("DEPRECATION")
        queue.add(Pair(AccessibilityNodeInfo.obtain(root), 0))

        val startTime = SystemClock.elapsedRealtime()
        try {
            while (queue.isNotEmpty()) {
                if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                    break
                }

                val (node, depth) = queue.removeFirst()
                var keepNode = false
                try {
                    val text = node.text?.toString() ?: ""
                    val desc = node.contentDescription?.toString() ?: ""
                    val viewId = node.viewIdResourceName ?: ""

                    if (isRejectAction(text) || isRejectAction(desc) || isRapidoRejectId(viewId)) {
                        if (isActionableNodeOrChild(node)) {
                            keepNode = true
                            return node
                        }
                    }

                    if (depth < MAX_TRAVERSAL_DEPTH) {
                        val childCount = node.childCount
                        for (i in 0 until childCount) {
                            if (SystemClock.elapsedRealtime() - startTime > MAX_TRAVERSAL_TIMEOUT_MS) {
                                break
                            }
                            val child = node.getChild(i)
                            if (child != null) {
                                queue.add(Pair(child, depth + 1))
                            }
                        }
                    }
                } finally {
                    if (!keepNode) {
                        recycleNode(node)
                    }
                }
            }
        } finally {
            while (queue.isNotEmpty()) {
                recycleNode(queue.removeFirst().first)
            }
        }
        return null
    }

    /**
     * Identifies background floating overlay widgets, chatheads, and history mini-views
     * that do not represent active incoming order cards.
     */
    fun isFloatingWidgetOrBubble(node: AccessibilityNodeInfo): Boolean {
        val viewId = (node.viewIdResourceName ?: "").lowercase(Locale.ROOT)
        val className = (node.className?.toString() ?: "").lowercase(Locale.ROOT)

        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val density = Resources.getSystem().displayMetrics.density.let { if (it > 0f) it else 1.0f }
        val widthDp = if (!bounds.isEmpty) bounds.width() / density else 0f
        val heightDp = if (!bounds.isEmpty) bounds.height() / density else 0f

        val widgetKeywords = listOf(
            "bubble",
            "floating",
            "chathead",
            "chat_head",
            "overlay_head",
            "widget_layout",
            "floating_view",
            "overlay_bubble",
            "mini_widget",
            "pip_layout",
            "bubble_root"
        )

        val matchesWidget = widgetKeywords.any { viewId.contains(it) || className.contains(it) }
        if (matchesWidget) {
            // Fast-path card-sized multi-child offer dialogs without any BFS traversal
            if (widthDp >= 180f && heightDp >= 140f && node.childCount >= 3) {
                return false
            }
            if (node.childCount == 0) {
                return true
            }
            if (hasActiveRideOfferOnScreen(listOf(node), timeoutMs = 20L)) {
                return false
            }
            return true
        }

        // Small floating bubble dimensions check (e.g., chatheads are usually small pills/circles)
        if (!bounds.isEmpty && widthDp in 1f..120f && heightDp in 1f..120f) {
            if (node.childCount == 0) {
                return true
            }
            if (hasActiveRideOfferOnScreen(listOf(node), timeoutMs = 20L)) {
                return false
            }
            return true
        }

        return false
    }

    /**
     * Strict Check: Returns true ONLY if any candidate window contains an active Accept button,
     * Reject button, or explicit ride request popup card container (single combined BFS pass per window).
     */
    fun hasActiveRideOfferOnScreen(
        rootWindows: List<AccessibilityNodeInfo>,
        timeoutMs: Long = MAX_TRAVERSAL_TIMEOUT_MS
    ): Boolean {
        for (root in rootWindows) {
            val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
            @Suppress("DEPRECATION")
            queue.add(Pair(AccessibilityNodeInfo.obtain(root), 0))
            val startTime = SystemClock.elapsedRealtime()

            try {
                while (queue.isNotEmpty()) {
                    if (SystemClock.elapsedRealtime() - startTime > timeoutMs) {
                        break
                    }
                    val (node, depth) = queue.removeFirst()
                    try {
                        val text = TextAnalysisEngine.normalizeUnicodeWhitespace(node.text?.toString() ?: "")
                        val desc = TextAnalysisEngine.normalizeUnicodeWhitespace(node.contentDescription?.toString() ?: "")
                        val viewId = node.viewIdResourceName ?: ""

                        if (TextAnalysisEngine.isExplicitRideRequest(viewId)) {
                            return true
                        }
                        val isReject = isRapidoRejectId(viewId) || isRejectAction(text) || isRejectAction(desc)
                        if (isReject && isActionableNodeOrChild(node)) {
                            return true
                        }
                        if (!isReject &&
                            (isRapidoAcceptId(viewId) || isAcceptAction(text) || isAcceptAction(desc)) &&
                            isActionableNodeOrChild(node)
                        ) {
                            return true
                        }

                        if (depth < MAX_TRAVERSAL_DEPTH) {
                            val childCount = node.childCount
                            for (i in 0 until childCount) {
                                if (SystemClock.elapsedRealtime() - startTime > timeoutMs) {
                                    break
                                }
                                val child = node.getChild(i) ?: continue
                                queue.add(Pair(child, depth + 1))
                            }
                        }
                    } finally {
                        recycleNode(node)
                    }
                }
            } finally {
                while (queue.isNotEmpty()) {
                    recycleNode(queue.removeFirst().first)
                }
            }
        }
        return false
    }

    private fun isActionableNodeOrChild(node: AccessibilityNodeInfo): Boolean {
        if (node.isClickable && node.isEnabled) return true

        var current: AccessibilityNodeInfo? = node.parent
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isClickable && current.isEnabled) {
                recycleNode(current)
                return true
            }
            val parent = current.parent
            recycleNode(current)
            current = parent
            depth++
        }
        current?.let { recycleNode(it) }

        return node.isEnabled
    }

    protected fun recycleNode(node: AccessibilityNodeInfo?) {
        if (node == null) return
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                @Suppress("DEPRECATION")
                node.recycle()
            }
        } catch (_: IllegalStateException) {
        }
    }

    private fun broadcastLog(message: String) {
        try {
            val intent = Intent(AppSettings.ACTION_ACCESSIBILITY_LOG).apply {
                putExtra(AppSettings.EXTRA_LOG_MESSAGE, message)
                setPackage(packageName)
            }
            sendBroadcast(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to send log broadcast", e)
        }
    }

    // =========================================================================================
    // TEXT-TO-SPEECH (TTS) ENGINE & ANNOUNCEMENTS (DELEGATING TO TTSManager)
    // =========================================================================================

    fun applyTtsLanguage() {
        TTSManager.applySettings(this)
    }

    /**
     * Speaks the given text using the configured queue management mode.
     * Default queue mode is TextToSpeech.QUEUE_ADD to allow sequential announcements without interrupting.
     */
    fun speak(text: String, queueMode: Int = TextToSpeech.QUEUE_ADD) {
        TTSManager.speak(this, text, queueMode)
    }

    /**
     * Formats the voice announcement to speak strictly the 5 extracted clean fields in natural spoken Hindi/Hinglish:
     * "Kiraya {fare} rupaye. Pickup {pickupDistance} kilometer {pickupLocation}. Drop {dropDistance} kilometer {dropLocation}."
     */
    fun formatCleanVoiceAnnouncement(target: TargetRideOffer): String {
        return TTSManager.formatCleanVoiceAnnouncement(target)
    }

    /**
     * Announces a newly detected ride offer with fare and distance details in natural spoken Hindi/Hinglish.
     * Enforces strict 10-second deduplication cooldown per unique offer key to prevent 4x repeat speech.
     *
     * @return true if spoken; false if suppressed by deduplication cooldown.
     */
    fun announceNewRide(offer: ParsedRideOffer, queueMode: Int = TextToSpeech.QUEUE_ADD): Boolean {
        return TTSManager.announceNewRide(this, offer, queueMode)
    }

    /**
     * Announces an order acceptance confirmation.
     */
    fun announceRideAccepted(fare: Double?, distance: Double?, offerKey: String? = null) {
        TTSManager.announceRideAccepted(this, fare, distance, offerKey)
    }

    /**
     * Announces when an offer does not meet captain criteria.
     */
    fun announceRideSkipped(
        reason: String,
        queueMode: Int = TextToSpeech.QUEUE_ADD,
        offerKey: String? = null
    ) {
        TTSManager.announceRideSkipped(this, reason, queueMode, offerKey)
    }

    /**
     * Public helper to test the voice announcer from UI.
     */
    fun testAnnouncement(customMessage: String? = null) {
        TTSManager.testAnnouncement(this, customMessage)
    }
}
