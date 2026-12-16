package com.rudra.xmb.desktop

import com.rudra.xmb.Console
import com.rudra.xmb.Game
import com.rudra.xmb.MusicClipView
import com.rudra.xmb.Sgdb
import java.io.ByteArrayInputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.Properties
import java.util.concurrent.Executors
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.max
import kotlin.math.min

/**
 * Game Media, as on the phone: each game's own icon, backdrop and music, kept in
 * %APPDATA%\XMB Launcher\media\<game>. They are the player's choice (△ › Game Media), or pictures found
 * online for games that have none of their own: SteamGridDB (with the player's key), then libretro's
 * thumbnails. Each source is asked once per game and kind, so a game nobody has art for isn't asked
 * about again every scan.
 */
object GameMedia {
    const val ICON = "icon"
    const val BACKDROP = "backdrop"
    const val MUSIC = "music"

    private const val SGDB = "sgdb"
    private const val LIBRETRO = "libretro"
    const val MANUAL = "manual"

    private val root = File(Config.dir, "media")
    private val net = Executors.newSingleThreadExecutor { Thread(it, "media").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    @Volatile private var fetchGeneration = 0

    fun dir(g: Game) = File(root, Library.sha1(g.id).take(16))

    fun file(dir: File, kind: String): File? =
        dir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith("$kind.") && !it.name.endsWith(".tmp") }

    /** [g] with its Game Media in place of (or in addition to) what the scan found. */
    fun apply(g: Game): Game {
        val base = g.origin ?: g
        if (base.save != null) return base
        val d = dir(base)
        if (!d.isDirectory) return base
        val icon = file(d, ICON)
        val back = file(d, BACKDROP)
        val music = file(d, MUSIC)
        if (icon == null && back == null && music == null) return base
        return base.withMedia(icon ?: base.icon0, back ?: base.pic1, music)
    }

    /** Where each of the game's kinds came from: "manual", "sgdb", "libretro", or null (none, or its own). */
    fun source(g: Game, kind: String): String? = Meta(dir(g.origin ?: g)).source(kind)

    // ---------------------------------------------------------------- the player's choices

    /** Uses picture [f] as [g]'s [kind]. False if it isn't a picture Java can read. */
    fun choosePicture(g: Game, kind: String, f: File): Boolean {
        val ok = try { ImageIO.read(f) != null } catch (e: Exception) { false }
        if (!ok) return false
        val d = dir(g.origin ?: g)
        replace(d, kind, f.extension.lowercase().ifEmpty { "png" }) { f.copyTo(it, overwrite = true) }
        Meta(d).apply { setSource(kind, MANUAL) }.save()
        return true
    }

    /** Saves [seconds] of [song], from [startMs], as [g]'s music: faded in and out so the loop doesn't click. */
    fun chooseMusic(g: Game, song: Song, startMs: Long, seconds: Int): Boolean = try {
        val d = dir(g.origin ?: g)
        replace(d, MUSIC, "wav") { out -> song.writeClip(out, startMs, seconds) }
        Meta(d).apply { setSource(MUSIC, MANUAL) }.save()
        true
    } catch (e: Exception) {
        System.err.println("Music clip not saved: $e")
        false
    }

    /** Back to automatic: the game's own (or downloaded) [kind], or no music. */
    fun useAutomatic(g: Game, kind: String) {
        val d = dir(g.origin ?: g)
        file(d, kind)?.delete()
        Meta(d).apply { setSource(kind, null); clearTried(kind) }.save()
    }

    /** The name the game is looked up by (Game Media › Search Name), or null for its title. */
    fun searchName(g: Game): String? = Meta(dir(g.origin ?: g)).search

    fun setSearchName(g: Game, name: String?) {
        val d = dir(g.origin ?: g)
        Meta(d).apply {
            search = name
            sgdbGame = null
            clearTried(ICON); clearTried(BACKDROP)
        }.save()
    }

    /** Game Media › Find Missing Media: every source is asked again. */
    fun forgetMissing(g: Game) {
        val d = dir(g.origin ?: g)
        Meta(d).apply { clearTried(ICON); clearTried(BACKDROP) }.save()
    }

    private fun replace(dir: File, kind: String, ext: String, write: (File) -> Unit) {
        dir.mkdirs()
        val tmp = File(dir, "$kind.tmp")
        write(tmp)
        dir.listFiles()?.filter { it.name.startsWith("$kind.") && it != tmp }?.forEach { it.delete() }
        if (!tmp.renameTo(File(dir, "$kind.$ext"))) throw java.io.IOException("Could not save $kind")
    }

    // ---------------------------------------------------------------- downloads

    /**
     * Looks for pictures [games] lack, in the background; [changed] is called (on this thread) after
     * each game that got something.
     */
    fun fetchMissing(games: List<Game>, changed: () -> Unit) {
        val gen = ++fetchGeneration
        val key = Config.sgdbKey
        val libretro = Config.libretroArt
        if (key == null && !libretro) return
        net.execute {
            for (g in games) {
                if (gen != fetchGeneration) return@execute
                if (g.save != null || g.console == Console.ANDROID) continue
                try {
                    if (fetchFor(g, key, libretro)) changed()
                } catch (e: Offline) {
                    return@execute // the network is down: try again on the next scan
                } catch (e: Exception) {
                    System.err.println("Media for ${g.title}: $e")
                }
            }
        }
    }

    private class Offline : Exception()

    private fun fetchFor(g: Game, key: String?, libretro: Boolean): Boolean {
        val base = g.origin ?: g
        val d = dir(base)
        val meta = Meta(d)
        var got = false
        for (kind in listOf(ICON, BACKDROP)) {
            if (meta.source(kind) != null || file(d, kind) != null) continue
            // The game's own art (from the disc, Steam or the program) comes first.
            if ((if (kind == ICON) base.icon0 else base.pic1) != null) continue
            val title = meta.search ?: base.title
            if (key != null && !meta.tried(kind, SGDB)) {
                val id = meta.sgdbGame ?: try { Sgdb.findGame(key, title) } catch (e: Sgdb.Offline) { throw Offline() }
                if (id != null) meta.sgdbGame = id
                val img = id?.let {
                    try { Sgdb.images(key, it, if (kind == ICON) Sgdb.Kind.ICON else Sgdb.Kind.BACKDROP).firstOrNull() }
                    catch (e: Sgdb.Offline) { throw Offline() }
                }
                meta.setTried(kind, SGDB)
                meta.save()
                if (img != null && save(d, kind, img.url)) { meta.setSource(kind, SGDB); meta.save(); got = true; continue }
            }
            val set = base.console.libretro
            if (libretro && set != null && !meta.tried(kind, LIBRETRO)) {
                val name = meta.search ?: libretroName(base)
                val url = "https://raw.githubusercontent.com/libretro-thumbnails/$set/master/" +
                    (if (kind == ICON) "Named_Titles" else "Named_Snaps") + "/" + enc(name.replace(Regex("""[&*/:`<>?\\|"]"""), "_")) + ".png"
                meta.setTried(kind, LIBRETRO)
                meta.save()
                if (save(d, kind, url)) { meta.setSource(kind, LIBRETRO); meta.save(); got = true }
            }
        }
        return got
    }

    // ---------------------------------------------------------------- Browse Online

    /** One picture to choose from, with [thumb] its small preview. */
    class Choice(val url: String, val thumb: String, val label: String)

    /**
     * Game Media › Icon (or Backdrop) › Browse Online, as on the phone: every source's pictures of [kind]
     * for [g] in one list; null when none of the sources could be reached. Blocks: call it off the
     * Swing thread.
     */
    fun onlineChoices(g: Game, kind: String): List<Choice>? {
        val base = g.origin ?: g
        val d = dir(base)
        val meta = Meta(d)
        val title = meta.search ?: base.title
        val out = ArrayList<Choice>()
        var asked = 0
        var answered = 0
        val key = Config.sgdbKey
        if (key != null) {
            asked++
            try {
                val id = meta.sgdbGame ?: Sgdb.findGame(key, title)?.also { meta.sgdbGame = it; meta.save() }
                id?.let { Sgdb.images(key, it, if (kind == ICON) Sgdb.Kind.ICON else Sgdb.Kind.BACKDROP) }.orEmpty().take(20)
                    .forEachIndexed { i, img ->
                        out += Choice(img.url, img.thumb, "SteamGridDB ${i + 1}" + (if (img.width > 0) "   ${img.width} × ${img.height}" else ""))
                    }
                answered++
            } catch (e: Exception) {}
        }
        // libretro's thumbnails: no account, and only a few per game; ones that aren't there are dropped
        // once their previews are fetched.
        val set = base.console.libretro
        if (Config.libretroArt && set != null) {
            asked++
            answered++
            val name = enc((meta.search ?: libretroName(base)).replace(Regex("""[&*/:`<>?\\|"]"""), "_")) + ".png"
            val folders = if (kind == ICON) listOf("Named_Titles" to "title screen", "Named_Boxarts" to "box", "Named_Snaps" to "screenshot")
                else listOf("Named_Snaps" to "screenshot", "Named_Titles" to "title screen")
            for ((folder, what) in folders) {
                val url = "https://raw.githubusercontent.com/libretro-thumbnails/$set/master/$folder/$name"
                out += Choice(url, url, "Libretro $what")
            }
        }
        return if (asked > 0 && answered == 0) null else out
    }

    /** Small pictures for [urls], several fetched at once; null where there is none. Blocks. */
    fun thumbnails(urls: List<String>): List<java.awt.image.BufferedImage?> {
        val pool = Executors.newFixedThreadPool(6)
        return try {
            pool.invokeAll(urls.map { u ->
                java.util.concurrent.Callable {
                    try { fetch(u)?.let { ImageIO.read(ByteArrayInputStream(it)) } } catch (e: Exception) { null }
                }
            }).map { try { it.get() } catch (e: Exception) { null } }
        } finally {
            pool.shutdown()
        }
    }

    /** Uses [choice] as [g]'s [kind], kept as the player's own pick. False if it couldn't be fetched. Blocks. */
    fun chooseOnline(g: Game, kind: String, choice: Choice): Boolean {
        val d = dir(g.origin ?: g)
        val ok = try { save(d, kind, choice.url) } catch (e: Exception) { false }
        if (ok) Meta(d).apply { setSource(kind, MANUAL) }.save()
        return ok
    }

    /** The name libretro's thumbnails are filed under: the file's own name, as No-Intro and Redump write them. */
    private fun libretroName(g: Game): String {
        var n = g.file.name
        for (ext in listOf(".gz", ".iso", ".chd", ".cso", ".cue", ".bin")) n = n.removeSuffix(ext)
        n = n.substringBeforeLast('.').takeIf { g.file.isFile && '.' in g.file.name && it.isNotEmpty() } ?: n
        return n.replace(Regex("""\s*\(Disc \d+\)"""), "")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Downloads the picture at [url] as [kind]: false if there is none there. */
    private fun save(d: File, kind: String, url: String): Boolean {
        val bytes = fetch(url) ?: return false
        val img = try { ImageIO.read(ByteArrayInputStream(bytes)) } catch (e: Exception) { null } ?: return false
        if (img.width < 8 || img.height < 8) return false
        val png = bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()
        val jpg = bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        // PNG and JPEG are kept as they came; anything else (WebP, GIF) is saved as PNG.
        if (png || jpg) replace(d, kind, if (png) "png" else "jpg") { it.writeBytes(bytes) }
        else replace(d, kind, "png") { ImageIO.write(img, "png", it) }
        return true
    }

    /** The bytes at [url]; null if there is no such file; [Offline] if the site can't be reached. */
    private fun fetch(url: String): ByteArray? {
        val c = try {
            (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 30000
                setRequestProperty("User-Agent", "XMB-Launcher")
            }
        } catch (e: Exception) { return null }
        try {
            val code = try { c.responseCode } catch (e: java.io.IOException) { throw Offline() }
            if (code != 200) return null
            return c.inputStream.use { it.readBytes() }
        } catch (e: Offline) {
            throw e
        } catch (e: Exception) {
            return null
        } finally {
            c.disconnect()
        }
    }

    // ---------------------------------------------------------------- what each game's folder records

    private class Meta(private val dir: File) {
        private val file = File(dir, "info.properties")
        private val p = Properties().apply { try { file.inputStream().use { load(it) } } catch (e: Exception) {} }

        fun source(kind: String): String? = p.getProperty("source.$kind")
        fun setSource(kind: String, v: String?) { if (v == null) p.remove("source.$kind") else p.setProperty("source.$kind", v) }
        fun tried(kind: String, src: String) = p.getProperty("tried.$kind.$src") == "true"
        fun setTried(kind: String, src: String) { p.setProperty("tried.$kind.$src", "true") }
        fun clearTried(kind: String) { p.stringPropertyNames().filter { it.startsWith("tried.$kind.") }.forEach { p.remove(it) } }
        var sgdbGame: Int?
            get() = p.getProperty("sgdb")?.toIntOrNull()
            set(v) { if (v == null) p.remove("sgdb") else p.setProperty("sgdb", v.toString()) }
        var search: String?
            get() = p.getProperty("search")
            set(v) { if (v == null) p.remove("search") else p.setProperty("search", v) }

        fun save() = try {
            dir.mkdirs()
            file.outputStream().use { p.store(it, null) }
        } catch (e: Exception) {}
    }

    // ---------------------------------------------------------------- a song being cut

    /**
     * A whole song, decoded to 16-bit PCM in memory, for Game Media › Music › Choose a File: listened to
     * in [MusicClipView], and the chosen part saved.
     */
    class Song private constructor(val name: String, private val fmt: AudioFormat, private val pcm: ByteArray) {
        private val bytesPerMs = fmt.frameRate * fmt.frameSize / 1000.0
        val durMs: Long get() = (pcm.size / bytesPerMs).toLong()

        private fun at(ms: Long): Int {
            val b = (ms * bytesPerMs).toLong().coerceIn(0L, pcm.size.toLong()).toInt()
            return b - b % fmt.frameSize
        }

        fun writeClip(out: File, startMs: Long, seconds: Int) {
            val from = at(startMs)
            val to = min(pcm.size, at(startMs + seconds * 1000L))
            val clip = pcm.copyOfRange(from, to)
            val frames = clip.size / fmt.frameSize
            val ch = fmt.channels
            val fadeIn = (0.3 * fmt.frameRate).toInt()
            val fadeOut = (1.5 * fmt.frameRate).toInt()
            for (f in 0 until frames) {
                val gain = when {
                    f < fadeIn -> f.toFloat() / fadeIn
                    f >= frames - fadeOut -> max(0f, (frames - f).toFloat() / fadeOut)
                    else -> continue
                }
                for (c in 0 until ch) {
                    val i = (f * ch + c) * 2
                    val v = ((clip[i].toInt() and 255) or (clip[i + 1].toInt() shl 8)).toShort()
                    val s = (v * gain).toInt()
                    clip[i] = s.toByte(); clip[i + 1] = (s shr 8).toByte()
                }
            }
            AudioSystem.write(AudioInputStream(ByteArrayInputStream(clip), fmt, frames.toLong()), AudioFileFormat.Type.WAVE, out)
        }

        /** Plays the song for listening, from any point; [level] is the game music volume. */
        fun player(level: () -> Float): MusicClipView.SongPlayer = object : MusicClipView.SongPlayer {
            @Volatile private var thread: Thread? = null
            @Volatile private var startedMs = 0L
            @Volatile private var line: SourceDataLine? = null
            @Volatile private var lastPos = 0L

            override fun play(ms: Long) {
                pause()
                startedMs = ms
                lastPos = ms
                val t = Thread({ run(ms) }, "clip-listen").apply { isDaemon = true }
                thread = t
                t.start()
            }

            private fun run(ms: Long) {
                val me = Thread.currentThread()
                try {
                    val l = AudioSystem.getSourceDataLine(fmt)
                    l.open(fmt, (fmt.frameRate * fmt.frameSize / 8).toInt())
                    line = l
                    com.rudra.xmb.Sfx.setGain(l, level())
                    l.start()
                    var i = at(ms)
                    val piece = (fmt.frameRate * fmt.frameSize / 50).toInt().let { it - it % fmt.frameSize }
                    while (thread === me && i < pcm.size) {
                        val n = min(piece, pcm.size - i)
                        l.write(pcm, i, n)
                        i += n
                    }
                    if (thread === me) l.drain()
                    l.stop(); l.close()
                } catch (e: Exception) {
                    System.err.println("Listening failed: $e")
                }
            }

            override fun pause() {
                val l = line
                lastPos = position
                thread = null
                line = null
                if (l != null) try { l.stop(); l.flush(); l.close() } catch (e: Exception) {}
            }

            override val position: Long
                get() {
                    val l = line ?: return lastPos
                    return startedMs + l.microsecondPosition / 1000
                }

            override fun release() = pause()
        }

        companion object {
            /** The longest song read: about 12 minutes of CD-quality sound in memory. */
            private const val MAX_BYTES = 130 * 1024 * 1024

            /** Decodes [f]; null if it can't be read. */
            fun open(f: File): Song? {
                val a = AudioFile.open(f) ?: return null
                return a.use {
                    val out = java.io.ByteArrayOutputStream()
                    while (out.size() < MAX_BYTES) out.write(it.read() ?: break)
                    if (out.size() == 0) return null
                    val pcm = out.toByteArray()
                    val fmt = it.format
                    // Kept little-endian, as WAV is.
                    if (fmt.isBigEndian) for (i in 0 until pcm.size - 1 step 2) { val t = pcm[i]; pcm[i] = pcm[i + 1]; pcm[i + 1] = t }
                    Song(f.nameWithoutExtension, AudioFormat(fmt.sampleRate, 16, fmt.channels, true, false), pcm)
                }
            }
        }
    }
}
