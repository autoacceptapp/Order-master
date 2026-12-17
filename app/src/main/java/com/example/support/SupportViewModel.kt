package com.example.support

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AccessStatus
import com.example.AppSettings
import com.example.BuildConfig
import com.example.DeviceUtils
import com.example.GitHubUpdateManager
import com.example.GlobalAdminManager
import com.example.LicenseManager
import com.example.PassManager
import com.example.PermissionUtils
import com.example.UpdateResult
import com.example.auth.GoogleAuthManager
import com.example.data.PaymentVerificationRepository
import com.example.data.PaymentVerificationState
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.util.Date

data class SupportUiState(
    val selectedCategory: SupportCategory? = null,
    val queryInput: String = "",
    val autoReply: AutoReplyResult? = null,
    val diagnosticChecks: List<DiagnosticCheckItem> = emptyList(),
    val utrSummary: UtrDiagnosticSummary = UtrDiagnosticSummary(),
    val isRefreshingUtr: Boolean = false,
    val pointsPassSummary: PointsPassSummary = PointsPassSummary(),
    val isSyncingPointsPass: Boolean = false,
    val isCheckingUpdates: Boolean = false,
    val updateStatusMessage: String? = null,
    val showEscalationForm: Boolean = false,
    val ticketCategory: SupportCategory = SupportCategory.OTHER,
    val ticketMessage: String = "",
    val screenshotBase64: String? = null,
    val screenshotPreviewBitmap: Bitmap? = null,
    val screenshotInfoLabel: String? = null,
    val isCompressingScreenshot: Boolean = false,
    val screenshotError: String? = null,
    val isSubmittingTicket: Boolean = false,
    val ticketSubmitFeedback: String? = null,
    val ticketSubmitError: String? = null,
    val tickets: List<SupportTicketItem> = emptyList(),
    val isLoadingTickets: Boolean = true,
    val ticketsError: String? = null
) {
    val activeTicketCount: Int
        get() = SupportPolicy.countActiveTickets(tickets)

    val canSubmitMoreTickets: Boolean
        get() = SupportPolicy.canSubmitNewTicket(tickets)
}

class SupportViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "SupportViewModel"
    }

    private val _uiState = MutableStateFlow(SupportUiState())
    val uiState: StateFlow<SupportUiState> = _uiState.asStateFlow()

    private var ticketsListener: ListenerRegistration? = null
    private var authObserverJob: Job? = null
    private var attachedUid: String? = null

    init {
        val ctx = application.applicationContext
        runAutoAcceptDiagnostics(ctx)
        refreshPointsPassSnapshot()
        observeAuthAndTickets(ctx)
    }

    private fun observeAuthAndTickets(context: Context) {
        authObserverJob?.cancel()
        authObserverJob = viewModelScope.launch {
            GoogleAuthManager.userAuthState.collectLatest { authState ->
                val resolvedUid = resolveAuthenticatedUid() ?: authState.uid
                if (resolvedUid.isNullOrBlank()) {
                    detachTicketsListener()
                    attachedUid = null
                    _uiState.update {
                        it.copy(
                            tickets = emptyList(),
                            isLoadingTickets = false,
                            ticketsError = null
                        )
                    }
                } else if (attachedUid != resolvedUid) {
                    attachTicketsListener(context, resolvedUid)
                }
            }
        }
    }

    private fun resolveAuthenticatedUid(): String? {
        return try {
            val ctx = getApplication<Application>().applicationContext
            if (FirebaseApp.getApps(ctx).isEmpty()) return null
            FirebaseAuth.getInstance().currentUser?.uid
        } catch (e: Exception) {
            Log.w(TAG, "Unable to resolve FirebaseAuth uid: ${e.message}")
            null
        }
    }

    private fun attachTicketsListener(context: Context, uid: String) {
        detachTicketsListener()
        if (FirebaseApp.getApps(context).isEmpty()) {
            _uiState.update { it.copy(isLoadingTickets = false, ticketsError = null) }
            return
        }

        attachedUid = uid
        _uiState.update { it.copy(isLoadingTickets = true, ticketsError = null) }

        try {
            val db = FirebaseFirestore.getInstance()
            // Query ONLY by uid (no composite index required) and sort in Kotlin.
            ticketsListener = db.collection(SupportConstants.COLL_SUPPORT_TICKETS)
                .whereEqualTo("uid", uid)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "support_tickets listener error: ${error.message}")
                        _uiState.update {
                            it.copy(
                                isLoadingTickets = false,
                                ticketsError = "Tickets load karne me dikkat aayi. Network check karke dobara dekhein."
                            )
                        }
                        return@addSnapshotListener
                    }

                    val parsed = snapshot?.documents
                        ?.mapNotNull { doc -> parseTicketDocument(doc) }
                        ?.sortedByDescending { maxOf(it.updatedAtMs, it.createdAtMs) }
                        ?: emptyList()

                    _uiState.update {
                        it.copy(
                            tickets = parsed,
                            isLoadingTickets = false,
                            ticketsError = null
                        )
                    }
                }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach support_tickets listener: ${e.message}", e)
            _uiState.update {
                it.copy(
                    isLoadingTickets = false,
                    ticketsError = "Support tickets connect nahi ho sake."
                )
            }
        }
    }

    private fun detachTicketsListener() {
        try {
            ticketsListener?.remove()
        } catch (e: Exception) {
            Log.w(TAG, "Listener remove warning: ${e.message}")
        } finally {
            ticketsListener = null
        }
    }

    override fun onCleared() {
        super.onCleared()
        authObserverJob?.cancel()
        detachTicketsListener()
    }

    fun onQueryChanged(value: String) {
        _uiState.update { it.copy(queryInput = value) }
    }

    fun onSelectIssueChip(context: Context, category: SupportCategory) {
        val reply = SupportAutoReplyEngine.replyForCategory(category)
        _uiState.update {
            it.copy(
                selectedCategory = category,
                ticketCategory = category,
                autoReply = reply
            )
        }
        triggerContextualActions(context, reply)
    }

    fun submitSearchQuery(context: Context) {
        val query = _uiState.value.queryInput.trim()
        val reply = SupportAutoReplyEngine.evaluateQuery(query)
        _uiState.update {
            it.copy(
                selectedCategory = reply.category,
                ticketCategory = reply.category,
                autoReply = reply,
                ticketMessage = if (it.ticketMessage.isBlank() && query.length >= 6) query else it.ticketMessage
            )
        }
        triggerContextualActions(context, reply)
    }

    private fun triggerContextualActions(context: Context, reply: AutoReplyResult) {
        if (reply.showAutoAcceptDiagnostics) {
            runAutoAcceptDiagnostics(context)
        }
        if (reply.showPaymentDiagnostics) {
            refreshPaymentUtrDiagnostic(context)
        }
        if (reply.showPointsPassHelp) {
            syncPointsAndPass(context)
        }
    }

    fun openEscalationForm(category: SupportCategory? = null) {
        _uiState.update { state ->
            state.copy(
                showEscalationForm = true,
                ticketCategory = category ?: state.selectedCategory ?: state.ticketCategory,
                ticketSubmitFeedback = null,
                ticketSubmitError = null
            )
        }
    }

    fun closeEscalationForm() {
        _uiState.update { it.copy(showEscalationForm = false) }
    }

    fun onTicketCategoryChanged(category: SupportCategory) {
        _uiState.update { it.copy(ticketCategory = category) }
    }

    fun onTicketMessageChanged(message: String) {
        _uiState.update {
            it.copy(
                ticketMessage = message.take(1000),
                ticketSubmitError = null,
                ticketSubmitFeedback = null
            )
        }
    }

    fun runAutoAcceptDiagnostics(context: Context) {
        try {
            val accessibilityOn = PermissionUtils.isAccessibilityServiceEnabled(context)
            val overlayOn = PermissionUtils.canDrawOverlays(context)
            val batteryUnrestricted = PermissionUtils.isIgnoringBatteryOptimizations(context)
            val masterSwitchOn = AppSettings.isAutoAcceptEnabled(context)
            val accessStatus = LicenseManager.accessStatus.value
            val hasCapability = LicenseManager.hasAnyAutoAcceptCapability()

            val passHealthy = accessStatus is AccessStatus.PassActive ||
                accessStatus is AccessStatus.TrialActive ||
                hasCapability

            val passStatusText = when (accessStatus) {
                is AccessStatus.PassActive -> "${accessStatus.passTier.title} Chalu (${accessStatus.formattedRemaining})"
                is AccessStatus.TrialActive -> "Free Trial Chalu (${accessStatus.formattedRemaining})"
                is AccessStatus.Expired -> if (hasCapability) {
                    "Free Mode / Points Filter Active"
                } else {
                    "Pass/Filter inactive — Store se unlock karein"
                }
                AccessStatus.Loading -> "Sync ho raha hai..."
            }

            val checks = listOf(
                DiagnosticCheckItem(
                    id = "accessibility",
                    title = "Accessibility Service",
                    statusText = if (accessibilityOn) "ON hai — Ride cards read ho rahe hain" else "OFF hai — Auto-Accept nahi chalega",
                    isHealthy = accessibilityOn,
                    actionLabel = if (accessibilityOn) null else "Fix / Open Settings"
                ),
                DiagnosticCheckItem(
                    id = "overlay",
                    title = "Overlay Permission (Bubble)",
                    statusText = if (overlayOn) "Allow hai" else "Band hai — Floating controls nahi dikhenge",
                    isHealthy = overlayOn,
                    actionLabel = if (overlayOn) null else "Fix / Open Settings"
                ),
                DiagnosticCheckItem(
                    id = "battery",
                    title = "Battery Optimization",
                    statusText = if (batteryUnrestricted) "Unrestricted hai (Safe)" else "Restricted hai — Background kill ho sakta hai",
                    isHealthy = batteryUnrestricted,
                    actionLabel = if (batteryUnrestricted) null else "Fix / Open Settings"
                ),
                DiagnosticCheckItem(
                    id = "master_switch",
                    title = "Master Auto-Accept Switch",
                    statusText = if (masterSwitchOn) "ON hai" else "OFF hai — Home par switch band hai",
                    isHealthy = masterSwitchOn,
                    actionLabel = if (masterSwitchOn) null else "Turn ON Now"
                ),
                DiagnosticCheckItem(
                    id = "pass_mode",
                    title = "Active Pass / Free Mode",
                    statusText = passStatusText,
                    isHealthy = passHealthy,
                    actionLabel = if (passHealthy) null else "Open Pass & Store"
                )
            )

            _uiState.update { it.copy(diagnosticChecks = checks) }
        } catch (e: Exception) {
            Log.e(TAG, "runAutoAcceptDiagnostics error: ${e.message}", e)
        }
    }

    fun enableMasterAutomation(context: Context) {
        try {
            AppSettings.setAutoAcceptEnabled(context, true)
            runAutoAcceptDiagnostics(context)
        } catch (e: Exception) {
            Log.e(TAG, "enableMasterAutomation error: ${e.message}", e)
        }
    }

    fun refreshPaymentUtrDiagnostic(context: Context) {
        if (_uiState.value.isRefreshingUtr) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingUtr = true) }
            try {
                val repoState = PaymentVerificationRepository.defaultInstance.verificationState.value
                val persisted = PaymentVerificationRepository.defaultInstance.loadPersistedPendingUtr(context)
                val uid = resolveAuthenticatedUid()

                var foundUtr: String? = when (repoState) {
                    is PaymentVerificationState.Pending -> repoState.utr
                    is PaymentVerificationState.PendingBackgroundReview -> repoState.utr
                    is PaymentVerificationState.Success -> repoState.utr
                    is PaymentVerificationState.Error -> repoState.utr
                    else -> persisted?.utr
                }
                var foundStatus = when (repoState) {
                    is PaymentVerificationState.Pending -> "PENDING"
                    is PaymentVerificationState.PendingBackgroundReview -> "PENDING_REVIEW"
                    is PaymentVerificationState.Success -> "APPROVED"
                    is PaymentVerificationState.Error -> "ERROR"
                    else -> if (persisted != null) "PENDING" else "NONE"
                }
                var foundTierTitle: String? = when (repoState) {
                    is PaymentVerificationState.Pending -> repoState.selectedTier.title
                    is PaymentVerificationState.PendingBackgroundReview -> repoState.selectedTier.title
                    is PaymentVerificationState.Success -> repoState.resolvedPassTier.title
                    else -> persisted?.tier?.title
                }
                var foundAmount: Long? = (repoState as? PaymentVerificationState.Success)?.amount

                if (!uid.isNullOrBlank() && FirebaseApp.getApps(context).isNotEmpty()) {
                    try {
                        LicenseManager.refreshUserPassStatusFromServer(context)
                        val docs = withContext(Dispatchers.IO) {
                            FirebaseFirestore.getInstance()
                                .collection(PaymentVerificationRepository.COLL_PENDING_VERIFICATIONS)
                                .whereEqualTo("uid", uid)
                                .get()
                                .await()
                                .documents
                        }
                        val latestDoc = docs.maxByOrNull { doc ->
                            extractTimestampMs(doc, "updatedAt")
                                ?: extractTimestampMs(doc, "submittedAt")
                                ?: extractTimestampMs(doc, "createdAt")
                                ?: 0L
                        }
                        if (latestDoc != null) {
                            val docUtr = latestDoc.getString("utr")?.takeIf { it.isNotBlank() } ?: latestDoc.id
                            val docStatus = latestDoc.getString("status")?.trim()?.uppercase() ?: "PENDING"
                            val docAmount = (latestDoc.get("amount") as? Number)?.toLong()
                            val docTier = latestDoc.getString("resolvedPassTier")
                                ?: latestDoc.getString("passTier")
                            foundUtr = docUtr
                            foundStatus = docStatus
                            if (docAmount != null && docAmount > 0L) foundAmount = docAmount
                            if (!docTier.isNullOrBlank()) {
                                foundTierTitle = com.example.PassTier.fromId(docTier)?.title ?: docTier
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Unable to query latest pending_verifications: ${e.message}")
                    }
                }

                val explanation = buildUtrExplanation(
                    utr = foundUtr,
                    status = foundStatus,
                    tierTitle = foundTierTitle,
                    amount = foundAmount
                )
                _uiState.update {
                    it.copy(
                        utrSummary = UtrDiagnosticSummary(
                            lastUtr = foundUtr,
                            status = foundStatus,
                            tierTitle = foundTierTitle,
                            amount = foundAmount,
                            explanation = explanation,
                            lastCheckedAtMs = System.currentTimeMillis()
                        ),
                        isRefreshingUtr = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "refreshPaymentUtrDiagnostic error: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        utrSummary = UtrDiagnosticSummary(
                            explanation = "Payment status check karne me error aaya: ${e.message ?: "Network error"}"
                        ),
                        isRefreshingUtr = false
                    )
                }
            }
        }
    }

    private fun buildUtrExplanation(
        utr: String?,
        status: String,
        tierTitle: String?,
        amount: Long?
    ): String {
        val planSuffix = if (!tierTitle.isNullOrBlank()) " ($tierTitle)" else ""
        val amtSuffix = if (amount != null && amount > 0L) " ₹$amount" else ""
        return when {
            utr.isNullOrBlank() ->
                "Abhi aapke account me koi pending UTR record nahi mila. Agar aapne UPI payment kiya hai to 12-digit UTR number 'UPI Payment Check' screen par submit karein (verification me 1–2 minute lagte hain)."
            status == "APPROVED" || status == "VERIFIED" ->
                "UTR $utr$amtSuffix$planSuffix verify ho chuka hai! Agar pass abhi tak show nahi hua to App band karke kholein ya Points/Pass sync refresh dabayein."
            status == "REJECTED" ->
                "UTR $utr reject hua hai (galat UTR ya amount match na hone ke karan). Sahi receipt screenshot ke sath niche Admin ko ticket bhejein."
            else ->
                "UTR $utr$planSuffix abhi pending review me hai. Aam taur par 2 minute ke andar bank SMS match hote hi pass apne aap chalu ho jata hai — dubara pay na karein."
        }
    }

    fun refreshPointsPassSnapshot() {
        val access = LicenseManager.accessStatus.value
        val points = LicenseManager.pointsBalance.value
        val settings = AppSettings.settingsState.value
        val removeAdsExpiry = LicenseManager.removeAdsExpiryMs.value
        val isRemoveAds = LicenseManager.isRemoveAdsActive()

        val activePassType = when (access) {
            is AccessStatus.PassActive -> access.passTier.id
            is AccessStatus.TrialActive -> "FREE_TRIAL"
            else -> settings.activePassType ?: "NONE"
        }
        val passLabel = when (access) {
            is AccessStatus.PassActive -> "${access.passTier.title} (${access.formattedRemaining})"
            is AccessStatus.TrialActive -> "2-Din Free Trial (${access.formattedRemaining})"
            is AccessStatus.Expired -> "Free Mode (No Paid Pass)"
            AccessStatus.Loading -> "Syncing..."
        }
        val expiryMs = when (access) {
            is AccessStatus.PassActive -> access.expiryTimestamp
            is AccessStatus.TrialActive -> access.expiryTimestamp
            else -> settings.passExpiryTimestamp
        }

        _uiState.update {
            it.copy(
                pointsPassSummary = PointsPassSummary(
                    pointsBalance = points,
                    activePassType = activePassType,
                    passStatusLabel = passLabel,
                    passExpiryTimestamp = expiryMs,
                    isRemoveAdsActive = isRemoveAds,
                    removeAdsExpiryMs = removeAdsExpiry,
                    isSynced = it.pointsPassSummary.isSynced
                )
            )
        }
    }

    fun syncPointsAndPass(context: Context) {
        if (_uiState.value.isSyncingPointsPass) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingPointsPass = true) }
            try {
                LicenseManager.refreshUserPassStatusFromServer(context)
                PassManager.verifyServerPassStatus(context)
                refreshPointsPassSnapshot()
                _uiState.update {
                    it.copy(
                        pointsPassSummary = it.pointsPassSummary.copy(isSynced = true),
                        isSyncingPointsPass = false
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "syncPointsAndPass warning: ${e.message}")
                refreshPointsPassSnapshot()
                _uiState.update { it.copy(isSyncingPointsPass = false) }
            }
        }
    }

    fun checkAppUpdates(context: Context) {
        if (_uiState.value.isCheckingUpdates) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCheckingUpdates = true,
                    updateStatusMessage = "GitHub se latest APK version check ho raha hai..."
                )
            }
            try {
                if (!GlobalAdminManager.isInAppUpdateActive.value) {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdates = false,
                            updateStatusMessage = "In-app update check abhi server se paused hai. Current version: ${BuildConfig.VERSION_NAME}."
                        )
                    }
                    return@launch
                }
                val result = GitHubUpdateManager.checkForUpdates(
                    context = context,
                    ignoreSkipped = true,
                    notifySystem = false
                )
                val msg = when (result) {
                    is UpdateResult.UpdateAvailable ->
                        "Naya update ${result.latestVersion} available hai! Popup se download karein."
                    is UpdateResult.NoUpdate ->
                        "Aapka app latest version (${result.currentVersion}) par hai."
                    is UpdateResult.Error ->
                        "Update check fail hua: ${result.message}"
                    else ->
                        "Current version: ${BuildConfig.VERSION_NAME}"
                }
                _uiState.update {
                    it.copy(
                        isCheckingUpdates = false,
                        updateStatusMessage = msg
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isCheckingUpdates = false,
                        updateStatusMessage = "Update check nahi ho saka: ${e.message ?: "Network error"}"
                    )
                }
            }
        }
    }

    fun onScreenshotSelected(context: Context, uri: Uri?) {
        if (uri == null) return
        if (_uiState.value.isCompressingScreenshot) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCompressingScreenshot = true,
                    screenshotError = null
                )
            }
            when (val outcome = ScreenshotCompressor.compressFromUri(context, uri)) {
                is CompressedScreenshotOutcome.Success -> {
                    val approxKb = (outcome.base64.length * 3 / 4) / 1024
                    _uiState.update {
                        it.copy(
                            isCompressingScreenshot = false,
                            screenshotBase64 = outcome.base64,
                            screenshotPreviewBitmap = outcome.previewBitmap,
                            screenshotInfoLabel = "${outcome.widthPx}×${outcome.heightPx} • ~${approxKb}KB JPEG",
                            screenshotError = null
                        )
                    }
                }
                is CompressedScreenshotOutcome.Failure -> {
                    _uiState.update {
                        it.copy(
                            isCompressingScreenshot = false,
                            screenshotError = outcome.errorMessage
                        )
                    }
                }
            }
        }
    }

    fun clearScreenshot() {
        _uiState.update {
            it.copy(
                screenshotBase64 = null,
                screenshotPreviewBitmap = null,
                screenshotInfoLabel = null,
                screenshotError = null
            )
        }
    }

    fun clearScreenshotError() {
        _uiState.update { it.copy(screenshotError = null) }
    }

    fun submitSupportTicket(context: Context) {
        val currentState = _uiState.value
        if (currentState.isSubmittingTicket) return

        val trimmedMessage = currentState.ticketMessage.trim()
        if (trimmedMessage.length < 6) {
            _uiState.update {
                it.copy(ticketSubmitError = "Kripya kam se kam 6 letters me apni samasya likhein.")
            }
            return
        }

        if (FirebaseApp.getApps(context).isEmpty()) {
            _uiState.update {
                it.copy(ticketSubmitError = "Server abhi connect nahi hai. Kripya baad me try karein.")
            }
            return
        }

        val authUser = try {
            FirebaseAuth.getInstance().currentUser
        } catch (_: Exception) {
            null
        }
        val uid = authUser?.uid
        if (uid.isNullOrBlank()) {
            _uiState.update {
                it.copy(ticketSubmitError = "Ticket bhejne ke liye pehle Google Account se Sign In karein.")
            }
            return
        }

        if (!DeviceUtils.isNetworkAvailable(context)) {
            _uiState.update {
                it.copy(ticketSubmitError = "Internet band hai. Mobile data ya Wi-Fi ON karke dobara bhejein.")
            }
            return
        }

        val screenshot = currentState.screenshotBase64
        if (screenshot != null && screenshot.length > SupportConstants.MAX_SCREENSHOT_BASE64_LENGTH) {
            _uiState.update {
                it.copy(ticketSubmitError = "Screenshot size limit se bada hai. Chhota screenshot chunein.")
            }
            return
        }

        if (!currentState.canSubmitMoreTickets) {
            _uiState.update {
                it.copy(ticketSubmitError = "Aapke pehle se 2 active tickets open hain. Purane ticket resolve hone ka intezar karein.")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isSubmittingTicket = true,
                    ticketSubmitError = null,
                    ticketSubmitFeedback = null
                )
            }
            try {
                val db = FirebaseFirestore.getInstance()

                // Server-verified active ticket cap check (max 2 OPEN / NEEDS_ADMIN tickets)
                val existingSnapshot = withContext(Dispatchers.IO) {
                    db.collection(SupportConstants.COLL_SUPPORT_TICKETS)
                        .whereEqualTo("uid", uid)
                        .get()
                        .await()
                }
                val serverActiveCount = existingSnapshot.documents.count { doc ->
                    val status = doc.getString("status")?.trim()?.uppercase().orEmpty()
                    SupportConstants.ACTIVE_TICKET_STATUSES.contains(status)
                }
                if (serverActiveCount >= SupportConstants.MAX_ACTIVE_TICKETS) {
                    _uiState.update {
                        it.copy(
                            isSubmittingTicket = false,
                            ticketSubmitError = "Max 2 active tickets hi ek sath open rakh sakte hain. Purana ticket resolve hone par naya bhejein."
                        )
                    }
                    return@launch
                }

                val authProfile = GoogleAuthManager.userAuthState.value
                val userName = authProfile.userName?.takeIf { it.isNotBlank() }
                    ?: authUser.displayName?.takeIf { it.isNotBlank() }
                    ?: authProfile.userEmail?.substringBefore("@")?.takeIf { it.isNotBlank() }
                    ?: "Order Master Captain"

                val activePassType = when (val access = LicenseManager.accessStatus.value) {
                    is AccessStatus.PassActive -> access.passTier.id
                    is AccessStatus.TrialActive -> "FREE_TRIAL"
                    else -> AppSettings.settingsState.value.activePassType ?: "NONE"
                }

                val lastUtr = currentState.utrSummary.lastUtr
                    ?: PaymentVerificationRepository.defaultInstance.loadPersistedPendingUtr(context)?.utr

                val diagnostics = SupportPolicy.buildDiagnosticsMap(
                    appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    androidSdk = Build.VERSION.SDK_INT,
                    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
                    accessibilityEnabled = PermissionUtils.isAccessibilityServiceEnabled(context),
                    overlayEnabled = PermissionUtils.canDrawOverlays(context),
                    batteryUnrestricted = PermissionUtils.isIgnoringBatteryOptimizations(context),
                    activePassType = activePassType,
                    lastUtr = lastUtr
                )

                val payload = hashMapOf<String, Any?>(
                    "uid" to uid,
                    "userName" to userName,
                    "category" to currentState.ticketCategory.id,
                    "message" to trimmedMessage,
                    "screenshotBase64" to screenshot,
                    "diagnostics" to diagnostics,
                    "status" to "OPEN",
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp(),
                    "replies" to emptyList<Map<String, Any>>()
                )

                withContext(Dispatchers.IO) {
                    db.collection(SupportConstants.COLL_SUPPORT_TICKETS)
                        .add(payload)
                        .await()
                }

                _uiState.update {
                    it.copy(
                        isSubmittingTicket = false,
                        showEscalationForm = false,
                        ticketMessage = "",
                        screenshotBase64 = null,
                        screenshotPreviewBitmap = null,
                        screenshotInfoLabel = null,
                        screenshotError = null,
                        ticketSubmitError = null,
                        ticketSubmitFeedback = "Aapka support ticket Admin ko bhej diya gaya hai! Jawab neeche 'Mere Support Tickets' me dikhega."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Failed to submit support ticket: ${e.message}", e)
                _uiState.update {
                    it.copy(
                        isSubmittingTicket = false,
                        ticketSubmitError = "Ticket submit nahi ho saka: ${e.message ?: "Network error"}"
                    )
                }
            }
        }
    }

    private fun parseTicketDocument(doc: DocumentSnapshot): SupportTicketItem? {
        return try {
            val uid = doc.getString("uid").orEmpty()
            val userName = doc.getString("userName").orEmpty()
            val category = SupportCategory.fromId(doc.getString("category"))
            val message = doc.getString("message").orEmpty()
            val screenshotBase64 = doc.getString("screenshotBase64")
            val status = doc.getString("status")?.trim()?.uppercase()?.ifBlank { "OPEN" } ?: "OPEN"
            val adminReply = doc.getString("adminReply")?.takeIf { it.isNotBlank() }
            val resolvedBy = doc.getString("resolvedBy")?.takeIf { it.isNotBlank() }
            val createdAtMs = extractTimestampMs(doc, "createdAt") ?: 0L
            val updatedAtMs = extractTimestampMs(doc, "updatedAt") ?: createdAtMs
            val replies = parseReplies(doc.get("replies"))

            SupportTicketItem(
                ticketId = doc.id,
                uid = uid,
                userName = userName,
                category = category,
                message = message,
                screenshotBase64 = screenshotBase64,
                status = status,
                adminReply = adminReply,
                resolvedBy = resolvedBy,
                replies = replies,
                createdAtMs = createdAtMs,
                updatedAtMs = updatedAtMs
            )
        } catch (e: Exception) {
            Log.w(TAG, "Skipping malformed support ticket ${doc.id}: ${e.message}")
            null
        }
    }

    private fun parseReplies(raw: Any?): List<SupportReplyItem> {
        val list = raw as? List<*> ?: return emptyList()
        return list.mapNotNull { entry ->
            when (entry) {
                is Map<*, *> -> {
                    val msg = (entry["message"] as? String)?.trim().orEmpty()
                    if (msg.isEmpty()) return@mapNotNull null
                    val sender = (entry["sender"] as? String)?.trim()?.ifBlank { "ADMIN" } ?: "ADMIN"
                    val ts = when (val t = entry["timestamp"] ?: entry["createdAt"] ?: entry["timestampMs"]) {
                        is Timestamp -> t.toDate().time
                        is Date -> t.time
                        is Number -> t.toLong()
                        else -> 0L
                    }
                    SupportReplyItem(sender = sender, message = msg, timestampMs = ts)
                }
                is String -> {
                    val msg = entry.trim()
                    if (msg.isEmpty()) null else SupportReplyItem(sender = "ADMIN", message = msg)
                }
                else -> null
            }
        }
    }

    private fun extractTimestampMs(doc: DocumentSnapshot, field: String): Long? {
        return try {
            val raw = doc.get(field, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
            when (raw) {
                is Timestamp -> raw.toDate().time
                is Date -> raw.time
                is Number -> raw.toLong()
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }
}
