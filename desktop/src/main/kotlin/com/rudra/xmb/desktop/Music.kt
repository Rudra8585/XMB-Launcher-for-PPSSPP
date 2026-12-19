package com.rudra.xmb.desktop

import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_SHORT
import java.lang.invoke.MethodHandle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine

/**
 * A PSP game's SND0.AT3 (ATRAC3 or ATRAC3+ in a RIFF file), decoded by the phone app's own decoder
 * built for Windows (desktop/native, xmbatrac.dll in the app's resources).
 */
class AtracFile private constructor(
    private val handle: MemorySegment, private val channels: Int, rate: Int, private val align: Int,
    private val riff: MemorySegment, private val start: Int, private val end: Int,
) : AudioFile() {
    override val format = AudioFormat(rate.toFloat(), 16, channels, true, false)
    private var pos = start
    private val pcm = Arena.ofAuto().allocate(4096L * 2 * 2)

    override fun read(): ByteArray? {
        var tries = 0
        while (pos + align <= end && tries++ < 8) {
            val n = decode.invokeWithArguments(handle, riff.asSlice(pos.toLong()), align, pcm, 4096) as Int
            pos += align
            if (n > 0) return pcm.asSlice(0, n.toLong() * channels * 2).toArray(JAVA_BYTE)
        }
        return null
    }

    override fun close() { close.invokeWithArguments(handle) }

    companion object {
        private val arena = Arena.global()
        /** xmbatrac.dll: the ATRAC decoder, and OGG Vorbis ([OggFile]). */
        internal val lib: SymbolLookup? by lazy {
            try {
                // Unpacked once next to the cache, under a name that changes with the file.
                val bytes = AtracFile::class.java.getResourceAsStream("/native/xmbatrac.dll")!!.readBytes()
                val dll = File(Config.cache, "xmbatrac-${Library.sha1(bytes.size.toString() + bytes.contentHashCode())}.dll")
                if (!dll.isFile) dll.writeBytes(bytes)
                SymbolLookup.libraryLookup(dll.toPath(), arena)
            } catch (e: Throwable) { null }
        }
        internal fun fn(name: String, d: FunctionDescriptor): MethodHandle = Linker.nativeLinker().downcallHandle(lib!!.find(name).orElseThrow(), d)
        private val open by lazy { fn("xmb_atrac_open", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT)) }
        private val decode by lazy { fn("xmb_atrac_decode", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT)) }
        private val close by lazy { fn("xmb_atrac_close", FunctionDescriptor.ofVoid(ADDRESS)) }

        private val ATRAC3PLUS_GUID = byteArrayOf(
            0xBF.toByte(), 0xAA.toByte(), 0x23, 0xE9.toByte(), 0x58, 0xCB.toByte(), 0x71, 0x44,
            0xA1.toByte(), 0x19, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0xE4.toByte(), 0xCE.toByte(), 0x62,
        )

        /** Opens a SND0.AT3, or null if it isn't ATRAC or the decoder can't be loaded. */
        fun open(riff: ByteArray): AtracFile? = try { parse(riff) } catch (e: Throwable) { null }

        private fun parse(riff: ByteArray): AtracFile? {
            val bb = ByteBuffer.wrap(riff).order(ByteOrder.LITTLE_ENDIAN)
            if (riff.size < 12 || bb.getInt(0) != 0x46464952 || bb.getInt(8) != 0x45564157) return null // RIFF/WAVE
            var o = 12
            var fmtAt = -1; var fmtLen = 0; var dataAt = -1; var dataLen = 0
            while (o + 8 <= riff.size) {
                val id = bb.getInt(o); val len = bb.getInt(o + 4)
                if (len < 0) break
                when (id) {
                    0x20746D66 -> { fmtAt = o + 8; fmtLen = len } // "fmt "
                    0x61746164 -> { dataAt = o + 8; dataLen = len } // "data"
                }
                o += 8 + len + (len and 1)
            }
            if (fmtAt < 0 || dataAt < 0 || lib == null) return null
            val tag = bb.getShort(fmtAt).toInt() and 0xFFFF
            val channels = bb.getShort(fmtAt + 2).toInt()
            val rate = bb.getInt(fmtAt + 4)
            val align = bb.getShort(fmtAt + 12).toInt() and 0xFFFF
            val plus = when (tag) {
                0x0270 -> false
                0xFFFE -> fmtLen >= 40 && riff.copyOfRange(fmtAt + 24, fmtAt + 40).contentEquals(ATRAC3PLUS_GUID)
                else -> return null
            }
            if ((tag == 0xFFFE && !plus) || channels !in 1..2 || align <= 0) return null
            val mem = Arena.ofAuto()
            val extra = if (!plus && fmtLen >= 18 + 14) riff.copyOfRange(fmtAt + 18, fmtAt + 32) else null
            val extraSeg = extra?.let { e -> mem.allocate(e.size.toLong()).also { it.copyFrom(MemorySegment.ofArray(e)) } } ?: MemorySegment.NULL
            val h = open.invokeWithArguments(if (plus) 1 else 0, channels, align, extraSeg, extra?.size ?: 0) as MemorySegment
            if (h.address() == 0L) return null
            val data = mem.allocate(riff.size.toLong()).also { it.copyFrom(MemorySegment.ofArray(riff)) }
            return AtracFile(h, channels, rate, align, data, dataAt, minOf(riff.size, dataAt + dataLen))
        }
    }
}

/**
 * An OGG Vorbis file, decoded by stb_vorbis (built into xmbatrac.dll): Windows itself can read OGG only
 * with its optional Web Media Extensions.
 */
class OggFile private constructor(private val handle: MemorySegment, private val mem: Arena, channels: Int, rate: Int) : AudioFile() {
    override val format = AudioFormat(rate.toFloat(), 16, channels, true, false)
    private val pcm = mem.allocate(4096L * channels * 2)
    private val max = 4096 * channels
    private var closed = false

    override fun read(): ByteArray? {
        if (closed) return null
        val n = decode.invokeWithArguments(handle, pcm, max) as Int
        return if (n <= 0) null else pcm.asSlice(0, n * 2L).toArray(JAVA_BYTE)
    }

    override fun close() {
        if (closed) return
        closed = true
        close.invokeWithArguments(handle)
        mem.close()
    }

    companion object {
        private val open by lazy { AtracFile.fn("xmb_ogg_open", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT)) }
        private val rateOf by lazy { AtracFile.fn("xmb_ogg_rate", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
        private val channelsOf by lazy { AtracFile.fn("xmb_ogg_channels", FunctionDescriptor.of(JAVA_INT, ADDRESS)) }
        private val decode by lazy { AtracFile.fn("xmb_ogg_decode", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT)) }
        private val close by lazy { AtracFile.fn("xmb_ogg_close", FunctionDescriptor.ofVoid(ADDRESS)) }

        /** Opens [f] if it is OGG Vorbis (not Opus), or null. */
        fun open(f: File): OggFile? = try {
            val bytes = f.readBytes()
            if (bytes.size < 4 || AtracFile.lib == null || String(bytes, 0, 4, Charsets.ISO_8859_1) != "OggS") null
            else {
                // Shared: the file is opened on one thread and played on another.
                val mem = Arena.ofShared()
                val data = mem.allocate(bytes.size.toLong()).also { it.copyFrom(MemorySegment.ofArray(bytes)) }
                val h = open.invokeWithArguments(data, bytes.size) as MemorySegment
                if (h.address() == 0L) { mem.close(); null }
                else {
                    val ch = channelsOf.invokeWithArguments(h) as Int
                    val rate = rateOf.invokeWithArguments(h) as Int
                    if (ch !in 1..8 || rate <= 0) { close.invokeWithArguments(h); mem.close(); null }
                    else OggFile(h, mem, ch, rate)
                }
            }
        } catch (e: Throwable) { null }
    }
}

/**
 * Plays music on a thread of its own, looping, with the PSP's fades: about a second in, a quick
 * 160 ms out. Its loudness is [level] (0..1) times [duck], read as it plays, so sliders act at once.
 */
class MusicPlayer(private val name: String, private val level: () -> Float) {
    private class Session(val open: () -> AudioFile?, val fadeInMs: Long) {
        @Volatile var stop = false
        /** Set to fade out slowly over this long before stopping, at the [duck] of that moment. */
        @Volatile var fadeOutMs = 0L
        @Volatile var duckThen = 1f
    }

    @Volatile private var session: Session? = null

    /** 0..1, eased towards: lowers background music under a game's music. */
    @Volatile var duck = 1f

    val playing get() = session != null

    /** Sound frames handed to the sound card so far (for checks). */
    @Volatile var frames = 0L

    fun play(fadeInMs: Long = 1000, open: () -> AudioFile?) {
        stop()
        val s = Session(open, fadeInMs)
        session = s
        Thread({ run(s) }, name).apply { isDaemon = true; start() }
    }

    /** Fades out (over [fadeOutMs], or quickly) and stops; never blocks. */
    fun stop(fadeOutMs: Long = 0L) {
        session?.let { if (fadeOutMs > 0) { it.duckThen = duck; it.fadeOutMs = fadeOutMs } else it.stop = true }
        session = null
    }

    private fun run(s: Session) {
        var line: SourceDataLine? = null
        var shown = 0f // the gain last applied, eased towards the target
        var fade = 0f
        var out = 1f // falls to 0 in a slow fade-out
        val fadeStep = { frames: Int, rate: Float -> frames / rate * 1000f / s.fadeInMs.coerceAtLeast(1) }
        try {
            while (!s.stop) {
                val src = s.open() ?: return
                src.use { a ->
                    val fmt = a.format
                    if (line == null || line!!.format.sampleRate != fmt.sampleRate || line!!.format.channels != fmt.channels) {
                        line?.let { it.drain(); it.close() }
                        line = AudioSystem.getSourceDataLine(fmt).apply { open(fmt, (fmt.frameRate * fmt.frameSize / 5).toInt()); start() }
                    }
                    val l = line!!
                    // Short pieces (about 20 ms), so a stop or a slider is heard at once.
                    val piece = (fmt.frameRate / 50).toInt() * fmt.frameSize
                    var any = false
                    while (!s.stop) {
                        val pcm = a.read() ?: break
                        any = true
                        var off = 0
                        while (off < pcm.size && !s.stop) {
                            val n = minOf(piece, pcm.size - off)
                            fade = minOf(1f, fade + fadeStep(n / fmt.frameSize, fmt.frameRate))
                            if (s.fadeOutMs > 0) {
                                out = maxOf(0f, out - n / fmt.frameSize / fmt.frameRate * 1000f / s.fadeOutMs)
                                if (out == 0f) s.stop = true
                            }
                            val target = fade * out * level().coerceIn(0f, 1f) * (if (s.fadeOutMs > 0) s.duckThen else duck)
                            shown += (target - shown) * 0.25f
                            scale(pcm, off, n, shown)
                            l.write(pcm, off, n)
                            frames += n / fmt.frameSize
                            off += n
                        }
                    }
                    if (!any) return // nothing in it: don't spin
                }
            }
            // The fade-out: the sound already queued, made quieter quickly, then cut.
            line?.let { l ->
                val steps = 8
                val g = try { l.getControl(javax.sound.sampled.FloatControl.Type.MASTER_GAIN) as javax.sound.sampled.FloatControl } catch (e: Exception) { null }
                for (i in steps - 1 downTo 0) {
                    g?.let { c -> c.value = if (i == 0) c.minimum else (20 * Math.log10(i.toDouble() / steps)).toFloat().coerceAtLeast(c.minimum) }
                    Thread.sleep(160L / steps)
                }
                l.stop(); l.flush()
            }
        } catch (e: Exception) {
        } finally {
            line?.close()
        }
    }

    private fun scale(pcm: ByteArray, off: Int, n: Int, g: Float) {
        if (g >= 0.999f) return
        var i = off
        while (i + 1 < off + n) {
            val v = ((pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8)) * g
            val s = v.toInt().coerceIn(-32768, 32767)
            pcm[i] = s.toByte(); pcm[i + 1] = (s shr 8).toByte()
            i += 2
        }
    }
}

/**
 * The player's Game Music Folder, matched to games by name as on the phone: a song matches when its
 * name, or the folder it is in, starts with the game's title words and doesn't go on with a sequel
 * number ("God of War" takes "God of War - Main Theme", not "God of War II").
 */
object GameMusic {
    private class Song(val file: File, val words: List<String>, val folderWords: List<String>)

    @Volatile private var songs: List<Song> = emptyList()
    private val SEQUELS = setOf("ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "2", "3", "4", "5", "6")

    fun words(name: String): List<String> =
        name.lowercase().replace(Regex("""[(\[][^)\]]*[)\]]"""), " ").split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }

    /** Reads the folder's song list again (after a scan, or a new folder). */
    fun index(folder: File?) {
        val out = ArrayList<Song>()
        fun go(dir: File, folderWords: List<String>, depth: Int) {
            for (f in dir.listFiles()?.sortedBy { it.name.lowercase() } ?: return) {
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) { if (depth < 3) go(f, words(f.name), depth + 1) }
                else if (f.extension.lowercase() in AudioFile.EXTENSIONS) out += Song(f, words(f.nameWithoutExtension), folderWords)
            }
        }
        if (folder != null && folder.isDirectory) go(folder, emptyList(), 0)
        songs = out
    }

    fun songFor(title: String): File? {
        val want = words(title)
        if (want.isEmpty()) return null
        return (songs.firstOrNull { starts(it.words, want) } ?: songs.firstOrNull { starts(it.folderWords, want) })?.file
    }

    private fun starts(have: List<String>, want: List<String>): Boolean {
        if (have.size < want.size || have.subList(0, want.size) != want) return false
        val next = have.getOrNull(want.size) ?: return true
        return next !in SEQUELS && next.toIntOrNull() == null
    }
}
