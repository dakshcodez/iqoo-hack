package com.gharparakh.room3d.android

import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.util.Log
import com.gharparakh.room3d.CaptureFlow
import com.gharparakh.room3d.CaptureState
import com.gharparakh.room3d.CaptureStep
import com.gharparakh.room3d.Mat4
import com.gharparakh.room3d.Vec3
import com.gharparakh.telemetry.LOG_TAG
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Frame
import com.google.ar.core.Plane
import com.google.ar.core.Session
import com.google.ar.core.TrackingState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.ConcurrentLinkedQueue
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Draws the camera image and the room being traced, and turns taps into floor corners, a ceiling
 * height or wall pins. Runs on the GLSurfaceView's thread: ARCore's update and hit tests must run
 * where its camera texture lives.
 *
 * Kept deliberately small: one shader for the camera image, one for coloured points and lines.
 * Line width above 1 px is not supported by every GPU (UNVERIFIED on the team's phones), so
 * corners and pins are also drawn as large points.
 */
class ArCaptureRenderer(
    private val session: Session,
    private val flow: CaptureFlow,
    /** Current display rotation (Surface.ROTATION_*), read on each surface change. */
    private val displayRotation: () -> Int,
) : GLSurfaceView.Renderer {

    private val taps = ConcurrentLinkedQueue<FloatArray>()
    private var viewWidth = 1
    private var viewHeight = 1
    private var cameraTexture = 0
    private var bgProgram = 0
    private var lineProgram = 0
    private var frameCount = 0

    private val quadNdc: FloatBuffer = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
    private val quadUv: FloatBuffer = floatBuffer(FloatArray(8))
    private val view = FloatArray(16)
    private val projection = FloatArray(16)

    /** Queues a tap at view pixel ([x], [y]); handled on the next frame. */
    fun onTap(x: Float, y: Float) {
        taps.add(floatArrayOf(x, y))
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        val tex = IntArray(1)
        GLES20.glGenTextures(1, tex, 0)
        cameraTexture = tex[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        session.setCameraTextureName(cameraTexture)
        bgProgram = program(BG_VERTEX, BG_FRAGMENT)
        lineProgram = program(LINE_VERTEX, LINE_FRAGMENT)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        GLES20.glViewport(0, 0, width, height)
        session.setDisplayGeometry(displayRotation(), width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val frame = try {
            session.update()
        } catch (e: Exception) {
            // Paused, or the camera was taken by another app. The screen shows "tracking lost".
            Log.w(LOG_TAG, "ARCore update failed", e)
            flow.setTracking(false, 0)
            return
        }
        drawCamera(frame)
        val camera = frame.camera
        val tracking = camera.trackingState == TrackingState.TRACKING
        if (frameCount++ % 30 == 0 || !tracking) {
            val planes = if (tracking) session.getAllTrackables(Plane::class.java).count { it.trackingState == TrackingState.TRACKING && it.subsumedBy == null } else 0
            flow.setTracking(tracking, planes)
        }
        if (!tracking) {
            taps.clear()
            return
        }
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(projection, 0, NEAR, FAR)
        while (true) handleTap(frame, taps.poll() ?: break)
        drawRoom(flow.state.value)
    }

    private fun handleTap(frame: Frame, tap: FloatArray) {
        val s = flow.state.value
        when (s.step) {
            CaptureStep.FLOOR -> {
                val hit = frame.hitTest(tap[0], tap[1]).firstOrNull { h ->
                    val plane = h.trackable as? Plane
                    plane != null && plane.type == Plane.Type.HORIZONTAL_UPWARD_FACING && plane.isPoseInPolygon(h.hitPose)
                }
                if (hit == null) flow.floorTapMissed()
                else hit.hitPose.let { flow.addCorner(Vec3(it.tx().toDouble(), it.ty().toDouble(), it.tz().toDouble())) }
            }
            CaptureStep.CEILING -> {
                // A detected ceiling plane is the better measurement; ceilings are often too plain to detect.
                val ceilingHit = frame.hitTest(tap[0], tap[1]).firstOrNull { h ->
                    val plane = h.trackable as? Plane
                    plane != null && plane.type == Plane.Type.HORIZONTAL_DOWNWARD_FACING && plane.isPoseInPolygon(h.hitPose)
                }
                if (ceilingHit != null) flow.ceilingPlane(ceilingHit.hitPose.ty().toDouble())
                else ray(tap)?.let { (o, d) -> flow.ceilingRay(o, d) }
            }
            CaptureStep.PINS -> ray(tap)?.let { (o, d) -> flow.pinRay(o, d) }
        }
    }

    private fun ray(tap: FloatArray): Pair<Vec3, Vec3>? = Mat4.screenRay(view, projection, tap[0], tap[1], viewWidth, viewHeight)

    private fun drawCamera(frame: Frame) {
        if (frame.hasDisplayGeometryChanged()) {
            quadNdc.position(0)
            quadUv.position(0)
            frame.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES, quadNdc, Coordinates2d.TEXTURE_NORMALIZED, quadUv)
        }
        if (frame.timestamp == 0L) return // no camera image yet
        GLES20.glDisable(GLES20.GL_DEPTH_TEST)
        GLES20.glDepthMask(false)
        GLES20.glUseProgram(bgProgram)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, cameraTexture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(bgProgram, "uTexture"), 0)
        val pos = GLES20.glGetAttribLocation(bgProgram, "aPosition")
        val uv = GLES20.glGetAttribLocation(bgProgram, "aUv")
        quadNdc.position(0)
        quadUv.position(0)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quadNdc)
        GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, quadUv)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glEnableVertexAttribArray(uv)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glDisableVertexAttribArray(pos)
        GLES20.glDisableVertexAttribArray(uv)
        GLES20.glDepthMask(true)
    }

    private fun drawRoom(s: CaptureState) {
        val mvp = Mat4.multiply(projection, view)
        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lineProgram, "uMvp"), 1, false, mvp, 0)
        val g = s.geometry
        if (g == null) {
            // Tracing: the corners so far, joined in order.
            val pts = s.worldCorners
            drawPoints(pts, CORNER_COLOR, 28f)
            if (pts.size >= 2) drawLines(pts.zipWithNext().flatMap { listOf(it.first, it.second) }, EDGE_COLOR)
            return
        }
        // Closed: a wireframe box up to the ceiling height (the default height until one is set).
        val bottom = g.corners.map { flow.toWorld(s, Vec3(it.x, it.y, 0.0))!! }
        val top = g.corners.map { flow.toWorld(s, Vec3(it.x, it.y, g.ceilingHeight))!! }
        val segments = ArrayList<Vec3>()
        for (i in bottom.indices) {
            val j = (i + 1) % bottom.size
            segments += listOf(bottom[i], bottom[j], top[i], top[j], bottom[i], top[i])
        }
        drawLines(segments, if (s.ceilingSet) EDGE_COLOR else EDGE_PENDING_COLOR)
        drawPoints(bottom, CORNER_COLOR, 20f)
        val pins = g.pins.mapNotNull { pin -> g.pinPosition(pin)?.let { flow.toWorld(s, it) } }
        drawPoints(pins, PIN_COLOR, 36f)
    }

    private fun drawPoints(points: List<Vec3>, color: FloatArray, size: Float) {
        if (points.isEmpty()) return
        GLES20.glUniform1f(GLES20.glGetUniformLocation(lineProgram, "uPointSize"), size)
        draw(points, color, GLES20.GL_POINTS)
    }

    private fun drawLines(points: List<Vec3>, color: FloatArray) {
        if (points.size < 2) return
        GLES20.glLineWidth(6f)
        draw(points, color, GLES20.GL_LINES)
    }

    private fun draw(points: List<Vec3>, color: FloatArray, mode: Int) {
        val buf = floatBuffer(FloatArray(points.size * 3).also { a ->
            points.forEachIndexed { i, p -> a[i * 3] = p.x.toFloat(); a[i * 3 + 1] = p.y.toFloat(); a[i * 3 + 2] = p.z.toFloat() }
        })
        GLES20.glUniform4fv(GLES20.glGetUniformLocation(lineProgram, "uColor"), 1, color, 0)
        val pos = GLES20.glGetAttribLocation(lineProgram, "aPosition")
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 0, buf)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glDrawArrays(mode, 0, points.size)
        GLES20.glDisableVertexAttribArray(pos)
    }

    private fun program(vertex: String, fragment: String): Int {
        fun shader(type: Int, src: String): Int {
            val id = GLES20.glCreateShader(type)
            GLES20.glShaderSource(id, src)
            GLES20.glCompileShader(id)
            val ok = IntArray(1)
            GLES20.glGetShaderiv(id, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader compile failed: " + GLES20.glGetShaderInfoLog(id) }
            return id
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, vertex))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, fragment))
        GLES20.glLinkProgram(p)
        return p
    }

    private companion object {
        const val NEAR = 0.05f
        const val FAR = 100f
        val CORNER_COLOR = floatArrayOf(1f, 0.76f, 0.03f, 1f)
        val EDGE_COLOR = floatArrayOf(0.13f, 0.85f, 0.62f, 1f)
        val EDGE_PENDING_COLOR = floatArrayOf(1f, 1f, 1f, 0.8f)
        val PIN_COLOR = floatArrayOf(0.93f, 0.25f, 0.25f, 1f)

        const val BG_VERTEX = """
            attribute vec2 aPosition;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                vUv = aUv;
            }
        """
        const val BG_FRAGMENT = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vUv;
            uniform samplerExternalOES uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vUv);
            }
        """
        const val LINE_VERTEX = """
            uniform mat4 uMvp;
            uniform float uPointSize;
            attribute vec3 aPosition;
            void main() {
                gl_Position = uMvp * vec4(aPosition, 1.0);
                gl_PointSize = uPointSize;
            }
        """
        const val LINE_FRAGMENT = """
            precision mediump float;
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """

        fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(values)
                position(0)
            }
    }
}
