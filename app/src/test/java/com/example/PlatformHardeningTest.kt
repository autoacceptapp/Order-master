package com.example

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.OrderEntity
import com.example.data.OrderRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlatformHardeningTest {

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
        ApkDownloader.installedSignatureSha256ProviderForTesting = null
        ApkDownloader.packageArchiveInfoProviderForTesting = null
        ApkDownloader.cancelDownload(context)
    }

    @Test
    fun `overlay drag bounds subtract top status bar and bottom gesture insets`() {
        val bounds = FloatingOverlayService.computeOverlayDragBounds(
            screenWidthPx = 1080,
            screenHeightPx = 2400,
            insetLeftPx = 0,
            insetTopPx = 128,
            insetRightPx = 0,
            insetBottomPx = 144,
            buttonSizePx = 140
        )

        assertEquals(0, bounds.minX)
        assertEquals(128, bounds.minY)
        assertEquals(940, bounds.maxX)
        assertEquals(2116, bounds.maxY)

        // Landscape cutouts / nav bar on left & right are also respected
        val landscapeBounds = FloatingOverlayService.computeOverlayDragBounds(
            screenWidthPx = 2400,
            screenHeightPx = 1080,
            insetLeftPx = 96,
            insetTopPx = 64,
            insetRightPx = 48,
            insetBottomPx = 72,
            buttonSizePx = 140
        )
        assertEquals(96, landscapeBounds.minX)
        assertEquals(64, landscapeBounds.minY)
        assertEquals(2212, landscapeBounds.maxX)
        assertEquals(868, landscapeBounds.maxY)
    }

    @Test
    fun `floating overlay toggleMode shows lock toast and refuses dead state when TTS_VOICE is locked`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.AUTO_CLICK to futureExpiry
            )
        )
        AppSettings.setAutoClickEnabled(context, true)
        assertTrue(AppSettings.isAutoClickEnabled(context))
        assertFalse(LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE))

        val service = Robolectric.buildService(FloatingOverlayService::class.java).get()
        service.toggleMode()

        assertEquals(
            "Voice Announcements locked \u2014 unlock in Store",
            ShadowToast.getTextOfLatestToast()
        )
        assertTrue(
            "Auto-Click must remain ON instead of silently entering a dead muted VOICE state",
            AppSettings.isAutoClickEnabled(context)
        )
    }

    @Test
    fun `floating overlay toggleMode switches to VOICE smoothly when TTS_VOICE is unlocked`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.TTS_VOICE to futureExpiry
            )
        )
        AppSettings.setAutoClickEnabled(context, true)
        AppSettings.setVoiceAnnouncerEnabled(context, false)

        val service = Robolectric.buildService(FloatingOverlayService::class.java).get()
        service.toggleMode()

        assertFalse(AppSettings.isAutoClickEnabled(context))
        assertTrue(AppSettings.isVoiceAnnouncerEnabled(context))
        assertEquals(
            "Voice-Only Mode Active (TTS Spoken Alerts Only)",
            ShadowToast.getTextOfLatestToast()
        )
    }

    @Test
    fun `download complete validation ignores unrequested ids even on cold start`() {
        // Fresh state: activeDownloadId == -1L and SharedPreferences empty
        assertFalse(ApkDownloader.isExpectedDownloadId(context, -1L))
        assertFalse(ApkDownloader.isExpectedDownloadId(context, 0L))
        assertFalse(ApkDownloader.isExpectedDownloadId(context, 9999L))

        // Spoofed/external broadcast must be ignored without changing DownloadState
        val receiver = DownloadCompleteReceiver()
        val spoofedIntent = Intent(DownloadManager.ACTION_DOWNLOAD_COMPLETE).apply {
            putExtra(DownloadManager.EXTRA_DOWNLOAD_ID, 4242L)
        }
        receiver.onReceive(context, spoofedIntent)
        assertTrue(ApkDownloader.downloadState.value is DownloadState.Idle)

        // When a legitimate active_download_id is persisted, only that exact ID matches
        context.getSharedPreferences(ApkDownloader.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(ApkDownloader.KEY_ACTIVE_DOWNLOAD_ID, 777L)
            .apply()

        assertTrue(ApkDownloader.isExpectedDownloadId(context, 777L))
        assertFalse(ApkDownloader.isExpectedDownloadId(context, 778L))
    }

    @Test
    fun `room order dao prunes entries older than 30 days while retaining recent records`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.orderDao()
            val nowMs = 1_800_000_000_000L
            val dayMs = 86_400_000L

            dao.insertOrder(
                OrderEntity(
                    timestamp = nowMs - (35L * dayMs),
                    fare = 120.0,
                    pickupDistanceKm = 1.0,
                    dropDistanceKm = 5.0,
                    pickupLocation = "Old Pickup",
                    dropLocation = "Old Drop",
                    isAccepted = true,
                    decisionReason = "Accepted"
                )
            )
            dao.insertOrder(
                OrderEntity(
                    timestamp = nowMs - (10L * dayMs),
                    fare = 180.0,
                    pickupDistanceKm = 0.8,
                    dropDistanceKm = 6.2,
                    pickupLocation = "Recent Pickup",
                    dropLocation = "Recent Drop",
                    isAccepted = true,
                    decisionReason = "Accepted"
                )
            )

            val deletedCount = dao.pruneOrdersOlderThan(nowMs - OrderRepository.RETENTION_PERIOD_MS)
            assertEquals(1, deletedCount)

            val remaining = dao.getAllOrders().first()
            assertEquals(1, remaining.size)
            assertEquals("Recent Pickup", remaining.first().pickupLocation)
        } finally {
            db.close()
        }
    }

    @Test
    fun `openOemAutoStartSettings never throws across OEM manufacturers`() {
        val oems = listOf("Xiaomi", "Vivo", "Oppo", "Realme", "OnePlus", "Samsung", "Google")
        val originalManufacturer = Build.MANUFACTURER
        val originalBrand = Build.BRAND
        try {
            for (oem in oems) {
                ReflectionHelpers.setStaticField(Build::class.java, "MANUFACTURER", oem)
                ReflectionHelpers.setStaticField(Build::class.java, "BRAND", oem)
                assertTrue("Expected safe fallback true for $oem", PermissionUtils.openOemAutoStartSettings(context))
            }
        } finally {
            ReflectionHelpers.setStaticField(Build::class.java, "MANUFACTURER", originalManufacturer)
            ReflectionHelpers.setStaticField(Build::class.java, "BRAND", originalBrand)
        }
    }

    @Test
    fun `github update manager fallback url selects release or debug apk by build type`() {
        assertEquals("app-debug.apk", GitHubUpdateManager.resolveFallbackApkFileName(isDebugBuild = true))
        assertEquals("app-release.apk", GitHubUpdateManager.resolveFallbackApkFileName(isDebugBuild = false))

        assertTrue(
            GitHubUpdateManager.resolveFallbackDownloadUrl("v1.2.3", isDebugBuild = false)
                .endsWith("/releases/download/v1.2.3/app-release.apk")
        )
        assertTrue(
            GitHubUpdateManager.resolveFallbackDownloadUrl("v1.2.3", isDebugBuild = true)
                .endsWith("/releases/download/v1.2.3/app-debug.apk")
        )
    }

    @Test
    fun `utf8 hindi and rupee string resources render intact`() {
        assertEquals("Order Master", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.settings_oem_title).contains("Xiaomi"))
        assertEquals("\u2713 Order Master is up to date (v1.0.2)", context.getString(R.string.settings_updater_up_to_date_format, "v1.0.2"))
    }

    @Test
    fun `release build never selects debug apk asset and apk downloader rejects mismatched build type`() {
        val debugOnlyAssets = org.json.JSONArray().apply {
            put(org.json.JSONObject().apply {
                put("name", "app-debug.apk")
                put("browser_download_url", "https://github.com/autoacceptapp/Order-master/releases/download/v1.0.2-debug-build-105/app-debug.apk")
                put("size", 5_000_000L)
            })
        }

        // Release builds must reject debug-only release assets cleanly
        val releaseSelection = GitHubUpdateManager.selectCompatibleApkAsset(debugOnlyAssets, isDebugBuild = false)
        assertEquals(null, releaseSelection)

        // Debug builds select app-debug.apk
        val debugSelection = GitHubUpdateManager.selectCompatibleApkAsset(debugOnlyAssets, isDebugBuild = true)
        assertEquals("app-debug.apk", debugSelection?.fileName)

        // Release builds select app-release.apk / *-release.apk even when debug APK is also present
        val mixedAssets = org.json.JSONArray().apply {
            put(org.json.JSONObject().apply {
                put("name", "app-debug.apk")
                put("browser_download_url", "https://example.com/app-debug.apk")
                put("size", 5_000_000L)
            })
            put(org.json.JSONObject().apply {
                put("name", "OrderMaster-v1.0.2-build-106-release.apk")
                put("browser_download_url", "https://example.com/OrderMaster-v1.0.2-build-106-release.apk")
                put("size", 6_000_000L)
            })
        }
        val mixedReleaseSelection = GitHubUpdateManager.selectCompatibleApkAsset(mixedAssets, isDebugBuild = false)
        assertEquals("OrderMaster-v1.0.2-build-106-release.apk", mixedReleaseSelection?.fileName)

        assertFalse(ApkDownloader.isCompatibleApkForBuildType("https://example.com/app-debug.apk", "app-debug.apk", isDebugBuild = false))
        assertTrue(ApkDownloader.isCompatibleApkForBuildType("https://example.com/app-release.apk", "app-release.apk", isDebugBuild = false))
    }

    @Test
    fun `floating overlay toggleMode cleanly restores voice state on AUTO to VOICE to AUTO and updates visual badge`() {
        val futureExpiry = System.currentTimeMillis() + 3_600_000L
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.AUTO_CLICK to futureExpiry,
                FeatureIds.TTS_VOICE to futureExpiry
            )
        )
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setFloatingOverlayEnabled(context, true)
        AppSettings.setAutoClickEnabled(context, true)
        AppSettings.setVoiceAnnouncerEnabled(context, false)

        val controller = Robolectric.buildService(FloatingOverlayService::class.java).create()
        val service = controller.get()
        assertEquals("AUTO", service.getModeBadgeTextForTesting())

        // AUTO -> VOICE: auto-enables voice announcer & shows VOICE
        service.toggleMode()
        assertFalse(AppSettings.isAutoClickEnabled(context))
        assertTrue(AppSettings.isVoiceAnnouncerEnabled(context))
        assertEquals("VOICE", service.getModeBadgeTextForTesting())

        // VOICE -> AUTO: restores voice announcer back to OFF & shows AUTO
        service.toggleMode()
        assertTrue(AppSettings.isAutoClickEnabled(context))
        assertFalse(AppSettings.isVoiceAnnouncerEnabled(context))
        assertEquals("AUTO", service.getModeBadgeTextForTesting())

        // When Auto-Click is OFF and voice announcer is OFF (even though TTS_VOICE is unlocked), badge shows PAUSED
        AppSettings.setAutoClickEnabled(context, false)
        service.updateVisualState(false)
        assertEquals("PAUSED", service.getModeBadgeTextForTesting())

        // When TTS_VOICE is locked by Admin and Auto-Click is OFF, badge shows LOCK
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.AUTO_CLICK to futureExpiry,
                FeatureIds.TTS_VOICE to futureExpiry
            ),
            locked = setOf(FeatureIds.TTS_VOICE)
        )
        service.updateVisualState(false)
        assertEquals("LOCK", service.getModeBadgeTextForTesting())

        controller.destroy()
    }

    @Test
    fun `floating overlay stays active in Expired Free Mode when floating_overlay is unlocked via Points and stops when locked or expired`() {
        val now = LicenseManager.getCurrentServerTimeMs()
        val futureExpiry = now + 3_600_000L

        // 1. Force AccessStatus.Expired (Free Mode: no active Pass or Trial)
        LicenseManager.setLicensingForTesting(
            passTier = null,
            passExpiry = 0L,
            trialClaimed = now - 200_000_000L,
            trialExpiry = now - 10_000L,
            trialUsed = true
        )
        assertTrue(LicenseManager.accessStatus.value is AccessStatus.Expired)

        // 2. Unlock FLOATING_OVERLAY + MIN_FARE + TTS_VOICE via Points in Free Mode
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.FLOATING_OVERLAY to futureExpiry,
                FeatureIds.TTS_VOICE to futureExpiry
            )
        )
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setFloatingOverlayEnabled(context, true)
        AppSettings.setVoiceAnnouncerEnabled(context, true)

        val controller = Robolectric.buildService(FloatingOverlayService::class.java).create()
        val service = controller.get()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        // Overlay service MUST stay active despite AccessStatus.Expired, showing Free Mode AUTO
        assertTrue(FloatingOverlayService.isServiceRunning)
        assertFalse(
            "FloatingOverlayService must remain active in Expired/Free mode when FLOATING_OVERLAY is unlocked via Points",
            Shadows.shadowOf(service).isStoppedBySelf
        )
        assertEquals("AUTO", service.getModeBadgeTextForTesting())

        // 3. Toggling Auto-Click OFF enters Voice-Only ("VOICE"), and toggling back ON restores "AUTO"
        AppSettings.setAutoClickEnabled(context, false)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(Shadows.shadowOf(service).isStoppedBySelf)
        assertEquals("VOICE", service.getModeBadgeTextForTesting())

        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.FLOATING_OVERLAY to futureExpiry,
                FeatureIds.TTS_VOICE to futureExpiry,
                FeatureIds.AUTO_CLICK to futureExpiry
            )
        )
        AppSettings.setAutoClickEnabled(context, true)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(Shadows.shadowOf(service).isStoppedBySelf)
        assertEquals("AUTO", service.getModeBadgeTextForTesting())

        // 4. Locking FLOATING_OVERLAY by Admin stops the service immediately via lockedFeatures observer
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.FLOATING_OVERLAY to futureExpiry
            ),
            locked = setOf(FeatureIds.FLOATING_OVERLAY)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "FloatingOverlayService must stop immediately when Admin locks FLOATING_OVERLAY",
            Shadows.shadowOf(service).isStoppedBySelf
        )
        controller.destroy()

        // 5. Verify expiry of Points unlock also stops service immediately
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(
                FeatureIds.MIN_FARE to futureExpiry,
                FeatureIds.FLOATING_OVERLAY to futureExpiry
            )
        )
        AppSettings.setAutoAcceptEnabled(context, true)
        AppSettings.setFloatingOverlayEnabled(context, true)
        val controller2 = Robolectric.buildService(FloatingOverlayService::class.java).create()
        val service2 = controller2.get()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(Shadows.shadowOf(service2).isStoppedBySelf)

        // Points unlock for FLOATING_OVERLAY expires/is removed
        LicenseManager.setFeatureLocksForTesting(
            unlocked = mapOf(FeatureIds.MIN_FARE to futureExpiry)
        )
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue(
            "FloatingOverlayService must stop immediately when FLOATING_OVERLAY Points unlock expires",
            Shadows.shadowOf(service2).isStoppedBySelf
        )
        controller2.destroy()
    }

    @Test
    fun `order entity default timestamp uses server adjusted time and formatDateTime is consistent`() {
        val simulatedServerNow = 1_900_000_000_000L
        LicenseManager.recordServerTimeSync(simulatedServerNow)

        val order = OrderEntity(
            fare = 150.0,
            isAccepted = true,
            decisionReason = "Accepted"
        )
        assertTrue(
            "OrderEntity default timestamp must use LicenseManager.getCurrentServerTimeMs()",
             kotlin.math.abs(order.timestamp - simulatedServerNow) < 5_000L
        )

        val formatted1 = GlobalAdminManager.formatDateTime(simulatedServerNow)
        val formatted2 = GlobalAdminManager.formatDateTime(simulatedServerNow)
        assertEquals(formatted1, formatted2)
        assertTrue(formatted1.isNotBlank())
    }

    @Test
    fun `floating overlay touch end blocks ACTION_CANCEL ghost toggle and snaps cleanly to nearest edge`() {
        // ACTION_CANCEL (incoming call / system back-gesture / notification shade) must NEVER toggle mode
        assertFalse(
            FloatingOverlayService.shouldToggleModeOnTouchEnd(
                actionMasked = android.view.MotionEvent.ACTION_CANCEL,
                isDragging = false,
                pressDurationMs = 80L
            )
        )
        // Quick tap on ACTION_UP without dragging toggles mode
        assertTrue(
            FloatingOverlayService.shouldToggleModeOnTouchEnd(
                actionMasked = android.view.MotionEvent.ACTION_UP,
                isDragging = false,
                pressDurationMs = 120L
            )
        )
        // Drag release or long press must NOT toggle mode
        assertFalse(
            FloatingOverlayService.shouldToggleModeOnTouchEnd(
                actionMasked = android.view.MotionEvent.ACTION_UP,
                isDragging = true,
                pressDurationMs = 120L
            )
        )
        assertFalse(
            FloatingOverlayService.shouldToggleModeOnTouchEnd(
                actionMasked = android.view.MotionEvent.ACTION_UP,
                isDragging = false,
                pressDurationMs = 600L
            )
        )

        // Edge snapping keeps floating button clear of centered Rapido Accept/Reject controls
        val bounds = FloatingOverlayService.computeOverlayDragBounds(
            screenWidthPx = 1080,
            screenHeightPx = 2000,
            insetLeftPx = 0,
            insetTopPx = 100,
            insetRightPx = 0,
            insetBottomPx = 20,
            buttonSizePx = 180
        )
        assertEquals(24, FloatingOverlayService.computeSnappedEdgeX(currentX = 200, bounds = bounds, edgeMarginPx = 24))
        assertEquals(876, FloatingOverlayService.computeSnappedEdgeX(currentX = 700, bounds = bounds, edgeMarginPx = 24))
    }

    @Test
    fun `accessibility service sheds caches on low memory and cleans up safely on OEM onUnbind`() {
        val controller = Robolectric.buildService(RapidoAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            for (i in 1..25) {
                RapidoAccessibilityService.addProcessedOfferForTesting(service, "offer_$i")
            }
            assertEquals(25, RapidoAccessibilityService.getProcessedOfferCountForTesting(service))

            service.shedMemoryCaches("onLowMemory")
            assertEquals(10, RapidoAccessibilityService.getProcessedOfferCountForTesting(service))
            assertNull(RapidoAccessibilityService.getLastSanitizedUiSnapshotJson())

            FloatingOverlayService.setTemporarilyUntouchable(true)
            assertTrue(FloatingOverlayService.isTemporarilyUntouchable())
            service.onUnbind(android.content.Intent())
            assertFalse(RapidoAccessibilityService.isServiceRunning)
            assertFalse(
                "onUnbind must clear stuck FLAG_NOT_TOUCHABLE on FloatingOverlayService",
                FloatingOverlayService.isTemporarilyUntouchable()
            )
            assertTrue(service.shouldShowOemRecoveryNotification(isMasterAutoAcceptEnabled = true))
            assertFalse(service.shouldShowOemRecoveryNotification(isMasterAutoAcceptEnabled = false))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `rapido service triggers cooldown-guarded cloud config refresh after 3 consecutive parse misses`() {
        val controller = Robolectric.buildService(RapidoAccessibilityService::class.java).create()
        val service = controller.get()
        var refreshCalls = 0
        try {
            com.example.data.repository.AppConfigRepository.resetForceRefreshCooldownForTesting()
            service.resetParseMissStateForTesting()
            com.example.data.repository.AppConfigRepository.forceRefreshOverrideForTesting = {
                refreshCalls++
                com.example.data.repository.AppConfig(latestVersionCode = 999)
            }

            // First 2 misses on active offer window must NOT refresh yet
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 1_000L))
            assertEquals(1, service.getConsecutiveParseMissesForTesting())
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 2_000L))
            assertEquals(2, service.getConsecutiveParseMissesForTesting())

            // A successful parse resets consecutive miss counter cleanly
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 1, nowElapsedMs = 3_000L))
            assertEquals(0, service.getConsecutiveParseMissesForTesting())

            // 3 consecutive misses on active offer window trigger cooldown-guarded refresh
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 4_000L))
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 5_000L))
            assertTrue(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 6_000L))
            assertEquals(0, service.getConsecutiveParseMissesForTesting())

            // Within 10-minute cooldown, 3 more misses must NOT re-trigger
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 7_000L))
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 8_000L))
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = 9_000L))

            // Give IO coroutine a moment to run test override once
            Thread.sleep(150L)
            assertEquals(1, refreshCalls)

            // After 10-minute cooldown, 3 more misses trigger a second refresh
            val afterCooldown = 6_000L + RapidoAccessibilityService.PARSE_MISS_REFRESH_COOLDOWN_MS + 1_000L
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = afterCooldown))
            assertFalse(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = afterCooldown + 10L))
            assertTrue(service.onOfferParseOutcome(hasActiveOfferWindow = true, parsedCount = 0, nowElapsedMs = afterCooldown + 20L))
            Thread.sleep(150L)
            assertEquals(2, refreshCalls)
        } finally {
            com.example.data.repository.AppConfigRepository.resetForceRefreshCooldownForTesting()
            service.resetParseMissStateForTesting()
            controller.destroy()
        }
    }

    @Test
    fun `github update manager supports etag 304 and rate-limited head redirect fallback`() = runBlocking {
        try {
            GitHubUpdateManager.clearCachedUpdate(context)
            GitHubUpdateManager.clearSkippedVersion(context)
            context.getSharedPreferences(GitHubUpdateManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()

            val expectedApk = GitHubUpdateManager.resolveFallbackApkFileName()
            var seenIfNoneMatch: String? = null

            // 1. 200 OK saves ETag & caches update
            GitHubUpdateManager.httpTestInterceptor = { url, method, headers ->
                if (url == GitHubUpdateManager.LATEST_RELEASE_API_URL && method == "GET") {
                    seenIfNoneMatch = headers["If-None-Match"]
                    GitHubUpdateManager.HttpTestResponse(
                        code = 200,
                        body = """
                            {
                              "tag_name": "v2.0.0-build-99999",
                              "name": "Build 99999",
                              "body": "ETag release",
                              "published_at": "2026-11-29T00:00:00Z",
                              "assets": [
                                {
                                  "name": "$expectedApk",
                                  "browser_download_url": "https://github.com/autoacceptapp/Order-master/releases/download/v2.0.0-build-99999/$expectedApk",
                                  "size": 1234567
                                }
                              ]
                            }
                        """.trimIndent(),
                        headers = mapOf("ETag" to "\"etag-v2-99999\"")
                    )
                } else null
            }

            val firstResult = GitHubUpdateManager.checkForUpdates(
                context = context,
                currentVersion = "1.0.0",
                currentVersionCode = 1,
                notifySystem = false
            )
            assertTrue("Expected UpdateAvailable on 200 OK, got $firstResult", firstResult is UpdateResult.UpdateAvailable)
            assertEquals("v2.0.0-build-99999", (firstResult as UpdateResult.UpdateAvailable).latestVersion)

            // 2. Subsequent check sends If-None-Match and receives 304 Not Modified -> returns cached UpdateAvailable cleanly
            GitHubUpdateManager.httpTestInterceptor = { url, method, headers ->
                if (url == GitHubUpdateManager.LATEST_RELEASE_API_URL && method == "GET") {
                    seenIfNoneMatch = headers["If-None-Match"]
                    GitHubUpdateManager.HttpTestResponse(code = 304)
                } else null
            }
            val notModifiedResult = GitHubUpdateManager.checkForUpdates(
                context = context,
                currentVersion = "1.0.0",
                currentVersionCode = 1,
                notifySystem = false
            )
            assertEquals("\"etag-v2-99999\"", seenIfNoneMatch)
            assertTrue("304 Not Modified must reuse cached update without error, got $notModifiedResult", notModifiedResult is UpdateResult.UpdateAvailable)

            // 3. Clear cache and hit HTTP 403/429 rate limit -> HEAD redirect fallback extracts tag cleanly
            GitHubUpdateManager.clearCachedUpdate(context)
            GitHubUpdateManager.httpTestInterceptor = { url, method, _ ->
                when {
                    url == GitHubUpdateManager.LATEST_RELEASE_API_URL -> GitHubUpdateManager.HttpTestResponse(code = 429)
                    url == GitHubUpdateManager.LATEST_RELEASE_WEB_URL && method == "HEAD" -> GitHubUpdateManager.HttpTestResponse(
                        code = 302,
                        headers = mapOf("Location" to "https://github.com/autoacceptapp/Order-master/releases/tag/v3.0.0-build-999999")
                    )
                    else -> null
                }
            }
            val rateLimitedResult = GitHubUpdateManager.checkForUpdates(
                context = context,
                currentVersion = "1.0.0",
                currentVersionCode = 1,
                notifySystem = false
            )
            assertTrue("429 + HEAD redirect fallback must succeed cleanly, got $rateLimitedResult", rateLimitedResult is UpdateResult.UpdateAvailable)
            val fallbackUpdate = rateLimitedResult as UpdateResult.UpdateAvailable
            assertEquals("v3.0.0-build-999999", fallbackUpdate.latestVersion)
            assertEquals(999999, fallbackUpdate.latestVersionCode)
            assertTrue(fallbackUpdate.downloadUrl.endsWith("/releases/download/v3.0.0-build-999999/$expectedApk"))

            // 4. Rate limit with NO redirect & NO cache returns NoUpdate (no alarming error dialog)
            GitHubUpdateManager.clearCachedUpdate(context)
            GitHubUpdateManager.httpTestInterceptor = { _, _, _ -> GitHubUpdateManager.HttpTestResponse(code = 403) }
            val silentFallback = GitHubUpdateManager.checkForUpdates(
                context = context,
                currentVersion = "1.0.0",
                currentVersionCode = 1,
                notifySystem = false
            )
            assertTrue("Rate limit without redirect/cache must return NoUpdate instead of Error, got $silentFallback", silentFallback is UpdateResult.NoUpdate)
        } finally {
            GitHubUpdateManager.httpTestInterceptor = null
            GitHubUpdateManager.clearCachedUpdate(context)
        }
    }

    @Test
    fun `license manager tolerates 4-min negative NTP drift while rejecting 10-min rollback and self-healing online`() {
        try {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofHours(24))
            LicenseManager.resetStateForTesting(context)

            val now = System.currentTimeMillis()
            val elapsed = android.os.SystemClock.elapsedRealtime()

            // Save active Pro Pass so offline grace is active
            LicenseManager.saveAuthoritativeLicensingCache(
                context = context,
                passTier = PassTier.MONTHLY,
                passExpiry = now + 7L * 86_400_000L,
                trialClaimed = 0L,
                trialExpiry = 0L,
                trialUsed = false
            )

            // 1. Minor 4-minute negative NTP adjustment (now vs lastSync = now + 240s, wall delta = -240s) -> tolerated NONE
            LicenseManager.setLastServerSyncForTesting(
                elapsedMs = elapsed,
                wallClockMs = now + 240_000L
            )
            assertEquals(
                LicenseManager.ClockTamperStatus.NONE,
                LicenseManager.classifyClockTampering(context)
            )
            assertFalse(LicenseManager.isOfflineGracePeriodExpired(context))

            // 2. Hard 10-minute rollback exploit -> HARD_TAMPER & voids grace immediately
            LicenseManager.setLastServerSyncForTesting(
                elapsedMs = elapsed,
                wallClockMs = now + 600_000L
            )
            assertEquals(
                LicenseManager.ClockTamperStatus.HARD_TAMPER,
                LicenseManager.classifyClockTampering(context)
            )
            assertTrue(LicenseManager.isOfflineGracePeriodExpired(context))

            // 3. Authoritative online sync heals baseline back to NONE
            LicenseManager.healClockBaselineAfterOnlineSync(context, trustedServerMs = now)
            assertEquals(
                LicenseManager.ClockTamperStatus.NONE,
                LicenseManager.classifyClockTampering(context)
            )
        } finally {
            LicenseManager.resetStateForTesting(context)
        }
    }

    @Test
    fun `rapido service tap jitter stays within bounds and physical screen and randomizes press duration`() {
        val buttonBounds = android.graphics.Rect(400, 1800, 680, 1900)
        // Edge tap near left-top corner of button with extreme negative jitter must clamp inside bounds
        val (clampedMinX, clampedMinY) = RapidoAccessibilityService.computeJitteredTapCoordinates(
            x = 402f,
            y = 1802f,
            bounds = buttonBounds,
            screenWidth = 1080f,
            screenHeight = 2400f,
            jitterX = -50f,
            jitterY = -50f
        )
        assertEquals(400f, clampedMinX)
        assertEquals(1800f, clampedMinY)

        // Edge tap near right-bottom corner of button & screen edge with extreme positive jitter must clamp safely
        val (clampedMaxX, clampedMaxY) = RapidoAccessibilityService.computeJitteredTapCoordinates(
            x = 1078f,
            y = 2398f,
            bounds = android.graphics.Rect(1000, 2300, 1100, 2420),
            screenWidth = 1080f,
            screenHeight = 2400f,
            jitterX = 50f,
            jitterY = 50f
        )
        assertEquals(1079f, clampedMaxX)
        assertEquals(2399f, clampedMaxY)

        // Null bounds still clamps cleanly within physical screen
        val (screenClampedX, screenClampedY) = RapidoAccessibilityService.computeJitteredTapCoordinates(
            x = 2f,
            y = 2398f,
            bounds = null,
            screenWidth = 1080f,
            screenHeight = 2400f,
            jitterX = -8f,
            jitterY = 8f
        )
        assertEquals(0f, screenClampedX)
        assertEquals(2399f, screenClampedY)

        // Tap durations must always fall within human-like 55..105ms range
        val sampledDurations = (1..40).map { RapidoAccessibilityService.randomTapDurationMs() }
        assertTrue(sampledDurations.all { it in RapidoAccessibilityService.MIN_TAP_DURATION_MS..RapidoAccessibilityService.MAX_TAP_DURATION_MS })
        assertTrue("Expected randomized tap durations across 40 samples", sampledDurations.toSet().size > 1)
    }

    @Test
    fun `hardware id manager detects cloned or dual space environments safely and leaves primary user intact`() {
        // Primary profile (/data/user/0, UID 10245, user serial 0) -> false
        assertFalse(
            HardwareIdManager.evaluateClonedEnvironmentSignals(
                filesDirPath = "/data/user/0/com.aistudio.smarttext.wkjm/files",
                callingUid = 10245,
                userSerialNumber = 0L
            )
        )
        // Robolectric / standard runtime environment returns false without crashing
        assertFalse(HardwareIdManager.isRunningInClonedEnvironment(context))

        // Secondary Android user UID (999 * 100_000 + 10245) -> true
        assertTrue(
            HardwareIdManager.evaluateClonedEnvironmentSignals(
                filesDirPath = "/data/user/0/com.aistudio.smarttext.wkjm/files",
                callingUid = 99910245,
                userSerialNumber = 0L
            )
        )
        // Secondary UserManager serial number != 0 -> true
        assertTrue(
            HardwareIdManager.evaluateClonedEnvironmentSignals(
                filesDirPath = "/data/user/0/com.aistudio.smarttext.wkjm/files",
                callingUid = 10245,
                userSerialNumber = 10L
            )
        )
        // Cloner / Dual Space paths -> true
        listOf(
            "/data/user/999/com.aistudio.smarttext.wkjm/files",
            "/data/user/10/com.aistudio.smarttext.wkjm/files",
            "/data/data/com.parallel.space.pro/virtual/0/com.aistudio.smarttext.wkjm/files",
            "/data/user/0/com.lbe.parallel.intl/files",
            "/data/user/0/com.dkplugin.clone/files"
        ).forEach { clonerPath ->
            assertTrue(
                "Expected cloner detection for path $clonerPath",
                HardwareIdManager.evaluateClonedEnvironmentSignals(
                    filesDirPath = clonerPath,
                    callingUid = 10245,
                    userSerialNumber = 0L
                )
            )
        }
    }

    @Test
    fun `license manager blocks free trial in cloned environments while keeping paid pro pass active`() {
        try {
            LicenseManager.resetStateForTesting(context)
            LicenseManager.clonedEnvironmentOverrideForTesting = true

            val now = System.currentTimeMillis()

            // 1. Cached Free Trial in cloned environment MUST be blocked with Expired + friendly message
            LicenseManager.saveAuthoritativeLicensingCache(
                context = context,
                passTier = null,
                passExpiry = 0L,
                trialClaimed = now - 10_000L,
                trialExpiry = now + 86_400_000L,
                trialUsed = true
            )
            LicenseManager.refreshAccessStatus(context)
            val cachedBlockedStatus = LicenseManager.accessStatus.value
            assertTrue("Expected Expired when trial runs in cloner, got $cachedBlockedStatus", cachedBlockedStatus is AccessStatus.Expired)
            assertEquals(
                LicenseManager.CLONED_ENV_TRIAL_BLOCKED_MESSAGE,
                (cachedBlockedStatus as AccessStatus.Expired).message
            )

            // 2. Live Free Trial state in cloned environment MUST also remain blocked
            LicenseManager.setLicensingForTesting(
                passTier = null,
                passExpiry = 0L,
                trialClaimed = now - 10_000L,
                trialExpiry = now + 86_400_000L,
                trialUsed = true
            )
            val liveBlockedStatus = LicenseManager.accessStatus.value
            assertTrue(liveBlockedStatus is AccessStatus.Expired)
            assertEquals(
                LicenseManager.CLONED_ENV_TRIAL_BLOCKED_MESSAGE,
                (liveBlockedStatus as AccessStatus.Expired).message
            )

            // 3. Paid Pro Pass users MUST NEVER be blocked even if cloner check triggers
            LicenseManager.setLicensingForTesting(
                passTier = PassTier.MONTHLY,
                passExpiry = now + 86_400_000L,
                trialClaimed = now - 200_000_000L,
                trialExpiry = now - 100_000_000L,
                trialUsed = true
            )
            val paidStatus = LicenseManager.accessStatus.value
            assertTrue("Paid Pro Pass must NEVER be blocked in cloned env, got $paidStatus", paidStatus is AccessStatus.PassActive)
            assertEquals(PassTier.MONTHLY, (paidStatus as AccessStatus.PassActive).passTier)
        } finally {
            LicenseManager.resetStateForTesting(context)
        }
    }

    @Test
    fun `apk downloader promptInstall rejects untrusted apk, deletes file, and emits signature error`() {
        val fakeApk = java.io.File(context.cacheDir, "untrusted_update_${System.nanoTime()}.apk")
        fakeApk.writeText("NOT_A_VALID_SIGNED_APK")
        assertTrue(fakeApk.exists())
        try {
            val launched = ApkDownloader.promptInstall(context, fakeApk)
            assertFalse("Untrusted/corrupt APK must be blocked from installation", launched)
            assertFalse("Untrusted APK file must be deleted on verification failure", fakeApk.exists())
            val state = ApkDownloader.downloadState.value
            assertTrue("Expected DownloadState.Error, got $state", state is DownloadState.Error)
            assertEquals(
                "Update verification failed: untrusted APK signature.",
                (state as DownloadState.Error).message
            )
        } finally {
            fakeApk.delete()
            ApkDownloader.resetState()
        }
    }

    @Test
    fun `apk downloader verifyDownloadedApkSignature fails closed on empty, missing, or mismatched signatures`() {
        val apkFile = java.io.File(context.cacheDir, "sig_check_${System.nanoTime()}.apk")
        apkFile.writeText("PLACEHOLDER_ARCHIVE_BYTES")
        try {
            val trustedCertBytes = "order-master-trusted-release-cert".toByteArray()
            val untrustedCertBytes = "attacker-repackaged-cert".toByteArray()
            val trustedSha256 = java.security.MessageDigest.getInstance("SHA-256")
                .digest(trustedCertBytes)
                .joinToString("") { "%02X".format(java.util.Locale.US, it) }

            val trustedPkgInfo = android.content.pm.PackageInfo().apply {
                packageName = context.packageName
                val cert = android.content.pm.Signature(trustedCertBytes)
                signingInfo = android.content.pm.SigningInfo(
                    3,
                    listOf(cert),
                    emptyList(),
                    null
                ).also {
                    Shadows.shadowOf(it).setSignatures(arrayOf(cert))
                }
            }
            assertTrue(
                "Test fixture SigningInfo must expose apkContentsSigners",
                trustedPkgInfo.signingInfo?.apkContentsSigners?.isNotEmpty() == true
            )

            // 1. Fail-closed when installed app signature extraction returns empty string
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ -> trustedPkgInfo }
            ApkDownloader.installedSignatureSha256ProviderForTesting = { "" }
            assertFalse(
                "Empty installed signature must fail closed (return false)",
                ApkDownloader.verifyDownloadedApkSignature(context, apkFile)
            )

            // 2. Fail-closed when downloaded APK signature mismatches installed signature
            val untrustedPkgInfo = android.content.pm.PackageInfo().apply {
                packageName = context.packageName
                val cert = android.content.pm.Signature(untrustedCertBytes)
                signingInfo = android.content.pm.SigningInfo(
                    3,
                    listOf(cert),
                    emptyList(),
                    null
                ).also {
                    Shadows.shadowOf(it).setSignatures(arrayOf(cert))
                }
            }
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ -> untrustedPkgInfo }
            ApkDownloader.installedSignatureSha256ProviderForTesting = { trustedSha256 }
            assertFalse(
                "Mismatched APK signature must be rejected",
                ApkDownloader.verifyDownloadedApkSignature(context, apkFile)
            )

            // 3. Fail-closed when downloaded APK has no signing certificates
            val unsignedPkgInfo = android.content.pm.PackageInfo().apply {
                packageName = context.packageName
                signingInfo = null
            }
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ -> unsignedPkgInfo }
            assertFalse(
                "APK missing signing certificates must be rejected",
                ApkDownloader.verifyDownloadedApkSignature(context, apkFile)
            )

            // 4. Fail-closed when downloaded APK packageName mismatches installed app
            val wrongPackageInfo = android.content.pm.PackageInfo().apply {
                packageName = "com.attacker.spoofed.app"
                signingInfo = trustedPkgInfo.signingInfo
            }
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ -> wrongPackageInfo }
            assertFalse(
                "APK with mismatched packageName must be rejected",
                ApkDownloader.verifyDownloadedApkSignature(context, apkFile)
            )

            // 5. Fail-closed when archive cannot be parsed (null PackageInfo)
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ -> null }
            assertFalse(
                "Unreadable/null archive PackageInfo must be rejected",
                ApkDownloader.verifyDownloadedApkSignature(context, apkFile)
            )

            // 6. Positive path: matching packageName and matching SHA-256 certificate succeeds
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ -> trustedPkgInfo }
            assertTrue(
                "Matching package name and SHA-256 certificate must pass verification",
                ApkDownloader.verifyDownloadedApkSignature(context, apkFile)
            )
        } finally {
            ApkDownloader.installedSignatureSha256ProviderForTesting = null
            ApkDownloader.packageArchiveInfoProviderForTesting = null
            apkFile.delete()
            ApkDownloader.resetState()
        }
    }

    @Test
    fun `android manifest invite deep link blocks cleartext http scheme`() {
        val manifestFile = listOf(
            java.io.File("app/src/main/AndroidManifest.xml"),
            java.io.File("src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() } ?: error("AndroidManifest.xml not found")

        val manifestText = manifestFile.readText()
        assertFalse(
            "Cleartext http:// invite deep link must be removed from AndroidManifest.xml",
            manifestText.contains("android:scheme=\"http\"")
        )
        assertTrue(manifestText.contains("android:scheme=\"https\""))
        assertTrue(manifestText.contains("android:scheme=\"ordermaster\""))
    }

    @Test
    fun `apk downloader tryAutoPromptInstall deduplicates repeated prompts for same path`() {
        val apkFile = java.io.File(context.cacheDir, "dedup_update_${System.nanoTime()}.apk")
        apkFile.writeText("PLACEHOLDER_APK_BYTES")
        try {
            var signatureChecks = 0
            ApkDownloader.installedSignatureSha256ProviderForTesting = { "" }
            ApkDownloader.packageArchiveInfoProviderForTesting = { _, _ ->
                signatureChecks++
                null
            }

            // First call invokes promptInstall path (blocks on fail-closed sig check, returns false)
            assertFalse(ApkDownloader.tryAutoPromptInstall(context, apkFile))
            // Verify signature check ran via installedSignatureSha256ProviderForTesting or early exit;
            // Second call for the same path MUST be skipped before touching signature verification or installer
            ApkDownloader.installedSignatureSha256ProviderForTesting = {
                throw AssertionError("Second tryAutoPromptInstall must be deduplicated before calling promptInstall")
            }
            assertFalse(ApkDownloader.tryAutoPromptInstall(context, apkFile))

            // Explicit cancelDownload clears deduplication cache for future downloads
            ApkDownloader.cancelDownload(context)
            if (!apkFile.exists()) {
                apkFile.writeText("PLACEHOLDER_APK_BYTES")
            }
            var promptReached = false
            ApkDownloader.installedSignatureSha256ProviderForTesting = {
                promptReached = true
                ""
            }
            assertFalse(ApkDownloader.tryAutoPromptInstall(context, apkFile))
            assertTrue("Expected cancelDownload to clear autoPromptedApkPaths", promptReached)
        } finally {
            ApkDownloader.installedSignatureSha256ProviderForTesting = null
            ApkDownloader.packageArchiveInfoProviderForTesting = null
            apkFile.delete()
            ApkDownloader.cancelDownload(context)
        }
    }

    @Test
    fun `rapido service skips duplicate coordinate tap when compose click dismisses overlay cleanly`() {
        val controller = Robolectric.buildService(RapidoAccessibilityService::class.java).create()
        val service = controller.get()
        try {
            val cardBounds = android.graphics.Rect(0, 400, 1080, 1200)

            // 1. Empty roots (overlay dismissed cleanly after ACTION_CLICK) MUST skip coordinate tap
            assertTrue(
                service.shouldSkipCoordinateFallbackAfterComposeClick(
                    postComposeRoots = emptyList(),
                    liveCardBounds = cardBounds
                )
            )

            // 2. Active offer node present and still enabled inside card bounds -> allow coordinate fallback
            val rootEnabled = android.view.accessibility.AccessibilityNodeInfo.obtain()
            val offerTextNode = android.view.accessibility.AccessibilityNodeInfo.obtain().apply {
                text = "₹145 2.0 km Accept"
                setBoundsInScreen(cardBounds)
            }
            val acceptBtnEnabled = android.view.accessibility.AccessibilityNodeInfo.obtain().apply {
                text = "Accept"
                isEnabled = true
                isClickable = true
                setBoundsInScreen(android.graphics.Rect(100, 1000, 980, 1140))
            }
            Shadows.shadowOf(rootEnabled).apply {
                addChild(offerTextNode)
                addChild(acceptBtnEnabled)
            }
            assertFalse(
                service.shouldSkipCoordinateFallbackAfterComposeClick(
                    postComposeRoots = listOf(rootEnabled),
                    liveCardBounds = cardBounds
                )
            )

            // 3. Accept button present inside card bounds but now disabled -> skip coordinate fallback
            acceptBtnEnabled.isEnabled = false
            assertTrue(
                service.shouldSkipCoordinateFallbackAfterComposeClick(
                    postComposeRoots = listOf(rootEnabled),
                    liveCardBounds = cardBounds
                )
            )
            @Suppress("DEPRECATION")
            rootEnabled.recycle()
        } finally {
            controller.destroy()
        }
    }
}
