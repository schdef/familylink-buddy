package com.familylink.buddy.child.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import com.familylink.buddy.child.BuildConfig
import com.familylink.buddy.child.R
import com.familylink.buddy.child.data.InstallLaunchStatus
import com.familylink.buddy.child.data.InstallOutcomeType
import com.familylink.buddy.child.data.PackageInstallerHelper
import com.familylink.buddy.child.data.PackageInstallerStatusBus
import com.familylink.buddy.child.data.UpdateManager
import kotlinx.coroutines.launch

private const val TAG = "InAppUpdateDialogs"

/**
 * State holder for in-app update checking, downloading, and installer status tracking.
 */
class InAppUpdateUiState {
    var isCheckingUpdate by mutableStateOf(false)
    var showUpdateDialog by mutableStateOf(false)
    var updateDownloadUrl by mutableStateOf("")
    var updateVersionName by mutableStateOf("")
    var downloadProgress by mutableStateOf(-1f)
    var showUpToDateDialog by mutableStateOf(false)
    var updateInfoMessage by mutableStateOf("")

    /**
     * Resets download progress and dismisses the update prompt dialog.
     */
    fun resetDownloadAndDismiss() {
        downloadProgress = -1f
        showUpdateDialog = false
    }
}

/**
 * Remembers an [InAppUpdateUiState] across recompositions.
 */
@Composable
fun rememberInAppUpdateUiState(): InAppUpdateUiState = remember { InAppUpdateUiState() }

/**
 * Checks GitHub releases for a newer child APK and populates [state] for dialog presentation.
 */
suspend fun checkForAppUpdates(
    context: Context,
    state: InAppUpdateUiState
) {
    state.isCheckingUpdate = true
    val release = UpdateManager.checkLatestRelease()
    state.isCheckingUpdate = false
    if (release != null) {
        if (release.isNewer) {
            state.updateVersionName = release.tagName
            state.updateDownloadUrl = release.downloadUrl
            state.downloadProgress = -1f
            state.showUpdateDialog = true
        } else {
            state.updateInfoMessage = context.getString(R.string.update_latest_desc, BuildConfig.VERSION_NAME)
            state.showUpToDateDialog = true
        }
    } else {
        state.updateInfoMessage = context.getString(R.string.update_error_desc)
        state.showUpToDateDialog = true
    }
}

/**
 * Shared update prompt and status dialogs that observe [PackageInstallerStatusBus] while mounted,
 * enforce unknown-sources permission before downloading, and launch confirmation intents cleanly
 * from the foreground.
 */
@Composable
fun InAppUpdateDialogs(state: InAppUpdateUiState) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    DisposableEffect(context, lifecycleOwner, state) {
        val unregisterPending = PackageInstallerStatusBus.registerPendingActionHandler { confirmIntent ->
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                return@registerPendingActionHandler false
            }
            val resetUi = { state.resetDownloadAndDismiss() }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                resetUi()
            } else {
                mainHandler.post(resetUi)
            }
            try {
                val launchIntent = Intent(confirmIntent).apply {
                    if (context !is Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(launchIntent)
                true
            } catch (e: Exception) {
                Log.e(TAG, "Failed launching installer confirmation from foreground", e)
                false
            }
        }
        onDispose {
            unregisterPending()
        }
    }

    LaunchedEffect(context, state) {
        PackageInstallerStatusBus.outcomes.collect { outcome ->
            when (outcome.type) {
                InstallOutcomeType.PENDING_USER_ACTION -> {
                    state.resetDownloadAndDismiss()
                }
                InstallOutcomeType.SUCCESS -> {
                    state.resetDownloadAndDismiss()
                }
                InstallOutcomeType.CANCELLED -> {
                    state.downloadProgress = -1f
                    Toast.makeText(
                        context,
                        context.getString(R.string.update_install_cancelled),
                        Toast.LENGTH_LONG
                    ).show()
                }
                InstallOutcomeType.FAILURE -> {
                    state.downloadProgress = -1f
                    val detail = outcome.message ?: context.getString(R.string.update_error_title)
                    Toast.makeText(
                        context,
                        context.getString(R.string.update_install_failed, detail),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    if (state.showUpdateDialog) {
        AlertDialog(
            onDismissRequest = { if (state.downloadProgress < 0f) state.showUpdateDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.update_dialog_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            },
            text = {
                Column {
                    Text(
                        text = stringResource(R.string.update_dialog_desc, state.updateVersionName),
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (state.downloadProgress >= 0f) {
                        Spacer(modifier = Modifier.height(16.dp))
                        LinearProgressIndicator(
                            progress = { state.downloadProgress },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = if (state.downloadProgress >= 1f) {
                                stringResource(R.string.update_starting_installer)
                            } else {
                                stringResource(R.string.update_downloading, (state.downloadProgress * 100).toInt())
                            },
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (state.downloadProgress < 0f) {
                            if (!PackageInstallerHelper.canRequestPackageInstalls(context)) {
                                PackageInstallerHelper.openUnknownAppSourcesSettings(context)
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.update_permission_required),
                                    Toast.LENGTH_LONG
                                ).show()
                                return@Button
                            }
                            state.downloadProgress = 0f
                            scope.launch {
                                val result = UpdateManager.downloadAndInstallApkWithResult(
                                    context = context,
                                    downloadUrl = state.updateDownloadUrl,
                                    onProgress = { progress -> state.downloadProgress = progress }
                                )
                                when (result.status) {
                                    InstallLaunchStatus.SESSION_COMMITTED -> {
                                        // Wait for BootReceiver / PackageInstallerStatusBus callback.
                                    }
                                    InstallLaunchStatus.FALLBACK_ACTIVITY_LAUNCHED -> {
                                        state.resetDownloadAndDismiss()
                                    }
                                    InstallLaunchStatus.PERMISSION_REQUIRED -> {
                                        state.downloadProgress = -1f
                                        PackageInstallerHelper.openUnknownAppSourcesSettings(context)
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.update_permission_required),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    InstallLaunchStatus.INVALID_APK -> {
                                        state.downloadProgress = -1f
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.update_invalid_apk),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                    InstallLaunchStatus.FAILED -> {
                                        state.downloadProgress = -1f
                                        Toast.makeText(
                                            context,
                                            context.getString(R.string.update_download_failed),
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            }
                        }
                    },
                    enabled = state.downloadProgress < 0f,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text(
                        text = stringResource(R.string.btn_download_install),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                }
            },
            dismissButton = {
                if (state.downloadProgress < 0f) {
                    TextButton(onClick = { state.showUpdateDialog = false }) {
                        Text(
                            text = stringResource(R.string.btn_cancel),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        )
    }

    if (state.showUpToDateDialog) {
        AlertDialog(
            onDismissRequest = { state.showUpToDateDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.update_latest_title),
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.primary
                )
            },
            text = {
                Text(
                    text = state.updateInfoMessage,
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
            },
            confirmButton = {
                Button(
                    onClick = { state.showUpToDateDialog = false },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary)
                ) {
                    Text(
                        text = stringResource(R.string.btn_close),
                        color = MaterialTheme.colorScheme.onSecondary
                    )
                }
            }
        )
    }
}
