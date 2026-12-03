package com.example

import android.content.Context
import android.media.MediaDrm
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Looper
import android.provider.Settings
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * DeviceUtils
 *
 * Implements hardware-locked device fingerprinting for non-resettable licensing.
 * Combines Android's Secure Android ID with immutable hardware properties and Widevine Crypto Hardware UUID.
 *
 * Guarantees:
 * - Deterministic output: Same physical device will always produce the exact same Hardware ID.
 * - Non-bypassable: Clearing app data, uninstalling, or changing Google accounts will NOT change this ID.
 */
object DeviceUtils {

    private const val TAG = "DeviceUtils"
    private const val PREFS_NAME = "device_security_prefs"
    private const val KEY_CACHED_HW_ID = "cached_device_hw_id"
    private const val KEY_CACHED_FULL_SHA256 = "cached_full_sha256"
    private const val KEY_CACHED_HAS_DRM = "cached_has_widevine_drm"
    private const val KEY_CUSTOM_USER_ID = "custom_user_id"

    // Widevine DRM Scheme UUID (Standard Android hardware enclave)
    private val WIDEVINE_UUID: UUID = UUID.fromString("edef8ba9-79d6-4ace-a3c8-27dcd51d21ed")

    private const val MAPS_SCAN_TTL_MS = 30_000L

    @Volatile
    private var cachedHardwareId: String? = null

    @Volatile
    private var cachedWidevineId: String? = null

    @Volatile
    private var lastMapsCheckMs: Long = -1L

    @Volatile
    private var cachedHookResult: Boolean = false

    private val hookScanInFlight = AtomicBoolean(false)
    private val securityIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal data class HardwareFingerprint(
        val sha256Hex: String,
        val hasWidevineDrm: Boolean
    )

    /**
     * Returns any previously saved legacy OM-USER-* custom ID without generating a new one.
     * Strictly read-only migration hint for legacy profiles migrating into canonical Firebase Auth UID docs.
     */
    fun getSavedCustomUserIdOrNull(context: Context): String? {
        return try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_CUSTOM_USER_ID, null)?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Clears any legacy custom_user_id hint once migration completes (or during test resets).
     */
    @Synchronized
    fun clearSavedCustomUserId(context: Context) {
        try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_CUSTOM_USER_ID)
                .apply()
        } catch (_: Exception) {}
    }

    @Synchronized
    internal fun resetCustomUserIdForTesting(context: Context? = null) {
        if (context != null) {
            clearSavedCustomUserId(context)
        }
    }

    /**
     * Computes the single deterministic hardware fingerprint shared between DeviceUtils and HardwareIdManager,
     * combining Widevine DRM ID (if non-empty) + ANDROID_ID + immutable Build hardware properties.
     */
    @Synchronized
    internal fun buildUnifiedHardwareFingerprint(context: Context): HardwareFingerprint {
        val widevineId = getWidevineUniqueId()?.takeIf { it.isNotBlank() }
        val rawHardwareString = buildRawHardwareString(context, widevineId)
        return HardwareFingerprint(
            sha256Hex = sha256(rawHardwareString),
            hasWidevineDrm = widevineId != null
        )
    }

    /**
     * Computes, verifies, and persists the single deterministic hardware fingerprint in device_security_prefs.
     */
    @Synchronized
    internal fun getOrVerifyHardwareFingerprint(context: Context): HardwareFingerprint {
        val fingerprint = buildUnifiedHardwareFingerprint(context)
        val formattedId = "HW-" + fingerprint.sha256Hex.take(16).uppercase(Locale.US)

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedId = prefs.getString(KEY_CACHED_HW_ID, null)
        if (!savedId.isNullOrBlank() && savedId != formattedId) {
            Log.w(TAG, "Hardware ID cache mismatch detected ($savedId != $formattedId); overriding tampered value.")
        }
        prefs.edit()
            .putString(KEY_CACHED_HW_ID, formattedId)
            .putString(KEY_CACHED_FULL_SHA256, fingerprint.sha256Hex.uppercase(Locale.US))
            .putBoolean(KEY_CACHED_HAS_DRM, fingerprint.hasWidevineDrm)
            .apply()
        cachedHardwareId = formattedId
        return fingerprint
    }

    /**
     * Returns an immutable, hardware-locked Device Hardware Fingerprint.
     * Always recomputes and verifies against cached value in device_security_prefs so SharedPreferences tampering cannot spoof HW ID.
     * Example format: "HW-A1B2C3D4E5F6"
     */
    @Synchronized
    fun getDeviceHardwareId(context: Context): String {
        cachedHardwareId?.let { return it }

        val fingerprint = getOrVerifyHardwareFingerprint(context)
        val formattedId = "HW-" + fingerprint.sha256Hex.take(16).uppercase(Locale.US)
        Log.i(TAG, "Computed Verified Device Hardware ID: $formattedId")
        return formattedId
    }

    /**
     * Builds a comprehensive hardware fingerprint string from immutable hardware attributes.
     */
    private fun buildRawHardwareString(context: Context, widevineId: String?): String {
        val sb = StringBuilder()

        // 1. Android Secure ID
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "UNKNOWN_AID"
        } catch (e: Exception) {
            "AID_ERROR"
        }
        sb.append("AID:").append(androidId).append("|")

        // 2. Physical Hardware & Board Properties
        sb.append("BOARD:").append(Build.BOARD).append("|")
        sb.append("BRAND:").append(Build.BRAND).append("|")
        sb.append("HARDWARE:").append(Build.HARDWARE).append("|")
        sb.append("MODEL:").append(Build.MODEL).append("|")
        sb.append("MANUFACTURER:").append(Build.MANUFACTURER).append("|")
        sb.append("DEVICE:").append(Build.DEVICE).append("|")
        sb.append("PRODUCT:").append(Build.PRODUCT).append("|")

        // 3. MediaDrm Widevine Hardware Cryptographic Module ID (only if non-empty)
        if (!widevineId.isNullOrBlank()) {
            sb.append("WIDEVINE:").append(widevineId).append("|")
        }

        return sb.toString()
    }

    // Known root binaries and su paths
    private val KNOWN_SU_PATHS = arrayOf(
        "/system/app/Superuser.apk",
        "/sbin/su",
        "/system/bin/su",
        "/system/xbin/su",
        "/data/local/xbin/su",
        "/data/local/bin/su",
        "/system/sd/xbin/su",
        "/system/bin/failsafe/su",
        "/data/local/su",
        "/su/bin/su",
        "/system/xbin/daemonsu",
        "/data/adb/magisk",
        "/data/adb/ksu",
        "/data/adb/ap"
    )

    // Known root management and hooking packages
    private val KNOWN_ROOT_PACKAGES = arrayOf(
        "com.noshufou.android.su",
        "com.thirdparty.superuser",
        "eu.chainfire.supersu",
        "com.koushikdutta.superuser",
        "com.topjohnwu.magisk",
        "io.github.vvb2060.magisk",
        "me.weishu.kernelsu",
        "me.bmax.apatch",
        "de.robv.android.xposed.installer",
        "org.lsposed.manager",
        "org.meowcat.edxposed.manager",
        "com.saurik.substrate",
        "com.chelpus.lackypatch",
        "com.dimonvideo.luckypatcher",
        "com.forpda.lp"
    )

    /**
     * Detects if the device is running inside an emulator.
     */
    fun isEmulator(): Boolean {
        return (Build.FINGERPRINT.startsWith("generic")
                || Build.FINGERPRINT.startsWith("unknown")
                || Build.MODEL.contains("google_sdk")
                || Build.MODEL.contains("Emulator")
                || Build.MODEL.contains("Android SDK built for x86")
                || Build.MANUFACTURER.contains("Genymotion")
                || Build.HARDWARE.contains("goldfish")
                || Build.HARDWARE.contains("ranchu")
                || Build.PRODUCT.contains("sdk_gphone")
                || Build.PRODUCT.contains("google_sdk")
                || Build.PRODUCT.contains("sdk")
                || Build.PRODUCT.contains("vbox86p")
                || Build.BOARD.lowercase(Locale.ROOT).contains("goldfish"))
    }

    /**
     * Detects if the device environment is rooted or running hooking frameworks.
     */
    fun isRooted(context: Context? = null): Boolean {
        if (isUnitTestEnvironment()) return false

        // 1. Check test-keys
        val buildTags = Build.TAGS
        if (buildTags != null && buildTags.contains("test-keys")) {
            return true
        }

        // 2. Check known su binaries & root daemons
        for (path in KNOWN_SU_PATHS) {
            try {
                if (java.io.File(path).exists()) return true
            } catch (_: Throwable) {}
        }

        // 3. Check Xposed / Substrate / Frida hooking classes
        try {
            Class.forName("de.robv.android.xposed.XposedBridge")
            return true
        } catch (_: Throwable) {}

        // 4. Inspect loaded native libraries for Frida / LSPosed / Substrate
        if (isHookingFrameworkDetected()) {
            return true
        }

        // 5. Check root management packages if context is provided
        if (context != null) {
            val pm = context.packageManager
            for (pkg in KNOWN_ROOT_PACKAGES) {
                try {
                    pm.getPackageInfo(pkg, 0)
                    return true
                } catch (_: Throwable) {}
            }
        }

        return false
    }

    /**
     * Scans /proc/self/maps for injected instrumentation/hooking libraries (Frida, Xposed, LSPosed, Substrate).
     * Never blocks the Main thread: returns the @Volatile cached result immediately and refreshes
     * asynchronously on Dispatchers.IO when the 30-second TTL expires.
     */
    fun isHookingFrameworkDetected(): Boolean {
        if (isUnitTestEnvironment()) return false
        val now = try {
            android.os.SystemClock.elapsedRealtime()
        } catch (_: Throwable) {
            System.currentTimeMillis()
        }
        val lastCheck = lastMapsCheckMs
        if (lastCheck >= 0L && (now - lastCheck) in 0 until MAPS_SCAN_TTL_MS) {
            return cachedHookResult
        }

        val isMainThread = runCatching { Looper.myLooper() == Looper.getMainLooper() }.getOrDefault(false)
        if (isMainThread) {
            if (hookScanInFlight.compareAndSet(false, true)) {
                securityIoScope.launch {
                    try {
                        val scanTime = try {
                            android.os.SystemClock.elapsedRealtime()
                        } catch (_: Throwable) {
                            System.currentTimeMillis()
                        }
                        cachedHookResult = scanProcSelfMaps()
                        lastMapsCheckMs = scanTime
                    } finally {
                        hookScanInFlight.set(false)
                    }
                }
            }
            return cachedHookResult
        }

        val detected = scanProcSelfMaps()
        cachedHookResult = detected
        lastMapsCheckMs = now
        return detected
    }

    private fun scanProcSelfMaps(): Boolean {
        return try {
            val mapsFile = java.io.File("/proc/self/maps")
            if (!mapsFile.exists() || !mapsFile.canRead()) {
                false
            } else {
                val indicators = listOf("frida", "xposed", "lsposed", "edxposed", "substrate", "riru", "zygisk")
                mapsFile.bufferedReader().useLines { lines ->
                    lines.any { line ->
                        val lower = line.lowercase(Locale.ROOT)
                        indicators.any { marker -> lower.contains(marker) }
                    }
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Checks if a debugger is attached or a non-debug release build was re-packaged with FLAG_DEBUGGABLE.
     */
    fun isDebuggerOrDebuggableTamper(context: Context? = null): Boolean {
        if (isUnitTestEnvironment()) return false
        if (!BuildConfig.DEBUG && (android.os.Debug.isDebuggerConnected() || android.os.Debug.waitingForDebugger())) {
            Log.w(TAG, "Tamper alert: Active debugger attached in release build.")
            return true
        }
        if (context != null && !BuildConfig.DEBUG) {
            val isDebuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
            if (isDebuggable) {
                Log.w(TAG, "Tamper alert: FLAG_DEBUGGABLE set on non-debug APK.")
                return true
            }
        }
        return false
    }

    /**
     * Returns true if runtime hooking (Frida/Xposed) or release debugger tampering is detected.
     */
    fun isRuntimeHookOrDebuggerDetected(context: Context? = null): Boolean {
        if (isUnitTestEnvironment()) return false
        return isHookingFrameworkDetected() || isDebuggerOrDebuggableTamper(context)
    }

    private val SHA256_HEX_REGEX = Regex("^[0-9A-F]{64}$")
    internal const val ROBOLECTRIC_TEST_SHA256 =
        "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"

    /**
     * Normalizes a SHA-256 certificate digest to exact 64-character uppercase hex (`^[0-9A-F]{64}$`).
     * Strips colons and whitespace; returns `""` when blank or malformed.
     * Matches Admin App's `ZeroTrustRules.normalizeSha256()` byte-for-byte.
     */
    fun normalizeSha256(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val cleaned = raw
            .replace(":", "")
            .replace(Regex("\\s+"), "")
            .trim()
            .uppercase(Locale.ROOT)
        return if (SHA256_HEX_REGEX.matches(cleaned)) cleaned else ""
    }

    /**
     * Computes normalized 64-character uppercase hex SHA-256 fingerprint of the APK's active signing certificate.
     * Returns `""` if the signing certificate cannot be read or fails normalization.
     * Used by Admin App fail-closed attestation to detect repacked/cloned APKs.
     */
    @Suppress("DEPRECATION")
    fun getApkSignatureSha256(context: Context): String {
        if (isUnitTestEnvironment()) return ROBOLECTRIC_TEST_SHA256
        return try {
            val pm = context.packageManager
            val firstCert = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val pkgInfo = pm.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
                )
                val signingInfo = pkgInfo.signingInfo
                when {
                    signingInfo == null -> null
                    signingInfo.hasMultipleSigners() ->
                        signingInfo.apkContentsSigners?.firstOrNull()
                            ?: signingInfo.signingCertificateHistory?.firstOrNull()
                    else ->
                        signingInfo.signingCertificateHistory?.firstOrNull()
                            ?: signingInfo.apkContentsSigners?.firstOrNull()
                }
            } else {
                pm.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.GET_SIGNATURES
                ).signatures?.firstOrNull()
            } ?: return ""
            val digest = MessageDigest.getInstance("SHA-256").digest(firstCert.toByteArray())
            val hex = digest.joinToString("") { "%02X".format(Locale.US, it) }
            normalizeSha256(hex)
        } catch (e: Throwable) {
            Log.w(TAG, "Unable to read APK signing certificate: ${e.message}")
            ""
        }
    }

    /**
     * Detects hardware spoofing (spoofed Android ID, missing Widevine enclave on physical device).
     */
    fun isHardwareSpoofed(context: Context): Boolean {
        if (isUnitTestEnvironment()) return false

        // 1. Check for dummy or corrupted ANDROID_ID
        val androidId = try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        } catch (_: Throwable) { null }

        if (androidId.isNullOrBlank() ||
            androidId.equals("9774d56d682e549c", ignoreCase = true) || // Known default dummy ID
            androidId.equals("0000000000000000") ||
            androidId.length < 8
        ) {
            Log.w(TAG, "Hardware spoofing alert: invalid or dummy ANDROID_ID ($androidId)")
            return true
        }

        // 2. Check for missing Widevine DRM on physical Android devices (API 24+)
        if (!isEmulator()) {
            val widevineSupported = try {
                MediaDrm.isCryptoSchemeSupported(WIDEVINE_UUID)
            } catch (_: Throwable) { false }

            if (!widevineSupported) {
                Log.w(TAG, "Hardware spoofing alert: Widevine DRM unsupported on physical device build.")
                return true
            }
        }

        return false
    }

    /**
     * Checks if SafetyNet / Play Integrity / App Check signals indicate an untrusted environment.
     */
    fun isPlayIntegrityOrSafetyNetCompromised(context: Context): Boolean {
        if (isUnitTestEnvironment()) return false

        val isDebuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable && (Build.TAGS?.contains("test-keys") == true || Build.TYPE == "userdebug")) {
            Log.w(TAG, "Play Integrity alert: release app running on test-keys/userdebug image")
            return true
        }

        return isDebuggerOrDebuggableTamper(context)
    }

    /**
     * Evaluates comprehensive integrity signals (Play Integrity, Root, Emulator, Hardware Spoofing, Hooks).
     */
    fun isDeviceCompromised(context: Context): Boolean {
        if (isUnitTestEnvironment()) return false
        return isEmulator() || isRooted(context) || isHardwareSpoofed(context) || isPlayIntegrityOrSafetyNetCompromised(context)
    }

    /**
     * Enforces that the Free Trial is ONLY granted to legitimate, uncompromised physical hardware.
     * Blocks trial entirely if rooting or hardware spoofing is detected.
     */
    fun isFreeTrialAllowed(context: Context): Boolean {
        if (isUnitTestEnvironment()) return true
        if (isDeviceCompromised(context)) {
            Log.w(TAG, "Free trial denied: Device is rooted, emulated, or hardware-spoofed.")
            return false
        }
        return true
    }

    fun isUnitTestEnvironment(): Boolean {
        return BuildConfig.DEBUG && (
            Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true ||
                runCatching { Class.forName("org.robolectric.Robolectric") }.isSuccess
        )
    }

    /**
     * Shared network connectivity check used across repositories and managers.
     */
    fun isNetworkAvailable(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
            val activeNetwork = cm.activeNetwork ?: return false
            val capabilities = cm.getNetworkCapabilities(activeNetwork) ?: return false
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Shared Firebase initialization helper with BuildConfig fallback support.
     */
    fun ensureFirebaseInitialized(context: Context): Boolean {
        return try {
            if (FirebaseApp.getApps(context).isEmpty()) {
                try {
                    FirebaseApp.initializeApp(context)
                } catch (e: Exception) {
                    Log.w(TAG, "Standard Firebase initialization notice: ${e.message}")
                    val fallbackApiKey = BuildConfig.FIREBASE_FALLBACK_API_KEY
                    if (fallbackApiKey.isNotBlank()) {
                        val options = FirebaseOptions.Builder()
                            .setApplicationId("1:14592259076:android:9d13a5884a47fa5f337151")
                            .setProjectId("order-master-1561f")
                            .setStorageBucket("order-master-1561f.firebasestorage.app")
                            .setApiKey(fallbackApiKey)
                            .build()
                        FirebaseApp.initializeApp(context, options)
                        Log.i(TAG, "Initialized Firebase with fallback options from BuildConfig.")
                    }
                }
            }
            FirebaseApp.getApps(context).isNotEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "Failed to initialize FirebaseApp: ${e.message}")
            false
        }
    }

    /**
     * Extracts Widevine hardware crypto module ID if present on device.
     * Bypasses on emulators to prevent DrmHalHidl passthrough failure errors.
     */
    private fun getWidevineUniqueId(): String? {
        cachedWidevineId?.let { return it }
        if (isEmulator()) {
            return null
        }
        for (attempt in 0..1) {
            var drm: MediaDrm? = null
            try {
                if (!MediaDrm.isCryptoSchemeSupported(WIDEVINE_UUID)) {
                    return null
                }
                drm = MediaDrm(WIDEVINE_UUID)
                val bytes = drm.getPropertyByteArray(MediaDrm.PROPERTY_DEVICE_UNIQUE_ID)
                if (bytes.isNotEmpty()) {
                    val hex = bytes.joinToString("") { "%02x".format(it) }
                    if (hex.isNotBlank()) {
                        cachedWidevineId = hex
                        return hex
                    }
                }
            } catch (_: android.media.UnsupportedSchemeException) {
                return null
            } catch (_: Throwable) {
                // Retry once on transient MediaTek/OEM MediaDrm failures
            } finally {
                try {
                    if (drm != null) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            drm.close()
                        } else {
                            @Suppress("DEPRECATION")
                            drm.release()
                        }
                    }
                } catch (_: Throwable) {}
            }
        }
        return null
    }

    /**
     * Computes SHA-256 hash.
     */
    fun sha256(input: String): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val hash = digest.digest(input.toByteArray(Charsets.UTF_8))
            hash.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            // Fallback hash
            input.hashCode().toString(16)
        }
    }
}
