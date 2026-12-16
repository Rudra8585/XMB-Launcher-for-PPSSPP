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
    private var bgBright = -1f

    private val thread = Thread({ loop() }, "waves").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() }

    fun setPalette(p: Themes.Palette) {
        target = floatArrayOf(*rgb(p.c0), *rgb(p.c1), *rgb(p.c2), *rgb(p.k[4]), *rgb(p.k[5]), *rgb(p.k[6]), *rgb(p.k[7]), *rgb(p.k[8]), *rgb(p.k[9]),
            *rgb(p.o[0]), *rgb(p.o[1]), *rgb(p.o[2]), *rgb(p.o[3]), *rgb(p.o[4]), *rgb(p.o[5]), *rgb(p.o[6]), *rgb(p.o[7]), *rgb(p.o[8]))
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
        val t = bootRun / 1e9f / com.rudra.xmb.WaveShader.BOOT_PACE
        if (t > BOOT_SECONDS) bootStart = 0L
        bootSeconds = t
        return t
    }

    private fun render(im: BufferedImage, w: Int, h: Int, bt: Float) {
        val tc = target
        for (i in 0 until N) colors[i] = if (colors[i] < 0f) tc[i] else colors[i] + (tc[i] - colors[i]) * 0.05f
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
        val s = settle(bt)
        val morph = smooth(2.44f, 2.72f, bt)
        // The lines fade in slowly from black over the first second, starting gently (the shader's appear).
        val fx = (bt / 1.0f).coerceIn(0f, 1f)
        val appear = fx * fx * fx * (fx * (fx * 6f - 15f) + 10f)
        val cy = LINE_Y // where the lines run, in every style
        // How far the waves have run ahead while they burst (the shader's race()).
        val rx = ((bt - 2.45f) / 1.0f).coerceIn(0f, 1f)
        val race = 5f * (rx - sin(6.2832f * rx) / 6.2832f) - 5f
        val lineVis = appear * (1f - smooth(2.46f, 2.6f, bt)) // gone by 2.6 s, curled into the waves
        // The burst, as in the shader: the waves fill the screen dimly (a fifth as bright up top, three
        // quarters at the bottom), then all of it brightens together from 2.93 s to 3.45 s.
        val burst = smooth(2.44f, 2.66f, bt) // overall; each row's own is burstAt()
        // The burst lights the band round the lines first and spreads up and down at six screens a second.
        fun burstAt(v: Float) = smooth(0f, 0.16f, (bt - 2.47f) * 6f - abs(v - cy))
        val lift = smooth(2.93f, 3.45f, bt)
        val veil = 1f - lift
        fun shadeAt(v: Float) = mix(0.2f + 0.58f * v * v, 1f, lift)
        val swing = 1f + 1.2f * (1f - lift) * burst
        val broad = 1f + 2.5f * (1f - lift) * burst
        val glowShade = mix(0.7f, 1f, lift)
        val haze = smooth(1.6f, 2.1f, bt) * (1f - smooth(2.46f, 2.6f, bt))
        // The bundle of hairlines (the shader's): they start a fifth closer together and spread slowly.
        val spread = mix(0.8f, 1f, (bt / 2.35f).coerceIn(0f, 1f))
        val upperY = cy - LINES[0][0] * spread
        val lowerY = cy + LINES[5][0] * spread
        val ribbonK = floatArrayOf(morph, morph, morph * morph, morph * morph)
        val pos = Array(5) { FloatArray(w) }   // where each ribbon (Classic: each edge) crosses the column, 0..1 down the screen
        val shim = Array(4) { FloatArray(w) }  // its rim's brightness there, times its strength
        val sheetCol = Array(4) { FloatArray(w) } // the sheet below it, split as exp(r·k) per column...
        val metals = Array(LINES.size) { FloatArray(w) } // each hairline's brightness along it
        val psp = style >= 1
        val orig = style == 2
        val cls = style == 1
        for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val xx = u * aspect
            if (orig) {
                // Original: the shader's two soft layers.
                val k = 1f - s
                val t = time + race
                val q = ORIGINAL
                val e1 = q[0] + (1f + 3.4f * k) * (q[1] * sin(6.2832f * u / q[2] + q[3] * t + q[4]) + q[5] * sin(6.2832f * u / q[6] + q[7] * t + q[8]))
                val e2 = e1 + 0.045f + 0.025f * sin(6.2832f * u / 1.6f + 0.12f * t + 2.4f)
                pos[0][x] = mix(upperY, e1, morph)
                pos[1][x] = mix(lowerY, e2, morph)
                continue
            }
            if (cls) {
                // Waves Classic: the shader's rim() edges, swelling while unsettled. Even ones grow from the
                // upper line, odd ones (and the fifth) from the lower one.
                val k = 1f - s
                val t = time + race
                for (e in 0 until 5) {
                    val q = CLASSIC[e]
                    val r = q[0] + (1f + 3.4f * k) * (q[1] * sin(6.2832f * u / q[2] + q[3] * t + q[4]) + q[5] * sin(6.2832f * u / q[6] + q[7] * t + q[8]))
                    pos[e][x] = mix(if (e % 2 == 0 && e < 4) upperY else lowerY, r, morph)
                }
                continue
            }
            for (fi in 0 until 4) {
                val r = mix(if (fi % 2 == 0) upperY else lowerY, ribbon(xx, fi.toFloat(), s, time + race), morph)
                pos[fi][x] = r
                shim[fi][x] = (0.55f + 0.45f * sin(xx * 1.3f - time * 0.21f + fi * 1.9f)) * 0.35f * ribbonK[fi]
                sheetCol[fi][x] = exp(r * (9f - fi)) * 0.07f * ribbonK[fi]
            }
        }
        if (lineVis > 0f) for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val left = smooth(0.7f, 0.05f, u)
            for (i in LINES.indices) {
                val q = LINES[i]
                metals[i][x] = metal(u, bt, q[5], q[6], q[7]) * q[2] * (if (q[3] > 0f) left else 1f) * lineVis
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
        if (morph > 0f) for (fi in 0 until (if (cls) 5 else if (orig) 2 else 4)) for (x in 0 until w) top = minOf(top, pos[fi][x])
        if (lineVis > 0f || haze > 0f) top = minOf(top, upperY - 0.15f)
        val firstLit = ((top * hf) - REACH - 4f).toInt()
        val rimW = FloatArray(4) { 1f / (1.3f + it * 0.4f) }
        val ribbons = morph > 0f
        // The glow, exp(-|v - r|·h/18), split the same way for each side of the ribbon (in doubles: big exponents).
        val gk = hf / 18.0
        val glowBelowRow = DoubleArray(h) { y -> Math.exp(-((y + 0.5) / hf) * gk) }
        val glowAboveRow = DoubleArray(h) { y -> Math.exp(((y + 0.5) / hf) * gk) }
        val glowBelowCol = Array(4) { fi -> DoubleArray(w) { x -> 0.07 * ribbonK[fi] * Math.exp(pos[fi][x] * gk) } }
        val glowAboveCol = Array(4) { fi -> DoubleArray(w) { x -> 0.07 * ribbonK[fi] * Math.exp(-pos[fi][x] * gk) } }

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
                // The PSP's backdrop (the shader's pspBack()): its four measured colours blended.
                val sx = smooth(0.15f * v, 0.15f * v + 0.82f, u)
                fun row(o: Int, i: Int) = mix(c[o + i], c[o + 3 + i], sx)
                fun ch(i: Int) = if (v < 0.56f) mix(row(9, i), row(15, i), ((v - 0.03f) / 0.53f).coerceIn(0f, 1f))
                    else mix(row(15, i), row(21, i), (v - 0.56f) / 0.42f)
                r = ch(0); gr = ch(1); bl = ch(2)
                out[0] = r; out[1] = gr; out[2] = bl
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

        /** Waves Classic: how much white the edges lay over (x, v), 0..0.85 (the shader's classicEdge()). */
        val core = maxOf(1.3f / hf, 0.0015f)
        fun bandAlpha(x: Int, v: Float): Float {
            val u = (x + 0.5f) / w
            var a = 0f
            for (e in 0 until 5) {
                val d = v - pos[e][x]
                val ad = abs(d)
                // Crisp on one side, glowing off on the other: below for the upper line's waves (0, 2),
                // above for the lower one's.
                val s = if (e % 2 == 0 && e < 4) d else -d
                var t = 0f
                if (ad < core * 12f) t += fexp(ad / core) * 0.3f * (0.8f + 0.2f * u)
                t += if (s >= 0f) fexp(minOf(s / (0.016f * (if (e < 3) broad else 1f)), 24f)) * 0.4f + fexp(minOf(s / 0.09f, 24f)) * 0.04f
                else if (-s < core * 12f) fexp(-s / core) * 0.4f else 0f
                a += t * CLASSIC[e][9]
            }
            return (a * swing * morph).coerceIn(0f, 0.85f)
        }

        /** Original: how much white its two layers lay over (x, v) (the shader's originalLayer()). */
        fun layerAlpha(x: Int, v: Float): Float {
            fun layer(d: Float) = smooth(-0.004f, 0.004f, d) * (0.19f + 0.32f * (d / 0.35f).coerceIn(0f, 1f))
            return minOf((1f - (1f - layer(v - pos[0][x])) * (1f - layer(v - pos[1][x]))) * morph * swing, 0.85f)
        }

        fun whiteAt(x: Int, v: Float) = if (orig) layerAlpha(x, v) else bandAlpha(x, v)

        /** Original: the light its two sheets add at (x, v) (the shader's sheet and rim), into [out]. */
        fun sheets(x: Int, v: Float, out: FloatArray): Boolean {
            val a1 = smooth(-0.003f, 0.003f, v - pos[0][x])
            val a2 = smooth(-0.003f, 0.003f, v - pos[1][x])
            if (a1 + a2 < 0.001f) return false
            val rim = (1f - ((v - pos[1][x]) / 0.0556f).coerceIn(0f, 1f)) * a2
            val k = morph * minOf(swing, 1.6f)
            for (i in 0 until 3) out[i] = ((c[45 + i] - 128f / 255f) * 0.5f * (a1 + a2) + (c[48 + i] - 128f / 255f) * rim) * k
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
                        fun ch(c: Int) = (c + (full - c) * a + dz).toInt().coerceIn(0, 255)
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
        // While dim, the waves shine out of the backdrop in a pale tint of the colour (the shader's white).
        val wR = mix(th[0] * 0.45f + 0.55f, 1f, lift) * glowShade
        val wG = mix(th[1] * 0.45f + 0.55f, 1f, lift) * glowShade
        val wB = mix(th[2] * 0.45f + 0.55f, 1f, lift) * glowShade
        IntStream.range(0, h).parallel().forEach { y ->
            val v = (y + 0.5f) / hf
            val row = y * w
            val lit = y >= firstLit
            val dkRow = rise * 0.34f * Math.pow(smooth(0.5f, 1f, v).toDouble(), 2.25).toFloat()
            val hz = if (haze > 0f) exp(-abs(v - cy) / 0.035f) * 0.3f * haze else 0f
            val sh = shadeAt(v)
            val br = burstAt(v)
            val o = FloatArray(3)
            for (x in 0 until w) {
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
                if (br > 0f) {
                    // After it: the dimmed backdrop with the waves.
                    backdrop(y, x, v, 0f, o)
                    var sr = o[0] * sh; var sg = o[1] * sh; var sb = o[2] * sh
                    if (lit && ribbons && orig) {
                        val so = FloatArray(3)
                        if (sheets(x, v, so)) {
                            sr = (sr + so[0] * glowShade).coerceIn(0f, 1f); sg = (sg + so[1] * glowShade).coerceIn(0f, 1f); sb = (sb + so[2] * glowShade).coerceIn(0f, 1f)
                        }
                    } else if (lit && ribbons && psp) {
                        val a = whiteAt(x, v)
                        sr = mix(sr, wR, a); sg = mix(sg, wG, a); sb = mix(sb, wB, a)
                    } else if (lit && ribbons) {
                        val add = ribbonLight(x, y, v) * swing * glowShade
                        sr += add; sg += add; sb += add
                    }
                    r = mix(pr, sr, br); gr = mix(pg, sg, br); bl = mix(pb, sb, br)
                }
                px[row + x] = pack((r + or) * outScale, (gr + og) * outScale, (bl + ob) * outScale, BAYER[(y and 3) * 4 + (x and 3)])
            }
        }
    }

    private fun pack(r: Float, g: Float, b: Float, dz: Float): Int {
        val ri = (minOf(r, 1f) * 255f + dz).toInt().coerceIn(0, 255)
        val gi = (minOf(g, 1f) * 255f + dz).toInt().coerceIn(0, 255)
        val bi = (minOf(b, 1f) * 255f + dz).toInt().coerceIn(0, 255)
        return (ri shl 16) or (gi shl 8) or bi
    }

    private fun settle(bt: Float): Float {
        val x = ((bt - 2.45f) / 1.0f).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x)
    }

    /** s = 0: the big, fast swell the lines bend into; s = 1: the resting waves. */
    private fun ribbon(x: Float, fi: Float, s: Float, time: Float): Float {
        val u = 1f - s
        val amp = (0.035f + fi * 0.008f) * (1f + 2.4f * u)
        val t = time + fi * 7f
        val phase = fi * 2.1f + 1.8f * u
        val freq = 1.05f + fi * 0.21f
        val base = mix(0.445f, 0.60f, s) + fi * 0.035f // out of the boot lines, sinking to rest (the shader's)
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
        private const val BOOT_SECONDS = 4f
        /** Colours: the modern gradient's three, then the six the PSP backdrop is made from. */
        private const val N = 54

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

        /** Original's upper edge, as in the shader: height, swell, width, speed, phase; ripple, width, speed, phase. */
        private val ORIGINAL = floatArrayOf(0.600f, 0.130f, 2.4f, 0.16f, 0.6f, 0.050f, 1.1f, -0.23f, 1.9f)
        private const val DONE = 1000f
        /** How far (in pixels) a ribbon's rim and glow reach before they are too faint to see. */
        private const val REACH = 140f

        /**
         * Waves Classic's five edges, as in the shader (WaveShader.kt): height, swell, its width, speed and
         * phase, ripple, its width, speed and phase, then the edge's strength and how far its sheet hangs.
         */
        private val CLASSIC = arrayOf(
            floatArrayOf(0.260f, 0.085f, 2.2f, 0.10f, -1.20f, 0.015f, 0.8f, -0.17f, 0.5f, 0.9f, 0.12f),
            floatArrayOf(0.790f, 0.080f, 3.0f, 0.07f, -1.20f, 0.012f, 0.9f, -0.15f, 1.0f, 1.0f, 0.10f),
            floatArrayOf(0.300f, 0.075f, 1.5f, -0.09f, -3.88f, 0.012f, 0.7f, 0.21f, 2.0f, 0.8f, 0.12f),
            floatArrayOf(0.885f, 0.018f, 1.2f, -0.12f, 0.40f, 0.006f, 0.5f, 0.20f, 0.0f, 0.4f, 0.05f),
            floatArrayOf(0.905f, 0.020f, 1.6f, 0.10f, 2.50f, 0.006f, 0.6f, -0.22f, 1.3f, 0.4f, 0.05f),
        )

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
