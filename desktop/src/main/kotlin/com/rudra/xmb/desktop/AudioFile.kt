package com.rudra.xmb.desktop

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.MemorySegment
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BYTE
import java.lang.foreign.ValueLayout.JAVA_INT
import java.lang.foreign.ValueLayout.JAVA_LONG
import java.lang.invoke.MethodHandle
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem

/**
 * Any sound file as plain 16-bit PCM. WAV, AIFF and AU are read by Java itself; everything else (MP3,
 * M4A/AAC, WMA, FLAC, and OGG/Opus where Windows has the Web Media Extensions) by Windows' own Media
 * Foundation, called directly: no extra library.
 */
abstract class AudioFile : AutoCloseable {
    abstract val format: AudioFormat

    /** The next piece of sound, or null at the end. */
    abstract fun read(): ByteArray?

    /** Goes to [ms] where the file can; [read] then starts at [stampMs], at or a little before it. */
    open fun seek(ms: Long): Boolean = false
    /** When the piece [read] gave last starts, in ms (only where [seek] works). */
    open val stampMs: Long get() = 0

    /** The whole file, for short sounds. */
    fun readAll(): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) out.write(read() ?: break)
        return out.toByteArray()
    }

    companion object {
        /** File types offered when choosing a sound. */
        val EXTENSIONS = listOf("wav", "mp3", "m4a", "aac", "wma", "flac", "ogg", "opus", "aif", "aiff")

        /** Opens [f] for reading, or null if neither Java nor Windows can decode it. */
        fun open(f: File): AudioFile? {
            MediaFoundation.lastError = 0
            if (f.extension.lowercase() in setOf("wav", "aif", "aiff", "au")) {
                try { return JavaSound(AudioSystem.getAudioInputStream(BufferedInputStream(f.inputStream()))) } catch (e: Exception) {}
            }
            // OGG Vorbis by the app's own decoder; Opus (and anything else) by Windows.
            if (f.extension.lowercase() in setOf("ogg", "oga")) OggFile.open(f)?.let { return it }
            return try { MediaFoundation.open(f) } catch (e: Throwable) { null }
        }

        /** Why [f] can't be used, as the menu says it (after [open] gave null). */
        fun problem(f: File): String = when (MediaFoundation.lastError) {
            NO_SOUND -> "That file has no sound in it."
            UNSUPPORTED -> if (f.extension.lowercase() in setOf("ogg", "opus", "oga", "webm"))
                "Windows can't read ${if (f.extension.lowercase() in setOf("ogg", "oga")) "Opus" else f.extension.uppercase()} files on this PC yet.\nInstall Microsoft's free Web Media Extensions\nfrom the Microsoft Store, then try again."
                else "Windows can't read this kind of file.\nChoose a sound file, such as MP3, M4A, WAV, FLAC or WMA."
            else -> "That file could not be used.\nChoose a sound file, such as MP3, M4A, WAV, FLAC or WMA."
        }

        const val NO_SOUND = 0xC00D36B3.toInt() // MF_E_INVALIDSTREAMNUMBER: no sound track
        const val UNSUPPORTED = 0xC00D36C4.toInt() // MF_E_UNSUPPORTED_BYTESTREAM_TYPE: no decoder for it

        /** A resource of the app's own, a WAV. */
        fun resource(path: String): AudioFile? = try {
            AudioFile::class.java.getResourceAsStream(path)?.let { JavaSound(AudioSystem.getAudioInputStream(BufferedInputStream(it))) }
        } catch (e: Exception) { null }
    }

    private class JavaSound(source: AudioInputStream) : AudioFile() {
        private val pcm: AudioInputStream = source.format.let { f ->
            if (f.encoding == AudioFormat.Encoding.PCM_SIGNED && f.sampleSizeInBits == 16) source
            else AudioSystem.getAudioInputStream(AudioFormat(f.sampleRate, 16, f.channels, true, false), source)
        }
        override val format: AudioFormat = pcm.format
        private val buf = ByteArray(64 * 1024)
        override fun read(): ByteArray? {
            val n = pcm.read(buf)
            return if (n <= 0) null else buf.copyOf(n)
        }
        override fun close() = pcm.close()
    }
}

/** Windows' Media Foundation source reader, asked for 16-bit PCM. */
private class MediaFoundation private constructor(private val reader: MemorySegment, override val format: AudioFormat) : AudioFile() {
    private var ended = false
    override var stampMs = 0L; private set

    override fun seek(ms: Long): Boolean = Arena.ofConfined().use { a ->
        coInit()
        val at = a.allocate(24) // a PROPVARIANT holding a VT_I8, in 100 ns units
        at.set(ValueLayout.JAVA_SHORT, 0, 20)
        at.set(JAVA_LONG, 8, ms * 10_000)
        (call(reader, 8, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), reader, a.allocate(16), at) as Int) >= 0
    }

    override fun read(): ByteArray? {
        if (ended) return null
        Arena.ofConfined().use { a ->
            coInit()
            while (true) {
                val flags = a.allocate(JAVA_INT)
                val sample = a.allocate(ADDRESS)
                val stamp = a.allocate(JAVA_LONG)
                val hr = call(reader, 9, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
                    reader, FIRST_AUDIO, 0, MemorySegment.NULL, flags, stamp, sample) as Int
                if (hr < 0) { ended = true; return null }
                val s = sample.get(ADDRESS, 0)
                if ((flags.get(JAVA_INT, 0) and 2) != 0) ended = true // end of stream
                if (s.address() == 0L) { if (ended) return null else continue }
                try {
                    val bufOut = a.allocate(ADDRESS)
                    if ((call(s, 41, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), s, bufOut) as Int) < 0) continue
                    val buf = bufOut.get(ADDRESS, 0)
                    try {
                        val data = a.allocate(ADDRESS); val len = a.allocate(JAVA_INT)
                        call(buf, 3, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS), buf, data, MemorySegment.NULL, len)
                        val n = len.get(JAVA_INT, 0)
                        val bytes = data.get(ADDRESS, 0).reinterpret(n.toLong()).toArray(JAVA_BYTE)
                        call(buf, 4, FunctionDescriptor.of(JAVA_INT, ADDRESS), buf)
                        if (bytes.isNotEmpty()) { stampMs = stamp.get(JAVA_LONG, 0) / 10_000; return bytes }
                    } finally { release(buf) }
                } finally { release(s) }
                if (ended) return null
            }
        }
        @Suppress("UNREACHABLE_CODE") return null
    }

    override fun close() = release(reader)

    companion object {
        private const val FIRST_AUDIO = 0xFFFFFFFD.toInt()
        private val arena = Arena.global()
        private val linker = Linker.nativeLinker()
        private val ole32 = SymbolLookup.libraryLookup("ole32", arena)
        private val mfplat = SymbolLookup.libraryLookup("mfplat", arena)
        private val mfreadwrite = SymbolLookup.libraryLookup("mfreadwrite", arena)
        private fun fn(lib: SymbolLookup, name: String, desc: FunctionDescriptor): MethodHandle =
            linker.downcallHandle(lib.find(name).orElseThrow(), desc)

        private val coInitializeEx = fn(ole32, "CoInitializeEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT))
        private val mfCreateSourceReaderFromURL = fn(mfreadwrite, "MFCreateSourceReaderFromURL", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS))
        private val mfCreateMediaType = fn(mfplat, "MFCreateMediaType", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        private val started: Boolean by lazy {
            coInit()
            (fn(mfplat, "MFStartup", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT)).invokeWithArguments(0x00020070, 0) as Int) >= 0
        }

        private fun guid(s: String): MemorySegment {
            val h = s.replace("-", "")
            val g = arena.allocate(16)
            g.set(JAVA_INT, 0, java.lang.Long.parseLong(h.substring(0, 8), 16).toInt())
            g.set(ValueLayout.JAVA_SHORT, 4, h.substring(8, 12).toInt(16).toShort())
            g.set(ValueLayout.JAVA_SHORT, 6, h.substring(12, 16).toInt(16).toShort())
            for (i in 0 until 8) g.set(JAVA_BYTE, 8L + i, h.substring(16 + i * 2, 18 + i * 2).toInt(16).toByte())
            return g
        }

        private val MT_MAJOR_TYPE = guid("48eba18e-f8c9-4687-bf11-0a74c9f96a8f")
        private val MT_SUBTYPE = guid("f7e34c9a-42e8-4714-b74b-cb29d72c35e5")
        private val TYPE_AUDIO = guid("73647561-0000-0010-8000-00aa00389b71")
        private val FORMAT_PCM = guid("00000001-0000-0010-8000-00aa00389b71")
        private val CHANNELS = guid("37e48bf5-645e-4c5b-89de-ada9e29b696a")
        private val RATE = guid("5faeeae7-0290-4c31-9e8a-c534f68d9dba")
        private val BITS = guid("f2deb57f-40fa-4764-aa33-ed4f2d1ff669")

        private fun coInit() { coInitializeEx.invokeWithArguments(MemorySegment.NULL, 0) }

        /** Calls method [index] of the COM object [obj]. */
        private fun call(obj: MemorySegment, index: Int, desc: FunctionDescriptor, vararg args: Any): Any {
            val vtable = obj.reinterpret(8).get(ADDRESS, 0).reinterpret(8L * (index + 1))
            return linker.downcallHandle(vtable.get(ADDRESS, 8L * index), desc).invokeWithArguments(*args)
        }

        private fun release(obj: MemorySegment) {
            if (obj.address() != 0L) call(obj, 2, FunctionDescriptor.of(JAVA_INT, ADDRESS), obj)
        }

        /** What went wrong the last time a file couldn't be opened (an HRESULT). */
        @Volatile var lastError = 0

        private fun debug(s: String) { if (System.getenv("XMB_DEBUG") != null) System.err.println("MediaFoundation: $s") }

        fun open(f: File): AudioFile? {
            if (!started) return null
            Arena.ofConfined().use { a ->
                coInit()
                val path = f.absolutePath + "\u0000"
                val wide = a.allocate(path.length * 2L)
                path.forEachIndexed { i, ch -> wide.set(ValueLayout.JAVA_CHAR, i * 2L, ch) }
                val out = a.allocate(ADDRESS)
                val opened = mfCreateSourceReaderFromURL.invokeWithArguments(wide, MemorySegment.NULL, out) as Int
                lastError = opened
                if (opened < 0) { debug("${f.name}: not opened (0x%08x)".format(opened)); return null }
                val reader = out.get(ADDRESS, 0)
                try {
                    // Only the sound: pictures in the file (cover art) and video are left out.
                    call(reader, 4, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT), reader, 0xFFFFFFFE.toInt(), 0)
                    call(reader, 4, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT), reader, FIRST_AUDIO, 1)
                    val typeOut = a.allocate(ADDRESS)
                    if ((mfCreateMediaType.invokeWithArguments(typeOut) as Int) < 0) { release(reader); return null }
                    val want = typeOut.get(ADDRESS, 0)
                    val setGuid = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
                    call(want, 24, setGuid, want, MT_MAJOR_TYPE, TYPE_AUDIO)
                    call(want, 24, setGuid, want, MT_SUBTYPE, FORMAT_PCM)
                    call(want, 21, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT), want, BITS, 16)
                    val hr = call(reader, 7, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS), reader, FIRST_AUDIO, MemorySegment.NULL, want) as Int
                    release(want)
                    if (hr < 0) { lastError = hr; debug("${f.name}: no PCM sound (0x%08x)".format(hr)); release(reader); return null }
                    val gotOut = a.allocate(ADDRESS)
                    if ((call(reader, 6, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS), reader, FIRST_AUDIO, gotOut) as Int) < 0) { release(reader); return null }
                    val got = gotOut.get(ADDRESS, 0)
                    val v = a.allocate(JAVA_INT)
                    fun u32(key: MemorySegment): Int { v.set(JAVA_INT, 0, 0); call(got, 7, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), got, key, v); return v.get(JAVA_INT, 0) }
                    val channels = u32(CHANNELS); val rate = u32(RATE); val bits = u32(BITS)
                    release(got)
                    if (channels <= 0 || rate <= 0 || bits != 16) { release(reader); return null }
                    return MediaFoundation(reader, AudioFormat(rate.toFloat(), 16, channels, true, false))
                } catch (e: Throwable) {
                    release(reader); return null
                }
            }
        }
    }
}
