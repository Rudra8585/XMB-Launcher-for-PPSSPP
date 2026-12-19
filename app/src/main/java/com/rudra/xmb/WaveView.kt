package com.rudra.xmb

import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Calendar
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * The XMB wave background, rendered live in a fragment shader.
 * It also renders the power-on scene behind the "Sony Computer Entertainment" text: two metal hairlines on
 * black that catch moving light, take on the theme colour, then bend down into the waves as the black lifts.
 */
class WaveView(context: Context) : GLSurfaceView(context) {
    private val renderer = WaveRenderer()

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    /**
     * Performance Mode: the waves are drawn on a smaller surface that the screen scales up (they are soft
     * gradients, so this barely shows) and a little less often.
     */
    var lowPower = false
        set(v) { field = v; applySize() }

    private fun applySize() {
        renderer.lowPower = lowPower
        if (width == 0 || height == 0) return
        if (lowPower) holder.setFixedSize((width * LOW_SCALE).toInt(), (height * LOW_SCALE).toInt())
        else holder.setSizeFromLayout()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (lowPower) post { applySize() }
    }

    fun setPalette(p: Themes.Palette) = queueEvent { renderer.target = floatsOf(p) }

    /** Waves are hidden (but the gradient stays) when the user turns animation off. */
    fun setAnimated(on: Boolean) = queueEvent { renderer.animated = on }

    /** Theme Settings › Wave Style: 0 Waves Modern, 1 Waves Classic, 2 Original (see [WaveShader]). */
    fun setStyle(style: Int) = queueEvent { renderer.style = style }

    /**
     * Starts the power-on scene [holdSeconds] from now; until then the screen is held black. It hands
     * over to the normal waves by itself.
     */
    fun startBoot(holdSeconds: Float = 0f) {
        renderer.frozenBoot = -1f
        renderer.bootStart = System.nanoTime() + (holdSeconds * 1e9f).toLong()
    }

    /** Debug builds: pins the power-on scene [seconds] in, for frame-by-frame comparison. */
    fun freezeBoot(seconds: Float) {
        renderer.frozenBoot = seconds
    }

    /** Skips straight to the resting waves. */
    fun finishBoot() {
        renderer.frozenBoot = -1f
        renderer.bootStart = 0L
    }

    private fun floatsOf(p: Themes.Palette) = floatArrayOf(
        *rgb(p.c0), *rgb(p.c1), *rgb(p.c2), *rgb(p.k[4]), *rgb(p.k[5]), *rgb(p.k[6]), *rgb(p.k[7]), *rgb(p.k[8]), *rgb(p.k[9]),
        *rgb(p.o[0]), *rgb(p.o[1]), *rgb(p.o[2]), *rgb(p.o[3]), *rgb(p.o[4]), *rgb(p.o[5]), *rgb(p.o[6]), *rgb(p.o[7]), *rgb(p.o[8]),
        *p.g,
    )

    private fun rgb(c: Int) = floatArrayOf(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f)

    private class WaveRenderer : Renderer {
        @Volatile var target = FloatArray(N) { 0.5f }
        @Volatile var animated = true
        @Volatile var bootStart = 0L // 0 = not booting
        @Volatile var frozenBoot = -1f
        @Volatile var lowPower = false
        @Volatile var style = 0
        private val colors = FloatArray(N) { -1f }
        private var primed = false
        private var program = 0
        private var width = 1
        private var height = 1
        private val start = System.nanoTime()
        private var frozenTime = 0f
        private lateinit var quad: FloatBuffer
        private var uPos = 0; private var uRes = 0; private var uTime = 0; private var uC0 = 0; private var uC1 = 0
        private var uC2 = 0; private var uBright = 0; private var uBoot = 0; private var uStyle = 0
        private val uK = IntArray(6)
        private val uO = IntArray(9)
        private val uG = IntArray(9)
        private var uEdge = 0
        private var uScene = 0
        private val scene = FloatArray(4)
        private val edges = FloatArray(ClassicWaves.SAMPLES * 4)
        private var bright = 1f
        private var brightAt = 0L

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            program = link(VERTEX, FRAGMENT)
            // A strip of thin columns: the wave shapes depend only on x, so they are worked out once per
            // column edge in the vertex shader (and blended across, invisibly) instead of for every pixel.
            val v = FloatArray((COLUMNS + 1) * 4)
            for (i in 0..COLUMNS) {
                val x = -1f + 2f * i / COLUMNS
                v[i * 4] = x; v[i * 4 + 1] = -1f
                v[i * 4 + 2] = x; v[i * 4 + 3] = 1f
            }
            quad = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                .put(v).also { it.position(0) }
            uPos = GLES20.glGetAttribLocation(program, "aPos")
            uRes = GLES20.glGetUniformLocation(program, "uRes")
            uTime = GLES20.glGetUniformLocation(program, "uTime")
            uC0 = GLES20.glGetUniformLocation(program, "uC0")
            uC1 = GLES20.glGetUniformLocation(program, "uC1")
            uC2 = GLES20.glGetUniformLocation(program, "uC2")
            uBright = GLES20.glGetUniformLocation(program, "uBright")
            uBoot = GLES20.glGetUniformLocation(program, "uBoot")
            uStyle = GLES20.glGetUniformLocation(program, "uStyle")
            for (i in 0 until 6) uK[i] = GLES20.glGetUniformLocation(program, "uK$i")
            for (i in 0 until 9) uO[i] = GLES20.glGetUniformLocation(program, "uO$i")
            for (i in 0 until 9) uG[i] = GLES20.glGetUniformLocation(program, "uG$i")
            uEdge = GLES20.glGetUniformLocation(program, "uEdge")
            uScene = GLES20.glGetUniformLocation(program, "uScene")
        }

        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
            width = w; height = h
            GLES20.glViewport(0, 0, w, h)
        }

        private var lastDraw = 0L

        override fun onDrawFrame(gl: GL10?) {
            // The resting waves drift slowly: 30 fps looks the same as 60 for half the GPU work and
            // battery. The power-on scene runs at full rate; with animation off, a few frames a second
            // are enough to ease between themes.
            val interval = when {
                bootStart != 0L || frozenBoot >= 0f -> 0L
                animated -> if (lowPower) 40_000_000L else 33_000_000L
                else -> 100_000_000L
            }
            val wait = lastDraw + interval - System.nanoTime() - 2_000_000L // swap waits for vsync anyway
            if (wait > 0) Thread.sleep(wait / 1_000_000L, (wait % 1_000_000L).toInt())
            lastDraw = System.nanoTime()
            // Ease towards a new theme instead of snapping, like the PSP does.
            val t = target
            // (The first colours are taken as they are; the Classic patch's may lie below 0, so no sentinel.)
            for (i in 0 until N) colors[i] = if (!primed) t[i] else colors[i] + (t[i] - colors[i]) * 0.05f
            primed = true
            val time = if (animated) (System.nanoTime() - start) / 1e9f else frozenTime
            frozenTime = time

            // The day's brightness changes by the minute: no need to ask the calendar every frame.
            if (lastDraw - brightAt > 10_000_000_000L || brightAt == 0L) { bright = daylight(); brightAt = lastDraw }

            GLES20.glUseProgram(program)
            GLES20.glEnableVertexAttribArray(uPos)
            GLES20.glVertexAttribPointer(uPos, 2, GLES20.GL_FLOAT, false, 0, quad)
            GLES20.glUniform2f(uRes, width.toFloat(), height.toFloat())
            GLES20.glUniform1f(uTime, time)
            GLES20.glUniform3f(uC0, colors[0], colors[1], colors[2])
            GLES20.glUniform3f(uC1, colors[3], colors[4], colors[5])
            GLES20.glUniform3f(uC2, colors[6], colors[7], colors[8])
            for (i in 0 until 6) GLES20.glUniform3f(uK[i], colors[9 + i * 3], colors[10 + i * 3], colors[11 + i * 3])
            for (i in 0 until 9) GLES20.glUniform3f(uO[i], colors[27 + i * 3], colors[28 + i * 3], colors[29 + i * 3])
            for (i in 0 until 9) GLES20.glUniform3f(uG[i], colors[54 + i * 3], colors[55 + i * 3], colors[56 + i * 3])
            val boot = bootTime()
            if (style == 1 || style == 2) {
                if (style == 1) ClassicWaves.rest(time, boot, edges) else OriginalWaves.rest(time, boot, edges)
                GLES20.glUniform4fv(uEdge, ClassicWaves.SAMPLES, edges, 0)
                BootWaves.light(style, boot, scene)
                GLES20.glUniform4fv(uScene, 1, scene, 0)
            }
            GLES20.glUniform1f(uBright, bright)
            GLES20.glUniform1f(uBoot, boot)
            GLES20.glUniform1f(uStyle, style.toFloat())
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, (COLUMNS + 1) * 2)
        }

        /** Seconds into the power-on scene, or a large value once it is over. */
        private fun bootTime(): Float {
            val frozen = frozenBoot
            if (frozen >= 0f) return frozen
            val startAt = bootStart
            if (startAt == 0L) return DONE
            val t = WaveShader.bootAt((System.nanoTime() - startAt) / 1e9f, style)
            if (t > WaveShader.bootSeconds(style)) bootStart = 0L
            return t
        }

        /** The PSP background dims at night and is brightest at midday. */
        private fun daylight(): Float {
            val c = Calendar.getInstance()
            val h = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
            val d = Math.cos((h - 13.0) / 24.0 * 2 * Math.PI).toFloat() // 1 at 1pm, -1 at 1am
            return 0.80f + 0.20f * (d * 0.5f + 0.5f)
        }

        private fun link(vs: String, fs: String): Int {
            fun compile(type: Int, src: String) = GLES20.glCreateShader(type).also {
                GLES20.glShaderSource(it, src); GLES20.glCompileShader(it)
            }
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, compile(GLES20.GL_VERTEX_SHADER, vs))
                GLES20.glAttachShader(it, compile(GLES20.GL_FRAGMENT_SHADER, fs))
                GLES20.glLinkProgram(it)
            }
        }
    }

    companion object {
        /** After this many seconds the power-on scene has fully become the resting waves. */
        /** Colours handed to the shader: the modern gradient's 3, the PSP backdrop's 6, the Original's 9 and the Classic patch's 9. */
        private const val N = 81
        private const val DONE = 1000f
        private const val LOW_SCALE = 0.6f
        private const val COLUMNS = WaveShader.COLUMNS
        private const val VERTEX = WaveShader.VERTEX
        private const val FRAGMENT = WaveShader.FRAGMENT
    }
}
