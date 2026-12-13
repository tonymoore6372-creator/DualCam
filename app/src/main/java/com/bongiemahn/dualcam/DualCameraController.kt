package com.bongiemahn.dualcam

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface

/**
 * Opens the back and front cameras AT THE SAME TIME using the Camera2
 * "concurrent camera" API (Android 11 / API 30+). Not every device exposes a
 * supported back+front combo - [findConcurrentBackFrontPair] returns null if
 * this phone can't do it, and the caller should tell the user clearly rather
 * than silently failing.
 */
class DualCameraController(
    private val context: Context,
    private val backSurface: Surface,
    private val frontSurface: Surface
) {
    companion object {
        private const val TAG = "DualCameraController"
    }

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var backDevice: CameraDevice? = null
    private var frontDevice: CameraDevice? = null
    private var backSession: CameraCaptureSession? = null
    private var frontSession: CameraCaptureSession? = null

    private val bgThread = HandlerThread("DualCameraBg").apply { start() }
    private val bgHandler = Handler(bgThread.looper)

    /** Returns the (backId, frontId) pair this device supports opening together, or null. */
    @SuppressLint("MissingPermission")
    fun findConcurrentBackFrontPair(): Pair<String, String>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

        val concurrentSets = cameraManager.concurrentCameraIds
        for (set in concurrentSets) {
            var back: String? = null
            var front: String? = null
            for (id in set) {
                val facing = cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)
                when (facing) {
                    CameraCharacteristics.LENS_FACING_BACK -> back = id
                    CameraCharacteristics.LENS_FACING_FRONT -> front = id
                }
            }
            if (back != null && front != null) return Pair(back, front)
        }
        return null
    }

    @SuppressLint("MissingPermission")
    fun open(backId: String, frontId: String, onReady: () -> Unit, onError: (String) -> Unit) {
        var opened = 0
        val tryStartSessions = {
            opened++
            if (opened == 2) {
                startSessionFor(backDevice!!, backSurface) { backSession = it; onReady() }
                startSessionFor(frontDevice!!, frontSurface) { frontSession = it }
            }
        }

        cameraManager.openCamera(backId, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                backDevice = device
                tryStartSessions()
            }
            override fun onDisconnected(device: CameraDevice) { device.close() }
            override fun onError(device: CameraDevice, error: Int) {
                device.close()
                onError("Back camera error: $error")
            }
        }, bgHandler)

        cameraManager.openCamera(frontId, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                frontDevice = device
                tryStartSessions()
            }
            override fun onDisconnected(device: CameraDevice) { device.close() }
            override fun onError(device: CameraDevice, error: Int) {
                device.close()
                onError("Front camera error: $error")
            }
        }, bgHandler)
    }

    private fun startSessionFor(
        device: CameraDevice,
        previewSurface: Surface,
        onConfigured: (CameraCaptureSession) -> Unit
    ) {
        device.createCaptureSession(listOf(previewSurface), object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) {
                val requestBuilder = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                requestBuilder.addTarget(previewSurface)
                session.setRepeatingRequest(requestBuilder.build(), null, bgHandler)
                onConfigured(session)
            }
            override fun onConfigureFailed(session: CameraCaptureSession) {
                Log.e(TAG, "Capture session configuration failed")
            }
        }, bgHandler)
    }

    fun close() {
        backSession?.close(); frontSession?.close()
        backDevice?.close(); frontDevice?.close()
        bgThread.quitSafely()
    }
}
