package com.rudra.xmb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * A guided tour over everything on screen (the XMB and the app tabs), shared by the phone and the PC.
 *
 * A tour is a list of [Step]s. A step with buttons is a card across the middle of the screen, like the
 * XMB's messages, that waits for one of them. A step with [Step.done] is a hint along the bottom while
 * the player tries it for real: the menu works as usual underneath, and the tour moves on by itself
 * once [Step.done] holds. Its host draws it last, hands it keys and touches first ([onKey], [onTouchEvent]),
 * and lets it see the menu's state through the lambdas it builds the steps with.
 */
@SuppressLint("ViewConstructor")
class TourView(context: Context, font: Typeface, private val sfx: (Sfx.Id) -> Unit) : View(context) {

    class Step(
        val title: String,
        val text: String,
        val buttons: List<String> = emptyList(),
        /** Called when the step begins: a hint can note where the player is now. */
        val begin: () -> Unit = {},
        /** A hint's goal; null for a card. */
        val done: (() -> Boolean)? = null,
        /** A card's own use for a button: true when it did something there, so the card stays. */
        val onButton: ((Int) -> Boolean)? = null,
    )

    private class Tour(val steps: List<Step>, val canLeave: () -> Boolean, val onFinish: () -> Unit) {
        var i = 0
        var sel = 0
        var leaving = false
        var since = System.nanoTime()
        val hit = ArrayList<RectF>()
        val step get() = steps[i]
        val card get() = leaving || step.done == null
    }

    private var tour: Tour? = null
    private var anim = 0f
    private var lastFrame = 0L
    /** The tour waits (unseen, and taking no keys) while this holds: an app message on screen, say. */
    var paused: () -> Boolean = { false }

    val active get() = tour != null
    /** A card is up: it takes every key and touch. */
    val modal get() = tour?.card == true && anim > 0.5f

    private val text = Paint(Paint.ANTI_ALIAS_FLAG or Paint.LINEAR_TEXT_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = font
        color = Color.WHITE
        setShadowLayer(2.5f, 0f, 0.8f, 0x99000000.toInt())
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private var s = 1f
    private var vw = 480f

    fun setFont(t: Typeface) { text.typeface = t; invalidate() }

    /**
     * Starts [steps]. While a hint is up, Back with [canLeave] true (at the main menu) asks whether to
     * leave the tour. [onFinish] runs when it ends, finished or left.
     */
    fun start(steps: List<Step>, canLeave: () -> Boolean, onFinish: () -> Unit) {
        tour = Tour(steps, canLeave, onFinish)
        lastKey = 0
        steps[0].begin()
        invalidate()
    }

    fun stop() {
        val t = tour ?: return
        tour = null
        t.onFinish()
        invalidate()
    }

    private fun next(t: Tour) {
        if (t.i >= t.steps.size - 1) { stop(); return }
        t.i++; t.sel = 0; t.since = System.nanoTime()
        t.step.begin()
        invalidate()
    }

    /** Moves on once the player has done what the hint asks; the host calls it after each input too. */
    fun check() {
        val t = tour ?: return
        if (!t.card && !paused() && t.step.done?.invoke() == true) { sfx(Sfx.Id.NOTICE); next(t) }
    }

    private fun buttons(t: Tour) = if (t.leaving) listOf("Keep Going", "Leave Tour") else t.step.buttons

    private fun press(t: Tour, i: Int) {
        sfx(Sfx.Id.OK)
        when {
            t.leaving -> if (i == 0) { t.leaving = false; t.since = System.nanoTime() } else stop()
            t.step.onButton?.invoke(i) == true -> {}
            // A card's last button that isn't its first (Skip) ends the tour.
            i > 0 && i == t.step.buttons.size - 1 && t.i == 0 -> stop()
            else -> next(t)
        }
        invalidate()
    }

    /** The last key the menu got while a hint was up: a goal can ask for a press, whatever it did. */
    var lastKey = 0
        private set

    /** True when the tour used the key; otherwise it goes on to the menu. */
    fun onKey(keyCode: Int): Boolean {
        val t = tour ?: return false
        if (anim < 0.5f || paused()) return false
        if (!t.card) lastKey = keyCode
        val confirm = keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_DPAD_CENTER ||
            keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_SPACE
        val back = keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ESCAPE
        if (t.card) {
            val n = buttons(t).size
            when {
                keyCode == KeyEvent.KEYCODE_DPAD_LEFT -> if (t.sel > 0) { t.sel--; sfx(Sfx.Id.UP) }
                keyCode == KeyEvent.KEYCODE_DPAD_RIGHT -> if (t.sel < n - 1) { t.sel++; sfx(Sfx.Id.DOWN) }
                confirm -> press(t, t.sel)
                // Back: Skip on the first card, Keep Going when asked about leaving, the only button elsewhere.
                back -> press(t, if (t.leaving) 0 else n - 1)
            }
            invalidate()
            return true
        }
        if (back && t.canLeave()) {
            t.leaving = true; t.sel = 0; t.since = System.nanoTime(); sfx(Sfx.Id.NOTICE)
            invalidate()
            return true
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val t = tour ?: return false
        if (!modal || paused()) return false
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val x = event.x / s; val y = event.y / s
            t.hit.forEachIndexed { i, r -> if (r.contains(x, y)) { t.sel = i; press(t, i); return true } }
        }
        return true
    }

    private fun approach(v: Float, target: Float, dt: Float, speed: Float): Float {
        val n = v + (target - v) * min(1f, dt * speed)
        return if (kotlin.math.abs(n - target) < 0.002f) target else n
    }

    override fun onDraw(canvas: Canvas) {
        val now = System.nanoTime()
        val dt = if (lastFrame == 0L) 0.016f else min(0.05f, (now - lastFrame) / 1e9f)
        lastFrame = now
        check()
        val t = tour
        val target = if (t != null && !paused()) 1f else 0f
        anim = approach(anim, target, dt, 10f)
        if (anim <= 0f && t == null) return
        s = height / SCREEN_H
        vw = width / s
        canvas.save()
        canvas.scale(s, s)
        if (t != null) draw(canvas, t)
        canvas.restore()
        // Keep checking the goal and fading; a few frames a second is enough once still.
        if (anim != target || (t != null && now - t.since < 400_000_000L)) postInvalidateOnAnimation()
        else if (t != null) postInvalidateDelayed(100)
    }

    private fun draw(c: Canvas, t: Tour) {
        val a = anim
        val since = min(1f, (System.nanoTime() - t.since) / 250_000_000f)
        if (t.card) {
            fill.color = Color.BLACK
            fill.alpha = (a * 215).toInt()
            c.drawRect(0f, 0f, vw, SCREEN_H, fill)
            fill.color = Color.WHITE
            fill.alpha = (a * 200).toInt()
            c.drawRect(0f, 60f, vw, 61f, fill)
            c.drawRect(0f, 211f, vw, 212f, fill)
            val ca = a * since
            val title = if (t.leaving) "Leave the Tutorial?" else t.step.title
            val body = if (t.leaving) "You can take it again any time from Settings › System Settings › Controls Tutorial." else t.step.text
            text.textAlign = Paint.Align.CENTER
            text.textSize = 12f
            val lines = wrap(body, min(vw - 70f, 420f))
            // The title and the text, centred between the upper line and the buttons.
            val block = 24f + lines.size * 16f
            val top = 115f - block / 2 + 33f
            text.textSize = 16f
            alpha(ca)
            c.drawText(title, vw / 2, top - 24f, text)
            text.textSize = 12f
            alpha(ca * 0.9f)
            lines.forEachIndexed { i, l -> c.drawText(l, vw / 2, top + i * 16f, text) }
            val labels = buttons(t)
            t.hit.clear()
            text.textSize = 13f
            // As wide as the longest label needs, and all the same width.
            val bw = maxOf(96f, labels.maxOf { text.measureText(it) } + 28f)
            val total = labels.size * bw + (labels.size - 1) * 16f
            var bx = vw / 2 - total / 2
            for ((i, label) in labels.withIndex()) {
                val r = RectF(bx, 174f, bx + bw, 198f)
                t.hit += r
                val on = i == t.sel
                fill.color = Color.WHITE
                fill.alpha = ((if (on) 0x55 else 0x22) * ca).toInt()
                c.drawRoundRect(r, 4f, 4f, fill)
                alpha((if (on) 1f else 0.75f) * ca)
                c.drawText(label, r.centerX(), r.centerY() + 4.5f, text)
                bx += bw + 16f
            }
            return
        }
        // A hint along the bottom, over the working menu.
        val goals = t.steps.count { it.done != null }
        val n = t.steps.subList(0, t.i + 1).count { it.done != null }
        text.textSize = 12f
        val lines = wrap(t.step.text, min(vw - 60f, 440f))
        val head = 252f - lines.size * 14f
        // Dark behind its own words, faint above them: what's under the cursor still shows through.
        fill.shader = LinearGradient(0f, head - 22f, 0f, head + 6f, black(0f), black(0.85f * a), Shader.TileMode.CLAMP)
        c.drawRect(0f, head - 22f, vw, SCREEN_H, fill)
        fill.shader = null
        val ha = a * since
        text.textAlign = Paint.Align.CENTER
        text.textSize = 9f
        alpha(ha * 0.67f)
        c.drawText("${t.step.title.uppercase()}  ·  $n OF $goals", vw / 2, head + 9f, text)
        text.textSize = 12f
        alpha(ha)
        lines.forEachIndexed { i, l -> c.drawText(l, vw / 2, head + 26f + i * 14f, text) }
    }

    private fun black(a: Float) = (a.coerceIn(0f, 1f) * 255).toInt() shl 24

    /** Text opacity; the drop shadow fades with it. */
    private fun alpha(a: Float) {
        val v = (a.coerceIn(0f, 1f) * 255).toInt()
        text.alpha = v
        text.setShadowLayer(2.5f, 0f, 0.8f, Color.argb(v * 0x99 / 255, 0, 0, 0))
    }

    private fun wrap(msg: String, maxW: Float): List<String> {
        val out = ArrayList<String>()
        for (para in msg.split('\n')) {
            var line = ""
            for (word in para.split(' ')) {
                val w = if (line.isEmpty()) word else "$line $word"
                if (text.measureText(w) > maxW && line.isNotEmpty()) { out += line; line = word } else line = w
            }
            out += line
        }
        return out
    }

    companion object {
        private const val SCREEN_H = 272f
    }
}
