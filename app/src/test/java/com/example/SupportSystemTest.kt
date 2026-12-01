package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.support.CompressedScreenshotOutcome
import com.example.support.ScreenshotCompressor
import com.example.support.SupportAutoReplyEngine
import com.example.support.SupportCategory
import com.example.support.SupportConstants
import com.example.support.SupportPolicy
import com.example.support.SupportTicketItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SupportSystemTest {

    @Test
    fun `keyword auto-reply matches all required support topics in Hinglish`() {
        val utrReply = SupportAutoReplyEngine.evaluateQuery("mera utr payment pending hai")
        assertEquals(SupportCategory.PAYMENT_UTR, utrReply.category)
        assertTrue(utrReply.showPaymentDiagnostics)

        val acceptReply = SupportAutoReplyEngine.evaluateQuery("auto accept rapido ride kaam nahi kar raha")
        assertEquals(SupportCategory.AUTO_ACCEPT, acceptReply.category)
        assertTrue(acceptReply.showAutoAcceptDiagnostics)

        val bubbleReply = SupportAutoReplyEngine.evaluateQuery("overlay bubble gayab ho jata hai")
        assertEquals(SupportCategory.OVERLAY_BUBBLE, bubbleReply.category)
        assertTrue(bubbleReply.showOverlayOemHelp)

        val pointsReply = SupportAutoReplyEngine.evaluateQuery("mere points aur ad pass nahi dikh rahe")
        assertEquals(SupportCategory.POINTS_PASS, pointsReply.category)
        assertTrue(pointsReply.showPointsPassHelp)

        val updateReply = SupportAutoReplyEngine.evaluateQuery("restricted settings update problem")
        assertEquals(SupportCategory.RESTRICTED_UPDATE, updateReply.category)
        assertTrue(updateReply.showRestrictedAndUpdateActions)

        val banReply = SupportAutoReplyEngine.evaluateQuery("mera account ban ho gaya hai")
        assertEquals(SupportCategory.OTHER, banReply.category)
        assertTrue(banReply.title.contains("Ban", ignoreCase = true))
    }

    @Test
    fun `auto replies never expose phone numbers or external chat handles`() {
        val forbiddenRegex = Regex("telegram|whatsapp|t\\.me|wa\\.me|\\+91|\\b[6-9][0-9]{9}\\b", RegexOption.IGNORE_CASE)
        val replies = SupportCategory.entries.map { SupportAutoReplyEngine.replyForCategory(it) } +
            listOf("utr", "accept", "bubble", "overlay", "points", "ad", "ban", "update")
                .map { SupportAutoReplyEngine.evaluateQuery(it) }

        replies.forEach { reply ->
            val combined = buildString {
                append(reply.title).append(' ')
                append(reply.answerHinglish).append(' ')
                append(reply.steps.joinToString(" "))
            }
            assertFalse(
                "Privacy violation found in reply '${reply.title}': $combined",
                forbiddenRegex.containsMatchIn(combined)
            )
        }
    }

    @Test
    fun `screenshot compressor scales width to max 720px preserving aspect ratio and stays under 260k chars`() {
        val wideBitmap = Bitmap.createBitmap(1440, 2880, Bitmap.Config.ARGB_8888)
        try {
            val outcome = ScreenshotCompressor.compressBitmap(wideBitmap)
            assertTrue("Expected Success outcome but got $outcome", outcome is CompressedScreenshotOutcome.Success)
            val success = outcome as CompressedScreenshotOutcome.Success
            assertEquals(720, success.widthPx)
            assertEquals(1440, success.heightPx)
            assertTrue(success.base64.isNotEmpty())
            assertTrue(
                "Base64 length ${success.base64.length} exceeded ${SupportConstants.MAX_SCREENSHOT_BASE64_LENGTH}",
                success.base64.length <= SupportConstants.MAX_SCREENSHOT_BASE64_LENGTH
            )
            success.previewBitmap.recycle()
        } finally {
            wideBitmap.recycle()
        }
    }

    @Test
    fun `compressFromUri succeeds for valid image URI despite inJustDecodeBounds returning null`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempFile = File.createTempFile("support_test_screenshot", ".png", context.cacheDir)
        val sourceBitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(tempFile).use { out ->
                assertTrue(sourceBitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
            }
            val uri = Uri.fromFile(tempFile)
            val outcome = ScreenshotCompressor.compressFromUri(context, uri)
            assertTrue("Expected Success outcome from valid URI but got $outcome", outcome is CompressedScreenshotOutcome.Success)
            val success = outcome as CompressedScreenshotOutcome.Success
            assertTrue("Expected width <= 720 but got ${success.widthPx}", success.widthPx <= SupportConstants.MAX_SCREENSHOT_WIDTH_PX)
            assertTrue(success.base64.isNotEmpty())
            assertTrue(success.base64.length <= SupportConstants.MAX_SCREENSHOT_BASE64_LENGTH)
            success.previewBitmap.recycle()
        } finally {
            sourceBitmap.recycle()
            tempFile.delete()
        }
    }

    @Test
    fun `compressFromUri returns clear Failure when URI cannot be opened`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val missingUri = Uri.fromFile(File(context.cacheDir, "does_not_exist_${System.nanoTime()}.png"))
        val outcome = ScreenshotCompressor.compressFromUri(context, missingUri)
        assertTrue("Expected Failure outcome for missing URI but got $outcome", outcome is CompressedScreenshotOutcome.Failure)
    }

    @Test
    fun `active ticket limit strictly caps OPEN and NEEDS_ADMIN tickets at 2`() {
        val resolvedTickets = listOf(
            SupportTicketItem("t1", "u1", "A", SupportCategory.PAYMENT_UTR, "msg1", status = "RESOLVED"),
            SupportTicketItem("t2", "u1", "A", SupportCategory.AUTO_ACCEPT, "msg2", status = "AUTO_RESOLVED"),
            SupportTicketItem("t3", "u1", "A", SupportCategory.OTHER, "msg3", status = "CLOSED")
        )
        assertEquals(0, SupportPolicy.countActiveTickets(resolvedTickets))
        assertTrue(SupportPolicy.canSubmitNewTicket(resolvedTickets))

        val oneActive = resolvedTickets + SupportTicketItem(
            "t4", "u1", "A", SupportCategory.AUTO_ACCEPT, "msg4", status = "OPEN"
        )
        assertEquals(1, SupportPolicy.countActiveTickets(oneActive))
        assertTrue(SupportPolicy.canSubmitNewTicket(oneActive))

        val twoActive = oneActive + SupportTicketItem(
            "t5", "u1", "A", SupportCategory.PAYMENT_UTR, "msg5", status = "NEEDS_ADMIN"
        )
        assertEquals(2, SupportPolicy.countActiveTickets(twoActive))
        assertFalse(SupportPolicy.canSubmitNewTicket(twoActive))
    }

    @Test
    fun `diagnostics map includes all required fields`() {
        val map = SupportPolicy.buildDiagnosticsMap(
            appVersion = "1.2.3 (10)",
            androidSdk = 34,
            deviceModel = "Xiaomi Redmi",
            accessibilityEnabled = true,
            overlayEnabled = false,
            batteryUnrestricted = true,
            activePassType = "DAILY",
            lastUtr = "426719823451"
        )
        assertEquals("1.2.3 (10)", map["appVersion"])
        assertEquals(34, map["androidSdk"])
        assertEquals("Xiaomi Redmi", map["deviceModel"])
        assertEquals(true, map["accessibilityEnabled"])
        assertEquals(false, map["overlayEnabled"])
        assertEquals(true, map["batteryUnrestricted"])
        assertEquals("DAILY", map["activePassType"])
        assertEquals("426719823451", map["lastUtr"])
    }

    @Test
    fun `firestore rules enforce support_tickets privacy, OPEN create status, and screenshot size limit`() {
        val rulesFile = listOf(
            File("firestore.rules"),
            File("../firestore.rules")
        ).firstOrNull { it.exists() } ?: error("firestore.rules not found")

        val rulesText = rulesFile.readText()
        assertTrue(rulesText.contains("match /support_tickets/{ticketId}"))
        assertTrue(rulesText.contains("function isValidSupportTicketCreate()"))
        assertTrue(rulesText.contains("resource.data.uid == request.auth.uid"))
        assertTrue(rulesText.contains("data.status == 'OPEN'"))
        assertTrue(rulesText.contains("data.screenshotBase64.size() <= 800000"))
        assertTrue(rulesText.contains("!('autoSolved' in data)"))
        assertTrue(rulesText.contains("!('autoSolveReason' in data)"))
        assertTrue(rulesText.contains("data.createdAt <= request.time"))
        assertTrue(rulesText.contains("data.updatedAt <= request.time"))
        assertTrue(rulesText.contains("data.replies.size() == 0"))
        assertTrue(rulesText.contains("request.resource.data.actionType in ['INIT_PROFILE', 'MIGRATE_PROFILE']"))
        assertTrue(rulesText.contains("data.pointsCost <= 100000"))
        assertTrue(rulesText.contains("allow update, delete: if isAdmin();"))
    }

    @Test
    fun `OrderMasterApplication registers high-importance admin_messages_alerts channel`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val nm = context.getSystemService(NotificationManager::class.java)
        val channel = nm.getNotificationChannel(OrderMasterApplication.ADMIN_MESSAGES_CHANNEL_ID)
        assertNotNull("Expected admin_messages_alerts channel to be registered", channel)
        assertEquals("admin_messages_alerts", channel.id)
        assertEquals("Admin & Support Alerts", channel.name.toString())
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
    }

    @Test
    fun `InAppMessageManager posts status-bar notifications for user messages and SYSTEM_NOTIFICATION without re-firing after restart`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = app.getSystemService(NotificationManager::class.java)
        val shadowNm = shadowOf(nm)
        nm.cancelAll()

        InAppMessageManager.resetForTesting(app, bypassUiDelay = true)
        try {
            // 1. Routine global announcement (no displayType) -> popup queued, no system notification
            assertTrue(
                InAppMessageManager.processGlobalMessageDocument(
                    id = "global_popup_1",
                    title = "Tip",
                    message = "Keep battery unrestricted.",
                    targetUid = "ALL",
                    timestamp = 1_000L,
                    currentUid = "uid_1"
                )
            )
            assertFalse(InAppMessageManager.isMessageNotified("global_popup_1"))
            assertEquals(0, shadowNm.allNotifications.size)

            // 2. Global message with displayType == SYSTEM_NOTIFICATION -> posts system notification
            assertTrue(
                InAppMessageManager.processGlobalMessageDocument(
                    id = "global_sys_2",
                    title = "Maintenance Alert",
                    message = "Scheduled maintenance at midnight.",
                    targetUid = "ALL",
                    timestamp = 2_000L,
                    currentUid = "uid_1",
                    displayType = "SYSTEM_NOTIFICATION"
                )
            )
            assertTrue(InAppMessageManager.isMessageNotified("global_sys_2"))
            assertEquals(1, shadowNm.allNotifications.size)

            // 3. Direct / support user message -> posts system notification on ADMIN_MESSAGES_CHANNEL_ID
            assertTrue(
                InAppMessageManager.processUserMessageDocument(
                    id = "support_reply_3",
                    title = "Support Reply",
                    message = "Aapka UTR verify ho gaya hai.",
                    targetUid = "uid_1",
                    timestamp = 3_000L,
                    currentUid = "uid_1"
                )
            )
            assertTrue(InAppMessageManager.isMessageNotified("support_reply_3"))
            assertEquals(2, shadowNm.allNotifications.size)
            assertTrue(
                shadowNm.allNotifications.all { it.channelId == OrderMasterApplication.ADMIN_MESSAGES_CHANNEL_ID }
            )

            // 4. Simulated app restart: persisted notified_msg_ids prevents re-firing old system notifications
            nm.cancelAll()
            InAppMessageManager.reloadPersistedIdsForTesting(app)
            val rePosted = InAppMessageManager.postSystemNotificationIfNeeded(
                InAppMessage(
                    id = "support_reply_3",
                    title = "Support Reply",
                    message = "Aapka UTR verify ho gaya hai.",
                    targetUid = "uid_1"
                )
            )
            assertFalse("Restart must not re-fire already notified message", rePosted)
            assertEquals(0, shadowNm.allNotifications.size)
        } finally {
            InAppMessageManager.resetForTesting(app, bypassUiDelay = false)
        }
    }
}
