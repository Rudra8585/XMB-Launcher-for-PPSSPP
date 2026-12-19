package com.rudra.xmb

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.VideoView
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Something shown over the whole menu (a photo, a video) that takes the keys while it's up. */
interface MediaOverlay {
    fun onKey(code: Int, event: KeyEvent): Boolean
    fun close()
}

private fun isOk(code: Int) = code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_DPAD_CENTER ||
    code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_SPACE
private fun isBack(code: Int) = code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE
private fun isPrev(code: Int) = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_BUTTON_L1
private fun isNext(code: Int) = code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_BUTTON_R1

/**
 * A photo filling the screen, as the PSP shows one: ← and → (or L and R, or a tap at either side, or a
 * swipe) go through the folder, ✕ shows or hides its name, ○ goes back to the list.
 */
@SuppressLint("ViewConstructor")
class PhotoViewer(
    ctx: Context, font: Typeface, private val files: List<Media.Entry>, start: Int,
    private val sfx: (Sfx.Id) -> Unit, private val onClosed: () -> Unit,
) : View(ctx), MediaOverlay {
    private var index = start.coerceIn(0, files.size - 1)
    private var shown: Bitmap? = null
    private var leaving: Bitmap? = null
    private var shownAt = 0L
    private var captionUntil = 0L
    private var captionOn = true
    private var closing = false
    private var failed = false
    private val decoder = Executors.newSingleThreadExecutor { Thread(it, "photo").apply { isDaemon = true } }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; color = Color.WHITE; setShadowLayer(4f, 0f, 1f, 0xC0000000.toInt()) }
    private var asked = 0

    init {
        setBackgroundColor(Color.BLACK)
        alpha = 0f
        animate().alpha(1f).setDuration(220).start()
        isFocusable = true
        load()
    }

    private fun load() {
        val f = files[index]
        val n = ++asked
        val dm = resources.displayMetrics
        val max = max(dm.widthPixels, dm.heightPixels)
        decoder.execute {
            val b = decode(f, max)
            post {
                if (n != asked) return@post
                leaving = shown
                shown = b
                failed = b == null
                shownAt = SystemClock.uptimeMillis()
                captionUntil = shownAt + 2500
                invalidate()
            }
        }
    }

    private fun decode(f: Media.Entry, max: Int): Bitmap? = try {
        val cr = context.contentResolver
        if (Build.VERSION.SDK_INT >= 28) {
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(cr, f.uri)) { dec, info, _ ->
                val w = info.size.width; val h = info.size.height
                val k = min(1f, max.toFloat() / max(w, h))
                if (k < 1f) dec.setTargetSize((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1))
            }
        } else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(f.uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (max(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2
            val b = cr.openInputStream(f.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            // Before Android 9 the picture comes as stored: turned as its camera says.
            val turn = try {
                cr.openInputStream(f.uri)?.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } ?: 1
            } catch (e: Exception) { 1 }
            val deg = when (turn) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
            if (b != null && deg != 0f) Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg) }, true) else b
        }
    } catch (e: Throwable) { null }

    private fun step(d: Int) {
        if (files.size < 2) return
        index = (index + d + files.size) % files.size
        sfx(Sfx.Id.UP)
        load()
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val f = ((now - shownAt) / 200f).coerceIn(0f, 1f)
        leaving?.let { if (f < 1f) drawFit(c, it, 1f - f) }
        shown?.let { drawFit(c, it, f) }
        if (f < 1f) postInvalidateOnAnimation() else leaving = null
        val s = height / 272f
        if (failed) {
            text.textAlign = Paint.Align.CENTER; text.textSize = 13f * s; text.alpha = 255
            c.drawText("This photo can't be shown.", width / 2f, height / 2f, text)
        }
        // Its name and place in the folder, for a moment after it comes up (or while ✕ keeps them up).
        val ca = if (captionOn) 1f else ((captionUntil - now) / 400f).coerceIn(0f, 1f)
        if (ca > 0f) {
            text.textAlign = Paint.Align.LEFT; text.textSize = 12f * s; text.alpha = (ca * 255).toInt()
            c.drawText(files[index].name, 14f * s, 22f * s, text)
            text.textAlign = Paint.Align.RIGHT
            c.drawText("${index + 1} / ${files.size}", width - 14f * s, 22f * s, text)
            if (!captionOn) postInvalidateOnAnimation()
        }
    }

    private fun drawFit(c: Canvas, b: Bitmap, a: Float) {
        val k = min(width.toFloat() / b.width, height.toFloat() / b.height)
        val w = b.width * k; val h = b.height * k
        paint.alpha = (a * 255).toInt()
        c.drawBitmap(b, null, RectF((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2), paint)
    }

    override fun onKey(code: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when {
            isBack(code) -> { sfx(Sfx.Id.CANCEL); close() }
            isPrev(code) -> step(-1)
            isNext(code) -> step(1)
            isOk(code) -> { captionOn = !captionOn; captionUntil = SystemClock.uptimeMillis() + 400; invalidate() }
        }
        return true
    }

    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                when {
                    abs(dx) > width / 8f && abs(dx) > abs(e.y - downY) -> step(if (dx < 0) 1 else -1)
                    abs(dx) < 20 && e.x < width / 4f -> step(-1)
                    abs(dx) < 20 && e.x > width * 3 / 4f -> step(1)
                    abs(dx) < 20 -> { captionOn = !captionOn; captionUntil = SystemClock.uptimeMillis() + 400; invalidate() }
                }
            }
        }
        return true
    }

    override fun close() {
        if (closing) return
        closing = true
        decoder.shutdownNow()
        animate().alpha(0f).setDuration(200).withEndAction { onClosed() }.start()
    }
}

/**
 * A video filling the screen: ✕ pauses and plays it, ← and → jump back and on 10 seconds, L and R go
 * to the folder's other videos, ○ goes back to the list. Its name, time and a bar show for a moment
 * after each press, and all the while it's paused.
 */
@SuppressLint("ViewConstructor")
class VideoPlayerView(
    ctx: Context, font: Typeface, private val files: List<Media.Entry>, start: Int,
    private val sfx: (Sfx.Id) -> Unit, private val onClosed: () -> Unit,
) : FrameLayout(ctx), MediaOverlay {
    private var index = start.coerceIn(0, files.size - 1)
    private val video = VideoView(ctx)
    private var closing = false
    private var barUntil = 0L
    private var error = false

    private val bar = object : View(ctx) {
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = font; color = Color.WHITE; setShadowLayer(4f, 0f, 1f, 0xC0000000.toInt()) }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val s = height / 272f
            val now = SystemClock.uptimeMillis()
            if (error) {
                text.textAlign = Paint.Align.CENTER; text.textSize = 13f * s; text.alpha = 255
                c.drawText("This video can't be played.", width / 2f, height / 2f, text)
                return
            }
            val paused = !video.isPlaying
            val a = if (paused) 1f else ((barUntil - now) / 400f).coerceIn(0f, 1f)
            if (a > 0f) {
                val pos = video.currentPosition.toLong()
                val dur = video.duration.toLong().coerceAtLeast(0)
                fill.color = Color.BLACK; fill.alpha = (a * 110).toInt()
                c.drawRect(0f, height - 46f * s, width.toFloat(), height.toFloat(), fill)
                text.textSize = 12f * s; text.alpha = (a * 255).toInt()
                text.textAlign = Paint.Align.LEFT
                c.drawText((if (paused) "❚❚  " else "▶  ") + files[index].title, 16f * s, height - 26f * s, text)
                text.textAlign = Paint.Align.RIGHT
                c.drawText("${Media.clock(pos)} / ${Media.clock(dur)}", width - 16f * s, height - 26f * s, text)
                val x0 = 16f * s; val x1 = width - 16f * s; val y = height - 15f * s
                fill.color = Color.WHITE; fill.alpha = (a * 70).toInt()
                c.drawRect(x0, y, x1, y + 2f * s, fill)
                fill.alpha = (a * 230).toInt()
                if (dur > 0) c.drawRect(x0, y, x0 + (x1 - x0) * (pos.toFloat() / dur).coerceIn(0f, 1f), y + 2f * s, fill)
            }
            if (a > 0f || paused) postInvalidateDelayed(100)
        }
    }

    init {
        setBackgroundColor(Color.BLACK)
        addView(video, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        video.setOnPreparedListener { it.setOnSeekCompleteListener { bar.invalidate() }; video.start(); showBar() }
        video.setOnCompletionListener { if (index + 1 < files.size) play(index + 1) else close() }
        video.setOnErrorListener { _, _, _ -> error = true; bar.invalidate(); true }
        alpha = 0f
        animate().alpha(1f).setDuration(220).start()
        play(index)
    }

    private fun play(i: Int) {
        index = i
        error = false
        video.setVideoURI(files[i].uri)
        showBar()
    }

    private fun showBar() {
        barUntil = SystemClock.uptimeMillis() + 3000
        bar.invalidate()
    }

    private fun toggle() {
        if (error) return
        if (video.isPlaying) video.pause() else video.start()
        sfx(Sfx.Id.OK)
        showBar()
    }

    private fun seek(ms: Int) {
        if (error) return
        val d = video.duration
        video.seekTo((video.currentPosition + ms).coerceIn(0, if (d > 0) d - 500 else 0))
        showBar()
    }

    override fun onKey(code: Int, event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return true
        when {
            isBack(code) -> { sfx(Sfx.Id.CANCEL); close() }
            code == KeyEvent.KEYCODE_DPAD_LEFT -> seek(-10_000)
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> seek(10_000)
            code == KeyEvent.KEYCODE_BUTTON_L1 -> if (index > 0) { sfx(Sfx.Id.UP); play(index - 1) }
            code == KeyEvent.KEYCODE_BUTTON_R1 -> if (index + 1 < files.size) { sfx(Sfx.Id.UP); play(index + 1) }
            isOk(code) || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> toggle()
            else -> showBar()
        }
        return true
    }

    private var downX = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> downX = e.x
            MotionEvent.ACTION_UP -> {
                val dx = e.x - downX
                when {
                    abs(dx) > width / 8f -> seek(if (dx < 0) -10_000 else 10_000)
                    barUntil > SystemClock.uptimeMillis() || !video.isPlaying -> toggle()
                    else -> showBar()
                }
            }
        }
        return true
    }

    override fun onInterceptTouchEvent(ev: MotionEvent) = true

    /** Leaves the video paused (the app is going to the background). */
    fun pause() { if (video.isPlaying) video.pause(); bar.invalidate() }

    override fun close() {
        if (closing) return
        closing = true
        video.stopPlayback()
        animate().alpha(0f).setDuration(200).withEndAction { onClosed() }.start()
    }
}

/**
 * The Music menu's player: plays a folder's tracks in order from the chosen one, while the menu stays
 * up (as on the PSP). [onChange] is called whenever what plays changes.
 */
class MusicPlayer(private val ctx: Context, private val onChange: () -> Unit) {
    private var player: MediaPlayer? = null
    var queue: List<Media.Entry> = emptyList(); private set
    var index = -1; private set
    var paused = false; private set

    val current: Media.Entry? get() = queue.getOrNull(index)?.takeIf { player != null }
    val active get() = player != null

    fun play(list: List<Media.Entry>, i: Int) {
        release()
        queue = list
        index = i
        paused = false
        val f = list.getOrNull(i) ?: return
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            setOnPreparedListener { if (!paused) it.start() }
            setOnCompletionListener { next() }
            setOnErrorListener { _, _, _ -> next(); true }
            try { setDataSource(ctx, f.uri); prepareAsync() } catch (e: Exception) { next(); return }
        }
        onChange()
    }

    fun toggle() {
        val p = player ?: return
        paused = !paused
        try { if (paused) p.pause() else p.start() } catch (e: Exception) {}
        onChange()
    }

    private fun next() {
        if (index + 1 < queue.size) play(queue, index + 1) else stop()
    }

    fun stop() {
        release()
        index = -1
        onChange()
    }

    /** Where the current track is, and how long it is, in ms (0 while it loads). */
    fun position(): Pair<Long, Long> = try {
        player?.let { it.currentPosition.toLong() to it.duration.toLong().coerceAtLeast(0) } ?: (0L to 0L)
    } catch (e: Exception) { 0L to 0L }

    private fun release() {
        player?.let { try { it.release() } catch (e: Exception) {} }
        player = null
    }
}
