package com.example

import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ApplicationProvider
import com.example.ui.OrderMasterViewModel
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmartOrderEngineTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LicenseManager.resetStateForTesting(context)
        AppSettings.init(context)
        AppSettings.resetBusinessStateForTest(context)
        SmartOptimizationEngine.resetLearning(context)
        RapidoAccessibilityService.setServiceRunningForTesting(false)
    }

    @After
    fun tearDown() {
        RapidoAccessibilityService.setServiceRunningForTesting(false)
        SmartOptimizationEngine.resetLearning(context)
        LicenseManager.resetStateForTesting(context)
        AppSettings.resetBusinessStateForTest(context)
    }

    private fun enableProTestLicensing() {
        GlobalAdminManager.setBanStateForTesting(UserBanState.NotBanned)
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.DAILY,
            passExpiry = System.currentTimeMillis() + 86_400_000L,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setAutoClickEnabled(context, true)
    }

    private fun buildOffer(
        id: String,
        fare: Double,
        pickupKm: Double,
        dropKm: Double,
        bounds: Rect,
        acceptButton: AccessibilityNodeInfo? = null
    ): ParsedRideOffer {
        return ParsedRideOffer(
            cardId = id,
            rawText = "₹${fare.toInt()} ${pickupKm} km ${dropKm} km Accept",
            totalFare = fare,
            pickupDistanceKm = pickupKm,
            dropDistanceKm = dropKm,
            hasAcceptButton = true,
            acceptButton = acceptButton,
            bounds = bounds
        )
    }

    private fun evalValid(offer: ParsedRideOffer): RideEvaluation {
        return RideEvaluation(
            offer = offer,
            isAutoAcceptEnabled = true,
            passesFare = true,
            passesPickupDistance = true,
            isAccepted = true,
            decisionReason = "VALID"
        )
    }

    private fun composeNode(
        bounds: Rect,
        text: String? = null,
        clickable: Boolean = false,
        viewId: String? = null
    ): AccessibilityNodeInfo {
        @Suppress("DEPRECATION")
        val node = AccessibilityNodeInfo.obtain()
        node.className = "android.view.View"
        node.packageName = RapidoAccessibilityService.TARGET_PACKAGE
        node.viewIdResourceName = viewId
        if (text != null) node.text = text
        node.isClickable = clickable
        node.isEnabled = true
        node.setBoundsInScreen(bounds)
        return node
    }

    @Test
    fun `default Passive Skip skips invalid orders with 0ms block and schedules reject only when enabled`() {
        enableProTestLicensing()
        AppSettings.setMinFareEnabled(context, true)
        AppSettings.setMinFare(context, 100f)

        val service = Robolectric.buildService(RapidoAccessibilityService::class.java).create().get()
        RapidoAccessibilityService.setServiceRunningForTesting(true)
        try {
            assertFalse("Auto-Reject must default to OFF (Smart Passive Skip)", AppSettings.isAutoRejectEnabled(context))

            val lowFareOffer = buildOffer(
                id = "low_40",
                fare = 40.0,
                pickupKm = 1.0,
                dropKm = 3.0,
                bounds = Rect(100, 200, 1000, 800)
            )
            service.processOrderQueue(listOf(lowFareOffer), emptyList(), isProMode = true)

            assertFalse(
                "Smart Passive Skip must NOT hold isPendingExecution lock",
                service.isPendingExecutionForTesting()
            )
            assertFalse(
                "Smart Passive Skip must NOT schedule a Reject button tap runnable",
                service.hasPendingRejectForTesting()
            )

            // When captain explicitly turns Auto-Reject ON, Reject runnable schedules WITHOUT blocking incoming valid orders
            AppSettings.setAutoRejectEnabled(context, true)
            val lowFareOffer2 = buildOffer(
                id = "low_45",
                fare = 45.0,
                pickupKm = 1.0,
                dropKm = 3.0,
                bounds = Rect(100, 200, 1000, 800)
            )
            service.processOrderQueue(listOf(lowFareOffer2), emptyList(), isProMode = true)
            assertTrue(
                "Explicitly enabled Auto-Reject must schedule reject runnable",
                service.hasPendingRejectForTesting()
            )
            assertFalse(
                "Pending reject must NOT set isPendingExecution=true before clicking",
                service.isPendingExecutionForTesting()
            )

            // If a valid order arrives before reject executes, pendingRejectRunnable cancels immediately
            val validOffer = buildOffer(
                id = "valid_140",
                fare = 140.0,
                pickupKm = 0.8,
                dropKm = 4.0,
                bounds = Rect(100, 200, 1000, 800)
            )
            service.processOrderQueue(listOf(validOffer), emptyList(), isProMode = true)
            assertFalse(
                "Incoming valid offer must cancel pendingRejectRunnable immediately",
                service.hasPendingRejectForTesting()
            )
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `rankMatchingOffersForMode honors SMART_PROFIT, HIGHEST_FARE, LOWEST_PICKUP, and Free Mode`() {
        val highFareFarPickup = buildOffer(
            id = "far_high_125",
            fare = 125.0,
            pickupKm = 3.5,
            dropKm = 12.0,
            bounds = Rect(100, 1000, 1000, 1700)
        )
        val smartProfitClose = buildOffer(
            id = "smart_close_110",
            fare = 110.0,
            pickupKm = 0.4,
            dropKm = 3.0,
            bounds = Rect(100, 200, 1000, 900)
        )
        val cheapNearest = buildOffer(
            id = "nearest_65",
            fare = 65.0,
            pickupKm = 0.2,
            dropKm = 2.0,
            bounds = Rect(100, 1750, 1000, 2200)
        )

        val candidates = listOf(
            highFareFarPickup to evalValid(highFareFarPickup),
            smartProfitClose to evalValid(smartProfitClose),
            cheapNearest to evalValid(cheapNearest)
        )

        val smartRanked = RapidoAccessibilityService.rankMatchingOffersForMode(
            matchingOffers = candidates,
            isProMode = true,
            isAutoClickSpeedUnlocked = false,
            priorityMode = OrderPriorityMode.SMART_PROFIT
        )
        assertEquals(
            "SMART_PROFIT must rank high ₹/km close-pickup ride #1 ahead of low-efficiency long ride",
            smartProfitClose.cardId,
            smartRanked.first().first.cardId
        )

        val highestFareRanked = RapidoAccessibilityService.rankMatchingOffersForMode(
            matchingOffers = candidates,
            isProMode = true,
            isAutoClickSpeedUnlocked = false,
            priorityMode = OrderPriorityMode.HIGHEST_FARE
        )
        assertEquals(
            "HIGHEST_FARE must rank ₹125 #1",
            highFareFarPickup.cardId,
            highestFareRanked.first().first.cardId
        )

        val lowestPickupRanked = RapidoAccessibilityService.rankMatchingOffersForMode(
            matchingOffers = candidates,
            isProMode = true,
            isAutoClickSpeedUnlocked = false,
            priorityMode = OrderPriorityMode.LOWEST_PICKUP
        )
        assertEquals(
            "LOWEST_PICKUP must rank 0.2 km pickup #1",
            cheapNearest.cardId,
            lowestPickupRanked.first().first.cardId
        )

        val freeRanked = RapidoAccessibilityService.rankMatchingOffersForMode(
            matchingOffers = candidates,
            isProMode = false,
            isAutoClickSpeedUnlocked = false,
            priorityMode = OrderPriorityMode.HIGHEST_FARE
        )
        assertEquals(
            "Free Mode must preserve top-most visible card priority (smallest bounds.top)",
            smartProfitClose.cardId,
            freeRanked.first().first.cardId
        )
    }

    @Test
    fun `verifyAcceptanceTransition detects multi-order card disappearance early without false stall timeout`() = runBlocking {
        var polls = 0
        val service = object : RapidoAccessibilityService() {
            init {
                attachBaseContext(this@SmartOrderEngineTest.context)
            }
            override fun getAllRootWindows(): List<AccessibilityNodeInfo> {
                polls++
                val root = composeNode(Rect(0, 0, 1080, 2400))
                if (polls <= 1) {
                    val card1 = composeNode(Rect(195, 200, 1055, 900)).apply {
                        listOf(
                            composeNode(Rect(220, 240, 340, 300), text = "₹120"),
                            composeNode(Rect(220, 350, 340, 400), text = "0.5 km"),
                            composeNode(Rect(220, 490, 340, 540), text = "3.0 km"),
                            composeNode(Rect(360, 740, 1000, 860), text = "Accept", clickable = true)
                        ).forEach { Shadows.shadowOf(this).addChild(it) }
                    }
                    Shadows.shadowOf(root).addChild(card1)
                }
                // Unrelated secondary card #2 remains live on screen the entire time
                val card2 = composeNode(Rect(195, 960, 1055, 1660)).apply {
                    listOf(
                        composeNode(Rect(220, 1000, 340, 1060), text = "₹80"),
                        composeNode(Rect(220, 1110, 340, 1160), text = "0.8 km"),
                        composeNode(Rect(220, 1250, 340, 1300), text = "2.4 km"),
                        composeNode(Rect(360, 1500, 1000, 1620), text = "Accept", clickable = true)
                    ).forEach { Shadows.shadowOf(this).addChild(it) }
                }
                Shadows.shadowOf(root).addChild(card2)
                return listOf(root)
            }
        }
        RapidoAccessibilityService.setServiceRunningForTesting(true)

        val clickedCard = buildOffer(
            id = "clicked_120",
            fare = 120.0,
            pickupKm = 0.5,
            dropKm = 3.0,
            bounds = Rect(195, 200, 1055, 900)
        )
        val startMs = SystemClock.elapsedRealtime()
        val state = service.verifyAcceptanceTransition(clickedCard, evalValid(clickedCard), clickedCard.bounds)
        val elapsedMs = SystemClock.elapsedRealtime() - startMs

        assertEquals(
            "When clicked card disappears cleanly while other cards remain, verifyAcceptanceTransition must return REJECTED_OR_TAKEN",
            RapidoAccessibilityService.AcceptanceState.REJECTED_OR_TAKEN,
            state
        )
        assertTrue(
            "Multi-order early check must finish well before 2400ms stall timeout (elapsed=${elapsedMs}ms)",
            elapsedMs < 1800L
        )
    }

    @Test
    fun `executeCardAcceptClick automatically falls back to live runner-up card when top offer is missed`() = runBlocking {
        enableProTestLicensing()
        var currentPhase = 0 // 0=both cards live, 1=card1 vanished/taken while card2 live, 2=trip confirmed after card2 click

        val service = object : RapidoAccessibilityService() {
            init {
                attachBaseContext(this@SmartOrderEngineTest.context)
            }
            override fun getAllRootWindows(): List<AccessibilityNodeInfo> {
                val root = composeNode(Rect(0, 0, 1080, 2400))
                if (currentPhase == 2) {
                    Shadows.shadowOf(root).addChild(composeNode(Rect(100, 400, 900, 500), text = "Enter OTP: 4821"))
                    return listOf(root)
                }
                if (currentPhase == 0) {
                    val card1 = composeNode(Rect(195, 200, 1055, 900)).apply {
                        listOf(
                            composeNode(Rect(220, 240, 340, 300), text = "₹120"),
                            composeNode(Rect(220, 350, 340, 400), text = "0.5 km"),
                            composeNode(Rect(220, 490, 340, 540), text = "3.0 km"),
                            composeNode(Rect(360, 740, 1000, 860), text = "Accept", clickable = true)
                        ).forEach { Shadows.shadowOf(this).addChild(it) }
                    }
                    Shadows.shadowOf(root).addChild(card1)
                }
                val card2 = composeNode(Rect(195, 960, 1055, 1660)).apply {
                    listOf(
                        composeNode(Rect(220, 1000, 340, 1060), text = "₹85"),
                        composeNode(Rect(220, 1110, 340, 1160), text = "0.9 km"),
                        composeNode(Rect(220, 1250, 340, 1300), text = "2.5 km"),
                        composeNode(Rect(360, 1500, 1000, 1620), text = "Accept", clickable = true)
                    ).forEach { Shadows.shadowOf(this).addChild(it) }
                }
                Shadows.shadowOf(root).addChild(card2)
                return listOf(root)
            }

            override suspend fun executeAutoAcceptGesture(node: AccessibilityNodeInfo, strokeDurationMs: Long?): Boolean {
                val b = Rect()
                node.getBoundsInScreen(b)
                if (b.centerY() < 920) {
                    currentPhase = 1 // Card 1 was already taken on Rapido side -> Card 2 still waiting!
                } else {
                    currentPhase = 2 // Runner-up Card 2 succeeded -> Trip OTP active!
                }
                return true
            }
        }
        RapidoAccessibilityService.setServiceRunningForTesting(true)

        val card1Offer = buildOffer(
            id = "card1_120",
            fare = 120.0,
            pickupKm = 0.5,
            dropKm = 3.0,
            bounds = Rect(195, 200, 1055, 900)
        )
        val card2Offer = buildOffer(
            id = "card2_85",
            fare = 85.0,
            pickupKm = 0.9,
            dropKm = 2.5,
            bounds = Rect(195, 960, 1055, 1660)
        )

        service.executeCardAcceptClick(
            offer = card1Offer,
            evaluation = evalValid(card1Offer),
            runnerUpOffers = listOf(card2Offer to evalValid(card2Offer))
        )

        assertEquals(
            "Service must automatically transition into Phase 2 by executing runner-up backup card",
            2,
            currentPhase
        )
        val snap = SmartOptimizationEngine.snapshot.value
        assertEquals(1, snap.missedTakenCount)
        assertEquals(1, snap.confirmedCount)
        assertEquals(85, snap.avgAcceptedFare)
    }

    @Test
    fun `stuck isPendingExecution self-healing watchdog unlocks after 6 seconds`() {
        enableProTestLicensing()
        val service = Robolectric.buildService(RapidoAccessibilityService::class.java).create().get()
        RapidoAccessibilityService.setServiceRunningForTesting(true)
        try {
            // Mark lock active at current positive elapsedRealtime, then advance clock 8 seconds (> 6000ms threshold)
            service.markPendingExecution(true, nowElapsedMs = SystemClock.elapsedRealtime())
            assertTrue(service.isPendingExecutionForTesting())

            ShadowSystemClock.advanceBy(Duration.ofSeconds(8))

            @Suppress("DEPRECATION")
            val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                packageName = RapidoAccessibilityService.TARGET_PACKAGE
            }
            service.onAccessibilityEvent(event)

            assertFalse(
                "Self-healing watchdog must unlock stuck isPendingExecution > 6000ms",
                service.isPendingExecutionForTesting()
            )
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `SmartOptimizationEngine learns fastest click strategy, generates 1-tap tips, and resets cleanly`() {
        SmartOptimizationEngine.init(context)
        assertFalse(SmartOptimizationEngine.shouldPreferDirectGesture(isAdaptiveEnabled = true))

        // 1. Two consecutive ACTION_CLICK stalls promote GESTURE_FIRST
        repeat(2) {
            SmartOptimizationEngine.recordClickAttempt(
                context = context,
                strategyUsed = ClickAttemptStrategy.ACTION_CLICK,
                acceptanceState = RapidoAccessibilityService.AcceptanceState.STALLED_OR_TIMED_OUT,
                clicked = true,
                isAdaptiveEnabled = true
            )
        }
        assertTrue(
            "2 consecutive ACTION_CLICK stalls must promote GESTURE_FIRST",
            SmartOptimizationEngine.shouldPreferDirectGesture(isAdaptiveEnabled = true)
        )

        // 2. Three consecutive gesture stalls self-heal back to ACTION_CLICK_FIRST
        repeat(3) {
            SmartOptimizationEngine.recordClickAttempt(
                context = context,
                strategyUsed = ClickAttemptStrategy.COMPOSE_GESTURE,
                acceptanceState = RapidoAccessibilityService.AcceptanceState.STALLED_OR_TIMED_OUT,
                clicked = true,
                isAdaptiveEnabled = true
            )
        }
        assertFalse(
            "3 gesture stalls must demote back to ACTION_CLICK_FIRST",
            SmartOptimizationEngine.shouldPreferDirectGesture(isAdaptiveEnabled = true)
        )
        assertEquals(ClickStrategyPreference.ACTION_CLICK_FIRST, SmartOptimizationEngine.snapshot.value.learnedStrategy)

        // 3. Low fare skip insights generate actionable recommendation and ViewModel applies it in 1 tap
        enableProTestLicensing()
        AppSettings.setMinFareEnabled(context, true)
        AppSettings.setMinFare(context, 100f)

        val vm = OrderMasterViewModel(context.applicationContext as Application)
        repeat(8) { idx ->
            val lowOffer = buildOffer(
                id = "skip_$idx",
                fare = 45.0,
                pickupKm = 1.0,
                dropKm = 3.0,
                bounds = Rect(0, 0, 500, 500)
            )
            AppSettings.recordEvaluation(
                context,
                RideEvaluation(
                    offer = lowOffer,
                    isAutoAcceptEnabled = true,
                    passesFare = false,
                    passesPickupDistance = true,
                    isAccepted = false,
                    decisionReason = "Rejected: Fare ₹45 is below Min limit ₹100"
                )
            )
        }

        val tip = SmartOptimizationEngine.snapshot.value.activeRecommendation
        assertNotNull("High low-fare skip ratio (>= 60%) must generate LOWER_MIN_FARE tip", tip)
        assertEquals(SmartTipType.LOWER_MIN_FARE, tip!!.tipType)

        vm.applySmartTip(tip)
        assertTrue(
            "Applying tip must reduce minFare cleanly",
            AppSettings.settingsState.value.minFare < 100f
        )

        // 4. Reset clears all telemetry back to AUTO_ADAPTIVE
        vm.resetAdaptiveLearning()
        val resetSnap = SmartOptimizationEngine.snapshot.value
        assertEquals(0, resetSnap.totalEvaluated)
        assertEquals(0, resetSnap.stalledCount)
        assertEquals(ClickStrategyPreference.AUTO_ADAPTIVE, resetSnap.learnedStrategy)
    }
}
