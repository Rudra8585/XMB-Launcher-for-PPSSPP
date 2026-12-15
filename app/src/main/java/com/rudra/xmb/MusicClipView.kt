package com.rudra.xmb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Game Media › Music › Choose a File: picks the part of a song kept as the game's music.
 *
 * The song is a bar from 0:00 to its end. A window on it, as long as the clip ([MIN_SECONDS]
 * to [MAX_SECONDS]), marks the part kept; the rest of the bar is greyed out. Only the window
 * moves (dragged, or Left / Right): the play pointer is carried along with it, then slides back to the
 * window's start. Reset puts the pointer at the window's start; Play / Pause plays from the pointer,
 * stopping at the window's end. OK keeps the window's part ([onDone] gets its start and length);
 * Cancel keeps nothing.
 */
@SuppressLint("ViewConstructor")
class MusicClipView(
    ctx: Context,
    font: Typeface,
    /** Plays the song for listening; null if it can't be (it can still be cut). */
    private var player: SongPlayer?,
    private val songName: String,
    /** The song's length, in milliseconds (at least [MIN_SECONDS]). */
    private val durMs: Long,
    private val sfx: (Sfx.Id) -> Unit,
    private val onDone: (startMs: Long, seconds: Int) -> Unit,
    private val onCancel: () -> Unit,
) : View(ctx) {
    /** Plays the song being cut: the phone's MediaPlayer, or the PC's own player. */
    interface SongPlayer {
        /** Plays from [ms] into the song. */
        fun play(ms: Long)
        fun pause()
        /** Where it is playing, in milliseconds. */
        val position: Long
        fun release()
    }

    companion object {
        /** The shortest and longest clip the player can choose. */
        const val MIN_SECONDS = 7
        const val MAX_SECONDS = 20
    }

    private val maxLen = min(MAX_SECONDS.toLong(), durMs / 1000).toInt()
    private var len = maxLen
    private var winStart = 0L

    /** The pointer: where it's drawn, and where it is heading (the window's start, after a move). */
    private var pointer = 0f
    private var pointerTarget = 0f

    private var playing = false
    private var released = false

    /** Rows: 0 the bar, 1 Reset and Play, 2 the clip length, 3 OK and Cancel. */
    private var row = 0
    private var col = 0

    private var dragging = false
    private var dragOffset = 0L
    private var lastFrame = SystemClock.uptimeMillis()

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; color = Color.WHITE }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE }

    // Laid out as the menu is: in PSP units (272 high), scaled to the screen.
    private val u get() = height / 272f
    private val bar = RectF()
    private val buttons = HashMap<String, RectF>()

    init {
        isFocusable = true
    }

    /** The song couldn't be opened for listening (it can still be cut). */
    val canPlay get() = player != null

    private val winEnd get() = winStart + len * 1000L

    // ---------------------------------------------------------------- actions

    private fun play() {
        val p = player ?: return
        if (pointer >= winEnd - 50 || pointer < winStart) pointer = winStart.toFloat()
        try {
            p.play(pointer.toLong())
            playing = true
        } catch (e: Exception) { playing = false }
        invalidate()
    }

    private fun pause() {
        if (!playing) return
        playing = false
        try { player?.pause() } catch (e: Exception) {}
        pointerTarget = pointer
        invalidate()
    }

    private fun reset() {
        pointerTarget = winStart.toFloat()
        if (playing) {
            pointer = pointerTarget
            try { player?.play(winStart) } catch (e: Exception) {}
        }
        invalidate()
    }

    /** Puts the window's start at [ms]; the pointer goes with it, then slides to the start. */
    private fun moveWindow(ms: Long, settle: Boolean) {
        val before = winStart
        winStart = ms.coerceIn(0L, durMs - len * 1000L)
        pointer += (winStart - before).toFloat()
        pointerTarget = if (settle) winStart.toFloat() else pointer
        invalidate()
    }

    private fun setLength(n: Int) {
        val v = n.coerceIn(MIN_SECONDS, maxLen)
        if (v == len) return
        len = v
        moveWindow(winStart, settle = false)
        pointer = pointer.coerceIn(winStart.toFloat(), winEnd.toFloat())
        pointerTarget = pointerTarget.coerceIn(winStart.toFloat(), winEnd.toFloat())
        invalidate()
    }

    private fun finish(ok: Boolean) {
        release()
        if (ok) onDone(winStart, len) else onCancel()
    }

    fun release() {
        if (released) return
        released = true
        playing = false
        try { player?.release() } catch (e: Exception) {}
        player = null
    }


    // ---------------------------------------------------------------- keys

    fun onKey(code: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val fast = event.repeatCount > 4
        when (code) {
            KeyEvent.KEYCODE_DPAD_UP -> if (row > 0) { row--; col = 0; sfx(Sfx.Id.UP) }
            KeyEvent.KEYCODE_DPAD_DOWN -> if (row < 3) { row++; col = 0; sfx(Sfx.Id.DOWN) }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val d = if (code == KeyEvent.KEYCODE_DPAD_LEFT) -1 else 1
                when (row) {
                    0 -> { pause(); moveWindow(winStart + d * (if (fast) 2000L else 500L), settle = true) }
                    2 -> { val before = len; setLength(len + d); if (len != before) sfx(if (d < 0) Sfx.Id.UP else Sfx.Id.DOWN) }
                    else -> { val c = (col + d).coerceIn(0, 1); if (c != col) { col = c; sfx(if (d < 0) Sfx.Id.UP else Sfx.Id.DOWN) } }
                }
            }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                if (event.repeatCount == 0) when (row) {
                    0 -> { sfx(Sfx.Id.OK); if (playing) pause() else play() }
                    1 -> { sfx(Sfx.Id.OK); if (col == 0) reset() else if (playing) pause() else play() }
                    2 -> {}
                    else -> if (col == 0) { sfx(Sfx.Id.OK); finish(true) } else { sfx(Sfx.Id.CANCEL); finish(false) }
                }
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE -> if (event.repeatCount == 0) { sfx(Sfx.Id.CANCEL); finish(false) }
            else -> return true
        }
        invalidate()
        return true
    }

    // ---------------------------------------------------------------- touch

    private fun msAt(x: Float) = ((x - bar.left) / bar.width() * durMs).toLong()

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitBar = RectF(bar).apply { inset(0f, -14f * u) }
                if (hitBar.contains(e.x, e.y)) {
                    pause()
                    row = 0
                    val at = msAt(e.x)
                    // Grabbing the window keeps where it was held; elsewhere on the bar, the window comes to it.
                    dragOffset = if (at in winStart..winEnd) at - winStart else len * 500L
                    dragging = true
                    moveWindow(at - dragOffset, settle = false)
                    return true
                }
                for ((name, r) in buttons) if (r.contains(e.x, e.y)) { press(name); return true }
            }
            MotionEvent.ACTION_MOVE -> if (dragging) moveWindow(msAt(e.x) - dragOffset, settle = false)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) {
                dragging = false
                moveWindow(winStart, settle = true) // and the pointer slides to the start
            }
        }
        return true
    }

    private fun press(name: String) {
        when (name) {
            "reset" -> { row = 1; col = 0; sfx(Sfx.Id.OK); reset() }
            "play" -> { row = 1; col = 1; sfx(Sfx.Id.OK); if (playing) pause() else play() }
            "shorter" -> { row = 2; setLength(len - 1); sfx(Sfx.Id.UP) }
            "longer" -> { row = 2; setLength(len + 1); sfx(Sfx.Id.DOWN) }
            "ok" -> { sfx(Sfx.Id.OK); finish(true) }
            "cancel" -> { sfx(Sfx.Id.CANCEL); finish(false) }
        }
        invalidate()
    }

    // ---------------------------------------------------------------- drawing

    private fun time(ms: Long): String {
        val s = max(0L, ms) / 1000
        return "%d:%02d".format(s / 60, s % 60)
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastFrame).coerceIn(1, 100) / 1000f
        lastFrame = now
        var moving = false
        val p = player
        if (playing && p != null) {
            pointer = try { p.position.toFloat() } catch (e: Exception) { pointer }
            if (pointer >= winEnd) {
                // The end of the clip: stop, and go back to its start.
                pause()
                pointer = winEnd.toFloat()
                pointerTarget = winStart.toFloat()
            }
            if (playing) pointerTarget = pointer
            moving = true
        }
        if (!playing && abs(pointer - pointerTarget) > 1f) {
            // Slides smoothly (about a fifth of a second) to where it's going.
            pointer += (pointerTarget - pointer) * min(1f, dt * 12f)
            if (abs(pointer - pointerTarget) < durMs / 4000f) pointer = pointerTarget
            moving = true
        }

        val w = width.toFloat()
        val u = this.u
        // The menu behind is dimmed, as under the XMB's own dialogs.
        fill.color = Color.BLACK; fill.alpha = 240
        c.drawRect(0f, 0f, w, height.toFloat(), fill)
        fill.color = Color.WHITE; fill.alpha = 200
        c.drawRect(0f, 22f * u, w, 22f * u + max(1f, u * 0.5f), fill)
        c.drawRect(0f, 250f * u, w, 250f * u + max(1f, u * 0.5f), fill)

        text.textAlign = Paint.Align.CENTER
        text.textSize = 14f * u; text.alpha = 255
        c.drawText("Choose the Music Clip", w / 2, 44f * u, text)
        text.textSize = 10f * u; text.alpha = 170
        c.drawText(ellipsize(songName, w - 80f * u), w / 2, 60f * u, text)

        // The bar: the song from 0:00 to its end, greyed out but for the window.
        val left = 40f * u
        bar.set(left, 98f * u, w - left, 112f * u)
        fun x(ms: Float) = bar.left + ms / durMs * bar.width()
        val r = 3f * u
        fill.color = Color.WHITE; fill.alpha = 38
        c.drawRoundRect(bar, r, r, fill)
        val win = RectF(x(winStart.toFloat()), bar.top - 3f * u, x(winEnd.toFloat()), bar.bottom + 3f * u)
        fill.alpha = 115
        c.drawRoundRect(win, r, r, fill)
        stroke.strokeWidth = (if (row == 0) 2f else 1.2f) * u
        stroke.alpha = if (row == 0) 255 else 170
        c.drawRoundRect(win, r, r, stroke)
        // Grips on the window's sides, to show it can be moved.
        fill.alpha = 220
        for (gx in listOf(win.left + 3f * u, win.right - 3f * u)) c.drawRect(gx - 0.6f * u, win.centerY() - 4f * u, gx + 0.6f * u, win.centerY() + 4f * u, fill)

        // The window's times above it; the song's start and end below the bar.
        text.textSize = 9f * u; text.alpha = 230
        c.drawText("${time(winStart)} – ${time(winEnd)}", win.centerX().coerceIn(left + 30f * u, w - left - 30f * u), win.top - 6f * u, text)
        text.alpha = 150
        text.textAlign = Paint.Align.LEFT
        c.drawText("0:00", bar.left, bar.bottom + 16f * u, text)
        text.textAlign = Paint.Align.RIGHT
        c.drawText(time(durMs), bar.right, bar.bottom + 16f * u, text)
        text.textAlign = Paint.Align.CENTER
        text.alpha = 200
        c.drawText(time(pointer.toLong()), w / 2, bar.bottom + 16f * u, text)

        // The pointer: a line through the bar with a small head.
        val px = x(pointer.coerceIn(0f, durMs.toFloat()))
        fill.color = Color.WHITE; fill.alpha = 255
        c.drawRect(px - 0.9f * u, bar.top - 6f * u, px + 0.9f * u, bar.bottom + 6f * u, fill)
        c.drawPath(Path().apply {
            moveTo(px - 4f * u, bar.top - 10f * u); lineTo(px + 4f * u, bar.top - 10f * u); lineTo(px, bar.top - 5f * u); close()
        }, fill)

        buttons.clear()
        // Reset and Play / Pause.
        val bw = 92f * u; val bh = 24f * u; val gap = 14f * u
        val y1 = 142f * u
        button(c, "reset", RectF(w / 2 - gap / 2 - bw, y1, w / 2 - gap / 2, y1 + bh), "Reset", row == 1 && col == 0) { cx, cy -> resetIcon(c, cx, cy) }
        button(c, "play", RectF(w / 2 + gap / 2, y1, w / 2 + gap / 2 + bw, y1 + bh), if (playing) "Pause" else "Play", row == 1 && col == 1) { cx, cy ->
            if (playing) { c.drawRect(cx - 3.5f * u, cy - 4f * u, cx - 1.2f * u, cy + 4f * u, fill); c.drawRect(cx + 1.2f * u, cy - 4f * u, cx + 3.5f * u, cy + 4f * u, fill) }
            else c.drawPath(Path().apply { moveTo(cx - 3f * u, cy - 4.5f * u); lineTo(cx + 4.5f * u, cy); lineTo(cx - 3f * u, cy + 4.5f * u); close() }, fill)
        }

        // The clip's length: 7 seconds up to 20 (or the song's length).
        val y2 = 186f * u
        val lit = row == 2
        text.textSize = 12f * u
        text.alpha = if (lit) 255 else 170
        text.textAlign = Paint.Align.RIGHT
        c.drawText("Clip Length", w / 2 - 22f * u, y2 + 4f * u, text)
        text.textAlign = Paint.Align.CENTER
        val vx = w / 2 + 50f * u
        c.drawText("$len seconds", vx, y2 + 4f * u, text)
        arrow(c, "shorter", vx - 46f * u, y2, -1, lit && len > MIN_SECONDS)
        arrow(c, "longer", vx + 46f * u, y2, 1, lit && len < maxLen)

        // OK and Cancel.
        val y3 = 214f * u
        button(c, "ok", RectF(w / 2 - gap / 2 - bw, y3, w / 2 - gap / 2, y3 + bh), "OK", row == 3 && col == 0, null)
        button(c, "cancel", RectF(w / 2 + gap / 2, y3, w / 2 + gap / 2 + bw, y3 + bh), "Cancel", row == 3 && col == 1, null)

        if (moving || dragging) postInvalidateOnAnimation()
    }

    private fun button(c: Canvas, name: String, r: RectF, label: String, focused: Boolean, icon: ((Float, Float) -> Unit)?) {
        buttons[name] = r
        fill.color = if (focused) 0x55FFFFFF else 0x22FFFFFF
        c.drawRoundRect(r, 4f * u, 4f * u, fill)
        text.textSize = 12f * u
        text.alpha = if (focused) 255 else 190
        text.textAlign = Paint.Align.CENTER
        val tw = text.measureText(label)
        val iconW = if (icon != null) 14f * u else 0f
        val start = r.centerX() - (tw + iconW) / 2
        if (icon != null) {
            fill.color = Color.WHITE; fill.alpha = text.alpha
            icon(start + 5f * u, r.centerY())
        }
        c.drawText(label, start + iconW + tw / 2, r.centerY() + 4.2f * u, text)
    }

    private fun resetIcon(c: Canvas, cx: Float, cy: Float) {
        // A bar and a triangle pointing at it: back to the start.
        c.drawRect(cx - 4f * u, cy - 4.5f * u, cx - 2.4f * u, cy + 4.5f * u, fill)
        c.drawPath(Path().apply { moveTo(cx + 4.5f * u, cy - 4.5f * u); lineTo(cx - 2f * u, cy); lineTo(cx + 4.5f * u, cy + 4.5f * u); close() }, fill)
    }

    private fun arrow(c: Canvas, name: String, cx: Float, cy: Float, dir: Int, on: Boolean) {
        buttons[name] = RectF(cx - 12f * u, cy - 12f * u, cx + 12f * u, cy + 12f * u)
        fill.color = Color.WHITE
        fill.alpha = if (on) 255 else 70
        c.drawPath(Path().apply {
            moveTo(cx - dir * 3f * u, cy - 5f * u); lineTo(cx + dir * 4f * u, cy); lineTo(cx - dir * 3f * u, cy + 5f * u); close()
        }, fill)
    }

    private fun ellipsize(s: String, maxW: Float): String {
        if (text.measureText(s) <= maxW) return s
        var t = s
        while (t.length > 1 && text.measureText("$t…") > maxW) t = t.dropLast(1)
        return "$t…"
    }
}
