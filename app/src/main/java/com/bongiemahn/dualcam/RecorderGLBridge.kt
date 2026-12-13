package com.bongiemahn.dualcam

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLSurface
import android.opengl.GLSurfaceView
import android.view.Surface

/**
 * While recording, this creates a second EGL window surface that points at
 * the MediaRecorder's input Surface, shares the GLSurfaceView's existing GL
 * context, and re-runs the same [DualCameraGLRenderer.drawScene] draw call
 * into it every time a new camera frame arrives. That's what "bakes" the
 * live on-screen composition (back fullscreen + front PiP wherever the user
 * has dragged it) into the actual recorded video file.
 *
 * All EGL calls here MUST run on the GLSurfaceView's own GL thread, which is
 * why every public method is dispatched through glSurfaceView.queueEvent.
 */
class RecorderGLBridge(
    private val glSurfaceView: GLSurfaceView,
    private val renderer: DualCameraGLRenderer
) {
    private var recorderEglSurface: EGLSurface? = null
    private var recorderSurface: Surface? = null

    fun attach(targetSurface: Surface) {
        recorderSurface = targetSurface
        glSurfaceView.queueEvent {
            val display = EGL14.eglGetCurrentDisplay()
            val context = EGL14.eglGetCurrentContext()
            val config = chooseConfig(display)
            val attribs = intArrayOf(EGL14.EGL_NONE)
            recorderEglSurface = EGL14.eglCreateWindowSurface(display, config, targetSurface, attribs, 0)
        }
    }

    /** Call this every time onFrameAvailable fires while recording is active. */
    fun renderFrameToRecorder() {
        glSurfaceView.queueEvent {
            val surface = recorderEglSurface ?: return@queueEvent
            val display = EGL14.eglGetCurrentDisplay()
            val context = EGL14.eglGetCurrentContext()
            val onScreenSurface = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)

            EGL14.eglMakeCurrent(display, surface, surface, context)
            renderer.drawScene()
            EGL14.eglSwapBuffers(display, surface)

            // restore the on-screen surface as current for the regular preview draw
            EGL14.eglMakeCurrent(display, onScreenSurface, onScreenSurface, context)
        }
    }

    fun detach() {
        glSurfaceView.queueEvent {
            recorderEglSurface?.let {
                EGL14.eglDestroySurface(EGL14.eglGetCurrentDisplay(), it)
            }
            recorderEglSurface = null
            recorderSurface = null
        }
    }

    private fun chooseConfig(display: android.opengl.EGLDisplay): EGLConfig {
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, numConfigs, 0)
        return configs[0]!!
    }
}
