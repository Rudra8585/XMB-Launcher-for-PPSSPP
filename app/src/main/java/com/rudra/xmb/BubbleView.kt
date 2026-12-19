package com.rudra.xmb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

interface BubbleHost {
    fun sfx(id: Sfx.Id)
    fun launchApp(app: AndroidApp)
    /** What △ (or holding a bubble) offers for [app]. */
    fun bubbleOptions(app: AndroidApp): List<XOption>
    /** ○: back to the XMB. */
    fun leaveBubbles()
    /** The XMB's own top bar (clock, battery), drawn on this tab too. */
    fun drawStatusBar(c: Canvas)
}

/**
 * A PlayStation Vita–style home screen of app bubbles, over the wave background. As on the Vita, a page
 * holds ten bubbles in three staggered rows (three, four, three), each named underneath, with the page
 * dots on the left; pages are stacked vertically.
 *
 * Each bubble is a glass bead (see [AndroidApps]) mounted on a pivot at its centre, like a soft button:
 * it tilts in 3D and wobbles back on its spring when the page scrolls (tipping forward or back), when the
 * tab slides in (tipping sideways), and when the cursor lands on it; a glint on the glass moves as it
 * tilts. It also squishes when pressed and floats a little at rest. △ (or holding a bubble) opens the
 * XMB's options panel.
 */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context, private val host: BubbleHost, private val font: Typeface, val title: String) : View(context) {
    var apps: List<AndroidApp> = emptyList()
        set(v) {
            field = v
            sel = sel.coerceIn(0, max(0, v.size - 1))
            springs = Array(v.size) { springs.getOrNull(it) ?: Spring() }
            invalidate()
        }
    var emptyText = ""
    /** Vibrant Mode: the app art drawn more saturated and with a little more contrast. */
    var vibrant = false
        set(v) {
            field = v
            val f = if (v) android.graphics.ColorMatrixColorFilter(vividMatrix()) else null
            paint.colorFilter = f
            domePaint.colorFilter = f
            invalidate()
        }

    private fun vividMatrix() = android.graphics.ColorMatrix().apply {
        setSaturation(1.6f)
        val k = 1.12f
        val o = -255f * (k - 1f) / 2f
        postConcat(android.graphics.ColorMatrix(floatArrayOf(k, 0f, 0f, 0f, o, 0f, k, 0f, 0f, o, 0f, 0f, k, 0f, o, 0f, 0f, 0f, 1f, 0f)))
    }

    /** Performance Mode: at most 30 frames a second while moving, 20 while only the panel drifts. */
    var lowPower = false
    val optionsOpen get() = options != null

    /** A bubble's tilt about its centre (degrees) and small offset, each pulled back by a spring. */
    private class Spring {
        var ax = 0f; var ay = 0f; var vax = 0f; var vay = 0f // tilt: forward/back, sideways
        var x = 0f; var y = 0f; var vx = 0f; var vy = 0f
    }

    private var springs = emptyArray<Spring>()
    private var sel = 0
    private var page = 0f // shown page, eased towards the selected one
    private var pageTarget = 0f
    private var lastPage = 0f
    private var pressAt = -1L
    private var pressed = -1
    private var focusAt = 0L
    private var lastFrame = 0L
    private val start = System.nanoTime()

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; color = Color.WHITE }

    /** Theme Settings › Font: the lettering, changed in place. */
    fun setFont(t: Typeface) { text.typeface = t; invalidate() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val camera = Camera()
    private val matrix = Matrix()
    private val clip = Path()
    private val dst = RectF()
    private val shadowPic = softDisc(0x66000000, 0.72f)
    private val haloPic = softDisc(0x30FFFFFF, 0.8f)
    private val glintPic = softDisc(0x66FFFFFF, 0f)

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        // Android's own focus tint would cover the whole tab in white after D-pad use.
        if (Build.VERSION.SDK_INT >= 26) defaultFocusHighlightEnabled = false
    }

    private val perPage = ROWS.sum()

    private fun rowOf(i: Int): Int {
        var k = i % perPage
        for (r in ROWS.indices) { if (k < ROWS[r]) return r; k -= ROWS[r] }
        return 0
    }

    private fun colOf(i: Int): Int {
        var k = i % perPage
        for (r in ROWS.indices) { if (k < ROWS[r]) return k; k -= ROWS[r] }
        return 0
    }

    private val shownIdx = IntArray(64)
    private val shownX = FloatArray(64)
    private val shownY = FloatArray(64)
    private val pages get() = max(1, (apps.size + perPage - 1) / perPage)

    /** Page, row and column of app [i]. */
    private fun place(i: Int): Triple<Int, Int, Int> {
        val p = i / perPage
        var k = i % perPage
        for ((r, n) in ROWS.withIndex()) {
            if (k < n) return Triple(p, r, k)
            k -= n
        }
        return Triple(p, 0, 0)
    }

    private fun indexOf(p: Int, r: Int, c: Int): Int = p * perPage + ROWS.take(r).sum() + c

    /**
     * The layout was made on a 16:9 screen. On a wider one (20:9 phones) the bubbles keep their 16:9
     * spacing instead of spreading across the extra width, and grow a little to use the room; on a
     * narrower one everything shrinks to fit the width.
     */
    private val fit: Float get() {
        if (height <= 0) return 1f
        val wide = width / (height * 16f / 9f)
        return if (wide >= 1f) kotlin.math.sqrt(wide).coerceAtMost(1.1f) else wide
    }
    private val diameter get() = height * 0.235f * fit
    /** Between the centres of two bubbles in a row. */
    private val colStep get() = height * (16f / 9f) * 0.205f * fit

    /** Centre of row [r], column [c] on its page (the Vita's layout, measured from its screen). */
    private fun centre(r: Int, c: Int): Pair<Float, Float> {
        val n = ROWS[r]
        val x = width * 0.5f + (c - (n - 1) / 2f) * colStep
        val y = height * (0.27f + r * 0.24f)
        return x to y
    }

    /** As the tab slides in ([direction] = 1 from the right), every bubble tips sideways and wobbles back. */
    fun kick(direction: Int) {
        for ((i, s) in springs.withIndex()) {
            val (_, r, c) = place(i)
            s.vay += direction * (300f + 45f * c + 30f * r)
            s.vx -= direction * width * 0.12f
        }
        invalidate()
    }

    // ---------------------------------------------------------------- drawing

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.04f)
        lastFrame = now
        val t = (now - start) / 1e9f

        // The page eases to its target; as it moves, every bubble tips on its pivot (lower rows a little
        // more) and its spring rocks it back and forth until it settles.
        page += (pageTarget - page) * (1f - exp(-dt * 10f))
        val pageMove = page - lastPage
        lastPage = page
        for (i in springs.indices) {
            val s = springs[i]
            val r = rowOf(i)
            val c = colOf(i)
            s.vax += pageMove * (1750f + 190f * r + 70f * c)
            s.vy += pageMove * height * (1.2f + 0.2f * r)
            s.vax += (-s.ax * TILT_K - s.vax * TILT_DAMP) * dt
            s.vay += (-s.ay * TILT_K - s.vay * TILT_DAMP) * dt
            s.ax += s.vax * dt
            s.ay += s.vay * dt
            s.ax = s.ax.coerceIn(-32f, 32f)
            s.ay = s.ay.coerceIn(-32f, 32f)
            s.vx += (-s.x * 200f - s.vx * 14f) * dt
            s.vy += (-s.y * 200f - s.vy * 14f) * dt
            s.x += s.vx * dt
            s.y += s.vy * dt
        }

        drawHeader(canvas)
        if (apps.isEmpty()) {
            text.textAlign = Paint.Align.CENTER
            text.textSize = height * (13f / 272f)
            text.alpha = 200
            canvas.drawText(emptyText, width / 2f, height / 2f, text)
        } else {
            val d = diameter
            val from = (page - 1).toInt().coerceAtLeast(0)
            val to = min(pages - 1, (page + 1).toInt() + 1)
            var shown = 0
            canvas.save()
            camera.save()
            panelX = sin(t * 0.42f) * 1.4f
            panelY = sin(t * 0.29f + 1.3f) * 1.9f
            camera.rotateX(panelX)
            camera.rotateY(panelY)
            camera.rotateZ(sin(t * 0.21f + 0.6f) * 0.35f)
            camera.getMatrix(matrix)
            camera.restore()
            matrix.preTranslate(-width / 2f, -height * 0.51f)
            matrix.postTranslate(width / 2f, height * 0.51f)
            canvas.concat(matrix)
            for (i in indexOf(from, 0, 0) until min(apps.size, indexOf(to + 1, 0, 0))) {
                val p = i / perPage
                val r = rowOf(i)
                val n = ROWS[r]
                val s = springs[i]
                val cx = width * 0.5f + (colOf(i) - (n - 1) / 2f) * colStep + s.x
                val cy = height * (0.27f + r * 0.24f) + (p - page) * height + s.y
                if (cy < -d || cy > height + d) continue
                var scale = 1f
                var sx = 1f
                var sy = 1f
                if (i == sel) scale = 1f + 0.08f * min(1f, (now - focusAt) / 1.5e8f)
                if (i == pressed && pressAt > 0) {
                    val u = (now - pressAt) / 1e9f
                    val w = exp(-u * 7f) * sin(u * 28f)
                    sx = 1f + 0.12f * w; sy = 1f - 0.12f * w
                }
                drawBubble(canvas, apps[i], cx, cy, d * scale, sx, sy, i == sel && popupAnim < 1f, s)
                if (shown < shownIdx.size) {
                    shownIdx[shown] = i
                    shownX[shown] = cx - s.x
                    shownY[shown] = cy - s.y + d / 2
                    shown++
                }
            }
            canvas.restore()
            // Names last, so no bubble covers one, and off the floating panel, so they hold still.
            for (k in 0 until shown) drawLabel(canvas, apps[shownIdx[k]].label, shownX[k], shownY[k], shownIdx[k] == sel)
            drawPageDots(canvas)
        }
        drawOptionsHint(canvas)
        drawPopup(canvas, dt)
        when {
            !busy() -> postInvalidateDelayed(if (lowPower) LOW_IDLE_FRAME_MS else IDLE_FRAME_MS)
            lowPower -> postInvalidateDelayed(IDLE_FRAME_MS)
            else -> postInvalidateOnAnimation()
        }
    }

    /** Whether anything is moving faster than the panel's slow drift. */
    private fun busy(): Boolean {
        if (abs(pageTarget - page) > 0.001f || popupAnim in 0.001f..0.999f || options != null) return true
        if (pressAt > 0 && System.nanoTime() - pressAt < 800_000_000L) return true
        if (System.nanoTime() - focusAt < 200_000_000L) return true
        for (sp in springs) {
            if (abs(sp.ax) > 0.15f || abs(sp.ay) > 0.15f || abs(sp.vax) > 2f || abs(sp.vay) > 2f) return true
            if (abs(sp.x) > 0.3f || abs(sp.y) > 0.3f || abs(sp.vx) > 3f || abs(sp.vy) > 3f) return true
        }
        return false
    }

    private fun drawBubble(c: Canvas, app: AndroidApp, x: Float, y: Float, d: Float, sx: Float, sy: Float, focused: Boolean, s: Spring) {
        val r = d / 2
        val cx = x + s.ay * r * 0.01f
        val cy = y - s.ax * r * 0.01f
        // Shadow on the page below, shifted as the bead tips.
        val shx = cx - s.ay * r * 0.012f
        val shy = cy + d * 0.06f + s.ax * r * 0.012f
        disc(c, shadowPic, shx, shy, r * 1.1f)
        if (focused) disc(c, haloPic, cx, cy, r * 1.2f) // a soft, faint halo around the bead
        // The bead itself, tipped about its centre in 3D.
        c.save()
        camera.save()
        camera.rotateX(s.ax - if (lowPower) 0f else panelX)
        camera.rotateY(s.ay - if (lowPower) 0f else panelY)
        camera.getMatrix(matrix)
        camera.restore()
        matrix.preTranslate(-cx, -cy)
        matrix.postTranslate(cx, cy)
        c.concat(matrix)
        val rx = r * sx
        val ry = r * sy
        dst.set(cx - rx, cy - ry, cx + rx, cy + ry)
        c.drawBitmap(app.icon, null, dst, paint)
        if (!lowPower && Build.VERSION.SDK_INT >= 28) {
            // The bead is shaped like a candy (a flattened ball): its face printed flat, its thick edge
            // rounded. Turned with the panel and the wobble, the face tips a little and the rounded edge
            // shows on the near side.
            val across = (cx - width / 2f) / width
            val down = (cy - height * 0.51f) / height
            val yaw = (across * 22f + panelY * 2.5f + s.ay * 0.2f).coerceIn(-16f, 16f)
            val pitch = (down * 20f - panelX * 2.5f - s.ax * 0.2f).coerceIn(-16f, 16f)
            drawDome(c, app.art, cx, cy, rx, ry, yaw, pitch)
            c.drawBitmap(AndroidApps.glass(), null, dst, paint)
        }
        // A glint on the glass that slides the other way as it tips, so it reads as a curved surface.
        // It stays small and close enough to the middle that it never spills past the rim.
        val gx = cx - r * 0.3f - (s.ay * r * 0.004f).coerceIn(-r * 0.06f, r * 0.06f)
        val gy = cy - r * 0.38f + (s.ax * r * 0.004f).coerceIn(-r * 0.06f, r * 0.06f)
        // The moving glint takes the fixed one's place; both together washed the colours out.
        if (lowPower) disc(c, glintPic, gx, gy, r * 0.36f) else drawSparkle(c, cx, cy, r, s)
        c.restore()
    }

    // The visible face of the ball as rings of points (unit disc), drawn as triangles between them.
    private val domeIdx: ShortArray = ArrayList<Short>().apply {
        for (i in 0 until DOME_RINGS) for (j in 0 until DOME_SEGS) {
            val a = (i * (DOME_SEGS + 1) + j).toShort(); val b = (a + 1).toShort()
            val c = ((i + 1) * (DOME_SEGS + 1) + j).toShort(); val d = (c + 1).toShort()
            add(a); add(c); add(b); add(b); add(c); add(d)
        }
    }.toShortArray()
    private val domeVerts = FloatArray((DOME_RINGS + 1) * (DOME_SEGS + 1) * 2)
    private val domeTex = FloatArray(domeVerts.size)
    private val domeShaders = java.util.WeakHashMap<android.graphics.Bitmap, android.graphics.BitmapShader>()
    private val domePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * Draws [art] as if printed on a candy-shaped bead turned by [yawDeg] and [pitchDeg]: each point of the
     * ball's face is traced back to the art, so the art bulges on the side turned towards you and
     * curves round into the rim on the far side, right to the edge.
     */
    private fun drawDome(c: Canvas, art: android.graphics.Bitmap, cx: Float, cy: Float, rx: Float, ry: Float, yawDeg: Float, pitchDeg: Float) {
        val yaw = Math.toRadians(yawDeg.toDouble())
        val pitch = Math.toRadians(pitchDeg.toDouble())
        val cyw = kotlin.math.cos(yaw).toFloat(); val syw = kotlin.math.sin(yaw).toFloat()
        val cp = kotlin.math.cos(pitch).toFloat(); val sp = kotlin.math.sin(pitch).toFloat()
        val fit = AndroidApps.radius(256f) / 128f // the glass's inner circle
        val half = art.width / 2f
        // The view straight into the screen, and each screen point, in the candy's own frame.
        val dx = -cp * syw
        val dy = -sp
        val dz = cp * cyw
        val k = 1f / (DOME_THICK * DOME_THICK)
        var o = 0
        for (i in 0..DOME_RINGS) {
            val rho = kotlin.math.sin(i.toFloat() / DOME_RINGS * Math.PI.toFloat() / 2f) // denser at the rim
            for (j in 0..DOME_SEGS) {
                val phi = j.toFloat() / DOME_SEGS * 2f * Math.PI.toFloat()
                val X = rho * kotlin.math.cos(phi)
                val Y = rho * kotlin.math.sin(phi)
                val ax = X * cyw - Y * sp * syw
                val ay = Y * cp
                val az = X * syw + Y * sp * cyw
                // Where the line of sight meets the front of the candy (a flattened ball):
                // x² + y² + (z / thickness)² = 1.
                val qa = dx * dx + dy * dy + dz * dz * k
                val qb = 2f * (ax * dx + ay * dy + az * dz * k)
                val qc = ax * ax + ay * ay + az * az * k - 1f
                val disc = qb * qb - 4f * qa * qc
                var ux: Float
                var uy: Float
                if (disc >= 0f) {
                    val t = (-qb + kotlin.math.sqrt(disc)) / (2f * qa)
                    ux = ax + t * dx
                    uy = ay + t * dy
                } else { // just past its outline: the rim
                    ux = ax; uy = ay
                }
                // The face is printed flat; round its edge the colour carries on.
                val len = kotlin.math.sqrt(ux * ux + uy * uy)
                if (len > 1f) { ux /= len; uy /= len }
                domeVerts[o] = cx + X * rx * fit
                domeVerts[o + 1] = cy + Y * ry * fit
                domeTex[o] = half + ux * half
                domeTex[o + 1] = half + uy * half
                o += 2
            }
        }
        domePaint.shader = domeShaders.getOrPut(art) {
            android.graphics.BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        c.drawVertices(Canvas.VertexMode.TRIANGLES, domeVerts.size, domeVerts, 0, domeTex, 0,
            null, 0, domeIdx, 0, domeIdx.size, domePaint)
    }

    /** The panel's current drift (degrees), which the sparkles follow. */
    private var panelX = 0f
    private var panelY = 0f
    private val sparkleHaze = softDisc(0xD0FFFFFF.toInt(), 0f)
    private val sparklePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /**
     * A small, sharp reflection of the light on the front of the glass. It slides over the bead as the
     * panel drifts and as the bead tips on its spring, a little differently for each bead across the
     * screen, and brightens and dims as it catches the light. Not drawn in Performance Mode.
     */
    private fun drawSparkle(c: Canvas, cx: Float, cy: Float, r: Float, s: Spring) {
        val across = (cx - width / 2f) / width // -0.5 (left) .. 0.5 (right)
        val down = (cy - height * 0.51f) / height
        val ux = 0.24f - panelY * 0.1f - s.ay * 0.016f - across * 0.22f
        val uy = -0.4f + panelX * 0.1f + s.ax * 0.016f - down * 0.18f
        // Kept on the front of the glass, inside the rim.
        val len = kotlin.math.sqrt(ux * ux + uy * uy)
        val k = if (len > 0.5f) 0.5f / len else 1f
        val x = cx + ux * k * r
        val y = cy + uy * k * r
        val catchLight = 0.6f + 0.4f * sin(panelY * 0.55f - panelX * 0.4f + (s.ay - s.ax) * 0.06f + across * 2f)
        sparklePaint.alpha = (0.5f + 0.35f * catchLight.coerceIn(0f, 1f)).let { (it * 255).toInt() }
        dst.set(x - r * 0.27f, y - r * 0.27f, x + r * 0.27f, y + r * 0.27f)
        c.drawBitmap(sparkleHaze, null, dst, sparklePaint)
    }

    private fun drawLabel(c: Canvas, label: String, cx: Float, bottom: Float, focused: Boolean) {
        val size = height * (8.5f / 272f)
        val key = label + '|' + size.toInt()
        val pic = labelPics.getOrPut(key) { labelPicture(label, size) }
        labelPaint.alpha = if (focused) 255 else 225
        val baseline = if (pic.lines == 1) bottom + size * 1.15f - height * (2f / 272f)
        else bottom - size * 0.25f // a long name starts on the bubble's lower edge
        c.drawBitmap(pic.bitmap, cx - pic.bitmap.width / 2f, baseline - LABEL_PAD + pic.ascent, labelPaint)
    }

    private class LabelPic(val bitmap: android.graphics.Bitmap, val lines: Int, val ascent: Float)

    private val labelPics = HashMap<String, LabelPic>()
    private val labelPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Splits [label] into at most two lines of [maxW], by words where it can; the second is cut short if needed. */
    private fun wrap(label: String, maxW: Float): List<String> {
        if (text.measureText(label) <= maxW) return listOf(label)
        val words = label.split(' ')
        var first = ""
        var used = 0
        for ((i, w) in words.withIndex()) {
            val tryLine = if (first.isEmpty()) w else "$first $w"
            if (text.measureText(tryLine) > maxW) break
            first = tryLine; used = i + 1
        }
        if (used == 0) { // one long word: break it where it fills the line
            var end = label.length
            while (end > 1 && text.measureText(label.substring(0, end)) > maxW) end--
            return listOf(label.substring(0, end), ellipsize(label.substring(end), maxW))
        }
        return listOf(first, ellipsize(words.drop(used).joinToString(" "), maxW))
    }

    private fun labelPicture(label: String, size: Float): LabelPic {
        text.textAlign = Paint.Align.CENTER
        text.textSize = size
        text.alpha = 255
        val lines = wrap(label, diameter * 1.12f)
        val fm = text.fontMetrics
        val lineH = size * 1.18f
        val w = (lines.maxOf { text.measureText(it) } + LABEL_PAD * 2).toInt().coerceAtLeast(1)
        val h = (fm.descent - fm.ascent + lineH * (lines.size - 1) + LABEL_PAD * 2).toInt().coerceAtLeast(1)
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        // Only a faint, tight edge so the white stays readable over bright waves.
        text.setShadowLayer(2f, 0f, 0.5f, 0x55000000)
        for ((i, line) in lines.withIndex()) cv.drawText(line, w / 2f, LABEL_PAD - fm.ascent + i * lineH, text)
        text.clearShadowLayer()
        return LabelPic(b, lines.size, fm.ascent)
    }

    private fun ellipsize(s: String, maxW: Float): String {
        if (text.measureText(s) <= maxW) return s
        var end = s.length
        while (end > 1 && text.measureText(s.substring(0, end) + "…") > maxW) end--
        return s.substring(0, end) + "…"
    }

    private fun disc(c: Canvas, pic: android.graphics.Bitmap, x: Float, y: Float, radius: Float) {
        dst.set(x - radius, y - radius, x + radius, y + radius)
        c.drawBitmap(pic, null, dst, paint)
    }

    /** The XMB's top bar, and the tab's name in the XMB's lettering at its left. */
    private fun drawHeader(c: Canvas) {
        host.drawStatusBar(c)
        val k = height / 272f
        text.textSize = 12f * k
        text.alpha = 255
        text.textAlign = Paint.Align.LEFT
        text.setShadowLayer(3f * k, 0f, 1f * k, 0x80000000.toInt())
        c.drawText(title, 40f * k, 22f * k, text)
        text.clearShadowLayer()
    }

    /** The Vita keeps its page dots on the left. */
    private fun drawPageDots(c: Canvas) {
        if (pages < 2) return
        val x = width * 0.035f
        val step = height * 0.045f
        val top = height / 2f - (pages - 1) * step / 2
        for (p in 0 until pages) {
            fill.color = Color.WHITE
            fill.alpha = if (p == place(sel).first) 255 else 90
            c.drawCircle(x, top + p * step, height * 0.008f, fill)
        }
        fill.alpha = 255
    }

    /** "△ Options", as in the XMB. */
    private fun drawOptionsHint(c: Canvas) {
        if (apps.isEmpty()) return
        val a = 1f - popupAnim
        if (a <= 0f) return
        val k = height / 272f
        text.textSize = 12f * k
        text.textAlign = Paint.Align.LEFT
        // Always in the built-in lettering: a font the player picks may have no △.
        val chosen = text.typeface
        text.typeface = font
        val label = "△ Options"
        val w = text.measureText(label) + 14f * k
        val h = 19f * k
        val r = RectF(width - w - 8f * k, height - h - 9f * k, width - 8f * k, height - 9f * k)
        fill.color = 0x66000000
        fill.alpha = (0x66 * a).toInt()
        c.drawRoundRect(r, 4f * k, 4f * k, fill)
        fill.color = Color.WHITE
        fill.alpha = (110 * a).toInt()
        fill.style = Paint.Style.STROKE
        fill.strokeWidth = 1f * k
        c.drawRoundRect(r, 4f * k, 4f * k, fill)
        fill.style = Paint.Style.FILL
        text.alpha = (255 * a).toInt()
        c.drawText(label, r.left + 7f * k, r.centerY() + text.textSize * 0.35f, text)
        text.typeface = chosen
        fill.alpha = 255
    }

    // ---------------------------------------------------------------- options panel (as in the XMB)

    private var options: List<XOption>? = null
    private var marqueeRow = -1
    private var marqueeFor: Any? = null
    private var marqueeSince = 0L
    private var optionSel = 0
    private var popupAnim = 0f

    private fun openOptions(app: AndroidApp) {
        options = host.bubbleOptions(app)
        optionSel = 0
        host.sfx(Sfx.Id.NOTICE)
        invalidate()
    }

    private fun closeOptions(sound: Boolean = true) {
        if (options == null) return
        options = null
        if (sound) host.sfx(Sfx.Id.NOTICE_BACK)
        invalidate()
    }

    private val panelW get() = width * (170f / 480f)
    private val rowH get() = height * (26f / 272f)

    private var edgeShader: Shader? = null
    private var edgeFor = 0f

    private fun drawPopup(c: Canvas, dt: Float) {
        val target = if (options != null) 1f else 0f
        popupAnim += (target - popupAnim) * (1f - exp(-dt * 14f))
        if (abs(popupAnim - target) < 0.002f) popupAnim = target
        if (popupAnim <= 0f) return
        val a = popupAnim
        val left = width - panelW * a
        val k = height / 272f
        if (edgeShader == null || edgeFor != k) {
            edgeFor = k
            edgeShader = LinearGradient(-24f * k, 0f, 56f * k, 0f, EDGE_COLORS, EDGE_STOPS, Shader.TileMode.CLAMP)
        }
        c.save()
        c.translate(left, 0f)
        fill.shader = edgeShader
        c.drawRect(-24f * k, 0f, width - left, height.toFloat(), fill)
        fill.shader = null
        c.restore()
        val list = options ?: return
        val top = height / 2f - (list.size - 1) * rowH / 2
        for ((i, o) in list.withIndex()) {
            val y = top + i * rowH
            if (i == optionSel) {
                fill.shader = LinearGradient(left + 4f * k, 0f, left + 34f * k, 0f, 0x00FFFFFF, 0x30FFFFFF, Shader.TileMode.CLAMP)
                c.drawRect(left + 4f * k, y - 11f * k, width.toFloat(), y + 11f * k, fill)
                fill.shader = null
            }
            text.textAlign = Paint.Align.LEFT
            text.textSize = 13f * k
            text.alpha = ((if (i == optionSel) 1f else 0.7f) * a * 255).toInt()
            val tx = left + 34f * k
            val room = panelW - 50f * k
            val full = text.measureText(o.label)
            if (i == optionSel && full > room) {
                // As in the XMB: a long name rests, scrolls to its end, rests, and starts over.
                if (marqueeRow != i || marqueeFor !== list) { marqueeRow = i; marqueeFor = list; marqueeSince = System.nanoTime() }
                val u = (System.nanoTime() - marqueeSince) / 1e9f
                val travel = full - room
                val speed = 28f * k
                val run = travel / speed
                val phase = u % (MARQUEE_WAIT * 2 + run)
                val off = when {
                    phase < MARQUEE_WAIT -> 0f
                    phase < MARQUEE_WAIT + run -> (phase - MARQUEE_WAIT) * speed
                    else -> travel
                }
                c.save()
                c.clipRect(tx, y - 12f * k, tx + room, y + 12f * k)
                c.drawText(o.label, tx - off, y + 5f * k, text)
                c.restore()
            } else {
                c.drawText(ellipsize(o.label, room), tx, y + 5f * k, text)
            }
        }
    }

    private fun optionAt(y: Float): Int {
        val list = options ?: return -1
        val top = height / 2f - (list.size - 1) * rowH / 2
        val i = ((y - top) / rowH + 0.5f).toInt()
        return if (i in list.indices) i else -1
    }

    // ---------------------------------------------------------------- moving

    private fun select(i: Int) {
        if (apps.isEmpty()) return
        val n = i.coerceIn(0, apps.size - 1)
        if (n == sel) return
        val up = n < sel
        val (_, r0, c0) = place(sel)
        val (_, r1, c1) = place(n)
        sel = n
        focusAt = System.nanoTime()
        pageTarget = place(sel).first.toFloat()
        // The bubble the cursor lands on rocks on its pivot, as if touched, away from where it came from.
        springs.getOrNull(n)?.let { s ->
            s.vay += (c1 - c0).coerceIn(-1, 1) * 200f + (if (r1 == r0) 0f else 45f)
            s.vax -= (r1 - r0).coerceIn(-1, 1) * 200f + (if (r1 == r0) 70f else 0f)
        }
        host.sfx(if (up) Sfx.Id.BUBBLE_UP else Sfx.Id.BUBBLE_DOWN)
        invalidate()
    }

    /** Moves along a row, or to the nearest bubble in the row above or below (across pages too). */
    private fun move(dx: Int, dy: Int) {
        if (apps.isEmpty()) return
        val (p, r, c) = place(sel)
        if (dx != 0) {
            val nc = c + dx
            if (nc in 0 until ROWS[r]) select(indexOf(p, r, nc).coerceAtMost(apps.size - 1))
            return
        }
        var np = p
        var nr = r + dy
        if (nr < 0) { np--; nr = ROWS.size - 1 }
        if (nr >= ROWS.size) { np++; nr = 0 }
        if (np < 0 || indexOf(np, nr, 0) >= apps.size) return
        val x = centre(r, c).first
        val best = (0 until ROWS[nr]).minByOrNull { abs(centre(nr, it).first - x) } ?: 0
        select(min(indexOf(np, nr, best), apps.size - 1))
    }

    private fun open(i: Int) {
        val app = apps.getOrNull(i) ?: return
        pressed = i
        pressAt = System.nanoTime()
        springs.getOrNull(i)?.let { it.vax -= 150f } // pressed in at the top, like a button
        host.sfx(Sfx.Id.BUBBLE_OPEN)
        invalidate()
        postDelayed({ host.launchApp(app) }, 260)
    }

    fun onKey(keyCode: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        // A held confirm button counts once.
        if (event.repeatCount > 0 && (keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)) return true
        val list = options
        if (list != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_UP -> if (optionSel > 0) { optionSel--; host.sfx(Sfx.Id.UP) }
                KeyEvent.KEYCODE_DPAD_DOWN -> if (optionSel < list.size - 1) { optionSel++; host.sfx(Sfx.Id.DOWN) }
                KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    val o = list[optionSel]
                    closeOptions(sound = false)
                    host.sfx(Sfx.Id.OK)
                    o.action()
                }
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_DPAD_LEFT -> closeOptions()
                else -> return false
            }
            invalidate()
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> move(-1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> move(1, 0)
            KeyEvent.KEYCODE_DPAD_UP -> move(0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> move(0, 1)
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> open(sel)
            KeyEvent.KEYCODE_BUTTON_Y -> apps.getOrNull(sel)?.let { openOptions(it) }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK -> host.leaveBubbles()
            else -> return false
        }
        return true
    }

    // ---------------------------------------------------------------- touch

    private var dragFrom = 0f
    private var dragPage = 0f

    private fun hit(x: Float, y: Float): Int {
        val d = diameter
        for (i in apps.indices) {
            val (p, r, c) = place(i)
            if (p != page.roundToInt()) continue
            val (cx, cy) = centre(r, c)
            if ((x - cx) * (x - cx) + (y - cy) * (y - cy) < d * d / 4 * 1.2f) return i
        }
        return -1
    }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            // A touched bubble dips on its pivot towards the finger.
            if (options == null) {
                val i = hit(e.x, e.y)
                if (i >= 0) {
                    val (_, r, c) = place(i)
                    val (cx, cy) = centre(r, c)
                    springs[i].vax += (e.y - cy) / diameter * 300f
                    springs[i].vay -= (e.x - cx) / diameter * 300f
                }
            }
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (options != null) {
                val i = optionAt(e.y)
                if (e.x > width - panelW && i >= 0) {
                    optionSel = i
                    val o = options!![i]
                    closeOptions(sound = false)
                    host.sfx(Sfx.Id.OK)
                    o.action()
                } else if (e.x < width / 2f) {
                    closeOptions() // a tap on the left half of the screen closes the panel, like Back
                }
                return true
            }
            val i = hit(e.x, e.y)
            if (i >= 0) { sel = i; focusAt = System.nanoTime(); open(i) }
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            if (options != null) return
            val i = hit(e.x, e.y)
            if (i >= 0) { sel = i; focusAt = System.nanoTime(); openOptions(apps[i]) }
        }
    })

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        gestures.onTouchEvent(e)
        if (options != null) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragFrom = e.y; dragPage = pageTarget }
            MotionEvent.ACTION_MOVE -> {
                // The page follows the finger; the bubbles rock on their pivots as it moves.
                pageTarget = (dragPage - (e.y - dragFrom) / height).coerceIn(-0.3f, pages - 0.7f)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val moved = (e.y - dragFrom) / height
                val target = when {
                    moved < -0.12f -> dragPage.roundToInt() + 1
                    moved > 0.12f -> dragPage.roundToInt() - 1
                    else -> dragPage.roundToInt()
                }.coerceIn(0, pages - 1)
                if (target != place(sel).first) {
                    sel = min(target * perPage, apps.size - 1)
                    host.sfx(Sfx.Id.BUBBLE_DOWN)
                }
                pageTarget = target.toFloat()
                invalidate()
            }
        }
        return true
    }

    companion object {
        /** Bubbles per row on a page, as on the Vita: three, four, three. */
        private val ROWS = intArrayOf(3, 4, 3)
        private const val IDLE_FRAME_MS = 33L
        /** Grid cells across a bubble's curved art, and how far round the ball its edge reaches (radians). */
        private const val DOME_RINGS = 12
        private const val DOME_SEGS = 40
        /** The candy's thickness from its middle to its face, as a share of its radius. */
        private const val DOME_THICK = 0.5f
        /** Room around a name's picture for its shadow. */
        private const val LABEL_PAD = 8f
        private const val LOW_IDLE_FRAME_MS = 50L

        /** The bead's glass side: pale and clear inside, darkening to a crisp edge. */
        private fun sideDisc(): android.graphics.Bitmap {
            val n = 256
            val b = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = RadialGradient(n / 2f, n / 2f, n / 2f,
                intArrayOf(0xC0D6DEE8.toInt(), 0xC0C2CCD8.toInt(), 0xD08A96A6.toInt(), 0xE0505C6C.toInt()),
                floatArrayOf(0f, 0.8f, 0.93f, 1f), Shader.TileMode.CLAMP)
            Canvas(b).drawCircle(n / 2f, n / 2f, n / 2f - 1f, p)
            return b
        }

        /** A round soft-edged spot: solid [color] to [solidTo] of its radius, fading out to the edge. */
        private fun softDisc(color: Int, solidTo: Float): android.graphics.Bitmap {
            val n = 128
            val b = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = RadialGradient(n / 2f, n / 2f, n / 2f, intArrayOf(color, color and 0x00FFFFFF),
                floatArrayOf(solidTo, 1f), Shader.TileMode.CLAMP)
            Canvas(b).drawCircle(n / 2f, n / 2f, n / 2f, p)
            return b
        }
        private const val MARQUEE_WAIT = 0.9f
        /** The pivot's spring: stiff enough to snap back, loose enough to rock a few times. */
        private const val TILT_K = 190f
        private const val TILT_DAMP = 6.8f
        private val EDGE_STOPS = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        private val EDGE_COLORS = intArrayOf(0x00000000, 0x0E000000, 0x48000000, 0x8E000000.toInt(), 0xB0000000.toInt())
    }
}
