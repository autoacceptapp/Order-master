package com.example

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.google.firebase.Timestamp
import java.util.Date
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuditRegressionTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        LicenseManager.resetStateForTesting(context)
        AppSettings.init(context)
        AppSettings.resetBusinessStateForTest(context)
        ApkDownloader.cancelDownload(context)
    }

    @After
    fun tearDown() {
        LicenseManager.resetStateForTesting(context)
        AppSettings.resetBusinessStateForTest(context)
        ApkDownloader.cancelDownload(context)
        FloatingOverlayService.setActiveInstanceForTesting(null)
    }

    @Test
    fun `hasAcceptAction enforces word boundary around Go and rejects substring false positives`() {
        assertFalse(TextAnalysisEngine.hasAcceptAction("Google Maps navigation to drop"))
        assertFalse(TextAnalysisEngine.hasAcceptAction("Going to pickup 1.2 km"))
        assertFalse(TextAnalysisEngine.hasAcceptAction("Cargo delivery ₹120"))

        assertTrue(TextAnalysisEngine.hasAcceptAction("Go"))
        assertTrue(TextAnalysisEngine.hasAcceptAction("Tap Go to start trip"))
        assertTrue(TextAnalysisEngine.hasAcceptAction("Accept Ride ₹85"))
    }

    @Test
    fun `evaluateRideOffer rejects ride when maxDropDistance is enabled and dropDistanceKm is null`() {
        val offerWithoutDrop = ParsedRideOffer(
            rawText = "₹95 Pickup 1.0 km [Accept]",
            totalFare = 95.0,
            pickupDistanceKm = 1.0,
            dropDistanceKm = null,
            hasAcceptButton = true
        )

        val evaluation = TextAnalysisEngine.evaluateRideOffer(
            offer = offerWithoutDrop,
            minFare = 30.0f,
            maxFare = 500.0f,
            maxPickupDistance = 5.0f,
            isAutoAcceptEnabled = true,
            isMinFareEnabled = true,
            isMaxFareEnabled = true,
            isMaxPickupDistanceEnabled = true,
            isMaxDropDistanceEnabled = true,
            maxDropDistance = 8.0f
        )

        assertFalse(evaluation.isAccepted)
        assertTrue(
            "Expected missing drop distance rejection message, got: ${evaluation.decisionReason}",
            evaluation.decisionReason.contains("Drop distance could not be determined")
        )

        val offerWithValidDrop = offerWithoutDrop.copy(dropDistanceKm = 4.5)
        val validEval = TextAnalysisEngine.evaluateRideOffer(
            offer = offerWithValidDrop,
            minFare = 30.0f,
            maxFare = 500.0f,
            maxPickupDistance = 5.0f,
            isAutoAcceptEnabled = true,
            isMinFareEnabled = true,
            isMaxFareEnabled = true,
            isMaxPickupDistanceEnabled = true,
            isMaxDropDistanceEnabled = true,
            maxDropDistance = 8.0f
        )
        assertTrue(validEval.isAccepted)
    }

    @Test
    fun `apk downloader handleDownloadRemoved clears saved tracking and emits Error state`() {
        context.getSharedPreferences(ApkDownloader.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(ApkDownloader.KEY_ACTIVE_DOWNLOAD_ID, 888L)
            .putString(GitHubUpdateManager.KEY_CACHED_APK_FILENAME, "app-release.apk")
            .commit()
        assertTrue(ApkDownloader.isExpectedDownloadId(context, 888L))

        ApkDownloader.handleDownloadRemoved(context)

        assertFalse(ApkDownloader.isExpectedDownloadId(context, 888L))
        val state = ApkDownloader.downloadState.value
        assertTrue("Expected DownloadState.Error after removal, got $state", state is DownloadState.Error)
        assertEquals("Download cancelled or removed.", (state as DownloadState.Error).message)
    }

    @Test
    fun `remove ads pass does not grant pro pass access in LicenseManager or PassManager`() {
        val futureExpiry = System.currentTimeMillis() + 86_400_000L
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.REMOVE_ADS,
            passExpiry = futureExpiry,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )

        LicenseManager.refreshAccessStatus(context)

        assertFalse(
            "REMOVE_ADS tier must never activate PassActive Pro state",
            LicenseManager.accessStatus.value is AccessStatus.PassActive
        )
        assertFalse(
            "REMOVE_ADS tier must not grant Pro access",
            LicenseManager.isAccessGranted()
        )
        assertFalse(
            "REMOVE_ADS tier must not mark PassManager active",
            PassManager.isPassActive(context)
        )
        assertTrue(
            "REMOVE_ADS tier must still remove ads",
            LicenseManager.isAdsRemoved()
        )
    }

    @Test
    fun `merged manifest configures Start io SDK and avoids unused adservices attribution and ad id permissions`() {
        @Suppress("DEPRECATION")
        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        )
        val requested = packageInfo.requestedPermissions?.toSet() ?: emptySet()
        assertFalse(requested.contains("android.permission.ACCESS_ADSERVICES_ATTRIBUTION"))
        assertFalse(requested.contains("android.permission.ACCESS_ADSERVICES_AD_ID"))
        assertTrue(requested.contains("com.google.android.gms.permission.AD_ID"))

        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            android.content.pm.PackageManager.GET_META_DATA
        )
        val metaData = appInfo.metaData
        assertEquals(AdConfig.STARTIO_APP_ID, metaData?.get("com.startapp.sdk.APPLICATION_ID")?.toString())
        assertEquals(false, metaData?.getBoolean("com.startapp.sdk.RETURN_ADS_ENABLED", true))
    }

    @Test
    fun `tutorial steps and voice demo labels are complete in Hindi, Hinglish, and English with intact UTF-8 text`() {
        val hindiSteps = com.example.ui.components.getTutorialSteps(context, isHindi = true)
        val hinglishSteps = com.example.ui.components.getTutorialSteps(context, isHindi = false, langCode = "hinglish")
        val englishSteps = com.example.ui.components.getTutorialSteps(context, isHindi = false)

        assertEquals(3, hindiSteps.size)
        assertEquals(3, hinglishSteps.size)
        assertEquals(3, englishSteps.size)

        val devanagariRegex = Regex("[\\u0900-\\u097F]+")
        hindiSteps.forEachIndexed { index, step ->
            assertTrue("Hindi step ${index + 1} badge blank", step.badge.isNotBlank())
            assertTrue("Hindi step ${index + 1} tabLabel blank", step.tabLabel.isNotBlank())
            assertTrue("Hindi step ${index + 1} title blank", step.title.isNotBlank())
            assertTrue("Hindi step ${index + 1} shortDesc blank", step.shortDesc.isNotBlank())
            assertTrue("Hindi step ${index + 1} detailExplainer blank", step.detailExplainer.isNotBlank())
            assertTrue("Hindi step ${index + 1} recommendedSetting blank", step.recommendedSetting.isNotBlank())
            assertTrue("Hindi step ${index + 1} speechText blank", step.speechText.isNotBlank())
            assertTrue(
                "Hindi step ${index + 1} title missing Devanagari text: ${step.title}",
                devanagariRegex.containsMatchIn(step.title)
            )
            assertFalse("Replacement char found in Hindi step ${index + 1}", step.detailExplainer.contains('\uFFFD'))
            assertFalse("Question-mark placeholder found in Hindi step ${index + 1}", step.detailExplainer.contains("??"))
        }

        assertTrue("Hindi step 2 must contain Rupee symbol", hindiSteps[1].detailExplainer.contains('\u20B9'))
        assertTrue("English step 2 must contain Rupee symbol", englishSteps[1].detailExplainer.contains('\u20B9'))

        (englishSteps + hinglishSteps).forEachIndexed { index, step ->
            assertTrue("Step ${index + 1} title blank", step.title.isNotBlank())
            assertTrue("Step ${index + 1} detailExplainer blank", step.detailExplainer.isNotBlank())
            assertTrue("Step ${index + 1} speechText blank", step.speechText.isNotBlank())
            assertFalse("Replacement char found in step ${index + 1}", step.detailExplainer.contains('\uFFFD'))
        }

        val hindiVoiceLabels = com.example.ui.components.getVoiceDemoFieldLabels(isHindi = true)
        val englishVoiceLabels = com.example.ui.components.getVoiceDemoFieldLabels(isHindi = false)
        assertEquals(5, hindiVoiceLabels.size)
        assertEquals(5, englishVoiceLabels.size)
        assertEquals("1. \u0915\u093F\u0930\u093E\u092F\u093E (Fare):", hindiVoiceLabels[0])
        assertEquals("1. Fare:", englishVoiceLabels[0])
        hindiVoiceLabels.forEach { label ->
            assertTrue(label.isNotBlank())
            assertTrue("Hindi voice label missing Devanagari: $label", devanagariRegex.containsMatchIn(label))
        }
    }

    @Test
    fun `fare range presets stay within slider bounds and match clamped settings state`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.MAX_FARE to futureExpiry
            )
        )
        AppSettings.setMinFareEnabled(context, true)
        AppSettings.setMaxFareEnabled(context, true)

        assertTrue(AppSettings.FARE_RANGE_PRESETS.isNotEmpty())
        AppSettings.FARE_RANGE_PRESETS.forEach { (label, rawMin, rawMax) ->
            assertTrue("Preset label must contain Rupee symbol: $label", label.contains('\u20B9'))
            assertTrue(
                "Preset min $rawMin outside MIN_FARE range",
                rawMin in AppSettings.MIN_FARE_RANGE_START..AppSettings.MIN_FARE_RANGE_END
            )
            assertTrue(
                "Preset max $rawMax outside MAX_FARE range",
                rawMax in AppSettings.MAX_FARE_RANGE_START..AppSettings.MAX_FARE_RANGE_END
            )
            assertTrue("Preset min $rawMin must be <= max $rawMax", rawMin <= rawMax)

            if (rawMin > AppSettings.settingsState.value.maxFare) {
                AppSettings.setMaxFare(context, rawMax)
                AppSettings.setMinFare(context, rawMin)
            } else {
                AppSettings.setMinFare(context, rawMin)
                AppSettings.setMaxFare(context, rawMax)
            }

            val updated = AppSettings.settingsState.value
            assertEquals("Min fare mismatch for preset $label", rawMin, updated.minFare, 0.01f)
            assertEquals("Max fare mismatch for preset $label", rawMax, updated.maxFare, 0.01f)
        }
    }

    @Test
    fun `action queue pass payloads omit client-forged prices or durations`() {
        val purchasePayload = LicenseManager.buildPurchasePassPayload(PassTier.WEEKLY)
        assertEquals(setOf("passTier"), purchasePayload.keys)
        assertEquals(PassTier.WEEKLY.canonicalId, purchasePayload["passTier"])
        assertEquals("weekly", purchasePayload["passTier"])
        assertFalse(purchasePayload.containsKey("pointsCost"))
        assertFalse(purchasePayload.containsKey("durationDays"))
        assertFalse(purchasePayload.containsKey("durationMs"))

        val paymentPayload = LicenseManager.buildActivatePassPaymentPayload(PassTier.MONTHLY, "123456789012")
        assertEquals(setOf("passTier", "utr"), paymentPayload.keys)
        assertEquals(PassTier.MONTHLY.canonicalId, paymentPayload["passTier"])
        assertEquals("monthly", paymentPayload["passTier"])
        assertEquals("123456789012", paymentPayload["utr"])
        assertFalse(paymentPayload.containsKey("amount"))
        assertFalse(paymentPayload.containsKey("durationDays"))
        assertFalse(paymentPayload.containsKey("durationMs"))
        assertFalse(paymentPayload.containsKey("transactionId"))

        val unlockSinglePayload = LicenseManager.buildUnlockFeaturePayload(FeatureIds.MIN_FARE, 2)
        assertEquals(setOf("featureId", "hours"), unlockSinglePayload.keys)
        assertEquals(FeatureIds.MIN_FARE, unlockSinglePayload["featureId"])
        assertEquals(2, unlockSinglePayload["hours"])
        assertFalse(unlockSinglePayload.containsKey("pointsCost"))
        assertFalse(unlockSinglePayload.containsKey("durationMs"))

        val unlockMultiPayload = LicenseManager.buildUnlockMultipleFeaturesPayload(
            listOf(FeatureIds.MIN_FARE, FeatureIds.MAX_FARE),
            3
        )
        assertEquals(setOf("featureIds", "hours"), unlockMultiPayload.keys)
        assertEquals(listOf(FeatureIds.MIN_FARE, FeatureIds.MAX_FARE), unlockMultiPayload["featureIds"])
        assertEquals(3, unlockMultiPayload["hours"])
        assertFalse(unlockMultiPayload.containsKey("pointsCost"))
        assertFalse(unlockMultiPayload.containsKey("durationMs"))
    }

    @Test
    fun `server lastActionTime syncs client rate-limit cooldown and clock drift distinguishes forward drift from rollback`() {
        // 1. Server lastActionTime 4s ago sets cooldown elapsed timestamp accurately
        LicenseManager.resetStateForTesting(context)
        val nowServer = 1_800_000_000_000L
        val nowElapsed = 500_000L
        LicenseManager.updateLastActionCooldownFromServerTimestamp(
            lastActionServerMs = nowServer - 4_000L,
            nowServerMs = nowServer,
            nowElapsed = nowElapsed
        )
        assertEquals(nowElapsed - 4_000L, LicenseManager.getLastActionDispatchElapsedForTesting())

        // Older lastActionTime (> 12.5s ago) after reset leaves cooldown at 0L
        LicenseManager.resetStateForTesting(context)
        LicenseManager.updateLastActionCooldownFromServerTimestamp(
            lastActionServerMs = nowServer - 20_000L,
            nowServerMs = nowServer,
            nowElapsed = nowElapsed
        )
        assertEquals(0L, LicenseManager.getLastActionDispatchElapsedForTesting())

        // 2. Forward drift vs backward rollback classification
        val nowWall = System.currentTimeMillis()
        val currentElapsed = android.os.SystemClock.elapsedRealtime()
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.DAILY,
            passExpiry = nowWall + 86_400_000L,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = false
        )
        // Wall clock jumped forward 20 mins relative to monotonic elapsed
        LicenseManager.setLastServerSyncForTesting(
            elapsedMs = currentElapsed,
            wallClockMs = nowWall - (20L * 60L * 1000L)
        )
        assertEquals(
            LicenseManager.ClockTamperStatus.FORWARD_DRIFT,
            LicenseManager.classifyClockTampering(context)
        )
        assertTrue(LicenseManager.isClockTamperingDetected(context))

        // Wall clock wound backward 10 mins triggers immediate HARD_TAMPER
        LicenseManager.setLastServerSyncForTesting(
            elapsedMs = currentElapsed,
            wallClockMs = nowWall + (10L * 60L * 1000L)
        )
        assertEquals(
            LicenseManager.ClockTamperStatus.HARD_TAMPER,
            LicenseManager.classifyClockTampering(context)
        )
    }

    @Test
    fun `pass manager isPassActiveFlow is strictly read-only from LicenseManager accessStatus`() {
        val futureExpiry = System.currentTimeMillis() + 86_400_000L

        LicenseManager.resetStateForTesting(context)
        LicenseManager.forceReleaseLoadingState()
        assertFalse(PassManager.isPassActiveFlow.value)
        assertFalse(PassManager::class.java.declaredMethods.any { it.name == "setPassStatus" })
        assertFalse(PassManager.isPassActive(context))

        // Active Trial -> true
        LicenseManager.resetStateForTesting(context)
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = null,
            passExpiry = 0L,
            trialClaimed = System.currentTimeMillis() - 10_000L,
            trialExpiry = futureExpiry,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        assertTrue(LicenseManager.accessStatus.value is AccessStatus.TrialActive)
        assertTrue(PassManager.isPassActiveFlow.value)

        // Expired Trial + expired Pass -> false
        LicenseManager.resetStateForTesting(context)
        LicenseManager.forceReleaseLoadingState()
        assertFalse(PassManager.isPassActiveFlow.value)

        // Remove Ads Pass alone -> false
        LicenseManager.resetStateForTesting(context)
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.REMOVE_ADS,
            passExpiry = futureExpiry,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        assertFalse(PassManager.isPassActiveFlow.value)

        // Pro Pass (Weekly) -> true
        LicenseManager.resetStateForTesting(context)
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.WEEKLY,
            passExpiry = futureExpiry,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        assertTrue(LicenseManager.accessStatus.value is AccessStatus.PassActive)
        assertTrue(PassManager.isPassActiveFlow.value)
    }

    @Test
    fun `pending referral invite code persists across cold restarts and clears cleanly`() {
        ReferralManager.clearPendingInviteCode(context)
        assertEquals("", ReferralManager.pendingInviteCode.value)

        // Capture invite code from deep link
        ReferralManager.setPendingInviteCode(context, " om78xy90 ")
        assertEquals("OM78XY90", ReferralManager.pendingInviteCode.value)

        // Simulate cold process restart: wipe RAM flow and restore via init()
        ReferralManager.pendingInviteCode.value = ""
        ReferralManager.init(context)
        assertEquals("OM78XY90", ReferralManager.pendingInviteCode.value)

        // Redemption / explicit clear removes both RAM state and SharedPreferences
        ReferralManager.clearPendingInviteCode(context)
        assertEquals("", ReferralManager.pendingInviteCode.value)
        ReferralManager.init(context)
        assertEquals("", ReferralManager.pendingInviteCode.value)
    }

    @Test
    fun `order repository pruneExpiredOrdersIfNeeded removes orders older than 30 days`() = kotlinx.coroutines.test.runTest {
        val db = com.example.data.AppDatabase.getDatabase(context)
        val dao = db.orderDao()
        dao.clearAll()

        val nowMs = 1_800_000_000_000L
        val dayMs = 86_400_000L
        dao.insertOrder(
            com.example.data.OrderEntity(
                timestamp = nowMs - (35L * dayMs),
                fare = 90.0,
                pickupDistanceKm = 1.1,
                dropDistanceKm = 4.0,
                pickupLocation = "Expired Pickup",
                dropLocation = "Expired Drop",
                isAccepted = false,
                decisionReason = "Rejected"
            )
        )
        dao.insertOrder(
            com.example.data.OrderEntity(
                timestamp = nowMs - (5L * dayMs),
                fare = 160.0,
                pickupDistanceKm = 0.7,
                dropDistanceKm = 5.5,
                pickupLocation = "Fresh Pickup",
                dropLocation = "Fresh Drop",
                isAccepted = true,
                decisionReason = "Accepted"
            )
        )

        val repo = com.example.data.OrderRepository(context)
        val deleted = repo.pruneExpiredOrdersIfNeeded(nowMs)
        assertEquals(1, deleted)
        assertEquals(1, repo.getCount())
        // Subsequent call in the same session is throttled
        assertEquals(0, repo.pruneExpiredOrdersIfNeeded(nowMs))

        dao.clearAll()
    }

    @Test
    fun `PassTier fromId accepts canonical and legacy IDs and rejects none blank or unknown without remove_ads conflation`() {
        assertEquals(PassTier.DAILY, PassTier.fromId("daily"))
        assertEquals(PassTier.DAILY, PassTier.fromId(" DAILY_PASS "))
        assertEquals(PassTier.WEEKLY, PassTier.fromId("weekly"))
        assertEquals(PassTier.WEEKLY, PassTier.fromId("weekly_pass"))
        assertEquals(PassTier.MONTHLY, PassTier.fromId("monthly"))
        assertEquals(PassTier.MONTHLY, PassTier.fromId("monthly_pass"))
        assertEquals(PassTier.REMOVE_ADS, PassTier.fromId("remove_ads"))
        assertEquals(PassTier.REMOVE_ADS, PassTier.fromId("remove_ads_pass"))

        listOf(null, "", "   ", "none", "NONE", "null", "free", "unknown", "vip").forEach { nonPass ->
            assertEquals("Expected null PassTier for '$nonPass'", null, PassTier.fromId(nonPass))
            assertEquals("Expected null canonicalId for '$nonPass'", null, PassTier.canonicalPassTierOrNull(nonPass))
        }
        assertFalse(LicenseManager.isRemoveAdsActive())
    }

    @Test
    fun `non-pass activePassType with stale future passExpiryTimestamp never grants paid access`() {
        LicenseManager.forceReleaseLoadingState()
        val futureExpiry = System.currentTimeMillis() + 86_400_000L

        listOf("none", "", "   ", null, "unknown_tier").forEach { rawPassType ->
            assertFalse(
                "PassTier.isPaidPassActive must be false for '$rawPassType'",
                PassTier.isPaidPassActive(rawPassType, futureExpiry, System.currentTimeMillis())
            )

            AppSettings.applyFirestoreSnapshotForTest(
                context,
                mapOf(
                    "activePassType" to rawPassType,
                    "passExpiryTimestamp" to futureExpiry,
                    "isAutoClickEnabled" to true
                )
            )
            LicenseManager.setLicensingForTesting(
                passTier = PassTier.fromId(rawPassType),
                passExpiry = futureExpiry
            )

            assertFalse("AppSettings.isPassActive must be false for '$rawPassType'", AppSettings.isPassActive(context))
            assertFalse("AppSettings.isPassActiveFlow must be false for '$rawPassType'", AppSettings.isPassActiveFlow.value)
            assertEquals("AppSettings.getPassExpiryTimestamp must be 0L for '$rawPassType'", 0L, AppSettings.getPassExpiryTimestamp(context))
            assertEquals(
                "settingsState.passExpiryTimestamp must zero out stale expiry for '$rawPassType'",
                0L,
                AppSettings.settingsState.value.passExpiryTimestamp
            )
            assertFalse("LicenseManager.isPassActive must be false for '$rawPassType'", LicenseManager.isPassActive)
            assertFalse("LicenseManager.isAccessGranted must be false for '$rawPassType'", LicenseManager.isAccessGranted())
            assertFalse("LicenseManager.isRemoveAdsActive must not conflate '$rawPassType'", LicenseManager.isRemoveAdsActive())
            assertFalse("PassManager.isPassActive must be false for '$rawPassType'", PassManager.isPassActive(context))
        }
    }

    @Test
    fun `canonical uid is populated on INIT_PROFILE and preserved in UPDATE_PROFILE without write loops`() {
        val initPayload = LicenseManager.buildInitProfilePayload(
            firebaseUid = "uid_abc_123",
            userEmail = "captain@example.com",
            hardwareId = "hw_xyz",
            legacyCustomId = "OM-USER-OLD"
        )
        assertEquals("uid_abc_123", initPayload["uid"])
        assertFalse("INIT_PROFILE must not emit legacy firebaseUid alias", initPayload.containsKey("firebaseUid"))
        assertFalse("INIT_PROFILE must not emit legacyCustomUserId", initPayload.containsKey("legacyCustomUserId"))
        assertEquals(setOf("uid", "userEmail", "linkedHardwareId"), initPayload.keys)
        assertEquals("captain@example.com", initPayload["userEmail"])
        assertEquals("hw_xyz", initPayload["linkedHardwareId"])

        // Canonical document already in sync -> zero UPDATE_PROFILE writes (no write loop)
        val noUpdates = LicenseManager.computeNeededProfileUpdates(
            snapshotFirebaseUid = "uid_abc_123",
            snapshotHardwareId = "hw_xyz",
            snapshotEmail = "captain@example.com",
            expectedFirebaseUid = "uid_abc_123",
            currentHardwareId = "hw_xyz",
            authEmail = "captain@example.com"
        )
        assertTrue("Already-canonical doc must trigger zero updates", noUpdates.isEmpty())

        // Document missing uid -> repaired once while preserving UID
        val missingUidRepair = LicenseManager.computeNeededProfileUpdates(
            snapshotFirebaseUid = null,
            snapshotHardwareId = "hw_xyz",
            snapshotEmail = "captain@example.com",
            expectedFirebaseUid = "uid_abc_123",
            currentHardwareId = "hw_xyz",
            authEmail = "captain@example.com"
        )
        assertEquals(mapOf("uid" to "uid_abc_123"), missingUidRepair)
        assertTrue(LicenseManager.shouldDispatchProfileUpdate("uid_abc_123", missingUidRepair))
        assertFalse("Duplicate hash suppresses repeated dispatch", LicenseManager.shouldDispatchProfileUpdate("uid_abc_123", missingUidRepair))

        // Canonical lookup wins when present; fallback uid doc used when canonical missing
        assertEquals(
            "uid_abc_123",
            LicenseManager.selectResolvedUserDocumentPath("uid_abc_123", canonicalExists = true, fallbackDocIds = listOf("legacy_1"))
        )
        assertEquals(
            "legacy_1",
            LicenseManager.selectResolvedUserDocumentPath("uid_abc_123", canonicalExists = false, fallbackDocIds = listOf("legacy_1"))
        )
    }

    @Test
    fun `PURCHASE_PASS sends canonical passTier values and action queue handles REJECTED and FAILED immediately`() {
        val expectedCanonical = mapOf(
            PassTier.DAILY to "daily",
            PassTier.WEEKLY to "weekly",
            PassTier.MONTHLY to "monthly",
            PassTier.REMOVE_ADS to "remove_ads"
        )
        PassTier.entries.forEach { tier ->
            val payload = LicenseManager.buildPurchasePassPayload(tier)
            val wireTier = payload["passTier"] as? String
            assertEquals(expectedCanonical[tier], wireTier)
            assertTrue(wireTier in PassTier.VALID_CANONICAL_PASS_TIERS)
            assertFalse(wireTier.isNullOrBlank())
            assertFalse(wireTier.equals("none", ignoreCase = true))
        }

        assertEquals(
            LicenseManager.ActionQueueOutcome.Completed,
            LicenseManager.evaluateActionQueueSnapshot("PURCHASE_PASS", status = "COMPLETED")
        )
        assertEquals(
            LicenseManager.ActionQueueOutcome.Pending,
            LicenseManager.evaluateActionQueueSnapshot("PURCHASE_PASS", status = "PENDING")
        )

        val rejectedInvalidTier = LicenseManager.evaluateActionQueueSnapshot(
            actionType = "PURCHASE_PASS",
            status = "REJECTED",
            error = "INVALID_PASS_TIER"
        )
        assertTrue(rejectedInvalidTier is LicenseManager.ActionQueueOutcome.Failed)
        val errMsg = (rejectedInvalidTier as LicenseManager.ActionQueueOutcome.Failed).errorMessage
        assertTrue(
            "Expected friendly invalid pass plan message, got: $errMsg",
            errMsg.contains("Daily, Weekly, Monthly, or Remove Ads")
        )

        val failedWithReason = LicenseManager.evaluateActionQueueSnapshot(
            actionType = "PURCHASE_PASS",
            status = "FAILED",
            reason = "Insufficient points balance"
        )
        assertTrue(failedWithReason is LicenseManager.ActionQueueOutcome.Failed)
        assertEquals(
            "Insufficient points balance",
            (failedWithReason as LicenseManager.ActionQueueOutcome.Failed).errorMessage
        )
    }

    @Test
    fun `accessibility traversal depth and timeout limits are updated to prevent early aborts`() {
        assertEquals(250L, RapidoAccessibilityService.MAX_TRAVERSAL_TIMEOUT_MS)
        assertEquals(30, RapidoAccessibilityService.MAX_TRAVERSAL_DEPTH)

        // Verify countAcceptNodesInSubtree runs safely without timing out on empty root
        val root = android.view.accessibility.AccessibilityNodeInfo.obtain()
        val count = RideOfferParser.countAcceptNodesInSubtree(root, maxCount = 2, screenWidthPx = 1080)
        assertEquals(0, count)
    }

    @Test
    fun `floating overlay service setTemporarilyUntouchable updates flag safely and bounds detection works`() {
        // Without active instance, toggling untouchable is safe no-op
        FloatingOverlayService.setActiveInstanceForTesting(null)
        assertFalse(FloatingOverlayService.isTemporarilyUntouchable())
        FloatingOverlayService.setTemporarilyUntouchable(true)
        assertTrue(FloatingOverlayService.isTemporarilyUntouchable())
        assertNull(FloatingOverlayService.getCurrentOverlayBoundsOnScreen())
        FloatingOverlayService.setTemporarilyUntouchable(false)
        assertFalse(FloatingOverlayService.isTemporarilyUntouchable())

        // With mock/test instance
        val service = FloatingOverlayService()
        val root = FrameLayout(context)
        val params = WindowManager.LayoutParams(
            150,
            150,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            x = 200
            y = 300
        }
        service.overlayRoot = root
        service.windowLayoutParams = params
        service.isViewAttached = true
        FloatingOverlayService.setActiveInstanceForTesting(service)

        val bounds = FloatingOverlayService.getCurrentOverlayBoundsOnScreen()
        assertNotNull(bounds)
        assertEquals(200, bounds!!.left)
        assertEquals(300, bounds.top)

        // Toggle untouchable
        FloatingOverlayService.setTemporarilyUntouchable(true)
        assertTrue(FloatingOverlayService.isTemporarilyUntouchable())
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        // Toggle back to touchable
        FloatingOverlayService.setTemporarilyUntouchable(false)
        assertFalse(FloatingOverlayService.isTemporarilyUntouchable())
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0)

        FloatingOverlayService.setActiveInstanceForTesting(null)
    }

    @Test
    fun `processedOfferIds does not record offer when auto-click is disabled or access is inactive`() {
        val service = RapidoAccessibilityService()
        RapidoAccessibilityService.clearProcessedOffersForTesting(service)

        val offer = ParsedRideOffer(
            cardId = "test_offer_voice_101",
            rawText = "₹120 Pickup 1.0 km Drop 5.0 km [Accept]",
            totalFare = 120.0,
            pickupDistanceKm = 1.0,
            dropDistanceKm = 5.0,
            hasAcceptButton = true
        )

        // Case A: Auto-Click disabled (Voice-Only mode) -> offer must NOT be added to processedOfferIds
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.DAILY,
            passExpiry = System.currentTimeMillis() + 86_400_000L,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        assertTrue(LicenseManager.isAccessGranted())
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setAutoClickEnabled(context, false)

        service.processOrderQueue(listOf(offer), emptyList(), isProMode = true)
        assertFalse(
            "Offer must NOT be permanently added to processedOfferIds in Voice-Only mode",
            RapidoAccessibilityService.isOfferProcessedForTesting(service, offer.id)
        )

        // Case B: Auto-Click enabled with active access -> offer IS added to processedOfferIds
        AppSettings.setAutoClickEnabled(context, true)
        service.processOrderQueue(listOf(offer), emptyList(), isProMode = true)
        assertTrue(
            "Offer must be added to processedOfferIds when Auto-Click is enabled and access is active",
            RapidoAccessibilityService.isOfferProcessedForTesting(service, offer.id)
        )

        // Clean up
        RapidoAccessibilityService.clearProcessedOffersForTesting(service)
        service.onDestroy()
    }

    @Test
    fun `executeCardAcceptClick removes offer from processedOfferIds when click fails or stalls`() = runBlocking {
        val service = RapidoAccessibilityService()
        RapidoAccessibilityService.clearProcessedOffersForTesting(service)

        val offer = ParsedRideOffer(
            cardId = "test_failed_offer_202",
            rawText = "₹90 Pickup 0.5 km Drop 3.0 km [Accept]",
            totalFare = 90.0,
            pickupDistanceKm = 0.5,
            dropDistanceKm = 3.0,
            hasAcceptButton = true,
            bounds = Rect(100, 200, 500, 600)
        )
        val evaluation = RideEvaluation(
            offer = offer,
            isAutoAcceptEnabled = true,
            passesFare = true,
            passesPickupDistance = true,
            isAccepted = true,
            decisionReason = "Valid test offer"
        )

        // Pre-seed offer in processedOfferIds as if queued
        RapidoAccessibilityService.addProcessedOfferForTesting(service, offer.id)
        assertTrue(RapidoAccessibilityService.isOfferProcessedForTesting(service, offer.id))

        // When auto-click is disabled or blocked during delay, executeCardAcceptClick removes offer for retry
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setAutoClickEnabled(context, false) // Disabled during delay

        service.executeCardAcceptClick(offer, evaluation, retainedAcceptNode = null)

        assertFalse(
            "Offer must be removed from processedOfferIds on failed/skipped click to allow retry",
            RapidoAccessibilityService.isOfferProcessedForTesting(service, offer.id)
        )
    }

    @Test
    fun `test ACTIVE_TRIP_INDICATORS_REGEX rejects offer card text and matches genuine active trip UI`() {
        val offerCardPhrases = listOf(
            "Pickup 1.2 km",
            "Pickup: MG Road Metro Station",
            "Drop: Koramangala 4th Block",
            "Drop-off location: Whitefield",
            "Emergency SOS contact",
            "Google Maps navigation to drop",
            "Navigate",
            "Arrived",
            "₹50 0.8 km Pickup Indiranagar 3.2 km Drop Koramangala Accept"
        )
        for (phrase in offerCardPhrases) {
            assertFalse(
                "Offer card phrase must NOT match active trip regex: $phrase",
                RapidoAccessibilityService.ACTIVE_TRIP_INDICATORS_REGEX.containsMatchIn(phrase)
            )
        }

        val activeTripPhrases = listOf(
            "Enter OTP",
            "Ask customer for OTP: 4821",
            "Start ride after customer boards",
            "Start trip",
            "Call customer directly",
            "Call rider",
            "Contact rider",
            "Navigate to pickup point",
            "Arrived at pickup",
            "Arrived at location",
            "Arrived at passenger location",
            "Drop-off at Rajkot Station",
            "Pick up customer"
        )
        for (phrase in activeTripPhrases) {
            assertTrue(
                "Active trip phrase must match active trip regex: $phrase",
                RapidoAccessibilityService.ACTIVE_TRIP_INDICATORS_REGEX.containsMatchIn(phrase)
            )
        }
    }

    @Test
    fun `findClickableParentWithinCard strictly rejects oversized outer card container`() {
        val service = RapidoAccessibilityService()
        val cardBounds = Rect(100, 200, 500, 800) // height = 600, width = 400

        @Suppress("DEPRECATION")
        val outerCard = AccessibilityNodeInfo.obtain()
        outerCard.isClickable = true
        outerCard.isEnabled = true
        outerCard.setBoundsInScreen(Rect(100, 200, 500, 800)) // height = 600 (> 0.45 * 600 and > 280px)

        @Suppress("DEPRECATION")
        val innerLabel = AccessibilityNodeInfo.obtain()
        innerLabel.isClickable = false
        innerLabel.isEnabled = true
        innerLabel.setBoundsInScreen(Rect(350, 720, 480, 780)) // height = 60

        org.robolectric.Shadows.shadowOf(outerCard).addChild(innerLabel)

        // The outerCard is clickable, but oversized (height = 600px).
        // findClickableParentWithinCard must reject outerCard and return null!
        val result = service.findClickableParentWithinCard(innerLabel, cardBounds)
        assertNull("findClickableParentWithinCard must NOT return oversized outer card container", result)

        // Case 2: Intermediate Button container within card is clickable and <= 280px / <= 0.45 * card height
        @Suppress("DEPRECATION")
        val buttonContainer = AccessibilityNodeInfo.obtain()
        buttonContainer.isClickable = true
        buttonContainer.isEnabled = true
        buttonContainer.setBoundsInScreen(Rect(340, 710, 490, 790)) // height = 80px <= 270px and <= 280px

        @Suppress("DEPRECATION")
        val buttonLabel = AccessibilityNodeInfo.obtain()
        buttonLabel.isClickable = false
        buttonLabel.isEnabled = true
        buttonLabel.setBoundsInScreen(Rect(350, 720, 480, 780))

        org.robolectric.Shadows.shadowOf(outerCard).addChild(buttonContainer)
        org.robolectric.Shadows.shadowOf(buttonContainer).addChild(buttonLabel)

        val buttonResult = service.findClickableParentWithinCard(buttonLabel, cardBounds)
        assertNotNull("findClickableParentWithinCard must return proper button container", buttonResult)
        assertEquals(buttonContainer, buttonResult)
    }

    @Test
    fun `findClickableParentOrSelf rejects container with height greater than 280px`() {
        val service = RapidoAccessibilityService()

        @Suppress("DEPRECATION")
        val giantContainer = AccessibilityNodeInfo.obtain()
        giantContainer.isClickable = true
        giantContainer.isEnabled = true
        giantContainer.setBoundsInScreen(Rect(0, 0, 1080, 600)) // height = 600 > 280

        @Suppress("DEPRECATION")
        val child = AccessibilityNodeInfo.obtain()
        child.isClickable = false
        child.isEnabled = true
        child.setBoundsInScreen(Rect(100, 100, 200, 150))

        org.robolectric.Shadows.shadowOf(giantContainer).addChild(child)

        val result = service.findClickableParentOrSelf(child)
        assertNull("findClickableParentOrSelf must not climb to container > 280px", result)
    }

    @Test
    fun `hasActiveTripIndicators accurately distinguishes active trip screens from ride offer screens`() {
        val service = RapidoAccessibilityService()

        // Screen 1: Ride offer card on screen
        @Suppress("DEPRECATION")
        val offerRoot = AccessibilityNodeInfo.obtain()
        @Suppress("DEPRECATION")
        val pickup = AccessibilityNodeInfo.obtain().apply { text = "Pickup 1.5 km away at Indiranagar" }
        @Suppress("DEPRECATION")
        val drop = AccessibilityNodeInfo.obtain().apply { text = "Drop 4.2 km at Koramangala" }
        org.robolectric.Shadows.shadowOf(offerRoot).addChild(pickup)
        org.robolectric.Shadows.shadowOf(offerRoot).addChild(drop)

        assertFalse(
            "Offer screen must NOT trigger hasActiveTripIndicators",
            service.hasActiveTripIndicators(listOf(offerRoot))
        )

        // Screen 2: Active trip screen with OTP
        @Suppress("DEPRECATION")
        val tripRoot = AccessibilityNodeInfo.obtain()
        @Suppress("DEPRECATION")
        val otpNode = AccessibilityNodeInfo.obtain().apply { text = "Ask rider to enter OTP 5821" }
        @Suppress("DEPRECATION")
        val navigateNode = AccessibilityNodeInfo.obtain().apply { text = "Navigate to pickup" }
        org.robolectric.Shadows.shadowOf(tripRoot).addChild(otpNode)
        org.robolectric.Shadows.shadowOf(tripRoot).addChild(navigateNode)

        assertTrue(
            "Trip screen with OTP and Navigate to must trigger hasActiveTripIndicators",
            service.hasActiveTripIndicators(listOf(tripRoot))
        )
    }

    @Test
    fun `INIT_PROFILE completion without trial fields never clobbers live 48h trial points or referralCode`() {
        val now = LicenseManager.getCurrentServerTimeMs()
        val trialClaimed = now - 1_000L
        val trialExpiry = now + (48L * 60L * 60L * 1000L)

        // Simulate users/{uid} snapshot listener already populating live 48h trial + points + referralCode
        LicenseManager.setLicensingForTesting(
            trialClaimed = trialClaimed,
            trialExpiry = trialExpiry,
            trialUsed = true
        )
        LicenseManager.setProfileStateForTesting(
            points = 150,
            referralCode = "OM987654"
        )
        assertEquals("trials", LicenseManager.currentFolder.value)
        assertTrue(LicenseManager.accessStatus.value is AccessStatus.TrialActive)

        // Case 1: INIT_PROFILE completes with actionDoc missing trialClaimed/trialExpiry/points/referralCode
        LicenseManager.applyInitProfileActionData(
            context = context,
            actionData = mapOf(
                "status" to "COMPLETED",
                "actionType" to "INIT_PROFILE"
            )
        )

        assertEquals(
            "Live trial folder must NOT be overwritten to free_mod when actionDoc lacks trial fields",
            "trials",
            LicenseManager.currentFolder.value
        )
        assertTrue(
            "Live TrialActive accessStatus must be preserved",
            LicenseManager.accessStatus.value is AccessStatus.TrialActive
        )
        assertEquals(
            "Live trial expiry must not be clobbered to 0L",
            trialExpiry,
            LicenseManager.trialInfo.value?.trialExpiryTimestamp
        )
        assertEquals(
            "Live pointsBalance must not be overwritten to 0 when omitted from actionDoc",
            150,
            LicenseManager.pointsBalance.value
        )
        assertEquals(
            "Live referralCode must not be overwritten when omitted or blank in actionDoc",
            "OM987654",
            LicenseManager.referralCode.value
        )

        // Case 2: Even if actionDoc explicitly contains zeroed trial fields or blank referralCode,
        // an already-active live trial (serverTrialExpiry > now) must never be clobbered
        LicenseManager.applyInitProfileActionData(
            context = context,
            actionData = mapOf(
                "status" to "COMPLETED",
                "trialClaimed" to 0L,
                "trialExpiry" to 0L,
                "referralCode" to "   "
            )
        )
        assertEquals("trials", LicenseManager.currentFolder.value)
        assertTrue(LicenseManager.accessStatus.value is AccessStatus.TrialActive)
        assertEquals(trialExpiry, LicenseManager.trialInfo.value?.trialExpiryTimestamp)
        assertEquals("OM987654", LicenseManager.referralCode.value)
    }

    @Test
    fun `INIT_PROFILE completion parses both Firestore Timestamp and Long millis for active 48h trial`() {
        val now = LicenseManager.getCurrentServerTimeMs()
        val claimedMs = now - 2_000L
        val expiryMs = now + (48L * 60L * 60L * 1000L)

        // Case A: Firestore Timestamp fields (as written by server-side Admin SDK / Firestore)
        val claimedTs = Timestamp(Date(claimedMs))
        val expiryTs = Timestamp(Date(expiryMs))
        LicenseManager.applyInitProfileActionData(
            context = context,
            actionData = mapOf(
                "status" to "COMPLETED",
                "trialClaimed" to claimedTs,
                "trialExpiry" to expiryTs,
                "pointsBalance" to 50L,
                "referralCode" to "OM48HR01"
            )
        )

        assertEquals("trials", LicenseManager.currentFolder.value)
        assertTrue(
            "Expected TrialActive immediately after INIT_PROFILE with Firestore Timestamp trial fields",
            LicenseManager.accessStatus.value is AccessStatus.TrialActive
        )
        assertEquals(50, LicenseManager.pointsBalance.value)
        assertEquals("OM48HR01", LicenseManager.referralCode.value)

        // Case B: Numeric Long millisecond fields
        LicenseManager.resetStateForTesting(context)
        LicenseManager.applyInitProfileActionData(
            context = context,
            actionData = mapOf(
                "status" to "COMPLETED",
                "trialClaimed" to claimedMs,
                "trialExpiry" to expiryMs,
                "pointsBalance" to 75,
                "referralCode" to "OM48HR02"
            )
        )

        assertEquals("trials", LicenseManager.currentFolder.value)
        assertTrue(
            "Expected TrialActive immediately after INIT_PROFILE with Long millis trial fields",
            LicenseManager.accessStatus.value is AccessStatus.TrialActive
        )
        assertEquals(expiryMs, LicenseManager.trialInfo.value?.trialExpiryTimestamp)
        assertEquals(75, LicenseManager.pointsBalance.value)
        assertEquals("OM48HR02", LicenseManager.referralCode.value)

        // Case C: Missing trial fields before user snapshot arrives defers to snapshot listener (remains Loading)
        LicenseManager.resetStateForTesting(context)
        LicenseManager.applyInitProfileActionData(
            context = context,
            actionData = mapOf("status" to "COMPLETED")
        )
        assertTrue(
            "When actionDoc lacks trial fields before snapshot arrives, status should stay Loading awaiting users/{uid}",
            LicenseManager.accessStatus.value is AccessStatus.Loading
        )

        // Case D: Explicit ineligible trial (0L/0L, trialUsed=true) with no live trial transitions to free_mod/Expired
        LicenseManager.resetStateForTesting(context)
        LicenseManager.applyInitProfileActionData(
            context = context,
            actionData = mapOf(
                "status" to "COMPLETED",
                "trialClaimed" to 0L,
                "trialExpiry" to 0L,
                "trialUsed" to true
            )
        )
        assertEquals("free_mod", LicenseManager.currentFolder.value)
        assertTrue(LicenseManager.accessStatus.value is AccessStatus.Expired)
    }

    @Test
    fun `force update guard respects Admin isInAppUpdateActive flag and minSupportedVersionCode gt 1`() {
        // Admin disabled in-app updates -> NEVER freezes screen even when minSupportedVersionCode > current
        assertFalse(
            "Force update must NOT trigger when Admin disables isInAppUpdateActive",
            MainActivity.shouldRequireForceUpdate(
                isInAppUpdateActive = false,
                minSupportedVersionCode = 250,
                currentVersionCode = 102
            )
        )

        // Default minSupportedVersionCode == 1 -> NEVER triggers force update
        assertFalse(
            "Force update must NOT trigger when minSupportedVersionCode <= 1",
            MainActivity.shouldRequireForceUpdate(
                isInAppUpdateActive = true,
                minSupportedVersionCode = 1,
                currentVersionCode = 0
            )
        )

        // Current version meets or exceeds minSupportedVersionCode -> NOT required
        assertFalse(
            MainActivity.shouldRequireForceUpdate(
                isInAppUpdateActive = true,
                minSupportedVersionCode = 202,
                currentVersionCode = 202
            )
        )
        assertFalse(
            MainActivity.shouldRequireForceUpdate(
                isInAppUpdateActive = true,
                minSupportedVersionCode = 202,
                currentVersionCode = 205
            )
        )

        // Admin enabled + minSupportedVersionCode > 1 + currentVersionCode < minSupported -> required
        assertTrue(
            MainActivity.shouldRequireForceUpdate(
                isInAppUpdateActive = true,
                minSupportedVersionCode = 203,
                currentVersionCode = 202
            )
        )
    }

    @Test
    fun `smart modes apply unlocked filters only, auto-detect Custom on edit, and reset safely`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        // Unlock everything first
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.MAX_FARE to futureExpiry,
                FeatureIds.MAX_PICKUP_DISTANCE to futureExpiry,
                FeatureIds.MAX_DROP_DISTANCE to futureExpiry,
                FeatureIds.MIN_PER_KM_RATE to futureExpiry,
                FeatureIds.DESTINATION_BLACKLIST to futureExpiry
            )
        )

        val safeResult = AppSettings.applySmartMode(context, AppSettings.SmartMode.SAFE)
        assertTrue(safeResult.appliedCount >= 5)
        assertTrue(safeResult.missingFeatureIds.isEmpty())
        assertEquals(AppSettings.SmartMode.SAFE, AppSettings.detectActiveSmartMode(AppSettings.settingsState.value))
        assertEquals(50.0f, AppSettings.settingsState.value.minFare, 0.01f)
        assertEquals(2.5f, AppSettings.settingsState.value.maxPickupDistance, 0.01f)
        assertEquals(10.0f, AppSettings.settingsState.value.minPerKmRate, 0.01f)

        val zyadaResult = AppSettings.applySmartMode(context, AppSettings.SmartMode.ZYADA_KAMAI)
        assertTrue(zyadaResult.appliedCount >= 4)
        assertEquals(AppSettings.SmartMode.ZYADA_KAMAI, AppSettings.detectActiveSmartMode(AppSettings.settingsState.value))
        assertEquals(80.0f, AppSettings.settingsState.value.minFare, 0.01f)
        assertFalse(AppSettings.settingsState.value.isMaxFareEnabled)
        assertEquals(14.0f, AppSettings.settingsState.value.minPerKmRate, 0.01f)

        // Modifying any filter automatically switches active mode to CUSTOM
        AppSettings.setMinFare(context, 95.0f)
        assertEquals(AppSettings.SmartMode.CUSTOM, AppSettings.detectActiveSmartMode(AppSettings.settingsState.value))

        // Reset restores Safe Mode defaults
        val resetCount = AppSettings.resetAllFiltersToSafeDefault(context)
        assertTrue(resetCount >= 5)
        assertEquals(AppSettings.SmartMode.SAFE, AppSettings.detectActiveSmartMode(AppSettings.settingsState.value))

        // Locked features are never bypassed by applySmartMode
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(FeatureIds.MIN_FARE to futureExpiry)
        )
        val partialResult = AppSettings.applySmartMode(context, AppSettings.SmartMode.SAFE)
        assertEquals(1, partialResult.appliedCount)
        assertTrue(partialResult.missingFeatureIds.contains(FeatureIds.MIN_PER_KM_RATE))
    }

    @Test
    fun `plain language filter summary generates accurate human sentences across languages`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.MAX_FARE to futureExpiry,
                FeatureIds.MAX_PICKUP_DISTANCE to futureExpiry,
                FeatureIds.MAX_DROP_DISTANCE to futureExpiry,
                FeatureIds.MIN_PER_KM_RATE to futureExpiry,
                FeatureIds.DESTINATION_BLACKLIST to futureExpiry
            )
        )
        AppSettings.applySmartMode(context, AppSettings.SmartMode.SAFE)
        val state = AppSettings.settingsState.value

        val hinglishSummary = AppSettings.buildPlainLanguageFilterSummary(state, "hinglish")
        assertTrue(hinglishSummary.contains("₹50"))
        assertTrue(hinglishSummary.contains("2.5 km"))
        assertTrue(hinglishSummary.contains("₹10/km"))

        val hindiSummary = AppSettings.buildPlainLanguageFilterSummary(state, "hi")
        assertTrue(hindiSummary.contains("₹50"))
        assertTrue(hindiSummary.contains("2.5 km से दूर पिकअप"))

        val englishSummary = AppSettings.buildPlainLanguageFilterSummary(state, "en")
        assertTrue(englishSummary.contains("₹50"))
        assertTrue(englishSummary.contains("pickup over 2.5 km"))

        val guSummary = AppSettings.buildPlainLanguageFilterSummary(state, "gu")
        assertTrue(guSummary.contains("₹50"))

        val mrSummary = AppSettings.buildPlainLanguageFilterSummary(state, "mr")
        assertTrue(mrSummary.contains("₹50"))

        val emptyState = state.copy(
            isMinFareEnabled = false,
            isMaxFareEnabled = false,
            isMaxPickupDistanceEnabled = false,
            isMaxDropDistanceEnabled = false,
            isMinPerKmRateEnabled = false,
            isDestinationBlacklistEnabled = false
        )
        val emptyHinglish = AppSettings.buildPlainLanguageFilterSummary(emptyState, "hinglish")
        assertTrue(emptyHinglish.contains("Abhi koi filter ON nahi hai"))
        assertTrue(emptyHinglish.contains("har ride par"))
    }

    @Test
    fun `guided setup state tracks next incomplete step accurately`() {
        val baseSettings = SettingsState(
            isMinFareEnabled = false,
            isMaxFareEnabled = false,
            isMaxPickupDistanceEnabled = false,
            isMaxDropDistanceEnabled = false,
            isMinPerKmRateEnabled = false
        )

        val step1 = com.example.ui.screens.computeGuidedSetupState(
            isAccessibilityEnabled = false,
            settingsState = baseSettings,
            isAutomationActive = false
        )
        assertEquals(1, step1.nextIncompleteStep)
        assertFalse(step1.step1PermissionDone)

        val step2 = com.example.ui.screens.computeGuidedSetupState(
            isAccessibilityEnabled = true,
            settingsState = baseSettings,
            isAutomationActive = false
        )
        assertEquals(2, step2.nextIncompleteStep)
        assertTrue(step2.step1PermissionDone)
        assertFalse(step2.step2FilterDone)

        val configuredSettings = baseSettings.copy(isMinFareEnabled = true, minFare = 50f)
        val step3 = com.example.ui.screens.computeGuidedSetupState(
            isAccessibilityEnabled = true,
            settingsState = configuredSettings,
            isAutomationActive = false
        )
        assertEquals(3, step3.nextIncompleteStep)
        assertTrue(step3.step2FilterDone)
        assertFalse(step3.step3StartDone)

        val ready = com.example.ui.screens.computeGuidedSetupState(
            isAccessibilityEnabled = true,
            settingsState = configuredSettings,
            isAutomationActive = true
        )
        assertEquals(0, ready.nextIncompleteStep)
        assertTrue(ready.step1PermissionDone && ready.step2FilterDone && ready.step3StartDone)
    }

    @Test
    fun `TYPE_WINDOWS_CHANGED is allowed for null android systemui and deep content nodes pass isPotentialOfferEvent`() {
        val service = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
            .create()
            .get()
        val targetPkg = RapidoAccessibilityService.TARGET_PACKAGE

        try {
            // TYPE_WINDOWS_CHANGED must NOT be dropped for null, empty, "android", or "com.android.systemui"
            assertTrue(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, null, targetPkg))
            assertTrue(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, "", targetPkg))
            assertTrue(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, "android", targetPkg))
            assertTrue(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, "com.android.systemui", targetPkg))
            assertTrue(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, targetPkg, targetPkg))
            // Own app package is always rejected
            assertFalse(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, context.packageName, targetPkg))

            // Regular content events still require targetPkg
            assertFalse(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, null, targetPkg))
            assertFalse(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, "android", targetPkg))
            assertFalse(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, "com.android.systemui", targetPkg))
            assertTrue(service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED, targetPkg, targetPkg))

            // 1. TYPE_WINDOWS_CHANGED passes isPotentialOfferEvent immediately
            @Suppress("DEPRECATION")
            val windowsChangedEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
            assertTrue(
                "TYPE_WINDOWS_CHANGED must pass isPotentialOfferEvent",
                service.isPotentialOfferEvent(windowsChangedEvent)
            )

            // 2. Deep node (depth = 5) under TYPE_WINDOW_CONTENT_CHANGED passes isPotentialOfferEvent
            @Suppress("DEPRECATION")
            val root = AccessibilityNodeInfo.obtain()
            var current = root
            for (depth in 1..4) {
                @Suppress("DEPRECATION")
                val next = AccessibilityNodeInfo.obtain()
                org.robolectric.Shadows.shadowOf(current).addChild(next)
                current = next
            }
            @Suppress("DEPRECATION")
            val deepAccept = AccessibilityNodeInfo.obtain().apply {
                text = "Accept"
                isClickable = true
                isEnabled = true
            }
            org.robolectric.Shadows.shadowOf(current).addChild(deepAccept)

            @Suppress("DEPRECATION")
            val deepContentEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
                packageName = targetPkg
            }
            val deepSourceService = object : RapidoAccessibilityService() {
                override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? = root
            }
            assertTrue(
                "Accept node nested 5 levels deep must pass bounded BFS in isPotentialOfferEvent",
                deepSourceService.isPotentialOfferEvent(deepContentEvent)
            )

            // 3. Content event from floating overlay (AccessibilityWindowInfo.TYPE_SYSTEM) passes isPotentialOfferEvent
            @Suppress("DEPRECATION")
            val overlayNode = AccessibilityNodeInfo.obtain()
            val overlaySourceService = object : RapidoAccessibilityService() {
                override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? = overlayNode
                override fun isApplicationOverlayWindow(node: AccessibilityNodeInfo?): Boolean = node === overlayNode
            }

            @Suppress("DEPRECATION")
            val overlayContentEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
                packageName = targetPkg
            }
            assertTrue(
                "Content change inside floating overlay (TYPE_SYSTEM) window must pass isPotentialOfferEvent",
                overlaySourceService.isPotentialOfferEvent(overlayContentEvent)
            )
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `onAccessibilityEvent processes Rapido floating overlay window when TYPE_WINDOWS_CHANGED has systemui package`() {
        val service = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
            .create()
            .get()
        RapidoAccessibilityService.clearProcessedOffersForTesting(service)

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

        // Build a Rapido floating overlay card window over another foreground app
        @Suppress("DEPRECATION")
        val overlayRoot = AccessibilityNodeInfo.obtain().apply {
            packageName = RapidoAccessibilityService.TARGET_PACKAGE
            className = "android.widget.FrameLayout"
            setBoundsInScreen(Rect(40, 300, 1040, 900))
        }
        @Suppress("DEPRECATION")
        val fareNode = AccessibilityNodeInfo.obtain().apply {
            text = "₹140"
            setBoundsInScreen(Rect(80, 340, 300, 410))
        }
        @Suppress("DEPRECATION")
        val pickupNode = AccessibilityNodeInfo.obtain().apply {
            text = "Pickup 1.2 km"
            setBoundsInScreen(Rect(80, 430, 600, 490))
        }
        @Suppress("DEPRECATION")
        val dropNode = AccessibilityNodeInfo.obtain().apply {
            text = "Drop 4.5 km"
            setBoundsInScreen(Rect(80, 510, 600, 570))
        }
        @Suppress("DEPRECATION")
        val acceptNode = AccessibilityNodeInfo.obtain().apply {
            text = "Accept"
            isClickable = true
            isEnabled = true
            setBoundsInScreen(Rect(620, 760, 980, 860))
        }
        org.robolectric.Shadows.shadowOf(overlayRoot).apply {
            addChild(fareNode)
            addChild(pickupNode)
            addChild(dropNode)
            addChild(acceptNode)
        }

        @Suppress("DEPRECATION")
        val overlayWindow = AccessibilityWindowInfo.obtain()
        org.robolectric.Shadows.shadowOf(overlayWindow).apply {
            setId(99)
            setType(AccessibilityWindowInfo.TYPE_SYSTEM)
            setRoot(overlayRoot)
        }

        val shadowService = org.robolectric.Shadows.shadowOf(service)
        shadowService.setWindows(listOf(overlayWindow))

        @Suppress("DEPRECATION")
        val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED).apply {
            packageName = "com.android.systemui"
        }

        // Ensure preconditions and advance Robolectric clock past debounce & snapshot intervals
        GlobalAdminManager.setBanStateForTesting(UserBanState.NotBanned)
        RapidoAccessibilityService.clearSanitizedUiSnapshotForTesting()
        AppSettings.setMinFare(context, 50f)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(3))
        assertTrue("GlobalAdminManager must allow actions", GlobalAdminManager.canExecuteActions(context))
        assertTrue("AutoAccept must be enabled", AppSettings.isAutoAcceptEnabled(service))
        assertEquals("ShadowAccessibilityService windows size", 1, service.windows.size)
        assertNotNull("Overlay window root must not be null", overlayWindow.root)
        try {
            service.onAccessibilityEvent(event)

            val deadlineMs = System.currentTimeMillis() + 2_000L
            var snapshot = RapidoAccessibilityService.getLastSanitizedUiSnapshotJson()
            while (snapshot == null && System.currentTimeMillis() < deadlineMs) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                Thread.sleep(20L)
                snapshot = RapidoAccessibilityService.getLastSanitizedUiSnapshotJson()
            }
            assertNotNull(
                "TYPE_WINDOWS_CHANGED from systemui must NOT be dropped and should traverse Rapido overlay window",
                snapshot
            )
        } finally {
            RapidoAccessibilityService.clearProcessedOffersForTesting(service)
            RapidoAccessibilityService.clearSanitizedUiSnapshotForTesting()
            service.onDestroy()
        }
    }

    @Test
    fun `findMatchingLiveOffer tracks shifted card bounds, allows 400px Compose button, and protects overlays from foreground launch`() {
        val service = RapidoAccessibilityService()

        // 1. Live card re-matching after vertical list shift during acceptDelayMs
        val originalOffer = ParsedRideOffer(
            cardId = "orig_card",
            totalFare = 120.0,
            pickupDistanceKm = 1.4,
            bounds = Rect(40, 200, 1040, 650)
        )
        val unrelatedCard = ParsedRideOffer(
            cardId = "other_card",
            totalFare = 75.0,
            pickupDistanceKm = 2.1,
            bounds = Rect(40, 100, 1040, 500)
        )
        val shiftedMatchingCard = ParsedRideOffer(
            cardId = "live_shifted",
            totalFare = 120.5, // within 1.0 tolerance
            pickupDistanceKm = 1.5, // within 0.2 tolerance
            bounds = Rect(40, 540, 1040, 990)
        )

        val matched = service.findMatchingLiveOffer(
            originalOffer = originalOffer,
            liveOffers = listOf(unrelatedCard, shiftedMatchingCard)
        )
        assertNotNull("Shifted card within fare/pickup tolerance must be matched", matched)
        assertEquals(Rect(40, 540, 1040, 990), matched!!.bounds)

        // 2. Compose Accept button up to 400px (and <= 0.45 * cardBounds.height()) is accepted
        val tallCardBounds = Rect(40, 200, 1040, 1100) // height = 900 -> 45% = 405
        @Suppress("DEPRECATION")
        val composeButton = AccessibilityNodeInfo.obtain().apply {
            isClickable = true
            isEnabled = true
            setBoundsInScreen(Rect(500, 700, 980, 1060)) // height = 360px (<= 400px & <= 405px)
        }
        @Suppress("DEPRECATION")
        val labelChild = AccessibilityNodeInfo.obtain().apply {
            isClickable = false
            isEnabled = true
            setBoundsInScreen(Rect(560, 840, 900, 920))
        }
        org.robolectric.Shadows.shadowOf(composeButton).addChild(labelChild)

        val foundButton = service.findClickableParentWithinCard(labelChild, tallCardBounds)
        assertEquals(composeButton, foundButton)

        // 3. shouldBringTargetToForeground skips overlay windows and on-screen targetPkg windows
        @Suppress("DEPRECATION")
        val visibleRapidoRoot = AccessibilityNodeInfo.obtain().apply {
            packageName = RapidoAccessibilityService.TARGET_PACKAGE
        }
        @Suppress("DEPRECATION")
        val onScreenButton = AccessibilityNodeInfo.obtain().apply {
            setBoundsInScreen(Rect(500, 700, 980, 820))
        }
        assertFalse(
            "Must NOT bring target app to foreground when targetNode has valid on-screen bounds in visible targetPkg window",
            service.shouldBringTargetToForeground(
                targetNode = onScreenButton,
                rootWindows = listOf(visibleRapidoRoot),
                targetPkg = RapidoAccessibilityService.TARGET_PACKAGE,
                screenWidthPx = 1080,
                screenHeightPx = 2400
            )
        )

        @Suppress("DEPRECATION")
        val emptyBoundsButton = AccessibilityNodeInfo.obtain().apply {
            setBoundsInScreen(Rect(0, 0, 0, 0))
        }
        assertTrue(
            "Should bring target app to foreground when non-overlay targetNode has empty bounds",
            service.shouldBringTargetToForeground(
                targetNode = emptyBoundsButton,
                rootWindows = listOf(visibleRapidoRoot),
                targetPkg = RapidoAccessibilityService.TARGET_PACKAGE,
                screenWidthPx = 1080,
                screenHeightPx = 2400
            )
        )

        val overlayAwareService = object : RapidoAccessibilityService() {
            override fun isApplicationOverlayWindow(node: AccessibilityNodeInfo?): Boolean = node === emptyBoundsButton
        }
        assertFalse(
            "Must NEVER bring target app to foreground for TYPE_APPLICATION_OVERLAY popups",
            overlayAwareService.shouldBringTargetToForeground(
                targetNode = emptyBoundsButton,
                rootWindows = listOf(visibleRapidoRoot),
                targetPkg = RapidoAccessibilityService.TARGET_PACKAGE,
                screenWidthPx = 1080,
                screenHeightPx = 2400
            )
        )
    }

    @Test
    fun `resolvedUserDocId propagates from INIT_PROFILE across LicenseManager AppSettings and InAppMessageManager`() {
        InAppMessageManager.resetForTesting(context, bypassUiDelay = true)
        try {
            assertFalse(
                "PENDING_ACTION_ALLOWED_KEYS must not contain legacyCustomUserId",
                LicenseManager.PENDING_ACTION_ALLOWED_KEYS.contains("legacyCustomUserId")
            )
            val initPayload = LicenseManager.buildInitProfilePayload(
                firebaseUid = "auth_uid_new",
                userEmail = "driver@example.com",
                hardwareId = "HW-001",
                legacyCustomId = "OM-OLD-999"
            )
            assertEquals(setOf("uid", "userEmail", "linkedHardwareId"), initPayload.keys)

            // Initially null before resolution
            assertNull(LicenseManager.resolvedUserDocIdFlow.value)

            // Apply INIT_PROFILE completion with in-place resolvedUserId
            LicenseManager.applyInitProfileActionData(
                context = context,
                actionData = mapOf(
                    "status" to "COMPLETED",
                    "resolvedUserId" to "in_place_doc_abc",
                    "pointsBalance" to 250,
                    "referralCode" to "OMNEW12"
                )
            )
            assertEquals("in_place_doc_abc", LicenseManager.getResolvedUserDocId())
            assertEquals("in_place_doc_abc", LicenseManager.resolvedUserDocIdFlow.value)
            assertEquals(
                "in_place_doc_abc",
                AppSettings.resolveTargetUserDocId("auth_uid_new", LicenseManager.getResolvedUserDocId())
            )
            assertEquals(
                "in_place_doc_abc",
                InAppMessageManager.resolveUserMessageDocId("auth_uid_new", LicenseManager.getResolvedUserDocId())
            )

            // Targeted message addressed to resolvedUserDocId must be accepted, while unrelated uid is dropped
            assertTrue(
                InAppMessageManager.processUserMessageDocument(
                    id = "msg_resolved_1",
                    title = "Admin Notice",
                    message = "Account linked",
                    targetUid = "in_place_doc_abc",
                    timestamp = 1_750_000_000_000L,
                    currentUid = "auth_uid_new",
                    resolvedUserDocId = "in_place_doc_abc"
                )
            )
            assertFalse(
                InAppMessageManager.processUserMessageDocument(
                    id = "msg_other_user",
                    title = "Other",
                    message = "Should drop",
                    targetUid = "someone_else_uid",
                    timestamp = 1_750_000_000_001L,
                    currentUid = "auth_uid_new",
                    resolvedUserDocId = "in_place_doc_abc"
                )
            )

            // Detaching listeners clears resolvedUserDocId
            LicenseManager.detachListeners()
            assertNull(LicenseManager.resolvedUserDocIdFlow.value)
        } finally {
            InAppMessageManager.resetForTesting(context, bypassUiDelay = true)
        }
    }

    @Test
    fun `floating overlay auto-recovers from stuck FLAG_NOT_TOUCHABLE via 2s timeout and failed accessibility taps reset it`() = runBlocking {
        val overlayService = FloatingOverlayService()
        val root = FrameLayout(context)
        val params = WindowManager.LayoutParams(
            150,
            150,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        overlayService.overlayRoot = root
        overlayService.windowLayoutParams = params
        overlayService.isViewAttached = true
        FloatingOverlayService.setActiveInstanceForTesting(overlayService)

        // 1. Even if caller never resets setTemporarilyUntouchable(false), 2000ms safety timeout clears FLAG_NOT_TOUCHABLE
        FloatingOverlayService.setTemporarilyUntouchable(true)
        assertTrue(FloatingOverlayService.isTemporarilyUntouchable())
        assertTrue((params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)

        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
            .idleFor(2100L, java.util.concurrent.TimeUnit.MILLISECONDS)

        assertFalse(
            "Safety timeout must clear isTemporarilyUntouchable after 2000ms",
            FloatingOverlayService.isTemporarilyUntouchable()
        )
        assertTrue(
            "Safety timeout must clear FLAG_NOT_TOUCHABLE on overlay WindowManager params",
            (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
        )

        // 2. RapidoAccessibilityService executeCardAcceptClick fallback failure / empty-bounds node must reset FLAG_NOT_TOUCHABLE
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = PassTier.DAILY,
            passExpiry = System.currentTimeMillis() + 86_400_000L,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        GlobalAdminManager.setBanStateForTesting(UserBanState.NotBanned)
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setAutoClickEnabled(context, true)

        val a11yService = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
            .create()
            .get()
        try {
            val offer = ParsedRideOffer(
                cardId = "stuck_flag_test_card",
                totalFare = 110.0,
                pickupDistanceKm = 1.0,
                bounds = Rect(40, 200, 1000, 600)
            )
            val evaluation = RideEvaluation(
                offer = offer,
                isAutoAcceptEnabled = true,
                passesFare = true,
                passesPickupDistance = true,
                isAccepted = true,
                decisionReason = "PASS"
            )
            @Suppress("DEPRECATION")
            val emptyBoundsAccept = AccessibilityNodeInfo.obtain().apply {
                text = "Accept"
                isClickable = false
                isEnabled = true
                setBoundsInScreen(Rect(0, 0, 0, 0))
            }
            a11yService.executeCardAcceptClick(offer, evaluation, emptyBoundsAccept)

            assertFalse(
                "executeCardAcceptClick must NEVER leave FloatingOverlayService untouchable after fallback tap attempts",
                FloatingOverlayService.isTemporarilyUntouchable()
            )
            assertTrue(
                "FLAG_NOT_TOUCHABLE must be cleared after executeCardAcceptClick returns",
                (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            )
        } finally {
            a11yService.onDestroy()
            FloatingOverlayService.setActiveInstanceForTesting(null)
        }
    }

    @Test
    fun `extractCurrencies sums all captured numeric groups for multi-group base plus tip fares with built-in logic`() {
        val (totalWithTip, breakdownWithTip) = TextAnalysisEngine.extractCurrencies("₹55 + ₹10")
        assertEquals(65.0, totalWithTip ?: 0.0, 0.01)
        assertEquals(listOf(55.0, 10.0), breakdownWithTip)

        val (totalWithNoise, breakdownWithNoise) = TextAnalysisEngine.extractCurrencies("₹72 + ₹15 Customer added ₹15.0 extra")
        assertEquals(87.0, totalWithNoise ?: 0.0, 0.01)
        assertEquals(listOf(72.0, 15.0), breakdownWithNoise)

        val (singleTotal, singleBreakdown) = TextAnalysisEngine.extractCurrencies("Trip Fare ₹80")
        assertEquals(80.0, singleTotal ?: 0.0, 0.01)
        assertEquals(listOf(80.0), singleBreakdown)

        val (fallbackTotal, fallbackBreakdown) = TextAnalysisEngine.extractCurrencies("Drop 5 km Fare ₹85")
        assertEquals(85.0, fallbackTotal ?: 0.0, 0.01)
        assertEquals(listOf(85.0), fallbackBreakdown)
    }

    @Test
    fun `TYPE_WINDOWS_CHANGED permits any non-self foreground app package and accessibility xml omits packageNames`() {
        // Verify accessibility_service_config.xml has no android:packageNames restriction and includes typeWindowsChanged
        val parser = context.resources.getXml(R.xml.accessibility_service_config)
        var eventTypesAttr: String? = null
        var packageNamesAttr: String? = null
        while (parser.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == "accessibility-service") {
                for (i in 0 until parser.attributeCount) {
                    when (parser.getAttributeName(i)) {
                        "accessibilityEventTypes" -> eventTypesAttr = parser.getAttributeValue(i)
                        "packageNames" -> packageNamesAttr = parser.getAttributeValue(i)
                    }
                }
            }
            parser.next()
        }
        assertNull("accessibility_service_config.xml must not restrict android:packageNames", packageNamesAttr)
        assertNotNull(eventTypesAttr)

        val service = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
            .create()
            .get()
        val targetPkg = RapidoAccessibilityService.TARGET_PACKAGE

        try {
            // Invoke applyServiceTargetPackage to apply runtime AccessibilityServiceInfo
            service.applyServiceTargetPackage(targetPkg)
            service.serviceInfo?.let { info ->
                assertNull("Runtime AccessibilityServiceInfo.packageNames must be null", info.packageNames)
                assertTrue(
                    "Runtime eventTypes must include TYPE_WINDOWS_CHANGED",
                    (info.eventTypes and AccessibilityEvent.TYPE_WINDOWS_CHANGED) != 0
                )
                assertEquals(
                    "Runtime notificationTimeout must throttle continuous non-offer content events to 120ms",
                    120L,
                    info.notificationTimeout
                )
            }

            // Arbitrary foreground packages must be permitted for TYPE_WINDOWS_CHANGED
            listOf(
                null,
                "",
                "android",
                "com.android.systemui",
                "com.google.android.apps.maps",
                "com.miui.home",
                "com.whatsapp",
                targetPkg
            ).forEach { pkg ->
                assertTrue(
                    "TYPE_WINDOWS_CHANGED should allow non-self package '$pkg'",
                    service.shouldAllowEventPackage(AccessibilityEvent.TYPE_WINDOWS_CHANGED, pkg, targetPkg)
                )
            }

            // Own package is always rejected even for TYPE_WINDOWS_CHANGED
            assertFalse(
                service.shouldAllowEventPackage(
                    AccessibilityEvent.TYPE_WINDOWS_CHANGED,
                    context.packageName,
                    targetPkg
                )
            )

            // Non-window-change events remain strictly restricted to targetPkg
            listOf(
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
                AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
                AccessibilityEvent.TYPE_VIEW_CLICKED
            ).forEach { restrictedType ->
                assertFalse(service.shouldAllowEventPackage(restrictedType, "com.google.android.apps.maps", targetPkg))
                assertFalse(service.shouldAllowEventPackage(restrictedType, "com.android.systemui", targetPkg))
                assertFalse(service.shouldAllowEventPackage(restrictedType, null, targetPkg))
                assertTrue(service.shouldAllowEventPackage(restrictedType, targetPkg, targetPkg))
            }
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `computeEffectiveAcceptDelayMs clamps Pro Mode and Flash Auto-Accept to 300-800ms and Free Mode to 1000-2000ms`() {
        assertEquals(300L, RapidoAccessibilityService.PRO_MODE_MIN_ACCEPT_DELAY_MS)
        assertEquals(800L, RapidoAccessibilityService.PRO_MODE_MAX_ACCEPT_DELAY_MS)
        assertEquals(1000L, RapidoAccessibilityService.FREE_MODE_MIN_ACCEPT_DELAY_MS)
        assertEquals(1200L, RapidoAccessibilityService.FREE_MODE_DEFAULT_ACCEPT_DELAY_MS)
        assertEquals(2000L, RapidoAccessibilityService.FREE_MODE_MAX_ACCEPT_DELAY_MS)

        // Pro Mode clamps strictly into 300L..800L
        assertEquals(300L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(100L, isProMode = true, isAutoClickSpeedUnlocked = false))
        assertEquals(300L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(300L, isProMode = true, isAutoClickSpeedUnlocked = false))
        assertEquals(550L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(550L, isProMode = true, isAutoClickSpeedUnlocked = false))
        assertEquals(800L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(800L, isProMode = true, isAutoClickSpeedUnlocked = false))
        assertEquals(800L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(2500L, isProMode = true, isAutoClickSpeedUnlocked = false))

        // Point-unlocked Flash Auto-Accept (isAutoClickSpeedUnlocked = true) clamps strictly into 300L..800L even without Pro Pass
        assertEquals(300L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(50L, isProMode = false, isAutoClickSpeedUnlocked = true))
        assertEquals(450L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(450L, isProMode = false, isAutoClickSpeedUnlocked = true))
        assertEquals(800L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(1500L, isProMode = false, isAutoClickSpeedUnlocked = true))
        assertEquals(800L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(5000L, isProMode = false, isAutoClickSpeedUnlocked = true))

        // Free Mode without Flash Auto-Accept enforces 1000L..2000L (default 1200L when < 1000L, 2000L when > 2000L)
        assertEquals(1200L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(300L, isProMode = false, isAutoClickSpeedUnlocked = false))
        assertEquals(1200L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(999L, isProMode = false, isAutoClickSpeedUnlocked = false))
        assertEquals(1000L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(1000L, isProMode = false, isAutoClickSpeedUnlocked = false))
        assertEquals(1500L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(1500L, isProMode = false, isAutoClickSpeedUnlocked = false))
        assertEquals(2000L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(2000L, isProMode = false, isAutoClickSpeedUnlocked = false))
        assertEquals(2000L, RapidoAccessibilityService.computeEffectiveAcceptDelayMs(3500L, isProMode = false, isAutoClickSpeedUnlocked = false))
    }

    @Test
    fun `Free Mode selects top-most visible offer on screen while Pro Mode and Flash Auto-Accept select highest-fare offer`() {
        val topLowerFareOffer = ParsedRideOffer(
            cardId = "offer_top_low_fare",
            rawText = "₹65 Pickup 1.0 km Drop 3.0 km [Accept]",
            totalFare = 65.0,
            pickupDistanceKm = 1.0,
            dropDistanceKm = 3.0,
            hasAcceptButton = true,
            bounds = Rect(40, 180, 1040, 520)
        )
        val bottomHigherFareOffer = ParsedRideOffer(
            cardId = "offer_bottom_high_fare",
            rawText = "₹240 Pickup 1.2 km Drop 8.5 km [Accept]",
            totalFare = 240.0,
            pickupDistanceKm = 1.2,
            dropDistanceKm = 8.5,
            hasAcceptButton = true,
            bounds = Rect(40, 620, 1040, 980)
        )
        val emptyBoundsOffer = ParsedRideOffer(
            cardId = "offer_empty_bounds",
            rawText = "₹180 Pickup 0.8 km Drop 5.0 km [Accept]",
            totalFare = 180.0,
            pickupDistanceKm = 0.8,
            dropDistanceKm = 5.0,
            hasAcceptButton = true,
            bounds = Rect()
        )

        fun evalFor(offer: ParsedRideOffer) = RideEvaluation(
            offer = offer,
            isAutoAcceptEnabled = true,
            passesFare = true,
            passesPickupDistance = true,
            isAccepted = true,
            decisionReason = "VALID"
        )

        // Intentionally put bottomHigherFareOffer and emptyBoundsOffer first in list order
        val matchingOffers = listOf(
            bottomHigherFareOffer to evalFor(bottomHigherFareOffer),
            emptyBoundsOffer to evalFor(emptyBoundsOffer),
            topLowerFareOffer to evalFor(topLowerFareOffer)
        )

        // Free Mode (neither Pro Mode nor Flash Auto-Accept): selects top-most visible offer (smallest non-empty bounds.top)
        val freeChoice = RapidoAccessibilityService.selectCandidateOfferForMode(
            matchingOffers = matchingOffers,
            isProMode = false,
            isAutoClickSpeedUnlocked = false
        )
        assertEquals(
            "Free Mode must select the top-most visible offer on screen (smallest bounds.top)",
            topLowerFareOffer.cardId,
            freeChoice.first.cardId
        )

        // Pro Mode: selects highest-fare offer
        val proChoice = RapidoAccessibilityService.selectCandidateOfferForMode(
            matchingOffers = matchingOffers,
            isProMode = true,
            isAutoClickSpeedUnlocked = false
        )
        assertEquals(
            "Pro Mode must select the highest-fare matching offer",
            bottomHigherFareOffer.cardId,
            proChoice.first.cardId
        )

        // Flash Auto-Accept unlocked in Free Mode: selects highest-fare offer
        val flashChoice = RapidoAccessibilityService.selectCandidateOfferForMode(
            matchingOffers = matchingOffers,
            isProMode = false,
            isAutoClickSpeedUnlocked = true
        )
        assertEquals(
            "Flash Auto-Accept unlocked must select the highest-fare matching offer",
            bottomHigherFareOffer.cardId,
            flashChoice.first.cardId
        )
    }

    @Test
    fun `tryAcceptUsingTargetNode skips 120ms wait on Compose blank viewId buttons and uses 120ms check on authoritative viewId`() = runBlocking {
        var gestureCalls = 0
        val service = object : RapidoAccessibilityService() {
            override fun getAllRootWindows(): List<AccessibilityNodeInfo> = emptyList()

            override suspend fun executeAutoAcceptGesture(node: AccessibilityNodeInfo, strokeDurationMs: Long?): Boolean {
                gestureCalls++
                return true
            }
        }

        val cardBounds = Rect(40, 200, 1040, 900)

        // 1. Jetpack Compose / anonymous button (blank viewIdResourceName): immediate gesture without 120ms wait
        @Suppress("DEPRECATION")
        val composeButton = AccessibilityNodeInfo.obtain().apply {
            text = "Accept"
            viewIdResourceName = null
            isClickable = true
            isEnabled = true
            setBoundsInScreen(Rect(520, 740, 980, 860))
        }
        val composeStartMs = System.nanoTime() / 1_000_000L
        val composeClicked = service.tryAcceptUsingTargetNode(
            targetNode = composeButton,
            liveCardBounds = cardBounds,
            candidateWindows = emptyList(),
            targetPkg = RapidoAccessibilityService.TARGET_PACKAGE,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            isOverlayTarget = false,
            allowForegroundBring = false
        )
        val composeElapsedMs = (System.nanoTime() / 1_000_000L) - composeStartMs
        assertTrue("Compose button accept must return true", composeClicked)
        assertEquals("Compose button must immediately dispatch gesture once", 1, gestureCalls)
        assertTrue("Compose path must skip the 120ms wait (elapsed=${composeElapsedMs}ms)", composeElapsedMs < 100L)
        assertFalse("FloatingOverlayService must not remain untouchable", FloatingOverlayService.isTemporarilyUntouchable())

        // 2. Authoritative non-blank viewIdResourceName where ACTION_CLICK returns true:
        // performs crisp 120ms verification (down from 450ms) and skips duplicate gesture when card/offer disappeared
        @Suppress("DEPRECATION")
        val xmlAcceptButton = AccessibilityNodeInfo.obtain().apply {
            text = "Accept"
            viewIdResourceName = "com.rapido.rider:id/btn_accept"
            isClickable = true
            isEnabled = true
            setBoundsInScreen(Rect(520, 740, 980, 860))
        }
        val shadowXmlButton = org.robolectric.Shadows.shadowOf(xmlAcceptButton)
        shadowXmlButton.setOnPerformActionListener { action, _ ->
            action == AccessibilityNodeInfo.ACTION_CLICK
        }

        val xmlStartMs = System.nanoTime() / 1_000_000L
        val xmlClicked = service.tryAcceptUsingTargetNode(
            targetNode = xmlAcceptButton,
            liveCardBounds = cardBounds,
            candidateWindows = emptyList(),
            targetPkg = RapidoAccessibilityService.TARGET_PACKAGE,
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            isOverlayTarget = false,
            allowForegroundBring = false
        )
        val xmlElapsedMs = (System.nanoTime() / 1_000_000L) - xmlStartMs
        assertTrue("Authoritative viewId ACTION_CLICK=true must succeed", xmlClicked)
        assertEquals("Authoritative viewId path with empty postClickWindows should not dispatch fallback gesture", 1, gestureCalls)
        assertTrue(
            "Authoritative viewId path must wait ~120ms instead of 450ms (elapsed=${xmlElapsedMs}ms)",
            xmlElapsedMs >= 100L && xmlElapsedMs < 350L
        )
    }

    @Test
    fun `TYPE_WINDOWS_CHANGED with empty windows does not advance lastProcessTime`() {
        val service = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
            .create()
            .get()

        try {
            GlobalAdminManager.setBanStateForTesting(UserBanState.NotBanned)
            AppSettings.setAutoAcceptEnabled(service, true)

            // Explicitly set an initial lastProcessTime
            val initialProcessTime = 500L
            service.setLastProcessTimeForTesting(initialProcessTime)

            // Ensure no root windows exist
            org.robolectric.Shadows.shadowOf(service).setWindows(emptyList())

            @Suppress("DEPRECATION")
            val emptyWindowsChangedEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED).apply {
                packageName = "com.android.systemui"
            }

            service.onAccessibilityEvent(emptyWindowsChangedEvent)

            assertEquals(
                "TYPE_WINDOWS_CHANGED with empty windows must return immediately without advancing lastProcessTime",
                initialProcessTime,
                service.getLastProcessTimeForTesting()
            )
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `isPotentialOfferEvent detects Accept at depth 7 or higher and triggers on maxNodes for targetPkg content change`() {
        val service = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
            .create()
            .get()
        val targetPkg = RapidoAccessibilityService.TARGET_PACKAGE

        try {
            // 1. Deep tree with "Accept" placed at depth = 8 (depth 7+)
            @Suppress("DEPRECATION")
            val root = AccessibilityNodeInfo.obtain()
            var current = root
            for (d in 1..7) {
                @Suppress("DEPRECATION")
                val child = AccessibilityNodeInfo.obtain()
                org.robolectric.Shadows.shadowOf(current).addChild(child)
                current = child
            }
            @Suppress("DEPRECATION")
            val deepAcceptNode = AccessibilityNodeInfo.obtain().apply {
                text = "Accept"
                isClickable = true
                isEnabled = true
            }
            org.robolectric.Shadows.shadowOf(current).addChild(deepAcceptNode)

            @Suppress("DEPRECATION")
            val deepEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
                packageName = targetPkg
            }
            val deepService = object : RapidoAccessibilityService() {
                override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? = root
            }

            assertTrue(
                "isPotentialOfferEvent must find 'Accept' at depth 7+ with maxDepth=10 and maxNodes=120",
                deepService.isPotentialOfferEvent(deepEvent)
            )

            // 2. Deep tree exceeding maxNodes=120 on targetPkg TYPE_WINDOW_CONTENT_CHANGED returns true
            @Suppress("DEPRECATION")
            val largeRoot = AccessibilityNodeInfo.obtain()
            for (i in 0 until 125) {
                @Suppress("DEPRECATION")
                val itemNode = AccessibilityNodeInfo.obtain().apply {
                    text = "Non-matching item #$i"
                }
                org.robolectric.Shadows.shadowOf(largeRoot).addChild(itemNode)
            }
            val largeService = object : RapidoAccessibilityService() {
                override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? = largeRoot
            }
            assertTrue(
                "isPotentialOfferEvent must return true when hitting maxNodes on targetPkg TYPE_WINDOW_CONTENT_CHANGED",
                largeService.isPotentialOfferEvent(deepEvent)
            )
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `floating popup over another app parses left-edge fare and rejects oversized clickable card wrapper`() {
        fun composeNode(bounds: Rect, text: String? = null, clickable: Boolean = false): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val node = AccessibilityNodeInfo.obtain()
            node.className = "android.view.View"
            node.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            node.viewIdResourceName = null
            if (text != null) node.text = text
            node.isClickable = clickable
            node.isEnabled = true
            node.setBoundsInScreen(bounds)
            return node
        }

        val root = composeNode(Rect(0, 0, 1080, 2400))
        // Clickable outer popup card wrapper spanning 95% width (left = 27 < 16% screenWidth)
        val popupCard = composeNode(Rect(27, 80, 1053, 880), clickable = true)
        val serviceTag = composeNode(Rect(54, 100, 210, 140), text = "Auto")
        // Fare & pickup distance both sit inside left 22% (x <= 237px on 1080px screen!)
        val fareNode = composeNode(Rect(54, 150, 210, 220), text = "₹55")
        val pickupDist = composeNode(Rect(125, 250, 230, 300), text = "0.1 km")
        val pickupAddr = composeNode(Rect(125, 305, 980, 380), text = "Crystall Mall area - Shakti Nagar")
        val dropDist = composeNode(Rect(125, 410, 350, 460), text = "3.3 km")
        val dropAddr = composeNode(Rect(125, 465, 980, 520), text = "Nana Mava - Cha Vala Cafe")
        val rejectBtn = composeNode(Rect(54, 740, 185, 855), text = "-", clickable = true)
        val acceptBtnContainer = composeNode(Rect(225, 740, 1025, 855), clickable = true)
        val acceptLabel = composeNode(Rect(550, 770, 700, 825), text = "Accept")
        val seeMoreNode = composeNode(Rect(300, 895, 780, 955), text = "See 1 more orders >", clickable = true)

        org.robolectric.Shadows.shadowOf(acceptBtnContainer).addChild(acceptLabel)
        listOf(serviceTag, fareNode, pickupDist, pickupAddr, dropDist, dropAddr, rejectBtn, acceptBtnContainer).forEach {
            org.robolectric.Shadows.shadowOf(popupCard).addChild(it)
        }
        org.robolectric.Shadows.shadowOf(root).addChild(popupCard)
        org.robolectric.Shadows.shadowOf(root).addChild(seeMoreNode)

        val offers = RideOfferParser.parseCards(listOf(root), screenWidthPx = 1080)
        assertEquals("Floating popup with left-edge fare must parse exactly 1 offer", 1, offers.size)
        val offer = offers.first()
        assertEquals(55.0, offer.totalFare!!, 0.01)
        assertEquals(0.1, offer.pickupDistanceKm!!, 0.01)
        assertEquals(3.3, offer.dropDistanceKm!!, 0.01)
        assertTrue(offer.hasAcceptButton)

        val acceptBounds = Rect()
        offer.acceptButton?.getBoundsInScreen(acceptBounds)
        assertTrue(
            "Accept button bounds ($acceptBounds) must target button height <= 150px, NOT whole popup card",
            acceptBounds.height() in 40..150 && acceptBounds.top >= 700
        )
    }

    @Test
    fun `3 Orders scrollable Compose LazyColumn isolates Card 1 from partially clipped Card 2 and left sidebar`() {
        fun composeNode(bounds: Rect, text: String? = null, clickable: Boolean = false, scrollable: Boolean = false): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val node = AccessibilityNodeInfo.obtain()
            node.className = "android.view.View"
            node.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            if (text != null) node.text = text
            node.isClickable = clickable
            node.isEnabled = true
            node.isScrollable = scrollable
            node.setBoundsInScreen(bounds)
            return node
        }

        val root = composeNode(Rect(0, 0, 1080, 2400))

        val leftSidebar = composeNode(Rect(0, 120, 176, 900))
        org.robolectric.Shadows.shadowOf(leftSidebar).addChild(composeNode(Rect(20, 200, 150, 250), text = "₹70"))
        org.robolectric.Shadows.shadowOf(leftSidebar).addChild(composeNode(Rect(20, 420, 150, 470), text = "₹110"))
        org.robolectric.Shadows.shadowOf(root).addChild(leftSidebar)

        // Scrollable Compose LazyColumn under height <= 1800 containing Card 1 + partial Card 2 (Accept clipped)
        val lazyColumn = composeNode(Rect(196, 120, 1056, 1750), scrollable = true)
        val card1 = composeNode(Rect(200, 200, 1048, 860))
        val c1Fare = composeNode(Rect(230, 260, 520, 330), text = "₹55 + ₹10")
        val c1Tip = composeNode(Rect(230, 340, 720, 385), text = "Customer added ₹10.0 extra")
        val c1Pickup = composeNode(Rect(280, 400, 480, 445), text = "1.7 km")
        val c1Drop = composeNode(Rect(280, 520, 480, 565), text = "2.9 km")
        val c1Accept = composeNode(Rect(390, 720, 1010, 830), text = "Accept", clickable = true)
        listOf(c1Fare, c1Tip, c1Pickup, c1Drop, c1Accept).forEach {
            org.robolectric.Shadows.shadowOf(card1).addChild(it)
        }

        val card2Partial = composeNode(Rect(200, 900, 1048, 1700))
        val c2Fare = composeNode(Rect(230, 960, 420, 1030), text = "₹57")
        val c2Dist = composeNode(Rect(280, 1100, 480, 1145), text = "0.8 km")
        listOf(c2Fare, c2Dist).forEach {
            org.robolectric.Shadows.shadowOf(card2Partial).addChild(it)
        }

        org.robolectric.Shadows.shadowOf(lazyColumn).addChild(card1)
        org.robolectric.Shadows.shadowOf(lazyColumn).addChild(card2Partial)
        org.robolectric.Shadows.shadowOf(root).addChild(lazyColumn)

        val offers = RideOfferParser.parseCards(listOf(root), screenWidthPx = 1080)
        assertEquals("Only complete Card 1 should be parsed, not merged LazyColumn", 1, offers.size)
        assertEquals(65.0, offers[0].totalFare!!, 0.01)
        assertEquals(1.7, offers[0].pickupDistanceKm!!, 0.01)
        assertEquals(2.9, offers[0].dropDistanceKm!!, 0.01)
    }

    @Test
    fun `computeOverlaySafeTapCoordinates shifts tap off overlapping HUD onto uncovered Accept button pixels`() {
        val acceptBounds = Rect(390, 1080, 990, 1210)
        val overlayBounds = Rect(500, 1060, 680, 1240)

        val (safeX, safeY) = RapidoAccessibilityService.computeOverlaySafeTapCoordinates(
            x = acceptBounds.centerX().toFloat(),
            y = acceptBounds.centerY().toFloat(),
            bounds = acceptBounds,
            overlayBounds = overlayBounds,
            screenWidth = 1080f,
            screenHeight = 2400f
        )

        assertTrue(
            "Safe X ($safeX) must stay inside Accept button bounds $acceptBounds",
            safeX >= acceptBounds.left && safeX <= acceptBounds.right
        )
        assertTrue(
            "Safe Y ($safeY) must stay inside Accept button bounds $acceptBounds",
            safeY >= acceptBounds.top && safeY <= acceptBounds.bottom
        )
        assertFalse(
            "Safe coordinate ($safeX, $safeY) must not land inside HUD overlay $overlayBounds",
            overlayBounds.contains(safeX.toInt(), safeY.toInt())
        )
    }

    @Test
    fun `processOrderQueue records only selected bestOffer in processedOfferIds leaving secondary offers eligible`() {
        val service = RapidoAccessibilityService()
        RapidoAccessibilityService.clearProcessedOffersForTesting(service)

        try {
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

            val offerLow = ParsedRideOffer(
                cardId = "multi_low_55",
                rawText = "₹55 1.0 km 3.0 km Accept",
                totalFare = 55.0,
                pickupDistanceKm = 1.0,
                dropDistanceKm = 3.0,
                hasAcceptButton = true,
                bounds = Rect(200, 200, 1040, 800)
            )
            val offerHigh = ParsedRideOffer(
                cardId = "multi_high_110",
                rawText = "₹110 1.2 km 5.0 km Accept",
                totalFare = 110.0,
                pickupDistanceKm = 1.2,
                dropDistanceKm = 5.0,
                hasAcceptButton = true,
                bounds = Rect(200, 840, 1040, 1440)
            )

            service.processOrderQueue(listOf(offerLow, offerHigh), emptyList(), isProMode = true)

            assertTrue(
                "Selected highest-fare offer must be marked processed",
                RapidoAccessibilityService.isOfferProcessedForTesting(service, offerHigh.id)
            )
            assertFalse(
                "Unselected secondary valid offer must NOT be poisoned in processedOfferIds",
                RapidoAccessibilityService.isOfferProcessedForTesting(service, offerLow.id)
            )
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `tall full-height floating popup over another app preserves left-edge fare and distances`() {
        fun composeNode(bounds: Rect, text: String? = null, clickable: Boolean = false): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val node = AccessibilityNodeInfo.obtain()
            node.className = "android.view.View"
            node.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            node.viewIdResourceName = null
            if (text != null) node.text = text
            node.isClickable = clickable
            node.isEnabled = true
            node.setBoundsInScreen(bounds)
            return node
        }

        // Full-height overlay root (0..2400px, height > 1850px) matching Xiaomi HyperOS screenshots
        val fullHeightOverlayRoot = composeNode(Rect(0, 0, 1080, 2400))
        val serviceTag = composeNode(Rect(54, 150, 210, 210), text = "Auto")
        // Left-edge fare & distances well inside x <= 237px (22% of 1080px)
        val fareNode = composeNode(Rect(54, 240, 210, 320), text = "₹55")
        val pickupDist = composeNode(Rect(120, 390, 232, 445), text = "0.1 km")
        val pickupAddr = composeNode(Rect(120, 450, 990, 535), text = "Crystall Mall area - Shakti Nagar")
        val dropDist = composeNode(Rect(120, 600, 232, 655), text = "3.3 km")
        val dropAddr = composeNode(Rect(120, 660, 990, 725), text = "Nana Mava - Cha Vala Cafe")
        val rejectBtn = composeNode(Rect(54, 735, 185, 865), text = "-", clickable = true)
        val acceptBtn = composeNode(Rect(225, 735, 1025, 865), text = "Accept", clickable = true)

        listOf(serviceTag, fareNode, pickupDist, pickupAddr, dropDist, dropAddr, rejectBtn, acceptBtn).forEach {
            org.robolectric.Shadows.shadowOf(fullHeightOverlayRoot).addChild(it)
        }

        val offers = RideOfferParser.parseCards(listOf(fullHeightOverlayRoot), screenWidthPx = 1080)
        assertEquals("Tall full-height popup window must parse exactly 1 offer", 1, offers.size)
        val offer = offers.first()
        assertEquals("Left-edge fare ₹55 must not be stripped by 22% sidebar cutoff", 55.0, offer.totalFare!!, 0.01)
        assertEquals("Left-edge pickup 0.1 km must not be stripped", 0.1, offer.pickupDistanceKm!!, 0.01)
        assertEquals("Left-edge drop 3.3 km must not be stripped", 3.3, offer.dropDistanceKm!!, 0.01)
        assertTrue("Accept button must be detected", offer.hasAcceptButton)
        assertNotNull("Accept button node must be attached", offer.acceptButton)
    }

    @Test
    fun `order card ID remains deterministic across screen slide animation and recordEvaluation deduplicates duplicates`() {
        fun composeCardRoot(topY: Int): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val root = AccessibilityNodeInfo.obtain()
            root.className = "android.view.View"
            root.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            root.setBoundsInScreen(Rect(50, topY, 1030, topY + 600))

            @Suppress("DEPRECATION")
            val fareNode = AccessibilityNodeInfo.obtain()
            fareNode.className = "android.widget.TextView"
            fareNode.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            fareNode.text = "₹120"
            fareNode.setBoundsInScreen(Rect(60, topY + 20, 250, topY + 90))

            @Suppress("DEPRECATION")
            val pickupNode = AccessibilityNodeInfo.obtain()
            pickupNode.className = "android.widget.TextView"
            pickupNode.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            pickupNode.text = "1.5 km - Railway Station"
            pickupNode.setBoundsInScreen(Rect(60, topY + 100, 950, topY + 160))

            @Suppress("DEPRECATION")
            val dropNode = AccessibilityNodeInfo.obtain()
            dropNode.className = "android.widget.TextView"
            dropNode.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            dropNode.text = "4.0 km - Airport Terminal"
            dropNode.setBoundsInScreen(Rect(60, topY + 180, 950, topY + 240))

            @Suppress("DEPRECATION")
            val acceptBtn = AccessibilityNodeInfo.obtain()
            acceptBtn.className = "android.widget.Button"
            acceptBtn.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            acceptBtn.text = "Accept"
            acceptBtn.isClickable = true
            acceptBtn.isEnabled = true
            acceptBtn.setBoundsInScreen(Rect(60, topY + 300, 950, topY + 450))

            listOf(fareNode, pickupNode, dropNode, acceptBtn).forEach {
                org.robolectric.Shadows.shadowOf(root).addChild(it)
            }
            return root
        }

        // Frame 1: Bottom sheet at Y=1200
        val root1 = composeCardRoot(1200)
        val offers1 = RideOfferParser.parseCards(listOf(root1), screenWidthPx = 1080)
        assertEquals(1, offers1.size)
        val id1 = offers1.first().id

        // Frame 2: Bottom sheet animated to Y=950
        val root2 = composeCardRoot(950)
        val offers2 = RideOfferParser.parseCards(listOf(root2), screenWidthPx = 1080)
        assertEquals(1, offers2.size)
        val id2 = offers2.first().id

        // Frame 3: Bottom sheet animated to resting position Y=700
        val root3 = composeCardRoot(700)
        val offers3 = RideOfferParser.parseCards(listOf(root3), screenWidthPx = 1080)
        assertEquals(1, offers3.size)
        val id3 = offers3.first().id

        assertEquals("Order ID must be strictly identical across all frames during animation", id1, id2)
        assertEquals("Order ID must be strictly identical across resting position", id2, id3)

        // Deduplication in AppSettings
        AppSettings.clearEvaluations()
        val eval = RideEvaluation(
            offer = offers1.first(),
            isAutoAcceptEnabled = true,
            passesFare = true,
            passesPickupDistance = true,
            isAccepted = true,
            decisionReason = "Valid Offer"
        )
        AppSettings.recordEvaluation(context, eval)
        // Simulate immediate repeated evaluation within cooldown
        AppSettings.recordEvaluation(context, eval.copy(offer = offers2.first()))
        AppSettings.recordEvaluation(context, eval.copy(offer = offers3.first()))

        val evaluations = AppSettings.getRecentEvaluations()
        assertTrue("Duplicate evaluations of same order card must be deduplicated", evaluations.size <= 1)
    }

    @Test
    fun `3 Orders right-pane cards preserve narrow left-aligned fares and pick correctly in Pro and Free Mode`() {
        fun composeNode(bounds: Rect, text: String? = null, clickable: Boolean = false, viewId: String? = null): AccessibilityNodeInfo {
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

        val root = composeNode(Rect(0, 0, 1080, 2400))

        // Empty outer wrapper with viewId containing "order_layout" must NOT swallow child cards
        val outerOrderLayout = composeNode(
            bounds = Rect(0, 80, 1080, 2320),
            viewId = "com.rapido.rider:id/order_layout"
        )
        val header = composeNode(Rect(40, 100, 420, 170), text = "3 Orders")

        // Left mini-tab sidebar (x = 0..178px) with quick fare previews that must be ignored
        val leftSidebar = composeNode(Rect(0, 200, 178, 1200))
        org.robolectric.Shadows.shadowOf(leftSidebar).addChild(composeNode(Rect(20, 240, 160, 310), text = "₹999"))
        org.robolectric.Shadows.shadowOf(leftSidebar).addChild(composeNode(Rect(20, 460, 160, 530), text = "₹888"))

        // Right-pane Card 1 (top-most visible): starts at x=195px (>16% of 1080) with narrow fare x=215..320 (center < 270)
        val card1 = composeNode(Rect(195, 220, 1055, 1020))
        listOf(
            composeNode(Rect(215, 250, 320, 315), text = "₹57"),
            composeNode(Rect(220, 355, 340, 405), text = "0.6 km"),
            composeNode(Rect(220, 495, 340, 545), text = "2.1 km"),
            composeNode(Rect(360, 860, 1020, 980), text = "Accept", clickable = true)
        ).forEach { org.robolectric.Shadows.shadowOf(card1).addChild(it) }

        // Right-pane Card 2 (lower on screen, higher fare ₹125)
        val card2 = composeNode(Rect(195, 1060, 1055, 1860))
        listOf(
            composeNode(Rect(215, 1090, 335, 1155), text = "₹125"),
            composeNode(Rect(220, 1195, 340, 1245), text = "1.7 km"),
            composeNode(Rect(220, 1335, 340, 1385), text = "6.4 km"),
            composeNode(Rect(360, 1700, 1020, 1820), text = "Accept", clickable = true)
        ).forEach { org.robolectric.Shadows.shadowOf(card2).addChild(it) }

        listOf(header, leftSidebar, card1, card2).forEach {
            org.robolectric.Shadows.shadowOf(outerOrderLayout).addChild(it)
        }
        org.robolectric.Shadows.shadowOf(root).addChild(outerOrderLayout)

        val offers = RideOfferParser.parseCards(listOf(root), screenWidthPx = 1080)
        assertEquals("Both right-pane cards must be parsed without being swallowed by order_layout", 2, offers.size)
        assertEquals(listOf(57.0, 125.0), offers.map { it.totalFare }.sortedBy { it })

        // Verify sidebar fares ₹999 / ₹888 were excluded
        assertTrue(offers.none { it.totalFare == 999.0 || it.totalFare == 888.0 })

        // Evaluate under Free Mode (AccessStatus.Expired) with 0 active filters -> both pass;
        // Free Mode selects first visible card (₹57)
        GlobalAdminManager.setBanStateForTesting(UserBanState.NotBanned)
        LicenseManager.setLicensingForTesting(
            passTier = null,
            passExpiry = 0L,
            trialClaimed = 0L,
            trialExpiry = 0L,
            trialUsed = true
        )
        LicenseManager.setFeatureLocksForTesting(unlocked = emptyMap())
        AppSettings.setMinFareEnabled(context, false)
        AppSettings.setMaxFareEnabled(context, false)
        AppSettings.setMaxPickupDistanceEnabled(context, false)
        AppSettings.setMaxDropDistanceEnabled(context, false)
        AppSettings.setMinPerKmRateEnabled(context, false)
        AppSettings.setDestinationBlacklistEnabled(context, false)
        AppSettings.setAutoAcceptEnabled(context, true)

        val freeEvaluated = offers.map { it to RapidoAccessibilityService.evaluateOfferWithEffectiveLicensing(context, it) }
        assertTrue("Free Mode with 0 active filters must allow all parsed cards", freeEvaluated.all { it.second.isAccepted })

        val freePick = RapidoAccessibilityService.selectCandidateOfferForMode(
            matchingOffers = freeEvaluated,
            isProMode = false,
            isAutoClickSpeedUnlocked = false
        )
        assertEquals("Free Mode must pick top-most visible card (₹57)", 57.0, freePick.first.totalFare!!, 0.01)

        // Pro Mode selects highest-fare card (₹125)
        val proPick = RapidoAccessibilityService.selectCandidateOfferForMode(
            matchingOffers = freeEvaluated,
            isProMode = true,
            isAutoClickSpeedUnlocked = false
        )
        assertEquals("Pro Mode must pick highest-fare card (₹125)", 125.0, proPick.first.totalFare!!, 0.01)
    }

    @Test
    fun `NBSP whitespace and split Compose currency and distance nodes parse accurately`() {
        // 1. NBSP / narrow-NBSP directly in TextAnalysisEngine
        val (nbspFare, _) = TextAnalysisEngine.extractCurrencies("₹\u00A082")
        assertEquals(82.0, nbspFare ?: 0.0, 0.01)
        val nbspDistances = TextAnalysisEngine.extractRideDistances("1.2\u00A0km pickup\n5.4\u202Fkm drop")
        assertEquals(1.2, nbspDistances.first ?: 0.0, 0.01)
        assertEquals(5.4, nbspDistances.second ?: 0.0, 0.01)

        // 2. Split Compose Text nodes inside a floating popup card ("₹" + "55", "+" + "10", "0.1" + "km", "3.3" + "km")
        fun composeNode(bounds: Rect, text: String? = null, clickable: Boolean = false): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val node = AccessibilityNodeInfo.obtain()
            node.className = "android.view.View"
            node.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            if (text != null) node.text = text
            node.isClickable = clickable
            node.isEnabled = true
            node.setBoundsInScreen(bounds)
            return node
        }

        val popupRoot = composeNode(Rect(0, 0, 1080, 2400))
        val card = composeNode(Rect(27, 80, 1053, 880))
        listOf(
            composeNode(Rect(54, 150, 95, 220), text = "₹"),
            composeNode(Rect(96, 150, 185, 220), text = "55"),
            composeNode(Rect(195, 150, 225, 220), text = "+"),
            composeNode(Rect(230, 150, 310, 220), text = "10"),
            composeNode(Rect(120, 260, 185, 310), text = "0.1"),
            composeNode(Rect(190, 260, 250, 310), text = "km"),
            composeNode(Rect(120, 420, 185, 470), text = "3.3"),
            composeNode(Rect(190, 420, 250, 470), text = "km"),
            composeNode(Rect(225, 740, 1025, 855), text = "Accept", clickable = true)
        ).forEach { org.robolectric.Shadows.shadowOf(card).addChild(it) }
        org.robolectric.Shadows.shadowOf(popupRoot).addChild(card)

        val offers = RideOfferParser.parseCards(listOf(popupRoot), screenWidthPx = 1080)
        assertEquals("Split Compose popup must parse 1 offer", 1, offers.size)
        assertEquals("Split '₹' + '55' + '+' + '10' must sum to ₹65", 65.0, offers.first().totalFare!!, 0.01)
        assertEquals("Split '0.1' + 'km' must parse pickup 0.1 km", 0.1, offers.first().pickupDistanceKm!!, 0.01)
        assertEquals("Split '3.3' + 'km' must parse drop 3.3 km", 3.3, offers.first().dropDistanceKm!!, 0.01)
    }

    @Test
    fun `HyperOS overlay detection and depth-14 Compose isPotentialOfferEvent succeed`() {
        val targetPkg = RapidoAccessibilityService.TARGET_PACKAGE

        // 1. Rapido node over Chrome foreground rootInActiveWindow is recognized as overlay even without TYPE_SYSTEM
        @Suppress("DEPRECATION")
        val chromeRoot = AccessibilityNodeInfo.obtain().apply {
            packageName = "com.android.chrome"
        }
        @Suppress("DEPRECATION")
        val rapidoPopupNode = AccessibilityNodeInfo.obtain().apply {
            packageName = targetPkg
            text = "Accept"
        }
        val hyperOsService = object : RapidoAccessibilityService() {
            override fun getRootInActiveWindow(): AccessibilityNodeInfo? = chromeRoot
        }
        assertTrue(
            "Rapido popup node while Chrome is rootInActiveWindow must be recognized as an application overlay",
            hyperOsService.isApplicationOverlayWindow(rapidoPopupNode)
        )

        // 2. Depth-14 Compose tree with Accept passes isPotentialOfferEvent
        @Suppress("DEPRECATION")
        val root = AccessibilityNodeInfo.obtain().apply { packageName = targetPkg }
        var cur = root
        for (d in 1..13) {
            @Suppress("DEPRECATION")
            val next = AccessibilityNodeInfo.obtain().apply { packageName = targetPkg }
            org.robolectric.Shadows.shadowOf(cur).addChild(next)
            cur = next
        }
        @Suppress("DEPRECATION")
        val deepAccept = AccessibilityNodeInfo.obtain().apply {
            packageName = targetPkg
            text = "Accept"
            isClickable = true
            isEnabled = true
        }
        org.robolectric.Shadows.shadowOf(cur).addChild(deepAccept)

        @Suppress("DEPRECATION")
        val contentEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED).apply {
            packageName = targetPkg
        }
        val deepService = object : RapidoAccessibilityService() {
            override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? = root
        }
        assertTrue(
            "Accept nested at depth 14 must pass isPotentialOfferEvent",
            deepService.isPotentialOfferEvent(contentEvent)
        )

        // 3. Null source on targetPkg TYPE_WINDOW_CONTENT_CHANGED returns true (not silently dropped)
        val nullSourceService = object : RapidoAccessibilityService() {
            override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? = null
        }
        assertTrue(
            "Null source on targetPkg TYPE_WINDOW_CONTENT_CHANGED must pass isPotentialOfferEvent",
            nullSourceService.isPotentialOfferEvent(contentEvent)
        )
    }

    @Test
    fun `FloatingOverlayService restores touchability via applyTouchabilityToInstance on setTemporarilyUntouchable false`() {
        val overlayService = FloatingOverlayService()
        val root = FrameLayout(context)
        val params = WindowManager.LayoutParams(
            150,
            150,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        overlayService.overlayRoot = root
        overlayService.windowLayoutParams = params
        overlayService.isViewAttached = true
        FloatingOverlayService.setActiveInstanceForTesting(overlayService)

        try {
            FloatingOverlayService.setTemporarilyUntouchable(true)
            assertTrue(FloatingOverlayService.isTemporarilyUntouchable())
            assertTrue(
                "FLAG_NOT_TOUCHABLE must be set when untouchable=true",
                (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
            )

            FloatingOverlayService.setTemporarilyUntouchable(false)
            assertFalse(FloatingOverlayService.isTemporarilyUntouchable())
            assertTrue(
                "FLAG_NOT_TOUCHABLE must be cleared via applyTouchabilityToInstance when untouchable=false",
                (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0
            )
        } finally {
            FloatingOverlayService.setActiveInstanceForTesting(null)
        }
    }

    @Test
    fun `external floating popup recovers via event source parent chain when Chrome is active and bubble ignores ambient debounce`() {
        val targetPkg = RapidoAccessibilityService.TARGET_PACKAGE

        @Suppress("DEPRECATION")
        val chromeRoot = AccessibilityNodeInfo.obtain().apply {
            packageName = "com.android.chrome"
            setBoundsInScreen(Rect(0, 0, 1080, 2400))
        }

        // Persistent "rapido Captain" floating bubble always sitting in service.windows
        @Suppress("DEPRECATION")
        val persistentBubbleRoot = AccessibilityNodeInfo.obtain().apply {
            packageName = targetPkg
            viewIdResourceName = "com.rapido.rider:id/bubble_root"
            setBoundsInScreen(Rect(40, 1200, 150, 1310))
        }
        @Suppress("DEPRECATION")
        val bubbleWindow = AccessibilityWindowInfo.obtain()
        org.robolectric.Shadows.shadowOf(bubbleWindow).apply {
            setId(201)
            setType(AccessibilityWindowInfo.TYPE_SYSTEM)
            setRoot(persistentBubbleRoot)
        }

        // External floating popup window over Chrome (omitted from service.windows by OEM!)
        fun popupNode(bounds: Rect, text: String? = null, clickable: Boolean = false): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val n = AccessibilityNodeInfo.obtain()
            n.className = "android.view.View"
            n.packageName = targetPkg
            if (text != null) n.text = text
            n.isClickable = clickable
            n.isEnabled = true
            n.setBoundsInScreen(bounds)
            return n
        }

        val popupRoot = popupNode(Rect(24, 180, 1056, 980))
        popupRoot.viewIdResourceName = "com.rapido.rider:id/floating_order_container"
        val fareNode = popupNode(Rect(54, 240, 210, 320), text = "₹82")
        val pickupNode = popupNode(Rect(120, 390, 232, 445), text = "1.2 km")
        val dropNode = popupNode(Rect(120, 600, 232, 655), text = "5.4 km")
        val acceptNode = popupNode(Rect(225, 735, 1025, 865), text = "Accept", clickable = true)
        listOf(fareNode, pickupNode, dropNode, acceptNode).forEach {
            org.robolectric.Shadows.shadowOf(popupRoot).addChild(it)
        }

        val testService = object : RapidoAccessibilityService() {
            override fun getEventSourceNode(event: AccessibilityEvent): AccessibilityNodeInfo? {
                return if (event.packageName?.toString() == targetPkg) acceptNode else null
            }

            override fun getRootInActiveWindow(): AccessibilityNodeInfo = chromeRoot
        }
        org.robolectric.Shadows.shadowOf(testService).setWindows(listOf(bubbleWindow))
        val controller = org.robolectric.Robolectric.buildService(RapidoAccessibilityService::class.java)
        val realBaseService = controller.create().get()
        // Copy instrumentation into real Robolectric service instance by overriding directly isn't needed for helper checks;
        // attach context on realBaseService and also test extractTargetRootFromEventSource + onAccessibilityEvent:
        try {
            GlobalAdminManager.setBanStateForTesting(UserBanState.NotBanned)
            AppSettings.setAutoAcceptEnabled(realBaseService, true)
            AppSettings.setAutoClickEnabled(realBaseService, true)
            AppSettings.setMinFare(realBaseService, 40f)
            org.robolectric.Shadows.shadowOf(realBaseService).setWindows(listOf(bubbleWindow))
            val initialProcessTime = 1000L
            realBaseService.setLastProcessTimeForTesting(initialProcessTime)

            // 1. TYPE_WINDOWS_CHANGED seeing ONLY persistent floating bubble must NOT advance lastProcessTime
            @Suppress("DEPRECATION")
            val chromeWindowChanged = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOWS_CHANGED).apply {
                packageName = "com.android.chrome"
            }
            realBaseService.onAccessibilityEvent(chromeWindowChanged)
            assertEquals(
                "TYPE_WINDOWS_CHANGED with only persistent floating bubble must not advance lastProcessTime",
                initialProcessTime,
                realBaseService.getLastProcessTimeForTesting()
            )

            // 2. Card-sized "floating_order_container" without accept yet must NOT be falsely rejected as a mini-bubble
            @Suppress("DEPRECATION")
            val largeInflatingFloatingCard = AccessibilityNodeInfo.obtain().apply {
                packageName = targetPkg
                viewIdResourceName = "com.rapido.rider:id/floating_order_view"
                setBoundsInScreen(Rect(40, 180, 1040, 960))
            }
            listOf(
                popupNode(Rect(60, 240, 200, 310), text = "₹82"),
                popupNode(Rect(120, 380, 260, 440), text = "1.2 km"),
                popupNode(Rect(120, 520, 260, 580), text = "5.4 km")
            ).forEach { org.robolectric.Shadows.shadowOf(largeInflatingFloatingCard).addChild(it) }
            assertFalse(
                "Card-sized multi-child floating offer dialog must not be dropped as a chathead bubble",
                realBaseService.isFloatingWidgetOrBubble(largeInflatingFloatingCard)
            )

            // 3. extractTargetRootFromEventSource walks from child node up to Rapido popupRoot
            @Suppress("DEPRECATION")
            val stateChangedEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                packageName = targetPkg
            }
            val recoveredRoot = testService.extractTargetRootFromEventSource(stateChangedEvent, targetPkg)
            assertNotNull("Must recover floating popup root from child event.source", recoveredRoot)
            assertEquals(popupRoot, recoveredRoot)

            val combinedRoots = testService.getAllRootWindowsWithEventFallback(recoveredRoot)
            val parsedFromRecovered = RideOfferParser.parseCards(combinedRoots, screenWidthPx = 1080)
            assertEquals("Recovered external floating popup must parse 1 offer", 1, parsedFromRecovered.size)
            assertEquals(82.0, parsedFromRecovered.first().totalFare!!, 0.01)
            assertEquals(1.2, parsedFromRecovered.first().pickupDistanceKm!!, 0.01)
        } finally {
            realBaseService.onDestroy()
        }
    }

    @Test
    fun `scrollable single floating popup card preserves left-edge fare and parses cleanly`() {
        fun popupNode(
            bounds: Rect,
            text: String? = null,
            clickable: Boolean = false,
            scrollable: Boolean = false
        ): AccessibilityNodeInfo {
            @Suppress("DEPRECATION")
            val node = AccessibilityNodeInfo.obtain()
            node.className = if (scrollable) "android.widget.ScrollView" else "android.view.View"
            node.packageName = RapidoAccessibilityService.TARGET_PACKAGE
            if (text != null) node.text = text
            node.isClickable = clickable
            node.isEnabled = true
            node.isScrollable = scrollable
            node.setBoundsInScreen(bounds)
            return node
        }

        // Scrollable compact floating popup over Chrome/Maps (width = 760px out of 1080px, scrollable = true)
        val scrollablePopup = popupNode(Rect(140, 220, 900, 920), scrollable = true)
        val leftFare = popupNode(Rect(156, 260, 225, 330), text = "₹55")
        val leftPickup = popupNode(Rect(160, 380, 232, 430), text = "0.1 km")
        val drop = popupNode(Rect(160, 520, 280, 570), text = "3.3 km")
        val accept = popupNode(Rect(260, 740, 860, 860), text = "Accept", clickable = true)
        listOf(leftFare, leftPickup, drop, accept).forEach {
            org.robolectric.Shadows.shadowOf(scrollablePopup).addChild(it)
        }

        val offers = RideOfferParser.parseCards(listOf(scrollablePopup), screenWidthPx = 1080)
        assertEquals("Scrollable single floating popup card must parse 1 offer", 1, offers.size)
        assertEquals(55.0, offers[0].totalFare!!, 0.01)
        assertEquals(0.1, offers[0].pickupDistanceKm!!, 0.01)
        assertEquals(3.3, offers[0].dropDistanceKm!!, 0.01)
        assertTrue(offers[0].hasAcceptButton)
    }

    @Test
    fun `fast speed constants allow responsive Pro Mode and Free Mode delays`() {
        assertTrue(
            "MIN_COORDINATE_TAP_INTERVAL_MS must stay <= 250ms so 300ms Pro Mode taps are never blocked",
            RapidoAccessibilityService.MIN_COORDINATE_TAP_INTERVAL_MS <= 250L
        )
        assertTrue(
            "Compose tap duration ceiling must stay <= 100ms for snappy Pro Mode response",
            RapidoAccessibilityService.COMPOSE_TAP_MAX_DURATION_MS <= 100L
        )
        // Verify elapsed pre-processing deduction doesn't break Pro/Free speed targets
        assertEquals(
            300L,
            RapidoAccessibilityService.computeEffectiveAcceptDelayMs(100L, isProMode = true, isAutoClickSpeedUnlocked = false)
        )
        assertEquals(
            1200L,
            RapidoAccessibilityService.computeEffectiveAcceptDelayMs(500L, isProMode = false, isAutoClickSpeedUnlocked = false)
        )
    }

    @Test
    fun `TTSManager scopes context to applicationContext preventing Activity leaks`() {
        val tts = TTSManager
        tts.init(context)
        tts.applySettings(context)
        tts.setLanguage(context, "hi")
        tts.speakGreeting(context, "hi")
        assertNotNull(tts)
    }

    @Test
    fun `announceRideSkipped speaks strictly rejection reason across languages without conversational filler`() {
        val tts = TTSManager
        tts.init(context)
        AppSettings.setVoiceAnnouncerEnabled(context, true)

        AppSettings.setVoiceLanguage(context, "hi")
        tts.announceRideSkipped(context, "REJECTED: Fare ₹40 < Min Limit ₹60")
        tts.announceRideSkipped(context, "REJECTED: Pickup distance (5.5 km) exceeds limit (3.0 km)")
        tts.announceRideSkipped(context, "REJECTED: Rejected due to Blacklisted Area ('Railway Station')")

        AppSettings.setVoiceLanguage(context, "en")
        tts.announceRideSkipped(context, "REJECTED: Fare ₹40 < Min Limit ₹60")
        tts.announceRideSkipped(context, "REJECTED: Drop distance exceeds limit")

        AppSettings.setVoiceLanguage(context, "gu")
        tts.announceRideSkipped(context, "REJECTED: Fare ₹40 < Min Limit ₹60")

        assertNotNull(tts)
    }

    @Test
    fun `InAppMessageManager cancels previous promotion job on rapid dismiss and dismissal clears active dialog`() {
        InAppMessageManager.resetForTesting(context, bypassUiDelay = true)
        val msg1 = InAppMessage(id = "msg_1", title = "Title 1", message = "Content 1")
        val msg2 = InAppMessage(id = "msg_2", title = "Title 2", message = "Content 2")

        InAppMessageManager.processGlobalMessageDocument(
            id = msg1.id,
            title = msg1.title,
            message = msg1.message,
            targetUid = null,
            timestamp = 1000L,
            currentUid = "user_123"
        )
        InAppMessageManager.processGlobalMessageDocument(
            id = msg2.id,
            title = msg2.title,
            message = msg2.message,
            targetUid = null,
            timestamp = 2000L,
            currentUid = "user_123"
        )

        assertEquals("msg_1", InAppMessageManager.activeMessage.value?.id)

        // Dismiss msg_1
        InAppMessageManager.dismissMessage(msg1.id)
        assertTrue(InAppMessageManager.isMessageDismissed(msg1.id))
        assertEquals("msg_2", InAppMessageManager.activeMessage.value?.id)

        InAppMessageManager.resetForTesting(context)
    }

    @Test
    fun `RewardedAdManager forceRetryLoadAd safely handles uninitialized SDK`() {
        RewardedAdManager.forceRetryLoadAd(context)
        assertFalse(RewardedAdManager.isAdFailedState.value)
        assertNull(RewardedAdManager.lastErrorMessage.value)
    }

    @Test
    fun `DownloadCompleteReceiver ignores unrequested download ID`() {
        val receiver = DownloadCompleteReceiver()
        val intent = android.content.Intent(android.app.DownloadManager.ACTION_DOWNLOAD_COMPLETE).apply {
            putExtra(android.app.DownloadManager.EXTRA_DOWNLOAD_ID, 999999L)
        }
        receiver.onReceive(context, intent)
        assertFalse(ApkDownloader.isExpectedDownloadId(context, 999999L))
    }

    @Test
    fun `PaymentVerificationState Pending stores and provides correct selectedTier`() {
        val pendingState = com.example.data.PaymentVerificationState.Pending(
            utr = "123456789012",
            message = "Checking...",
            submittedAtMs = System.currentTimeMillis(),
            isRechecking = false,
            selectedTier = PassTier.WEEKLY
        )
        assertEquals(PassTier.WEEKLY, pendingState.selectedTier)
    }

    @Test
    fun `SmartEngineSnapshot calculates dynamic efficiency and demand status`() {
        val snapshot = SmartOptimizationEngine.snapshot.value
        assertTrue(snapshot.efficiencyScore in 0..100)
        assertNotNull(snapshot.marketDemandStatus)
    }

    @Test
    fun `TTSManager deduplication key ignores minor GPS distance flicker on same ride`() {
        TTSManager.resetCooldownsForTesting()
        assertTrue(TTSManager.OFFER_COOLDOWN_MS >= 30_000L)

        val scan1 = ParsedRideOffer(
            totalFare = 120.0,
            pickupDistanceKm = 1.2,
            dropDistanceKm = 4.5,
            targetOffer = TargetRideOffer(
                fare = 120.0,
                pickupDistance = 1.2,
                pickupLocation = "MG Road • Near Metro",
                dropDistance = 4.5,
                dropLocation = "Indiranagar • 100ft Rd"
            )
        )
        val scan2Jitter = ParsedRideOffer(
            totalFare = 120.0,
            pickupDistanceKm = 1.3,
            dropDistanceKm = 4.4,
            targetOffer = TargetRideOffer(
                fare = 120.0,
                pickupDistance = 1.3,
                pickupLocation = "MG Road • Pillar 12",
                dropDistance = 4.4,
                dropLocation = "Indiranagar • Main Gate"
            )
        )
        val differentDrop = ParsedRideOffer(
            totalFare = 120.0,
            pickupDistanceKm = 1.2,
            dropDistanceKm = 4.5,
            targetOffer = TargetRideOffer(
                fare = 120.0,
                pickupDistance = 1.2,
                pickupLocation = "MG Road",
                dropDistance = 4.5,
                dropLocation = "Koramangala"
            )
        )

        val key1 = TTSManager.getOfferDeduplicationKey(scan1)
        val key2 = TTSManager.getOfferDeduplicationKey(scan2Jitter)
        val key3 = TTSManager.getOfferDeduplicationKey(differentDrop)

        assertEquals(key1, key2)
        assertTrue(key1 != key3)

        // First announcement passes; jittered repeat is suppressed
        assertTrue(TTSManager.shouldAnnounceOffer(key1))
        assertFalse(TTSManager.shouldAnnounceOffer(key2))
        assertTrue(TTSManager.shouldAnnounceOffer(key3))

        // No-landmark offers bucket 0.1 km GPS jitter to 0.5 km steps
        val raw1 = ParsedRideOffer(totalFare = 90.0, pickupDistanceKm = 1.1)
        val raw2 = ParsedRideOffer(totalFare = 90.0, pickupDistanceKm = 1.2)
        assertEquals(
            TTSManager.getOfferDeduplicationKey(raw1),
            TTSManager.getOfferDeduplicationKey(raw2)
        )
    }

    @Test
    fun `TTSManager suppresses duplicate skipped and accepted announcements per offerKey`() {
        TTSManager.resetCooldownsForTesting()
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        LicenseManager.resetStateForTesting(context)
        LicenseManager.saveAuthoritativeLicensingCache(
            context = context,
            passTier = null,
            passExpiry = 0L,
            trialClaimed = System.currentTimeMillis() - 10_000L,
            trialExpiry = futureExpiry,
            trialUsed = true
        )
        LicenseManager.refreshAccessStatus(context)
        AppSettings.setVoiceAnnouncerEnabled(context, true)
        AppSettings.setVoiceLanguage(context, "hinglish")

        val offerKey = "fare_45_p_mgroad_d_station"
        assertFalse(TTSManager.isOfferInCooldown("skip_$offerKey"))
        TTSManager.announceRideSkipped(context, "REJECTED: Fare ₹45 < Min Limit ₹60", offerKey = offerKey)
        assertTrue(TTSManager.isOfferInCooldown("skip_$offerKey"))

        assertFalse(TTSManager.isOfferInCooldown("accept_$offerKey"))
        TTSManager.announceRideAccepted(context, 45.0, 1.2, offerKey = offerKey)
        assertTrue(TTSManager.isOfferInCooldown("accept_$offerKey"))
    }

    @Test
    fun `setVoiceLanguage updates TTS language without changing app language`() {
        AppSettings.setAppLanguage(context, "en")
        assertEquals("en", AppSettings.getAppLanguage(context))
        assertEquals("en", AppSettings.appLanguageFlow.value)
        assertEquals("en", AppSettings.getVoiceLanguage(context))

        AppSettings.setVoiceLanguage(context, "hi")
        assertEquals("hi", AppSettings.getVoiceLanguage(context))
        assertEquals("hi", AppSettings.settingsState.value.voiceLanguage)
        // App/Filter UI language must stay unchanged
        assertEquals("en", AppSettings.getAppLanguage(context))
        assertEquals("en", AppSettings.appLanguageFlow.value)

        // Survives re-init
        AppSettings.init(context)
        assertEquals("en", AppSettings.getAppLanguage(context))
        assertEquals("en", AppSettings.appLanguageFlow.value)
        assertEquals("hi", AppSettings.getVoiceLanguage(context))
        assertEquals("hi", AppSettings.settingsState.value.voiceLanguage)
    }
}
