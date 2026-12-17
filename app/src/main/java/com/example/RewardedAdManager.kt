package com.example

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.startapp.sdk.adsbase.Ad
import com.startapp.sdk.adsbase.StartAppAd
import com.startapp.sdk.adsbase.adlisteners.AdDisplayListener
import com.startapp.sdk.adsbase.adlisteners.AdEventListener
import com.startapp.sdk.adsbase.adlisteners.VideoListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * RewardedAdManager - Singleton manager for loading and showing Start.io Rewarded Ads.
 * Waits for Start.io SDK initialization callback, falls back across AdModes
 * (REWARDED_VIDEO -> VIDEO -> AUTOMATIC) on low-fill/no-fill responses, retries up to
 * MAX_RETRIES = 3 in both debug and release builds, and handles Private DNS / network
 * errors gracefully without infinite loading spinners.
 */
object RewardedAdManager {
    private const val TAG = "RewardedAdManager"
    const val NO_FILL_USER_MESSAGE = "No ad available right now, try again in a moment"
    const val NETWORK_OR_DNS_USER_MESSAGE =
        "Ad load nahi hua — agar Private DNS / Ad-blocker ON hai toh band karein ya 10 sec baad retry karein"
    const val LOADING_USER_MESSAGE = "Loading video ad... Please try again in a moment."
    internal const val LOAD_TIMEOUT_MS = 15_000L
    private const val MAX_RETRIES = 3

    internal val AD_MODE_FALLBACK_ORDER = listOf(
        StartAppAd.AdMode.REWARDED_VIDEO,
        StartAppAd.AdMode.VIDEO,
        StartAppAd.AdMode.AUTOMATIC
    )

    @Volatile
    private var startAppAd: StartAppAd? = null

    @Volatile
    private var loadedAdMode: StartAppAd.AdMode? = null

    @Volatile
    private var isLoading = false

    @Volatile
    private var isSdkInitialized = false

    @Volatile
    private var pendingLoadAfterSdkInit = false

    @Volatile
    private var mockLoadedForTesting = false

    private val _isLoadingState = MutableStateFlow(false)
    val isLoadingState: StateFlow<Boolean> = _isLoadingState.asStateFlow()

    private val _isNoFillState = MutableStateFlow(false)
    val isNoFillState: StateFlow<Boolean> = _isNoFillState.asStateFlow()

    private val _isAdFailedState = MutableStateFlow(false)
    val isAdFailedState: StateFlow<Boolean> = _isAdFailedState.asStateFlow()

    private val _lastErrorMessage = MutableStateFlow<String?>(null)
    val lastErrorMessage: StateFlow<String?> = _lastErrorMessage.asStateFlow()

    /**
     * Checks if a rewarded/fallback ad is currently cached and ready to be shown.
     */
    fun isAdLoaded(): Boolean = mockLoadedForTesting || (startAppAd?.isReady == true)

    /**
     * Checks if an ad request is currently in progress.
     */
    fun isLoading(): Boolean = isLoading

    fun getUnavailableMessage(): String {
        return when {
            (_isNoFillState.value || _isAdFailedState.value) && !isLoading ->
                _lastErrorMessage.value ?: NO_FILL_USER_MESSAGE
            else -> LOADING_USER_MESSAGE
        }
    }

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private var retryCount = 0
    private var currentAdModeIndex = 0

    private val loadTimeoutRunnable = Runnable {
        if (isLoading && !isAdLoaded()) {
            Log.w(TAG, "Start.io RewardedAd load timed out after ${LOAD_TIMEOUT_MS}ms; stopping spinner with retry fallback.")
            startAppAd = null
            loadedAdMode = null
            isLoading = false
            _isLoadingState.value = false
            _isAdFailedState.value = true
            _lastErrorMessage.value = NETWORK_OR_DNS_USER_MESSAGE
        }
    }

    private val KNOWN_ADBLOCK_DNS_KEYWORDS = listOf(
        "adguard",
        "nextdns",
        "controld",
        "adblock",
        "pihole",
        "mullvad",
        "rethinkdns",
        "cleanbrowsing"
    )

    internal fun isPrivateDnsHostLikelyAdBlocker(dnsHost: String?): Boolean {
        val clean = dnsHost?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (clean.isEmpty()) return false
        return KNOWN_ADBLOCK_DNS_KEYWORDS.any { clean.contains(it) }
    }

    internal fun isPrivateDnsAdBlockerSuspected(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching false
            val activeNetwork = cm.activeNetwork ?: return@runCatching false
            val linkProps = cm.getLinkProperties(activeNetwork) ?: return@runCatching false
            isPrivateDnsHostLikelyAdBlocker(linkProps.privateDnsServerName)
        }.getOrDefault(false)
    }

    internal fun isNoFillErrorMessage(errorMessage: String?): Boolean {
        val msg = errorMessage?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (msg.isEmpty()) return true
        return msg.contains("no fill") ||
            msg.contains("nofill") ||
            msg.contains("empty response") ||
            msg.contains("no ad") ||
            msg.contains("204")
    }

    internal fun isNetworkErrorMessage(errorMessage: String?): Boolean {
        val msg = errorMessage?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return msg.contains("network") ||
            msg.contains("connect") ||
            msg.contains("timeout") ||
            msg.contains("timed out") ||
            msg.contains("host") ||
            msg.contains("dns") ||
            msg.contains("internet")
    }

    internal fun classifyErrorMessage(errorMessage: String?, hasPrivateDns: Boolean = false): String {
        return when {
            hasPrivateDns || isNetworkErrorMessage(errorMessage) -> NETWORK_OR_DNS_USER_MESSAGE
            isNoFillErrorMessage(errorMessage) -> NO_FILL_USER_MESSAGE
            else -> NETWORK_OR_DNS_USER_MESSAGE
        }
    }

    internal fun shouldRetryAfterFailure(isNoFill: Boolean, isDebugBuild: Boolean): Boolean {
        return true
    }

    /**
     * Called from StartAppSDK.initParams(...).setCallback { ... } once the Start.io SDK
     * is initialized and ready to serve ad requests.
     */
    fun onSdkInitialized(context: Context) {
        val appContext = context.applicationContext
        isSdkInitialized = true
        pendingLoadAfterSdkInit = false
        if (isUnitTestEnvironment()) {
            return
        }
        if (DeviceUtils.isEmulator()) {
            markEmulatorUnavailable()
            return
        }
        mainHandler.post {
            if (!isAdLoaded() && !isLoading()) {
                retryCount = 0
                currentAdModeIndex = 0
                loadInternal(appContext)
            }
        }
    }

    /**
     * Pre-caches a Start.io Rewarded Ad (starting with REWARDED_VIDEO and falling back on no-fill).
     * Defers automatically until [onSdkInitialized] fires if Start.io SDK is still initializing.
     */
    fun loadAd(context: Context) {
        val appContext = context.applicationContext
        if (isUnitTestEnvironment()) {
            Log.d(TAG, "Skipping Start.io RewardedAd.load in unit test environment.")
            return
        }
        if (DeviceUtils.isEmulator()) {
            markEmulatorUnavailable()
            return
        }
        if (!isSdkInitialized) {
            pendingLoadAfterSdkInit = true
            Log.d(TAG, "Deferring Start.io RewardedAd.load until SDK initialization callback completes.")
            return
        }
        retryCount = 0
        currentAdModeIndex = 0
        loadInternal(appContext)
    }

    /**
     * Cancels any stalled timer/retry and initiates a fresh Start.io RewardedAd load on 1-tap user Retry.
     */
    fun forceRetryLoadAd(context: Context) {
        if (!isUnitTestEnvironment()) {
            mainHandler.removeCallbacksAndMessages(null)
        }
        startAppAd = null
        loadedAdMode = null
        mockLoadedForTesting = false
        isLoading = false
        retryCount = 0
        currentAdModeIndex = 0
        _isLoadingState.value = false
        _isNoFillState.value = false
        _isAdFailedState.value = false
        _lastErrorMessage.value = null
        if (isUnitTestEnvironment()) {
            return
        }
        if (DeviceUtils.isEmulator()) {
            markEmulatorUnavailable()
            return
        }
        if (!isSdkInitialized) {
            pendingLoadAfterSdkInit = true
            _isLoadingState.value = true
            Log.d(TAG, "forceRetryLoadAd: waiting for Start.io SDK init callback.")
            return
        }
        loadInternal(context.applicationContext)
    }

    private fun markEmulatorUnavailable() {
        Log.d(TAG, "Skipping Start.io RewardedAd.load on emulator to prevent WebView renderer crashes.")
        isLoading = false
        _isLoadingState.value = false
        _isNoFillState.value = true
        _isAdFailedState.value = true
        _lastErrorMessage.value = NO_FILL_USER_MESSAGE
    }

    private fun loadInternal(appContext: Context) {
        if (isLoading || isAdLoaded()) {
            Log.d(TAG, "Start.io RewardedAd already loaded or loading in progress.")
            return
        }

        if (isUnitTestEnvironment()) {
            Log.d(TAG, "Skipping Start.io RewardedAd.load in unit test environment.")
            return
        }

        if (DeviceUtils.isEmulator()) {
            markEmulatorUnavailable()
            return
        }

        val modeToLoad = AD_MODE_FALLBACK_ORDER.getOrElse(currentAdModeIndex) { StartAppAd.AdMode.AUTOMATIC }
        val privateDnsSuspected = isPrivateDnsAdBlockerSuspected(appContext)
        isLoading = true
        _isLoadingState.value = true
        _isNoFillState.value = false
        _isAdFailedState.value = false
        _lastErrorMessage.value = null

        mainHandler.removeCallbacks(loadTimeoutRunnable)
        mainHandler.postDelayed(loadTimeoutRunnable, LOAD_TIMEOUT_MS)

        try {
            Log.d(
                TAG,
                "Requesting Start.io Ad (mode=$modeToLoad, retry=$retryCount/$MAX_RETRIES, appId=${AdConfig.STARTIO_APP_ID}, privateDns=$privateDnsSuspected)"
            )
            val ad = StartAppAd(appContext)
            ad.loadAd(
                modeToLoad,
                object : AdEventListener {
                    override fun onReceiveAd(receivedAd: Ad) {
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        startAppAd = ad
                        loadedAdMode = modeToLoad
                        isLoading = false
                        _isLoadingState.value = false
                        _isNoFillState.value = false
                        _isAdFailedState.value = false
                        _lastErrorMessage.value = null
                        retryCount = 0
                        currentAdModeIndex = 0
                        Log.i(TAG, "Start.io Ad loaded successfully (mode=$modeToLoad).")
                    }

                    override fun onFailedToReceiveAd(failedAd: Ad?) {
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        startAppAd = null
                        loadedAdMode = null
                        isLoading = false

                        val rawError = failedAd?.errorMessage ?: ad.errorMessage
                        Log.w(TAG, "Start.io Ad load failed (mode=$modeToLoad): '$rawError'")

                        val hasDnsBlock = privateDnsSuspected || isPrivateDnsAdBlockerSuspected(appContext)
                        val isNetworkBlocked = hasDnsBlock || isNetworkErrorMessage(rawError)
                        val isNoFill = !isNetworkBlocked && isNoFillErrorMessage(rawError)

                        if (isNetworkBlocked) {
                            _isLoadingState.value = false
                            _isNoFillState.value = false
                            _isAdFailedState.value = true
                            _lastErrorMessage.value = NETWORK_OR_DNS_USER_MESSAGE
                            return
                        }

                        // Step 1: Fallback across AdModes (REWARDED_VIDEO -> VIDEO -> AUTOMATIC) on no-fill
                        if (isNoFill && currentAdModeIndex + 1 < AD_MODE_FALLBACK_ORDER.size) {
                            currentAdModeIndex++
                            val nextMode = AD_MODE_FALLBACK_ORDER[currentAdModeIndex]
                            Log.i(TAG, "No-fill for $modeToLoad; falling back to AdMode.$nextMode...")
                            _isLoadingState.value = true
                            mainHandler.post {
                                loadInternal(appContext)
                            }
                            return
                        }

                        // Step 2: Retry full fallback sequence up to MAX_RETRIES = 3 in both Debug & Release
                        if (shouldRetryAfterFailure(isNoFill, BuildConfig.DEBUG) && retryCount < MAX_RETRIES) {
                            retryCount++
                            currentAdModeIndex = 0
                            val delayMs = 5000L * (1L shl (retryCount - 1))
                            Log.d(
                                TAG,
                                "Scheduling Start.io Ad auto-retry in ${delayMs / 1000}s (attempt $retryCount of $MAX_RETRIES)..."
                            )
                            _isLoadingState.value = false
                            mainHandler.postDelayed({
                                loadInternal(appContext)
                            }, delayMs)
                        } else {
                            _isLoadingState.value = false
                            _isNoFillState.value = isNoFill
                            _isAdFailedState.value = true
                            _lastErrorMessage.value = classifyErrorMessage(rawError, hasDnsBlock)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            mainHandler.removeCallbacks(loadTimeoutRunnable)
            startAppAd = null
            loadedAdMode = null
            isLoading = false
            _isLoadingState.value = false
            _isAdFailedState.value = true
            _lastErrorMessage.value = NETWORK_OR_DNS_USER_MESSAGE
            Log.w(TAG, "Notice initiating Start.io Ad load: ${t.message}")
        }
    }

    /**
     * Shows the loaded Start.io Ad in the provided [activity].
     * - For REWARDED_VIDEO: grants reward strictly via [VideoListener.onVideoCompleted].
     * - For fallback VIDEO / AUTOMATIC interstitials: grants reward once in [AdDisplayListener.adHidden]
     *   only if [AdDisplayListener.adDisplayed] was triggered.
     * Pre-loads the next ad on close/failure.
     */
    fun showAd(activity: Activity, onRewardEarned: () -> Unit) {
        val ad = startAppAd
        if (ad == null || !ad.isReady) {
            Log.w(TAG, "Start.io Ad unavailable right now. Triggering background reload.")
            startAppAd = null
            loadedAdMode = null
            Toast.makeText(activity, getUnavailableMessage(), Toast.LENGTH_SHORT).show()
            loadAd(activity.applicationContext)
            return
        }

        val mode = loadedAdMode ?: StartAppAd.AdMode.REWARDED_VIDEO
        val isRewardedVideoMode = (mode == StartAppAd.AdMode.REWARDED_VIDEO)

        // Clear reference immediately to prevent duplicate rapid clicks from showing the same ad twice
        startAppAd = null
        loadedAdMode = null
        val appContext = activity.applicationContext
        var rewardGranted = false
        var wasAdDisplayed = false

        val grantRewardOnce: () -> Unit = {
            if (!rewardGranted) {
                rewardGranted = true
                val deliverReward: () -> Unit = {
                    try {
                        onRewardEarned()
                    } catch (t: Throwable) {
                        Log.e(TAG, "Error delivering Start.io ad reward: ${t.message}", t)
                    }
                }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    deliverReward()
                } else {
                    mainHandler.post(deliverReward)
                }
            }
        }

        if (isRewardedVideoMode) {
            ad.setVideoListener(object : VideoListener {
                override fun onVideoCompleted() {
                    Log.i(TAG, "Start.io Rewarded video completed; delivering user reward.")
                    grantRewardOnce()
                }
            })
        }

        // Bind active Activity context safely via WeakReference inside StartAppAd
        ad.setContext(activity)

        try {
            val shown = ad.showAd(object : AdDisplayListener {
                override fun adHidden(hiddenAd: Ad?) {
                    Log.d(TAG, "Start.io Ad dismissed by user (mode=$mode, wasDisplayed=$wasAdDisplayed).")
                    if (!isRewardedVideoMode && wasAdDisplayed) {
                        Log.i(TAG, "Start.io fallback $mode ad completed display; delivering user reward.")
                        grantRewardOnce()
                    }
                    loadAd(appContext)
                }

                override fun adDisplayed(displayedAd: Ad?) {
                    wasAdDisplayed = true
                    Log.d(TAG, "Start.io Ad displayed (mode=$mode).")
                }

                override fun adClicked(clickedAd: Ad?) {
                    Log.d(TAG, "Start.io Ad clicked (mode=$mode).")
                }

                override fun adNotDisplayed(notDisplayedAd: Ad?) {
                    Log.e(
                        TAG,
                        "Start.io Ad failed to display (mode=$mode): reason=${notDisplayedAd?.notDisplayedReason}, message='${notDisplayedAd?.errorMessage}'"
                    )
                    loadAd(appContext)
                }
            })

            if (!shown) {
                Log.w(TAG, "Start.io StartAppAd.showAd() returned false (mode=$mode).")
                Toast.makeText(activity, getUnavailableMessage(), Toast.LENGTH_SHORT).show()
                loadAd(appContext)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Exception showing Start.io Ad (mode=$mode): ${t.message}", t)
            Toast.makeText(activity, getUnavailableMessage(), Toast.LENGTH_SHORT).show()
            loadAd(appContext)
        }
    }

    private fun isUnitTestEnvironment(): Boolean = DeviceUtils.isUnitTestEnvironment()

    internal fun simulateLoadFailureForTesting(
        errorMessage: String?,
        isDebugBuild: Boolean = false,
        hasPrivateDns: Boolean = false
    ) {
        startAppAd = null
        loadedAdMode = null
        mockLoadedForTesting = false
        isLoading = false
        _isLoadingState.value = false
        _isAdFailedState.value = true
        val isNetworkBlocked = hasPrivateDns || isNetworkErrorMessage(errorMessage)
        val isNoFill = !isNetworkBlocked && isNoFillErrorMessage(errorMessage)
        if (isNoFill) {
            _isNoFillState.value = true
            _lastErrorMessage.value = NO_FILL_USER_MESSAGE
        } else {
            _isNoFillState.value = false
            _lastErrorMessage.value = classifyErrorMessage(errorMessage, hasPrivateDns)
        }
    }

    /**
     * Testing hook to set/clear cached ad state in unit tests without invoking native SDK.
     */
    internal fun setMockLoadedForTesting(isLoaded: Boolean) {
        mockLoadedForTesting = isLoaded
        if (!isLoaded) {
            startAppAd = null
            loadedAdMode = null
            isLoading = false
            pendingLoadAfterSdkInit = false
            _isLoadingState.value = false
            _isNoFillState.value = false
            _isAdFailedState.value = false
            _lastErrorMessage.value = null
            retryCount = 0
            currentAdModeIndex = 0
        }
    }
}
