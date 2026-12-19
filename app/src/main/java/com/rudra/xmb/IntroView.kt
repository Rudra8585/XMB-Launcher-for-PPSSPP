package com.rudra.xmb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.max

/**
 * Full-screen sequences drawn on top of the XMB, timed against recordings of a real PSP:
 * [Mode.BOOT] is the power-on sequence, [Mode.GAME] is the game boot shown when a game starts.
 * Positions are fractions of the screen so they hold on any 16:9-ish display.
 */
@SuppressLint("ViewConstructor")
class IntroView(
    context: Context,
    private val mode: Mode,
    /** Shown between the lines at power-on; from the asset pack's boot.txt, none without it. */
    private val bootText: String?,
    /** Under the game boot logo; from the asset pack's gameboot.txt, only with a [gameWord]. */
    private val gameText: String?,
    /** Up to three letters drawn in the game boot's thin-bar lettering, e.g. "PSP"; none when empty. */
    private val gameWord: String?,
    private val onCue: () -> Unit, // play the sound at the right moment
    private val onDone: () -> Unit,
) : View(context) {
    enum class Mode { BOOT, GAME }

    private val start = System.nanoTime()

    /** Debug builds can pin the animation to one moment for inspection; < 0 means play normally. */
    var frozenAt = -1f
    private var cued = false
    private var done = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    // Its own paint: a translucent colour left on [paint] would also fade the white wash under it.
    private val veil = Paint()
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val sceFont = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    /** The font chosen in Theme Settings › Font, for the boot message; the medium sans when unset. */
    var font: Typeface? = null
    /** Seconds into the power-on scene by the waves' clock, if set (see Waves.bootSeconds). */
    var clock: (() -> Float)? = null
    private val logoFont = Typeface.create("arial", Typeface.NORMAL) // the phone's plain sans, Arial on the PC

    private val duration = if (mode == Mode.BOOT) BOOT_END else GAME_END

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = true // both sequences always play out

    val isBoot get() = mode == Mode.BOOT

    private fun finish() {
        if (done) return
        done = true
        onDone()
    }

    override fun onDraw(canvas: Canvas) {
        // The boot plays a little slower than the PSP's (WaveShader.BOOT_PACE), in step with the waves.
        val pace = if (mode == Mode.BOOT) WaveShader.BOOT_PACE else 1f
        // The power-on scene follows the waves' own clock when it has one, so the message and the lines
        // stay together even when the first frames are slow to come.
        val shared = if (mode == Mode.BOOT) clock?.invoke() else null
        val t = if (frozenAt >= 0f) frozenAt else shared ?: ((System.nanoTime() - start) / 1e9f / pace)
        if (!cued && t >= (if (mode == Mode.BOOT) BOOT_CUE else GAME_CUE)) { cued = true; onCue() }
        if (mode == Mode.BOOT) drawBoot(canvas, t) else drawGame(canvas, t)
        if (frozenAt >= 0f) return
        if (t >= duration) finish() else postInvalidateOnAnimation()
    }

    private fun ease(x: Float) = x.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

    /** 0 before [a], 1 after [b], smooth in between. */
    private fun phase(t: Float, a: Float, b: Float) = ease((t - a) / (b - a))

    private fun argb(a: Float, rgb: Int) = ((a.coerceIn(0f, 1f) * 255).toInt() shl 24) or (rgb and 0xFFFFFF)

    // -------------------------------------------------------------- power on

    /**
     * Only the "Sony Computer Entertainment" lettering. The black, the metal hairlines it sits between,
     * the theme-coloured glow and the lines turning into waves are all rendered by [WaveView], so the
     * lines can become the waves without a hand-over.
     */
    private fun drawBoot(c: Canvas, t: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        val label = bootText ?: return
        val words = phase(t, 0.25f, 1.1f) * (1f - phase(t, 1.45f, 1.7f)) // fades in slowly, after the lines
        if (words > 0f) {
            // About the PSP's size, a little smaller: capitals a thirty-fifth of the screen's height tall,
            // the line spanning 38% of a 16:9 screen's width, letters set close and drawn wide.
            text.typeface = font ?: sceFont
            text.textSize = h * 0.043f
            text.letterSpacing = 0f
            fitWidth(label, minOf(h * 0.67f, w * 0.9f))
            text.color = argb(words, 0xFFFFFF)
            c.drawText(label, w / 2, h * 0.4945f + text.textSize * 0.36f, text)
            text.textScaleX = 1f
        }
    }

    /** Stretches [text] horizontally so [s] spans [target] pixels, matching the PSP's wide lettering. */
    private fun fitWidth(s: String, target: Float) {
        text.textScaleX = 1f
        // A short message of your own isn't stretched into giant letters; a long one is narrowed to fit.
        text.textScaleX = (target / text.measureText(s)).coerceAtMost(1.3f)
    }

    private fun blend(a: Int, b: Int, f: Float): Int {
        fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * f).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    // -------------------------------------------------------------- game boot

    /**
     * The PSP's game boot, as it plays in its XMB (timed frame by frame in PPSSPP; drawn here from
     * measurements). Over the menu-less waves another scene fades in: a blue one whose bright line rises
     * away as it washes to pale cyan, then a lime orb with yellow in it and white lights at its upper right
     * swells until it fills the screen, and all of it dissolves into white. The logo comes in as that
     * starts and stays, and at [GAME_CUT] the screen simply goes black.
     */
    private fun drawGame(c: Canvas, t: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (t >= GAME_CUT) {
            veil.color = Color.BLACK
            c.drawRect(0f, 0f, w, h, veil)
            return
        }
        val seen = (t / 0.467f).coerceIn(0f, 1f)
        if (seen > 0f) {
            val layer = if (seen < 1f) c.saveLayerAlpha(0f, 0f, w, h, (seen * 255).toInt()) else -1
            drawBurst(c, w, h, (t - 0.083f) * 30f)
            if (layer >= 0) c.restoreToCount(layer)
        }
        val logo = ((t - 0.267f) / 0.2f).coerceIn(0f, 1f)
        if (logo > 0f && !gameWord.isNullOrEmpty()) drawWord(c, w, h, logo, gameWord, gameText)
    }

    /** [f] read off a table of (moment, value) pairs, straight between them. */
    private fun at(f: Float, vararg p: Float): Float {
        if (f <= p[0]) return p[1]
        var i = 2
        while (i < p.size) {
            if (f < p[i]) return p[i - 1] + (p[i + 1] - p[i - 1]) * (f - p[i - 2]) / (p[i] - p[i - 2])
            i += 2
        }
        return p[p.size - 1]
    }

    /** The scene behind the logo, [f] of its pictures in (30 a second). */
    private fun drawBurst(c: Canvas, w: Float, h: Float, f: Float) {
        // The blue scene, washing out to the palest cyan by 8 and to white by 28.
        val k1 = (f / 4f).coerceIn(0f, 1f); val k2 = ((f - 4f) / 4f).coerceIn(0f, 1f); val k3 = ((f - 22f) / 6f).coerceIn(0f, 1f)
        val across = IntArray(BLUE.size) { argb(1f, blend(blend(blend(BLUE[it], PALE[it], k1), 0xEFFFFF, k2), 0xFFFFFF, k3)) }
        paint.shader = LinearGradient(0f, 0f, w, 0f, across, null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, paint)
        // Its sky: darker at first, pale cyan afterwards.
        val sky = at(f, 0f, 0.35f, 5f, 0.6f, 8f, 1f, 23f, 1f, 28f, 0f)
        if (sky > 0f) {
            val rgb = blend(0x4A5C92, 0xC6F6FF, (f / 6f).coerceIn(0f, 1f))
            paint.shader = LinearGradient(0f, 0f, 0f, h * 0.5f, argb(sky, rgb), argb(0f, rgb), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h * 0.5f, paint)
        }
        // The bright line, rising off the top: crisp above, glowing below.
        val line = at(f, 5f, 1f, 8f, 0f)
        if (line > 0f) {
            val y = h * at(f, 0f, 0.35f, 2f, 0.25f, 4f, 0.14f, 6f, 0.035f, 8f, -0.08f)
            paint.shader = LinearGradient(0f, y, 0f, y + h * 0.09f, argb(0.75f * line, 0xE8FFFF), argb(0f, 0xE8FFFF), Shader.TileMode.CLAMP)
            c.drawRect(0f, y, w, y + h * 0.09f, paint)
        }
        // A blue light at the left, seen between the white and the orb, and through the orb as a darker green.
        val blue = at(f, 13.5f, 0f, 15f, 0.2f, 17f, 0.9f, 18.5f, 1f, 20.5f, 1f, 22.4f, 0.2f, 24f, 0f)
        val bx = -0.11f * w; val by = 0.3f * h; val br = 0.64f * h
        if (blue > 0f) {
            paint.shader = LinearGradient(0f, 0f, w * 0.28f, 0f, argb(blue, 0x2CA0FF), argb(blue, 0x50FFFF), Shader.TileMode.CLAMP)
            c.drawCircle(bx, by, br, paint)
        }
        // The orb.
        val orb = at(f, 9f, 0f, 10f, 0.3f, 12f, 0.6f, 14f, 0.95f, 16f, 1f, 20f, 1f, 21f, 0.85f, 22.4f, 0f)
        if (orb > 0f) {
            val x = w * at(f, 9f, 0.585f, 12f, 0.613f, 14f, 0.625f, 16f, 0.66f, 18f, 0.75f, 20f, 0.85f)
            val y = h * at(f, 9f, 0.68f, 12f, 0.75f, 14f, 0.82f, 16f, 0.90f, 18f, 0.95f, 20f, 1f)
            val r = w * at(f, 9f, 0.22f, 10f, 0.245f, 12f, 0.297f, 14f, 0.355f, 16f, 0.46f, 18f, 0.66f, 20f, 1.15f)
            paint.shader = LinearGradient(0f, 0f, w, 0f, IntArray(LIME.size) { argb(orb * 0.5f, LIME[it]) }, LIME_STOPS, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r + w * 0.005f, paint) // a soft edge
            paint.shader = LinearGradient(0f, 0f, w, 0f, IntArray(LIME.size) { argb(orb, LIME[it]) }, LIME_STOPS, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, r, paint)
            val deep = at(f, 16f, 0f, 18.5f, 0.42f, 21f, 0.3f, 22.4f, 0f)
            if (deep > 0f) {
                paint.shader = LinearGradient(0f, h * 0.2f, 0f, h, argb(deep, 0x46B800), argb(deep, 0x10B068), Shader.TileMode.CLAMP)
                c.drawCircle(bx, by, br, paint)
            }
            // The yellow at its lower right.
            glow(c, w * 0.85f, h * 0.95f, h * 0.6f, 0xFFFF10, orb * 0.75f)
        }
        // Lights out of focus at the upper right.
        val lights = at(f, 8f, 0f, 11f, 1f, 20.5f, 1f, 22.5f, 0.25f, 26f, 0f)
        if (lights > 0f) {
            disc(c, w * at(f, 9f, 0.60f, 20f, 0.585f), h * 0.29f, h * 0.075f, 0xFFF27A, lights * 0.45f)
            disc(c, w * 0.645f, h * 0.22f, h * 0.085f, 0xF4FFC8, lights * 0.35f)
            disc(c, w * 0.715f, h * 0.14f, h * 0.105f, 0xF0FFF0, lights * 0.6f)
            disc(c, w * 0.925f, h * 0.35f, h * 0.085f, 0xFFFFF0, lights * 0.6f)
            disc(c, w * at(f, 9f, 0.76f, 14f, 0.85f, 18f, 0.872f, 24f, 0.885f), h * 0.24f, h * 0.125f, 0xFFFFFF, lights)
        }
        paint.shader = null
    }

    /** A round light with a soft rim. */
    private fun disc(c: Canvas, x: Float, y: Float, r: Float, rgb: Int, a: Float) {
        paint.shader = RadialGradient(x, y, r, intArrayOf(argb(a, rgb), argb(a, rgb), argb(0f, rgb)), floatArrayOf(0f, 0.86f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint)
    }

    /** A light with no edge at all. */
    private fun glow(c: Canvas, x: Float, y: Float, r: Float, rgb: Int, a: Float) {
        paint.shader = RadialGradient(x, y, r, intArrayOf(argb(a, rgb), argb(a * 0.55f, rgb), argb(0f, rgb)), floatArrayOf(0f, 0.4f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(x, y, r, paint)
    }

    /**
     * [word] in the game boot's lettering, up to three letters in thick grey bars, with [caption] below.
     * Everything is placed as on the PSP's screen, measured in its pixels doubled (960 x 544); wider screens keep it
     * in the middle at the same size.
     */
    private fun drawWord(c: Canvas, w: Float, h: Float, a: Float, word: String, caption: String?) {
        val s = minOf(w / 960f, h / 544f)
        fun px(x: Float) = w / 2 + (x - 480f) * s
        fun py(y: Float) = h / 2 + (y - 272f) * s
        val letters = word.take(3)
        val th = max(1f, 3f * s) // half a bar
        bar.color = argb(a, 0xADACAB)
        bar.strokeWidth = th * 2
        bar.strokeCap = Paint.Cap.SQUARE
        val top = 219f
        val bottom = 291f
        // Overlapping bars of a see-through colour would show at the corners, so the letters fade as one.
        val layer = if (a < 1f) c.saveLayerAlpha(0f, 0f, w, h, (a * 255).toInt()) else -1
        bar.color = argb(1f, 0xADACAB)
        var x = 492f - (letters.length * GLYPH_W + (letters.length - 1) * GLYPH_GAP) / 2
        if (word == "PSP") x = 267f
        for ((n, ch) in letters.withIndex()) {
            val segs = GLYPHS[ch] ?: continue
            // The PSP's own S sits against the first P's bars (its gaps aren't even).
            val gx = if (word == "PSP" && n == 1) 409f else if (word == "PSP" && n == 2) 581f else x
            val gw = if (word == "PSP" && n == 1) 144f else GLYPH_W
            var i = 0
            while (i < segs.size) {
                c.drawLine(px(gx + segs[i] * gw), py(top + segs[i + 1] * (bottom - top)),
                    px(gx + segs[i + 2] * gw), py(top + segs[i + 3] * (bottom - top)), bar)
                i += 4
            }
            x += GLYPH_W + GLYPH_GAP
        }
        if (layer >= 0) c.restoreToCount(layer)
        if (caption == null || word != "PSP") return

        // The caption in light lettering: its two words close together with a small, low ® between them.
        text.typeface = logoFont
        text.letterSpacing = 0f
        text.color = argb(a, 0xB9B8B7)
        text.textAlign = Paint.Align.LEFT
        val first = caption.substringBefore(' ')
        val second = caption.substringAfter(' ', "")
        text.textSize = 33.3f * s
        fun put(word: String, from: Float, to: Float, y: Float = 357.7f) {
            text.textScaleX = 1f
            text.textScaleX = (to - from) * s / text.measureText(word)
            c.drawText(word, px(from), py(y), text)
            text.textScaleX = 1f
        }
        if (second.isEmpty()) put(first, 337f, 638f) else {
            put(first, 335f, 499f)
            put(second, 516f, 640f)
            text.textSize = 18f * s
            text.textAlign = Paint.Align.CENTER
            c.drawText("®", px(506.7f), py(357.7f), text)
        }
        text.textSize = 12.5f * s
        text.textAlign = Paint.Align.LEFT
        put("TM", 730.5f, 748.5f, 294.5f)
        text.textAlign = Paint.Align.CENTER
    }

    companion object {
        private const val M = 0.5f // the middle bar's height in a letter, as in the PSP's P
        private const val GLYPH_W = 136f
        private const val GLYPH_GAP = 21f

        // The game boot's colours across the screen: its blue scene at first and as it pales, and the orb.
        private val BLUE = intArrayOf(0x3064A9, 0x3687C0, 0x46AEDB, 0x31D2F2, 0x13E7FD)
        private val PALE = intArrayOf(0x8EC1E0, 0x8FCCEA, 0x97DDF8, 0x98FBFF, 0x7EFFFF)
        private val LIME = intArrayOf(0x84F014, 0x8FFF1B, 0xBEFF3C, 0xF0FF6E, 0xFFFFD2)
        private val LIME_STOPS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)

        /** Lines (x0, y0, x1, y1) in a letter's box, 0..1 across and down, in the PSP logo's style. */
        private fun g(vararg v: Float) = v
        private val TOP = g(0f, 0f, 1f, 0f)
        private val BOT = g(0f, 1f, 1f, 1f)
        private val MID = g(0f, M, 1f, M)
        private val LEFT = g(0f, 0f, 0f, 1f)
        private val RIGHT = g(1f, 0f, 1f, 1f)
        private fun of(vararg parts: FloatArray) = parts.fold(FloatArray(0)) { a, b -> a + b }

        val GLYPHS: Map<Char, FloatArray> = mapOf(
            'A' to of(TOP, LEFT, RIGHT, MID),
            'B' to of(g(0f, 0f, 0.82f, 0f), g(0.82f, 0f, 0.82f, M), MID, g(1f, M, 1f, 1f), BOT, LEFT),
            'C' to of(TOP, LEFT, BOT),
            'D' to of(g(0f, 0f, 0.72f, 0f), g(0.72f, 0f, 1f, 0.28f), g(1f, 0.28f, 1f, 0.72f), g(1f, 0.72f, 0.72f, 1f), g(0.72f, 1f, 0f, 1f), LEFT),
            'E' to of(TOP, LEFT, g(0f, M, 0.8f, M), BOT),
            'F' to of(TOP, LEFT, g(0f, M, 0.8f, M)),
            'G' to of(TOP, LEFT, BOT, g(1f, M, 1f, 1f), g(0.5f, M, 1f, M)),
            'H' to of(LEFT, RIGHT, MID),
            'I' to of(g(0.5f, 0f, 0.5f, 1f), g(0.2f, 0f, 0.8f, 0f), g(0.2f, 1f, 0.8f, 1f)),
            'J' to of(g(0.3f, 0f, 1f, 0f), RIGHT, BOT, g(0f, M, 0f, 1f)),
            'K' to of(LEFT, g(0f, M, 1f, 0f), g(0f, M, 1f, 1f)),
            'L' to of(LEFT, BOT),
            'M' to of(LEFT, RIGHT, g(0f, 0f, 0.5f, M), g(0.5f, M, 1f, 0f)),
            'N' to of(LEFT, RIGHT, g(0f, 0f, 1f, 1f)),
            'O' to of(TOP, BOT, LEFT, RIGHT),
            // The PSP's own P: no stem above the middle bar.
            'P' to of(TOP, g(0f, M, 0f, 1f), g(1f, 0f, 1f, M), MID),
            'Q' to of(TOP, BOT, LEFT, RIGHT, g(0.62f, 0.68f, 1f, 1.05f)),
            'R' to of(TOP, LEFT, g(1f, 0f, 1f, M), MID, g(0.45f, M, 1f, 1f)),
            // The PSP's own S: the top bar on the right, a centre stem, the bottom bar on the left.
            'S' to of(g(0.5f, 0f, 1f, 0f), g(0.5f, 0f, 0.5f, 1f), g(0f, 1f, 0.5f, 1f)),
            'T' to of(TOP, g(0.5f, 0f, 0.5f, 1f)),
            'U' to of(LEFT, RIGHT, BOT),
            'V' to of(g(0f, 0f, 0.5f, 1f), g(0.5f, 1f, 1f, 0f)),
            'W' to of(LEFT, RIGHT, g(0f, 1f, 0.5f, M), g(0.5f, M, 1f, 1f)),
            'X' to of(g(0f, 0f, 1f, 1f), g(1f, 0f, 0f, 1f)),
            'Y' to of(g(0f, 0f, 0.5f, M), g(1f, 0f, 0.5f, M), g(0.5f, M, 0.5f, 1f)),
            'Z' to of(TOP, BOT, g(1f, 0f, 0f, 1f)),
            '0' to of(TOP, BOT, LEFT, RIGHT, g(1f, 0f, 0f, 1f)),
            '1' to of(g(0.5f, 0f, 0.5f, 1f), g(0.28f, 0.18f, 0.5f, 0f)),
            '2' to of(TOP, g(1f, 0f, 1f, M), MID, g(0f, M, 0f, 1f), BOT),
            '3' to of(TOP, g(0.2f, M, 1f, M), BOT, RIGHT),
            '4' to of(g(0f, 0f, 0f, M), MID, RIGHT),
            '5' to of(TOP, g(0f, 0f, 0f, M), MID, g(1f, M, 1f, 1f), BOT),
            '6' to of(TOP, LEFT, MID, g(1f, M, 1f, 1f), BOT),
            '7' to of(TOP, RIGHT),
            '8' to of(TOP, MID, BOT, LEFT, RIGHT),
            '9' to of(TOP, g(0f, 0f, 0f, M), MID, RIGHT, BOT),
        )

        /** When the black veil is gone and the waves show; the menu reveal is timed from here. */
        const val BOOT_END = 3.35f
        private const val BOOT_CUE = 0.05f
        /** The logo holds on white until here, then the screen is black at once, as on the PSP. */
        private const val GAME_CUT = 2.515f
        const val GAME_END = 2.6f
        private const val GAME_CUE = 0.1f
    }
}
