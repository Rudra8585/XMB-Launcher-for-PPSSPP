package com.rudra.xmb.desktop

import com.rudra.xmb.Themes
import java.awt.Graphics2D
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.util.Calendar
import java.util.stream.IntStream
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The XMB waves: the Android app's wave shader (WaveView.kt), worked out for every screen pixel on the
 * processor, line for line the same maths. Like the phone, it includes the power-on scene: two metal
 * hairlines on black that catch moving light, take on the theme colour, then bend into the waves.
 * As on the phone, the resting waves are redrawn 30 times a second; the power-on scene at full rate.
 */
class Waves {
    private val start = System.nanoTime()
    @Volatile private var target = FloatArray(N) { 0.5f }
    private val colors = FloatArray(N) { -1f }
    @Volatile var animated = true
    /** Theme Settings › Wave Style: 0 Waves Modern, 1 Waves Classic, 2 Original (see WaveShader). */
    @Volatile var style = 0
        set(v) { field = v; wake() }
    @Volatile private var bootStart = 0L
    private var frozenTime = 0f
    private var bright = 1f
    private var brightAt = 0L
    private var light: FloatArray? = null
    private var lightW = 0
    private var lightH = 0

    // Two pictures: the screen shows the finished one while the next is drawn on the waves' own thread.
    @Volatile private var front: BufferedImage? = null
    private var back: BufferedImage? = null
    @Volatile private var wantW = 0
    @Volatile private var wantH = 0
    private val lock = Object()
    @Volatile private var kick = false
    /** When the screen last showed the waves: they aren't drawn while the window is hidden. */
    @Volatile private var shownAt = 0L

    /** The resting background (gradient and light, dimmed for the time of day) without the ribbons. */
    private var bg: IntArray? = null
    private val bgColors = FloatArray(N)
    private var primed = false
    private val classicEdges = FloatArray(com.rudra.xmb.ClassicWaves.SAMPLES * 4)
    private var bgBright = -1f

    private val thread = Thread({ loop() }, "waves").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() }

    fun setPalette(p: Themes.Palette) {
        target = floatArrayOf(*rgb(p.c0), *rgb(p.c1), *rgb(p.c2), *rgb(p.k[4]), *rgb(p.k[5]), *rgb(p.k[6]), *rgb(p.k[7]), *rgb(p.k[8]), *rgb(p.k[9]),
            *rgb(p.o[0]), *rgb(p.o[1]), *rgb(p.o[2]), *rgb(p.o[3]), *rgb(p.o[4]), *rgb(p.o[5]), *rgb(p.o[6]), *rgb(p.o[7]), *rgb(p.o[8]),
            *p.g)
        wake()
    }

    /** Starts the power-on scene [holdSeconds] from now; until then the screen is held black. */
    fun startBoot(holdSeconds: Float = 0f) {
        bootRun = -(holdSeconds * 1e9f).toLong()
        bootTick = 0L
        bootSeconds = -holdSeconds / com.rudra.xmb.WaveShader.BOOT_PACE
        bootStart = System.nanoTime()
        wake()
    }

    // The power-on scene's clock counts only time the waves are drawn in: a slow frame (the graphics card
    // setting up, the window appearing) pauses it, rather than the lines leaping ahead when they show.
    @Volatile private var bootRun = 0L
    @Volatile private var bootTick = 0L

    /** Seconds into the power-on scene as last drawn (negative while held black), or a large value after. */
    @Volatile var bootSeconds = DONE
        private set

    fun finishBoot() { bootStart = 0L; wake() }

    val booting get() = bootStart != 0L

    /** How many frames have been finished: a new one means the screen should be redrawn. */
    /** Called on the waves' thread as each new frame is ready. */
    @Volatile var onFrame: (() -> Unit)? = null
    /** One refresh of the screen: the power-on scene is drawn once per refresh. */
    private val refreshNs: Long = try {
        val hz = java.awt.GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.displayMode.refreshRate
        if (hz in 30..360) 1_000_000_000L / hz else 16_666_667L
    } catch (e: Exception) { 16_666_667L }
    @Volatile var frames = 0L
        private set

    /** Keeps the waves moving; called while the window is on screen. They stop soon after it's hidden. */
    fun keepAlive() {
        val idle = System.nanoTime() - shownAt > 300_000_000L
        shownAt = System.nanoTime()
        if (idle) wake()
    }

    private fun wake() { synchronized(lock) { kick = true; lock.notifyAll() } }

    /** Draws the newest finished waves over [g], [w] × [h] device pixels; the next frame is made meanwhile. */
    fun draw(g: Graphics2D, w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        if (w != wantW || h != wantH) { wantW = w; wantH = h; wake() }
        val im = front
        val t = g.transform
        g.transform = AffineTransform(1.0, 0.0, 0.0, 1.0, t.translateX, t.translateY)
        if (im == null) {
            g.color = java.awt.Color.BLACK
            g.fillRect(0, 0, w, h)
        } else {
            g.drawImage(im, 0, 0, w, h, null)
        }
        g.transform = t
    }

    /** The frame [renderOnce] made (for the bench). */
    fun lastFrame(): BufferedImage? = back

    /** Renders one frame now, on the calling thread (for timing). */
    fun renderOnce(w: Int, h: Int) {
        var im = back
        if (im == null || im.width != w || im.height != h) im = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { back = it }
        render(im, w, h, bootTime())
    }

    /** Renders one frame of the power-on scene [bt] seconds in, on the calling thread (for the bench). */
    fun renderBootAt(w: Int, h: Int, bt: Float) {
        var im = back
        if (im == null || im.width != w || im.height != h) im = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { back = it }
        render(im, w, h, bt)
    }

    /** The graphics card's waves, made on this thread the first time; null if it can't (then the processor draws). */
    private var gl: GlWaves? = null
    private var glTried = false

    private fun loop() {
        var next = System.nanoTime()
        while (true) {
            val w = wantW; val h = wantH
            val hidden = System.nanoTime() - shownAt > 300_000_000L
            if (w > 0 && h > 0 && !hidden) {
                var im = back
                if (im == null || im.width != w || im.height != h) im = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
                val bt = bootTime()
                render(im, w, h, bt)
                back = front
                front = im
                frames++
                // Shown at once: waiting for the window's own timer, on a beat of its own, repeats some
                // frames and drops others, a stutter most visible in the power-on scene.
                onFrame?.invoke()
                val easing = !colorsSettled()
                // As on the phone: the power-on scene at full rate, the resting waves 30 times a second.
                val interval = when {
                    bt < DONE -> refreshNs
                    animated || easing -> 33_000_000L
                    else -> 1_000_000_000L
                }
                next += interval
                val now = System.nanoTime()
                if (next < now) next = now
            } else next = System.nanoTime() + 60_000_000_000L // asleep until shown again
            synchronized(lock) {
                while (!kick) {
                    val wait = (next - System.nanoTime()) / 1_000_000L
                    if (wait <= 0) break
                    lock.wait(wait)
                }
                if (kick) { kick = false; next = System.nanoTime() }
            }
        }
    }

    private fun colorsSettled(): Boolean {
        val t = target
        for (i in 0 until N) if (abs(colors[i] - t[i]) > 0.002f) return false
        return true
    }

    private fun bootTime(): Float {
        if (bootStart == 0L) { bootSeconds = DONE; return DONE }
        val now = System.nanoTime()
        val last = bootTick
        val gap = if (last == 0L) 0L else now - last
        // At most three frames' worth per frame; a long sleep (the window hidden) counts in full.
        val step = if (gap > 1_000_000_000L) gap else minOf(gap, 3 * maxOf(refreshNs, 8_000_000L))
        bootTick = now
        bootRun += step
        val t = com.rudra.xmb.WaveShader.bootAt(bootRun / 1e9f, style)
        if (t > com.rudra.xmb.WaveShader.bootSeconds(style)) bootStart = 0L
        bootSeconds = t
        return t
    }

    private fun render(im: BufferedImage, w: Int, h: Int, bt: Float) {
        val tc = target
        // (The first colours are taken as they are; the Classic patch's may lie below 0, so no sentinel.)
        for (i in 0 until N) colors[i] = if (!primed) tc[i] else colors[i] + (tc[i] - colors[i]) * 0.05f
        primed = true
        if (colorsSettled()) for (i in 0 until N) colors[i] = tc[i]
        val time = if (animated) (System.nanoTime() - start) / 1e9f else frozenTime
        frozenTime = time
        val nowMs = System.currentTimeMillis()
        if (nowMs - brightAt > 10_000L || brightAt == 0L) { bright = daylight(); brightAt = nowMs }

        val px = (im.raster.dataBuffer as DataBufferInt).data
        if (!glTried && Thread.currentThread() === thread) {
            glTried = true
            if (System.getenv("XMB_CPU_WAVES") == null) gl = GlWaves.create()
        }
        gl?.let { g ->
            try {
                g.render(w, h, time, colors, bright, bt, px, style)
                return
            } catch (e: Throwable) {
                System.err.println("Waves: OpenGL failed ($e), drawing on the processor")
                gl = null
            }
        }
        if (style >= 1 && bt < com.rudra.xmb.ClassicWaves.BOOT_DONE) { pspScene(px, w, h, bt, time); return }
        val aspect = w.toFloat() / h
        if (light == null || lightW != w || lightH != h) {
            // Soft light falloff from the upper right, as on the PSP: fixed for the window's size.
            val m = FloatArray(w * h)
            IntStream.range(0, h).parallel().forEach { y ->
                val v = (y + 0.5f) / h
                for (x in 0 until w) {
                    val u = (x + 0.5f) / w
                    val dx = u - 0.85f; val dy = v - 0.15f
                    m[y * w + x] = 0.05f * smooth(0.9f, 0f, sqrt(dx * dx + dy * dy))
                }
            }
            light = m; lightW = w; lightH = h; bg = null
        }
        val lightMap = light!!

        // Everything that depends only on the column, as the phone's vertex shader works it out.
        // The lines fade in slowly from black over the first second, starting gently (the shader's appear).
        val fx = (bt / 1.0f).coerceIn(0f, 1f)
        val appear = fx * fx * fx * (fx * (fx * 6f - 15f) + 10f)
        val cy = LINE_Y // where the lines run, in every style
        // How far the waves have run ahead since the burst (the shader's race()).
        val race = run {
            val r = maxOf(bt - RIPPLE_START, 0f)
            val e = com.rudra.xmb.WaveShader.RACE_EASE
            val tp = 1f / (1f / e + 1f / com.rudra.xmb.WaveShader.RACE_RAMP)
            com.rudra.xmb.WaveShader.RACE_BOOST * (e * (1f - exp(-r / e)) - tp * (1f - exp(-r / tp)) - (e - tp))
        }
        // The burst starts at the left edge and a moment later at the right; each column has its own time
        // since it began (the shader's rippleTime()). It is youngest at the right edge.
        fun rippleAt(u: Float) = bt - RIPPLE_START - RIPPLE_CROSS * u
        val youngest = rippleAt(1f)
        val lift = smooth(2.9f, 3.5f, bt)
        val veil = 1f - lift
        fun shadeAt(v: Float) = mix(0.2f + 0.58f * v * v, 1f, lift)
        val glowShade = mix(0.7f, 1f, lift)
        val hazeIn = smooth(1.6f, 2.1f, bt)
        val haze = hazeIn * (1f - smooth(0f, 0.3f, youngest)) // somewhere on screen
        val lineVis = appear * (1f - smooth(0.05f, 0.4f, youngest)) // somewhere on screen
        // The bundle of hairlines (the shader's): they start a fifth closer together and spread slowly.
        val spread = mix(0.8f, 1f, (bt / 2.35f).coerceIn(0f, 1f))
        val upperY = cy - LINES[0][0] * spread
        val lowerY = cy + LINES[5][0] * spread
        val rippleCol = FloatArray(w)  // the ripple's time at each column
        val morphCol = FloatArray(w)   // how far the lines there have become the waves
        val swingCol = FloatArray(w)   // how much brighter the waves there shine while they swing
        val broadCol = FloatArray(w)   // and how much broader Classic's glow hangs
        val lineCol = FloatArray(w)    // the hairlines' strength there
        val hazeCol = FloatArray(w)
        val pos = Array(5) { FloatArray(w) }   // where each ribbon (Classic: each edge) crosses the column, 0..1 down the screen
        val shim = Array(4) { FloatArray(w) }  // its rim's brightness there, times its strength
        val sheetCol = Array(4) { FloatArray(w) } // the sheet below it, split as exp(r·k) per column...
        val ribbonK = Array(4) { FloatArray(w) }
        val metals = Array(LINES.size) { FloatArray(w) } // each hairline's brightness along it
        val psp = style >= 1
        val orig = style == 2
        val cls = style == 1
        val t = time + race
        if (style == 1) com.rudra.xmb.ClassicWaves.rest(time, bt, classicEdges)
        else if (style == 2) com.rudra.xmb.OriginalWaves.rest(time, bt, classicEdges)
        for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val xx = u * aspect
            val r = rippleAt(u)
            val m = spring(r)             // where the edges are, lines to rest, overshooting (spreadOut())
            val g = smooth(0f, 0.3f, r)   // how far they've become the waves' light (grown())
            val k = 1f - smooth(0f, 0.7f, r)
            rippleCol[x] = r; morphCol[x] = g
            val sw = (1f - lift) * smooth(0f, 0.4f, r)
            swingCol[x] = 1f + 0.8f * sw; broadCol[x] = 1f + 2f * sw
            lineCol[x] = appear * (1f - smooth(0.05f, 0.4f, r))
            hazeCol[x] = hazeIn * (1f - smooth(0f, 0.3f, r))
            if (orig) {
                // Original: the PSP's two measured sheets where they are now (OriginalWaves, as the shader gets them).
                val f = u.coerceIn(0f, 1f) * (com.rudra.xmb.ClassicWaves.SAMPLES - 1)
                val i = minOf(f.toInt(), com.rudra.xmb.ClassicWaves.SAMPLES - 2)
                val fr = f - i
                pos[0][x] = mix(upperY, mix(classicEdges[i * 4], classicEdges[i * 4 + 4], fr), m)
                pos[1][x] = mix(lowerY, mix(classicEdges[i * 4 + 1], classicEdges[i * 4 + 5], fr), m)
                continue
            }
            if (cls) {
                // Waves Classic: the PSP's measured edges where they are now (ClassicWaves, as the shader
                // gets them): 0 and 2 grow from the upper line, 1 and 3 from the lower one.
                val f = u.coerceIn(0f, 1f) * (com.rudra.xmb.ClassicWaves.SAMPLES - 1)
                val i = minOf(f.toInt(), com.rudra.xmb.ClassicWaves.SAMPLES - 2)
                val fr = f - i
                for (e in 0 until 4) {
                    val rr = mix(classicEdges[i * 4 + e], classicEdges[i * 4 + 4 + e], fr)
                    pos[e][x] = mix(if (e % 2 == 0) upperY else lowerY, rr, m)
                }
                continue
            }
            for (fi in 0 until 4) {
                val rk = if (fi < 2) g else g * g
                ribbonK[fi][x] = rk
                val rr = mix(if (fi % 2 == 0) upperY else lowerY, ribbon(xx, fi.toFloat(), k, t), m)
                pos[fi][x] = rr
                shim[fi][x] = (0.55f + 0.45f * sin(xx * 1.3f - time * 0.21f + fi * 1.9f)) * 0.35f * rk
                sheetCol[fi][x] = exp(rr * (9f - fi)) * 0.07f * rk
            }
        }
        if (lineVis > 0f) for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val left = smooth(0.7f, 0.05f, u)
            for (i in LINES.indices) {
                val q = LINES[i]
                metals[i][x] = metal(u, bt, q[5], q[6], q[7]) * q[2] * (if (q[3] > 0f) left else 1f) * lineCol[x]
            }
        }
        val lineY = FloatArray(LINES.size) { i -> if (i == 0 || i == 5) 0f else cy + LINES[i][0] * (if (i < 3) -spread else spread) }
        val hf = h.toFloat()
        val sheetRow = Array(4) { fi -> FloatArray(h) { y -> exp(-((y + 0.5f) / hf) * (9f - fi)) } } // ...and exp(-v·k) per row
        val c = colors.copyOf()
        // The theme colour the glow and the lines take on: the PSP backdrop's, or the modern gradient's.
        val th = if (psp) FloatArray(3) { (c[9 + it] + c[12 + it]) * 0.5f } else FloatArray(3) { (c[it] + c[3 + it]) * 0.5f }
        val gc = smooth(0.9f, 1.9f, bt)
        val glowR = mix(0.6f, th[0], gc); val glowG = mix(0.6f, th[1], gc); val glowB = mix(0.6f, th[2], gc)
        val rise = sqrt((bt / 2.3f).coerceIn(0f, 1f)) * smooth(0f, 0.8f, bt) // eased in from black
        val lc = smooth(1.1f, 1.7f, bt)
        val tint = if (psp) FloatArray(3) { mix(th[it], 1f, 0.3f) } else FloatArray(3) { minOf((c[3 + it] + c[6 + it]) * 0.5f * 1.25f, 1f) }
        val lineR = mix(0.91f, tint[0], lc)
        val lineG = mix(0.93f, tint[1], lc)
        val lineB = mix(0.96f, tint[2], lc)
        // The faint blue lines between the main ones, lavender once the colour comes in.
        val blue = FloatArray(3) { mix(floatArrayOf(0.78f, 0.85f, 1f)[it], mix(tint[it], floatArrayOf(0.8f, 0.7f, 1f)[it], 0.35f), lc) }
        val outScale = mix(if (psp) 1f else bright, 1f, veil) // the PSP's own styles aren't dimmed at night
        // Rows far above every ribbon and line get no light from them (their glow is gone by then).
        var top = Float.MAX_VALUE
        val ribbons = bt > RIPPLE_START
        if (ribbons) for (fi in 0 until (if (cls) 5 else if (orig) 2 else 4)) for (x in 0 until w) top = minOf(top, pos[fi][x])
        if (lineVis > 0f || haze > 0f) top = minOf(top, upperY - 0.15f)
        val firstLit = ((top * hf) - REACH - 4f).toInt()
        val rimW = FloatArray(4) { 1f / (1.3f + it * 0.4f) }
        // The glow, exp(-|v - r|·h/18), split the same way for each side of the ribbon (in doubles: big exponents).
        val gk = hf / 18.0
        val glowBelowRow = DoubleArray(h) { y -> Math.exp(-((y + 0.5) / hf) * gk) }
        val glowAboveRow = DoubleArray(h) { y -> Math.exp(((y + 0.5) / hf) * gk) }
        val glowBelowCol = Array(4) { fi -> DoubleArray(w) { x -> 0.07 * ribbonK[fi][x] * Math.exp(pos[fi][x] * gk) } }
        val glowAboveCol = Array(4) { fi -> DoubleArray(w) { x -> 0.07 * ribbonK[fi][x] * Math.exp(-pos[fi][x] * gk) } }

        fun backdrop(y: Int, x: Int, v: Float, dkRow: Float, out: FloatArray) {
            val u = (x + 0.5f) / w
            var r: Float; var gr: Float; var bl: Float
            if (orig) {
                // Original's backdrop (the shader's originalBack()).
                val sx = ((u - 0.18f) / 0.82f).coerceIn(0f, 1f)
                for (i in 0 until 3) {
                    val l = if (v < 0.5f) mix(c[27 + i], c[33 + i], v / 0.5f) else mix(c[33 + i], c[39 + i], ((v - 0.5f) / 0.5f).coerceAtMost(1f))
                    val r = if (v < 0.5f) mix(c[30 + i], c[36 + i], v / 0.5f) else mix(c[36 + i], c[42 + i], ((v - 0.5f) / 0.5f).coerceAtMost(1f))
                    out[i] = mix(l, r, sx)
                }
                return
            }
            if (psp) {
                // Waves Classic's backdrop (the shader's classicBack()): its nine-colour patch.
                val bx0 = (1f - u) * (1f - u); val bx1 = 2f * u * (1f - u); val bx2 = u * u
                val by0 = (1f - v) * (1f - v); val by1 = 2f * v * (1f - v); val by2 = v * v
                for (i in 0 until 3) {
                    fun row(j: Int) = c[54 + j * 9 + i] * bx0 + c[57 + j * 9 + i] * bx1 + c[60 + j * 9 + i] * bx2
                    out[i] = (row(0) * by0 + row(1) * by1 + row(2) * by2).coerceIn(0f, 1f)
                }
                return
            }
            val gg = (u * 0.42f + v * 0.78f - 0.05f).coerceIn(0f, 1f)
            if (gg < 0.5f) {
                val k = gg * 2f
                r = c[0] + (c[3] - c[0]) * k; gr = c[1] + (c[4] - c[1]) * k; bl = c[2] + (c[5] - c[2]) * k
            } else {
                val k = (gg - 0.5f) * 2f
                r = c[3] + (c[6] - c[3]) * k; gr = c[4] + (c[7] - c[4]) * k; bl = c[5] + (c[8] - c[5]) * k
            }
            val l = lightMap[y * w + x]
            r += l; gr += l; bl += l
            out[0] = r; out[1] = gr; out[2] = bl
        }

        /** Waves Classic: how much white light the edges add at (x, v) (the shader's classicEdge()). */
        val crispW = maxOf(0.0013f, 0.8f / hf)
        fun bandAlpha(x: Int, v: Float): Float {
            val u = (x + 0.5f) / w
            val fadeR = smooth(0.65f, 1f, u)
            val wd = broadCol[x]
            var a = 0f
            for (e in 0 until 4) {
                // Crisp on one side, glowing off on the other: below for the upper line's edges (0, 2),
                // above for the lower one's.
                val s = if (e % 2 == 0) v - pos[e][x] else pos[e][x] - v
                val crisp = smooth(-0.0045f - crispW, -0.0045f + crispW, s)
                if (crisp <= 0f) continue
                val sp = maxOf(s, 0f)
                a += crisp * when (e) {
                    0 -> 0.18f * fexp(minOf(sp / (0.032f * wd), 24f))
                    2 -> 0.18f * fexp(minOf(sp / (0.034f * wd), 24f))
                    1 -> 0.25f * (1f - 0.3f * fadeR) * fexp(minOf(sp / (0.024f * wd), 24f))
                    else -> (1f - 0.15f * fadeR) * (0.17f * fexp(minOf(sp / (0.0173f * wd), 24f)) + 0.034f * fexp(minOf(sp / (0.101f * wd), 24f)))
                }
            }
            return a * swingCol[x] * morphCol[x]
        }

        fun whiteAt(x: Int, v: Float) = bandAlpha(x, v)

        /**
         * Original: the light its two sheets add at (x, v), into [out] (the shader's): each crisp-edged sheet
         * adds its own measured light, and a second, softer one further under its edge.
         */
        fun sheets(x: Int, v: Float, out: FloatArray): Boolean {
            val d0 = v - pos[0][x]; val d1 = v - pos[1][x]
            // As the shader's originalSheet(): a crisp edge and a thin rim a tenth brighter just inside it.
            fun sheet(d: Float): Float { val r = (d - 0.0043f) / 0.0022f; return smooth(-0.0037f, 0.0026f, d) * (1f + 0.11f * exp(-r * r)) }
            val a1 = sheet(d0)
            val a2 = sheet(d1)
            if (a1 + a2 < 0.001f) return false
            val glow = 0.6f * smooth(0.04f, 0.28f, d0) + 0.4f * smooth(0.04f, 0.28f, d1)
            val k = morphCol[x] * minOf(swingCol[x], 1.6f)
            val none = 128f / 255f
            // Together the light under both sheets; the stronger has three fifths of it, the fainter two.
            for (i in 0 until 3) out[i] = (((c[45 + i] - none) + (c[48 + i] - none)) * (0.6f * a1 + 0.4f * a2) + (c[51 + i] - none) * glow) * k
            return true
        }

        /** The ribbons' light at (x, v): sheet below, a sharp rim and a soft glow; 0 far from all of them. */
        fun ribbonLight(x: Int, y: Int, v: Float): Float {
            var add = 0f
            for (fi in 0 until 4) {
                val d = v - pos[fi][x]
                if (d >= 0f) add += sheetCol[fi][x] * sheetRow[fi][y]
                val ad = abs(d) * hf
                if (ad < REACH) {
                    add += (if (d >= 0f) glowBelowCol[fi][x] * glowBelowRow[y] else glowAboveCol[fi][x] * glowAboveRow[y]).toFloat()
                    val rk = ad * rimW[fi]
                    if (rk < 12f) add += fexp(rk) * shim[fi][x] // the sharp rim is gone within a few pixels
                }
            }
            return add
        }

        if (veil <= 0f && lineVis <= 0f) {
            // Resting: the background is the same every frame, so only the ribbons are worked out.
            var b = bg
            if (b == null || b.size != w * h || bgBright != outScale || !c.contentEquals(bgColors)) {
                val nb = IntArray(w * h)
                IntStream.range(0, h).parallel().forEach { y ->
                    val v = (y + 0.5f) / hf
                    val o = FloatArray(3)
                    for (x in 0 until w) {
                        backdrop(y, x, v, 0f, o)
                        nb[y * w + x] = pack(o[0] * outScale, o[1] * outScale, o[2] * outScale, BAYER[(y and 3) * 4 + (x and 3)])
                    }
                }
                b = nb; bg = nb; c.copyInto(bgColors); bgBright = outScale
            }
            val base = b
            IntStream.range(0, h).parallel().forEach { y ->
                val row = y * w
                if (y < firstLit || !ribbons) { System.arraycopy(base, row, px, row, w); return@forEach }
                val v = (y + 0.5f) / hf
                if (orig) {
                    val so = FloatArray(3)
                    for (x in 0 until w) {
                        val p = base[row + x]
                        if (!sheets(x, v, so)) { px[row + x] = p; continue }
                        val dz = BAYER[(y and 3) * 4 + (x and 3)] - 0.5f
                        fun ch(c: Int, t: Float) = (c + t * outScale * 255f + dz).toInt().coerceIn(0, 255)
                        px[row + x] = (ch((p shr 16) and 255, so[0]) shl 16) or (ch((p shr 8) and 255, so[1]) shl 8) or ch(p and 255, so[2])
                    }
                    return@forEach
                }
                if (psp) {
                    val full = outScale * 255f
                    for (x in 0 until w) {
                        val a = whiteAt(x, v)
                        val p = base[row + x]
                        if (a < 0.001f) { px[row + x] = p; continue }
                        val dz = BAYER[(y and 3) * 4 + (x and 3)] - 0.5f
                        fun ch(c: Int) = (c + full * a + dz).toInt().coerceIn(0, 255) // light added, as on the PSP
                        px[row + x] = (ch((p shr 16) and 255) shl 16) or (ch((p shr 8) and 255) shl 8) or ch(p and 255)
                    }
                    return@forEach
                }
                for (x in 0 until w) {
                    val add = ribbonLight(x, y, v) * outScale * 255f
                    val p = base[row + x]
                    if (add < 0.02f) { px[row + x] = p; continue }
                    val ri = minOf(255, ((p shr 16) and 255) + (add + BAYER[(y and 3) * 4 + (x and 3)] - 0.5f).toInt().coerceAtLeast(0))
                    val gi = minOf(255, ((p shr 8) and 255) + (add + BAYER[(y and 3) * 4 + (x and 3)] - 0.5f).toInt().coerceAtLeast(0))
                    val bi = minOf(255, (p and 255) + (add + BAYER[(y and 3) * 4 + (x and 3)] - 0.5f).toInt().coerceAtLeast(0))
                    px[row + x] = (ri shl 16) or (gi shl 8) or bi
                }
            }
            return
        }

        // The power-on scene: everything changes every frame.
        IntStream.range(0, h).parallel().forEach { y ->
            val v = (y + 0.5f) / hf
            val row = y * w
            val lit = y >= firstLit
            val dkRow = rise * 0.34f * Math.pow(smooth(0.5f, 1f, v).toDouble(), 2.25).toFloat()
            val hzRow = if (haze > 0f) exp(-abs(v - cy) / 0.035f) * 0.3f else 0f
            val sh = shadeAt(v)
            val dv = abs(v - cy)
            val o = FloatArray(3)
            for (x in 0 until w) {
                val hz = hzRow * hazeCol[x]
                // The light spreads up and down from the lines over the whole screen (the shader's burst).
                val br = smooth(-0.05f, 0.4f, (bt - 2.47f) * 5f - dv)
                // Before the burst: black and the glow from the bottom. The haze and the hairlines lie over
                // both it and the burst (or), so the lines never blink out.
                val pr = glowR * dkRow; val pg = glowG * dkRow; val pb = glowB * dkRow
                var or = 0f; var og = 0f; var ob = 0f
                if (hz > 0f) { or += tint[0] * hz; og += tint[1] * hz; ob += tint[2] * hz }
                if (lit && lineVis > 0f) {
                    // The bundle of hairlines; the two main ones are where the waves grow from.
                    var a = 0f; var ab = 0f
                    for (i in LINES.indices) {
                        // Each bends with the main line beside it (the shader's shU, shM, shL).
                        val shU = pos[0][x] - upperY
                        val shL = pos[1][x] - lowerY
                        val ly = when (i) {
                            0 -> pos[0][x]; 5 -> pos[1][x]
                            1, 2 -> lineY[i] + shU
                            3, 4 -> lineY[i] + 0.5f * (shU + shL)
                            else -> lineY[i] + shL
                        }
                        val d = abs(v - ly) * hf
                        if (d >= 60f) continue
                        val k = (fexp(d / LINES[i][1]) + fexp(d / 7f) * 0.12f) * metals[i][x]
                        if (LINES[i][4] > 0f) ab += k else a += k
                    }
                    or += lineR * a + blue[0] * ab; og += lineG * a + blue[1] * ab; ob += lineB * a + blue[2] * ab
                }
                var r = pr; var gr = pg; var bl = pb
                if (br > 0f || (lit && ribbons)) {
                    // The dimmed backdrop with the waves; before the light comes, only what the waves add
                    // to it shows, over the black (the shader's bare).
                    backdrop(y, x, v, 0f, o)
                    var sr = o[0] * sh; var sg = o[1] * sh; var sb = o[2] * sh
                    val r0 = sr; val g0 = sg; val b0 = sb
                    if (lit && ribbons) {
                        val add = ribbonLight(x, y, v) * swingCol[x] * glowShade
                        sr += add; sg += add; sb += add
                    }
                    r = mix(pr + maxOf(sr - r0, 0f), sr, br); gr = mix(pg + maxOf(sg - g0, 0f), sg, br); bl = mix(pb + maxOf(sb - b0, 0f), sb, br)
                }
                px[row + x] = pack((r + or) * outScale, (gr + og) * outScale, (bl + ob) * outScale, BAYER[(y and 3) * 4 + (x and 3)])
            }
        }
    }

    /** The power-on scene of the PSP's own styles, as the shader draws it (see BootWaves). */
    private fun pspScene(px: IntArray, w: Int, h: Int, bt: Float, time: Float) {
        val orig = style == 2
        val c = colors.copyOf()
        if (orig) com.rudra.xmb.OriginalWaves.rest(time, bt, classicEdges) else com.rudra.xmb.ClassicWaves.rest(time, bt, classicEdges)
        val scene = FloatArray(4).also { com.rudra.xmb.BootWaves.light(style, bt, it) }
        val in1 = scene[0]
        val th = FloatArray(3) { (c[9 + it] + c[12 + it]) * 0.5f }
        val tM = maxOf(th[0], th[1], th[2]); val tm = 0.8f * minOf(th[0], th[1], th[2])
        val rich = FloatArray(3) { (th[it] - tm) / maxOf(tM - tm, 0.001f) * tM }
        val pale = FloatArray(3) { mix(rich[it], tM, 0.27f) }
        val tint = FloatArray(3) { mix(th[it], 1f, 0.3f) }
        val rise = sqrt((bt / 2.3f).coerceIn(0f, 1f)) * smooth(0f, 0.8f, bt) * 0.38f
        val gc = smooth(0.9f, 1.9f, bt); val lc = smooth(1.1f, 1.7f, bt)
        val line = FloatArray(3) { mix(floatArrayOf(0.91f, 0.93f, 0.96f)[it], tint[it], lc) }
        val blue = FloatArray(3) { mix(floatArrayOf(0.78f, 0.85f, 1f)[it], mix(tint[it], floatArrayOf(0.8f, 0.7f, 1f)[it], 0.35f), lc) }
        val wide = smooth(2.2f, 2.3f, bt)
        val fx = bt.coerceIn(0f, 1f)
        val lineVis = fx * fx * fx * (fx * (fx * 6f - 15f) + 10f) * (1f - if (orig) smooth(2.2f, 2.38f, bt) else smooth(2.35f, 2.58f, bt))
        val born = smooth(2.3f, 2.5f, bt)
        val spread = mix(0.8f, 1f, (bt / 2.35f).coerceIn(0f, 1f))
        val upperY = LINE_Y - LINES[0][0] * spread; val lowerY = LINE_Y + LINES[5][0] * spread
        val hf = h.toFloat()
        val crispW = maxOf(0.0013f, 0.8f / hf)
        val none = 128f / 255f
        val n = com.rudra.xmb.ClassicWaves.SAMPLES
        val even = if (orig) 0.35f else smooth(2f, 2.3f, bt)
        IntStream.range(0, w).parallel().forEach { x ->
            val u = (x + 0.5f) / w
            val f = u * (n - 1); val i = minOf(f.toInt(), n - 2)
            val e = FloatArray(4) { mix(classicEdges[i * 4 + it], classicEdges[i * 4 + 4 + it], f - i) }
            val left = smooth(0.7f, 0.05f, u)
            val m = FloatArray(LINES.size) { val q = LINES[it]; if (lineVis > 0f) metal(u, bt, q[5], q[6], q[7]) * q[2] * (if (q[3] > 0f) left else 1f) * lineVis else 0f }
            val shU = if (orig) 0f else e[0] - upperY; val shL = if (orig) 0f else e[1] - lowerY
            val ly = FloatArray(LINES.size) { LINE_Y + LINES[it][0] * (if (it < 3) -spread else spread) + when (it) { 0, 1, 2 -> shU; 3, 4 -> 0.5f * (shU + shL); else -> shL } }
            val dx = (u - 0.5f) / 0.55f
            val across = mix(exp(-dx * dx), 1f, even) * scene[1] * smooth(1.6f, 2.1f, bt)
            val fadeR = smooth(0.65f, 1f, u)
            val sx = ((u - 0.18f) / 0.82f).coerceIn(0f, 1f)
            val bx0 = (1f - u) * (1f - u); val bx1 = 2f * u * (1f - u); val bx2 = u * u
            for (y in 0 until h) {
                val v = (y + 0.5f) / hf
                val dy = abs(v - LINE_Y)
                val hz = across * mix(exp(-dy / 0.035f), exp(-dy * dy / (scene[2] * scene[2])), wide)
                val preK = rise * Math.pow(v.toDouble(), 4.7).toFloat()
                val dimK = 0.92f * (0.04f + 0.22f * v + 0.74f * v * v * v)
                var a = 0f; var ab = 0f
                if (lineVis > 0f) for (k in LINES.indices) {
                    val d = abs(v - ly[k]) * hf
                    if (d >= 60f) continue
                    val q = (fexp(d / LINES[k][1]) + fexp(d / 7f) * 0.12f) * m[k]
                    if (LINES[k][4] > 0f) ab += q else a += q
                }
                var edge = 0f; var s0 = 0f; var s1 = 0f
                if (orig) {
                    fun sheet(d: Float): Float { val r = (d - 0.0043f) / 0.0022f; return smooth(-0.0037f, 0.0026f, d) * (1f + 0.11f * exp(-r * r)) }
                    s0 = 0.6f * sheet(v - e[0]) + 0.4f * sheet(v - e[1])
                    s1 = 0.6f * smooth(0.04f, 0.28f, v - e[0]) + 0.4f * smooth(0.04f, 0.28f, v - e[1])
                } else if (born > 0f) for (k in 0 until 4) {
                    val s = if (k % 2 == 0) v - e[k] else e[k] - v
                    val crisp = smooth(-0.0045f - crispW, -0.0045f + crispW, s)
                    if (crisp <= 0f) continue
                    val sp = maxOf(s, 0f)
                    edge += born * crisp * when (k) {
                        0 -> 0.18f * exp(-sp / 0.032f)
                        2 -> 0.18f * exp(-sp / 0.034f)
                        1 -> 0.25f * (1f - 0.3f * fadeR) * exp(-sp / 0.024f)
                        else -> (1f - 0.15f * fadeR) * (0.17f * exp(-sp / 0.0173f) + 0.034f * exp(-sp / 0.101f))
                    }
                }
                val by0 = (1f - v) * (1f - v); val by1 = 2f * v * (1f - v); val by2 = v * v
                fun ch(k: Int): Float {
                    val over = mix(pale[k], rich[k], wide * 0.7f) * hz + line[k] * a + blue[k] * ab
                    val pre = mix(0.6f, pale[k], gc) * preK
                    val dim = if (orig) pre * (1f - scene[3]) else mix(pre, rich[k] * dimK, scene[3])
                    if (orig) {
                        val l = if (v < 0.5f) mix(c[27 + k], c[33 + k], v / 0.5f) else mix(c[33 + k], c[39 + k], (v - 0.5f) / 0.5f)
                        val r = if (v < 0.5f) mix(c[30 + k], c[36 + k], v / 0.5f) else mix(c[36 + k], c[42 + k], (v - 0.5f) / 0.5f)
                        val lit = (mix(l, r, sx) + (c[45 + k] + c[48 + k] - 2f * none) * s0 + (c[51 + k] - none) * s1).coerceIn(0f, 1f)
                        return lit * in1 + dim * (1f - in1) + over
                    }
                    fun row(j: Int) = c[54 + j * 9 + k] * bx0 + c[57 + j * 9 + k] * bx1 + c[60 + j * 9 + k] * bx2
                    val back = (row(0) * by0 + row(1) * by1 + row(2) * by2).coerceIn(0f, 1f)
                    return back * in1 + (dim + over) * (1f - in1) + edge
                }
                px[y * w + x] = pack(ch(0).coerceAtLeast(0f), ch(1).coerceAtLeast(0f), ch(2).coerceAtLeast(0f), BAYER[(y and 3) * 4 + (x and 3)])
            }
        }
    }

    private fun pack(r: Float, g: Float, b: Float, dz: Float): Int {
        val ri = (minOf(r, 1f) * 255f + dz).toInt().coerceIn(0, 255)
        val gi = (minOf(g, 1f) * 255f + dz).toInt().coerceIn(0, 255)
        val bi = (minOf(b, 1f) * 255f + dz).toInt().coerceIn(0, 255)
        return (ri shl 16) or (gi shl 8) or bi
    }

    /** Where the edges are [r] seconds into the burst, 0 the lines and 1 at rest (the shader's spreadOut()). */
    private fun spring(r: Float): Float {
        if (r <= 0f) return 0f
        val w = com.rudra.xmb.WaveShader.SPRING_RATE; val d = com.rudra.xmb.WaveShader.SPRING_DAMP
        return 1f - exp(-r / d) * (cos(w * r) + sin(w * r) / (w * d))
    }

    /** k = 0: the resting ribbon; up to 1 while the ripple has just set it going (the shader's). */
    private fun ribbon(x: Float, fi: Float, k: Float, time: Float): Float {
        val amp = (0.035f + fi * 0.008f) * (1f + 0.5f * k)
        val t = time + fi * 7f
        val phase = fi * 2.1f + 0.8f * k
        val freq = 1.05f + fi * 0.21f
        val base = mix(0.445f, 0.60f, 1f - k) + fi * 0.035f // out of the boot lines, sinking to rest (the shader's)
        return base + amp * sin(x * freq + t * 0.28f + phase) +
            amp * 0.55f * sin(x * freq * 1.9f - t * 0.19f + phase * 1.7f) +
            amp * 0.35f * sin(x * freq * 0.5f + t * 0.11f + phase * 0.3f)
    }

    /** A streak of light shooting in along a hairline from the left edge, as in the shader. */
    private fun streak(u: Float, t: Float, s: Float): Float {
        val a = t - s
        if (a <= 0f || a > 1.2f) return 0f
        val x = u - 0.5f * a
        val lit = if (x < 0f) 0.55f + 0.45f * exp(x / 0.1f) else exp(-x * x / 0.0012f)
        return lit * smooth(0f, 0.15f, a) * (1f - smooth(0.55f, 1.2f, a))
    }

    /** Brightness along a metal hairline, as in the shader: an even shine and up to two streaks. */
    private fun metal(u: Float, t: Float, s1: Float, s2: Float, grain: Float): Float {
        val sheen = 0.55f + 0.15f * sin(u * (7f + 4f * grain) + t * (0.3f + 0.3f * grain) + grain * 2f)
        return 0.75f * (sheen + 0.9f * (streak(u, t, s1) + streak(u, t, s2)))
    }

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun smooth(e0: Float, e1: Float, x: Float): Float {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun rgb(c: Int) = floatArrayOf(((c shr 16) and 255) / 255f, ((c shr 8) and 255) / 255f, (c and 255) / 255f)

    /** The PSP background dims at night and is brightest at midday. */
    private fun daylight(): Float {
        val c = Calendar.getInstance()
        val h = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
        val d = Math.cos((h - 13.0) / 24.0 * 2 * Math.PI).toFloat()
        return 0.80f + 0.20f * (d * 0.5f + 0.5f)
    }

    companion object {
        private const val RIPPLE_START = com.rudra.xmb.WaveShader.RIPPLE_START
        private const val RIPPLE_CROSS = com.rudra.xmb.WaveShader.RIPPLE_CROSS
        /** Colours: the modern gradient's three, then the six the PSP backdrop is made from. */
        private const val N = 81

        /** The middle of the hairline bundle, as a part of the screen's height. */
        private const val LINE_Y = 0.4975f

        /**
         * The boot hairlines, as in the shader, top to bottom: distance from [LINE_Y] (a positive number:
         * the first three are above it), weight in pixels, strength, fading to the right (1), blue (1),
         * then their light's speed, phase and grain. 0 and 5 are the main ones.
         */
        // Each hairline: height, weight, strength, fades right, blue, its streaks' start times, grain.
        private val LINES = arrayOf(
            floatArrayOf(0.0225f, 0.9f, 0.80f, 0f, 0f, 0.25f, 1.9f, 0.0f),
            floatArrayOf(0.0253f, 0.8f, 0.30f, 1f, 0f, 0.55f, -9.0f, 0.4f),
            floatArrayOf(0.0086f, 0.9f, 0.60f, 0f, 0f, 0.75f, -9.0f, 0.7f),
            floatArrayOf(0.0005f, 0.8f, 0.45f, 1f, 1f, 0.05f, 1.0f, 0.2f),
            floatArrayOf(0.0044f, 0.8f, 0.40f, 1f, 1f, 0.08f, 1.1f, 0.9f),
            floatArrayOf(0.0229f, 1.3f, 1.00f, 0f, 0f, 0.00f, 0.9f, 1.0f),
            floatArrayOf(0.0275f, 1.1f, 0.80f, 0f, 0f, 1.10f, -9.0f, 0.6f),
            floatArrayOf(0.0294f, 0.8f, 0.40f, 1f, 0f, 0.02f, 1.1f, 0.3f),
        )

        private const val DONE = 1000f
        /** How far (in pixels) a ribbon's rim and glow reach before they are too faint to see. */
        private const val REACH = 140f

        /** exp(-x) for x in 0..24, in 1/256 steps: the shader's exp, fast enough for every pixel. */
        private val EXP = FloatArray(24 * 256 + 1) { exp(-it / 256f) }

        private fun fexp(x: Float): Float {
            if (x >= 24f) return 0f
            val f = x * 256f
            val i = f.toInt()
            val k = f - i
            return EXP[i] + (EXP[i + 1] - EXP[i]) * k
        }

        private val BAYER = floatArrayOf(
            0f, 8f, 2f, 10f, 12f, 4f, 14f, 6f, 3f, 11f, 1f, 9f, 15f, 7f, 13f, 5f,
        ).map { (it + 0.5f) / 16f }.toFloatArray()
    }
}
