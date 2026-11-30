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
 * RewardedAdManager - Singleton manager for loading and showing Start.io Rewarded Video Ads.
 * Handles NO_FILL / empty responses, network/timeout failures, and Private DNS ad-blockers
 * gracefully without infinite loading spinners.
 */
object RewardedAdManager {
    private const val TAG = "RewardedAdManager"
    const val NO_FILL_USER_MESSAGE = "No ad available right now, try again in a moment"
    const val NETWORK_OR_DNS_USER_MESSAGE =
        "Ad load nahi hua — agar Private DNS / Ad-blocker ON hai toh band karein ya 10 sec baad retry karein"
    const val LOADING_USER_MESSAGE = "Loading video ad... Please try again in a moment."
    internal const val LOAD_TIMEOUT_MS = 15_000L

    @Volatile
    private var startAppAd: StartAppAd? = null

    @Volatile
    private var isLoading = false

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
     * Checks if a rewarded ad is currently cached and ready to be shown.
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
    private const val MAX_RETRIES = 3

    private val loadTimeoutRunnable = Runnable {
        if (isLoading && !isAdLoaded()) {
            Log.w(TAG, "Start.io RewardedAd load timed out after ${LOAD_TIMEOUT_MS}ms; stopping spinner with retry fallback.")
            startAppAd = null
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
        return msg.contains("no fill") ||
            msg.contains("nofill") ||
            msg.contains("empty response") ||
            msg.contains("no ad")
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
        return !(isNoFill && !isDebugBuild)
    }

    /**
     * Pre-caches a Start.io Rewarded Video Ad.
     * Safe to call multiple times; will not re-trigger if an ad is already loaded or in-flight.
     */
    fun loadAd(context: Context) {
        retryCount = 0
        loadInternal(context.applicationContext)
    }

    /**
     * Cancels any stalled timer/retry and initiates a fresh Start.io RewardedAd load on 1-tap user Retry.
     */
    fun forceRetryLoadAd(context: Context) {
        if (!isUnitTestEnvironment()) {
            mainHandler.removeCallbacksAndMessages(null)
        }
        startAppAd = null
        mockLoadedForTesting = false
        isLoading = false
        retryCount = 0
        _isLoadingState.value = false
        _isNoFillState.value = false
        _isAdFailedState.value = false
        _lastErrorMessage.value = null
        loadInternal(context.applicationContext)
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
            Log.d(TAG, "Skipping Start.io RewardedAd.load on emulator to prevent WebView renderer crashes.")
            isLoading = false
            _isLoadingState.value = false
            _isNoFillState.value = true
            _isAdFailedState.value = true
            _lastErrorMessage.value = NO_FILL_USER_MESSAGE
            return
        }

        val privateDnsSuspected = isPrivateDnsAdBlockerSuspected(appContext)
        isLoading = true
        _isLoadingState.value = true
        _isNoFillState.value = false
        _isAdFailedState.value = false
        _lastErrorMessage.value = null

        mainHandler.removeCallbacks(loadTimeoutRunnable)
        mainHandler.postDelayed(loadTimeoutRunnable, LOAD_TIMEOUT_MS)

        try {
            Log.d(TAG, "Requesting Start.io RewardedAd (appId=${AdConfig.STARTIO_APP_ID}, privateDns=$privateDnsSuspected)")
            val ad = StartAppAd(appContext)
            ad.loadAd(
                StartAppAd.AdMode.REWARDED_VIDEO,
                object : AdEventListener {
                    override fun onReceiveAd(receivedAd: Ad) {
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        startAppAd = ad
                        isLoading = false
                        _isLoadingState.value = false
                        _isNoFillState.value = false
                        _isAdFailedState.value = false
                        _lastErrorMessage.value = null
                        retryCount = 0
                        Log.i(TAG, "Start.io RewardedAd loaded successfully.")
                    }

                    override fun onFailedToReceiveAd(failedAd: Ad?) {
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        startAppAd = null
                        isLoading = false
                        _isLoadingState.value = false

                        val rawError = failedAd?.errorMessage ?: ad.errorMessage
                        Log.w(TAG, "Start.io RewardedAd load notice: '$rawError'")

                        val hasDnsBlock = privateDnsSuspected || isPrivateDnsAdBlockerSuspected(appContext)
                        val isNoFill = isNoFillErrorMessage(rawError)
                        val isNetworkBlocked = hasDnsBlock || isNetworkErrorMessage(rawError)

                        if (!shouldRetryAfterFailure(isNoFill, BuildConfig.DEBUG) || isNetworkBlocked) {
                            _isNoFillState.value = (isNoFill && !isNetworkBlocked)
                            _isAdFailedState.value = true
                            _lastErrorMessage.value = classifyErrorMessage(rawError, hasDnsBlock)
                            return
                        }

                        if (retryCount < MAX_RETRIES) {
                            retryCount++
                            val delayMs = 5000L * retryCount
                            Log.d(TAG, "Scheduling Start.io RewardedAd auto-retry in ${delayMs / 1000}s (attempt $retryCount of $MAX_RETRIES)...")
                            mainHandler.postDelayed({
                                loadInternal(appContext)
                            }, delayMs)
                        } else {
                            _isNoFillState.value = (isNoFill && !hasDnsBlock)
                            _isAdFailedState.value = true
                            _lastErrorMessage.value = classifyErrorMessage(rawError, hasDnsBlock)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            mainHandler.removeCallbacks(loadTimeoutRunnable)
            startAppAd = null
            isLoading = false
            _isLoadingState.value = false
            _isAdFailedState.value = true
            _lastErrorMessage.value = NETWORK_OR_DNS_USER_MESSAGE
            Log.w(TAG, "Notice initiating Start.io RewardedAd load: ${t.message}")
        }
    }

    /**
     * Shows the loaded Start.io Rewarded Video Ad in the provided [activity].
     * Grants reward strictly via [VideoListener.onVideoCompleted] and pre-loads the next ad on close/failure.
     */
    fun showAd(activity: Activity, onRewardEarned: () -> Unit) {
        val ad = startAppAd
        if (ad == null || !ad.isReady) {
            Log.w(TAG, "Start.io Rewarded ad unavailable right now. Triggering background reload.")
            startAppAd = null
            Toast.makeText(activity, getUnavailableMessage(), Toast.LENGTH_SHORT).show()
            loadAd(activity.applicationContext)
            return
        }

        // Clear reference immediately to prevent duplicate rapid clicks from showing the same ad twice
        startAppAd = null
        val appContext = activity.applicationContext
        var rewardGranted = false

        ad.setVideoListener(object : VideoListener {
            override fun onVideoCompleted() {
                Log.i(TAG, "Start.io Rewarded video completed; delivering user reward.")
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
        })

        try {
            val shown = ad.showAd(object : AdDisplayListener {
                override fun adHidden(hiddenAd: Ad?) {
                    Log.d(TAG, "Start.io Rewarded ad dismissed by user.")
                    loadAd(appContext)
                }

                override fun adDisplayed(displayedAd: Ad?) {
                    Log.d(TAG, "Start.io Rewarded ad displayed.")
                }

                override fun adClicked(clickedAd: Ad?) {
                    Log.d(TAG, "Start.io Rewarded ad clicked.")
                }

                override fun adNotDisplayed(notDisplayedAd: Ad?) {
                    Log.e(
                        TAG,
                        "Start.io Rewarded ad failed to display: reason=${notDisplayedAd?.notDisplayedReason}, message='${notDisplayedAd?.errorMessage}'"
                    )
                    loadAd(appContext)
                }
            })

            if (!shown) {
                Log.w(TAG, "Start.io StartAppAd.showAd() returned false.")
                Toast.makeText(activity, getUnavailableMessage(), Toast.LENGTH_SHORT).show()
                loadAd(appContext)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Exception showing Start.io RewardedAd: ${t.message}", t)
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
        mockLoadedForTesting = false
        isLoading = false
        _isLoadingState.value = false
        _isAdFailedState.value = true
        val isNoFill = isNoFillErrorMessage(errorMessage)
        if (!shouldRetryAfterFailure(isNoFill, isDebugBuild) || isNoFill) {
            _isNoFillState.value = !hasPrivateDns
            _lastErrorMessage.value = if (hasPrivateDns) NETWORK_OR_DNS_USER_MESSAGE else NO_FILL_USER_MESSAGE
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
            isLoading = false
            _isLoadingState.value = false
            _isNoFillState.value = false
            _isAdFailedState.value = false
            _lastErrorMessage.value = null
            retryCount = 0
        }
    }
}
