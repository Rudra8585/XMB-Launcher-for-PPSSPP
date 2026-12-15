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
    @Volatile private var target = FloatArray(9) { 0.5f }
    private val colors = FloatArray(9) { -1f }
    @Volatile var animated = true
    /** Theme Settings › Wave Style: Classic (the PSP's two bands, as PPSSPP draws them) or Modern. */
    @Volatile var classic = false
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
    private val bgColors = FloatArray(9)
    private var bgBright = -1f

    private val thread = Thread({ loop() }, "waves").apply { isDaemon = true; priority = Thread.NORM_PRIORITY - 1; start() }

    fun setPalette(p: Themes.Palette) { target = floatArrayOf(*rgb(p.c0), *rgb(p.c1), *rgb(p.c2)); wake() }

    /** Starts the power-on scene [holdSeconds] from now; until then the screen is held black. */
    fun startBoot(holdSeconds: Float = 0f) { bootStart = System.nanoTime() + (holdSeconds * 1e9f).toLong(); wake() }

    fun finishBoot() { bootStart = 0L; wake() }

    val booting get() = bootStart != 0L

    /** How many frames have been finished: a new one means the screen should be redrawn. */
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
                val easing = !colorsSettled()
                // As on the phone: the power-on scene at full rate, the resting waves 30 times a second.
                val interval = when {
                    bt < DONE -> 16_000_000L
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
        for (i in 0 until 9) if (abs(colors[i] - t[i]) > 0.002f) return false
        return true
    }

    private fun bootTime(): Float {
        val s = bootStart
        if (s == 0L) return DONE
        val t = (System.nanoTime() - s) / 1e9f
        if (t > BOOT_SECONDS) bootStart = 0L
        return t
    }

    private fun render(im: BufferedImage, w: Int, h: Int, bt: Float) {
        val tc = target
        for (i in 0 until 9) colors[i] = if (colors[i] < 0f) tc[i] else colors[i] + (tc[i] - colors[i]) * 0.05f
        if (colorsSettled()) for (i in 0 until 9) colors[i] = tc[i]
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
                g.render(w, h, time, colors, bright, bt, px, classic)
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
        val morph = smooth(2.45f, 3.35f, bt)
        val split = smooth(0.23f, 0.42f, bt)
        val appear = smooth(0.18f, 0.6f, bt)
        val lineVis = appear * (1f - morph)
        val veil = 1f - smooth(2.75f, 3.35f, bt)
        val upperY = 0.4915f - 0.0155f * split
        val lowerY = 0.4915f + 0.0155f * split
        val ribbonK = floatArrayOf(morph, morph, morph * morph, morph * morph)
        val pos = Array(5) { FloatArray(w) }   // where each ribbon (Classic: each edge) crosses the column, 0..1 down the screen
        val shim = Array(4) { FloatArray(w) }  // its rim's brightness there, times its strength
        val sheetCol = Array(4) { FloatArray(w) } // the sheet below it, split as exp(r·k) per column...
        val metalA = FloatArray(w)
        val metalB = FloatArray(w)
        val cls = classic
        for (x in 0 until w) {
            val u = (x + 0.5f) / w
            val xx = u * aspect
            if (cls) {
                // Waves Classic: the shader's rim() edges, swelling while unsettled. Even ones grow from the
                // upper line, odd ones (and the fifth) from the lower one.
                val k = 1f - s
                val t = time - 7f * k * k
                for (e in 0 until 5) {
                    val q = CLASSIC[e]
                    val r = q[0] + (1f + 2.4f * k) * (q[1] * sin(6.2832f * u / q[2] + q[3] * t + q[4]) + q[5] * sin(6.2832f * u / q[6] + q[7] * t + q[8]))
                    pos[e][x] = mix(if (e % 2 == 0 && e < 4) upperY else lowerY, r, morph)
                }
                if (lineVis > 0f) {
                    metalA[x] = metal(u, bt, 1f, 0.38f, 0.05f, 0f) * 0.75f * lineVis
                    metalB[x] = metal(u, bt, 1f, 0.29f, 0.62f, 1f) * 1.0f * lineVis
                }
                continue
            }
            for (fi in 0 until 4) {
                val r = mix(if (fi % 2 == 0) upperY else lowerY, ribbon(xx, fi.toFloat(), s, time), morph)
                pos[fi][x] = r
                shim[fi][x] = (0.55f + 0.45f * sin(xx * 1.3f - time * 0.21f + fi * 1.9f)) * 0.35f * ribbonK[fi]
                sheetCol[fi][x] = exp(r * (9f - fi)) * 0.07f * (1f - veil) * ribbonK[fi]
            }
            if (lineVis > 0f) {
                metalA[x] = metal(u, bt, 1f, 0.38f, 0.05f, 0f) * 0.75f * lineVis
                metalB[x] = metal(u, bt, 1f, 0.29f, 0.62f, 1f) * 1.0f * lineVis
            }
        }
        val hf = h.toFloat()
        val sheetRow = Array(4) { fi -> FloatArray(h) { y -> exp(-((y + 0.5f) / hf) * (9f - fi)) } } // ...and exp(-v·k) per row
        val c = colors.copyOf()
        val glowR = (c[0] + c[3]) * 0.5f; val glowG = (c[1] + c[4]) * 0.5f; val glowB = (c[2] + c[5]) * 0.5f
        val rise = smooth(1.9f, 2.8f, bt)
        val lc = smooth(2.0f, 2.6f, bt)
        val lineR = mix(0.91f, minOf((c[3] + c[6]) * 0.5f * 1.25f, 1f), lc)
        val lineG = mix(0.93f, minOf((c[4] + c[7]) * 0.5f * 1.25f, 1f), lc)
        val lineB = mix(0.96f, minOf((c[5] + c[8]) * 0.5f * 1.25f, 1f), lc)
        val outScale = mix(bright, 1f, veil)
        // Rows far above every ribbon and line get no light from them (their glow is gone by then).
        var top = Float.MAX_VALUE
        if (morph > 0f) for (fi in 0 until (if (cls) 5 else 4)) for (x in 0 until w) top = minOf(top, pos[fi][x])
        if (lineVis > 0f) top = minOf(top, upperY)
        val firstLit = ((top * hf) - REACH - 4f).toInt()
        val rimW = FloatArray(4) { 1f / (1.3f + it * 0.4f) }
        val ribbons = morph > 0f
        // The glow, exp(-|v - r|·h/18), split the same way for each side of the ribbon (in doubles: big exponents).
        val gk = hf / 18.0
        val glowBelowRow = DoubleArray(h) { y -> Math.exp(-((y + 0.5) / hf) * gk) }
        val glowAboveRow = DoubleArray(h) { y -> Math.exp(((y + 0.5) / hf) * gk) }
        val glowBelowCol = Array(4) { fi -> DoubleArray(w) { x -> 0.07 * ribbonK[fi] * Math.exp(pos[fi][x] * gk) } }
        val glowAboveCol = Array(4) { fi -> DoubleArray(w) { x -> 0.07 * ribbonK[fi] * Math.exp(-pos[fi][x] * gk) } }

        // Waves Classic's backdrop colours (the shader's classicBack()): top left, middle, bottom right.
        val cb = FloatArray(9)
        if (cls) {
            val bs = floatArrayOf(c[3] / 0.85f, c[4] / 0.85f, c[5] / 0.85f)
            val mx = maxOf(bs[0], bs[1], bs[2], 0.001f)
            for (i in 0 until 3) bs[i] *= minOf(1.12f, 0.985f / mx)
            val grey = (bs[0] + bs[1] + bs[2]) / 3f
            for (i in 0 until 3) {
                val tl = (grey + (bs[i] - grey) * 1.3f).coerceIn(0f, 1f)
                cb[i] = tl; cb[3 + i] = mix(tl, 1f, 0.16f); cb[6 + i] = mix(tl, 1f, 0.32f)
            }
        }

        fun backdrop(y: Int, x: Int, v: Float, dkRow: Float, out: FloatArray) {
            val u = (x + 0.5f) / w
            var r: Float; var gr: Float; var bl: Float
            if (cls) {
                val gg = (u * 0.72f + v * 0.26f).coerceIn(0f, 1f)
                val o = if (gg < 0.5f) 0 else 3
                val k = if (gg < 0.5f) gg * 2f else (gg - 0.5f) * 2f
                r = mix(cb[o], cb[o + 3], k); gr = mix(cb[o + 1], cb[o + 4], k); bl = mix(cb[o + 2], cb[o + 5], k)
                if (veil > 0f) { r = mix(r, glowR * dkRow, veil); gr = mix(gr, glowG * dkRow, veil); bl = mix(bl, glowB * dkRow, veil) }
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
            if (veil > 0f) { r = mix(r, glowR * dkRow, veil); gr = mix(gr, glowG * dkRow, veil); bl = mix(bl, glowB * dkRow, veil) }
            out[0] = r; out[1] = gr; out[2] = bl
        }

        /** Waves Classic: how much white the edges lay over (x, v), 0..0.85 (the shader's classicEdge()). */
        val core = maxOf(1.6f / hf, 0.003f)
        fun bandAlpha(x: Int, v: Float): Float {
            val u = (x + 0.5f) / w
            var a = 0f
            for (e in 0 until 5) {
                val d = v - pos[e][x]
                val ad = abs(d)
                var t = 0f
                if (ad < core * 12f) t += fexp(ad / core) * 0.5f * (0.6f + 0.4f * u)
                if (ad < 0.3f) t += fexp(ad / 0.018f) * 0.14f
                if (d > 0f) t += fexp(minOf(d / CLASSIC[e][10], 24f)) * 0.16f
                a += t * CLASSIC[e][9]
            }
            return (a * morph).coerceIn(0f, 0.85f)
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
                if (cls) {
                    val full = outScale * 255f
                    for (x in 0 until w) {
                        val a = bandAlpha(x, v)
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
        IntStream.range(0, h).parallel().forEach { y ->
            val v = (y + 0.5f) / hf
            val row = y * w
            val lit = y >= firstLit
            val dkRow = rise * 0.85f * smooth(0.35f, 1f, v)
            val o = FloatArray(3)
            for (x in 0 until w) {
                backdrop(y, x, v, dkRow, o)
                var r = o[0]; var gr = o[1]; var bl = o[2]
                if (lit) {
                    if (lineVis > 0f) {
                        // The two hairlines: a finer upper one, a heavier lower one.
                        val d0 = abs(v - pos[0][x]) * hf
                        val d1 = abs(v - pos[1][x]) * hf
                        var a = 0f
                        if (d0 < 60f) a += (fexp(d0 / 0.9f) + fexp(d0 / 7f) * 0.25f) * metalA[x]
                        if (d1 < 60f) a += (fexp(d1 / 1.5f) + fexp(d1 / 7f) * 0.25f) * metalB[x]
                        r += lineR * a; gr += lineG * a; bl += lineB * a
                    }
                    if (ribbons && cls) {
                        val a = bandAlpha(x, v)
                        r = mix(r, 1f, a); gr = mix(gr, 1f, a); bl = mix(bl, 1f, a)
                    } else if (ribbons) {
                        val add = ribbonLight(x, y, v)
                        r += add; gr += add; bl += add
                    }
                }
                px[row + x] = pack(r * outScale, gr * outScale, bl * outScale, BAYER[(y and 3) * 4 + (x and 3)])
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
        val x = ((bt - 2.6f) / 3.0f).coerceIn(0f, 1f)
        return 1f - (1f - x) * (1f - x)
    }

    /** s = 0: the big, fast swell the lines bend into; s = 1: the resting waves. */
    private fun ribbon(x: Float, fi: Float, s: Float, time: Float): Float {
        val u = 1f - s
        val amp = (0.035f + fi * 0.008f) * (1f + 2.4f * u)
        val t = time + fi * 7f - 7f * u * u
        val phase = fi * 2.1f + 1.8f * u
        val freq = 1.05f + fi * 0.21f
        val base = 0.60f + fi * 0.035f
        return base + amp * sin(x * freq + t * 0.28f + phase) +
            amp * 0.55f * sin(x * freq * 1.9f - t * 0.19f + phase * 1.7f) +
            amp * 0.35f * sin(x * freq * 0.5f + t * 0.11f + phase * 0.3f)
    }

    /** Brightness along a metal hairline: dim at the screen edges, with a light gliding along it. */
    private fun metal(u: Float, t: Float, dir: Float, speed: Float, offset: Float, grain: Float): Float {
        val edges = smooth(0f, 0.14f, u) * smooth(1f, 0.86f, u)
        val p = offset + dir * t * speed
        val pos = p - kotlin.math.floor(p)
        val a = (u - pos) / (0.06f + 0.02f * grain)
        val b = (u - pos + dir) / (0.06f + 0.02f * grain)
        val spot = exp(-a * a) + exp(-b * b)
        val sheen = 0.5f + 0.18f * sin(u * (7f + 4f * grain) + dir * t * (1.7f + 1.3f * grain) + grain * 2f)
        return edges * (sheen + 1.25f * spot)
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
        private const val BOOT_SECONDS = 6f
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
            floatArrayOf(0.885f, 0.018f, 1.2f, -0.12f, 0.40f, 0.006f, 0.5f, 0.20f, 0.0f, 0.6f, 0.05f),
            floatArrayOf(0.905f, 0.020f, 1.6f, 0.10f, 2.50f, 0.006f, 0.6f, -0.22f, 1.3f, 0.6f, 0.05f),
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
