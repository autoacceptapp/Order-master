package com.example

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.Immutable
import com.example.data.OrderEntity
import com.example.data.OrderRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

@Immutable
data class SupportedLanguage(
    val code: String,
    val nativeName: String,
    val englishName: String,
    val sampleGreeting: String
)

val SUPPORTED_LANGUAGES = listOf(
    SupportedLanguage("en", "English", "English", "Hello"),
    SupportedLanguage("hi", "\u0939\u093F\u0928\u094D\u0926\u0940", "Hindi", "\u0928\u092E\u0938\u094D\u0924\u0947"),
    SupportedLanguage("gu", "\u0A97\u0AC1\u0A9C\u0AB0\u0ABE\u0AA4\u0AC0", "Gujarati", "\u0AA8\u0AAE\u0AB8\u0ACD\u0AA4\u0AC7"),
    SupportedLanguage("mr", "\u092E\u0930\u093E\u0920\u0940", "Marathi", "\u0928\u092E\u0938\u094D\u0915\u093E\u0930"),
    SupportedLanguage("bn", "\u09AC\u09BE\u0982\u09B2\u09BE", "Bengali", "\u09A8\u09AE\u09B8\u09CD\u0995\u09BE\u09B0"),
    SupportedLanguage("ta", "\u0BA4\u0BAE\u0BBF\u0BB4\u0BCD", "Tamil", "\u0BB5\u0BA3\u0B95\u0BCD\u0B95\u0BAE\u0BCD"),
    SupportedLanguage("te", "\u0C24\u0C46\u0C32\u0C41\u0C17\u0C41", "Telugu", "\u0C28\u0C2E\u0C38\u0C4D\u0C15\u0C3E\u0C30\u0C02"),
    SupportedLanguage("kn", "\u0C95\u0CA8\u0CCD\u0CA8\u0CA1", "Kannada", "\u0CA8\u0CAE\u0CB8\u0CCD\u0C95\u0CBE\u0CB0"),
    SupportedLanguage("ml", "\u0D2E\u0D32\u0D2F\u0D3E\u0D33\u0D02", "Malayalam", "\u0D28\u0D2E\u0D38\u0D4D\u0D15\u0D3E\u0D30\u0D02"),
    SupportedLanguage("pa", "\u0A2A\u0A70\u0A1C\u0A3E\u0A2C\u0A40", "Punjabi", "\u0A38\u0A24 \u0A38\u0A4D\u0A30\u0A40 \u0A05\u0A15\u0A3E\u0A32")
)

enum class LogSeverity {
    INFO,
    MATCH_ACCEPTED,
    REJECTED,
    CLICK_EXECUTED,
    WARNING
}

@Immutable
data class ActivityLogEntry(
    val id: Long = System.nanoTime(),
    val timestamp: Long = System.currentTimeMillis(),
    val timeFormatted: String,
    val title: String,
    val message: String,
    val severity: LogSeverity,
    val evaluation: RideEvaluation? = null
)

enum class OrderPriorityMode(val title: String, val subtitle: String) {
    SMART_PROFIT("Smart Profit", "Fare + ₹/km + Nearest Pickup"),
    HIGHEST_FARE("Highest Fare", "Sabse Zyada Kiraya Pehle"),
    LOWEST_PICKUP("Nearest Pickup", "Sabse Paas Customer Pehle");

    companion object {
        fun fromName(raw: String?): OrderPriorityMode {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SMART_PROFIT
        }
    }
}

@Immutable
data class SettingsState(
    val isAutoAcceptEnabled: Boolean = false,
    val isMinFareEnabled: Boolean = false,
    val minFare: Float = AppSettings.RESTRICTED_MIN_FARE,
    val isMaxFareEnabled: Boolean = false,
    val maxFare: Float = AppSettings.DEFAULT_MAX_FARE,
    val isMaxPickupDistanceEnabled: Boolean = false,
    val maxPickupDistance: Float = AppSettings.RESTRICTED_MAX_PICKUP_DISTANCE,
    val isMaxDropDistanceEnabled: Boolean = false,
    val maxDropDistance: Float = AppSettings.DEFAULT_MAX_DROP_DISTANCE,
    val clickDelayMs: Long = AppSettings.DEFAULT_CLICK_DELAY_MS,
    val isMinPerKmRateEnabled: Boolean = false,
    val minPerKmRate: Float = AppSettings.DEFAULT_MIN_PER_KM_RATE,
    val isDestinationBlacklistEnabled: Boolean = false,
    val blockedLocations: List<String> = emptyList(),
    val isVoiceAnnouncerEnabled: Boolean = false,
    val voiceLanguage: String = AppSettings.DEFAULT_VOICE_LANGUAGE,
    val speechRate: Float = AppSettings.DEFAULT_SPEECH_RATE,
    val speechPitch: Float = AppSettings.DEFAULT_SPEECH_PITCH,
    val isFloatingOverlayEnabled: Boolean = false,
    val isAutoClickEnabled: Boolean = false,
    val isAutoRejectEnabled: Boolean = AppSettings.DEFAULT_AUTO_REJECT_ENABLED,
    val orderPriorityMode: OrderPriorityMode = AppSettings.DEFAULT_ORDER_PRIORITY_MODE,
    val isAdaptiveClickEnabled: Boolean = AppSettings.DEFAULT_ADAPTIVE_CLICK_ENABLED,
    val lastAcceptedFare: Double? = null,
    val activePassType: String? = null,
    val passExpiryTimestamp: Long = 0L,
    val unlockedFeatures: Map<String, Long> = emptyMap(),
    val lockedFeatures: Set<String> = emptySet()
)

@Immutable
data class UserAuthState(
    val isLoggedIn: Boolean = false,
    val userEmail: String? = null,
    val userName: String? = null,
    val photoUrl: String? = null,
    val uid: String? = null
)

/**
 * Zero-Trust Thin-Client Settings Store.
 *
 * Security & Persistence Model:
 * - All business logic filters, thresholds, automation flags, pass metadata, and premium feature
 *   toggles are read strictly in-memory (RAM StateFlows) from a real-time Firestore snapshot
 *   listener on `users/{uid}` and are NEVER written to SharedPreferences or written back to Firestore.
 * - Purely local UI/UX preferences (language selection, onboarding/tutorial completion, TTS pitch/rate,
 *   login banner dismissal) remain in SharedPreferences.
 * - Synchronous getters read directly from RAM (`StateFlow.value`) with <1ms overhead so order
 *   evaluation runs strictly offline/in-RAM well below the <300ms latency budget.
 */
object AppSettings {
    private const val TAG = "AppSettings"
    private const val COLL_USERS = "users"
    const val PREFS_NAME = "captain_auto_accept_prefs"
    const val USER_FILTER_PREFS_NAME = "order_master_user_filters"

    val SUPPORTED_LANGUAGES get() = com.example.SUPPORTED_LANGUAGES

    // Purely Local UI/UX SharedPreferences Keys (NEVER used for licensing or security)
    const val KEY_VOICE_LANGUAGE = "key_voice_language"
    const val KEY_APP_LANGUAGE = "key_app_language"
    const val KEY_LANGUAGE_SELECTED = "key_language_selected"
    const val KEY_ONBOARDING_COMPLETED = "key_onboarding_completed"
    const val KEY_HOME_TUTORIAL_COMPLETED = "key_home_tutorial_completed"
    const val KEY_SPEECH_RATE = "key_speech_rate"
    const val KEY_SPEECH_PITCH = "key_speech_pitch"

    // User-Controlled Filter Preferences & Toggle Keys (stored in USER_FILTER_PREFS_NAME, never grant entitlements)
    private const val FKEY_AUTO_ACCEPT = "user_auto_accept_enabled"
    private const val FKEY_MIN_FARE_ENABLED = "user_min_fare_enabled"
    private const val FKEY_MIN_FARE = "user_min_fare"
    private const val FKEY_MAX_FARE_ENABLED = "user_max_fare_enabled"
    private const val FKEY_MAX_FARE = "user_max_fare"
    private const val FKEY_MAX_PICKUP_ENABLED = "user_max_pickup_enabled"
    private const val FKEY_MAX_PICKUP = "user_max_pickup_distance"
    private const val FKEY_MAX_DROP_ENABLED = "user_max_drop_enabled"
    private const val FKEY_MAX_DROP = "user_max_drop_distance"
    private const val FKEY_MIN_RATE_ENABLED = "user_min_rate_enabled"
    private const val FKEY_MIN_RATE = "user_min_rate"
    private const val FKEY_BLACKLIST_ENABLED = "user_blacklist_enabled"
    private const val FKEY_BLOCKED_LOCATIONS = "user_blocked_locations"
    private const val FKEY_VOICE_ENABLED = "user_voice_enabled"
    private const val FKEY_OVERLAY_ENABLED = "user_overlay_enabled"
    private const val FKEY_AUTO_CLICK_ENABLED = "user_auto_click_enabled"
    private const val FKEY_CLICK_DELAY_MS = "user_click_delay_ms"
    private const val FKEY_AUTO_REJECT_ENABLED = "user_auto_reject_enabled"
    private const val FKEY_ORDER_PRIORITY_MODE = "user_order_priority_mode"
    private const val FKEY_ADAPTIVE_CLICK_ENABLED = "user_adaptive_click_enabled"
    private const val FKEY_USER_CUSTOMIZED_PREFIX = "customized_"

    private val ALLOWED_LOCAL_UI_KEYS = setOf(
        KEY_VOICE_LANGUAGE,
        KEY_APP_LANGUAGE,
        KEY_LANGUAGE_SELECTED,
        KEY_ONBOARDING_COMPLETED,
        KEY_HOME_TUTORIAL_COMPLETED,
        KEY_SPEECH_RATE,
        KEY_SPEECH_PITCH
    )

    // Broadcast actions for service logging
    const val ACTION_ACCESSIBILITY_LOG = "com.example.ACCESSIBILITY_LOG"
    const val EXTRA_LOG_MESSAGE = "extra_log_message"

    // Baseline Fare Range Constants (UI validation boundaries)
    const val MIN_FARE_RANGE_START = 20.0f
    const val MIN_FARE_RANGE_END = 500.0f
    const val DEFAULT_MIN_FARE = 50.0f

    const val MAX_FARE_RANGE_START = 100.0f
    const val MAX_FARE_RANGE_END = 2000.0f
    const val DEFAULT_MAX_FARE = 500.0f

    val FARE_RANGE_PRESETS: List<Triple<String, Float, Float>> = listOf(
        Triple("\u20B940 - \u20B9200", 40f, 200f),
        Triple("\u20B960 - \u20B9500", 60f, 500f),
        Triple("\u20B980 - \u20B91000", 80f, 1000f),
        Triple("\u20B9100 - \u20B91500", 100f, 1500f),
        Triple("\u20B950 - \u20B92000", 50f, MAX_FARE_RANGE_END)
    )

    // Strict Safe Restricted Defaults (RAM defaults until Firestore provisions user rules)
    const val RESTRICTED_AUTO_ACCEPT_ENABLED = false
    const val RESTRICTED_MIN_FARE = 0.0f
    const val RESTRICTED_MAX_PICKUP_DISTANCE = 0.0f

    // Other configuration defaults
    const val DEFAULT_MAX_PICKUP_DISTANCE = 3.0f
    const val DEFAULT_MAX_DROP_DISTANCE = 50.0f
    const val MIN_PICKUP_DISTANCE_KM = 0.0f
    const val MAX_PICKUP_DISTANCE_KM = 15.0f
    const val DEFAULT_AUTO_ACCEPT_ENABLED = false
    const val DEFAULT_MIN_FARE_ENABLED = false
    const val DEFAULT_MAX_FARE_ENABLED = false
    const val DEFAULT_MAX_PICKUP_DIST_ENABLED = false
    const val DEFAULT_MAX_DROP_DIST_ENABLED = false
    const val DEFAULT_CLICK_DELAY_MS = 300L
    const val DEFAULT_MIN_PER_KM_RATE_ENABLED = false
    const val DEFAULT_MIN_PER_KM_RATE = 10.0f
    const val DEFAULT_DESTINATION_BLACKLIST_ENABLED = false
    const val DEFAULT_VOICE_ANNOUNCER_ENABLED = false
    const val DEFAULT_VOICE_LANGUAGE = "en"
    const val DEFAULT_SPEECH_RATE = 1.0f
    const val DEFAULT_SPEECH_PITCH = 1.0f
    const val DEFAULT_FLOATING_OVERLAY_ENABLED = false
    const val DEFAULT_AUTO_CLICK_ENABLED = false
    const val DEFAULT_AUTO_REJECT_ENABLED = false
    val DEFAULT_ORDER_PRIORITY_MODE = OrderPriorityMode.SMART_PROFIT
    const val DEFAULT_ADAPTIVE_CLICK_ENABLED = true

    // Reactive StateFlows for granular Fare observation (RAM-only)
    private val _minFareFlow = MutableStateFlow(RESTRICTED_MIN_FARE)
    val minFare: StateFlow<Float> = _minFareFlow.asStateFlow()

    private val _isMinFareEnabledFlow = MutableStateFlow(DEFAULT_MIN_FARE_ENABLED)
    val isMinFareEnabled: StateFlow<Boolean> = _isMinFareEnabledFlow.asStateFlow()

    private val _maxFareFlow = MutableStateFlow(DEFAULT_MAX_FARE)
    val maxFare: StateFlow<Float> = _maxFareFlow.asStateFlow()

    private val _isMaxFareEnabledFlow = MutableStateFlow(DEFAULT_MAX_FARE_ENABLED)
    val isMaxFareEnabled: StateFlow<Boolean> = _isMaxFareEnabledFlow.asStateFlow()

    // Dedicated RAM StateFlows for Firestore-pushed fields
    private val _autoAcceptEnabledFlow = MutableStateFlow(RESTRICTED_AUTO_ACCEPT_ENABLED)
    val autoAcceptEnabledFlow: StateFlow<Boolean> = _autoAcceptEnabledFlow.asStateFlow()

    private val _maxPickupDistanceFlow = MutableStateFlow(RESTRICTED_MAX_PICKUP_DISTANCE)
    val maxPickupDistanceFlow: StateFlow<Float> = _maxPickupDistanceFlow.asStateFlow()

    private val _isFloatingOverlayEnabledFlow = MutableStateFlow(DEFAULT_FLOATING_OVERLAY_ENABLED)
    val isFloatingOverlayEnabledFlow: StateFlow<Boolean> = _isFloatingOverlayEnabledFlow.asStateFlow()

    private val _isVoiceAnnouncerEnabledFlow = MutableStateFlow(DEFAULT_VOICE_ANNOUNCER_ENABLED)
    val isVoiceAnnouncerEnabledFlow: StateFlow<Boolean> = _isVoiceAnnouncerEnabledFlow.asStateFlow()

    private val _activePassTypeFlow = MutableStateFlow<String?>(null)
    val activePassTypeFlow: StateFlow<String?> = _activePassTypeFlow.asStateFlow()

    private val _unlockedFeaturesFlow = MutableStateFlow<Map<String, Long>>(emptyMap())
    val unlockedFeaturesFlow: StateFlow<Map<String, Long>> = _unlockedFeaturesFlow.asStateFlow()

    private val _lockedFeaturesFlow = MutableStateFlow<Set<String>>(emptySet())
    val lockedFeaturesFlow: StateFlow<Set<String>> = _lockedFeaturesFlow.asStateFlow()

    private val _isFirestoreSyncedFlow = MutableStateFlow(false)
    val isFirestoreSyncedFlow: StateFlow<Boolean> = _isFirestoreSyncedFlow.asStateFlow()

    // In-memory properties for legacy fast-path access (Firestore snapshot controlled only)
    @Volatile
    var minCurrencyThreshold: Double = RESTRICTED_MIN_FARE.toDouble()
        private set
    @Volatile
    var maxCurrencyThreshold: Double = DEFAULT_MAX_FARE.toDouble()
        private set

    // Anti-Hack Memory Shield: XOR token masking with dynamic SystemClock.elapsedRealtime() clock salt
    private const val AUTO_ACCEPT_TOKEN_ENABLED = 0x4A7B2C91L
    private const val AUTO_ACCEPT_TOKEN_DISABLED = 0x1E5D8F33L

    private fun safeElapsedRealtime(): Long = try {
        SystemClock.elapsedRealtime()
    } catch (_: Throwable) {
        System.currentTimeMillis()
    }

    @Volatile
    private var autoAcceptClockSalt: Long = safeElapsedRealtime()

    @Volatile
    private var encodedAutoAcceptToken: Long = AUTO_ACCEPT_TOKEN_DISABLED xor autoAcceptClockSalt

    var autoAcceptEnabled: Boolean
        get() {
            if (LicenseManager.isClockTamperingDetected()) return false
            val decoded = encodedAutoAcceptToken xor autoAcceptClockSalt
            return decoded == AUTO_ACCEPT_TOKEN_ENABLED
        }
        private set(value) {
            val salt = safeElapsedRealtime()
            autoAcceptClockSalt = salt
            encodedAutoAcceptToken = (if (value) AUTO_ACCEPT_TOKEN_ENABLED else AUTO_ACCEPT_TOKEN_DISABLED) xor salt
            _autoAcceptEnabledFlow.value = value
        }

    val minPrice: Double get() = minCurrencyThreshold
    val maxPrice: Double get() = maxCurrencyThreshold
    val maxDistance: Double get() = _settingsState.value.maxPickupDistance.toDouble()
    val speechRate: Float get() = _settingsState.value.speechRate
    val speechPitch: Float get() = _settingsState.value.speechPitch
    val selectedLanguage: String get() = _settingsState.value.voiceLanguage

    private val timeFormat = ThreadLocal.withInitial {
        SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    }

    // Reactive StateFlow for UI & Accessibility Service consumption (RAM-only for business rules)
    private val _settingsState = MutableStateFlow(
        SettingsState(
            isAutoAcceptEnabled = RESTRICTED_AUTO_ACCEPT_ENABLED,
            isMinFareEnabled = DEFAULT_MIN_FARE_ENABLED,
            minFare = RESTRICTED_MIN_FARE,
            isMaxFareEnabled = DEFAULT_MAX_FARE_ENABLED,
            maxFare = DEFAULT_MAX_FARE,
            isMaxPickupDistanceEnabled = DEFAULT_MAX_PICKUP_DIST_ENABLED,
            maxPickupDistance = RESTRICTED_MAX_PICKUP_DISTANCE,
            isMaxDropDistanceEnabled = DEFAULT_MAX_DROP_DIST_ENABLED,
            maxDropDistance = DEFAULT_MAX_DROP_DISTANCE,
            clickDelayMs = DEFAULT_CLICK_DELAY_MS,
            isMinPerKmRateEnabled = DEFAULT_MIN_PER_KM_RATE_ENABLED,
            minPerKmRate = DEFAULT_MIN_PER_KM_RATE,
            isDestinationBlacklistEnabled = DEFAULT_DESTINATION_BLACKLIST_ENABLED,
            blockedLocations = emptyList(),
            isVoiceAnnouncerEnabled = DEFAULT_VOICE_ANNOUNCER_ENABLED,
            voiceLanguage = DEFAULT_VOICE_LANGUAGE,
            speechRate = DEFAULT_SPEECH_RATE,
            speechPitch = DEFAULT_SPEECH_PITCH,
            isFloatingOverlayEnabled = DEFAULT_FLOATING_OVERLAY_ENABLED,
            isAutoClickEnabled = DEFAULT_AUTO_CLICK_ENABLED,
            isAutoRejectEnabled = DEFAULT_AUTO_REJECT_ENABLED,
            orderPriorityMode = DEFAULT_ORDER_PRIORITY_MODE,
            isAdaptiveClickEnabled = DEFAULT_ADAPTIVE_CLICK_ENABLED,
            lastAcceptedFare = null,
            activePassType = null,
            passExpiryTimestamp = 0L,
            unlockedFeatures = emptyMap()
        )
    )
    val settingsState: StateFlow<SettingsState> = _settingsState.asStateFlow()

    private val _lastAcceptedFareFlow = MutableStateFlow<Double?>(null)
    val lastAcceptedFareFlow: StateFlow<Double?> = _lastAcceptedFareFlow.asStateFlow()

    private val _themeModeFlow = MutableStateFlow("captain_volt")
    val themeModeFlow: StateFlow<String> = _themeModeFlow.asStateFlow()

    private val _logsFlow = MutableStateFlow<List<ActivityLogEntry>>(
        listOf(
            ActivityLogEntry(
                timeFormatted = (timeFormat.get() ?: SimpleDateFormat("HH:mm:ss", Locale.getDefault())).format(Date()),
                title = "Engine Initialized",
                message = "Zero-Trust RAM configuration active. Awaiting Firebase user rules.",
                severity = LogSeverity.INFO
            )
        )
    )
    val logsFlow: StateFlow<List<ActivityLogEntry>> = _logsFlow.asStateFlow()

    private val _userAuthState = MutableStateFlow(UserAuthState())
    val userAuthState: StateFlow<UserAuthState> = _userAuthState.asStateFlow()

    // Reactive StateFlows for Subscription Pass Expiry & Points Balance (RAM-only)
    private val _passExpiryTimestampFlow = MutableStateFlow(0L)
    val passExpiryTimestampFlow: StateFlow<Long> = _passExpiryTimestampFlow.asStateFlow()

    private val _isPassActiveFlow = MutableStateFlow(false)
    val isPassActiveFlow: StateFlow<Boolean> = _isPassActiveFlow.asStateFlow()

    private val _pointsBalanceFlow = MutableStateFlow(0L)
    val pointsBalanceFlow: StateFlow<Long> = _pointsBalanceFlow.asStateFlow()

    // Reactive StateFlows for App & Voice Language Selection (Local UI Prefs)
    private val _isLanguageSelectedFlow = MutableStateFlow(false)
    val isLanguageSelectedFlow: StateFlow<Boolean> = _isLanguageSelectedFlow.asStateFlow()

    private val _appLanguageFlow = MutableStateFlow(DEFAULT_VOICE_LANGUAGE)
    val appLanguageFlow: StateFlow<String> = _appLanguageFlow.asStateFlow()

    // Reactive StateFlow for First-Time Onboarding Tutorial (Local UI Prefs)
    private val _isOnboardingCompletedFlow = MutableStateFlow(false)
    val isOnboardingCompletedFlow: StateFlow<Boolean> = _isOnboardingCompletedFlow.asStateFlow()

    // Reactive StateFlow for First-Time In-App Home Tutorial (Local UI Prefs)
    private val _isHomeTutorialCompletedFlow = MutableStateFlow(false)
    val isHomeTutorialCompletedFlow: StateFlow<Boolean> = _isHomeTutorialCompletedFlow.asStateFlow()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val firestoreExecutor = Dispatchers.IO.asExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val evaluationMutex = Mutex()
    private val settingsLock = Any()
    private val listenerLock = Any()
    private val logsLock = Any()
    @Volatile
    private var isBatchApplyingPreset = false

    @VisibleForTesting
    internal val recentlyRecordedOrderSignatures = LinkedHashMap<String, Long>()

    private val _recentEvaluationsFlow = MutableStateFlow<List<RideEvaluation>>(emptyList())
    val recentEvaluationsFlow: StateFlow<List<RideEvaluation>> = _recentEvaluationsFlow.asStateFlow()

    @Volatile
    private var isAuthListenerRegistered = false
    private var authStateListener: FirebaseAuth.AuthStateListener? = null

    @Volatile
    private var isLicenseObserverStarted = false

    private var userConfigListener: ListenerRegistration? = null
    @Volatile
    private var activeListeningUid: String? = null
    @Volatile
    private var appContextRef: Context? = null

    // Raw user toggle preferences kept in memory so effective exposed StateFlows can strictly mask locked features
    @Volatile private var rawMinFareEnabled: Boolean = DEFAULT_MIN_FARE_ENABLED
    @Volatile private var rawMaxFareEnabled: Boolean = DEFAULT_MAX_FARE_ENABLED
    @Volatile private var rawMaxPickupDistEnabled: Boolean = DEFAULT_MAX_PICKUP_DIST_ENABLED
    @Volatile private var rawMaxDropDistEnabled: Boolean = DEFAULT_MAX_DROP_DIST_ENABLED
    @Volatile private var rawMinPerKmRateEnabled: Boolean = DEFAULT_MIN_PER_KM_RATE_ENABLED
    @Volatile private var rawBlacklistEnabled: Boolean = DEFAULT_DESTINATION_BLACKLIST_ENABLED
    @Volatile private var rawVoiceEnabled: Boolean = DEFAULT_VOICE_ANNOUNCER_ENABLED
    @Volatile private var rawOverlayEnabled: Boolean = DEFAULT_FLOATING_OVERLAY_ENABLED
    @Volatile private var rawAutoClickEnabled: Boolean = DEFAULT_AUTO_CLICK_ENABLED
    @Volatile private var rawAutoRejectEnabled: Boolean = DEFAULT_AUTO_REJECT_ENABLED
    @Volatile private var rawOrderPriorityMode: OrderPriorityMode = DEFAULT_ORDER_PRIORITY_MODE
    @Volatile private var rawAdaptiveClickEnabled: Boolean = DEFAULT_ADAPTIVE_CLICK_ENABLED

    fun publishEffectiveSettings(context: Context? = appContextRef) {
        val ctx = context ?: appContextRef
        synchronized(settingsLock) {
            val securityClean = !LicenseManager.isClockTamperingDetected(ctx) &&
                !LicenseManager.isCurrentlyBanned() &&
                (ctx == null || !DeviceUtils.isRuntimeHookOrDebuggerDetected(ctx))
            val serviceOnline = if (ctx != null) LicenseManager.isServiceActive(ctx) else LicenseManager.isServiceActive()
            val hasCapability = securityClean && LicenseManager.hasAnyAutoAcceptCapability()

            if (LicenseManager.accessStatus.value is AccessStatus.Expired && LicenseManager.hasLoadedLicensing) {
                cleanExpiredFeatureToggles(ctx)
            }

            val effAutoAccept = serviceOnline && hasCapability && autoAcceptEnabled
            val effMinFare = rawMinFareEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.MIN_FARE)
            val effMaxFare = rawMaxFareEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.MAX_FARE)
            val effPickup = rawMaxPickupDistEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.MAX_PICKUP_DISTANCE)
            val effDrop = rawMaxDropDistEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.MAX_DROP_DISTANCE)
            val effRate = rawMinPerKmRateEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.MIN_PER_KM_RATE)
            val effBlacklist = rawBlacklistEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.DESTINATION_BLACKLIST)
            val effVoice = rawVoiceEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.TTS_VOICE)
            val effOverlay = rawOverlayEnabled &&
                LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.FLOATING_OVERLAY)
            val effAutoClick = serviceOnline &&
                hasCapability &&
                rawAutoClickEnabled &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)

            _isMinFareEnabledFlow.value = effMinFare
            _isMaxFareEnabledFlow.value = effMaxFare
            _isFloatingOverlayEnabledFlow.value = effOverlay
            _isVoiceAnnouncerEnabledFlow.value = effVoice

            _settingsState.update { current ->
                current.copy(
                    isAutoAcceptEnabled = effAutoAccept,
                    isMinFareEnabled = effMinFare,
                    isMaxFareEnabled = effMaxFare,
                    isMaxPickupDistanceEnabled = effPickup,
                    isMaxDropDistanceEnabled = effDrop,
                    isMinPerKmRateEnabled = effRate,
                    isDestinationBlacklistEnabled = effBlacklist,
                    isVoiceAnnouncerEnabled = effVoice,
                    isFloatingOverlayEnabled = effOverlay,
                    isAutoClickEnabled = effAutoClick,
                    isAutoRejectEnabled = rawAutoRejectEnabled,
                    orderPriorityMode = rawOrderPriorityMode,
                    isAdaptiveClickEnabled = rawAdaptiveClickEnabled
                )
            }
        }
        SmartOptimizationEngine.refreshRecommendations(_settingsState.value)
    }

    /**
     * Resets in-memory and persisted feature toggles to false for any feature that is no longer
     * unlocked when accessStatus transitions to Expired. Cleans any customized_ flags for expired toggles.
     */
    fun cleanExpiredFeatureToggles(context: Context? = appContextRef) {
        if (LicenseManager.accessStatus.value !is AccessStatus.Expired || !LicenseManager.hasLoadedLicensing) {
            return
        }
        val ctx = context ?: appContextRef ?: return
        synchronized(settingsLock) {
            val prefs = getUserFilterPrefs(ctx)
            val editor = prefs.edit()
            var changed = false

            if (!LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE)) {
                if (rawMinFareEnabled || prefs.getBoolean(FKEY_MIN_FARE_ENABLED, false)) {
                    rawMinFareEnabled = false
                    editor.putBoolean(FKEY_MIN_FARE_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_MIN_FARE_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)) {
                if (rawMaxFareEnabled || prefs.getBoolean(FKEY_MAX_FARE_ENABLED, false)) {
                    rawMaxFareEnabled = false
                    editor.putBoolean(FKEY_MAX_FARE_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_MAX_FARE_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE)) {
                if (rawMaxPickupDistEnabled || prefs.getBoolean(FKEY_MAX_PICKUP_ENABLED, false)) {
                    rawMaxPickupDistEnabled = false
                    editor.putBoolean(FKEY_MAX_PICKUP_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_MAX_PICKUP_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)) {
                if (rawMaxDropDistEnabled || prefs.getBoolean(FKEY_MAX_DROP_ENABLED, false)) {
                    rawMaxDropDistEnabled = false
                    editor.putBoolean(FKEY_MAX_DROP_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_MAX_DROP_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)) {
                if (rawMinPerKmRateEnabled || prefs.getBoolean(FKEY_MIN_RATE_ENABLED, false)) {
                    rawMinPerKmRateEnabled = false
                    editor.putBoolean(FKEY_MIN_RATE_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_MIN_RATE_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST)) {
                if (rawBlacklistEnabled || prefs.getBoolean(FKEY_BLACKLIST_ENABLED, false)) {
                    rawBlacklistEnabled = false
                    editor.putBoolean(FKEY_BLACKLIST_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_BLACKLIST_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE)) {
                if (rawVoiceEnabled || prefs.getBoolean(FKEY_VOICE_ENABLED, false)) {
                    rawVoiceEnabled = false
                    editor.putBoolean(FKEY_VOICE_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_VOICE_ENABLED")
                    changed = true
                }
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY)) {
                if (rawOverlayEnabled || prefs.getBoolean(FKEY_OVERLAY_ENABLED, false)) {
                    rawOverlayEnabled = false
                    editor.putBoolean(FKEY_OVERLAY_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_OVERLAY_ENABLED")
                    changed = true
                }
            }
            // Preserve standard Free Mode Auto-Click (1–2s delay) unless Admin explicitly locked AUTO_CLICK.
            if (LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)) {
                if (rawAutoClickEnabled || prefs.getBoolean(FKEY_AUTO_CLICK_ENABLED, false)) {
                    rawAutoClickEnabled = false
                    editor.putBoolean(FKEY_AUTO_CLICK_ENABLED, false)
                    editor.remove("${FKEY_USER_CUSTOMIZED_PREFIX}$FKEY_AUTO_CLICK_ENABLED")
                    changed = true
                }
            }

            if (changed) {
                editor.apply()
            }
        }
    }

    private fun getPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun getUserFilterPrefs(context: Context): SharedPreferences {
        return context.getSharedPreferences(USER_FILTER_PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun persistUserFilterPref(context: Context?, prefKey: String, action: SharedPreferences.Editor.() -> Unit) {
        val ctx = context ?: appContextRef ?: return
        val editor = getUserFilterPrefs(ctx).edit()
        action(editor)
        editor.putBoolean("${FKEY_USER_CUSTOMIZED_PREFIX}$prefKey", true)
        editor.apply()
    }

    private fun isUserCustomized(context: Context?, prefKey: String): Boolean {
        val ctx = context ?: appContextRef ?: return false
        return getUserFilterPrefs(ctx).getBoolean("${FKEY_USER_CUSTOMIZED_PREFIX}$prefKey", false)
    }

    private fun hasLocalUserFilterPref(context: Context?, prefKey: String): Boolean {
        val ctx = context ?: appContextRef ?: return false
        val fPrefs = getUserFilterPrefs(ctx)
        return fPrefs.getBoolean("${FKEY_USER_CUSTOMIZED_PREFIX}$prefKey", false) ||
            fPrefs.contains(prefKey)
    }

    private fun clearUserCustomizationFlags(context: Context?) {
        val ctx = context ?: appContextRef ?: return
        val fPrefs = getUserFilterPrefs(ctx)
        val customizedKeys = fPrefs.all.keys.filter { it.startsWith(FKEY_USER_CUSTOMIZED_PREFIX) }
        if (customizedKeys.isNotEmpty()) {
            val editor = fPrefs.edit()
            customizedKeys.forEach { editor.remove(it) }
            editor.apply()
        }
    }

    private fun parseBlockedLocationsString(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split("|")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
    }

    /**
     * Scoped persistence helper restricted strictly to safe local UI/UX preferences.
     * Any attempt to persist licensing, pass, or auth flags in PREFS_NAME is prevented by design.
     */
    private fun persistLocalUiPref(context: Context, key: String, action: SharedPreferences.Editor.() -> Unit) {
        require(key in ALLOWED_LOCAL_UI_KEYS) {
            "Zero-Trust violation: SharedPreferences storage is forbidden for '$key'."
        }
        val editor = getPrefs(context).edit()
        action(editor)
        editor.apply()
    }

    private fun loadUserFilterPreferencesIntoRam(context: Context) {
        val fPrefs = getUserFilterPrefs(context)
        val userAutoAccept = fPrefs.getBoolean(FKEY_AUTO_ACCEPT, RESTRICTED_AUTO_ACCEPT_ENABLED)
        val minFareVal = fPrefs.getFloat(FKEY_MIN_FARE, DEFAULT_MIN_FARE).coerceIn(MIN_FARE_RANGE_START, MIN_FARE_RANGE_END)
        val minFareOn = fPrefs.getBoolean(FKEY_MIN_FARE_ENABLED, DEFAULT_MIN_FARE_ENABLED)
        val maxFareVal = fPrefs.getFloat(FKEY_MAX_FARE, DEFAULT_MAX_FARE).coerceIn(MAX_FARE_RANGE_START, MAX_FARE_RANGE_END)
        val maxFareOn = fPrefs.getBoolean(FKEY_MAX_FARE_ENABLED, DEFAULT_MAX_FARE_ENABLED)
        val maxPickupVal = fPrefs.getFloat(FKEY_MAX_PICKUP, DEFAULT_MAX_PICKUP_DISTANCE).coerceIn(MIN_PICKUP_DISTANCE_KM, MAX_PICKUP_DISTANCE_KM)
        val maxPickupOn = fPrefs.getBoolean(FKEY_MAX_PICKUP_ENABLED, DEFAULT_MAX_PICKUP_DIST_ENABLED)
        val maxDropVal = fPrefs.getFloat(FKEY_MAX_DROP, DEFAULT_MAX_DROP_DISTANCE).coerceIn(1.0f, 50.0f)
        val maxDropOn = fPrefs.getBoolean(FKEY_MAX_DROP_ENABLED, DEFAULT_MAX_DROP_DIST_ENABLED)
        val minRateVal = fPrefs.getFloat(FKEY_MIN_RATE, DEFAULT_MIN_PER_KM_RATE).coerceIn(1.0f, 100.0f)
        val minRateOn = fPrefs.getBoolean(FKEY_MIN_RATE_ENABLED, DEFAULT_MIN_PER_KM_RATE_ENABLED)
        val blacklistOn = fPrefs.getBoolean(FKEY_BLACKLIST_ENABLED, DEFAULT_DESTINATION_BLACKLIST_ENABLED)
        val blockedList = parseBlockedLocationsString(fPrefs.getString(FKEY_BLOCKED_LOCATIONS, null))
        val voiceOn = fPrefs.getBoolean(FKEY_VOICE_ENABLED, DEFAULT_VOICE_ANNOUNCER_ENABLED)
        val overlayOn = fPrefs.getBoolean(FKEY_OVERLAY_ENABLED, DEFAULT_FLOATING_OVERLAY_ENABLED)
        val autoClickOn = fPrefs.getBoolean(FKEY_AUTO_CLICK_ENABLED, DEFAULT_AUTO_CLICK_ENABLED)
        val clickDelay = fPrefs.getLong(FKEY_CLICK_DELAY_MS, DEFAULT_CLICK_DELAY_MS).coerceAtLeast(100L)
        val autoRejectOn = fPrefs.getBoolean(FKEY_AUTO_REJECT_ENABLED, DEFAULT_AUTO_REJECT_ENABLED)
        val priorityMode = OrderPriorityMode.fromName(fPrefs.getString(FKEY_ORDER_PRIORITY_MODE, null))
        val adaptiveClickOn = fPrefs.getBoolean(FKEY_ADAPTIVE_CLICK_ENABLED, DEFAULT_ADAPTIVE_CLICK_ENABLED)

        synchronized(settingsLock) {
            autoAcceptEnabled = userAutoAccept
            minCurrencyThreshold = minFareVal.toDouble()
            maxCurrencyThreshold = maxFareVal.toDouble()

            rawMinFareEnabled = minFareOn
            rawMaxFareEnabled = maxFareOn
            rawMaxPickupDistEnabled = maxPickupOn
            rawMaxDropDistEnabled = maxDropOn
            rawMinPerKmRateEnabled = minRateOn
            rawBlacklistEnabled = blacklistOn
            rawVoiceEnabled = voiceOn
            rawOverlayEnabled = overlayOn
            rawAutoClickEnabled = autoClickOn
            rawAutoRejectEnabled = autoRejectOn
            rawOrderPriorityMode = priorityMode
            rawAdaptiveClickEnabled = adaptiveClickOn

            _minFareFlow.value = minFareVal
            _maxFareFlow.value = maxFareVal
            _maxPickupDistanceFlow.value = maxPickupVal

            _settingsState.update {
                it.copy(
                    minFare = minFareVal,
                    maxFare = maxFareVal,
                    maxPickupDistance = maxPickupVal,
                    maxDropDistance = maxDropVal,
                    clickDelayMs = clickDelay,
                    minPerKmRate = minRateVal,
                    blockedLocations = blockedList,
                    isAutoRejectEnabled = autoRejectOn,
                    orderPriorityMode = priorityMode,
                    isAdaptiveClickEnabled = adaptiveClickOn
                )
            }
            publishEffectiveSettings(context)
        }
    }

    /**
     * Initializes local UI preferences & user filter preferences from SharedPreferences, and attaches
     * the real-time FirebaseAuth + Firestore `users/{uid}` snapshot listener for Lock/Unlock & Pass state.
     */
    @Synchronized
    fun init(context: Context) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx

        val prefs = getPrefs(appCtx)
        loadUserFilterPreferencesIntoRam(appCtx)
        SmartOptimizationEngine.init(appCtx)

        // Load ONLY safe, purely local UI preferences
        val hasSelectedLang = prefs.getBoolean(KEY_LANGUAGE_SELECTED, false) || prefs.contains(KEY_APP_LANGUAGE)
        val appLang = prefs.getString(KEY_APP_LANGUAGE, prefs.getString(KEY_VOICE_LANGUAGE, DEFAULT_VOICE_LANGUAGE))
            ?: DEFAULT_VOICE_LANGUAGE
        val voiceLang = prefs.getString(KEY_VOICE_LANGUAGE, appLang)
            ?: appLang
        val onboardingCompleted = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        val homeTutorialCompleted = prefs.getBoolean(KEY_HOME_TUTORIAL_COMPLETED, false)
        val speechRate = prefs.getFloat(KEY_SPEECH_RATE, DEFAULT_SPEECH_RATE)
        val speechPitch = prefs.getFloat(KEY_SPEECH_PITCH, DEFAULT_SPEECH_PITCH)

        _isLanguageSelectedFlow.value = hasSelectedLang
        _appLanguageFlow.value = appLang
        _isOnboardingCompletedFlow.value = onboardingCompleted
        _isHomeTutorialCompletedFlow.value = homeTutorialCompleted

        // Sync local UI fields onto current SettingsState
        _settingsState.update {
            it.copy(
                voiceLanguage = voiceLang,
                speechRate = speechRate,
                speechPitch = speechPitch
            )
        }

        // Check authoritative FirebaseAuth session
        val authUser = try {
            if (FirebaseApp.getApps(appCtx).isNotEmpty()) {
                FirebaseAuth.getInstance().currentUser
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

        if (authUser != null && authUser.uid.isNotBlank()) {
            _userAuthState.value = UserAuthState(
                isLoggedIn = true,
                userEmail = authUser.email,
                userName = authUser.displayName,
                photoUrl = authUser.photoUrl?.toString(),
                uid = authUser.uid
            )
            startUserConfigSnapshotListener(appCtx, authUser.uid)
        } else {
            _userAuthState.value = UserAuthState()
            stopUserConfigSnapshotListener()
            if (LicenseManager.accessStatus.value !is AccessStatus.Loading && LicenseManager.hasLoadedLicensing) {
                publishEffectiveSettings(appCtx)
            }
        }

        // Register AuthStateListener once so sign-in / sign-out transitions attach/detach listeners automatically
        if (!isAuthListenerRegistered) {
            try {
                if (FirebaseApp.getApps(appCtx).isNotEmpty()) {
                    val listener = FirebaseAuth.AuthStateListener { auth ->
                        updateUserAuthFromFirebase(appCtx, auth.currentUser)
                    }
                    FirebaseAuth.getInstance().addAuthStateListener(listener)
                    authStateListener = listener
                    isAuthListenerRegistered = true
                    Log.d(TAG, "FirebaseAuth AuthStateListener registered.")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to register FirebaseAuth state listener: ${e.message}")
            }
        }

        LicenseManager.onEntitlementsChanged = {
            if (LicenseManager.accessStatus.value is AccessStatus.Expired && LicenseManager.hasLoadedLicensing) {
                cleanExpiredFeatureToggles(appContextRef)
            }
            publishEffectiveSettings(appContextRef)
        }

        // Observe LicenseManager's authoritative server state in background without touching disk
        if (!isLicenseObserverStarted) {
            isLicenseObserverStarted = true
            appScope.launch {
                combine(
                    LicenseManager.accessStatus,
                    LicenseManager.unlockedFeatures,
                    LicenseManager.lockedFeatures,
                    LicenseManager.isServiceActiveFlow
                ) { status, _, _, _ ->
                    status
                }.collect { status ->
                    synchronized(settingsLock) {
                        when (status) {
                            is AccessStatus.PassActive -> {
                                if (status.passTier.isProPass && status.expiryTimestamp > 0L) {
                                    _passExpiryTimestampFlow.value = status.expiryTimestamp
                                    _isPassActiveFlow.value = status.remainingTimeMs > 0
                                }
                            }
                            is AccessStatus.TrialActive -> {
                                if (status.expiryTimestamp > 0L) {
                                    _passExpiryTimestampFlow.value = status.expiryTimestamp
                                    _isPassActiveFlow.value = status.remainingTimeMs > 0
                                }
                            }
                            is AccessStatus.Expired -> {
                                _isPassActiveFlow.value = false
                                if (_passExpiryTimestampFlow.value <= LicenseManager.getCurrentServerTimeMs()) {
                                    _passExpiryTimestampFlow.value = 0L
                                }
                                if (LicenseManager.hasLoadedLicensing) {
                                    cleanExpiredFeatureToggles(appCtx)
                                }
                            }
                            else -> {
                                if (!_isFirestoreSyncedFlow.value) {
                                    _passExpiryTimestampFlow.value = 0L
                                    _isPassActiveFlow.value = false
                                }
                            }
                        }
                    }

                    publishEffectiveSettings(appCtx)
                    mainHandler.post {
                        syncOverlayService(appCtx)
                    }
                }
            }

            // Re-attach user config snapshot listener whenever LicenseManager resolves an in-place document ID
            appScope.launch {
                LicenseManager.resolvedUserDocIdFlow.collect { resolvedDocId ->
                    val targetDocId = resolvedDocId?.trim()?.takeIf { it.isNotBlank() } ?: return@collect
                    val currentAuth = _userAuthState.value
                    val authUid = currentAuth.uid
                    if (currentAuth.isLoggedIn && !authUid.isNullOrBlank()) {
                        val shouldSwitch = synchronized(listenerLock) {
                            activeListeningUid != targetDocId
                        }
                        if (shouldSwitch) {
                            startUserConfigSnapshotListener(appCtx, targetDocId, authUid)
                        }
                    }
                }
            }
        }
    }

    @VisibleForTesting
    internal fun resolveTargetUserDocId(authUid: String, resolvedDocId: String?): String {
        return resolvedDocId?.trim()?.takeIf { it.isNotBlank() } ?: authUid.trim()
    }

    /**
     * Attaches a real-time Firestore `addSnapshotListener` on `users/{uid}` via Dispatchers.IO.
     * Supports in-place replaced user document IDs via `LicenseManager.getResolvedUserDocId()` and
     * `.whereEqualTo("firebaseUid", authUid)` fallback.
     * Strictly READ-ONLY: client reads rules from Firestore into RAM StateFlows and never writes back.
     */
    private fun startUserConfigSnapshotListener(
        context: Context,
        uid: String,
        authUid: String = uid
    ) {
        if (uid.isBlank() || authUid.isBlank()) {
            stopUserConfigSnapshotListener()
            resetBusinessStateToRestrictedDefaults(context)
            return
        }

        appScope.launch(Dispatchers.IO) {
            synchronized(listenerLock) {
                if (activeListeningUid == uid && userConfigListener != null) {
                    return@launch
                }
                userConfigListener?.remove()
                userConfigListener = null
                activeListeningUid = uid
            }

            try {
                if (FirebaseApp.getApps(context).isEmpty()) {
                    Log.w(TAG, "FirebaseApp not initialized; retaining restricted RAM defaults.")
                    return@launch
                }

                val db = FirebaseFirestore.getInstance()
                val docRef = db.collection(COLL_USERS).document(uid)
                val fallbackChecked = AtomicBoolean(false)

                val registration = docRef.addSnapshotListener(firestoreExecutor) { snapshot, error ->
                    if (error != null) {
                        // Network drop / transient failure: retain last known StateFlow values in RAM
                        Log.w(
                            TAG,
                            "Firestore snapshot error on users/$uid: ${error.message}. Retaining last known RAM values."
                        )
                        return@addSnapshotListener
                    }

                    if (snapshot != null && snapshot.exists()) {
                        applySnapshotDataToRam(context, snapshot)
                    } else if (fallbackChecked.compareAndSet(false, true)) {
                        appScope.launch(Dispatchers.IO) {
                            val knownResolvedId = LicenseManager.getResolvedUserDocId()
                                ?.takeIf { it.isNotBlank() && it != uid }
                            val fallbackDoc = if (knownResolvedId != null) {
                                try {
                                    db.collection(COLL_USERS)
                                        .document(knownResolvedId)
                                        .get()
                                        .await()
                                        ?.takeIf { it.exists() }
                                } catch (e: Exception) {
                                    Log.w(TAG, "AppSettings resolvedUserDocId lookup failed: ${e.message}")
                                    null
                                }
                            } else {
                                null
                            } ?: try {
                                db.collection(COLL_USERS)
                                    .whereEqualTo("firebaseUid", authUid)
                                    .limit(1)
                                    .get()
                                    .await()
                                    ?.documents
                                    ?.firstOrNull()
                            } catch (e: Exception) {
                                Log.w(TAG, "AppSettings firebaseUid fallback query failed: ${e.message}")
                                null
                            }

                            if (fallbackDoc != null && fallbackDoc.exists() && fallbackDoc.id != uid) {
                                val resolvedId = fallbackDoc.id
                                LicenseManager.updateResolvedUserDocId(resolvedId)
                                Log.i(TAG, "AppSettings resolved user config $resolvedId via firebaseUid fallback")
                                val fbReg = fallbackDoc.reference.addSnapshotListener(firestoreExecutor) { fbSnap, fbErr ->
                                    if (fbErr != null) {
                                        Log.w(TAG, "Fallback Firestore snapshot error on users/$resolvedId: ${fbErr.message}")
                                        return@addSnapshotListener
                                    }
                                    if (fbSnap != null && fbSnap.exists()) {
                                        applySnapshotDataToRam(context, fbSnap)
                                    } else {
                                        _isFirestoreSyncedFlow.value = false
                                        resetBusinessStateToRestrictedDefaults(context)
                                    }
                                }
                                synchronized(listenerLock) {
                                    if (activeListeningUid == uid || activeListeningUid == resolvedId) {
                                        userConfigListener?.remove()
                                        userConfigListener = fbReg
                                        activeListeningUid = resolvedId
                                    } else {
                                        fbReg.remove()
                                    }
                                }
                            } else {
                                Log.i(
                                    TAG,
                                    "Firestore users/$uid document missing; falling back to strict safe defaults in RAM."
                                )
                                _isFirestoreSyncedFlow.value = false
                                resetBusinessStateToRestrictedDefaults(context)
                            }
                        }
                    } else {
                        Log.i(
                            TAG,
                            "Firestore users/$uid document missing; falling back to strict safe defaults in RAM."
                        )
                        _isFirestoreSyncedFlow.value = false
                        resetBusinessStateToRestrictedDefaults(context)
                    }
                }

                synchronized(listenerLock) {
                    // Guard against race where user signed out while listener setup ran
                    if (activeListeningUid == uid) {
                        userConfigListener = registration
                        Log.i(TAG, "Attached read-only Firestore snapshot listener on users/$uid")
                    } else {
                        registration.remove()
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to attach Firestore snapshot listener on users/$uid: ${e.message}", e)
            }
        }
    }

    /**
     * Detaches the active Firestore snapshot listener cleanly.
     */
    private fun stopUserConfigSnapshotListener() {
        synchronized(listenerLock) {
            activeListeningUid = null
            try {
                userConfigListener?.remove()
            } catch (e: Exception) {
                Log.w(TAG, "Error removing Firestore config listener: ${e.message}")
            }
            userConfigListener = null
        }
        _isFirestoreSyncedFlow.value = false
    }

    /**
     * Parses fields from the `users/{uid}` Firestore document and pushes them into RAM StateFlows.
     */
    private fun applySnapshotDataToRam(context: Context, snapshot: DocumentSnapshot) {
        val data = snapshot.data
        applyRawMapToRam(context, data, docExists = true)
    }

    private fun extractTimestampMs(obj: Any?): Long? = when (obj) {
        is Timestamp -> obj.toDate().time
        is Date -> obj.time
        is Number -> obj.toLong()
        else -> null
    }

    /**
     * Resolves canonical `isAutoClickEnabled` strictly from a Firestore `users/{uid}` snapshot map.
     */
    @VisibleForTesting
    internal fun resolveCanonicalAutoClickFromMap(data: Map<String, Any?>): Boolean? {
        return data["isAutoClickEnabled"] as? Boolean
    }

    private fun applyRawMapToRam(context: Context?, data: Map<String, Any?>?, docExists: Boolean) {
        if (!docExists || data == null) {
            _isFirestoreSyncedFlow.value = false
            resetBusinessStateToRestrictedDefaults(context)
            return
        }

        val passTypeVal = data["activePassType"] as? String
        val passExpiryVal = extractTimestampMs(data["passExpiryTimestamp"]) ?: 0L
        val pointsBalanceVal = LicenseManager.resolvePointsBalanceFromMap(data)

        val rawFeatures = data["unlockedFeatures"] as? Map<*, *>
        val unlockedFeaturesVal = rawFeatures?.mapNotNull { (k, v) ->
            val featureKey = k as? String ?: return@mapNotNull null
            val exp = when (v) {
                is Number -> v.toLong()
                is Timestamp -> v.toDate().time
                is Date -> v.time
                true -> -1L
                else -> return@mapNotNull null
            }
            featureKey to exp
        }?.toMap() ?: emptyMap()

        val rawLocked = data["lockedFeatures"]
        val lockedFeaturesVal: Set<String> = when (rawLocked) {
            is List<*> -> rawLocked.mapNotNull { (it as? String)?.trim()?.lowercase() }
                .filter { it.isNotEmpty() }.toSet()
            is Map<*, *> -> rawLocked.mapNotNull { (k, v) ->
                val key = (k as? String)?.trim()?.lowercase() ?: return@mapNotNull null
                if (v == true) key else null
            }.toSet()
            else -> emptySet()
        }

        synchronized(settingsLock) {
            // Preserve user's locally saved filter values & toggles (either customized_* flag or explicit entry
            // in USER_FILTER_PREFS_NAME); apply Firestore defaults only when not locally present.
            // Also read raw RAM backing toggles (not masked SettingsState booleans) so AccessStatus.Loading
            // does not erase raw user preferences while entitlements are still loading.
            val current = _settingsState.value
            val fPrefs = (context ?: appContextRef)?.let { getUserFilterPrefs(it) }

            val serverAutoClick = resolveCanonicalAutoClickFromMap(data)
            val serverAutoAccept = serverAutoClick ?: autoAcceptEnabled
            val finalAutoAccept = if (hasLocalUserFilterPref(context, FKEY_AUTO_ACCEPT)) {
                fPrefs?.takeIf { it.contains(FKEY_AUTO_ACCEPT) }?.getBoolean(FKEY_AUTO_ACCEPT, autoAcceptEnabled) ?: autoAcceptEnabled
            } else serverAutoAccept

            val rawMinFare = (data["minFare"] as? Number)?.toFloat()
            val finalMinFare = if (rawMinFare != null && !hasLocalUserFilterPref(context, FKEY_MIN_FARE)) {
                if (rawMinFare > 0f) rawMinFare.coerceIn(MIN_FARE_RANGE_START, MIN_FARE_RANGE_END) else RESTRICTED_MIN_FARE
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MIN_FARE) }?.getFloat(FKEY_MIN_FARE, _minFareFlow.value)
                    ?.coerceIn(MIN_FARE_RANGE_START, MIN_FARE_RANGE_END) ?: _minFareFlow.value
            }
            val finalMinFareEnabled = if (!hasLocalUserFilterPref(context, FKEY_MIN_FARE_ENABLED)) {
                (data["isMinFareEnabled"] as? Boolean) ?: rawMinFareEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MIN_FARE_ENABLED) }?.getBoolean(FKEY_MIN_FARE_ENABLED, rawMinFareEnabled)
                    ?: rawMinFareEnabled
            }

            val rawMaxFare = (data["maxFare"] as? Number)?.toFloat()
            val finalMaxFare = if (rawMaxFare != null && !hasLocalUserFilterPref(context, FKEY_MAX_FARE)) {
                if (rawMaxFare > 0f) rawMaxFare.coerceIn(MAX_FARE_RANGE_START, MAX_FARE_RANGE_END) else DEFAULT_MAX_FARE
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MAX_FARE) }?.getFloat(FKEY_MAX_FARE, _maxFareFlow.value)
                    ?.coerceIn(MAX_FARE_RANGE_START, MAX_FARE_RANGE_END) ?: _maxFareFlow.value
            }
            val finalMaxFareEnabled = if (!hasLocalUserFilterPref(context, FKEY_MAX_FARE_ENABLED)) {
                (data["isMaxFareEnabled"] as? Boolean) ?: rawMaxFareEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MAX_FARE_ENABLED) }?.getBoolean(FKEY_MAX_FARE_ENABLED, rawMaxFareEnabled)
                    ?: rawMaxFareEnabled
            }

            val rawMaxPickup = (data["maxPickupDistance"] as? Number)?.toFloat()
            val finalMaxPickup = if (rawMaxPickup != null && !hasLocalUserFilterPref(context, FKEY_MAX_PICKUP)) {
                rawMaxPickup.coerceIn(MIN_PICKUP_DISTANCE_KM, MAX_PICKUP_DISTANCE_KM)
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MAX_PICKUP) }?.getFloat(FKEY_MAX_PICKUP, _maxPickupDistanceFlow.value)
                    ?.coerceIn(MIN_PICKUP_DISTANCE_KM, MAX_PICKUP_DISTANCE_KM) ?: _maxPickupDistanceFlow.value
            }
            val finalMaxPickupEnabled = if (!hasLocalUserFilterPref(context, FKEY_MAX_PICKUP_ENABLED)) {
                (data["isMaxPickupDistanceEnabled"] as? Boolean) ?: rawMaxPickupDistEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MAX_PICKUP_ENABLED) }?.getBoolean(FKEY_MAX_PICKUP_ENABLED, rawMaxPickupDistEnabled)
                    ?: rawMaxPickupDistEnabled
            }

            val rawMaxDrop = (data["maxDropDistance"] as? Number)?.toFloat()
            val finalMaxDrop = if (rawMaxDrop != null && !hasLocalUserFilterPref(context, FKEY_MAX_DROP)) {
                rawMaxDrop.coerceIn(1.0f, 50.0f)
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MAX_DROP) }?.getFloat(FKEY_MAX_DROP, current.maxDropDistance)
                    ?.coerceIn(1.0f, 50.0f) ?: current.maxDropDistance
            }
            val finalMaxDropEnabled = if (!hasLocalUserFilterPref(context, FKEY_MAX_DROP_ENABLED)) {
                (data["isMaxDropDistanceEnabled"] as? Boolean) ?: rawMaxDropDistEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MAX_DROP_ENABLED) }?.getBoolean(FKEY_MAX_DROP_ENABLED, rawMaxDropDistEnabled)
                    ?: rawMaxDropDistEnabled
            }

            val rawMinRate = (data["minPerKmRate"] as? Number)?.toFloat()
            val finalMinRate = if (rawMinRate != null && !hasLocalUserFilterPref(context, FKEY_MIN_RATE)) {
                rawMinRate.coerceIn(1.0f, 100.0f)
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MIN_RATE) }?.getFloat(FKEY_MIN_RATE, current.minPerKmRate)
                    ?.coerceIn(1.0f, 100.0f) ?: current.minPerKmRate
            }
            val finalMinRateEnabled = if (!hasLocalUserFilterPref(context, FKEY_MIN_RATE_ENABLED)) {
                (data["isMinPerKmRateEnabled"] as? Boolean) ?: rawMinPerKmRateEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_MIN_RATE_ENABLED) }?.getBoolean(FKEY_MIN_RATE_ENABLED, rawMinPerKmRateEnabled)
                    ?: rawMinPerKmRateEnabled
            }

            val finalClickDelay = if (data.containsKey("clickDelayMs") && !hasLocalUserFilterPref(context, FKEY_CLICK_DELAY_MS)) {
                (data["clickDelayMs"] as? Number)?.toLong()?.coerceAtLeast(100L) ?: current.clickDelayMs
            } else {
                fPrefs?.takeIf { it.contains(FKEY_CLICK_DELAY_MS) }?.getLong(FKEY_CLICK_DELAY_MS, current.clickDelayMs)
                    ?.coerceAtLeast(100L) ?: current.clickDelayMs
            }

            val finalBlacklistEnabled = if (data.containsKey("isDestinationBlacklistEnabled") && !hasLocalUserFilterPref(context, FKEY_BLACKLIST_ENABLED)) {
                (data["isDestinationBlacklistEnabled"] as? Boolean) ?: rawBlacklistEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_BLACKLIST_ENABLED) }?.getBoolean(FKEY_BLACKLIST_ENABLED, rawBlacklistEnabled)
                    ?: rawBlacklistEnabled
            }

            val hasCanonicalBlacklist = data.containsKey("blacklistedDestinations")
            val finalBlockedList = if (hasCanonicalBlacklist && !hasLocalUserFilterPref(context, FKEY_BLOCKED_LOCATIONS)) {
                val blockedLocationsList = (data["blacklistedDestinations"] as? List<*>)
                    ?.mapNotNull { it as? String }
                    ?: emptyList()
                blockedLocationsList
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinctBy { it.lowercase(Locale.ROOT) }
                    .sorted()
            } else if (hasLocalUserFilterPref(context, FKEY_BLOCKED_LOCATIONS) && fPrefs?.contains(FKEY_BLOCKED_LOCATIONS) == true) {
                parseBlockedLocationsString(fPrefs.getString(FKEY_BLOCKED_LOCATIONS, null))
            } else current.blockedLocations

            val finalOverlayEnabled = if (data.containsKey("isFloatingOverlayEnabled") &&
                !hasLocalUserFilterPref(context, FKEY_OVERLAY_ENABLED)
            ) {
                (data["isFloatingOverlayEnabled"] as? Boolean) ?: rawOverlayEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_OVERLAY_ENABLED) }?.getBoolean(FKEY_OVERLAY_ENABLED, rawOverlayEnabled)
                    ?: rawOverlayEnabled
            }

            val finalVoiceEnabled = if (data.containsKey("isVoiceAnnouncerEnabled") &&
                !hasLocalUserFilterPref(context, FKEY_VOICE_ENABLED)
            ) {
                (data["isVoiceAnnouncerEnabled"] as? Boolean) ?: rawVoiceEnabled
            } else {
                fPrefs?.takeIf { it.contains(FKEY_VOICE_ENABLED) }?.getBoolean(FKEY_VOICE_ENABLED, rawVoiceEnabled)
                    ?: rawVoiceEnabled
            }

            val finalAutoClickEnabled = if (serverAutoClick != null &&
                !hasLocalUserFilterPref(context, FKEY_AUTO_CLICK_ENABLED)
            ) {
                serverAutoClick
            } else {
                fPrefs?.takeIf { it.contains(FKEY_AUTO_CLICK_ENABLED) }?.getBoolean(FKEY_AUTO_CLICK_ENABLED, rawAutoClickEnabled)
                    ?: rawAutoClickEnabled
            }

            // Update all RAM properties & StateFlows atomically
            autoAcceptEnabled = finalAutoAccept
            minCurrencyThreshold = finalMinFare.toDouble()
            maxCurrencyThreshold = finalMaxFare.toDouble()

            rawMinFareEnabled = finalMinFareEnabled
            rawMaxFareEnabled = finalMaxFareEnabled
            rawMaxPickupDistEnabled = finalMaxPickupEnabled
            rawMaxDropDistEnabled = finalMaxDropEnabled
            rawMinPerKmRateEnabled = finalMinRateEnabled
            rawBlacklistEnabled = finalBlacklistEnabled
            rawVoiceEnabled = finalVoiceEnabled
            rawOverlayEnabled = finalOverlayEnabled
            rawAutoClickEnabled = finalAutoClickEnabled

            _minFareFlow.value = finalMinFare
            _maxFareFlow.value = finalMaxFare
            _maxPickupDistanceFlow.value = finalMaxPickup
            _activePassTypeFlow.value = passTypeVal
            val parsedPassTier = PassTier.fromId(passTypeVal)
            val isProPassType = parsedPassTier != null && parsedPassTier.isProPass
            val effectivePassExpiry = if (isProPassType) passExpiryVal else 0L
            _isFirestoreSyncedFlow.value = true
            _passExpiryTimestampFlow.value = effectivePassExpiry
            _isPassActiveFlow.value = isProPassType && passExpiryVal > LicenseManager.getCurrentServerTimeMs()
            _pointsBalanceFlow.value = pointsBalanceVal
            _unlockedFeaturesFlow.value = unlockedFeaturesVal
            _lockedFeaturesFlow.value = lockedFeaturesVal

            _settingsState.update { state ->
                state.copy(
                    minFare = finalMinFare,
                    maxFare = finalMaxFare,
                    maxPickupDistance = finalMaxPickup,
                    maxDropDistance = finalMaxDrop,
                    clickDelayMs = finalClickDelay,
                    minPerKmRate = finalMinRate,
                    blockedLocations = finalBlockedList,
                    activePassType = passTypeVal,
                    passExpiryTimestamp = effectivePassExpiry,
                    unlockedFeatures = unlockedFeaturesVal,
                    lockedFeatures = lockedFeaturesVal
                )
            }
            publishEffectiveSettings(context)
        }

        Log.i(
            TAG,
            "Firestore RAM sync: unlocked=${unlockedFeaturesVal.keys}, locked=$lockedFeaturesVal, pass=$passTypeVal, autoAccept=${_settingsState.value.isAutoAcceptEnabled}"
        )

        if (context != null) {
            mainHandler.post {
                syncOverlayService(context)
            }
        }
    }

    /**
     * Resets server entitlement/lock flows cleanly on sign-out or test reset.
     */
    private fun resetBusinessStateToRestrictedDefaults(context: Context?, clearUserFilterPrefs: Boolean = false) {
        if (clearUserFilterPrefs && context != null) {
            getUserFilterPrefs(context).edit().clear().apply()
        }
        synchronized(settingsLock) {
            autoAcceptEnabled = RESTRICTED_AUTO_ACCEPT_ENABLED
            minCurrencyThreshold = RESTRICTED_MIN_FARE.toDouble()
            maxCurrencyThreshold = DEFAULT_MAX_FARE.toDouble()

            rawMinFareEnabled = DEFAULT_MIN_FARE_ENABLED
            rawMaxFareEnabled = DEFAULT_MAX_FARE_ENABLED
            rawMaxPickupDistEnabled = DEFAULT_MAX_PICKUP_DIST_ENABLED
            rawMaxDropDistEnabled = DEFAULT_MAX_DROP_DIST_ENABLED
            rawMinPerKmRateEnabled = DEFAULT_MIN_PER_KM_RATE_ENABLED
            rawBlacklistEnabled = DEFAULT_DESTINATION_BLACKLIST_ENABLED
            rawVoiceEnabled = DEFAULT_VOICE_ANNOUNCER_ENABLED
            rawOverlayEnabled = DEFAULT_FLOATING_OVERLAY_ENABLED
            rawAutoClickEnabled = DEFAULT_AUTO_CLICK_ENABLED
            rawAutoRejectEnabled = DEFAULT_AUTO_REJECT_ENABLED
            rawOrderPriorityMode = DEFAULT_ORDER_PRIORITY_MODE
            rawAdaptiveClickEnabled = DEFAULT_ADAPTIVE_CLICK_ENABLED

            _minFareFlow.value = RESTRICTED_MIN_FARE
            _maxFareFlow.value = DEFAULT_MAX_FARE
            _maxPickupDistanceFlow.value = RESTRICTED_MAX_PICKUP_DISTANCE
            _activePassTypeFlow.value = null
            _passExpiryTimestampFlow.value = 0L
            _isPassActiveFlow.value = false
            _pointsBalanceFlow.value = 0L
            _unlockedFeaturesFlow.value = emptyMap()
            _lockedFeaturesFlow.value = emptySet()

            _settingsState.update { current ->
                current.copy(
                    minFare = RESTRICTED_MIN_FARE,
                    maxFare = DEFAULT_MAX_FARE,
                    maxPickupDistance = RESTRICTED_MAX_PICKUP_DISTANCE,
                    maxDropDistance = DEFAULT_MAX_DROP_DISTANCE,
                    clickDelayMs = DEFAULT_CLICK_DELAY_MS,
                    minPerKmRate = DEFAULT_MIN_PER_KM_RATE,
                    blockedLocations = emptyList(),
                    isAutoRejectEnabled = DEFAULT_AUTO_REJECT_ENABLED,
                    orderPriorityMode = DEFAULT_ORDER_PRIORITY_MODE,
                    isAdaptiveClickEnabled = DEFAULT_ADAPTIVE_CLICK_ENABLED,
                    activePassType = null,
                    passExpiryTimestamp = 0L,
                    unlockedFeatures = emptyMap(),
                    lockedFeatures = emptySet()
                )
            }
            publishEffectiveSettings(context)
        }

        if (context != null) {
            mainHandler.post {
                syncOverlayService(context)
            }
        }
    }

    @VisibleForTesting
    internal fun applyFirestoreSnapshotForTest(context: Context?, data: Map<String, Any?>?) {
        applyRawMapToRam(context, data, docExists = data != null)
    }

    @VisibleForTesting
    internal fun resetBusinessStateForTest(context: Context? = null) {
        stopUserConfigSnapshotListener()
        resetBusinessStateToRestrictedDefaults(context, clearUserFilterPrefs = true)
    }

    /**
     * Synchronizes RAM auth state with FirebaseUser and manages the Firestore snapshot listener.
     * User details and tokens are NEVER stored in SharedPreferences.
     */
    fun updateUserAuthFromFirebase(context: Context, user: FirebaseUser?) {
        val appCtx = context.applicationContext ?: context
        appContextRef = appCtx
        val previousUid = _userAuthState.value.uid

        if (user != null && user.uid.isNotBlank()) {
            val isAccountSwitch = !previousUid.isNullOrBlank() && previousUid != user.uid
            if (isAccountSwitch) {
                stopUserConfigSnapshotListener()
                clearUserCustomizationFlags(appCtx)
                resetBusinessStateToRestrictedDefaults(appCtx, clearUserFilterPrefs = true)
            }
            _userAuthState.value = UserAuthState(
                isLoggedIn = true,
                userEmail = user.email,
                userName = user.displayName,
                photoUrl = user.photoUrl?.toString(),
                uid = user.uid
            )
            startUserConfigSnapshotListener(appCtx, user.uid)
        } else {
            stopUserConfigSnapshotListener()
            _userAuthState.value = UserAuthState(
                isLoggedIn = false,
                userEmail = null,
                userName = null,
                photoUrl = null,
                uid = null
            )
            clearUserCustomizationFlags(appCtx)
            resetBusinessStateToRestrictedDefaults(appCtx, clearUserFilterPrefs = true)
        }
    }

    fun signOut(context: Context) {
        stopUserConfigSnapshotListener()
        try {
            if (FirebaseApp.getApps(context).isNotEmpty()) {
                FirebaseAuth.getInstance().signOut()
            }
        } catch (e: Exception) {
            Log.w(TAG, "Firebase sign out error: ${e.message}")
        }
        LicenseManager.onUserAuthChanged(null, null)
        updateUserAuthFromFirebase(context, null)
    }

    // --- Purely Local UI Preferences (Kept in SharedPreferences) ---

    fun isLanguageSelected(context: Context): Boolean {
        val prefs = getPrefs(context)
        return prefs.getBoolean(KEY_LANGUAGE_SELECTED, false) || prefs.contains(KEY_APP_LANGUAGE)
    }

    fun getAppLanguage(context: Context): String {
        val prefs = getPrefs(context)
        return prefs.getString(KEY_APP_LANGUAGE, prefs.getString(KEY_VOICE_LANGUAGE, DEFAULT_VOICE_LANGUAGE))
            ?: DEFAULT_VOICE_LANGUAGE
    }

    fun setAppLanguage(context: Context, languageCode: String) {
        val cleanCode = languageCode.trim().lowercase(Locale.ROOT)
        _isLanguageSelectedFlow.value = true
        _appLanguageFlow.value = cleanCode
        _settingsState.update { it.copy(voiceLanguage = cleanCode) }
        persistLocalUiPref(context, KEY_APP_LANGUAGE) {
            putBoolean(KEY_LANGUAGE_SELECTED, true)
            putString(KEY_APP_LANGUAGE, cleanCode)
            putString(KEY_VOICE_LANGUAGE, cleanCode)
        }
        try {
            TTSManager.setLanguage(context, cleanCode)
            TTSManager.applySettings(context)
            TTSManager.speakGreeting(context, cleanCode)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update TTS settings on language change: ${e.message}")
        }
    }

    fun getVoiceLanguage(context: Context): String {
        val prefs = getPrefs(context)
        val fallback = getAppLanguage(context)
        return prefs.getString(KEY_VOICE_LANGUAGE, fallback) ?: fallback
    }

    fun setVoiceLanguage(context: Context, language: String) {
        val cleanCode = language.trim().lowercase(Locale.ROOT).ifBlank { DEFAULT_VOICE_LANGUAGE }
        _settingsState.update { it.copy(voiceLanguage = cleanCode) }
        persistLocalUiPref(context, KEY_VOICE_LANGUAGE) {
            putString(KEY_VOICE_LANGUAGE, cleanCode)
        }
        try {
            TTSManager.setLanguage(context, cleanCode)
            TTSManager.applySettings(context)
            TTSManager.speakGreeting(context, cleanCode)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update TTS settings on voice language change: ${e.message}")
        }
    }

    fun isOnboardingCompleted(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_ONBOARDING_COMPLETED, false)
    }

    fun setOnboardingCompleted(context: Context, completed: Boolean) {
        _isOnboardingCompletedFlow.value = completed
        persistLocalUiPref(context, KEY_ONBOARDING_COMPLETED) {
            putBoolean(KEY_ONBOARDING_COMPLETED, completed)
        }
    }

    fun isHomeTutorialCompleted(context: Context): Boolean {
        return getPrefs(context).getBoolean(KEY_HOME_TUTORIAL_COMPLETED, false)
    }

    fun setHomeTutorialCompleted(context: Context, completed: Boolean) {
        _isHomeTutorialCompletedFlow.value = completed
        persistLocalUiPref(context, KEY_HOME_TUTORIAL_COMPLETED) {
            putBoolean(KEY_HOME_TUTORIAL_COMPLETED, completed)
        }
    }

    fun getSpeechRate(context: Context): Float {
        return getPrefs(context).getFloat(KEY_SPEECH_RATE, DEFAULT_SPEECH_RATE)
    }

    fun setSpeechRate(context: Context, rate: Float) {
        _settingsState.update { it.copy(speechRate = rate) }
        persistLocalUiPref(context, KEY_SPEECH_RATE) {
            putFloat(KEY_SPEECH_RATE, rate)
        }
    }

    fun getSpeechPitch(context: Context): Float {
        return getPrefs(context).getFloat(KEY_SPEECH_PITCH, DEFAULT_SPEECH_PITCH)
    }

    // --- Subscription & Pass Expiry Management (100% RAM-Only, Server-Driven, Read-Only) ---

    fun getPassExpiryTimestamp(context: Context? = null): Long {
        if (LicenseManager.isClockTamperingDetected(context) ||
            LicenseManager.isOfflineGracePeriodExpired(context) ||
            LicenseManager.isCurrentlyBanned()
        ) {
            return 0L
        }
        return when (val status = LicenseManager.accessStatus.value) {
            is AccessStatus.PassActive -> if (status.passTier.isProPass && status.remainingTimeMs > 0L) status.expiryTimestamp else 0L
            is AccessStatus.TrialActive -> if (status.remainingTimeMs > 0L) status.expiryTimestamp else 0L
            is AccessStatus.Expired -> 0L
            is AccessStatus.Loading -> _passExpiryTimestampFlow.value.takeIf {
                _isPassActiveFlow.value && it > LicenseManager.getCurrentServerTimeMs()
            } ?: 0L
        }
    }

    fun isPassActive(context: Context? = null): Boolean {
        if (LicenseManager.isClockTamperingDetected(context) ||
            LicenseManager.isOfflineGracePeriodExpired(context) ||
            LicenseManager.isCurrentlyBanned()
        ) {
            return false
        }
        return LicenseManager.isAccessGranted() ||
            (LicenseManager.accessStatus.value is AccessStatus.Loading &&
                _isPassActiveFlow.value &&
                _passExpiryTimestampFlow.value > LicenseManager.getCurrentServerTimeMs())
    }

    /**
     * Returns the active offline grace window in hours (`paidPassOfflineGraceHours` for active
     * paid pass drivers, or `2` hours for free/trial/unpaid states).
     */
    fun getEffectiveOfflineGraceHours(context: Context? = null): Int {
        return LicenseManager.getEffectiveOfflineGraceHours(context)
    }

    private fun showToast(context: Context?, msg: String) {
        val ctx = context ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        } else {
            mainHandler.post {
                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showFeatureLockedFeedback(context: Context?, featureId: String, label: String): Boolean {
        if (LicenseManager.isFeatureLockedByAdmin(featureId)) {
            Log.w(TAG, "Feature '$featureId' is locked by Admin.")
            showToast(context, "$label is locked by Admin")
            return false
        }
        if (!LicenseManager.isFeatureUnlocked(featureId)) {
            Log.w(TAG, "Feature '$featureId' requires Pro Pass or Points unlock.")
            showToast(context, "Unlock $label with Points or Pro Pass")
            return false
        }
        return true
    }

    // --- Synchronous In-Memory Business Rules Getters (<1ms RAM Lookup, ZERO Network/Disk) ---
    // Security: Every getter enforces server-authoritative LicenseManager lock/unlock status!

    fun isAutoAcceptEnabled(context: Context): Boolean {
        if (DeviceUtils.isRuntimeHookOrDebuggerDetected(context)) {
            Log.w(TAG, "isAutoAcceptEnabled: Runtime hooking/debugger detected! Auto-accept disabled.")
            return false
        }
        if (LicenseManager.isClockTamperingDetected(context)) {
            Log.w(TAG, "isAutoAcceptEnabled: Clock tampering detected! Auto-accept disabled.")
            return false
        }
        return LicenseManager.isServiceActive(context) &&
            !LicenseManager.isCurrentlyBanned() &&
            LicenseManager.hasAnyAutoAcceptCapability() &&
            autoAcceptEnabled
    }

    fun setAutoAcceptEnabled(context: Context, enabled: Boolean) {
        if (enabled) {
            if (DeviceUtils.isRuntimeHookOrDebuggerDetected(context) || LicenseManager.isClockTamperingDetected(context)) {
                showToast(context, "Security check failed")
                return
            }
            if (!LicenseManager.isServiceActive(context) || LicenseManager.isCurrentlyBanned()) {
                showToast(context, "Service offline or account restricted by Admin")
                return
            }
            if (!LicenseManager.hasAnyAutoAcceptCapability()) {
                val msg = if (LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)) {
                    "Auto-Accept is locked by Admin"
                } else {
                    "Verifying account status, please wait..."
                }
                showToast(context, msg)
                return
            }
        }
        var alsoPersistedAutoClick = false
        synchronized(settingsLock) {
            autoAcceptEnabled = enabled
            // When enabling Master Auto-Accept while not in Voice-Only mode, activate standard Auto-Click
            // so Free Mode (1–2s) and Pro Mode (300–700ms) work immediately from the Master Switch.
            if (enabled &&
                !rawAutoClickEnabled &&
                !isVoiceAnnouncerEnabled(context) &&
                !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)
            ) {
                rawAutoClickEnabled = true
                alsoPersistedAutoClick = true
            }
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_AUTO_ACCEPT) { putBoolean(FKEY_AUTO_ACCEPT, enabled) }
        if (alsoPersistedAutoClick) {
            persistUserFilterPref(context, FKEY_AUTO_CLICK_ENABLED) { putBoolean(FKEY_AUTO_CLICK_ENABLED, true) }
        }
        syncOverlayService(context)
    }

    fun isVoiceAnnouncerEnabled(context: Context): Boolean =
        rawVoiceEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE)

    fun setVoiceAnnouncerEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.TTS_VOICE, "Voice Announcements")) return
        synchronized(settingsLock) {
            rawVoiceEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_VOICE_ENABLED) { putBoolean(FKEY_VOICE_ENABLED, enabled) }
    }

    fun isMinFareEnabled(context: Context): Boolean =
        rawMinFareEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE)

    fun setMinFareEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.MIN_FARE, "Minimum Fare Filter")) return
        synchronized(settingsLock) {
            rawMinFareEnabled = enabled
            if (!isBatchApplyingPreset && enabled && rawMaxFareEnabled && _minFareFlow.value > _maxFareFlow.value) {
                val clampedMin = validateMinFare(_minFareFlow.value, _maxFareFlow.value)
                minCurrencyThreshold = clampedMin.toDouble()
                _minFareFlow.value = clampedMin
                _settingsState.update { it.copy(minFare = clampedMin) }
                persistUserFilterPref(context, FKEY_MIN_FARE) { putFloat(FKEY_MIN_FARE, clampedMin) }
            }
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_MIN_FARE_ENABLED) { putBoolean(FKEY_MIN_FARE_ENABLED, enabled) }
    }

    fun isMaxFareEnabled(context: Context): Boolean =
        rawMaxFareEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)

    fun setMaxFareEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.MAX_FARE, "Maximum Fare Filter")) return
        synchronized(settingsLock) {
            rawMaxFareEnabled = enabled
            if (!isBatchApplyingPreset && enabled && rawMinFareEnabled && _maxFareFlow.value < _minFareFlow.value) {
                val clampedMax = validateMaxFare(_maxFareFlow.value, _minFareFlow.value)
                maxCurrencyThreshold = clampedMax.toDouble()
                _maxFareFlow.value = clampedMax
                _settingsState.update { it.copy(maxFare = clampedMax) }
                persistUserFilterPref(context, FKEY_MAX_FARE) { putFloat(FKEY_MAX_FARE, clampedMax) }
            }
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_MAX_FARE_ENABLED) { putBoolean(FKEY_MAX_FARE_ENABLED, enabled) }
    }

    fun isMaxPickupDistanceEnabled(context: Context): Boolean =
        rawMaxPickupDistEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE)

    fun setMaxPickupDistanceEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.MAX_PICKUP_DISTANCE, "Pickup Distance Filter")) return
        synchronized(settingsLock) {
            rawMaxPickupDistEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_MAX_PICKUP_ENABLED) { putBoolean(FKEY_MAX_PICKUP_ENABLED, enabled) }
    }

    fun isMaxDropDistanceEnabled(context: Context): Boolean =
        rawMaxDropDistEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)

    fun setMaxDropDistanceEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.MAX_DROP_DISTANCE, "Drop Distance Filter")) return
        synchronized(settingsLock) {
            rawMaxDropDistEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_MAX_DROP_ENABLED) { putBoolean(FKEY_MAX_DROP_ENABLED, enabled) }
    }

    fun getMaxDropDistance(context: Context): Float = _settingsState.value.maxDropDistance

    fun setMaxDropDistance(context: Context, value: Float) {
        if (!showFeatureLockedFeedback(context, FeatureIds.MAX_DROP_DISTANCE, "Drop Distance Filter")) return
        val clamped = value.coerceIn(1.0f, 50.0f)
        _settingsState.update { it.copy(maxDropDistance = clamped) }
        persistUserFilterPref(context, FKEY_MAX_DROP) { putFloat(FKEY_MAX_DROP, clamped) }
    }

    fun isMinPerKmRateEnabled(context: Context): Boolean =
        rawMinPerKmRateEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)

    fun setMinPerKmRateEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.MIN_PER_KM_RATE, "Minimum Per-KM Filter")) return
        synchronized(settingsLock) {
            rawMinPerKmRateEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_MIN_RATE_ENABLED) { putBoolean(FKEY_MIN_RATE_ENABLED, enabled) }
    }

    fun getMinPerKmRate(context: Context): Float = _settingsState.value.minPerKmRate

    fun setMinPerKmRate(context: Context, rate: Float) {
        if (!showFeatureLockedFeedback(context, FeatureIds.MIN_PER_KM_RATE, "Minimum Per-KM Filter")) return
        val clamped = rate.coerceIn(1.0f, 100.0f)
        _settingsState.update { it.copy(minPerKmRate = clamped) }
        persistUserFilterPref(context, FKEY_MIN_RATE) { putFloat(FKEY_MIN_RATE, clamped) }
    }

    fun isDestinationBlacklistEnabled(context: Context): Boolean =
        rawBlacklistEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST)

    fun setDestinationBlacklistEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.DESTINATION_BLACKLIST, "Destination Blacklist")) return
        synchronized(settingsLock) {
            rawBlacklistEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_BLACKLIST_ENABLED) { putBoolean(FKEY_BLACKLIST_ENABLED, enabled) }
    }

    fun getBlockedLocations(context: Context): List<String> = _settingsState.value.blockedLocations

    fun setBlockedLocations(context: Context, locations: List<String>) {
        if (!showFeatureLockedFeedback(context, FeatureIds.DESTINATION_BLACKLIST, "Destination Blacklist")) return
        val cleanList = locations.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
        _settingsState.update { it.copy(blockedLocations = cleanList) }
        persistUserFilterPref(context, FKEY_BLOCKED_LOCATIONS) {
            putString(FKEY_BLOCKED_LOCATIONS, cleanList.joinToString("|"))
        }
    }

    fun addBlockedLocation(context: Context, location: String) {
        if (!showFeatureLockedFeedback(context, FeatureIds.DESTINATION_BLACKLIST, "Destination Blacklist")) return
        val clean = location.trim()
        if (clean.isEmpty()) return
        val updated = (_settingsState.value.blockedLocations + clean).distinct().sorted()
        setBlockedLocations(context, updated)
    }

    fun removeBlockedLocation(context: Context, location: String) {
        if (!showFeatureLockedFeedback(context, FeatureIds.DESTINATION_BLACKLIST, "Destination Blacklist")) return
        val updated = _settingsState.value.blockedLocations.filterNot { it.equals(location.trim(), ignoreCase = true) }
        setBlockedLocations(context, updated)
    }

    fun isFloatingOverlayEnabled(context: Context): Boolean =
        rawOverlayEnabled && LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY)

    fun setFloatingOverlayEnabled(context: Context, enabled: Boolean) {
        if (enabled && !showFeatureLockedFeedback(context, FeatureIds.FLOATING_OVERLAY, "Floating Overlay")) return
        synchronized(settingsLock) {
            rawOverlayEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_OVERLAY_ENABLED) { putBoolean(FKEY_OVERLAY_ENABLED, enabled) }
        syncOverlayService(context)
    }

    fun isAutoClickEnabled(context: Context): Boolean =
        LicenseManager.isServiceActive(context) &&
            !LicenseManager.isCurrentlyBanned() &&
            !LicenseManager.isClockTamperingDetected(context) &&
            !DeviceUtils.isRuntimeHookOrDebuggerDetected(context) &&
            LicenseManager.hasAnyAutoAcceptCapability() &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK) &&
            rawAutoClickEnabled

    fun setAutoClickEnabled(context: Context, enabled: Boolean) {
        if (enabled) {
            if (DeviceUtils.isRuntimeHookOrDebuggerDetected(context) || LicenseManager.isClockTamperingDetected(context)) {
                showToast(context, "Security check failed")
                return
            }
            if (LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)) {
                showToast(context, "Auto-Click is locked by Admin")
                return
            }
            if (!LicenseManager.hasAnyAutoAcceptCapability()) {
                showToast(context, "Service offline or account restricted by Admin")
                return
            }
        }
        synchronized(settingsLock) {
            rawAutoClickEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_AUTO_CLICK_ENABLED) { putBoolean(FKEY_AUTO_CLICK_ENABLED, enabled) }
    }

    fun toggleAutoClick(context: Context): Boolean {
        val next = !isAutoClickEnabled(context)
        setAutoClickEnabled(context, next)
        return isAutoClickEnabled(context)
    }

    fun isAutoRejectEnabled(context: Context? = appContextRef): Boolean = rawAutoRejectEnabled

    fun setAutoRejectEnabled(context: Context, enabled: Boolean) {
        synchronized(settingsLock) {
            rawAutoRejectEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_AUTO_REJECT_ENABLED) { putBoolean(FKEY_AUTO_REJECT_ENABLED, enabled) }
    }

    fun getOrderPriorityMode(context: Context? = appContextRef): OrderPriorityMode = rawOrderPriorityMode

    fun setOrderPriorityMode(context: Context, mode: OrderPriorityMode) {
        synchronized(settingsLock) {
            rawOrderPriorityMode = mode
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_ORDER_PRIORITY_MODE) { putString(FKEY_ORDER_PRIORITY_MODE, mode.name) }
    }

    fun isAdaptiveClickEnabled(context: Context? = appContextRef): Boolean = rawAdaptiveClickEnabled

    fun setAdaptiveClickEnabled(context: Context, enabled: Boolean) {
        synchronized(settingsLock) {
            rawAdaptiveClickEnabled = enabled
            publishEffectiveSettings(context)
        }
        persistUserFilterPref(context, FKEY_ADAPTIVE_CLICK_ENABLED) { putBoolean(FKEY_ADAPTIVE_CLICK_ENABLED, enabled) }
    }

    fun setClickDelayMs(context: Context, delayMs: Long) {
        val clamped = delayMs.coerceIn(300L, 2000L)
        synchronized(settingsLock) {
            _settingsState.update { it.copy(clickDelayMs = clamped) }
        }
        persistUserFilterPref(context, FKEY_CLICK_DELAY_MS) { putLong(FKEY_CLICK_DELAY_MS, clamped) }
        SmartOptimizationEngine.refreshRecommendations(_settingsState.value)
    }

    fun hasActiveEvaluationFilter(context: Context): Boolean {
        return isMinFareEnabled(context) ||
            isMaxFareEnabled(context) ||
            isMaxPickupDistanceEnabled(context) ||
            isMaxDropDistanceEnabled(context) ||
            isMinPerKmRateEnabled(context) ||
            isDestinationBlacklistEnabled(context)
    }

    // --- Last Accepted Fare Communication ---
    const val KEY_LAST_ACCEPTED_FARE = "key_last_accepted_fare"

    fun getLastAcceptedFare(context: Context? = null): Double? {
        val inMemory = _lastAcceptedFareFlow.value
        if (inMemory != null && inMemory > 0) return inMemory
        if (context != null) {
            val saved = runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getFloat(KEY_LAST_ACCEPTED_FARE, -1f)
            }.getOrDefault(-1f)
            if (saved > 0) {
                _lastAcceptedFareFlow.value = saved.toDouble()
                return saved.toDouble()
            }
        }
        return inMemory
    }

    fun updateLastAcceptedFare(context: Context, fare: Double) {
        if (fare <= 0.0 || _lastAcceptedFareFlow.value == fare) return
        _lastAcceptedFareFlow.value = fare
        _settingsState.update { it.copy(lastAcceptedFare = fare) }
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putFloat(KEY_LAST_ACCEPTED_FARE, fare.toFloat())
                .apply()
        }
    }

    const val KEY_THEME_MODE = "key_app_theme_mode"

    fun getThemeMode(context: Context? = null): String {
        if (context != null) {
            val saved = runCatching {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .getString(KEY_THEME_MODE, null)
            }.getOrNull()
            if (!saved.isNullOrBlank()) {
                _themeModeFlow.value = saved
                return saved
            }
        }
        return _themeModeFlow.value
    }

    fun setThemeMode(context: Context, modeId: String) {
        if (_themeModeFlow.value == modeId) return
        _themeModeFlow.value = modeId
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_THEME_MODE, modeId)
                .apply()
        }
    }

    /**
     * Synchronizes FloatingOverlayService lifecycle with RAM settings, locks, & overlay permission.
     */
    fun syncOverlayService(context: Context) {
        val masterOn = isAutoAcceptEnabled(context)
        val overlayOn = isFloatingOverlayEnabled(context)
        val canDraw = PermissionUtils.canDrawOverlays(context)

        if (masterOn && overlayOn && canDraw) {
            FloatingOverlayService.start(context)
        } else {
            FloatingOverlayService.stop(context)
        }
    }

    fun getRequiredFeaturesForPreset(presetName: String): Set<String> {
        return when (presetName.trim().lowercase(Locale.ROOT)) {
            "peak" -> setOf(
                FeatureIds.MIN_FARE,
                FeatureIds.MAX_PICKUP_DISTANCE,
                FeatureIds.MAX_DROP_DISTANCE,
                FeatureIds.MIN_PER_KM_RATE
            )
            "short" -> setOf(
                FeatureIds.MIN_FARE,
                FeatureIds.MAX_FARE,
                FeatureIds.MAX_PICKUP_DISTANCE,
                FeatureIds.MAX_DROP_DISTANCE
            )
            "high" -> setOf(
                FeatureIds.MIN_FARE,
                FeatureIds.MAX_PICKUP_DISTANCE,
                FeatureIds.MIN_PER_KM_RATE
            )
            else -> setOf(
                FeatureIds.MIN_FARE,
                FeatureIds.MAX_FARE,
                FeatureIds.MAX_PICKUP_DISTANCE,
                FeatureIds.MAX_DROP_DISTANCE,
                FeatureIds.MIN_PER_KM_RATE
            )
        }
    }

    fun getMissingFeaturesForPreset(presetName: String): List<String> {
        return getRequiredFeaturesForPreset(presetName).filterNot { LicenseManager.isFeatureUnlocked(it) }
    }

    fun applyPreset(context: Context, presetName: String): Boolean {
        val required = getRequiredFeaturesForPreset(presetName)
        val missing = required.filterNot { LicenseManager.isFeatureUnlocked(it) }
        if (missing.isNotEmpty()) {
            val adminBlocked = missing.filter { LicenseManager.isFeatureLockedByAdmin(it) }
            val msg = if (adminBlocked.isNotEmpty()) {
                "Some preset filters are locked by Admin"
            } else {
                "Unlock all required filters (${missing.size} remaining) or activate Pro Pass to apply preset"
            }
            showToast(context, msg)
            return false
        }

        synchronized(settingsLock) {
            isBatchApplyingPreset = true
            try {
                when (presetName.trim().lowercase(Locale.ROOT)) {
                    "peak" -> {
                        setMinFareEnabled(context, true)
                        setMinFare(context, 100f)
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)) setMaxFareEnabled(context, false)
                        setMaxPickupDistanceEnabled(context, true)
                        setMaxPickupDistance(context, 1.5f)
                        setMaxDropDistanceEnabled(context, true)
                        setMaxDropDistance(context, 8.0f)
                        setMinPerKmRateEnabled(context, true)
                        setMinPerKmRate(context, 12.0f)
                    }
                    "short" -> {
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)) setMinPerKmRateEnabled(context, false)
                        setMinFare(context, 40f)
                        setMaxFare(context, 250f)
                        setMinFareEnabled(context, true)
                        setMaxFareEnabled(context, true)
                        setMaxPickupDistanceEnabled(context, true)
                        setMaxPickupDistance(context, 1.0f)
                        setMaxDropDistanceEnabled(context, true)
                        setMaxDropDistance(context, 4.0f)
                    }
                    "high" -> {
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)) setMaxFareEnabled(context, false)
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)) setMaxDropDistanceEnabled(context, false)
                        setMinFareEnabled(context, true)
                        setMinFare(context, 150f)
                        setMaxPickupDistanceEnabled(context, true)
                        setMaxPickupDistance(context, 3.0f)
                        setMinPerKmRateEnabled(context, true)
                        setMinPerKmRate(context, 15.0f)
                    }
                    else -> { // "default"
                        setMinFare(context, DEFAULT_MIN_FARE)
                        setMaxFare(context, DEFAULT_MAX_FARE)
                        setMinFareEnabled(context, true)
                        setMaxFareEnabled(context, false)
                        setMaxPickupDistanceEnabled(context, true)
                        setMaxPickupDistance(context, DEFAULT_MAX_PICKUP_DISTANCE)
                        setMaxDropDistanceEnabled(context, false)
                        setMaxDropDistance(context, DEFAULT_MAX_DROP_DISTANCE)
                        setMinPerKmRateEnabled(context, false)
                        setMinPerKmRate(context, DEFAULT_MIN_PER_KM_RATE)
                    }
                }
            } finally {
                isBatchApplyingPreset = false
            }
        }
        return true
    }

    enum class SmartMode {
        SAFE,
        ZYADA_KAMAI,
        CUSTOM
    }

    data class SmartModeApplyResult(
        val appliedCount: Int,
        val missingFeatureIds: List<String>
    ) {
        val isFullyApplied: Boolean get() = missingFeatureIds.isEmpty()
    }

    /**
     * Detects whether the user's current filter configuration matches Safe Mode,
     * Zyada Kamai, or Custom (automatically triggered by any manual slider/toggle edit).
     */
    fun detectActiveSmartMode(state: SettingsState): SmartMode {
        val matchesSafe = state.isMinFareEnabled &&
            kotlin.math.abs(state.minFare - 50f) < 0.1f &&
            state.isMaxFareEnabled &&
            kotlin.math.abs(state.maxFare - 500f) < 0.1f &&
            state.isMaxPickupDistanceEnabled &&
            kotlin.math.abs(state.maxPickupDistance - 2.5f) < 0.05f &&
            state.isMaxDropDistanceEnabled &&
            kotlin.math.abs(state.maxDropDistance - 15.0f) < 0.1f &&
            state.isMinPerKmRateEnabled &&
            kotlin.math.abs(state.minPerKmRate - 10.0f) < 0.1f &&
            !state.isDestinationBlacklistEnabled
        if (matchesSafe) return SmartMode.SAFE

        val matchesZyadaKamai = state.isMinFareEnabled &&
            kotlin.math.abs(state.minFare - 80f) < 0.1f &&
            !state.isMaxFareEnabled &&
            state.isMaxPickupDistanceEnabled &&
            kotlin.math.abs(state.maxPickupDistance - 2.0f) < 0.05f &&
            state.isMaxDropDistanceEnabled &&
            kotlin.math.abs(state.maxDropDistance - 20.0f) < 0.1f &&
            state.isMinPerKmRateEnabled &&
            kotlin.math.abs(state.minPerKmRate - 14.0f) < 0.1f &&
            !state.isDestinationBlacklistEnabled
        if (matchesZyadaKamai) return SmartMode.ZYADA_KAMAI

        return SmartMode.CUSTOM
    }

    /**
     * Applies "Safe Mode" or "Zyada Kamai" defaults to all unlocked filters without
     * bypassing LicenseManager gating. Returns applied filter count + any locked IDs.
     */
    fun applySmartMode(context: Context, mode: SmartMode): SmartModeApplyResult {
        if (mode == SmartMode.CUSTOM) {
            return SmartModeApplyResult(appliedCount = 0, missingFeatureIds = emptyList())
        }

        val coreFeatures = listOf(
            FeatureIds.MIN_FARE,
            FeatureIds.MAX_FARE,
            FeatureIds.MAX_PICKUP_DISTANCE,
            FeatureIds.MAX_DROP_DISTANCE,
            FeatureIds.MIN_PER_KM_RATE
        )
        val missing = coreFeatures.filterNot { LicenseManager.isFeatureUnlocked(it) }
        var appliedCount = 0

        synchronized(settingsLock) {
            isBatchApplyingPreset = true
            try {
                when (mode) {
                    SmartMode.SAFE -> {
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE)) {
                            setMinFare(context, 50f, bypassCrossClamping = true)
                            setMinFareEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)) {
                            setMaxFare(context, 500f, bypassCrossClamping = true)
                            setMaxFareEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE)) {
                            setMaxPickupDistance(context, 2.5f)
                            setMaxPickupDistanceEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)) {
                            setMaxDropDistance(context, 15.0f)
                            setMaxDropDistanceEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)) {
                            setMinPerKmRate(context, 10.0f)
                            setMinPerKmRateEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST)) {
                            setDestinationBlacklistEnabled(context, false)
                        }
                    }
                    SmartMode.ZYADA_KAMAI -> {
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE)) {
                            setMinFare(context, 80f, bypassCrossClamping = true)
                            setMinFareEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)) {
                            setMaxFareEnabled(context, false)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE)) {
                            setMaxPickupDistance(context, 2.0f)
                            setMaxPickupDistanceEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)) {
                            setMaxDropDistance(context, 20.0f)
                            setMaxDropDistanceEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)) {
                            setMinPerKmRate(context, 14.0f)
                            setMinPerKmRateEnabled(context, true)
                            appliedCount++
                        }
                        if (LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST)) {
                            setDestinationBlacklistEnabled(context, false)
                        }
                    }
                    SmartMode.CUSTOM -> Unit
                }
            } finally {
                isBatchApplyingPreset = false
            }
        }

        return SmartModeApplyResult(appliedCount = appliedCount, missingFeatureIds = missing)
    }

    /**
     * Resets all unlocked filters back to Safe Default beginner settings while
     * strictly respecting LicenseManager unlocks and admin locks.
     */
    fun resetAllFiltersToSafeDefault(context: Context): Int {
        var resetCount = 0
        synchronized(settingsLock) {
            isBatchApplyingPreset = true
            try {
                if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_FARE)) {
                    setMinFare(context, DEFAULT_MIN_FARE, bypassCrossClamping = true)
                    setMinFareEnabled(context, true)
                    resetCount++
                }
                if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_FARE)) {
                    setMaxFare(context, DEFAULT_MAX_FARE, bypassCrossClamping = true)
                    setMaxFareEnabled(context, true)
                    resetCount++
                }
                if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_PICKUP_DISTANCE)) {
                    setMaxPickupDistance(context, 2.5f)
                    setMaxPickupDistanceEnabled(context, true)
                    resetCount++
                }
                if (LicenseManager.isFeatureUnlocked(FeatureIds.MAX_DROP_DISTANCE)) {
                    setMaxDropDistance(context, 15.0f)
                    setMaxDropDistanceEnabled(context, true)
                    resetCount++
                }
                if (LicenseManager.isFeatureUnlocked(FeatureIds.MIN_PER_KM_RATE)) {
                    setMinPerKmRate(context, DEFAULT_MIN_PER_KM_RATE)
                    setMinPerKmRateEnabled(context, true)
                    resetCount++
                }
                if (LicenseManager.isFeatureUnlocked(FeatureIds.DESTINATION_BLACKLIST)) {
                    setDestinationBlacklistEnabled(context, false)
                }
                if (!LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK) && LicenseManager.hasAnyAutoAcceptCapability()) {
                    setAutoClickEnabled(context, true)
                }
            } finally {
                isBatchApplyingPreset = false
            }
        }
        return resetCount
    }

    /**
     * Builds a 1-2 sentence plain-language summary ("Iska Matlab Kya Hai?") explaining
     * the combined effect of all currently active filters.
     */
    fun buildPlainLanguageFilterSummary(
        state: SettingsState,
        lang: String = state.voiceLanguage
    ): String {
        val cleanLang = lang.trim().lowercase(Locale.ROOT)
        fun fmtKm(km: Float): String {
            return if (km % 1.0f == 0.0f) km.toInt().toString() else String.format(Locale.US, "%.1f", km)
        }

        val isEnglish = cleanLang == "en"
        val isHindiDevanagari = cleanLang == "hi"
        val isGujarati = cleanLang == "gu"
        val isMarathi = cleanLang == "mr"

        val skipParts = mutableListOf<String>()
        if (state.isMinFareEnabled) {
            val min = state.minFare.toInt()
            skipParts += when {
                isEnglish -> "below ₹$min"
                isHindiDevanagari -> "₹$min से कम"
                isGujarati -> "₹$min થી ઓછું"
                isMarathi -> "₹$min पेक्षा कमी"
                else -> "₹$min se kam"
            }
        }
        if (state.isMaxFareEnabled) {
            val max = state.maxFare.toInt()
            skipParts += when {
                isEnglish -> "above ₹$max"
                isHindiDevanagari -> "₹$max से ज़्यादा"
                isGujarati -> "₹$max થી વધુ"
                isMarathi -> "₹$max पेक्षा जास्त"
                else -> "₹$max se zyada"
            }
        }
        if (state.isMaxPickupDistanceEnabled) {
            val p = fmtKm(state.maxPickupDistance)
            skipParts += when {
                isEnglish -> "pickup over $p km"
                isHindiDevanagari -> "$p km से दूर पिकअप"
                isGujarati -> "$p km થી દૂર પિકઅપ"
                isMarathi -> "$p km पेक्षा लांब पिकअप"
                else -> "$p km se door pickup"
            }
        }
        if (state.isMaxDropDistanceEnabled) {
            val d = fmtKm(state.maxDropDistance)
            skipParts += when {
                isEnglish -> "drop over $d km"
                isHindiDevanagari -> "$d km से लंबा ड्रॉप"
                isGujarati -> "$d km થી લાંબો ડ્રોપ"
                isMarathi -> "$d km पेक्षा लांब ड्रॉप"
                else -> "$d km se lamba drop"
            }
        }
        if (state.isMinPerKmRateEnabled) {
            val r = state.minPerKmRate.toInt()
            skipParts += when {
                isEnglish -> "under ₹$r/km"
                isHindiDevanagari -> "₹$r/km से कम रेट"
                isGujarati -> "₹$r/km થી ઓછો દર"
                isMarathi -> "₹$r/km पेक्षा कमी दर"
                else -> "₹$r/km se kam rate"
            }
        }
        if (state.isDestinationBlacklistEnabled && state.blockedLocations.isNotEmpty()) {
            val sampleAreas = state.blockedLocations.take(2).joinToString(", ")
            skipParts += when {
                isEnglish -> "blocked areas ($sampleAreas)"
                isHindiDevanagari -> "बंद इलाके ($sampleAreas)"
                isGujarati -> "બંધ વિસ્તાર ($sampleAreas)"
                isMarathi -> "बंद ठिकाणे ($sampleAreas)"
                else -> "band jagah ($sampleAreas)"
            }
        }

        if (skipParts.isEmpty()) {
            return when {
                isEnglish -> "No ride filter is ON right now — every incoming ride passes, and ${if (state.isAutoClickEnabled) "auto-accepts" else "only speaks voice alerts"}."
                isHindiDevanagari -> "अभी कोई फ़िल्टर चालू नहीं है — हर आने वाली राइड पर ${if (state.isAutoClickEnabled) "ऑटो-एक्सेप्ट काम करेगा" else "सिर्फ आवाज़ में अलर्ट मिलेगा"}।"
                isGujarati -> "અત્યારે કોઈ ફિલ્ટર ચાલુ નથી — દરેક રાઇડ પર ${if (state.isAutoClickEnabled) "ઓટો-એક્સેપ્ટ ચાલશે" else "ફક્ત અવાજથી માહિતી મળશે"}."
                isMarathi -> "सध्या कोणताही फिल्टर चालू नाही — प्रत्येक राइडवर ${if (state.isAutoClickEnabled) "ऑटो-एक्सेप्ट चालेल" else "फक्त आवाजात माहिती मिळेल"}."
                else -> "Abhi koi filter ON nahi hai — aane wali har ride par ${if (state.isAutoClickEnabled) "apne aap accept chalega" else "sirf aawaz me alert milega"}."
            }
        }

        val joined = when (skipParts.size) {
            1 -> skipParts[0]
            2 -> when {
                isEnglish -> "${skipParts[0]} and ${skipParts[1]}"
                isHindiDevanagari -> "${skipParts[0]} और ${skipParts[1]}"
                isGujarati -> "${skipParts[0]} અને ${skipParts[1]}"
                isMarathi -> "${skipParts[0]} आणि ${skipParts[1]}"
                else -> "${skipParts[0]} aur ${skipParts[1]}"
            }
            else -> {
                val init = skipParts.dropLast(1).joinToString(", ")
                val conj = when {
                    isEnglish -> "and"
                    isHindiDevanagari -> "और"
                    isGujarati -> "અને"
                    isMarathi -> "आणि"
                    else -> "aur"
                }
                "$init, $conj ${skipParts.last()}"
            }
        }

        return when {
            isEnglish -> "Rides $joined will be skipped automatically. Good rides will be ${if (state.isAutoClickEnabled) "accepted automatically" else "announced by voice only"}."
            isHindiDevanagari -> "$joined वाली राइड अपने आप स्किप होगी। सही राइड ${if (state.isAutoClickEnabled) "अपने आप एक्सेप्ट होगी" else "सिर्फ आवाज़ में सुनाई देगी"}।"
            isGujarati -> "$joined વાળી રાઇડ આપોઆપ સ્કિપ થશે. સારી રાઇડ ${if (state.isAutoClickEnabled) "આપોઆપ સ્વીકારાશે" else "ફક્ત અવાજમાં સંભળાશે"}."
            isMarathi -> "$joined असलेली राइड आपोआप स्किप होईल. चांगली राइड ${if (state.isAutoClickEnabled) "आपोआप स्वीकारली जाईल" else "फक्त आवाजात ऐकू येईल"}."
            else -> "$joined wali ride apne aap skip hogi. Sahi ride ${if (state.isAutoClickEnabled) "apne aap accept hogi" else "sirf aawaz me batayega"}."
        }
    }

    // --- Fare Range Validation Functions ---

    fun isValidMinFare(candidateMin: Float, currentMax: Float = _maxFareFlow.value): Boolean {
        return candidateMin in MIN_FARE_RANGE_START..MIN_FARE_RANGE_END &&
            (!rawMaxFareEnabled || candidateMin <= currentMax)
    }

    fun isValidMaxFare(candidateMax: Float, currentMin: Float = _minFareFlow.value): Boolean {
        return candidateMax in MAX_FARE_RANGE_START..MAX_FARE_RANGE_END &&
            (!rawMinFareEnabled || candidateMax >= currentMin)
    }

    fun validateMinFare(
        value: Float,
        currentMax: Float = _maxFareFlow.value,
        bypassCrossClamping: Boolean = false
    ): Float {
        val clamped = value.coerceIn(MIN_FARE_RANGE_START, MIN_FARE_RANGE_END)
        return if (!isBatchApplyingPreset && !bypassCrossClamping && rawMaxFareEnabled && clamped > currentMax) {
            currentMax.coerceAtLeast(MIN_FARE_RANGE_START)
        } else {
            clamped
        }
    }

    fun validateMaxFare(
        value: Float,
        currentMin: Float = _minFareFlow.value,
        bypassCrossClamping: Boolean = false
    ): Float {
        val clamped = value.coerceIn(MAX_FARE_RANGE_START, MAX_FARE_RANGE_END)
        return if (!isBatchApplyingPreset && !bypassCrossClamping && rawMinFareEnabled && clamped < currentMin) {
            currentMin.coerceAtMost(MAX_FARE_RANGE_END)
        } else {
            clamped
        }
    }

    fun getMinFare(context: Context): Float = _minFareFlow.value

    fun setMinFare(context: Context, value: Float, bypassCrossClamping: Boolean = false) {
        if (!showFeatureLockedFeedback(context, FeatureIds.MIN_FARE, "Minimum Fare Filter")) return
        synchronized(settingsLock) {
            val clamped = validateMinFare(value, bypassCrossClamping = bypassCrossClamping)
            minCurrencyThreshold = clamped.toDouble()
            _minFareFlow.value = clamped
            _settingsState.update { it.copy(minFare = clamped) }
            persistUserFilterPref(context, FKEY_MIN_FARE) { putFloat(FKEY_MIN_FARE, clamped) }
        }
    }

    fun getMaxFare(context: Context): Float = _maxFareFlow.value

    fun setMaxFare(context: Context, value: Float, bypassCrossClamping: Boolean = false) {
        if (!showFeatureLockedFeedback(context, FeatureIds.MAX_FARE, "Maximum Fare Filter")) return
        synchronized(settingsLock) {
            val clamped = validateMaxFare(value, bypassCrossClamping = bypassCrossClamping)
            maxCurrencyThreshold = clamped.toDouble()
            _maxFareFlow.value = clamped
            _settingsState.update { it.copy(maxFare = clamped) }
            persistUserFilterPref(context, FKEY_MAX_FARE) { putFloat(FKEY_MAX_FARE, clamped) }
        }
    }

    fun getMaxPickupDistance(context: Context): Float = _settingsState.value.maxPickupDistance

    fun setMaxPickupDistance(context: Context, value: Float) {
        if (!showFeatureLockedFeedback(context, FeatureIds.MAX_PICKUP_DISTANCE, "Pickup Distance Filter")) return
        val clamped = value.coerceIn(MIN_PICKUP_DISTANCE_KM, MAX_PICKUP_DISTANCE_KM)
        synchronized(settingsLock) {
            _maxPickupDistanceFlow.value = clamped
            _settingsState.update { it.copy(maxPickupDistance = clamped) }
        }
        persistUserFilterPref(context, FKEY_MAX_PICKUP) { putFloat(FKEY_MAX_PICKUP, clamped) }
    }

    fun getClickDelayMs(context: Context): Long = _settingsState.value.clickDelayMs

    /**
     * Appends an activity log entry to the reactive live feed (purely volatile in-memory).
     */
    fun addLog(
        title: String,
        message: String,
        severity: LogSeverity = LogSeverity.INFO,
        evaluation: RideEvaluation? = null
    ) {
        val entry = ActivityLogEntry(
            timeFormatted = (timeFormat.get() ?: SimpleDateFormat("HH:mm:ss", Locale.getDefault())).format(Date()),
            title = title,
            message = message,
            severity = severity,
            evaluation = evaluation
        )
        synchronized(logsLock) {
            val current = _logsFlow.value.toMutableList()
            current.add(0, entry)
            if (current.size > 100) {
                current.removeAt(current.lastIndex)
            }
            _logsFlow.value = current
        }
    }

    fun clearLogs() {
        synchronized(logsLock) {
            _logsFlow.value = emptyList()
        }
    }

    /**
     * Records an evaluated order into volatile in-memory session data and persists
     * structured order history entries for the Order History screen.
     * Guaranteed to deduplicate rapid events for the same order within an 8-second window.
     */
    fun recordEvaluation(context: Context, evaluation: RideEvaluation) {
        val offer = evaluation.offer
        val sig = if (offer.id.isNotBlank()) {
            offer.id
        } else {
            val target = offer.targetOffer
            val fare = target?.fare ?: offer.totalFare ?: offer.baseFare ?: 0.0
            val pickupDist = target?.pickupDistance?.takeIf { it > 0.0 } ?: offer.pickupDistanceKm ?: 0.0
            val dropDist = target?.dropDistance?.takeIf { it > 0.0 } ?: offer.dropDistanceKm ?: 0.0
            val pickupLoc = target?.pickupLocation?.ifBlank { offer.pickupLocation } ?: offer.pickupLocation
            val dropLoc = target?.dropLocation?.ifBlank { offer.dropLocation } ?: offer.dropLocation
            "${fare.toInt()}_${String.format(Locale.US, "%.1f", pickupDist)}_${String.format(Locale.US, "%.1f", dropDist)}_${pickupLoc.trim().lowercase(Locale.ROOT)}_${dropLoc.trim().lowercase(Locale.ROOT)}"
        }

        val now = SystemClock.elapsedRealtime()
        synchronized(recentlyRecordedOrderSignatures) {
            val lastRecorded = recentlyRecordedOrderSignatures[sig]
            if (lastRecorded != null && (now - lastRecorded < 8_000L)) {
                return
            }
            recentlyRecordedOrderSignatures[sig] = now
            if (recentlyRecordedOrderSignatures.size > 50) {
                recentlyRecordedOrderSignatures.remove(recentlyRecordedOrderSignatures.keys.first())
            }
        }

        runCatching { SmartOptimizationEngine.recordEvaluationOutcome(context, evaluation) }
        appScope.launch {
            evaluationMutex.withLock {
                val sanitizedEvaluation = evaluation.copy(
                    offer = evaluation.offer.copy(
                        rawText = "",
                        acceptButton = null
                    )
                )
                val current = _recentEvaluationsFlow.value.toMutableList()
                current.add(0, sanitizedEvaluation)
                if (current.size > 25) {
                    current.removeAt(current.lastIndex)
                }
                _recentEvaluationsFlow.value = current

                try {
                    val target = offer.targetOffer
                    val pickupLoc = target?.pickupLocation?.ifBlank { offer.pickupLocation } ?: offer.pickupLocation
                    val dropLoc = target?.dropLocation?.ifBlank { offer.dropLocation } ?: offer.dropLocation

                    val orderEntity = OrderEntity(
                        timestamp = LicenseManager.getCurrentServerTimeMs(),
                        fare = target?.fare ?: offer.totalFare ?: offer.baseFare ?: 0.0,
                        pickupDistanceKm = target?.pickupDistance?.takeIf { it > 0.0 } ?: offer.pickupDistanceKm,
                        dropDistanceKm = target?.dropDistance?.takeIf { it > 0.0 } ?: offer.dropDistanceKm,
                        pickupLocation = pickupLoc,
                        dropLocation = dropLoc,
                        isAccepted = evaluation.isAccepted,
                        decisionReason = evaluation.decisionReason
                    )
                    OrderRepository.getInstance(context).insertOrder(orderEntity)
                } catch (e: Exception) {
                    Log.w(TAG, "Order persistence to Room skipped: ${e.message}")
                }
            }
        }
    }

    fun getRecentEvaluations(): List<RideEvaluation> = _recentEvaluationsFlow.value

    fun clearEvaluations() {
        _recentEvaluationsFlow.value = emptyList()
        synchronized(recentlyRecordedOrderSignatures) {
            recentlyRecordedOrderSignatures.clear()
        }
    }

    /**
     * Inspects system settings to check if our Accessibility Service is currently active.
     */
    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (RapidoAccessibilityService.isServiceRunning) {
            return true
        }

        val expectedService = "${context.packageName}/${RapidoAccessibilityService::class.java.canonicalName}"
        val expectedShort = "${context.packageName}/.RapidoAccessibilityService"

        try {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val colonSplitter = TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabledServices)

            while (colonSplitter.hasNext()) {
                val service = colonSplitter.next()
                if (service.equals(expectedService, ignoreCase = true) ||
                    service.equals(expectedShort, ignoreCase = true)
                ) {
                    return true
                }
            }
        } catch (_: Exception) {
            return false
        }
        return false
    }

    /**
     * Checks if a specific Accessibility Service class is currently active.
     */
    fun isAccessibilityServiceEnabled(context: Context, serviceClass: Class<*>): Boolean {
        if (serviceClass == RapidoAccessibilityService::class.java && RapidoAccessibilityService.isServiceRunning) {
            return true
        }
        val expectedCanonical = "${context.packageName}/${serviceClass.canonicalName}"
        val expectedShort = "${context.packageName}/.${serviceClass.simpleName}"

        try {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val colonSplitter = TextUtils.SimpleStringSplitter(':')
            colonSplitter.setString(enabledServices)

            while (colonSplitter.hasNext()) {
                val service = colonSplitter.next()
                if (service.equals(expectedCanonical, ignoreCase = true) ||
                    service.equals(expectedShort, ignoreCase = true)
                ) {
                    return true
                }
            }
        } catch (_: Exception) {
            return false
        }
        return false
    }
}
