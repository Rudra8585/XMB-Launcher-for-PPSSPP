package com.rudra.xmb.desktop

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.KeyEvent
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import javax.swing.filechooser.FileSystemView
import kotlin.math.max
import kotlin.math.min

/**
 * Photo, Music and Video on the PC, as the PSP lists a Memory Stick's: Internal Storage (the player's
 * Pictures, Music and Videos folders) and each SD card or USB drive plugged in, each with its folders of
 * files. Photos and videos open over the menu; music plays while the menu stays up.
 */
object PcMedia {
    enum class Kind(val noun: String, val plural: String, val exts: Set<String>, val home: List<String>) {
        PHOTO("photo", "photos", setOf("jpg", "jpeg", "png", "bmp", "gif"), listOf("Pictures")),
        MUSIC("track", "tracks", setOf("mp3", "m4a", "aac", "wma", "flac", "ogg", "opus", "wav"), listOf("Music")),
        VIDEO("video", "videos", setOf("mp4", "m4v", "mkv", "avi", "wmv", "mov", "webm", "mpg", "mpeg", "ts", "3gp"), listOf("Videos")),
    }

    /** A storage: the folders a kind's files are looked for in. */
    class Volume(val label: String, val removable: Boolean, val root: File?) {
        fun roots(kind: Kind): List<File> = if (root != null) listOf(root) else {
            val home = File(System.getProperty("user.home"))
            val oneDrive = System.getenv("OneDrive")?.let(::File)
            kind.home.flatMap { listOfNotNull(File(home, it), oneDrive?.let { d -> File(d, it) }) }.filter { it.isDirectory }.distinctBy { it.canonicalPath }
        }
        override fun equals(other: Any?) = other is Volume && other.label == label && other.root == root
        override fun hashCode() = label.hashCode() * 31 + (root?.hashCode() ?: 0)
    }

    class Entry(val file: File, val title: String, val date: Long)
    class Folder(val name: String, val files: List<Entry>)

    /** Internal Storage, then each removable drive ("SD Card", "USB Storage", numbered when there are more). */
    fun volumes(): List<Volume> {
        val out = arrayListOf(Volume("Internal Storage", false, null))
        val fsv = FileSystemView.getFileSystemView()
        val counts = HashMap<String, Int>()
        val system = System.getenv("SystemDrive")?.uppercase()
        for (r in File.listRoots()) {
            if (system != null && r.path.uppercase().startsWith(system)) continue
            val desc = try { fsv.getSystemTypeDescription(r) ?: "" } catch (e: Exception) { "" }
            val d = desc.lowercase()
            val base = when {
                "usb" in d -> "USB Storage"
                "removable" in d || "sd" in d -> "SD Card"
                else -> continue
            }
            if (!r.canRead()) continue
            val n = (counts[base] ?: 0) + 1
            counts[base] = n
            out += Volume(if (n == 1) base else "$base $n", true, r)
        }
        return out
    }

    private val skip = setOf("\$recycle.bin", "system volume information", "appdata", "windows", "program files", "program files (x86)", "programdata")

    /** [v]'s folders holding [kind] files, by name; photos and videos newest first, music by name. Blocking. */
    fun folders(v: Volume, kind: Kind): List<Folder> {
        val groups = LinkedHashMap<String, Pair<String, ArrayList<Entry>>>()
        for (root in v.roots(kind)) {
            root.walkTopDown().maxDepth(if (v.removable) 6 else 8)
                .onEnter { d -> d == root || (!d.isHidden && d.name.lowercase() !in skip && !d.name.startsWith(".")) }
                .filter { it.isFile && it.extension.lowercase() in kind.exts }
                .take(20000)
                .forEach { f ->
                    val dir = f.parentFile
                    val name = if (dir == root && !v.removable) root.name else dir.name.ifEmpty { v.label }
                    groups.getOrPut(dir.path) { name to ArrayList() }.second += Entry(f, f.nameWithoutExtension, f.lastModified())
                }
        }
        return groups.values.map { (name, files) ->
            Folder(name, if (kind == Kind.MUSIC) files.sortedBy { it.title.lowercase() } else files.sortedByDescending { it.date })
        }.sortedBy { it.name.lowercase() }
    }

    // ------------------------------------------------------------------ thumbnails

    private val thumbs = object : LinkedHashMap<File, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<File, Bitmap>?) = size > 300
    }
    private val asked = ConcurrentHashMap.newKeySet<File>()
    private val none = ConcurrentHashMap.newKeySet<File>()
    private val loader = Executors.newFixedThreadPool(2) { Thread(it, "thumbs").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    /** Called (on any thread) when a thumbnail has come in. */
    @Volatile var onThumb: (() -> Unit)? = null

    fun thumb(e: Entry, kind: Kind): Bitmap? {
        synchronized(thumbs) { thumbs[e.file]?.let { return it } }
        if (e.file in none || !asked.add(e.file)) return null
        loader.execute {
            val img = try {
                if (kind == Kind.VIDEO) VideoStream.firstFrame(e.file) else ImageIO.read(e.file)
            } catch (t: Throwable) { null }
            val b = img?.let { scaled(it, 320, 180) }
            asked.remove(e.file)
            if (b == null) none += e.file else { synchronized(thumbs) { thumbs[e.file] = b }; onThumb?.invoke() }
        }
        return null
    }

    private fun scaled(src: BufferedImage, maxW: Int, maxH: Int): Bitmap {
        val k = min(1.0, max(maxW.toDouble() / src.width, maxH.toDouble() / src.height))
        val w = (src.width * k).toInt().coerceAtLeast(1); val h = (src.height * k).toInt().coerceAtLeast(1)
        val out = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE)
        val g = out.createGraphics()
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(src.getScaledInstance(w, h, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null)
        g.dispose()
        return Bitmap(out)
    }

    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}

/** Something drawn over the whole menu that takes the keys: a photo or a video. */
interface PcOverlay {
    fun draw(c: Canvas, w: Int, h: Int)
    fun key(code: Int)
    /** It is still changing (fading, playing): draw again soon. */
    val busy: Boolean
    fun close()
}

private fun isOk(code: Int) = code == KeyEvent.KEYCODE_BUTTON_A || code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER
private fun isBack(code: Int) = code == KeyEvent.KEYCODE_BUTTON_B || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BACK

private fun outlined(c: Canvas, s: String, x: Float, y: Float, p: Paint, a: Float) {
    val col = p.color
    p.color = Color.argb((a * 150).toInt(), 0, 0, 0)
    c.drawText(s, x + 1.5f, y + 1.5f, p)
    p.color = Color.argb((a * 255).toInt(), 255, 255, 255)
    c.drawText(s, x, y, p)
    p.color = col
}

/** A photo filling the screen: ← and → (L and R) go through the folder, ✕ shows its name, ○ goes back. */
class PcPhotoView(private val font: Typeface, private val files: List<PcMedia.Entry>, start: Int,
                  private val sfx: (com.rudra.xmb.Sfx.Id) -> Unit, private val repaint: () -> Unit, private val onClosed: () -> Unit) : PcOverlay {
    private var index = start.coerceIn(0, files.size - 1)
    @Volatile private var shown: Bitmap? = null
    @Volatile private var failed = false
    private var shownAt = System.nanoTime()
    private var opened = System.nanoTime()
    private var closingAt = 0L
    private var caption = true
    private var asked = 0
    private val decoder = Executors.newSingleThreadExecutor { Thread(it, "photo").apply { isDaemon = true } }
    private val paint = Paint().apply { isFilterBitmap = true }
    private val text = Paint().apply { typeface = font; isAntiAlias = true }

    init { load() }

    private fun load() {
        val n = ++asked
        val f = files[index].file
        decoder.execute {
            val img = try { ImageIO.read(f) } catch (e: Throwable) { null }
            if (n != asked) return@execute
            shown = img?.let { Bitmap.of(it) }
            failed = img == null
            shownAt = System.nanoTime()
            repaint()
        }
    }

    private fun step(d: Int) {
        if (files.size < 2) return
        index = (index + d + files.size) % files.size
        sfx(com.rudra.xmb.Sfx.Id.UP)
        load()
    }

    override val busy get() = System.nanoTime() - shownAt < 400_000_000 || System.nanoTime() - opened < 400_000_000 || closingAt != 0L

    override fun draw(c: Canvas, w: Int, h: Int) {
        val now = System.nanoTime()
        val inA = ((now - opened) / 220e6f).coerceIn(0f, 1f)
        val outA = if (closingAt == 0L) 1f else 1f - ((now - closingAt) / 200e6f).coerceIn(0f, 1f)
        val a = inA * outA
        if (closingAt != 0L && outA <= 0f) { onClosed(); return }
        paint.color = Color.argb((a * 255).toInt(), 0, 0, 0)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        val s = h / 272f
        shown?.let { b ->
            val k = min(w.toFloat() / b.width, h.toFloat() / b.height)
            val bw = b.width * k; val bh = b.height * k
            paint.alpha = (a * ((now - shownAt) / 200e6f).coerceIn(0f, 1f) * 255).toInt()
            c.drawBitmap(b, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), paint)
        }
        text.textSize = 12f * s
        if (failed) { text.textAlign = Paint.Align.CENTER; outlined(c, "This photo can't be shown.", w / 2f, h / 2f, text, a) }
        if (caption) {
            text.textAlign = Paint.Align.LEFT; outlined(c, files[index].file.name, 14f * s, 22f * s, text, a)
            text.textAlign = Paint.Align.RIGHT; outlined(c, "${index + 1} / ${files.size}", w - 14f * s, 22f * s, text, a)
        }
    }

    override fun key(code: Int) {
        when {
            isBack(code) -> { sfx(com.rudra.xmb.Sfx.Id.CANCEL); close() }
            code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_BUTTON_L1 -> step(-1)
            code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_BUTTON_R1 -> step(1)
            isOk(code) -> caption = !caption
        }
        repaint()
    }

    override fun close() {
        if (closingAt == 0L) closingAt = System.nanoTime()
        decoder.shutdownNow()
        repaint()
    }
}

/**
 * A video filling the screen, its sound by Windows: ✕ pauses and plays, ← and → jump 10 seconds, L and
 * R go to the folder's other videos, ○ goes back. Pictures keep time with the sound.
 */
class PcVideoView(private val font: Typeface, private val files: List<PcMedia.Entry>, start: Int, private val volume: () -> Float,
                  private val sfx: (com.rudra.xmb.Sfx.Id) -> Unit, private val repaint: () -> Unit, private val onClosed: () -> Unit) : PcOverlay {
    private var index = start.coerceIn(0, files.size - 1)
    private class Run(val file: File, val from: Long) {
        @Volatile var stop = false
        @Volatile var paused = false
        @Volatile var frame: Bitmap? = null
        @Volatile var frameMs = 0L
        @Volatile var ended = false
        @Volatile var failed = false
        @Volatile var audioMs = -1L
        @Volatile var duration = 0L
        val wallStart = System.nanoTime()
        @Volatile var pausedNs = 0L
        @Volatile var pausedAt = 0L
        /** Where the video is now, in ms: by the sound when there is any, otherwise by the clock. */
        fun clock(): Long = if (audioMs >= 0) from + audioMs else {
            val p = if (paused) System.nanoTime() - pausedAt else 0L
            from + (System.nanoTime() - wallStart - pausedNs - p) / 1_000_000
        }
    }
    @Volatile private var run: Run? = null
    private var opened = System.nanoTime()
    private var closingAt = 0L
    private var barUntil = 0L
    private val paint = Paint().apply { isFilterBitmap = true }
    private val text = Paint().apply { typeface = font; isAntiAlias = true }

    init { play(index, 0) }

    private fun play(i: Int, from: Long) {
        run?.stop = true
        index = i
        val r = Run(files[i].file, from)
        run = r
        barUntil = System.nanoTime() + 3_000_000_000L
        Thread({ videoLoop(r) }, "video").apply { isDaemon = true; start() }
        Thread({ audioLoop(r) }, "video-sound").apply { isDaemon = true; start() }
    }

    private fun videoLoop(r: Run) {
        val s = VideoStream.open(r.file) ?: run { r.failed = true; repaint(); return }
        s.use {
            r.duration = s.duration
            if (r.from > 0) s.seek(r.from)
            while (!r.stop) {
                val f = s.next(r.from) ?: break
                while (!r.stop && (r.paused || r.clock() < f.ms - 4)) Thread.sleep(3)
                if (r.stop) break
                r.frame = Bitmap(f.image)
                r.frameMs = f.ms
                if (f.ms > r.duration && r.duration > 0) r.duration = f.ms
                repaint()
            }
        }
        if (!r.stop) { r.ended = true; repaint() }
    }

    private fun audioLoop(r: Run) {
        val a = AudioFile.open(r.file) ?: return
        var line: SourceDataLine? = null
        try {
            a.use {
                val fmt = a.format
                val l = AudioSystem.getSourceDataLine(fmt).apply { open(fmt, (fmt.frameRate * fmt.frameSize / 5).toInt()); start() }
                line = l
                val bytesPerMs = fmt.frameRate * fmt.frameSize / 1000f
                val sought = r.from > 0 && a.seek(r.from)
                var skip = if (sought) -1L else (r.from * bytesPerMs).toLong() / fmt.frameSize * fmt.frameSize
                r.audioMs = 0
                while (!r.stop) {
                    val pcm = a.read() ?: break
                    if (skip < 0) skip = ((r.from - a.stampMs).coerceAtLeast(0) * bytesPerMs).toLong() / fmt.frameSize * fmt.frameSize
                    var off = 0
                    if (skip > 0) { val n = min(skip, pcm.size.toLong()).toInt(); skip -= n; off = n; if (off >= pcm.size) continue }
                    val g = volume().coerceIn(0f, 1f)
                    if (g < 0.999f) { var i = off; while (i + 1 < pcm.size) { val v = (((pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)) * g).toInt(); pcm[i] = v.toByte(); pcm[i + 1] = (v shr 8).toByte(); i += 2 } }
                    while (off < pcm.size && !r.stop) {
                        while (r.paused && !r.stop) { if (l.isRunning) l.stop(); Thread.sleep(5) }
                        if (!l.isRunning) l.start()
                        val n = min(pcm.size - off, (fmt.frameRate / 50).toInt() * fmt.frameSize)
                        l.write(pcm, off, n)
                        off += n
                        r.audioMs = l.microsecondPosition / 1000
                    }
                }
                if (!r.stop) l.drain()
            }
        } catch (e: Exception) {
        } finally {
            line?.let { it.stop(); it.flush(); it.close() }
            if (!r.stop) r.audioMs = -1 // the sound has ended: the pictures go on by the clock
        }
    }

    override val busy get() = true

    override fun draw(c: Canvas, w: Int, h: Int) {
        val now = System.nanoTime()
        val r = run
        if (r != null && r.ended && closingAt == 0L) { if (index + 1 < files.size) play(index + 1, 0) else close() }
        val inA = ((now - opened) / 220e6f).coerceIn(0f, 1f)
        val outA = if (closingAt == 0L) 1f else 1f - ((now - closingAt) / 200e6f).coerceIn(0f, 1f)
        val a = inA * outA
        if (closingAt != 0L && outA <= 0f) { onClosed(); return }
        paint.color = Color.argb((a * 255).toInt(), 0, 0, 0)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        val s = h / 272f
        r?.frame?.let { b ->
            val k = min(w.toFloat() / b.width, h.toFloat() / b.height)
            val bw = b.width * k; val bh = b.height * k
            paint.alpha = (a * 255).toInt()
            c.drawBitmap(b, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), paint)
        }
        text.textSize = 12f * s
        if (r?.failed == true) { text.textAlign = Paint.Align.CENTER; outlined(c, "This video can't be played.", w / 2f, h / 2f, text, a); return }
        val paused = r?.paused == true
        val ba = a * (if (paused) 1f else ((barUntil - now) / 400e6f).coerceIn(0f, 1f))
        if (ba > 0f && r != null) {
            paint.color = Color.argb((ba * 110).toInt(), 0, 0, 0)
            c.drawRect(0f, h - 46f * s, w.toFloat(), h.toFloat(), paint)
            text.textAlign = Paint.Align.LEFT
            val y = h - 24f * s
            paint.color = Color.argb((ba * 255).toInt(), 255, 255, 255)
            if (paused) {
                c.drawRect(16f * s, y - 9f * s, 19f * s, y, paint)
                c.drawRect(21f * s, y - 9f * s, 24f * s, y, paint)
            }
            outlined(c, files[index].title, (if (paused) 32f else 16f) * s, y, text, ba)
            text.textAlign = Paint.Align.RIGHT
            val dur = r.duration
            val at = maxOf(r.frameMs, r.from)
            outlined(c, PcMedia.clock(at) + if (dur > 0) " / " + PcMedia.clock(dur) else "", w - 16f * s, y, text, ba)
            if (dur > 0) {
                val x0 = 16f * s; val x1 = w - 16f * s; val ly = h - 13f * s
                paint.color = Color.argb((ba * 90).toInt(), 255, 255, 255)
                c.drawRect(x0, ly, x1, ly + 1.6f * s, paint)
                paint.color = Color.argb((ba * 255).toInt(), 255, 255, 255)
                c.drawRect(x0, ly, x0 + (x1 - x0) * (at.toFloat() / dur).coerceIn(0f, 1f), ly + 1.6f * s, paint)
            }
        }
    }

    private fun jump(ms: Long) {
        val r = run ?: return
        val to = (maxOf(r.frameMs, r.from) + ms).coerceAtLeast(0)
        val last = r.frame
        play(index, if (r.duration > 0) to.coerceAtMost((r.duration - 1000).coerceAtLeast(0)) else to)
        run?.let { if (it.frame == null) it.frame = last } // the old picture stays up until the new one is in
    }

    override fun key(code: Int) {
        val r = run
        when {
            isBack(code) -> { sfx(com.rudra.xmb.Sfx.Id.CANCEL); close() }
            isOk(code) && r != null -> {
                if (r.paused) { r.pausedNs += System.nanoTime() - r.pausedAt; r.paused = false } else { r.pausedAt = System.nanoTime(); r.paused = true }
                sfx(com.rudra.xmb.Sfx.Id.OK)
            }
            code == KeyEvent.KEYCODE_DPAD_LEFT -> jump(-10_000)
            code == KeyEvent.KEYCODE_DPAD_RIGHT -> jump(10_000)
            code == KeyEvent.KEYCODE_BUTTON_L1 -> if (index > 0) { sfx(com.rudra.xmb.Sfx.Id.UP); play(index - 1, 0) }
            code == KeyEvent.KEYCODE_BUTTON_R1 -> if (index + 1 < files.size) { sfx(com.rudra.xmb.Sfx.Id.UP); play(index + 1, 0) }
        }
        barUntil = System.nanoTime() + 3_000_000_000L
        repaint()
    }

    override fun close() {
        run?.stop = true
        if (closingAt == 0L) closingAt = System.nanoTime()
        repaint()
    }
}

/** Music › a track: plays the folder's tracks in order from it, while the menu stays up. */
class PcTracks(private val volume: () -> Float, private val onChange: () -> Unit) {
    private class Session { @Volatile var stop = false; @Volatile var paused = false; @Volatile var posMs = 0L; @Volatile var durMs = 0L }
    @Volatile private var session: Session? = null
    var queue: List<PcMedia.Entry> = emptyList(); private set
    @Volatile var index = -1; private set

    val active get() = session != null
    val paused get() = session?.paused == true
    val current: PcMedia.Entry? get() = if (session != null) queue.getOrNull(index) else null
    fun position(): Pair<Long, Long> = session?.let { it.posMs to it.durMs } ?: (0L to 0L)

    fun play(list: List<PcMedia.Entry>, i: Int) {
        session?.stop = true
        queue = list; index = i
        val s = Session()
        session = s
        Thread({ run(s, list[i].file) }, "tracks").apply { isDaemon = true; start() }
        onChange()
    }

    fun toggle() { session?.let { it.paused = !it.paused; onChange() } }

    fun stop() { session?.stop = true; session = null; index = -1; onChange() }

    private fun run(s: Session, f: File) {
        var line: SourceDataLine? = null
        var ok = false
        try {
            AudioFile.open(f)?.use { a ->
                val fmt = a.format
                val l = AudioSystem.getSourceDataLine(fmt).apply { open(fmt, (fmt.frameRate * fmt.frameSize / 5).toInt()); start() }
                line = l
                val piece = (fmt.frameRate / 50).toInt() * fmt.frameSize
                while (!s.stop) {
                    val pcm = a.read() ?: break
                    val g = volume().coerceIn(0f, 1f)
                    if (g < 0.999f) { var i = 0; while (i + 1 < pcm.size) { val v = (((pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)) * g).toInt(); pcm[i] = v.toByte(); pcm[i + 1] = (v shr 8).toByte(); i += 2 } }
                    var off = 0
                    while (off < pcm.size && !s.stop) {
                        while (s.paused && !s.stop) { if (l.isRunning) l.stop(); Thread.sleep(10) }
                        if (!l.isRunning) l.start()
                        val n = min(piece, pcm.size - off)
                        l.write(pcm, off, n); off += n
                        s.posMs = l.microsecondPosition / 1000
                    }
                }
                if (!s.stop) l.drain()
                ok = true
            }
        } catch (e: Exception) {
        } finally {
            line?.let { it.stop(); it.flush(); it.close() }
        }
        if (s.stop || session !== s) return
        javax.swing.SwingUtilities.invokeLater {
            if (session !== s) return@invokeLater
            if (index + 1 < queue.size) play(queue, index + 1) else stop()
        }
        if (!ok) Thread.sleep(50)
    }
}
