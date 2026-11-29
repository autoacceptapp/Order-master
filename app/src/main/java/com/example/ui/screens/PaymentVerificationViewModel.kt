package com.example.ui.screens

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.PassTier
import com.example.data.PaymentVerificationRepository
import com.example.data.PaymentVerificationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * ViewModel governing the Payment Verification Screen and Flow.
 */
class PaymentVerificationViewModel(
    private val repository: PaymentVerificationRepository = PaymentVerificationRepository()
) : ViewModel() {

    enum class UtrInputNotice {
        EXTRACTED_FROM_SMS,
        NO_UTR_FOUND_IN_SMS
    }

    data class UtrInputExtraction(
        val digits: String,
        val extractedFromSms: Boolean,
        val noUtrFoundInPastedText: Boolean
    )

    companion object {
        // Priority 1: Explicitly labeled 12-digit UTR / UPI Ref / RRN / Txn ID (handles "UTR426719823451", "UPI Ref: 426719823451", "Ref No. 426719823451")
        private val LABELED_UTR_REGEX = Regex(
            """(?i)(?:utr|upi\s*ref(?:\s*no\.?)?|ref(?:\s*no\.?|erence)?|rrn|txn\s*(?:id|ref|no\.?)?|transaction\s*(?:id|ref)?)\s*[:#\-/.\s]*(\d{12})(?!\d)"""
        )

        // Priority 2: Any standalone 12-digit numeric token not adjacent to other digits
        private val STANDALONE_12_DIGIT_REGEX = Regex("""(?<!\d)(\d{12})(?!\d)""")

        // Priority 3: Grouped 12-digit UTR formatted as 4-4-4 with spaces or hyphens inside text
        private val GROUPED_12_DIGIT_REGEX = Regex("""(?<!\d)(\d{4}[\s\-]\d{4}[\s\-]\d{4})(?!\d)""")

        // Indian +91 mobile numbers formatted as 12 digits (91 + 10-digit mobile starting 6-9)
        private val INDIAN_91_MOBILE_REGEX = Regex("""^91[6-9]\d{9}$""")

        /**
         * Intelligently parses either normal numeric typing or an accidentally pasted full bank/UPI SMS.
         * Never concatenates unrelated amount/date/account digits from a bank SMS into a fake 12-digit UTR.
         */
        fun extractUtrFromInput(rawInput: String): UtrInputExtraction {
            if (rawInput.isEmpty()) {
                return UtrInputExtraction("", extractedFromSms = false, noUtrFoundInPastedText = false)
            }

            val hasLetters = rawInput.any { it.isLetter() }
            val digitsOnly = rawInput.filter { it.isDigit() }

            // Fast path: manual typing or clean numeric paste (digits + optional spaces/hyphens only, <= 12 digits)
            val isPureNumericOrFormatted = rawInput.all { it.isDigit() || it.isWhitespace() || it == '-' }
            if (!hasLetters && isPureNumericOrFormatted && digitsOnly.length <= 12) {
                return UtrInputExtraction(
                    digits = digitsOnly,
                    extractedFromSms = false,
                    noUtrFoundInPastedText = false
                )
            }

            // Priority 1: Explicitly labeled UTR / UPI Ref / RRN inside pasted SMS/receipt
            val labeledMatch = LABELED_UTR_REGEX.find(rawInput)?.groupValues?.getOrNull(1)
            if (!labeledMatch.isNullOrEmpty()) {
                return UtrInputExtraction(
                    digits = labeledMatch,
                    extractedFromSms = true,
                    noUtrFoundInPastedText = false
                )
            }

            // Priority 2: Standalone 12-digit candidates (prefer non-+91 mobile numbers when multiple exist)
            val standaloneCandidates = STANDALONE_12_DIGIT_REGEX.findAll(rawInput)
                .map { it.groupValues[1] }
                .toList()
            if (standaloneCandidates.isNotEmpty()) {
                val bestCandidate = standaloneCandidates.lastOrNull { !INDIAN_91_MOBILE_REGEX.matches(it) }
                    ?: standaloneCandidates.first()
                return UtrInputExtraction(
                    digits = bestCandidate,
                    extractedFromSms = hasLetters || rawInput.length > 14,
                    noUtrFoundInPastedText = false
                )
            }

            // Priority 3: Grouped 4-4-4 12-digit UTR inside pasted text
            val groupedMatch = GROUPED_12_DIGIT_REGEX.find(rawInput)?.groupValues?.getOrNull(1)
            if (!groupedMatch.isNullOrEmpty()) {
                return UtrInputExtraction(
                    digits = groupedMatch.filter { it.isDigit() },
                    extractedFromSms = hasLetters || rawInput.length > 14,
                    noUtrFoundInPastedText = false
                )
            }

            // Priority 4: Pasted text with words/letters but NO 12-digit UTR found — do NOT stitch garbage digits!
            if (hasLetters) {
                return UtrInputExtraction(
                    digits = "",
                    extractedFromSms = false,
                    noUtrFoundInPastedText = true
                )
            }

            // Purely numeric input > 12 digits (e.g., user typed a 13th digit at end of 12-digit UTR)
            return UtrInputExtraction(
                digits = digitsOnly.take(12),
                extractedFromSms = false,
                noUtrFoundInPastedText = false
            )
        }
    }

    val uiState: StateFlow<PaymentVerificationState> = repository.verificationState

    private val _utrInput = MutableStateFlow("")
    val utrInput: StateFlow<String> = _utrInput.asStateFlow()

    private val _utrInputNotice = MutableStateFlow<UtrInputNotice?>(null)
    val utrInputNotice: StateFlow<UtrInputNotice?> = _utrInputNotice.asStateFlow()

    private val _selectedTier = MutableStateFlow(PassTier.DAILY)
    val selectedTier: StateFlow<PassTier> = _selectedTier.asStateFlow()

    // Derived StateFlow checking strict 12-digit requirement
    val isUtrValid: StateFlow<Boolean> = _utrInput.map { input ->
        input.length == 12 && input.all { it.isDigit() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /**
     * Handles UTR text changes cleanly for both manual typing and accidental full-SMS pasting
     * directly into the OutlinedTextField (via native long-press Paste or Gboard clipboard chip).
     */
    fun onUtrChanged(rawInput: String) {
        val extraction = extractUtrFromInput(rawInput)
        if (extraction.noUtrFoundInPastedText) {
            // Preserve existing digits rather than filling random amount/date numbers from the SMS
            _utrInputNotice.value = UtrInputNotice.NO_UTR_FOUND_IN_SMS
            return
        }

        _utrInput.value = extraction.digits
        _utrInputNotice.value = if (extraction.extractedFromSms) {
            UtrInputNotice.EXTRACTED_FROM_SMS
        } else {
            null
        }

        // If the user was in an error state and started editing, reset error to Idle
        if (uiState.value is PaymentVerificationState.Error) {
            repository.resetState()
        }
    }

    /**
     * Intelligent clipboard paste using the same canonical SMS UTR extractor.
     * Returns the extraction result so the UI can show clear Toast/helper feedback.
     */
    fun onPasteFromClipboard(clipboardText: String): UtrInputExtraction {
        val extraction = extractUtrFromInput(clipboardText)
        if (extraction.noUtrFoundInPastedText) {
            _utrInputNotice.value = UtrInputNotice.NO_UTR_FOUND_IN_SMS
            return extraction
        }
        if (extraction.digits.isNotEmpty()) {
            _utrInput.value = extraction.digits
            _utrInputNotice.value = if (extraction.extractedFromSms) {
                UtrInputNotice.EXTRACTED_FROM_SMS
            } else {
                null
            }
            if (uiState.value is PaymentVerificationState.Error) {
                repository.resetState()
            }
        }
        return extraction
    }

    fun onSelectTier(tier: PassTier) {
        _selectedTier.value = tier
    }

    /**
     * Submits the 12-digit UTR for automatic verification against Firestore.
     * Guards against duplicate rapid button taps and accidental re-submissions while Pending / PendingBackgroundReview.
     */
    fun submitVerification(context: Context) {
        val currentState = uiState.value
        if (currentState is PaymentVerificationState.Loading ||
            currentState is PaymentVerificationState.Pending ||
            currentState is PaymentVerificationState.PendingBackgroundReview
        ) {
            return
        }
        val currentUtr = _utrInput.value.trim()
        if (currentUtr.length != 12) {
            return
        }
        _utrInputNotice.value = null
        repository.verifyPayment(
            context = context.applicationContext,
            rawUtr = currentUtr,
            selectedTier = _selectedTier.value
        )
    }

    /**
     * Forces an immediate server status check for an active Pending or PendingBackgroundReview UTR.
     */
    fun recheckPendingStatus(context: Context) {
        when (val state = uiState.value) {
            is PaymentVerificationState.Pending -> repository.recheckPendingStatus(
                context = context.applicationContext,
                rawUtr = state.utr,
                selectedTier = _selectedTier.value
            )
            is PaymentVerificationState.PendingBackgroundReview -> repository.recheckPendingStatus(
                context = context.applicationContext,
                rawUtr = state.utr,
                selectedTier = state.selectedTier
            )
            else -> Unit
        }
    }

    /**
     * Restores persisted background UTR review (if any) and rechecks status on screen open / ON_RESUME.
     */
    fun onScreenResumed(context: Context) {
        repository.restoreOrRecheckPendingOnResume(context.applicationContext)
        when (val state = uiState.value) {
            is PaymentVerificationState.Pending -> {
                if (_utrInput.value.isBlank()) _utrInput.value = state.utr
                _selectedTier.value = state.selectedTier
            }
            is PaymentVerificationState.PendingBackgroundReview -> {
                if (_utrInput.value.isBlank()) _utrInput.value = state.utr
                _selectedTier.value = state.selectedTier
            }
            else -> Unit
        }
    }

    /**
     * Transitions an active Pending banner smoothly to PendingBackgroundReview once 120s completes.
     */
    fun onPendingTimeoutReached(context: Context) {
        val pending = uiState.value as? PaymentVerificationState.Pending ?: return
        repository.transitionPendingToBackgroundReview(
            context = context.applicationContext,
            utr = pending.utr,
            tier = pending.selectedTier,
            submittedAtMs = pending.submittedAtMs
        )
    }

    /**
     * Detaches the Firestore real-time listener on UI leave without discarding persisted background UTR review.
     */
    fun detachRealtimeListenerOnly() {
        repository.cancelPendingListener()
    }

    /**
     * Explicitly cancels tracking & clears persisted UTR (triggered by "UTR Badlein").
     */
    @JvmOverloads
    fun cancelPending(context: Context? = null) {
        context?.let { repository.clearPersistedPendingUtr(it.applicationContext) }
        repository.resetState(clearPersisted = true)
    }

    fun resetState() {
        repository.resetState(clearPersisted = true)
    }

    override fun onCleared() {
        super.onCleared()
        repository.cancelPendingListener()
    }
}
