package com.example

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
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
        assertTrue(rulesText.contains("resource.data.uid == request.auth.uid"))
        assertTrue(rulesText.contains("request.resource.data.status == 'OPEN'"))
        assertTrue(rulesText.contains("request.resource.data.screenshotBase64.size() <= 280000"))
        assertTrue(rulesText.contains("allow update, delete: if isAdmin();"))
    }
}
