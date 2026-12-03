package com.example.ui.components

import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.delay
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.BuildConfig
import com.example.DeviceUtils
import com.startapp.sdk.ads.banner.Banner
import com.startapp.sdk.ads.banner.BannerListener
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * BannerAdView
 *
 * Renders a Start.io (StartApp) Banner Ad using AndroidView in Jetpack Compose.
 * Includes preview/Robolectric/emulator safe fallback to prevent Chromium WebView renderer
 * crashes in headless emulators, bounded exponential retry on load failures, WebView
 * onRenderProcessGone hardening on API 26+, and full WebView cleanup on disposal.
 */
@Composable
fun BannerAdView(
    modifier: Modifier = Modifier
) {
    val isInPreview = LocalInspectionMode.current
    val isTestEnv = remember {
        BuildConfig.DEBUG && (
            Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true ||
                runCatching { Class.forName("org.robolectric.Robolectric") }.isSuccess
            )
    }
    val isEmulatorEnv = remember { DeviceUtils.isEmulator() }

    if (isInPreview || isTestEnv || isEmulatorEnv) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(50.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                .testTag("banner_ad_container"),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Start.io: Banner Preview",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    var isAdHidden by remember { mutableStateOf(false) }
    var isReadyToMount by remember { mutableStateOf(false) }
    var bannerRef by remember { mutableStateOf<Banner?>(null) }
    val retryRunnableRef = remember { AtomicReference<Runnable?>(null) }
    val isDisposedRef = remember { AtomicBoolean(false) }

    LaunchedEffect(Unit) {
        delay(450L)
        isReadyToMount = true
    }

    DisposableEffect(Unit) {
        isDisposedRef.set(false)
        onDispose {
            isDisposedRef.set(true)
            try {
                retryRunnableRef.getAndSet(null)?.let { runnable ->
                    bannerRef?.removeCallbacks(runnable)
                }
                bannerRef?.let { banner ->
                    runCatching { banner.hideBanner() }
                    destroyWebViewSafely(banner.webView)
                    destroyWebViewSafely(banner.twoPartWebView)
                    runCatching { banner.removeAllViews() }
                }
                bannerRef = null
            } catch (e: Exception) {
                Log.w("BannerAdView", "Error cleaning up Start.io Banner: ${e.message}")
            }
        }
    }

    if (isAdHidden) {
        return
    }

    if (!isReadyToMount) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("banner_ad_container")
        )
        return
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .testTag("banner_ad_container"),
        contentAlignment = Alignment.Center
    ) {
        AndroidView(
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .testTag("banner_ad_view"),
            factory = { context ->
                var retryCount = 0
                val maxRetries = 3
                var bannerInstance: Banner? = null

                val retryRunnable = Runnable {
                    if (isDisposedRef.get()) return@Runnable
                    try {
                        Log.d("BannerAdView", "Retrying Start.io Banner load (attempt #$retryCount)...")
                        bannerInstance?.loadAd()
                    } catch (e: Throwable) {
                        Log.w("BannerAdView", "Start.io Banner retry failed: ${e.message}")
                    }
                }
                retryRunnableRef.set(retryRunnable)

                val handleRendererGone = {
                    if (!isDisposedRef.get()) {
                        Handler(Looper.getMainLooper()).post {
                            if (!isDisposedRef.get()) {
                                isAdHidden = true
                            }
                        }
                    }
                }

                val listener = object : BannerListener {
                    override fun onReceiveAd(banner: View?) {
                        if (isDisposedRef.get()) return
                        retryCount = 0
                        isAdHidden = false
                        bannerInstance?.let { b ->
                            hardenBannerWebViews(b, handleRendererGone)
                            b.showBanner()
                        }
                        Log.d("BannerAdView", "Start.io Banner Ad loaded successfully.")
                    }

                    override fun onFailedToReceiveAd(banner: View?) {
                        if (isDisposedRef.get()) return
                        val errorMsg = (banner as? Banner)?.errorMessage ?: bannerInstance?.errorMessage
                        Log.w(
                            "BannerAdView",
                            "Start.io Banner failed to receive ad: '$errorMsg' (attempt $retryCount/$maxRetries)"
                        )
                        if (retryCount < maxRetries) {
                            retryCount++
                            val delayMs = minOf(15_000L * (1L shl (retryCount - 1)), 60_000L)
                            Log.i(
                                "BannerAdView",
                                "Scheduling Start.io Banner retry #$retryCount in ${delayMs / 1000}s."
                            )
                            bannerInstance?.removeCallbacks(retryRunnable)
                            bannerInstance?.postDelayed(retryRunnable, delayMs)
                        } else {
                            isAdHidden = true
                        }
                    }

                    override fun onImpression(banner: View?) {
                        Log.d("BannerAdView", "Start.io Banner impression recorded.")
                    }

                    override fun onClick(banner: View?) {
                        Log.d("BannerAdView", "Start.io Banner clicked.")
                    }
                }

                Banner(context).apply {
                    bannerInstance = this
                    bannerRef = this
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    setBannerListener(listener)
                    hardenBannerWebViews(this, handleRendererGone)
                    try {
                        loadAd()
                    } catch (e: Throwable) {
                        Log.e("BannerAdView", "Error requesting Start.io Banner: ${e.message}", e)
                    }
                }
            }
        )
    }
}

private fun hardenBannerWebViews(banner: Banner, onRendererGone: () -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    wrapWebViewClientSafely(banner.webView, onRendererGone)
    wrapWebViewClientSafely(banner.twoPartWebView, onRendererGone)
}

@RequiresApi(Build.VERSION_CODES.O)
private fun wrapWebViewClientSafely(webView: WebView?, onRendererGone: () -> Unit) {
    if (webView == null) return
    runCatching {
        val currentClient = webView.webViewClient
        if (currentClient !is SafeBannerWebViewClient) {
            webView.webViewClient = SafeBannerWebViewClient(currentClient, onRendererGone)
        }
    }.onFailure { e ->
        Log.w("BannerAdView", "Unable to wrap Banner WebViewClient: ${e.message}")
    }
}

private fun destroyWebViewSafely(webView: WebView?) {
    if (webView == null) return
    runCatching {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.removeAllViews()
        webView.destroy()
    }
}

/**
 * Wraps Start.io's internal Banner WebViewClient so that any Chromium renderer termination
 * (both didCrash=true and didCrash=false / code -1) is caught cleanly and never terminates
 * the host application process.
 */
@RequiresApi(Build.VERSION_CODES.O)
private class SafeBannerWebViewClient(
    private val delegate: WebViewClient?,
    private val onRendererGone: () -> Unit
) : WebViewClient() {

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        @Suppress("DEPRECATION")
        return delegate?.shouldOverrideUrlLoading(view, url) ?: super.shouldOverrideUrlLoading(view, url)
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        return delegate?.shouldOverrideUrlLoading(view, request) ?: super.shouldOverrideUrlLoading(view, request)
    }

    @Deprecated("Deprecated in Java")
    override fun shouldInterceptRequest(view: WebView?, url: String?): WebResourceResponse? {
        @Suppress("DEPRECATION")
        return delegate?.shouldInterceptRequest(view, url) ?: super.shouldInterceptRequest(view, url)
    }

    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
        return delegate?.shouldInterceptRequest(view, request) ?: super.shouldInterceptRequest(view, request)
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        delegate?.onPageStarted(view, url, favicon) ?: super.onPageStarted(view, url, favicon)
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        delegate?.onPageFinished(view, url) ?: super.onPageFinished(view, url)
    }

    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
        delegate?.onReceivedError(view, request, error) ?: super.onReceivedError(view, request, error)
    }

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        Log.w(
            "BannerAdView",
            "Banner WebView renderer process terminated (didCrash=${detail?.didCrash()}); recovering gracefully."
        )
        destroyWebViewSafely(view)
        onRendererGone()
        return true
    }
}
