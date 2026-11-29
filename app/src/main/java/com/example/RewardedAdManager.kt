package com.example

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.OnUserEarnedRewardListener
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * RewardedAdManager - Singleton manager for loading and showing AdMob Rewarded Video Ads.
 * Production Ad Unit IDs are attempted first; in DEBUG builds, falls back to official test ads.
 * Handles ERROR_CODE_NO_FILL, network/timeout failures, and Private DNS ad-blockers gracefully
 * without infinite loading spinners.
 */
object RewardedAdManager {
    private const val TAG = "RewardedAdManager"
    const val NO_FILL_USER_MESSAGE = "No ad available right now, try again in a moment"
    const val NETWORK_OR_DNS_USER_MESSAGE =
        "Ad load nahi hua — agar Private DNS / Ad-blocker ON hai toh band karein ya 10 sec baad retry karein"
    const val LOADING_USER_MESSAGE = "Loading video ad... Please try again in a moment."
    internal const val LOAD_TIMEOUT_MS = 15_000L

    // Delegated to centralized AdConfig (switches between official test ID in DEBUG and production in RELEASE)
    val TEST_AD_UNIT_ID: String
        get() = AdConfig.TEST_REWARDED_AD_UNIT_ID

    val REWARDED_AD_UNIT_ID: String
        get() = AdConfig.rewardedAdUnitId

    @Volatile
    private var rewardedAd: RewardedAd? = null

    @Volatile
    private var isLoading = false

    @Volatile
    private var isLoadedAdFallback = false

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
    fun isAdLoaded(): Boolean = rewardedAd != null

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

    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var retryCount = 0
    private const val MAX_RETRIES = 3

    private val loadTimeoutRunnable = Runnable {
        if (isLoading && rewardedAd == null) {
            Log.w(TAG, "RewardedAd load timed out after ${LOAD_TIMEOUT_MS}ms; stopping spinner with retry fallback.")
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

    internal fun classifyErrorMessage(errorCode: Int, hasPrivateDns: Boolean = false): String {
        return when {
            hasPrivateDns || errorCode == AdRequest.ERROR_CODE_NETWORK_ERROR -> NETWORK_OR_DNS_USER_MESSAGE
            errorCode == AdRequest.ERROR_CODE_NO_FILL -> NO_FILL_USER_MESSAGE
            else -> NETWORK_OR_DNS_USER_MESSAGE
        }
    }

    /**
     * Pre-caches a Rewarded Ad using the AdMob SDK on background worker threads.
     * Safe to call multiple times; will not re-trigger if an ad is already loaded or in-flight.
     * First attempts production ad unit; in DEBUG builds, falls back to the official test unit.
     */
    fun loadAd(context: Context) {
        retryCount = 0
        loadWithAdUnit(context.applicationContext, REWARDED_AD_UNIT_ID, isFallback = false)
    }

    /**
     * Cancels any stalled timer/retry and initiates a fresh RewardedAd load on 1-tap user Retry.
     */
    fun forceRetryLoadAd(context: Context) {
        if (!isUnitTestEnvironment()) {
            mainHandler.removeCallbacksAndMessages(null)
        }
        rewardedAd = null
        isLoading = false
        isLoadedAdFallback = false
        retryCount = 0
        _isLoadingState.value = false
        _isNoFillState.value = false
        _isAdFailedState.value = false
        _lastErrorMessage.value = null
        loadWithAdUnit(context.applicationContext, REWARDED_AD_UNIT_ID, isFallback = false)
    }

    private fun loadWithAdUnit(appContext: Context, adUnitToLoad: String, isFallback: Boolean) {
        if (isLoading || rewardedAd != null) {
            Log.d(TAG, "RewardedAd already loaded or loading in progress.")
            return
        }

        if (isUnitTestEnvironment()) {
            Log.d(TAG, "Skipping RewardedAd.load in unit test environment.")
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
            val adRequest = AdRequest.Builder().build()
            Log.d(TAG, "Requesting RewardedAd with adUnitId: $adUnitToLoad (isFallback=$isFallback, privateDns=$privateDnsSuspected)")

            RewardedAd.load(
                appContext,
                adUnitToLoad,
                adRequest,
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        rewardedAd = ad
                        isLoadedAdFallback = isFallback
                        isLoading = false
                        _isLoadingState.value = false
                        _isNoFillState.value = false
                        _isAdFailedState.value = false
                        _lastErrorMessage.value = null
                        retryCount = 0
                        Log.i(TAG, "RewardedAd loaded successfully with adUnitId: $adUnitToLoad (isFallback=$isFallback)")
                    }

                    override fun onAdFailedToLoad(adError: LoadAdError) {
                        mainHandler.removeCallbacks(loadTimeoutRunnable)
                        rewardedAd = null
                        isLoadedAdFallback = false
                        isLoading = false
                        _isLoadingState.value = false
                        Log.w(
                            TAG,
                            "RewardedAd notice for $adUnitToLoad: ${adError.message} (Code: ${adError.code}, Domain: ${adError.domain})."
                        )
                        // Strictly allow test ad fallback ONLY in debug builds
                        if (BuildConfig.DEBUG && !isFallback && adUnitToLoad != AdConfig.fallbackRewardedAdUnitId) {
                            Log.i(TAG, "Debug build: Production RewardedAd failed to load. Falling back to test ad unit...")
                            mainHandler.post {
                                loadWithAdUnit(appContext, AdConfig.fallbackRewardedAdUnitId, isFallback = true)
                            }
                            return
                        }

                        val hasDnsBlock = privateDnsSuspected || isPrivateDnsAdBlockerSuspected(appContext)
                        val isNetworkBlocked = hasDnsBlock || adError.code == AdRequest.ERROR_CODE_NETWORK_ERROR

                        if (!shouldRetryAfterFailure(adError.code, BuildConfig.DEBUG) || isNetworkBlocked) {
                            _isNoFillState.value = (adError.code == AdRequest.ERROR_CODE_NO_FILL && !isNetworkBlocked)
                            _isAdFailedState.value = true
                            _lastErrorMessage.value = classifyErrorMessage(adError.code, hasDnsBlock)
                            return
                        }

                        if (retryCount < MAX_RETRIES) {
                            retryCount++
                            val delayMs = 5000L * retryCount
                            Log.d(TAG, "Scheduling RewardedAd auto-retry in ${delayMs / 1000}s (attempt $retryCount of $MAX_RETRIES)...")
                            mainHandler.postDelayed({
                                loadWithAdUnit(appContext, adUnitToLoad, isFallback)
                            }, delayMs)
                        } else {
                            _isNoFillState.value = (adError.code == AdRequest.ERROR_CODE_NO_FILL)
                            _isAdFailedState.value = true
                            _lastErrorMessage.value = classifyErrorMessage(adError.code, hasDnsBlock)
                        }
                    }
                }
            )
        } catch (t: Throwable) {
            mainHandler.removeCallbacks(loadTimeoutRunnable)
            isLoading = false
            _isLoadingState.value = false
            _isAdFailedState.value = true
            _lastErrorMessage.value = NETWORK_OR_DNS_USER_MESSAGE
            Log.w(TAG, "Notice initiating RewardedAd load for adUnitId $adUnitToLoad: ${t.message}")
        }
    }

    internal fun shouldRetryAfterFailure(errorCode: Int, isDebugBuild: Boolean): Boolean {
        return !(errorCode == AdRequest.ERROR_CODE_NO_FILL && !isDebugBuild)
    }

    /**
     * Shows the loaded Rewarded Ad in the provided [activity].
     * If the ad is not yet loaded, informs the user with a clear Toast and triggers a background load.
     */
    fun showAd(activity: Activity, onRewardEarned: () -> Unit) {
        val ad = rewardedAd
        if (ad == null || (!BuildConfig.DEBUG && isLoadedAdFallback)) {
            Log.w(TAG, "Rewarded ad unavailable for production reward payout. Reloading production ad.")
            rewardedAd = null
            isLoadedAdFallback = false
            Toast.makeText(activity, getUnavailableMessage(), Toast.LENGTH_SHORT).show()
            loadAd(activity)
            return
        }

        val currentAdIsFallback = isLoadedAdFallback
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                Log.d(TAG, "Rewarded ad dismissed by user.")
                rewardedAd = null
                isLoadedAdFallback = false
                loadAd(activity)
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                Log.e(
                    TAG,
                    "Rewarded ad failed to show: code=${adError.code}, message='${adError.message}', domain='${adError.domain}'"
                )
                rewardedAd = null
                isLoadedAdFallback = false
                loadAd(activity)
            }

            override fun onAdShowedFullScreenContent() {
                Log.d(TAG, "Rewarded ad showing fullscreen.")
            }
        }

        try {
            ad.show(activity, OnUserEarnedRewardListener { rewardItem ->
                Log.i(TAG, "User earned reward: amount=${rewardItem.amount}, type=${rewardItem.type}")
                if (BuildConfig.DEBUG || !currentAdIsFallback) {
                    onRewardEarned()
                } else {
                    Log.w(TAG, "Blocked reward grant from non-production ad in release build.")
                }
                rewardedAd = null
                isLoadedAdFallback = false
                loadAd(activity)
            })
        } catch (t: Throwable) {
            Log.e(TAG, "Exception showing RewardedAd: ${t.message}", t)
            rewardedAd = null
            isLoadedAdFallback = false
            loadAd(activity)
        }
    }

    private fun isUnitTestEnvironment(): Boolean = DeviceUtils.isUnitTestEnvironment()

    internal fun simulateLoadFailureForTesting(
        errorCode: Int,
        isDebugBuild: Boolean = false,
        hasPrivateDns: Boolean = false
    ) {
        rewardedAd = null
        isLoadedAdFallback = false
        isLoading = false
        _isLoadingState.value = false
        _isAdFailedState.value = true
        if (!shouldRetryAfterFailure(errorCode, isDebugBuild) || errorCode == AdRequest.ERROR_CODE_NO_FILL) {
            _isNoFillState.value = !hasPrivateDns
            _lastErrorMessage.value = if (hasPrivateDns) NETWORK_OR_DNS_USER_MESSAGE else NO_FILL_USER_MESSAGE
        } else {
            _isNoFillState.value = false
            _lastErrorMessage.value = classifyErrorMessage(errorCode, hasPrivateDns)
        }
    }

    /**
     * Testing hook to set/clear cached ad state in unit tests without invoking native SDK.
     */
    internal fun setMockLoadedForTesting(isLoaded: Boolean) {
        if (!isLoaded) {
            rewardedAd = null
            isLoading = false
            isLoadedAdFallback = false
            _isLoadingState.value = false
            _isNoFillState.value = false
            _isAdFailedState.value = false
            _lastErrorMessage.value = null
            retryCount = 0
        }
    }
}

