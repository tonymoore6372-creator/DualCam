package com.bongiemahn.dualcam

import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** Which corner the floating front-camera preview currently snaps to. */
enum class PipCorner(val cx: Float, val cy: Float) {
    // Normalized center positions (0..1), with a margin baked in.
    TOP_LEFT(0.22f, 0.86f),
    TOP_RIGHT(0.78f, 0.86f),
    BOTTOM_LEFT(0.22f, 0.20f),
    BOTTOM_RIGHT(0.78f, 0.20f)
    // Note: y is in GL space (0 = bottom, 1 = top), so "TOP_LEFT" here maps to
    // the visual top-left of the screen - see mapping in MainActivity.
}

private const val VERTEX_SHADER = """
    attribute vec4 aPosition;
    attribute vec4 aTexCoord;
    uniform mat4 uTexMatrix;
    varying vec2 vTexCoord;
    void main() {
        gl_Position = aPosition;
        vTexCoord = (uTexMatrix * aTexCoord).xy;
    }
"""

private const val FRAGMENT_SHADER = """
    #extension GL_OES_EGL_image_external : require
    precision mediump float;
    varying vec2 vTexCoord;
    uniform samplerExternalOES uTexture;
    void main() {
        gl_FragColor = texture2D(uTexture, vTexCoord);
    }
"""

/**
 * Renders the back camera full-screen and the front camera as a small
 * draggable rectangle on top, into whatever surface GLSurfaceView gives it.
 *
 * The SAME drawing routine is re-used by [RecorderGLBridge] against the
 * MediaRecorder's input Surface, so the exported video file contains the
 * PiP baked in at wherever the user last placed it.
 */
class DualCameraGLRenderer : GLSurfaceView.Renderer {

    // Surfaces the Camera2 API will stream frames into.
    lateinit var backSurfaceTexture: SurfaceTexture
        private set
    lateinit var frontSurfaceTexture: SurfaceTexture
        private set
    lateinit var backCameraSurface: Surface
        private set
    lateinit var frontCameraSurface: Surface
        private set

    private var program = 0
    private var backTextureId = 0
    private var frontTextureId = 0

    private val backTexMatrix = FloatArray(16)
    private val frontTexMatrix = FloatArray(16)

    @Volatile var onFrameAvailable: (() -> Unit)? = null

    // Current normalized PiP center + half-size, guarded by this lock.
    private val lock = Any()
    private var pipCenterX = PipCorner.TOP_RIGHT.cx
    private var pipCenterY = PipCorner.TOP_RIGHT.cy
    private var pipHalfW = 0.17f
    private var pipHalfH = 0.17f * (16f / 9f) // placeholder, corrected once we know aspect

    private var viewportW = 1
    private var viewportH = 1

    fun setPipCenterNormalized(x: Float, y: Float) {
        synchronized(lock) {
            pipCenterX = x.coerceIn(pipHalfW, 1f - pipHalfW)
            pipCenterY = y.coerceIn(pipHalfH, 1f - pipHalfH)
        }
    }

    fun snapToCorner(corner: PipCorner) {
        synchronized(lock) {
            pipCenterX = corner.cx
            pipCenterY = corner.cy
        }
    }

    fun currentPipRectPx(viewW: Int, viewH: Int): FloatArray {
        synchronized(lock) {
            val cx = pipCenterX * viewW
            val cy = (1f - pipCenterY) * viewH // flip: renderer uses GL-style y-up
            val halfWpx = pipHalfW * viewW
            val halfHpx = pipHalfH * viewH
            return floatArrayOf(cx - halfWpx, cy - halfHpx, halfWpx * 2, halfHpx * 2)
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)

        val textures = IntArray(2)
        GLES20.glGenTextures(2, textures, 0)
        backTextureId = textures[0]
        frontTextureId = textures[1]

        for (id in textures) {
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, id)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        }

        backSurfaceTexture = SurfaceTexture(backTextureId).apply {
            setOnFrameAvailableListener { onFrameAvailable?.invoke() }
        }
        frontSurfaceTexture = SurfaceTexture(frontTextureId).apply {
            setOnFrameAvailableListener { onFrameAvailable?.invoke() }
        }
        backCameraSurface = Surface(backSurfaceTexture)
        frontCameraSurface = Surface(frontSurfaceTexture)

        program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewportW = width
        viewportH = height
        GLES20.glViewport(0, 0, width, height)
        backSurfaceTexture.setDefaultBufferSize(width, height)
        frontSurfaceTexture.setDefaultBufferSize(width, height)
        synchronized(lock) {
            pipHalfW = 0.17f
            pipHalfH = pipHalfW * (width.toFloat() / height.toFloat())
        }
    }

    override fun onDrawFrame(gl: GL10?) {
        drawScene()
    }

    /** Shared draw routine - also called by [RecorderGLBridge] for the recorder's own EGL surface. */
    fun drawScene() {
        backSurfaceTexture.updateTexImage()
        backSurfaceTexture.getTransformMatrix(backTexMatrix)
        frontSurfaceTexture.updateTexImage()
        frontSurfaceTexture.getTransformMatrix(frontTexMatrix)

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        GLES20.glUseProgram(program)

        // 1. Back camera, full screen.
        drawQuad(
            textureId = backTextureId,
            texMatrix = backTexMatrix,
            left = -1f, bottom = -1f, right = 1f, top = 1f
        )

        // 2. Front camera, small movable rectangle on top.
        val rectPx = currentPipRectPx(viewportW, viewportH)
        val left = (rectPx[0] / viewportW) * 2f - 1f
        val right = ((rectPx[0] + rectPx[2]) / viewportW) * 2f - 1f
        val bottom = 1f - ((rectPx[1] + rectPx[3]) / viewportH) * 2f
        val top = 1f - (rectPx[1] / viewportH) * 2f

        GLES20.glEnable(GLES20.GL_SCISSOR_TEST)
        GLES20.glScissor(
            rectPx[0].toInt(), (viewportH - rectPx[1] - rectPx[3]).toInt(),
            rectPx[2].toInt(), rectPx[3].toInt()
        )
        GLES20.glClear(GLES20.GL_DEPTH_BUFFER_BIT)
        drawQuad(
            textureId = frontTextureId,
            texMatrix = frontTexMatrix,
            left = left, bottom = bottom, right = right, top = top,
            mirrorHorizontally = true // front camera looks correct to the user mirrored
        )
        GLES20.glDisable(GLES20.GL_SCISSOR_TEST)
    }

    private fun drawQuad(
        textureId: Int,
        texMatrix: FloatArray,
        left: Float, bottom: Float, right: Float, top: Float,
        mirrorHorizontally: Boolean = false
    ) {
        val positions = floatArrayOf(
            left, bottom,
            right, bottom,
            left, top,
            right, top
        )
        val texCoords = if (mirrorHorizontally) {
            floatArrayOf(
                1f, 0f, 0f, 1f,
                0f, 0f, 0f, 1f,
                1f, 1f, 0f, 1f,
                0f, 1f, 0f, 1f
            )
        } else {
            floatArrayOf(
                0f, 0f, 0f, 1f,
                1f, 0f, 0f, 1f,
                0f, 1f, 0f, 1f,
                1f, 1f, 0f, 1f
            )
        }

        val posBuffer = toFloatBuffer(positions)
        val texBuffer = toFloatBuffer(texCoords)

        val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
        val aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
        val uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
        val uTexture = GLES20.glGetUniformLocation(program, "uTexture")

        GLES20.glEnableVertexAttribArray(aPosition)
        GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, posBuffer)

        GLES20.glEnableVertexAttribArray(aTexCoord)
        GLES20.glVertexAttribPointer(aTexCoord, 4, GLES20.GL_FLOAT, false, 0, texBuffer)

        GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
        GLES20.glUniform1i(uTexture, 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(aPosition)
        GLES20.glDisableVertexAttribArray(aTexCoord)
    }

    private fun toFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(data); position(0)
        }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }
}
