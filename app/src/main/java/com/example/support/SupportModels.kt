package com.example.support

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Privacy-safe In-App Help & Support constants and domain models.
 * Zero external phone numbers, Telegram handles, or WhatsApp links anywhere.
 */
object SupportConstants {
    const val COLL_SUPPORT_TICKETS = "support_tickets"
    const val MAX_SCREENSHOT_WIDTH_PX = 720
    const val INITIAL_JPEG_QUALITY = 55
    const val MAX_SCREENSHOT_BASE64_LENGTH = 260_000
    const val MAX_ACTIVE_TICKETS = 2

    val ACTIVE_TICKET_STATUSES = setOf("OPEN", "NEEDS_ADMIN")
}

enum class SupportCategory(
    val id: String,
    val label: String,
    val chipText: String
) {
    AUTO_ACCEPT(
        id = "AUTO_ACCEPT",
        label = "Auto-Accept Issue",
        chipText = "Auto-Accept kaam nahi kar raha"
    ),
    PAYMENT_UTR(
        id = "PAYMENT_UTR",
        label = "Payment / UTR Pending",
        chipText = "Payment / UTR pending hai"
    ),
    OVERLAY_BUBBLE(
        id = "OVERLAY_BUBBLE",
        label = "Overlay Bubble Issue",
        chipText = "Overlay bubble gayab ho jata hai"
    ),
    POINTS_PASS(
        id = "POINTS_PASS",
        label = "Points / Ads / Pass",
        chipText = "Points / Ads / Pass issue"
    ),
    RESTRICTED_UPDATE(
        id = "RESTRICTED_UPDATE",
        label = "Restricted Settings / Update",
        chipText = "App Restricted Settings / Update problem"
    ),
    OTHER(
        id = "OTHER",
        label = "Other / Account Help",
        chipText = "Koi aur samasya"
    );

    companion object {
        fun fromId(raw: String?): SupportCategory {
            if (raw.isNullOrBlank()) return OTHER
            return entries.firstOrNull {
                it.id.equals(raw.trim(), ignoreCase = true) ||
                    it.name.equals(raw.trim(), ignoreCase = true)
            } ?: OTHER
        }
    }
}

data class DiagnosticCheckItem(
    val id: String,
    val title: String,
    val statusText: String,
    val isHealthy: Boolean,
    val actionLabel: String? = null
)

data class UtrDiagnosticSummary(
    val lastUtr: String? = null,
    val status: String = "NONE",
    val tierTitle: String? = null,
    val amount: Long? = null,
    val explanation: String = "Abhi koi pending UTR nahi mila.",
    val lastCheckedAtMs: Long = 0L
)

data class PointsPassSummary(
    val pointsBalance: Int = 0,
    val activePassType: String = "NONE",
    val passStatusLabel: String = "Free Mode",
    val passExpiryTimestamp: Long = 0L,
    val isRemoveAdsActive: Boolean = false,
    val removeAdsExpiryMs: Long = 0L,
    val isSynced: Boolean = false
)

data class AutoReplyResult(
    val category: SupportCategory,
    val title: String,
    val answerHinglish: String,
    val steps: List<String> = emptyList(),
    val matchedKeywords: List<String> = emptyList(),
    val showAutoAcceptDiagnostics: Boolean = false,
    val showPaymentDiagnostics: Boolean = false,
    val showOverlayOemHelp: Boolean = false,
    val showPointsPassHelp: Boolean = false,
    val showRestrictedAndUpdateActions: Boolean = false
)

data class SupportReplyItem(
    val sender: String = "ADMIN",
    val message: String = "",
    val timestampMs: Long = 0L
)

data class SupportTicketItem(
    val ticketId: String,
    val uid: String,
    val userName: String,
    val category: SupportCategory,
    val message: String,
    val screenshotBase64: String? = null,
    val status: String = "OPEN",
    val adminReply: String? = null,
    val resolvedBy: String? = null,
    val replies: List<SupportReplyItem> = emptyList(),
    val createdAtMs: Long = 0L,
    val updatedAtMs: Long = 0L
) {
    val isActive: Boolean
        get() = SupportConstants.ACTIVE_TICKET_STATUSES.contains(status.trim().uppercase())
}

sealed class CompressedScreenshotOutcome {
    data class Success(
        val base64: String,
        val previewBitmap: Bitmap,
        val widthPx: Int,
        val heightPx: Int,
        val jpegQuality: Int
    ) : CompressedScreenshotOutcome()

    data class Failure(val errorMessage: String) : CompressedScreenshotOutcome()
}

object SupportPolicy {
    fun countActiveTickets(tickets: List<SupportTicketItem>): Int {
        return tickets.count { it.isActive }
    }

    fun canSubmitNewTicket(tickets: List<SupportTicketItem>): Boolean {
        return countActiveTickets(tickets) < SupportConstants.MAX_ACTIVE_TICKETS
    }

    fun buildDiagnosticsMap(
        appVersion: String,
        androidSdk: Int,
        deviceModel: String,
        accessibilityEnabled: Boolean,
        overlayEnabled: Boolean,
        batteryUnrestricted: Boolean,
        activePassType: String,
        lastUtr: String?
    ): Map<String, Any> {
        return linkedMapOf(
            "appVersion" to appVersion,
            "androidSdk" to androidSdk,
            "deviceModel" to deviceModel,
            "accessibilityEnabled" to accessibilityEnabled,
            "overlayEnabled" to overlayEnabled,
            "batteryUnrestricted" to batteryUnrestricted,
            "activePassType" to activePassType,
            "lastUtr" to (lastUtr ?: "")
        )
    }
}

/**
 * Pure deterministic Hinglish/Hindi troubleshooting auto-reply engine.
 * Responds immediately before user escalates to Admin via in-app support tickets.
 */
object SupportAutoReplyEngine {

    fun replyForCategory(category: SupportCategory): AutoReplyResult {
        return when (category) {
            SupportCategory.AUTO_ACCEPT -> AutoReplyResult(
                category = SupportCategory.AUTO_ACCEPT,
                title = "Auto-Accept Health Check",
                answerHinglish = "Auto-Accept tabhi kaam karta hai jab neeche diye sabhi 5 checks GREEN hon. Agar koi check RED hai to uske saamne 'Fix / Open Settings' dabayein.",
                steps = listOf(
                    "Accessibility Service ON rakhein (Order Master ko allow karein).",
                    "Display Over Other Apps aur Battery Unrestricted ON rakhein.",
                    "Home screen par Master Switch ON rakhein aur apna Pass / Free Mode check karein."
                ),
                showAutoAcceptDiagnostics = true
            )

            SupportCategory.PAYMENT_UTR -> AutoReplyResult(
                category = SupportCategory.PAYMENT_UTR,
                title = "Payment / UTR Verification Help",
                answerHinglish = "UPI payment ke baad 12-digit UTR number verify hone me aam taur par 1–2 minute lagte hain. Bank SMS milte hi aapka Pass apne aap chalu ho jata hai — dubara payment na karein.",
                steps = listOf(
                    "Sahi 12-digit UTR number daalein (jaise 4267XXXXXXXX).",
                    "Receipt me paid amount aur selected Plan ka amount match hona chahiye.",
                    "Agar 5 minute se zyada ho gaye hain to 'Status Refresh' karein ya screenshot ke sath ticket bhejein."
                ),
                showPaymentDiagnostics = true
            )

            SupportCategory.OVERLAY_BUBBLE -> AutoReplyResult(
                category = SupportCategory.OVERLAY_BUBBLE,
                title = "Overlay Bubble Gayab Ho Raha Hai?",
                answerHinglish = "Xiaomi, Vivo, Oppo, Realme aur OnePlus phone background apps ko battery bachane ke liye band kar dete hain, jisse floating bubble hat jata hai.",
                steps = listOf(
                    "OEM Auto-Start ON karein taaki phone app ko kill na kare.",
                    "Battery Optimization ko 'Unrestricted / No Restrictions' par set karein.",
                    "Recents screen me Order Master app card par lock (🔒) lagayein."
                ),
                showOverlayOemHelp = true
            )

            SupportCategory.POINTS_PASS -> AutoReplyResult(
                category = SupportCategory.POINTS_PASS,
                title = "Points / Ads / Pass Status",
                answerHinglish = "Aapke Points, Active Pass aur Remove-Ads status server se sync hote hain. Agar abhi pass ya points update nahi dikh rahe to neeche 'Sync Refresh' dabayein.",
                steps = listOf(
                    "Refer & Earn se har valid dost par +20 Points milte hain.",
                    "Rewarded Ad dekhne ya Store se points se filters unlock kiye ja sakte hain.",
                    "Ads Hatayein Pass ya Pro Pass active hone par banner/interstitial ads band ho jate hain."
                ),
                showPointsPassHelp = true
            )

            SupportCategory.RESTRICTED_UPDATE -> AutoReplyResult(
                category = SupportCategory.RESTRICTED_UPDATE,
                title = "Restricted Settings & App Update",
                answerHinglish = "Android 13/14+ par sideloaded APK ke liye Accessibility toggle greyed-out dikhta hai. App Info -> 3-dots (⋮) -> 'Allow restricted settings' tap karne par woh unlock ho jata hai.",
                steps = listOf(
                    "Restricted Settings Guide kholkar 3 easy steps follow karein.",
                    "APK update install karne ke liye 'Install Unknown Apps' allow hona zaroori hai.",
                    "Neeche diye button se latest GitHub Release update check karein."
                ),
                showRestrictedAndUpdateActions = true
            )

            SupportCategory.OTHER -> AutoReplyResult(
                category = SupportCategory.OTHER,
                title = "In-App Sahayata",
                answerHinglish = "Kripya apni samasya upar likhein ya sahi topic chunein. Agar auto-help se kaam na bane to aap Admin ko direct in-app ticket aur screenshot bhej sakte hain.",
                steps = listOf(
                    "Ticket bhejne par aapke phone ke permission diagnostics automatically attach ho jate hain.",
                    "Admin ka jawab isi screen par 'Mere Support Tickets' me turant dikhega."
                )
            )
        }
    }

    fun evaluateQuery(rawQuery: String): AutoReplyResult {
        val q = rawQuery.trim().lowercase()
        if (q.isEmpty()) {
            return replyForCategory(SupportCategory.OTHER)
        }

        val banKeywords = listOf("ban", "block", "suspend", "blocked", "banned")
        val matchedBan = banKeywords.filter { q.contains(it) }
        if (matchedBan.isNotEmpty()) {
            return AutoReplyResult(
                category = SupportCategory.OTHER,
                title = "Account Ban / Block Jaankari",
                answerHinglish = "Agar aapka account temporary block ya suspend dikh raha hai, to yeh galat/fake UTR ya policy violation ke karan ho sakta hai. Kripya apna Captain ID aur sahi payment screenshot Admin ko ticket me bhejein taaki review ho sake.",
                steps = listOf(
                    "Fake ya duplicate UTR baar-baar submit karne se system auto-block laga sakta hai.",
                    "Neeche 'Still need help? Admin ko bhejein' dabakar apna valid reason aur screenshot bhejein."
                ),
                matchedKeywords = matchedBan
            )
        }

        val utrKeywords = listOf("utr", "payment", "upi", "paisa", "paise", "pending", "kat", "pay", "verify", "receipt", "qr")
        val matchedUtr = utrKeywords.filter { q.contains(it) }

        val acceptKeywords = listOf("accept", "auto", "ride", "accessibility", "rapido", "order", "kaam nahi", "nahi chal")
        val matchedAccept = acceptKeywords.filter { q.contains(it) }

        val bubbleKeywords = listOf("bubble", "overlay", "floating", "gayab", "kill", "battery", "autostart", "band ho", "hat jata")
        val matchedBubble = bubbleKeywords.filter { q.contains(it) }

        val pointsKeywords = listOf("points", "point", "pts", "ad", "ads", "pass", "expire", "refer", "coin", "store", "trial")
        val matchedPoints = pointsKeywords.filter { q.contains(it) }

        val updateKeywords = listOf("update", "apk", "restricted", "install", "version", "grey", "gray", "download", "settings")
        val matchedUpdate = updateKeywords.filter { q.contains(it) }

        val scored = listOf(
            SupportCategory.PAYMENT_UTR to matchedUtr,
            SupportCategory.AUTO_ACCEPT to matchedAccept,
            SupportCategory.OVERLAY_BUBBLE to matchedBubble,
            SupportCategory.POINTS_PASS to matchedPoints,
            SupportCategory.RESTRICTED_UPDATE to matchedUpdate
        ).maxByOrNull { it.second.size }

        return if (scored != null && scored.second.isNotEmpty()) {
            replyForCategory(scored.first).copy(matchedKeywords = scored.second)
        } else {
            AutoReplyResult(
                category = SupportCategory.OTHER,
                title = "Hinglish Smart Sahayata",
                answerHinglish = "Aapke sawal ke liye neeche diye quick health-check options try karein (Auto-Accept, UTR Pending, Overlay Bubble, Points/Pass, ya Restricted Settings). Agar samasya ab bhi hai to Admin ko in-app ticket bhejein.",
                steps = listOf(
                    "Ticket me apni samasya clear likhein aur chahein to screenshot jodein.",
                    "Admin ka reply aapko isi Support screen par real-time milega."
                )
            )
        }
    }
}

/**
 * Zero-storage-permission image compressor for Photo Picker URIs.
 * Decodes safely on Dispatchers.IO, scales width to <= 720px preserving aspect ratio,
 * and compresses JPEG starting at quality=55 so Base64 stays strictly <= 260,000 chars.
 */
object ScreenshotCompressor {

    suspend fun compressFromUri(context: Context, uri: Uri): CompressedScreenshotOutcome =
        withContext(Dispatchers.IO) {
            var sampledBitmap: Bitmap? = null
            try {
                val resolver = context.contentResolver
                val boundsOptions = BitmapFactory.Options().apply {
                    inJustDecodeBounds = true
                }
                val boundsStream = resolver.openInputStream(uri)
                    ?: return@withContext CompressedScreenshotOutcome.Failure(
                        "Screenshot padha nahi ja saka. Dobara select karein."
                    )
                boundsStream.use { stream ->
                    BitmapFactory.decodeStream(stream, null, boundsOptions)
                }

                val srcWidth = boundsOptions.outWidth
                val srcHeight = boundsOptions.outHeight
                if (srcWidth <= 0 || srcHeight <= 0) {
                    return@withContext CompressedScreenshotOutcome.Failure(
                        "Invalid image format. Kripya PNG ya JPG screenshot chunein."
                    )
                }

                var sampleSize = 1
                while ((srcWidth / sampleSize) > SupportConstants.MAX_SCREENSHOT_WIDTH_PX * 2) {
                    sampleSize *= 2
                }

                val decodeOptions = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val decodeStream = resolver.openInputStream(uri)
                    ?: return@withContext CompressedScreenshotOutcome.Failure(
                        "Screenshot padha nahi ja saka. Dobara select karein."
                    )
                sampledBitmap = decodeStream.use { stream ->
                    BitmapFactory.decodeStream(stream, null, decodeOptions)
                }

                val decoded = sampledBitmap ?: return@withContext CompressedScreenshotOutcome.Failure(
                    "Image load nahi ho saki. Chhota screenshot try karein."
                )

                val outcome = compressBitmap(decoded)
                if (outcome is CompressedScreenshotOutcome.Success && outcome.previewBitmap !== decoded) {
                    decoded.recycle()
                } else if (outcome is CompressedScreenshotOutcome.Failure) {
                    decoded.recycle()
                }
                outcome
            } catch (e: OutOfMemoryError) {
                sampledBitmap?.recycle()
                CompressedScreenshotOutcome.Failure(
                    "Image size bahut bada hai. Kripya chhota screenshot chunein."
                )
            } catch (e: Exception) {
                sampledBitmap?.recycle()
                CompressedScreenshotOutcome.Failure(
                    "Screenshot compress nahi ho saka: ${e.message ?: "Unknown error"}"
                )
            }
        }

    fun compressBitmap(
        source: Bitmap,
        maxWidthPx: Int = SupportConstants.MAX_SCREENSHOT_WIDTH_PX,
        initialQuality: Int = SupportConstants.INITIAL_JPEG_QUALITY,
        maxBase64Length: Int = SupportConstants.MAX_SCREENSHOT_BASE64_LENGTH
    ): CompressedScreenshotOutcome {
        return try {
            val widthCandidates = listOf(maxWidthPx, 540, 400, 320)
                .map { it.coerceAtLeast(160) }
                .distinct()
            val qualityCandidates = listOf(initialQuality, 45, 35, 25, 18, 12)
                .map { it.coerceIn(10, 90) }
                .distinct()

            var workingBitmap: Bitmap? = null
            for (targetMaxW in widthCandidates) {
                val scaled = scaleDownKeepingAspectRatio(source, targetMaxW)
                if (workingBitmap != null && workingBitmap !== source && workingBitmap !== scaled) {
                    workingBitmap.recycle()
                }
                workingBitmap = scaled

                for (q in qualityCandidates) {
                    val baos = ByteArrayOutputStream()
                    val compressedOk = scaled.compress(Bitmap.CompressFormat.JPEG, q, baos)
                    if (!compressedOk) continue
                    val bytes = baos.toByteArray()
                    val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    if (base64.length <= maxBase64Length) {
                        return CompressedScreenshotOutcome.Success(
                            base64 = base64,
                            previewBitmap = scaled,
                            widthPx = scaled.width,
                            heightPx = scaled.height,
                            jpegQuality = q
                        )
                    }
                }
            }

            if (workingBitmap != null && workingBitmap !== source) {
                workingBitmap.recycle()
            }
            CompressedScreenshotOutcome.Failure(
                "Screenshot 260KB limit se bada hai. Kripya crop karke dobara chunein."
            )
        } catch (e: Exception) {
            CompressedScreenshotOutcome.Failure(
                "Screenshot process nahi ho saka: ${e.message ?: "Error"}"
            )
        }
    }

    internal fun scaleDownKeepingAspectRatio(source: Bitmap, maxWidthPx: Int): Bitmap {
        val srcWidth = source.width
        val srcHeight = source.height
        if (srcWidth <= 0 || srcHeight <= 0 || srcWidth <= maxWidthPx) {
            return source
        }
        val ratio = maxWidthPx.toFloat() / srcWidth.toFloat()
        val targetWidth = max(1, maxWidthPx)
        val targetHeight = max(1, (srcHeight * ratio).roundToInt())
        return Bitmap.createScaledBitmap(source, targetWidth, targetHeight, true)
    }
}
