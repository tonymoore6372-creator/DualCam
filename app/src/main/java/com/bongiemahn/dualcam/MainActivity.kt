package com.bongiemahn.dualcam

import android.Manifest
import android.content.pm.PackageManager
import android.opengl.GLSurfaceView
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var glSurfaceView: GLSurfaceView
    private lateinit var renderer: DualCameraGLRenderer
    private lateinit var recordButton: RecordButton
    private lateinit var statusText: TextView

    private var cameraController: DualCameraController? = null
    private var recorderBridge: RecorderGLBridge? = null
    private var compositeRecorder: CompositeRecorder? = null
    private var isRecording = false

    // Touch-drag state for repositioning the front-camera PiP window.
    private var isDraggingPip = false
    private var dragStartX = 0f
    private var dragStartY = 0f

    private val permissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            setUpCamerasAndRenderer()
        } else {
            statusText.text = "Camera and microphone permission are required."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        recordButton = findViewById(R.id.recordButton)

        renderer = DualCameraGLRenderer()
        glSurfaceView = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
        val root = findViewById<ViewGroup>(R.id.rootContainer)
        root.addView(glSurfaceView, 0, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))

        renderer.onFrameAvailable = {
            glSurfaceView.requestRender()
            if (isRecording) recorderBridge?.renderFrameToRecorder()
        }

        setUpPipDragHandling()
        recordButton.onToggle = { recording -> if (recording) startRecording() else stopRecording() }

        requestNeededPermissions()
    }

    private fun requestNeededPermissions() {
        val needed = listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            .filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) {
            setUpCamerasAndRenderer()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun setUpCamerasAndRenderer() {
        // Renderer's SurfaceTextures only exist once GLSurfaceView has created its GL context,
        // which happens on the GL thread shortly after setRenderer() - queueEvent guarantees
        // this runs after onSurfaceCreated.
        glSurfaceView.queueEvent {
            runOnUiThread { openCameras() }
        }
    }

    private fun openCameras() {
        val controller = DualCameraController(
            context = this,
            backSurface = renderer.backCameraSurface,
            frontSurface = renderer.frontCameraSurface
        )
        val pair = controller.findConcurrentBackFrontPair()
        if (pair == null) {
            statusText.text = "This device does not support using both cameras at once."
            Toast.makeText(this, "No concurrent back+front camera pair found on this device.", Toast.LENGTH_LONG).show()
            return
        }
        controller.open(
            backId = pair.first,
            frontId = pair.second,
            onReady = { runOnUiThread { statusText.text = "" } },
            onError = { msg -> runOnUiThread { statusText.text = msg } }
        )
        cameraController = controller
    }

    private fun setUpPipDragHandling() {
        glSurfaceView.setOnTouchListener { _, event ->
            val w = glSurfaceView.width
            val h = glSurfaceView.height
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    val rect = renderer.currentPipRectPx(w, h)
                    val withinX = event.x >= rect[0] && event.x <= rect[0] + rect[2]
                    val withinY = event.y >= rect[1] && event.y <= rect[1] + rect[3]
                    isDraggingPip = withinX && withinY
                    dragStartX = event.x
                    dragStartY = event.y
                    isDraggingPip
                }
                MotionEvent.ACTION_MOVE -> {
                    if (isDraggingPip) {
                        val nx = (event.x / w).coerceIn(0f, 1f)
                        val ny = (1f - event.y / h).coerceIn(0f, 1f) // convert to GL-style y-up
                        renderer.setPipCenterNormalized(nx, ny)
                        glSurfaceView.requestRender()
                    }
                    isDraggingPip
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDraggingPip) {
                        snapToNearestCorner(event.x / w, 1f - event.y / h)
                        glSurfaceView.requestRender()
                    }
                    val wasDragging = isDraggingPip
                    isDraggingPip = false
                    wasDragging
                }
                else -> false
            }
        }
    }

    private fun snapToNearestCorner(nx: Float, ny: Float) {
        val corners = PipCorner.values()
        val nearest = corners.minByOrNull { c ->
            val dx = c.cx - nx
            val dy = c.cy - ny
            dx * dx + dy * dy
        } ?: PipCorner.TOP_RIGHT
        renderer.snapToCorner(nearest)
    }

    private fun startRecording() {
        val metrics = DisplayMetrics()
        windowManager.defaultDisplay.getRealMetrics(metrics)
        // Keep recording resolution reasonable; adjust as needed for your target devices.
        val width = 1080
        val height = (1080f * metrics.heightPixels / metrics.widthPixels).toInt().let {
            if (it % 2 == 0) it else it + 1
        }

        val recorder = CompositeRecorder(this)
        val inputSurface = try {
            recorder.prepare(width, height)
        } catch (e: Exception) {
            Toast.makeText(this, "Could not start recorder: ${e.message}", Toast.LENGTH_LONG).show()
            recordButton.isRecording = false
            return
        }

        val bridge = RecorderGLBridge(glSurfaceView, renderer)
        bridge.attach(inputSurface)
        recorderBridge = bridge
        compositeRecorder = recorder

        recorder.start()
        isRecording = true
        statusText.text = "Recording..."
    }

    private fun stopRecording() {
        isRecording = false
        try {
            compositeRecorder?.stop()
        } catch (e: Exception) {
            Toast.makeText(this, "Recording may not have saved correctly: ${e.message}", Toast.LENGTH_LONG).show()
        }
        recorderBridge?.detach()
        recorderBridge = null
        compositeRecorder = null
        statusText.text = "Saved to Movies/DualCamRecorder"
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraController?.close()
    }
}
