package com.example

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.example.auth.GoogleAuthManager
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Data model for In-App Popup Messages.
 */
data class InAppMessage(
    val id: String,
    val title: String,
    val message: String,
    val targetUid: String? = null,
    val timestamp: Long = 0L,
    val displayType: String? = null
)

/**
 * InAppMessageManager
 *
 * Real-time listener and manager for in-app popups and broadcast messages:
 * 1. Global Messages (`global_messages` collection) -> broadcast to all users, with strict
 *    defense-in-depth `targetUid` filtering (allows only blank/null, "ALL", or current user's UID).
 * 2. Targeted Messages (`users/{uid}/messages` subcollection) -> specific to current user.
 * 3. Deduplicates by `messageId` across both streams and records dismissed/notified IDs in SharedPreferences.
 */
object InAppMessageManager {

    private const val TAG = "InAppMessageManager"
    private const val PREFS_NAME = "in_app_messages_prefs"
    private const val KEY_DISMISSED_IDS = "dismissed_message_ids"
    private const val KEY_NOTIFIED_IDS = "notified_msg_ids"
    private const val ADMIN_NOTIFICATION_ID_BASE = 20_000
    private const val ADMIN_NOTIFICATION_ID_MOD = 10_000
    const val EXTRA_ADMIN_MESSAGE_ID = "extra_admin_message_id"

    private const val COLL_GLOBAL_MESSAGES = "global_messages"
    private const val COLL_USERS = "users"
    private const val COLL_USER_MESSAGES = "messages"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val isInitialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var bypassUiDelayForTesting: Boolean = false

    private var globalListener: ListenerRegistration? = null
    private var userMessageListener: ListenerRegistration? = null
    private var activeMessageUid: String? = null
    private var activeAuthUid: String? = null
    private val listenerLock = Any()

    // Cache of dismissed message IDs
    private val dismissedIds = mutableSetOf<String>()

    // Cache of message IDs already posted to the Android system status bar
    private val notifiedIds = mutableSetOf<String>()

    // Current message to display as an AlertDialog popup
    private val _activeMessage = MutableStateFlow<InAppMessage?>(null)
    val activeMessage: StateFlow<InAppMessage?> = _activeMessage.asStateFlow()

    // Queue of pending messages to display sequentially
    private val pendingQueue = mutableListOf<InAppMessage>()
    private val queueLock = Any()
    private var nextMessageJob: Job? = null

    private fun isFirebaseReady(context: Context): Boolean {
        if (FirebaseApp.getApps(context).isNotEmpty()) return true
        return try {
            FirebaseApp.initializeApp(context) != null
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseApp could not be initialized: ${e.message}")
            false
        }
    }

    /**
     * Strict defense-in-depth recipient check for `global_messages` documents.
     * Allows ONLY documents where `targetUid` is missing/blank, `"ALL"` (case-insensitive),
     * or exact-matches `currentUid`. Silently drops any document addressed to another user.
     */
    @VisibleForTesting
    internal fun isGlobalMessageAllowedForUser(targetUid: String?, currentUid: String?): Boolean {
        val normalizedTarget = targetUid?.trim()
        if (normalizedTarget.isNullOrEmpty()) return true
        if (normalizedTarget.equals("ALL", ignoreCase = true)) return true
        val normalizedCurrent = currentUid?.trim()
        return !normalizedCurrent.isNullOrEmpty() && normalizedTarget == normalizedCurrent
    }

    @VisibleForTesting
    internal fun resolveUserMessageDocId(authUid: String, resolvedUserDocId: String?): String {
        return resolvedUserDocId?.trim()?.takeIf { it.isNotBlank() } ?: authUid.trim()
    }

    @VisibleForTesting
    internal fun isMessageAllowedForUserOrResolvedDoc(
        targetUid: String?,
        currentUid: String?,
        resolvedUserDocId: String? = null
    ): Boolean {
        if (isGlobalMessageAllowedForUser(targetUid, currentUid)) return true
        val normalizedTarget = targetUid?.trim() ?: return false
        val normalizedResolved = resolvedUserDocId?.trim()
        return !normalizedResolved.isNullOrEmpty() && normalizedTarget == normalizedResolved
    }

    @VisibleForTesting
    internal fun shouldPostSystemNotification(isUserMessage: Boolean, displayType: String?): Boolean {
        val normalized = displayType?.trim()?.uppercase()
        if (normalized == "SYSTEM_NOTIFICATION" || normalized == "BOTH") return true
        if (normalized == "IN_APP_ONLY") return false
        return isUserMessage
    }

    @VisibleForTesting
    internal fun computeNotificationId(messageId: String): Int {
        return ADMIN_NOTIFICATION_ID_BASE + ((messageId.hashCode() and 0x7FFFFFFF) % ADMIN_NOTIFICATION_ID_MOD)
    }

    /**
     * Parses, recipient-filters, and enqueues a document from `global_messages`.
     * Returns `true` if the message was accepted and enqueued, or `false` if silently dropped,
     * blank, already dismissed, or deduplicated across streams.
     */
    @VisibleForTesting
    internal fun processGlobalMessageDocument(
        id: String,
        title: String?,
        message: String?,
        targetUid: String?,
        timestamp: Long,
        currentUid: String?,
        displayType: String? = null
    ): Boolean {
        val cleanId = id.trim()
        val cleanMessage = message?.trim().orEmpty()
        if (cleanId.isEmpty() || cleanMessage.isEmpty()) return false

        if (!isMessageAllowedForUserOrResolvedDoc(targetUid, currentUid, LicenseManager.getResolvedUserDocId())) {
            Log.d(TAG, "Silently dropped global_messages doc $cleanId addressed to another user.")
            return false
        }

        val inAppMsg = InAppMessage(
            id = cleanId,
            title = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Announcement",
            message = cleanMessage,
            targetUid = targetUid?.trim(),
            timestamp = timestamp,
            displayType = displayType?.trim()?.takeIf { it.isNotEmpty() }
        )
        val enqueued = enqueueMessage(inAppMsg)
        if (enqueued && shouldPostSystemNotification(isUserMessage = false, displayType = inAppMsg.displayType)) {
            postSystemNotificationIfNeeded(inAppMsg)
        }
        return enqueued
    }

    /**
     * Parses and enqueues a document from `users/{uid}/messages`, sharing the exact same
     * `messageId` deduplication and dismissal pipeline as `global_messages`.
     */
    @VisibleForTesting
    internal fun processUserMessageDocument(
        id: String,
        title: String?,
        message: String?,
        targetUid: String?,
        timestamp: Long,
        currentUid: String,
        resolvedUserDocId: String? = null,
        displayType: String? = null
    ): Boolean {
        val cleanId = id.trim()
        val cleanMessage = message?.trim().orEmpty()
        val cleanCurrentUid = currentUid.trim()
        if (cleanId.isEmpty() || cleanMessage.isEmpty() || cleanCurrentUid.isEmpty()) return false

        if (!isMessageAllowedForUserOrResolvedDoc(targetUid, cleanCurrentUid, resolvedUserDocId)) {
            Log.d(TAG, "Silently dropped user message doc $cleanId with mismatched targetUid.")
            return false
        }

        val inAppMsg = InAppMessage(
            id = cleanId,
            title = title?.trim()?.takeIf { it.isNotEmpty() } ?: "Direct Message",
            message = cleanMessage,
            targetUid = targetUid?.trim()?.takeIf { it.isNotEmpty() } ?: cleanCurrentUid,
            timestamp = timestamp,
            displayType = displayType?.trim()?.takeIf { it.isNotEmpty() }
        )
        val enqueued = enqueueMessage(inAppMsg)
        if (enqueued && shouldPostSystemNotification(isUserMessage = true, displayType = inAppMsg.displayType)) {
            postSystemNotificationIfNeeded(inAppMsg)
        }
        return enqueued
    }

    /**
     * Initializes the manager with the application context.
     * Loads dismissed and notified IDs from SharedPreferences and sets up Firestore real-time listeners.
     */
    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx

        if (isInitialized.compareAndSet(false, true)) {
            loadDismissedIds(ctx)
            loadNotifiedIds(ctx)

            // Observe auth state and resolvedUserDocId strictly so Firestore listeners track in-place doc replacements
            scope.launch {
                combine(
                    GoogleAuthManager.userAuthState,
                    LicenseManager.resolvedUserDocIdFlow
                ) { authState, resolvedDocId ->
                    authState to resolvedDocId
                }.collect { (authState, resolvedDocId) ->
                    val uid = authState.uid ?: try {
                        if (isFirebaseReady(ctx)) {
                            FirebaseAuth.getInstance().currentUser?.uid
                        } else null
                    } catch (e: Exception) {
                        Log.w(TAG, "Could not resolve current Firebase UID: ${e.message}")
                        null
                    }

                    if (authState.isLoggedIn && !uid.isNullOrBlank() && isFirebaseReady(ctx)) {
                        startGlobalMessageListener(ctx, uid)
                        val targetDocId = resolveUserMessageDocId(
                            authUid = uid,
                            resolvedUserDocId = resolvedDocId ?: LicenseManager.getResolvedUserDocId()
                        )
                        startUserMessageListener(ctx, targetDocId, uid)
                    } else {
                        stopGlobalMessageListener()
                        stopUserMessageListener()
                        clearPendingQueueInMemory()
                    }
                }
            }
        }
    }

    private fun loadDismissedIds(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedSet = prefs.getStringSet(KEY_DISMISSED_IDS, emptySet()) ?: emptySet()
        synchronized(dismissedIds) {
            dismissedIds.clear()
            dismissedIds.addAll(savedSet)
        }
    }

    private fun loadNotifiedIds(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedSet = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()) ?: emptySet()
        synchronized(notifiedIds) {
            notifiedIds.clear()
            notifiedIds.addAll(savedSet)
        }
    }

    private fun markMessageDismissedLocally(messageId: String) {
        val snapshotSet = synchronized(dismissedIds) {
            dismissedIds.add(messageId)
            dismissedIds.toSet()
        }
        val ctx = appContext ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_DISMISSED_IDS, snapshotSet).apply()
    }

    private fun markMessageNotifiedLocally(messageId: String) {
        val snapshotSet = synchronized(notifiedIds) {
            notifiedIds.add(messageId)
            notifiedIds.toSet()
        }
        val ctx = appContext ?: return
        val prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putStringSet(KEY_NOTIFIED_IDS, snapshotSet).apply()
    }

    fun isMessageDismissed(messageId: String): Boolean {
        return synchronized(dismissedIds) {
            dismissedIds.contains(messageId)
        }
    }

    fun isMessageNotified(messageId: String): Boolean {
        return synchronized(notifiedIds) {
            notifiedIds.contains(messageId)
        }
    }

    private fun ensureAdminNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = context.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(OrderMasterApplication.ADMIN_MESSAGES_CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        OrderMasterApplication.ADMIN_MESSAGES_CHANNEL_ID,
                        "Admin & Support Alerts",
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = "Important announcements, direct admin notices, and support ticket replies"
                        enableLights(true)
                        enableVibration(true)
                        setShowBadge(true)
                    }
                    nm.createNotificationChannel(channel)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Unable to ensure admin notification channel: ${e.message}")
            }
        }
    }

    @VisibleForTesting
    internal fun postSystemNotificationIfNeeded(message: InAppMessage): Boolean {
        if (message.id.isBlank() || message.message.isBlank()) return false
        if (isMessageDismissed(message.id) || isMessageNotified(message.id)) return false

        val ctx = appContext ?: return false
        return try {
            if (!PermissionUtils.areNotificationsEnabled(ctx)) {
                Log.d(TAG, "Skipping system notification for ${message.id}: POST_NOTIFICATIONS not granted.")
                return false
            }

            ensureAdminNotificationChannel(ctx)

            val notificationId = computeNotificationId(message.id)
            val launchIntent = Intent(ctx, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_ADMIN_MESSAGE_ID, message.id)
            }
            val pendingIntent = PendingIntent.getActivity(
                ctx,
                notificationId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(ctx, OrderMasterApplication.ADMIN_MESSAGES_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification_bolt)
                .setContentTitle(message.title)
                .setContentText(message.message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(message.message))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .build()

            NotificationManagerCompat.from(ctx).notify(notificationId, notification)
            markMessageNotifiedLocally(message.id)
            Log.i(TAG, "Posted system notification for admin/support message: ${message.id}")
            true
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException posting system notification for ${message.id}: ${se.message}")
            false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to post system notification for ${message.id}: ${e.message}")
            false
        }
    }

    private fun cancelSystemNotification(messageId: String) {
        val ctx = appContext ?: return
        try {
            NotificationManagerCompat.from(ctx).cancel(computeNotificationId(messageId))
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException cancelling notification for $messageId: ${se.message}")
        } catch (e: Exception) {
            Log.w(TAG, "Unable to cancel notification for $messageId: ${e.message}")
        }
    }

    /**
     * Called when the user clicks "Dismiss" on the popup.
     * Records the message ID locally so it is never shown again,
     * immediately dismisses the active dialog in Compose, and debounces
     * popping the next queued message to prevent AlertDialog state flicker or freeze.
     */
    fun dismissMessage(messageId: String) {
        markMessageDismissedLocally(messageId)
        markMessageNotifiedLocally(messageId)
        cancelSystemNotification(messageId)

        synchronized(queueLock) {
            pendingQueue.removeAll { it.id == messageId }
        }

        // Step 1: Immediately clear active message so Compose cleans up the exiting dialog
        _activeMessage.value = null

        if (bypassUiDelayForTesting) {
            synchronized(queueLock) {
                val next = pendingQueue.firstOrNull { !isMessageDismissed(it.id) }
                if (next != null) {
                    _activeMessage.value = next
                }
            }
            return
        }

        // Step 2: Debounce popping the next queued message by 300ms to allow Compose dialog exit transition to finish cleanly
        nextMessageJob?.cancel()
        nextMessageJob = scope.launch(Dispatchers.Main) {
            delay(300L)
            synchronized(queueLock) {
                if (_activeMessage.value == null) {
                    val next = pendingQueue.firstOrNull { !isMessageDismissed(it.id) }
                    if (next != null) {
                        _activeMessage.value = next
                        Log.d(TAG, "Popped next in-app message after debounce: ${next.id} - ${next.title}")
                    }
                }
            }
        }
    }

    /**
     * Enqueues a message to be shown if it hasn't been dismissed, isn't currently active,
     * and isn't already queued (deduplicating across `global_messages` and `users/{uid}/messages`).
     */
    private fun enqueueMessage(message: InAppMessage): Boolean {
        if (message.id.isBlank() || message.message.isBlank()) return false
        if (isMessageDismissed(message.id)) return false

        val shouldPromoteImmediately: Boolean
        synchronized(queueLock) {
            if (_activeMessage.value?.id == message.id || pendingQueue.any { it.id == message.id }) {
                return false
            }
            pendingQueue.add(message)
            if (bypassUiDelayForTesting && _activeMessage.value == null) {
                _activeMessage.value = pendingQueue.firstOrNull { !isMessageDismissed(it.id) }
                shouldPromoteImmediately = false
            } else {
                shouldPromoteImmediately = _activeMessage.value == null
            }
        }

        if (shouldPromoteImmediately) {
            nextMessageJob?.cancel()
            nextMessageJob = scope.launch(Dispatchers.Main) {
                delay(150L)
                synchronized(queueLock) {
                    if (_activeMessage.value == null) {
                        _activeMessage.value = pendingQueue.firstOrNull { !isMessageDismissed(it.id) }
                    }
                }
            }
        }
        return true
    }

    private fun clearPendingQueueInMemory() {
        nextMessageJob?.cancel()
        nextMessageJob = null
        synchronized(queueLock) {
            pendingQueue.clear()
            _activeMessage.value = null
        }
    }

    /**
     * Real-time listener for `global_messages` collection.
     * Applies strict client-side `targetUid` recipient filtering so legacy targeted documents
     * addressed to other users are silently dropped.
     */
    private fun startGlobalMessageListener(context: Context, fallbackUid: String? = null) {
        if (!isFirebaseReady(context)) return
        val initialUid = try {
            FirebaseAuth.getInstance().currentUser?.uid
        } catch (_: Exception) {
            null
        } ?: fallbackUid
        if (initialUid.isNullOrBlank()) return

        synchronized(listenerLock) {
            if (globalListener != null) return
            try {
                val db = FirebaseFirestore.getInstance()
                globalListener = db.collection(COLL_GLOBAL_MESSAGES)
                    .orderBy("timestamp", Query.Direction.DESCENDING)
                    .limit(10)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.w(TAG, "Global messages listener error: ${error.message}")
                            return@addSnapshotListener
                        }

                        val liveCurrentUid = try {
                            FirebaseAuth.getInstance().currentUser?.uid
                        } catch (_: Exception) {
                            null
                        } ?: activeAuthUid ?: initialUid

                        snapshot?.documents?.forEach { doc ->
                            val timestamp = doc.getTimestamp("timestamp")?.toDate()?.time
                                ?: doc.getLong("timestamp")
                                ?: 0L
                            val displayType = doc.getString("displayType")
                            processGlobalMessageDocument(
                                id = doc.id,
                                title = doc.getString("title"),
                                message = doc.getString("message"),
                                targetUid = doc.getString("targetUid"),
                                timestamp = timestamp,
                                currentUid = liveCurrentUid,
                                displayType = displayType
                            )
                        }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start global message listener: ${e.message}", e)
            }
        }
    }

    /**
     * Real-time listener for targeted messages: `users/{targetDocId}/messages`
     * Supports in-place replaced user document IDs while keeping [authUid] as canonical identity.
     */
    private fun startUserMessageListener(
        context: Context,
        targetDocId: String,
        authUid: String = targetDocId
    ) {
        if (!isFirebaseReady(context) || targetDocId.isBlank() || authUid.isBlank()) return

        synchronized(listenerLock) {
            if (activeMessageUid == targetDocId && activeAuthUid == authUid && userMessageListener != null) return
            try {
                val db = FirebaseFirestore.getInstance()
                userMessageListener?.remove()
                activeMessageUid = targetDocId
                activeAuthUid = authUid
                val fallbackChecked = AtomicBoolean(false)
                userMessageListener = db.collection(COLL_USERS)
                    .document(targetDocId)
                    .collection(COLL_USER_MESSAGES)
                    .orderBy("timestamp", Query.Direction.DESCENDING)
                    .limit(10)
                    .addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.w(TAG, "User messages listener error on users/$targetDocId: ${error.message}")
                            if (targetDocId == authUid && fallbackChecked.compareAndSet(false, true)) {
                                scope.launch {
                                    val resolved = LicenseManager.getResolvedUserDocId()
                                        ?.takeIf { it.isNotBlank() && it != authUid }
                                        ?: try {
                                            db.collection(COLL_USERS)
                                                .whereEqualTo("firebaseUid", authUid)
                                                .limit(1)
                                                .get()
                                                .await()
                                                ?.documents
                                                ?.firstOrNull()
                                                ?.id
                                                ?.takeIf { it.isNotBlank() && it != authUid }
                                        } catch (e: Exception) {
                                            Log.w(TAG, "User messages firebaseUid fallback query failed: ${e.message}")
                                            null
                                        }
                                    if (!resolved.isNullOrBlank() && activeAuthUid == authUid) {
                                        LicenseManager.updateResolvedUserDocId(resolved)
                                        startUserMessageListener(context, resolved, authUid)
                                    }
                                }
                            }
                            return@addSnapshotListener
                        }

                        snapshot?.documents?.forEach { doc ->
                            val timestamp = doc.getTimestamp("timestamp")?.toDate()?.time
                                ?: doc.getLong("timestamp")
                                ?: 0L
                            val displayType = doc.getString("displayType")
                            processUserMessageDocument(
                                id = doc.id,
                                title = doc.getString("title"),
                                message = doc.getString("message"),
                                targetUid = doc.getString("targetUid"),
                                timestamp = timestamp,
                                currentUid = authUid,
                                resolvedUserDocId = targetDocId,
                                displayType = displayType
                            )
                        }
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start user message listener: ${e.message}", e)
            }
        }
    }

    private fun stopGlobalMessageListener() {
        synchronized(listenerLock) {
            globalListener?.remove()
            globalListener = null
        }
    }

    private fun stopUserMessageListener() {
        synchronized(listenerLock) {
            userMessageListener?.remove()
            userMessageListener = null
            activeMessageUid = null
            activeAuthUid = null
        }
    }

    @VisibleForTesting
    internal fun getPendingQueueSnapshotForTesting(): List<InAppMessage> {
        return synchronized(queueLock) { pendingQueue.toList() }
    }

    @VisibleForTesting
    internal fun reloadPersistedIdsForTesting(context: Context) {
        appContext = context.applicationContext
        loadDismissedIds(context.applicationContext)
        loadNotifiedIds(context.applicationContext)
    }

    @VisibleForTesting
    internal fun resetForTesting(context: Context? = null, bypassUiDelay: Boolean = true) {
        stopGlobalMessageListener()
        stopUserMessageListener()
        bypassUiDelayForTesting = bypassUiDelay
        nextMessageJob?.cancel()
        nextMessageJob = null
        synchronized(queueLock) {
            pendingQueue.clear()
            _activeMessage.value = null
        }
        synchronized(dismissedIds) {
            dismissedIds.clear()
        }
        synchronized(notifiedIds) {
            notifiedIds.clear()
        }
        if (context != null) {
            appContext = context.applicationContext
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        } else {
            appContext = null
        }
    }
}
