package com.example

import android.content.Context
import android.os.Binder
import android.os.Process
import android.os.UserManager
import android.util.Log
import androidx.annotation.VisibleForTesting
import java.util.Locale

/**
 * HardwareIdManager
 *
 * Permanent Device Hardware ID utility.
 * Generates an immutable, non-resettable unique Hardware ID using Android's MediaDrm Widevine UUID.
 *
 * Key guarantees:
 * - Uses physical Widevine Crypto Hardware Module (UUID: edef8ba9-79d6-4ace-a3c8-27dcd51d21ed)
 * - Extracts physical deviceUniqueId bytes tied to the device's secure hardware enclave.
 * - Does NOT change across factory resets, OS upgrades, or app uninstallation.
 * - Purely informational and diagnostic: NO locks, NO barriers, NO feature restrictions.
 */
object HardwareIdManager {

    private const val TAG = "HardwareIdManager"

    @Volatile
    private var cachedHardwareId: String? = null

    @Volatile
    private var cachedHardwareDetails: HardwareDetails? = null

    data class HardwareDetails(
        val formattedId: String,
        val fullSha256: String,
        val source: String,
        val isHardwareDrm: Boolean
    )

    /**
     * Retrieves the permanent hardware ID for this device.
     * Guaranteed to return a non-empty, uppercase formatted string (e.g., "OM-8F92-A103-B94C").
     */
    @Synchronized
    fun getPermanentHardwareId(context: Context): String {
        cachedHardwareId?.let { return it }

        val details = getHardwareDetails(context)
        cachedHardwareId = details.formattedId
        return details.formattedId
    }

    /**
     * Retrieves comprehensive hardware identification details including source and full SHA-256 hash.
     * Uses DeviceUtils as the single source of truth (stored/verified in device_security_prefs).
     */
    @Synchronized
    fun getHardwareDetails(context: Context): HardwareDetails {
        cachedHardwareDetails?.let { return it }

        val fingerprint = DeviceUtils.getOrVerifyHardwareFingerprint(context)
        val fullSha256 = fingerprint.sha256Hex.uppercase(Locale.US)
        val formatted = formatHardwareCode(fullSha256)
        val source = if (fingerprint.hasWidevineDrm) {
            "Unified Hardware Fingerprint (Widevine + Device)"
        } else {
            "Unified Hardware Fingerprint (Device)"
        }
        Log.i(TAG, "Generated permanent hardware ID ($source): $formatted")
        val details = HardwareDetails(
            formattedId = formatted,
            fullSha256 = fullSha256,
            source = source,
            isHardwareDrm = fingerprint.hasWidevineDrm
        )
        cachedHardwareDetails = details
        cachedHardwareId = details.formattedId
        return details
    }

    private val CLONER_PATH_INDICATORS = listOf(
        "/999/",
        "/10/",
        "dual",
        "parallel",
        "clone",
        "virtual",
        "xposed",
        "lbe",
        "dkplugin"
    )

    /**
     * Detects Dual App / App Cloner / Dual Space / secondary Android user profiles safely.
     * Defaults to `false` on any unexpected exception so legitimate users are never harmed.
     */
    fun isRunningInClonedEnvironment(context: Context): Boolean {
        return try {
            val filesPath = context.filesDir?.absolutePath
            val callingUid = Binder.getCallingUid()
            val userSerial = try {
                val userManager = context.getSystemService(Context.USER_SERVICE) as? UserManager
                userManager?.getSerialNumberForUser(Process.myUserHandle())
            } catch (_: Throwable) {
                null
            }
            evaluateClonedEnvironmentSignals(
                filesDirPath = filesPath,
                callingUid = callingUid,
                userSerialNumber = userSerial
            )
        } catch (_: Throwable) {
            false
        }
    }

    @VisibleForTesting
    internal fun evaluateClonedEnvironmentSignals(
        filesDirPath: String?,
        callingUid: Int,
        userSerialNumber: Long?
    ): Boolean {
        val userIdFromUid = callingUid / 100_000
        if (userIdFromUid != 0) return true
        if (userSerialNumber != null && userSerialNumber != 0L) return true

        val normalizedPath = filesDirPath?.lowercase(Locale.ROOT).orEmpty()
        if (normalizedPath.isEmpty()) return false

        val pathUserMatch = Regex("""/(?:user|data/user|storage/emulated)/(\d+)/""").find(normalizedPath)
        val pathUserId = pathUserMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
        val hasNonPrimaryPathUser = pathUserId != null && pathUserId != 0
        if (hasNonPrimaryPathUser && CLONER_PATH_INDICATORS.any { normalizedPath.contains(it) }) {
            return true
        }
        if (normalizedPath.contains("/999/") || normalizedPath.contains("/10/")) {
            return true
        }
        val isAndroidAppStoragePath = normalizedPath.startsWith("/data/") || normalizedPath.startsWith("/storage/")
        val userSpaceClonerTokens = listOf("dual", "parallel", "clone", "virtual", "xposed", "lbe", "dkplugin")
        if (isAndroidAppStoragePath && userSpaceClonerTokens.any { normalizedPath.contains(it) }) {
            return true
        }
        return false
    }

    /**
     * Formats a 64-character SHA-256 hash into an uppercase, readable format:
     * e.g., "OM-8F92-A103-B94C"
     */
    private fun formatHardwareCode(sha256Hex: String): String {
        val clean = sha256Hex.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }
        val p1 = clean.take(4).padEnd(4, '0')
        val p2 = clean.drop(4).take(4).padEnd(4, '0')
        val p3 = clean.drop(8).take(4).padEnd(4, '0')
        return "OM-$p1-$p2-$p3"
    }
}
