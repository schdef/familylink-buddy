package com.familylink.buddy.child.data

import android.app.Activity
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import com.familylink.buddy.child.InstallStatusReceiver
import com.familylink.buddy.child.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * Outcome of initiating an APK installation via [PackageInstallerHelper].
 */
enum class InstallLaunchStatus {
    SESSION_COMMITTED,
    FALLBACK_ACTIVITY_LAUNCHED,
    PERMISSION_REQUIRED,
    INVALID_APK,
    FAILED
}

/**
 * Detailed result of an APK installation attempt.
 */
data class InstallAttemptResult(
    val status: InstallLaunchStatus,
    val errorMessage: String? = null
) {
    val isSuccess: Boolean
        get() = status == InstallLaunchStatus.SESSION_COMMITTED ||
            status == InstallLaunchStatus.FALLBACK_ACTIVITY_LAUNCHED
}

/**
 * Normalized classification of an Android [PackageInstaller] broadcast status.
 */
enum class InstallOutcomeType {
    PENDING_USER_ACTION,
    SUCCESS,
    CANCELLED,
    FAILURE
}

/**
 * Parsed outcome from a [PackageInstallerHelper.ACTION_INSTALL_STATUS] callback.
 */
data class InstallCallbackOutcome(
    val type: InstallOutcomeType,
    val statusCode: Int,
    val message: String? = null
)

/**
 * Routing outcome for [PackageInstaller.STATUS_PENDING_USER_ACTION] confirmation intents.
 */
enum class PendingUserActionRouteResult {
    NO_CONFIRM_INTENT,
    HANDLED_IN_FOREGROUND,
    POSTED_NOTIFICATION_FALLBACK
}

/**
 * Thread-safe event bus connecting [BootReceiver] installer callbacks with any active
 * foreground UI (`MainActivity` / `SetupWizardScreen`) so confirmation dialogs launch directly
 * from the foreground without Android 14 Background Activity Launch restrictions.
 */
object PackageInstallerStatusBus {
    private val lock = Any()
    private val pendingActionHandlers = mutableListOf<Pair<Long, (Intent) -> Boolean>>()
    private val outcomeListeners = mutableListOf<Pair<Long, (InstallCallbackOutcome) -> Unit>>()
    private val _outcomes = MutableSharedFlow<InstallCallbackOutcome>(extraBufferCapacity = 16)
    val outcomes: SharedFlow<InstallCallbackOutcome> = _outcomes.asSharedFlow()
    private var nextToken = 1L

    /**
     * Registers a foreground handler for [InstallOutcomeType.PENDING_USER_ACTION] confirmation
     * intents and returns an unsubscribe callback.
     */
    fun registerPendingActionHandler(handler: (Intent) -> Boolean): () -> Unit {
        val token = synchronized(lock) {
            val id = nextToken++
            pendingActionHandlers.add(id to handler)
            id
        }
        return {
            synchronized(lock) {
                pendingActionHandlers.removeAll { it.first == token }
            }
        }
    }

    /**
     * Dispatches [confirmIntent] to the most recently registered foreground handler.
     * Returns true if a foreground handler accepted and launched the intent.
     */
    fun dispatchPendingUserAction(confirmIntent: Intent): Boolean {
        val handlersSnapshot = synchronized(lock) {
            pendingActionHandlers.map { it.second }.asReversed()
        }
        for (handler in handlersSnapshot) {
            if (handler(confirmIntent)) {
                return true
            }
        }
        return false
    }

    /**
     * Registers a synchronous listener for terminal install outcomes and returns an unsubscribe callback.
     */
    fun registerOutcomeListener(listener: (InstallCallbackOutcome) -> Unit): () -> Unit {
        val token = synchronized(lock) {
            val id = nextToken++
            outcomeListeners.add(id to listener)
            id
        }
        return {
            synchronized(lock) {
                outcomeListeners.removeAll { it.first == token }
            }
        }
    }

    /**
     * Broadcasts a terminal install outcome to all active listeners and [outcomes] observers.
     */
    fun dispatchOutcome(outcome: InstallCallbackOutcome) {
        _outcomes.tryEmit(outcome)
        val listenersSnapshot = synchronized(lock) {
            outcomeListeners.map { it.second }
        }
        listenersSnapshot.forEach { it(outcome) }
    }

    /**
     * Returns true if at least one foreground confirmation handler is currently registered.
     */
    fun hasPendingActionHandler(): Boolean = synchronized(lock) {
        pendingActionHandlers.isNotEmpty()
    }

    internal fun clearForTest() {
        synchronized(lock) {
            pendingActionHandlers.clear()
            outcomeListeners.clear()
        }
    }
}

/**
 * Helper to install APK updates using PackageInstaller Session (in-place self update)
 * with unknown-sources permission checks and graceful FileProvider fallback.
 */
object PackageInstallerHelper {
    private const val TAG = "PackageInstallerHelper"
    const val ACTION_INSTALL_STATUS = "com.familylink.buddy.child.ACTION_INSTALL_STATUS"
    const val INSTALL_NOTIFICATION_ID = 8086
    private const val FILE_PROVIDER_AUTHORITY = "com.familylink.buddy.child.fileprovider"
    private const val PREFS_INSTALL_SESSIONS = "package_installer_sessions"
    private const val KEY_ACTIVE_SESSION_IDS = "active_session_ids"
    private const val MIN_VALID_APK_BYTES = 1024L * 1024L
    const val MAX_VALID_APK_BYTES = 50L * 1024L * 1024L

    /**
     * Checks if the APK file exists and has a plausible size (> 1MB and <= 50MB).
     */
    fun isApkValid(apkFile: File?): Boolean {
        return apkFile != null &&
            apkFile.exists() &&
            apkFile.isFile &&
            apkFile.length() in (MIN_VALID_APK_BYTES + 1)..MAX_VALID_APK_BYTES
    }

    /**
     * Pure helper verifying that both signing digest sets are non-empty and match identically.
     */
    fun hasMatchingSigningDigests(
        installedDigests: Set<String>,
        candidateDigests: Set<String>
    ): Boolean {
        if (installedDigests.isEmpty() || candidateDigests.isEmpty()) return false
        return installedDigests == candidateDigests
    }

    /**
     * Verifies that [apkFile] targets this app's package name and is signed by the exact same
     * signing certificate(s) as the currently installed app.
     */
    fun verifyApkSignatureMatchesCurrentApp(context: Context, apkFile: File): Boolean {
        return try {
            val pm = context.packageManager
            val flags = PackageManager.GET_SIGNING_CERTIFICATES
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, flags)
            } ?: return false

            if (archiveInfo.packageName != context.packageName) {
                Log.w(TAG, "Rejected APK with mismatched packageName: ${archiveInfo.packageName}")
                return false
            }

            val installedInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, flags)
            }

            val installedDigests = extractSigningDigests(installedInfo)
            val candidateDigests = extractSigningDigests(archiveInfo)
            val matches = hasMatchingSigningDigests(installedDigests, candidateDigests)
            if (!matches) {
                Log.w(TAG, "Rejected APK with mismatched signing certificate digests")
            }
            matches
        } catch (e: Exception) {
            Log.e(TAG, "Failed verifying APK signature: ${e.message}", e)
            false
        }
    }

    private fun extractSigningDigests(packageInfo: android.content.pm.PackageInfo): Set<String> {
        val signingInfo = packageInfo.signingInfo ?: return emptySet()
        val signers = if (signingInfo.hasMultipleSigners()) {
            signingInfo.apkContentsSigners
        } else {
            signingInfo.signingCertificateHistory
        } ?: return emptySet()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        return signers.mapTo(mutableSetOf()) { sig ->
            md.reset()
            md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    /**
     * Maps raw [PackageInstaller] status codes and messages to a normalized [InstallCallbackOutcome].
     */
    fun classifyInstallStatus(status: Int, statusMessage: String?): InstallCallbackOutcome {
        val cleanMessage = statusMessage?.trim()?.takeIf { it.isNotEmpty() }
        return when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                InstallCallbackOutcome(InstallOutcomeType.PENDING_USER_ACTION, status, cleanMessage)
            PackageInstaller.STATUS_SUCCESS ->
                InstallCallbackOutcome(InstallOutcomeType.SUCCESS, status, cleanMessage)
            PackageInstaller.STATUS_FAILURE_ABORTED ->
                InstallCallbackOutcome(InstallOutcomeType.CANCELLED, status, cleanMessage)
            else ->
                InstallCallbackOutcome(InstallOutcomeType.FAILURE, status, cleanMessage)
        }
    }

    /**
     * Routes a pending user confirmation payload through foreground UI first, always falling back
     * to posting a tap-to-install notification (and optional overlay launch) when not handled in foreground.
     */
    internal fun <T> routePendingUserAction(
        confirmPayload: T?,
        dispatchForeground: (T) -> Boolean,
        postNotificationFallback: (T) -> Unit,
        tryOverlayLaunch: ((T) -> Unit)? = null
    ): PendingUserActionRouteResult {
        if (confirmPayload == null) {
            return PendingUserActionRouteResult.NO_CONFIRM_INTENT
        }
        if (dispatchForeground(confirmPayload)) {
            return PendingUserActionRouteResult.HANDLED_IN_FOREGROUND
        }
        postNotificationFallback(confirmPayload)
        tryOverlayLaunch?.invoke(confirmPayload)
        return PendingUserActionRouteResult.POSTED_NOTIFICATION_FALLBACK
    }

    /**
     * Cancels any pending tap-to-install update notification.
     */
    fun cancelInstallConfirmationNotification(context: Context) {
        try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(INSTALL_NOTIFICATION_ID)
        } catch (e: Exception) {
            Log.w(TAG, "Failed cancelling install confirmation notification: ${e.message}")
        }
    }

    internal fun recordActiveSession(prefs: SharedPreferences, sessionId: Int) {
        if (sessionId < 0) return
        val existing = prefs.getStringSet(KEY_ACTIVE_SESSION_IDS, emptySet())?.toMutableSet() ?: mutableSetOf()
        existing.add(sessionId.toString())
        prefs.edit().putStringSet(KEY_ACTIVE_SESSION_IDS, existing).apply()
    }

    internal fun recordActiveSession(context: Context, sessionId: Int) {
        if (sessionId < 0) return
        val prefs = context.getSharedPreferences(PREFS_INSTALL_SESSIONS, Context.MODE_PRIVATE)
        recordActiveSession(prefs, sessionId)
    }

    internal fun isActiveSession(prefs: SharedPreferences, sessionId: Int): Boolean {
        if (sessionId < 0) return false
        val existing = prefs.getStringSet(KEY_ACTIVE_SESSION_IDS, emptySet()) ?: emptySet()
        return existing.contains(sessionId.toString())
    }

    internal fun isActiveSession(context: Context, sessionId: Int): Boolean {
        if (sessionId < 0) return false
        val prefs = context.getSharedPreferences(PREFS_INSTALL_SESSIONS, Context.MODE_PRIVATE)
        return isActiveSession(prefs, sessionId)
    }

    internal fun clearActiveSession(prefs: SharedPreferences, sessionId: Int) {
        if (sessionId < 0) return
        val existing = prefs.getStringSet(KEY_ACTIVE_SESSION_IDS, emptySet())?.toMutableSet() ?: return
        if (existing.remove(sessionId.toString())) {
            prefs.edit().putStringSet(KEY_ACTIVE_SESSION_IDS, existing).apply()
        }
    }

    internal fun clearActiveSession(context: Context, sessionId: Int) {
        if (sessionId < 0) return
        val prefs = context.getSharedPreferences(PREFS_INSTALL_SESSIONS, Context.MODE_PRIVATE)
        clearActiveSession(prefs, sessionId)
    }

    internal fun clearAllActiveSessions(prefs: SharedPreferences) {
        prefs.edit().remove(KEY_ACTIVE_SESSION_IDS).apply()
    }

    fun clearAllActiveSessions(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_INSTALL_SESSIONS, Context.MODE_PRIVATE)
        clearAllActiveSessions(prefs)
    }

    /**
     * Returns true if this app is allowed to request package installations on Android 8+.
     */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                context.packageManager.canRequestPackageInstalls()
            } catch (e: Exception) {
                Log.w(TAG, "Failed checking canRequestPackageInstalls: ${e.message}", e)
                false
            }
        } else {
            true
        }
    }

    /**
     * Opens the system Settings page allowing the user to grant "Install unknown apps" permission.
     */
    fun openUnknownAppSourcesSettings(context: Context): Boolean {
        return try {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
            } else {
                Intent(Settings.ACTION_SECURITY_SETTINGS)
            }.apply {
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed opening unknown app sources settings: ${e.message}", e)
            false
        }
    }

    /**
     * Attempts to install an APK file and returns a structured [InstallAttemptResult].
     * Uses [PackageInstaller.Session] first so Android 12+ treats the update as an in-place upgrade,
     * falling back to FileProvider + [Intent.ACTION_VIEW] if session creation or commit fails.
     */
    fun installApkWithResult(context: Context, apkFile: File): InstallAttemptResult {
        if (!isApkValid(apkFile)) {
            Log.e(TAG, "Cannot install APK: file is invalid or out of allowed size range (${apkFile.length()} bytes)")
            return InstallAttemptResult(
                status = InstallLaunchStatus.INVALID_APK,
                errorMessage = context.getString(R.string.err_apk_invalid_size, apkFile.length())
            )
        }

        if (!verifyApkSignatureMatchesCurrentApp(context, apkFile)) {
            Log.w(TAG, "Cannot install APK: signature or package name mismatch")
            return InstallAttemptResult(
                status = InstallLaunchStatus.INVALID_APK,
                errorMessage = "APK signature verification failed"
            )
        }

        if (!canRequestPackageInstalls(context)) {
            Log.w(TAG, "Cannot install APK: REQUEST_INSTALL_PACKAGES permission not granted")
            return InstallAttemptResult(
                status = InstallLaunchStatus.PERMISSION_REQUIRED,
                errorMessage = context.getString(R.string.err_apk_install_permission)
            )
        }

        var session: PackageInstaller.Session? = null
        var sessionCommitted = false
        var sessionId = -1
        try {
            val packageInstaller = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
            }

            sessionId = packageInstaller.createSession(params)
            session = packageInstaller.openSession(sessionId)

            apkFile.inputStream().use { input ->
                session.openWrite("package", 0, apkFile.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }

            val intent = Intent(context, InstallStatusReceiver::class.java).apply {
                action = ACTION_INSTALL_STATUS
                putExtra(PackageInstaller.EXTRA_SESSION_ID, sessionId)
            }

            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }

            val pendingIntent = PendingIntent.getBroadcast(
                context,
                sessionId,
                intent,
                flags
            )

            recordActiveSession(context, sessionId)
            session.commit(pendingIntent.intentSender)
            sessionCommitted = true
            session.close()
            Log.i(TAG, "Committed PackageInstaller session $sessionId for ${apkFile.name}")
            return InstallAttemptResult(InstallLaunchStatus.SESSION_COMMITTED)
        } catch (e: Exception) {
            if (!sessionCommitted) {
                clearActiveSession(context, sessionId)
                try {
                    session?.abandon()
                } catch (abandonEx: Exception) {
                    Log.w(TAG, "Failed abandoning uncommitted session $sessionId: ${abandonEx.message}")
                }
            }
            try {
                session?.close()
            } catch (_: Exception) {
            }
            Log.w(TAG, "PackageInstaller session failed, falling back to FileProvider Intent: ${e.message}", e)
        }

        return installViaFileProviderFallbackWithResult(context, apkFile)
    }

    /**
     * Backward-compatible boolean wrapper around [installApkWithResult].
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        return installApkWithResult(context, apkFile).isSuccess
    }

    /**
     * Fallback installation via FileProvider and [Intent.ACTION_VIEW], returning [InstallAttemptResult].
     */
    fun installViaFileProviderFallbackWithResult(context: Context, apkFile: File): InstallAttemptResult {
        return try {
            val apkUri = FileProvider.getUriForFile(
                context,
                FILE_PROVIDER_AUTHORITY,
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }

            // Explicitly grant URI read access to resolved package installer activities for older/OEM resolvers.
            val resolvedActivities = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.queryIntentActivities(
                    installIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.queryIntentActivities(installIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            for (resolveInfo in resolvedActivities) {
                val targetPackage = resolveInfo.activityInfo?.packageName ?: continue
                context.grantUriPermission(targetPackage, apkUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            context.startActivity(installIntent)
            Log.i(TAG, "Launched FileProvider install intent for ${apkFile.name}")
            InstallAttemptResult(InstallLaunchStatus.FALLBACK_ACTIVITY_LAUNCHED)
        } catch (e: Exception) {
            Log.e(TAG, "Failed launching FileProvider install intent: ${e.message}", e)
            InstallAttemptResult(InstallLaunchStatus.FAILED, e.message)
        }
    }

    /**
     * Fallback installation via FileProvider and Intent.ACTION_VIEW.
     */
    fun installViaFileProviderFallback(context: Context, apkFile: File): Boolean {
        return installViaFileProviderFallbackWithResult(context, apkFile).isSuccess
    }
}
