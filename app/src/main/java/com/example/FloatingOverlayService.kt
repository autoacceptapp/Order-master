package com.example

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.annotation.VisibleForTesting
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Production-ready Floating Overlay Window Service.
 *
 * Implements:
 * 1. WindowManager TYPE_APPLICATION_OVERLAY with custom draggable layout.
 * 2. Visual State indication:
 *    - Green: Full Automation Mode (Master ON + Filters Active + Auto Click Enabled)
 *    - Red: Voice-Only Mode (Auto Click Disabled / TTS Voice Announcement Only)
 * 3. Dynamic Center Text:
 *    - Price of the last accepted ride (e.g., "₹95")
 *    - Shows "--" if no order has been accepted yet in the current session.
 * 4. Conditional Lifecycle:
 *    - Automatically hides and destroys window when Master Toggle is OFF or Floating Toggle is disabled.
 * 5. Tap interaction:
 *    - Tap toggles between Full Automation and Voice-Only mode.
 *    - Long press brings Order Master to foreground.
 */
class FloatingOverlayService : Service() {

    companion object {
        const val TAG = "FloatingOverlayService"
        const val CHANNEL_ID = "order_master_overlay_fgs_channel"
        const val NOTIFICATION_ID = 2048

        const val ACTION_START = "com.example.ACTION_START_OVERLAY"
        const val ACTION_STOP = "com.example.ACTION_STOP_OVERLAY"
        const val ACTION_UPDATE_FARE = "com.example.ACTION_UPDATE_FARE"
        const val EXTRA_FARE = "extra_fare"

        // Mode Colors
        val COLOR_FULL_AUTO_BG = Color.parseColor("#10B981") // Emerald Green
        val COLOR_FULL_AUTO_BORDER = Color.parseColor("#047857")
        val COLOR_VOICE_ONLY_BG = Color.parseColor("#EF4444") // Coral Red
        val COLOR_VOICE_ONLY_BORDER = Color.parseColor("#B91C1C")

        /**
         * Safely starts the floating overlay service if permissions and toggles allow.
         */
        fun start(context: Context) {
            if (!PermissionUtils.canDrawOverlays(context)) {
                Log.w(TAG, "Cannot start overlay: SYSTEM_ALERT_WINDOW permission missing")
                return
            }
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_START
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    e is android.app.ForegroundServiceStartNotAllowedException
                ) {
                    Log.w(TAG, "ForegroundServiceStartNotAllowedException prevented overlay start from background: ${e.message}")
                } else {
                    Log.w(TAG, "IllegalStateException starting FloatingOverlayService: ${e.message}")
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "SecurityException starting FloatingOverlayService: ${e.message}")
            } catch (e: Throwable) {
                Log.w(TAG, "Cannot start FloatingOverlayService from current state: ${e.message}")
            }
        }

        /**
         * Safely stops the floating overlay service.
         */
        fun stop(context: Context) {
            val intent = Intent(context, FloatingOverlayService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.stopService(intent)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to stop FloatingOverlayService", e)
            }
        }

        @Volatile
        var isServiceRunning: Boolean = false
            internal set

        @Volatile
        private var activeInstance: FloatingOverlayService? = null

        private const val UNTOUCHABLE_SAFETY_TIMEOUT_MS = 2000L

        @Volatile
        private var isTemporarilyUntouchable: Boolean = false

        private val untouchableSafetyResetRunnable = Runnable {
            if (isTemporarilyUntouchable) {
                Log.w(TAG, "Auto-resetting stuck FLAG_NOT_TOUCHABLE after ${UNTOUCHABLE_SAFETY_TIMEOUT_MS}ms safety timeout")
                setTemporarilyUntouchable(false)
            }
        }

        fun isTemporarilyUntouchable(): Boolean = isTemporarilyUntouchable

        private fun applyTouchabilityToInstance(instance: FloatingOverlayService) {
            val updateAction = Runnable {
                try {
                    val targetUntouchable = isTemporarilyUntouchable
                    val root = instance.overlayRoot ?: return@Runnable
                    val params = instance.windowLayoutParams ?: return@Runnable
                    val wasUntouchable = (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
                    if (targetUntouchable == wasUntouchable) return@Runnable

                    if (targetUntouchable) {
                        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    } else {
                        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                    }
                    instance.safeUpdateViewLayout(root, params)
                    Log.d(TAG, "Floating overlay setTemporarilyUntouchable=$targetUntouchable (flags=${params.flags})")
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to update overlay touchable state ($isTemporarilyUntouchable): ${e.message}")
                }
            }

            if (Looper.myLooper() == Looper.getMainLooper()) {
                updateAction.run()
            } else {
                instance.mainHandler.post(updateAction)
            }
        }

        /**
         * Sets whether the floating overlay window is temporarily untouchable.
         * When untouchable is true, FLAG_NOT_TOUCHABLE is added to windowLayoutParams so that
         * synthesized coordinate taps (dispatchGesture) pass straight through to underlying
         * Rapido buttons without triggering the overlay's touch listener.
         * Includes an automatic 2000ms safety reset timer so FLAG_NOT_TOUCHABLE can never remain stuck.
         */
        fun setTemporarilyUntouchable(untouchable: Boolean) {
            isTemporarilyUntouchable = untouchable
            val instance = activeInstance ?: return
            instance.mainHandler.removeCallbacks(untouchableSafetyResetRunnable)
            if (untouchable) {
                instance.mainHandler.postDelayed(untouchableSafetyResetRunnable, UNTOUCHABLE_SAFETY_TIMEOUT_MS)
            }
            if (!isServiceRunning) return
            applyTouchabilityToInstance(instance)
        }

        /**
         * Returns the current on-screen bounds of the floating overlay window,
         * or null if the service is not active or the overlay is not attached.
         */
        fun getCurrentOverlayBoundsOnScreen(): Rect? {
            val instance = activeInstance ?: return null
            if (!isServiceRunning || !instance.isViewAttached) return null
            val root = instance.overlayRoot ?: return null
            val params = instance.windowLayoutParams ?: return null
            val loc = IntArray(2)
            try {
                root.getLocationOnScreen(loc)
            } catch (_: Throwable) {}
            val x = if (loc[0] != 0) loc[0] else params.x
            val y = if (loc[1] != 0) loc[1] else params.y
            val fallbackSizePx = try {
                root.resources?.displayMetrics?.density?.let { (70f * it).roundToInt() } ?: 150
            } catch (_: Throwable) {
                150
            }
            val w = if (root.width > 0) root.width else (if (params.width > 0) params.width else fallbackSizePx)
            val h = if (root.height > 0) root.height else (if (params.height > 0) params.height else fallbackSizePx)
            return Rect(x, y, x + w, y + h)
        }

        @VisibleForTesting
        internal fun setActiveInstanceForTesting(service: FloatingOverlayService?) {
            activeInstance?.mainHandler?.removeCallbacks(untouchableSafetyResetRunnable)
            activeInstance = service
            isServiceRunning = (service != null)
            isTemporarilyUntouchable = false
        }

        /**
         * Communicates a newly accepted fare to update the center badge in-process without startService.
         */
        fun updateFare(context: Context, fare: Double) {
            if (!isServiceRunning) return
            val instance = activeInstance ?: return
            instance.mainHandler.post {
                if (isServiceRunning) {
                    instance.updateFareText(fare)
                }
            }
        }

        internal data class OverlayDragBounds(
            val minX: Int,
            val minY: Int,
            val maxX: Int,
            val maxY: Int
        )

        internal fun computeOverlayDragBounds(
            screenWidthPx: Int,
            screenHeightPx: Int,
            insetLeftPx: Int,
            insetTopPx: Int,
            insetRightPx: Int,
            insetBottomPx: Int,
            buttonSizePx: Int
        ): OverlayDragBounds {
            val minX = insetLeftPx.coerceAtLeast(0)
            val minY = insetTopPx.coerceAtLeast(0)
            val maxX = (screenWidthPx - insetRightPx - buttonSizePx).coerceAtLeast(minX)
            val maxY = (screenHeightPx - insetBottomPx - buttonSizePx).coerceAtLeast(minY)
            return OverlayDragBounds(minX = minX, minY = minY, maxX = maxX, maxY = maxY)
        }
    }

    var windowManager: WindowManager? = null
        internal set
    var overlayRoot: FrameLayout? = null
        internal set
    var overlayCard: LinearLayout? = null
        internal set
    var tvFare: TextView? = null
        internal set
    var tvMode: TextView? = null
        internal set
    var windowLayoutParams: WindowManager.LayoutParams? = null
        internal set

    var isViewAttached = false
        internal set
    internal var voiceAutoEnabledByOverlay = false
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    internal val mainHandler = Handler(Looper.getMainLooper())

    private val accessVerificationRunnable = object : Runnable {
        override fun run() {
            val status = LicenseManager.accessStatus.value
            if (status is AccessStatus.Loading) {
                // If cloud synchronization is still loading, postpone check
                mainHandler.postDelayed(this, 10_000L)
                return
            }
            if (!LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY)) {
                Log.w(TAG, "Periodic check: Floating overlay access expired in background. Dismissing floating overlay.")
                removeOverlayView()
                stopSelf()
                return
            }
            mainHandler.postDelayed(this, 30_000L) // Re-evaluate every 30 seconds
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun getSystemBarInsetsPx(): IntArray {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            return try {
                val insets = wm.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
                intArrayOf(insets.left, insets.top, insets.right, insets.bottom)
            } catch (_: Throwable) {
                getLegacySystemBarInsetsPx()
            }
        }
        return getLegacySystemBarInsetsPx()
    }

    private fun getLegacySystemBarInsetsPx(): IntArray {
        val statusBarResId = resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusBarHeight = if (statusBarResId > 0) {
            resources.getDimensionPixelSize(statusBarResId)
        } else {
            dpToPx(24f)
        }
        val navBarResId = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val navBarHeight = if (navBarResId > 0) {
            resources.getDimensionPixelSize(navBarResId)
        } else {
            0
        }
        return intArrayOf(0, statusBarHeight.coerceAtLeast(dpToPx(24f)), 0, navBarHeight)
    }

    private fun getRawScreenDimensionsPx(): Pair<Int, Int> {
        val wm = windowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun getScreenDimensionsPx(): Pair<Int, Int> {
        val (rawW, rawH) = getRawScreenDimensionsPx()
        val insets = getSystemBarInsetsPx()
        val usableW = (rawW - insets[0] - insets[2]).coerceAtLeast(0)
        val usableH = (rawH - insets[1] - insets[3]).coerceAtLeast(0)
        return usableW to usableH
    }

    private fun getUsableOverlayBoundsPx(buttonSizePx: Int): OverlayDragBounds {
        val (rawW, rawH) = getRawScreenDimensionsPx()
        val insets = getSystemBarInsetsPx()
        return computeOverlayDragBounds(
            screenWidthPx = rawW,
            screenHeightPx = rawH,
            insetLeftPx = insets[0],
            insetTopPx = insets[1],
            insetRightPx = insets[2],
            insetBottomPx = insets[3],
            buttonSizePx = buttonSizePx
        )
    }

    override fun onCreate() {
        super.onCreate()
        isServiceRunning = true
        isTemporarilyUntouchable = false
        activeInstance = this
        mainHandler.removeCallbacks(untouchableSafetyResetRunnable)
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        createNotificationChannel()
        startAsForeground()

        buildOverlayView()
        observeSettingsAndFare()

        // Start continuous 30-second periodic background access verification
        mainHandler.postDelayed(accessVerificationRunnable, 30_000L)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val params = windowLayoutParams ?: return
        val root = overlayRoot ?: return
        if (!isViewAttached || !root.isAttachedToWindow) {
            Log.d(TAG, "onConfigurationChanged: view is detached, skipping layout update")
            return
        }

        val sizePx = dpToPx(70f)
        val bounds = getUsableOverlayBoundsPx(sizePx)

        params.x = params.x.coerceIn(bounds.minX, bounds.maxX)
        params.y = params.y.coerceIn(bounds.minY, bounds.maxY)

        safeUpdateViewLayout(root, params)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        // Strict feature check: dismiss overlay only if not in Loading state and feature is locked
        val currentStatus = LicenseManager.accessStatus.value
        if (currentStatus !is AccessStatus.Loading && !LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY)) {
            Log.i(TAG, "Floating overlay feature not unlocked on startCommand. Stopping FloatingOverlayService.")
            removeOverlayView()
            stopSelf()
            return START_NOT_STICKY
        }

        // Check if Master Automation or Floating Toggle are disabled
        val masterOn = AppSettings.isAutoAcceptEnabled(this)
        val overlayOn = AppSettings.isFloatingOverlayEnabled(this)
        val canDraw = PermissionUtils.canDrawOverlays(this)

        if (!masterOn || !overlayOn || !canDraw) {
            Log.i(TAG, "Overlay visibility criteria not satisfied on startCommand. Stopping service.")
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent?.hasExtra(EXTRA_FARE) == true) {
            val fare = intent.getDoubleExtra(EXTRA_FARE, -1.0)
            if (fare >= 0) {
                updateFareText(fare)
                Log.d(TAG, "Floating overlay received fare intent: ₹ $fare and refreshed tvFare UI")
            }
        }

        ensureOverlayAttached()
        setTemporarilyUntouchable(false)
        return START_STICKY
    }

    /**
     * Constructs the draggable overlay button programmatically.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun buildOverlayView() {
        val sizePx = dpToPx(70f)

        // Root container for gesture hit testing and padding
        overlayRoot = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
            clipChildren = false
            clipToPadding = false
        }

        // Circular Floating Button
        overlayCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(sizePx, sizePx).apply {
                gravity = Gravity.CENTER
            }
            setPadding(dpToPx(4f), dpToPx(6f), dpToPx(4f), dpToPx(6f))
            elevation = dpToPx(8f).toFloat()
        }

        // Center Dynamic Text (Last Accepted Fare)
        tvFare = TextView(this).apply {
            text = formatFare(AppSettings.getLastAcceptedFare())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
        }

        // Mode Status Badge (AUTO vs VOICE)
        tvMode = TextView(this).apply {
            text = if (AppSettings.isAutoClickEnabled(this@FloatingOverlayService)) "AUTO" else "VOICE"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            setPadding(dpToPx(4f), dpToPx(1f), dpToPx(4f), dpToPx(1f))
            background = createBadgeBackground()
        }

        overlayCard?.addView(tvFare)
        overlayCard?.addView(tvMode)
        overlayRoot?.addView(overlayCard)

        // Prepare Window Layout Params
        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val usableBounds = getUsableOverlayBoundsPx(sizePx)

        // Position: right edge within safe insets, ~32% down usable area
        val initialX = (usableBounds.maxX - dpToPx(16f)).coerceAtLeast(usableBounds.minX)
        val usableHeightSpan = (usableBounds.maxY - usableBounds.minY).coerceAtLeast(0)
        val initialY = (usableBounds.minY + (usableHeightSpan * 0.32f).roundToInt())
            .coerceIn(usableBounds.minY, usableBounds.maxY)

        windowLayoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            @Suppress("RtlHardcoded")
            gravity = Gravity.TOP or Gravity.LEFT
            x = initialX
            y = initialY
        }

        setupDragAndClick(sizePx)
        updateVisualState(AppSettings.isAutoClickEnabled(this))
    }

    /**
     * Implements responsive touch gestures:
     * - Smooth dragging across screen boundaries
     * - Short Click: Toggles Full Automation (Green) vs Voice-Only Mode (Red)
     * - Long Press: Opens Order Master app
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndClick(buttonSizePx: Int) {
        val root = overlayRoot ?: return
        val card = overlayCard ?: return
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        var downTime = 0L

        var longPressRunnable: Runnable? = null

        root.setOnTouchListener { _, event ->
            val params = windowLayoutParams ?: return@setOnTouchListener false

            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (!isTemporarilyUntouchable &&
                        (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0
                    ) {
                        params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                        safeUpdateViewLayout(root, params)
                    }
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    downTime = System.currentTimeMillis()

                    // Visual touch down feedback
                    card.animate().scaleX(0.92f).scaleY(0.92f).setDuration(100).start()

                    // Schedule long press
                    longPressRunnable = Runnable {
                        if (!isDragging) {
                            performHapticFeedback(strong = true)
                            openOrderMasterApp()
                        }
                    }
                    longPressRunnable?.let { mainHandler.postDelayed(it, 600L) }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()

                    if (!isDragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        isDragging = true
                        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    }

                    if (isDragging) {
                        val dragBounds = getUsableOverlayBoundsPx(buttonSizePx)

                        val newX = (initialX + dx).coerceIn(dragBounds.minX, dragBounds.maxX)
                        val newY = (initialY + dy).coerceIn(dragBounds.minY, dragBounds.maxY)

                        // Avoid redundant WindowManager updates if coordinates haven't changed
                        if (params.x != newX || params.y != newY) {
                            params.x = newX
                            params.y = newY
                            safeUpdateViewLayout(overlayRoot, params)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { mainHandler.removeCallbacks(it) }
                    card.animate().scaleX(1.0f).scaleY(1.0f).setDuration(150).start()

                    val pressDuration = System.currentTimeMillis() - downTime
                    if (!isDragging && pressDuration < 450) {
                        // Regular Click Action: Toggle Mode
                        performHapticFeedback(strong = false)
                        toggleMode()
                    }
                    true
                }

                else -> false
            }
        }
    }

    /**
     * Toggles between Full Automation (Green) and Voice-Only (Red) mode.
     */
    internal fun toggleMode() {
        if (!GlobalAdminManager.canExecuteActions(this)) {
            Toast.makeText(this, "Action blocked: Service is offline or account is suspended.", Toast.LENGTH_SHORT).show()
            updateVisualState(false)
            return
        }

        if (LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)) {
            Toast.makeText(this, "Auto-Click mode is locked by Admin.", Toast.LENGTH_SHORT).show()
            updateVisualState(false)
            return
        }

        if (!LicenseManager.hasAnyAutoAcceptCapability()) {
            Toast.makeText(this, "Unlock at least 1 filter with Points or activate a Pass.", Toast.LENGTH_LONG).show()
            AppSettings.addLog(
                title = "Overlay Blocked - Locked",
                message = "Automation clicks require a Pro Pass, Trial, or at least 1 Points-unlocked filter.",
                severity = LogSeverity.WARNING
            )
            PassManager.openStore(this)
            updateVisualState(false)
            return
        }

        val currentlyAutoClick = AppSettings.isAutoClickEnabled(this)
        if (currentlyAutoClick && !LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE)) {
            Toast.makeText(
                this,
                "Voice Announcements locked \u2014 unlock in Store",
                Toast.LENGTH_LONG
            ).show()
            AppSettings.addLog(
                title = "Voice Mode Locked",
                message = "Voice Announcements feature is locked; keeping Full Automation active.",
                severity = LogSeverity.WARNING
            )
            updateVisualState(true)
            return
        }

        val nextIsAutoClick = AppSettings.toggleAutoClick(this)
        if (!nextIsAutoClick &&
            LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE) &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.TTS_VOICE) &&
            !AppSettings.isVoiceAnnouncerEnabled(this)
        ) {
            AppSettings.setVoiceAnnouncerEnabled(this, true)
            voiceAutoEnabledByOverlay = true
        } else if (nextIsAutoClick && voiceAutoEnabledByOverlay) {
            AppSettings.setVoiceAnnouncerEnabled(this, false)
            voiceAutoEnabledByOverlay = false
        }
        updateVisualState(nextIsAutoClick)

        val message = if (nextIsAutoClick) {
            "Full Automation Active (Auto-Click ON)"
        } else {
            "Voice-Only Mode Active (TTS Spoken Alerts Only)"
        }

        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        AppSettings.addLog(
            title = if (nextIsAutoClick) "Mode: Full Automation" else "Mode: Voice-Only",
            message = "Captain toggled automation mode via Floating Overlay button.",
            severity = LogSeverity.INFO
        )
    }

    @androidx.annotation.VisibleForTesting
    internal fun getModeBadgeTextForTesting(): String = tvMode?.text?.toString() ?: ""

    /**
     * Updates the button background color and sub-badge:
     * - Green: Full Automation Mode ("AUTO")
     * - Red: Voice-Only Mode ("VOICE") when TTS Voice is unlocked & enabled,
     *        "PAUSED" when TTS Voice is unlocked but voice announcer is OFF,
     *        or "LOCK" when unentitled/locked
     */
    internal fun updateVisualState(isAutoClickEnabled: Boolean) {
        val isLicensed = LicenseManager.hasAnyAutoAcceptCapability()
        val effectiveAutoClick = isLicensed &&
            isAutoClickEnabled &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.AUTO_CLICK)
        val isVoiceUnlocked = LicenseManager.isFeatureUnlocked(FeatureIds.TTS_VOICE) &&
            !LicenseManager.isFeatureLockedByAdmin(FeatureIds.TTS_VOICE)
        val isVoiceActive = isVoiceUnlocked && AppSettings.isVoiceAnnouncerEnabled(this)

        val bgColor = if (effectiveAutoClick) COLOR_FULL_AUTO_BG else COLOR_VOICE_ONLY_BG
        val strokeColor = if (effectiveAutoClick) COLOR_FULL_AUTO_BORDER else COLOR_VOICE_ONLY_BORDER

        val bgDrawable = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bgColor)
            setStroke(dpToPx(2f), strokeColor)
        }

        overlayCard?.background = bgDrawable
        tvMode?.text = when {
            !isLicensed -> "LOCK"
            effectiveAutoClick -> "AUTO"
            isVoiceActive -> "VOICE"
            isVoiceUnlocked -> "PAUSED"
            else -> "LOCK"
        }
    }

    /**
     * Formats fare into currency format (e.g., "₹ 150") or "--" if null.
     */
    private fun formatFare(fare: Double?): String {
        return if (fare != null && fare > 0) {
            "\u20B9${fare.toInt()}"
        } else {
            "--"
        }
    }

    /**
     * Dynamically updates fare in center text.
     * Enforces strict single UI-thread execution, cancels any ongoing scaling animations,
     * explicitly resets the TextView buffer before setting the new formatted fare string,
     * and forces an immediate layout recalculation and redraw to eliminate text mixing or ghosting.
     */
    private fun updateFareText(fare: Double?) {
        val runnable = Runnable {
            val tv = tvFare ?: return@Runnable
            val text = formatFare(fare)

            // Cancel any pending animations to reset transformation matrix
            tv.animate().cancel()
            tv.scaleX = 1.0f
            tv.scaleY = 1.0f

            // Safeguard: explicitly reset previous text before writing the new fare
            tv.text = ""
            tv.text = text
            tv.requestLayout()
            tv.invalidate()

            // Subtle pulse animation on new fare update
            tv.animate()
                .scaleX(1.15f)
                .scaleY(1.15f)
                .setDuration(120)
                .withEndAction {
                    tv.animate()
                        .scaleX(1.0f)
                        .scaleY(1.0f)
                        .setDuration(120)
                        .start()
                }
                .start()
        }

        if (Looper.myLooper() == Looper.getMainLooper()) {
            runnable.run()
        } else {
            mainHandler.post(runnable)
        }
    }

    /**
     * Observes reactive AppSettings & Session Fare StateFlows.
     * Automatically stops and hides the overlay when Master Toggle or Floating Toggle is disabled.
     */
    private fun observeSettingsAndFare() {
        serviceScope.launch {
            AppSettings.settingsState.collectLatest { state ->
                val masterOn = state.isAutoAcceptEnabled
                val overlayOn = state.isFloatingOverlayEnabled

                // Specification Rule 2: Floating Button must ONLY be visible when Master ON + Floating ON
                if (!masterOn || !overlayOn) {
                    Log.i(TAG, "Settings changed: Master=$masterOn, Overlay=$overlayOn. Stopping FloatingOverlayService.")
                    stopSelf()
                    return@collectLatest
                }

                updateVisualState(state.isAutoClickEnabled)
            }
        }

        serviceScope.launch(Dispatchers.Main) {
            AppSettings.lastAcceptedFareFlow.collectLatest { fare ->
                updateFareText(fare)
            }
        }

        serviceScope.launch {
            combine(
                LicenseManager.accessStatus,
                LicenseManager.unlockedFeatures,
                LicenseManager.lockedFeatures
            ) { status, _, _ ->
                status
            }.collectLatest { status ->
                if (status !is AccessStatus.Loading &&
                    !LicenseManager.isFeatureUnlocked(FeatureIds.FLOATING_OVERLAY)
                ) {
                    Log.w(TAG, "Floating overlay access unavailable (status=$status). Removing overlay view and stopping service.")
                    removeOverlayView()
                    stopSelf()
                } else {
                    updateVisualState(AppSettings.isAutoClickEnabled(this@FloatingOverlayService))
                }
            }
        }
    }

    /**
     * Safely updates WindowManager layout parameters, strictly verifying attachment state
     * to eliminate BadTokenException and IllegalArgumentException crashes during rotations or teardown.
     */
    internal fun safeUpdateViewLayout(view: View?, params: WindowManager.LayoutParams?) {
        if (view == null || params == null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { safeUpdateViewLayout(view, params) }
            return
        }
        if (!isViewAttached || !view.isAttachedToWindow || view.windowToken == null) {
            Log.d(TAG, "safeUpdateViewLayout: view not attached or windowToken is null (isViewAttached=$isViewAttached, isAttachedToWindow=${view.isAttachedToWindow}, windowToken=${view.windowToken}). Skipping update.")
            return
        }
        try {
            windowManager?.updateViewLayout(view, params)
        } catch (e: WindowManager.BadTokenException) {
            Log.w(TAG, "BadTokenException in updateViewLayout: ${e.message}")
            isViewAttached = false
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "IllegalArgumentException in updateViewLayout (view detached): ${e.message}")
            isViewAttached = false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "IllegalStateException in updateViewLayout: ${e.message}")
            isViewAttached = false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to update overlay view layout: ${e.message}")
        }
    }

    /**
     * Attaches the overlay to WindowManager if not already attached.
     */
    private fun ensureOverlayAttached() {
        val root = overlayRoot ?: return
        val params = windowLayoutParams ?: return
        val wm = windowManager ?: return

        if (!isTemporarilyUntouchable) {
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        }

        if (!isViewAttached && !root.isAttachedToWindow) {
            try {
                wm.addView(root, params)
                isViewAttached = true
                Log.d(TAG, "Floating overlay view successfully added to WindowManager.")
            } catch (e: WindowManager.BadTokenException) {
                Log.w(TAG, "BadTokenException attaching overlay window to WindowManager: ${e.message}")
                isViewAttached = false
            } catch (e: IllegalStateException) {
                Log.w(TAG, "IllegalStateException attaching overlay window: ${e.message}")
                isViewAttached = root.isAttachedToWindow
            } catch (e: Exception) {
                Log.e(TAG, "Failed to attach overlay window to WindowManager", e)
                isViewAttached = false
            }
        }
    }

    /**
     * Removes the overlay view safely.
     */
    private fun removeOverlayView() {
        val root = overlayRoot
        try {
            if (root != null && root.isAttachedToWindow && root.windowToken != null) {
                try {
                    windowManager?.removeView(root)
                    Log.d(TAG, "Floating overlay view removed from WindowManager.")
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "IllegalArgumentException removing overlay view (already detached): ${e.message}")
                } catch (e: Exception) {
                    Log.w(TAG, "Error removing overlay view: ${e.message}")
                }
            } else if (root != null) {
                try {
                    windowManager?.removeViewImmediate(root)
                    Log.d(TAG, "Floating overlay view removed immediately from WindowManager.")
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "IllegalArgumentException in removeViewImmediate (already detached): ${e.message}")
                } catch (e: Exception) {
                    Log.w(TAG, "Error in removeViewImmediate: ${e.message}")
                }
            }
        } finally {
            isViewAttached = false
        }
    }

    private fun openOrderMasterApp() {
        try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            if (launchIntent != null) {
                startActivity(launchIntent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch main app from overlay", e)
        }
    }

    private fun performHapticFeedback(strong: Boolean) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? android.os.VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (strong) {
                    VibrationEffect.createOneShot(70, VibrationEffect.DEFAULT_AMPLITUDE)
                } else {
                    VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                vibrator?.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(if (strong) 70 else 35)
            }
        } catch (_: Exception) {}
    }

    private fun createBadgeBackground(): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpToPx(6f).toFloat()
            setColor(Color.parseColor("#40000000")) // 25% black tint
        }
    }

    private fun dpToPx(dp: Float): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dp,
            resources.displayMetrics
        ).roundToInt()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Order Master Overlay",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps the Order Master floating overlay button active over driver apps"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.createNotificationChannel(channel)
        }
    }

    private fun startAsForeground() {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Order Master Overlay Active")
            .setContentText("Floating control button is active. Tap to open app.")
            .setSmallIcon(R.drawable.ic_notification_bolt)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    // Attempt with ONLY FOREGROUND_SERVICE_TYPE_SPECIAL_USE as primary type via ServiceCompat
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                    Log.d(TAG, "Foreground service started with FOREGROUND_SERVICE_TYPE_SPECIAL_USE via ServiceCompat")
                } catch (e: SecurityException) {
                    Log.w(TAG, "SecurityException starting with SPECIAL_USE: ${e.message}. Falling back to DATA_SYNC...")
                    attemptDataSyncFallback(notification)
                } catch (e: IllegalArgumentException) {
                    Log.w(TAG, "IllegalArgumentException starting with SPECIAL_USE: ${e.message}. Falling back to DATA_SYNC...")
                    attemptDataSyncFallback(notification)
                } catch (e: IllegalStateException) {
                    // Specifically handles ForegroundServiceStartNotAllowedException on Android 12+ / 14+ (API 31+)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is android.app.ForegroundServiceStartNotAllowedException) {
                        Log.w(TAG, "ForegroundServiceStartNotAllowedException on Android 14+ / OEM device: ${e.message}. Falling back to DATA_SYNC...")
                    } else {
                        Log.w(TAG, "IllegalStateException with SPECIAL_USE: ${e.message}. Falling back to DATA_SYNC...")
                    }
                    attemptDataSyncFallback(notification)
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    ServiceCompat.startForeground(
                        this,
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    )
                    Log.d(TAG, "Foreground service started with FOREGROUND_SERVICE_TYPE_DATA_SYNC via ServiceCompat")
                } catch (t: Throwable) {
                    Log.w(TAG, "Error starting foreground service with DATA_SYNC: ${t.message}")
                    handleForegroundStartFailure()
                }
            } else {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    0
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Unexpected error in startAsForeground: ${t.message}", t)
            handleForegroundStartFailure()
        }
    }

    private fun attemptDataSyncFallback(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
                Log.d(TAG, "Fallback to FOREGROUND_SERVICE_TYPE_DATA_SYNC succeeded.")
            } else {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    0
                )
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "SecurityException in DATA_SYNC fallback: ${e.message}")
            handleForegroundStartFailure()
        } catch (e: IllegalStateException) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is android.app.ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "ForegroundServiceStartNotAllowedException caught on OEM background launch restriction (Xiaomi/Vivo/Oppo): ${e.message}")
            } else {
                Log.w(TAG, "IllegalStateException in DATA_SYNC fallback: ${e.message}")
            }
            handleForegroundStartFailure()
        } catch (t: Throwable) {
            Log.e(TAG, "All foreground service start attempts failed: ${t.message}", t)
            handleForegroundStartFailure()
        }
    }

    private fun handleForegroundStartFailure() {
        Log.w(TAG, "OEM background execution limits / ForegroundServiceStartNotAllowedException prevented foreground start. Performing graceful fallback teardown without app crash.")
        try {
            removeOverlayView()
        } catch (_: Throwable) {}
        try {
            stopSelf()
        } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        isTemporarilyUntouchable = false
        voiceAutoEnabledByOverlay = false
        if (activeInstance === this) {
            activeInstance = null
        }
        try {
            serviceScope.cancel()
        } catch (_: Throwable) {}
        try {
            mainHandler.removeCallbacksAndMessages(null)
        } catch (_: Throwable) {}
        try {
            removeOverlayView()
        } catch (_: Throwable) {}
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Notice stopping foreground in onDestroy: ${t.message}")
        }
        Log.d(TAG, "FloatingOverlayService destroyed.")
    }
}
