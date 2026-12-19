package com.rudra.xmb.desktop

import com.rudra.xmb.ClassicWaves
import com.rudra.xmb.WaveShader
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_FLOAT
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.invoke.MethodHandle

/**
 * The phone's wave shader run on the graphics card, through Windows' own OpenGL (called directly,
 * no extra library). It draws into an off-screen picture that is read back for the menu to draw over.
 * Everything here must run on one thread: the one that called [create].
 */
class GlWaves private constructor(private val arena: Arena) {
    private val linker = Linker.nativeLinker()
    private val gl = SymbolLookup.libraryLookup("opengl32", arena)
    private val user32 = SymbolLookup.libraryLookup("user32", arena)
    private val gdi32 = SymbolLookup.libraryLookup("gdi32", arena)

    private fun fn(lib: SymbolLookup, name: String, desc: FunctionDescriptor): MethodHandle =
        linker.downcallHandle(lib.find(name).orElseThrow { IllegalStateException("no $name") }, desc)

    private val wglGetProcAddress = fn(gl, "wglGetProcAddress", FunctionDescriptor.of(ADDRESS, ADDRESS))

    /** An OpenGL 2 function, found through the driver. */
    private fun ext(name: String, desc: FunctionDescriptor): MethodHandle {
        val p = wglGetProcAddress.invokeWithArguments(arena.allocateUtf8String(name)) as MemorySegment
        val a = p.address()
        if (a == 0L || a == 1L || a == 2L || a == 3L || a == -1L) throw IllegalStateException("no $name")
        return linker.downcallHandle(p, desc)
    }

    private fun v(vararg args: ValueLayout) = FunctionDescriptor.ofVoid(*args)
    private fun i(vararg args: ValueLayout) = FunctionDescriptor.of(JAVA_INT, *args)

    private lateinit var glViewport: MethodHandle
    private lateinit var glDrawArrays: MethodHandle
    private lateinit var glReadPixels: MethodHandle
    private lateinit var glPixelStorei: MethodHandle
    private lateinit var glUseProgram: MethodHandle
    private lateinit var glUniform1f: MethodHandle
    private lateinit var glUniform2f: MethodHandle
    private lateinit var glUniform3f: MethodHandle
    private lateinit var glUniform4f: MethodHandle
    private lateinit var glEnableVertexAttribArray: MethodHandle
    private lateinit var glVertexAttribPointer: MethodHandle
    private lateinit var glBindFramebuffer: MethodHandle
    private lateinit var glBindRenderbuffer: MethodHandle
    private lateinit var glRenderbufferStorage: MethodHandle
    private lateinit var glFramebufferRenderbuffer: MethodHandle
    private lateinit var glCheckFramebufferStatus: MethodHandle
    private lateinit var glGenFramebuffers: MethodHandle
    private lateinit var glGenRenderbuffers: MethodHandle
    private lateinit var glDeleteRenderbuffers: MethodHandle

    private var program = 0
    private var aPos = 0
    private var uRes = 0; private var uTime = 0; private var uC0 = 0; private var uC1 = 0; private var uC2 = 0
    private var uBright = 0; private var uBoot = 0; private var uStyle = -1
    private val uK = IntArray(6)
    private val uO = IntArray(9)
    private val uG = IntArray(9)
    private val uEdge = IntArray(ClassicWaves.SAMPLES)
    private val edges = FloatArray(ClassicWaves.SAMPLES * 4)
    private var uScene = -1
    private val scene = FloatArray(4)
    private lateinit var quad: MemorySegment
    private var fbo = 0
    private var rbo = 0
    private var fbW = 0
    private var fbH = 0
    private var pixels: MemorySegment = MemorySegment.NULL
    private val one: MemorySegment = arena.allocate(JAVA_INT)

    private fun setUp() {
        // A hidden window of a built-in kind, just to have something to make an OpenGL context on.
        val createWindow = fn(user32, "CreateWindowExA", FunctionDescriptor.of(ADDRESS,
            JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS))
        val hwnd = createWindow.invokeWithArguments(0, arena.allocateUtf8String("STATIC"), arena.allocateUtf8String("xmb-waves"),
            0x80000000.toInt(), 0, 0, 16, 16, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL, MemorySegment.NULL) as MemorySegment
        if (hwnd.address() == 0L) throw IllegalStateException("no window")
        val dc = fn(user32, "GetDC", FunctionDescriptor.of(ADDRESS, ADDRESS)).invokeWithArguments(hwnd) as MemorySegment
        val pfd = arena.allocate(40)
        pfd.set(ValueLayout.JAVA_SHORT, 0, 40.toShort())
        pfd.set(ValueLayout.JAVA_SHORT, 2, 1.toShort())
        pfd.set(JAVA_INT, 4, 0x4 or 0x20 or 0x1) // draw to window, OpenGL, double buffered
        pfd.set(ValueLayout.JAVA_BYTE, 9, 32.toByte())
        val format = fn(gdi32, "ChoosePixelFormat", i(ADDRESS, ADDRESS)).invokeWithArguments(dc, pfd) as Int
        if (format == 0) throw IllegalStateException("no pixel format")
        if ((fn(gdi32, "SetPixelFormat", i(ADDRESS, JAVA_INT, ADDRESS)).invokeWithArguments(dc, format, pfd) as Int) == 0) throw IllegalStateException("SetPixelFormat")
        val ctx = fn(gl, "wglCreateContext", FunctionDescriptor.of(ADDRESS, ADDRESS)).invokeWithArguments(dc) as MemorySegment
        if (ctx.address() == 0L) throw IllegalStateException("no context")
        if ((fn(gl, "wglMakeCurrent", i(ADDRESS, ADDRESS)).invokeWithArguments(dc, ctx) as Int) == 0) throw IllegalStateException("wglMakeCurrent")

        glViewport = fn(gl, "glViewport", v(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT))
        glDrawArrays = fn(gl, "glDrawArrays", v(JAVA_INT, JAVA_INT, JAVA_INT))
        glReadPixels = fn(gl, "glReadPixels", v(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS))
        glPixelStorei = fn(gl, "glPixelStorei", v(JAVA_INT, JAVA_INT))
        val createShader = ext("glCreateShader", i(JAVA_INT))
        val shaderSource = ext("glShaderSource", v(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS))
        val compileShader = ext("glCompileShader", v(JAVA_INT))
        val getShaderiv = ext("glGetShaderiv", v(JAVA_INT, JAVA_INT, ADDRESS))
        val getShaderInfoLog = ext("glGetShaderInfoLog", v(JAVA_INT, JAVA_INT, ADDRESS, ADDRESS))
        val createProgram = ext("glCreateProgram", i())
        val attachShader = ext("glAttachShader", v(JAVA_INT, JAVA_INT))
        val linkProgram = ext("glLinkProgram", v(JAVA_INT))
        val getProgramiv = ext("glGetProgramiv", v(JAVA_INT, JAVA_INT, ADDRESS))
        val getAttribLocation = ext("glGetAttribLocation", i(JAVA_INT, ADDRESS))
        val getUniformLocation = ext("glGetUniformLocation", i(JAVA_INT, ADDRESS))
        glUseProgram = ext("glUseProgram", v(JAVA_INT))
        glUniform1f = ext("glUniform1f", v(JAVA_INT, JAVA_FLOAT))
        glUniform2f = ext("glUniform2f", v(JAVA_INT, JAVA_FLOAT, JAVA_FLOAT))
        glUniform3f = ext("glUniform3f", v(JAVA_INT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT))
        glUniform4f = ext("glUniform4f", v(JAVA_INT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT, JAVA_FLOAT))
        glEnableVertexAttribArray = ext("glEnableVertexAttribArray", v(JAVA_INT))
        glVertexAttribPointer = ext("glVertexAttribPointer", v(JAVA_INT, JAVA_INT, JAVA_INT, ValueLayout.JAVA_BYTE, JAVA_INT, ADDRESS))
        glGenFramebuffers = ext("glGenFramebuffers", v(JAVA_INT, ADDRESS))
        glBindFramebuffer = ext("glBindFramebuffer", v(JAVA_INT, JAVA_INT))
        glGenRenderbuffers = ext("glGenRenderbuffers", v(JAVA_INT, ADDRESS))
        glDeleteRenderbuffers = ext("glDeleteRenderbuffers", v(JAVA_INT, ADDRESS))
        glBindRenderbuffer = ext("glBindRenderbuffer", v(JAVA_INT, JAVA_INT))
        glRenderbufferStorage = ext("glRenderbufferStorage", v(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT))
        glFramebufferRenderbuffer = ext("glFramebufferRenderbuffer", v(JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT))
        glCheckFramebufferStatus = ext("glCheckFramebufferStatus", i(JAVA_INT))

        // The phone's shaders are OpenGL ES; desktop OpenGL 2.1 takes them once precision words are blanked.
        val header = "#version 120\n#define lowp\n#define mediump\n#define highp\n"
        fun es(src: String) = header + src.lines().filterNot { it.trim().startsWith("precision ") }.joinToString("\n")
        fun compile(type: Int, src: String): Int {
            val sh = createShader.invokeWithArguments(type) as Int
            val text = arena.allocateUtf8String(es(src))
            val ptr = arena.allocate(ADDRESS).also { it.set(ADDRESS, 0, text) }
            shaderSource.invokeWithArguments(sh, 1, ptr, MemorySegment.NULL)
            compileShader.invokeWithArguments(sh)
            getShaderiv.invokeWithArguments(sh, 0x8B81, one) // COMPILE_STATUS
            if (one.get(JAVA_INT, 0) == 0) {
                val log = arena.allocate(4096)
                getShaderInfoLog.invokeWithArguments(sh, 4096, MemorySegment.NULL, log)
                throw IllegalStateException("shader: " + log.getUtf8String(0))
            }
            return sh
        }
        program = createProgram.invokeWithArguments() as Int
        attachShader.invokeWithArguments(program, compile(0x8B31, WaveShader.VERTEX))
        attachShader.invokeWithArguments(program, compile(0x8B30, WaveShader.FRAGMENT))
        linkProgram.invokeWithArguments(program)
        getProgramiv.invokeWithArguments(program, 0x8B82, one) // LINK_STATUS
        if (one.get(JAVA_INT, 0) == 0) throw IllegalStateException("link failed")
        fun uniform(n: String) = getUniformLocation.invokeWithArguments(program, arena.allocateUtf8String(n)) as Int
        aPos = getAttribLocation.invokeWithArguments(program, arena.allocateUtf8String("aPos")) as Int
        uRes = uniform("uRes"); uTime = uniform("uTime"); uC0 = uniform("uC0"); uC1 = uniform("uC1"); uC2 = uniform("uC2")
        uBright = uniform("uBright"); uBoot = uniform("uBoot"); uStyle = uniform("uStyle")
        for (i in 0 until 6) uK[i] = uniform("uK$i")
        for (i in 0 until 9) uO[i] = uniform("uO$i")
        for (i in 0 until 9) uG[i] = uniform("uG$i")
        for (i in uEdge.indices) uEdge[i] = uniform("uEdge[$i]")
        uScene = uniform("uScene")

        // As on the phone: a strip of thin columns, the wave shapes worked out at each column edge.
        val n = WaveShader.COLUMNS
        quad = arena.allocateArray(JAVA_FLOAT, ((n + 1) * 4).toLong())
        for (k in 0..n) {
            val x = -1f + 2f * k / n
            quad.setAtIndex(JAVA_FLOAT, (k * 4).toLong(), x); quad.setAtIndex(JAVA_FLOAT, (k * 4 + 1).toLong(), -1f)
            quad.setAtIndex(JAVA_FLOAT, (k * 4 + 2).toLong(), x); quad.setAtIndex(JAVA_FLOAT, (k * 4 + 3).toLong(), 1f)
        }
        glGenFramebuffers.invokeWithArguments(1, one)
        fbo = one.get(JAVA_INT, 0)
    }

    private fun size(w: Int, h: Int) {
        if (w == fbW && h == fbH) return
        if (rbo != 0) { one.set(JAVA_INT, 0, rbo); glDeleteRenderbuffers.invokeWithArguments(1, one) }
        glGenRenderbuffers.invokeWithArguments(1, one)
        rbo = one.get(JAVA_INT, 0)
        glBindRenderbuffer.invokeWithArguments(0x8D41, rbo)
        glRenderbufferStorage.invokeWithArguments(0x8D41, 0x8058, w, h) // RGBA8
        glBindFramebuffer.invokeWithArguments(0x8D40, fbo)
        glFramebufferRenderbuffer.invokeWithArguments(0x8D40, 0x8CE0, 0x8D41, rbo)
        val status = glCheckFramebufferStatus.invokeWithArguments(0x8D40) as Int
        if (status != 0x8CD5) throw IllegalStateException("framebuffer $status")
        pixels = arena.allocate(w.toLong() * h * 4, 64)
        fbW = w; fbH = h
    }

    /**
     * Draws one frame with the phone's uniforms and copies it into [out] (w × h, 0xRRGGBB, top row first).
     */
    fun render(w: Int, h: Int, time: Float, c: FloatArray, bright: Float, boot: Float, out: IntArray, style: Int = 0) {
        size(w, h)
        glBindFramebuffer.invokeWithArguments(0x8D40, fbo)
        glViewport.invokeWithArguments(0, 0, w, h)
        glUseProgram.invokeWithArguments(program)
        glEnableVertexAttribArray.invokeWithArguments(aPos)
        glVertexAttribPointer.invokeWithArguments(aPos, 2, 0x1406, 0.toByte(), 0, quad)
        glUniform2f.invokeWithArguments(uRes, w.toFloat(), h.toFloat())
        glUniform1f.invokeWithArguments(uTime, time)
        glUniform3f.invokeWithArguments(uC0, c[0], c[1], c[2])
        glUniform3f.invokeWithArguments(uC1, c[3], c[4], c[5])
        glUniform3f.invokeWithArguments(uC2, c[6], c[7], c[8])
        for (i in 0 until 6) glUniform3f.invokeWithArguments(uK[i], c[9 + i * 3], c[10 + i * 3], c[11 + i * 3])
        for (i in 0 until 9) glUniform3f.invokeWithArguments(uO[i], c[27 + i * 3], c[28 + i * 3], c[29 + i * 3])
        for (i in 0 until 9) glUniform3f.invokeWithArguments(uG[i], c[54 + i * 3], c[55 + i * 3], c[56 + i * 3])
        if (style == 1 || style == 2) {
            if (style == 1) ClassicWaves.rest(time, boot, edges) else com.rudra.xmb.OriginalWaves.rest(time, boot, edges)
            for (i in uEdge.indices) glUniform4f.invokeWithArguments(uEdge[i], edges[i * 4], edges[i * 4 + 1], edges[i * 4 + 2], edges[i * 4 + 3])
            com.rudra.xmb.BootWaves.light(style, boot, scene)
            glUniform4f.invokeWithArguments(uScene, scene[0], scene[1], scene[2], scene[3])
        }
        glUniform1f.invokeWithArguments(uBright, bright)
        glUniform1f.invokeWithArguments(uBoot, boot)
        if (uStyle >= 0) glUniform1f.invokeWithArguments(uStyle, style.toFloat())
        glDrawArrays.invokeWithArguments(5, 0, (WaveShader.COLUMNS + 1) * 2) // TRIANGLE_STRIP
        glPixelStorei.invokeWithArguments(0x0D05, 4) // PACK_ALIGNMENT
        glReadPixels.invokeWithArguments(0, 0, w, h, 0x80E1, 0x8367, pixels) // BGRA, 8_8_8_8_REV: 0xAARRGGBB ints
        // OpenGL's rows run bottom to top.
        for (y in 0 until h) MemorySegment.copy(pixels, JAVA_INT, (h - 1 - y).toLong() * w * 4, out, y * w, w)
    }

    companion object {
        /** OpenGL waves on this thread, or null (with the reason logged) if the graphics card can't. */
        fun create(): GlWaves? = try {
            GlWaves(Arena.ofAuto()).also { it.setUp() }
        } catch (e: Throwable) {
            System.err.println("Waves: no OpenGL ($e), drawing on the processor")
            null
        }

    }
}
