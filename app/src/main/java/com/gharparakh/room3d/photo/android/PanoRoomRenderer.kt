package com.gharparakh.room3d.photo.android

import android.graphics.Bitmap
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import com.gharparakh.room3d.photo.PanoRoom
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/**
 * Draws a [PanoRoom] in 3D with its 360 photo projected onto the floor, walls and ceiling from the
 * spot it was taken: each pixel looks up the photo along the ray from the camera position, so a
 * crack in the photo appears on the wall where the room geometry puts it. OpenGL ES 2.0, no
 * engine. Orbit mode hides the walls facing the viewer (cut-away); walk mode stands at the camera.
 */
class PanoRoomRenderer(private val room: PanoRoom, private val photo: Bitmap) : GLSurfaceView.Renderer {
    @Volatile var yaw = 0.7f
    @Volatile var pitch = 0.75f
    @Volatile var distance = 0f
    @Volatile var walk = false

    /** Latest view-projection matrix and viewport, read by the Compose pin overlay. */
    @Volatile var viewProj: FloatArray = FloatArray(16)
        private set
    @Volatile var viewport = IntArray(2)
        private set

    private var program = 0
    private var lineProgram = 0
    private var texture = 0
    private lateinit var floorCeil: FloatBuffer
    private var floorCeilCount = 0
    private val wallBuffers = mutableListOf<FloatBuffer>()
    private lateinit var edges: FloatBuffer
    private var edgeCount = 0
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val vp = FloatArray(16)
    private val cx = room.corners.sumOf { it.first }.toFloat() / room.corners.size
    private val cz = room.corners.sumOf { it.second }.toFloat() / room.corners.size

    init {
        distance = defaultDistance()
    }

    fun defaultDistance(): Float = (maxOf(room.perimeter / 4, room.ceilingHeight) * 2.2).toFloat()

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.93f, 0.89f, 0.83f, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        program = link(VERTEX, FRAGMENT)
        lineProgram = link(LINE_VERTEX, LINE_FRAGMENT)
        texture = upload(photo)
        buildMeshes()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        viewport = intArrayOf(width, height)
        Matrix.perspectiveM(proj, 0, if (walk) 75f else 50f, width.toFloat() / height, 0.05f, 100f)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val (w, h) = viewport.let { it[0] to it[1] }
        Matrix.perspectiveM(proj, 0, if (walk) 75f else 50f, w.toFloat() / h.coerceAtLeast(1), 0.05f, 100f)
        val cam: FloatArray
        if (walk) {
            cam = floatArrayOf(0f, room.cameraHeight.toFloat(), 0f)
            val lx = sin(yaw) * cos(pitch - 0.75f); val ly = sin(pitch - 0.75f); val lz = cos(yaw) * cos(pitch - 0.75f)
            Matrix.setLookAtM(view, 0, cam[0], cam[1], cam[2], cam[0] + lx, cam[1] + ly, cam[2] + lz, 0f, 1f, 0f)
        } else {
            val ty = room.ceilingHeight.toFloat() / 2
            cam = floatArrayOf(cx + distance * cos(pitch) * sin(yaw), ty + distance * sin(pitch), cz + distance * cos(pitch) * cos(yaw))
            Matrix.setLookAtM(view, 0, cam[0], cam[1], cam[2], cx, ty, cz, 0f, 1f, 0f)
        }
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
        viewProj = vp.copyOf()

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uVP"), 1, false, vp, 0)
        GLES20.glUniform3f(GLES20.glGetUniformLocation(program, "uCap"), 0f, room.cameraHeight.toFloat(), 0f)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uPano"), 0)
        // Floor always; ceiling only when walking (it would hide the room from above).
        draw(program, floorCeil, if (walk) floorCeilCount else floorCeilCount / 2)
        room.corners.indices.forEach { i -> if (walk || !facesViewer(i, cam)) draw(program, wallBuffers[i], 6) }

        GLES20.glUseProgram(lineProgram)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(lineProgram, "uVP"), 1, false, vp, 0)
        GLES20.glLineWidth(3f)
        val pos = GLES20.glGetAttribLocation(lineProgram, "aPos")
        edges.position(0)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 0, edges)
        GLES20.glDrawArrays(GLES20.GL_LINES, 0, edgeCount)
        GLES20.glDisableVertexAttribArray(pos)
    }

    /** True when wall [i]'s outside faces the viewer, so it would hide the inside of the room. */
    private fun facesViewer(i: Int, cam: FloatArray): Boolean {
        val (ax, az) = room.corners[i]
        val (bx, bz) = room.corners[(i + 1) % room.corners.size]
        val mx = (ax + bx) / 2; val mz = (az + bz) / 2
        var nx = -(bz - az); var nz = bx - ax
        // Point the normal outwards (away from the room centre).
        if (nx * (cx - mx) + nz * (cz - mz) > 0) { nx = -nx; nz = -nz }
        return nx * (cam[0] - mx) + nz * (cam[2] - mz) > 0
    }

    private fun buildMeshes() {
        val tris = triangulate(room.corners)
        val h = room.ceilingHeight.toFloat()
        val fc = ArrayList<Float>()
        for (y in listOf(0f, h)) for (t in tris) for (k in t) { fc += room.corners[k].first.toFloat(); fc += y; fc += room.corners[k].second.toFloat() }
        floorCeil = buffer(fc.toFloatArray()); floorCeilCount = fc.size / 3
        wallBuffers.clear()
        val e = ArrayList<Float>()
        room.corners.indices.forEach { i ->
            val (ax, az) = room.corners[i].let { it.first.toFloat() to it.second.toFloat() }
            val (bx, bz) = room.corners[(i + 1) % room.corners.size].let { it.first.toFloat() to it.second.toFloat() }
            wallBuffers += buffer(floatArrayOf(ax, 0f, az, bx, 0f, bz, bx, h, bz, ax, 0f, az, bx, h, bz, ax, h, az))
            e += listOf(ax, 0f, az, bx, 0f, bz, ax, h, az, bx, h, bz, ax, 0f, az, ax, h, az)
        }
        edges = buffer(e.toFloatArray()); edgeCount = e.size / 3
    }

    private fun draw(prog: Int, b: FloatBuffer, count: Int) {
        val pos = GLES20.glGetAttribLocation(prog, "aPos")
        b.position(0)
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 3, GLES20.GL_FLOAT, false, 0, b)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count)
        GLES20.glDisableVertexAttribArray(pos)
    }

    private fun upload(bmp: Bitmap): Int {
        val max = IntArray(1).also { GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, it, 0) }[0].coerceAtLeast(2048)
        // Power-of-two size for GL_REPEAT across the 360 seam in GLES 2.0.
        val w = minOf(4096, max)
        val scaled = Bitmap.createScaledBitmap(bmp, w, w / 2, true)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_REPEAT)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, scaled, 0)
        if (scaled !== bmp) scaled.recycle()
        return ids[0]
    }

    companion object {
        /** Ear clipping, so L-shaped rooms work too. Returns index triples into [poly]. */
        fun triangulate(poly: List<Pair<Double, Double>>): List<IntArray> {
            val idx = poly.indices.toMutableList()
            val area = poly.indices.sumOf { i -> val a = poly[i]; val b = poly[(i + 1) % poly.size]; a.first * b.second - b.first * a.second }
            if (area < 0) idx.reverse()
            val out = mutableListOf<IntArray>()
            var guard = 0
            while (idx.size > 3 && guard++ < 1000) {
                var clipped = false
                for (k in idx.indices) {
                    val a = idx[(k + idx.size - 1) % idx.size]; val b = idx[k]; val c = idx[(k + 1) % idx.size]
                    if (cross(poly[a], poly[b], poly[c]) <= 0) continue
                    if (idx.any { it != a && it != b && it != c && inTri(poly[it], poly[a], poly[b], poly[c]) }) continue
                    out += intArrayOf(a, b, c); idx.removeAt(k); clipped = true; break
                }
                if (!clipped) break
            }
            if (idx.size == 3) out += intArrayOf(idx[0], idx[1], idx[2])
            return out
        }

        private fun cross(a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>) =
            (b.first - a.first) * (c.second - a.second) - (b.second - a.second) * (c.first - a.first)

        private fun inTri(p: Pair<Double, Double>, a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>) =
            cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0

        private fun buffer(a: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

        private fun link(vs: String, fs: String): Int {
            fun compile(type: Int, src: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, compile(GLES20.GL_VERTEX_SHADER, vs))
                GLES20.glAttachShader(it, compile(GLES20.GL_FRAGMENT_SHADER, fs))
                GLES20.glLinkProgram(it)
            }
        }

        private const val VERTEX = """
            uniform mat4 uVP; attribute vec3 aPos; varying vec3 vWorld;
            void main() { vWorld = aPos; gl_Position = uVP * vec4(aPos, 1.0); }"""
        private const val FRAGMENT = """
            precision highp float;
            uniform sampler2D uPano; uniform vec3 uCap; varying vec3 vWorld;
            void main() {
                vec3 d = normalize(vWorld - uCap);
                float lon = atan(d.x, d.z);
                float lat = asin(clamp(d.y, -1.0, 1.0));
                vec2 uv = vec2(lon / 6.2831853 + 0.5, 0.5 - lat / 3.1415927);
                gl_FragColor = texture2D(uPano, uv);
            }"""
        private const val LINE_VERTEX = """
            uniform mat4 uVP; attribute vec3 aPos;
            void main() { gl_Position = uVP * vec4(aPos, 1.0); }"""
        private const val LINE_FRAGMENT = """
            precision mediump float;
            void main() { gl_FragColor = vec4(0.54, 0.35, 0.27, 1.0); }"""
    }
}
