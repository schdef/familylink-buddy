package com.familylink.buddy.child.data

import android.Manifest
import android.annotation.SuppressLint
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import androidx.core.content.ContextCompat
import com.familylink.buddy.child.R
import com.familylink.buddy.child.service.WifiAccessibilityHelperService
import org.json.JSONObject
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

data class CameraDimension(val width: Int, val height: Int)

object SilentCameraManager {
    private const val TAG = "SilentCameraManager"
    const val WATCHDOG_TIMEOUT_MS = 6000L

    /**
     * Maps user-facing string parameter to CameraCharacteristics lens facing constant.
     */
    fun mapFacing(facing: String?): Int {
        return if (facing?.equals("back", ignoreCase = true) == true) {
            CameraCharacteristics.LENS_FACING_BACK
        } else {
            CameraCharacteristics.LENS_FACING_FRONT
        }
    }

    /**
     * Parses flash parameter from query string, boolean or JSON value.
     */
    fun parseFlashParam(value: Any?): Boolean {
        return when (value) {
            is Boolean -> value
            is Number -> value.toInt() == 1
            is String -> value.equals("true", ignoreCase = true) || value == "1"
            else -> false
        }
    }

    /**
     * Selects optimal resolution given a list of candidate dimensions.
     */
    fun selectOptimalResolution(available: List<CameraDimension>): CameraDimension {
        if (available.isEmpty()) return CameraDimension(1280, 720)
        // Prefer exact 1280x720 if present
        available.firstOrNull { it.width == 1280 && it.height == 720 }?.let { return it }
        // Filter reasonable sizes (<= 1920x1080 or <= 1080x1920 for portrait sensors)
        val reasonable = available.filter {
            (it.width <= 1920 && it.height <= 1080) || (it.width <= 1080 && it.height <= 1920)
        }
        return reasonable.maxByOrNull { it.width * it.height } ?: available.first()
    }

    /**
     * Selects optimal JPEG resolution for remote camera capture (prefers 1280x720 or closest standard size <= 1080p).
     */
    fun chooseOptimalSize(sizes: Array<Size>?): Size {
        if (sizes.isNullOrEmpty()) return Size(1280, 720)
        val dimensions = sizes.map { CameraDimension(it.width, it.height) }
        val optimal = selectOptimalResolution(dimensions)
        return sizes.firstOrNull { it.width == optimal.width && it.height == optimal.height }
            ?: Size(optimal.width, optimal.height)
    }

    /**
     * Builds standard JSON payload for successful camera capture.
     */
    fun buildSuccessResponse(base64Image: String, facing: String, flash: Boolean, timestamp: Long = System.currentTimeMillis()): JSONObject {
        return JSONObject().apply {
            put("status", "success")
            put("base64Image", base64Image)
            put("facing", facing)
            put("flash", flash)
            put("timestamp", timestamp)
        }
    }

    /**
     * Builds standard JSON payload for error responses.
     */
    fun buildErrorResponse(message: String): JSONObject {
        return JSONObject().apply {
            put("status", "error")
            put("message", message)
        }
    }

    /**
     * Selects the first camera ID matching [targetFacing], falling back to the first available
     * camera ID, or null if [cameras] is empty.
     */
    fun selectCameraId(cameras: List<Pair<String, Int?>>, targetFacing: Int): String? {
        if (cameras.isEmpty()) return null
        return cameras.firstOrNull { it.second == targetFacing }?.first ?: cameras.first().first
    }

    /**
     * Checks whether device policy / Family Link has disabled the camera.
     */
    fun isCameraDisabledByPolicy(context: Context): Boolean {
        return try {
            val dpm = context.applicationContext.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            dpm?.getCameraDisabled(null) ?: false
        } catch (e: Exception) {
            Log.w(TAG, "Failed to query DevicePolicyManager.getCameraDisabled", e)
            false
        }
    }

    /**
     * Maps CameraDevice.StateCallback error codes (1..5) to descriptive localized messages.
     */
    fun describeCameraDeviceError(
        error: Int,
        context: Context? = null,
        cameraDisabledByPolicy: Boolean = false,
        screenInteractive: Boolean = true,
        keyguardLocked: Boolean = false
    ): String {
        return when (error) {
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE ->
                context?.getString(R.string.err_camera_in_use)
                    ?: "Camera is currently in use by another app (error 1)"
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE ->
                context?.getString(R.string.err_camera_max_in_use)
                    ?: "Maximum number of open cameras reached (error 2)"
            CameraDevice.StateCallback.ERROR_CAMERA_DISABLED ->
                when {
                    cameraDisabledByPolicy ->
                        context?.getString(R.string.err_camera_disabled_policy)
                            ?: "Camera is disabled by device policy / Family Link (error 3)"
                    !screenInteractive || keyguardLocked ->
                        context?.getString(R.string.err_camera_disabled_background_locked)
                            ?: "Camera blocked by Android while tablet is asleep or locked — wake/unlock the tablet and try again (error 3)"
                    else ->
                        context?.getString(R.string.err_camera_disabled_os)
                            ?: "Camera blocked by Android (background restriction, Camera privacy toggle, or device policy, error 3)"
                }
            CameraDevice.StateCallback.ERROR_CAMERA_DEVICE ->
                context?.getString(R.string.err_camera_fatal_device)
                    ?: "Camera device encountered an internal error (error 4)"
            CameraDevice.StateCallback.ERROR_CAMERA_SERVICE ->
                context?.getString(R.string.err_camera_service_error)
                    ?: "Android camera service temporarily unavailable (error 5)"
            else ->
                context?.getString(R.string.err_camera_device_error, error)
                    ?: "Camera device error: $error"
        }
    }

    /**
     * Silently captures a photo using Camera2 API with flash OFF by default.
     * Cleanly manages device session, resources, and includes a 6-second timeout watchdog.
     */
    @SuppressLint("MissingPermission")
    fun capturePhoto(
        context: Context,
        facing: String = "front",
        flash: Boolean = false,
        callback: (Result<ByteArray>) -> Unit
    ) {
        // 1. Check camera permission
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasPermission) {
            callback(Result.failure(SecurityException(context.getString(R.string.err_camera_permission_denied))))
            return
        }

        val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
        if (cameraManager == null) {
            callback(Result.failure(IllegalStateException(context.getString(R.string.err_camera_manager_unavailable))))
            return
        }

        val targetFacing = mapFacing(facing)
        val cameraIdList = try {
            cameraManager.cameraIdList
        } catch (e: Exception) {
            callback(Result.failure(e))
            return
        }

        if (cameraIdList.isEmpty()) {
            callback(Result.failure(IllegalStateException(context.getString(R.string.err_camera_none_available))))
            return
        }

        val cameraCandidates = cameraIdList.map { id ->
            val lensFacing = try {
                cameraManager.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING)
            } catch (e: Exception) {
                Log.w(TAG, "Error checking camera characteristics for id: $id", e)
                null
            }
            id to lensFacing
        }

        val cameraId = selectCameraId(cameraCandidates, targetFacing)!!

        // Setup background thread and watchdog
        val handlerThread = HandlerThread("SilentCamera-${System.currentTimeMillis()}").apply { start() }
        val backgroundHandler = Handler(handlerThread.looper)

        val hasResponded = AtomicBoolean(false)
        var cameraDevice: CameraDevice? = null
        var captureSession: CameraCaptureSession? = null
        var imageReader: ImageReader? = null

        fun cleanup() {
            try {
                captureSession?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing capture session", e)
            }
            try {
                cameraDevice?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing camera device", e)
            }
            try {
                imageReader?.close()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing image reader", e)
            }
            try {
                handlerThread.quitSafely()
            } catch (e: Exception) {
                Log.w(TAG, "Error quitting handler thread", e)
            }
        }

        fun finishWith(result: Result<ByteArray>) {
            if (hasResponded.compareAndSet(false, true)) {
                backgroundHandler.removeCallbacksAndMessages(null)
                cleanup()
                callback(result)
            }
        }

        // 6-second timeout watchdog
        val watchdogRunnable = Runnable {
            Log.w(TAG, "Camera capture watchdog timed out after ${WATCHDOG_TIMEOUT_MS}ms")
            finishWith(Result.failure(TimeoutException(context.getString(R.string.err_camera_timeout_6s))))
        }
        backgroundHandler.postDelayed(watchdogRunnable, WATCHDOG_TIMEOUT_MS)

        try {
            val characteristics = cameraManager.getCameraCharacteristics(cameraId)
            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val jpegSizes = map?.getOutputSizes(ImageFormat.JPEG)

            val chosenSize = chooseOptimalSize(jpegSizes)
            Log.i(TAG, "Configuring SilentCamera: cameraId=$cameraId facing=$facing flash=$flash size=${chosenSize.width}x${chosenSize.height}")

            val reader = ImageReader.newInstance(
                chosenSize.width,
                chosenSize.height,
                ImageFormat.JPEG,
                2
            )
            imageReader = reader

            reader.setOnImageAvailableListener({ ir ->
                try {
                    val image = ir.acquireLatestImage() ?: ir.acquireNextImage()
                    if (image != null) {
                        try {
                            val planes = image.planes
                            if (planes.isNotEmpty()) {
                                val buffer = planes[0].buffer
                                val bytes = ByteArray(buffer.remaining())
                                buffer.get(bytes)
                                Log.i(TAG, "Captured image bytes: ${bytes.size}")
                                finishWith(Result.success(bytes))
                            } else {
                                finishWith(Result.failure(IllegalStateException(context.getString(R.string.err_camera_no_image_planes))))
                            }
                        } finally {
                            image.close()
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Error processing image from reader", e)
                    finishWith(Result.failure(e))
                }
            }, backgroundHandler)

            cameraManager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    cameraDevice = camera
                    try {
                        val surface = reader.surface
                        @Suppress("DEPRECATION")
                        camera.createCaptureSession(
                            listOf(surface),
                            object : CameraCaptureSession.StateCallback() {
                                override fun onConfigured(session: CameraCaptureSession) {
                                    captureSession = session
                                    try {
                                        val captureBuilder = camera.createCaptureRequest(
                                            CameraDevice.TEMPLATE_STILL_CAPTURE
                                        ).apply {
                                            addTarget(surface)
                                            if (flash) {
                                                set(
                                                    CaptureRequest.CONTROL_AE_MODE,
                                                    CaptureRequest.CONTROL_AE_MODE_ON_ALWAYS_FLASH
                                                )
                                                set(
                                                    CaptureRequest.FLASH_MODE,
                                                    CaptureRequest.FLASH_MODE_SINGLE
                                                )
                                            } else {
                                                set(
                                                    CaptureRequest.CONTROL_AE_MODE,
                                                    CaptureRequest.CONTROL_AE_MODE_ON
                                                )
                                                set(
                                                    CaptureRequest.FLASH_MODE,
                                                    CaptureRequest.FLASH_MODE_OFF
                                                )
                                            }
                                        }

                                        session.capture(
                                            captureBuilder.build(),
                                            object : CameraCaptureSession.CaptureCallback() {
                                                override fun onCaptureFailed(
                                                    session: CameraCaptureSession,
                                                    request: CaptureRequest,
                                                    failure: android.hardware.camera2.CaptureFailure
                                                ) {
                                                    super.onCaptureFailed(session, request, failure)
                                                    Log.e(TAG, "Camera capture failed, reason: ${failure.reason}")
                                                    finishWith(Result.failure(Exception(context.getString(R.string.err_camera_capture_failed_reason, failure.reason))))
                                                }
                                            },
                                            backgroundHandler
                                        )
                                    } catch (e: Exception) {
                                        Log.e(TAG, "Error creating capture request", e)
                                        finishWith(Result.failure(e))
                                    }
                                }

                                override fun onConfigureFailed(session: CameraCaptureSession) {
                                    Log.e(TAG, "Failed to configure camera capture session")
                                    finishWith(Result.failure(Exception(context.getString(R.string.err_camera_session_config_failed))))
                                }
                            },
                            backgroundHandler
                        )
                    } catch (e: Exception) {
                        Log.e(TAG, "Error creating capture session on opened camera", e)
                        finishWith(Result.failure(e))
                    }
                }

                override fun onDisconnected(camera: CameraDevice) {
                    Log.w(TAG, "Camera device disconnected")
                    finishWith(Result.failure(Exception(context.getString(R.string.err_camera_disconnected))))
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    val policyDisabled = isCameraDisabledByPolicy(context)
                    val interactive = WifiAccessibilityHelperService.isScreenInteractive(context)
                    val locked = WifiAccessibilityHelperService.isKeyguardLocked(context)
                    val description = describeCameraDeviceError(
                        error = error,
                        context = context,
                        cameraDisabledByPolicy = policyDisabled,
                        screenInteractive = interactive,
                        keyguardLocked = locked
                    )
                    Log.e(TAG, "Camera device error=$error (policyDisabled=$policyDisabled, interactive=$interactive, locked=$locked): $description")
                    finishWith(Result.failure(Exception(description)))
                }
            }, backgroundHandler)

        } catch (e: CameraAccessException) {
            if (e.reason == CameraAccessException.CAMERA_DISABLED) {
                val policyDisabled = isCameraDisabledByPolicy(context)
                val interactive = WifiAccessibilityHelperService.isScreenInteractive(context)
                val locked = WifiAccessibilityHelperService.isKeyguardLocked(context)
                val description = describeCameraDeviceError(
                    error = CameraDevice.StateCallback.ERROR_CAMERA_DISABLED,
                    context = context,
                    cameraDisabledByPolicy = policyDisabled,
                    screenInteractive = interactive,
                    keyguardLocked = locked
                )
                Log.e(TAG, "CameraAccessException CAMERA_DISABLED (policyDisabled=$policyDisabled, interactive=$interactive, locked=$locked): $description", e)
                finishWith(Result.failure(Exception(description, e)))
            } else {
                Log.e(TAG, "CameraAccessException starting camera capture flow (reason=${e.reason})", e)
                finishWith(Result.failure(e))
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start camera capture flow", e)
            finishWith(Result.failure(e))
        }
    }
}
