package com.rudra.xmb.desktop

import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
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

/**
 * A video file's pictures one after another, with their times, decoded by Windows' own Media Foundation
 * (whatever Windows plays: MP4, MKV, AVI, WMV, MOV...). Made, read and closed on one thread.
 */
class VideoStream private constructor(private val reader: MemorySegment, val width: Int, val height: Int, private val stride: Int, /** Its length in ms, 0 if it doesn't say. */ val duration: Long) : AutoCloseable {
    /** A picture and when it shows, in ms from the start. */
    class Frame(val ms: Long, val image: BufferedImage)

    /** Goes to [ms], or the nearest picture before it that can be decoded on its own. */
    fun seek(ms: Long) {
        Arena.ofConfined().use { a ->
            val at = a.allocate(24) // a PROPVARIANT holding a VT_I8, in 100 ns units
            at.set(ValueLayout.JAVA_SHORT, 0, 20)
            at.set(JAVA_LONG, 8, ms * 10_000)
            call(reader, 8, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), reader, a.allocate(16), at)
        }
    }

    /** The next picture from [from] ms on, or null at the end (or if the file can't be read further). */
    fun next(from: Long = 0): Frame? {
        while (true) Arena.ofConfined().use { a ->
            val flags = a.allocate(JAVA_INT)
            val stamp = a.allocate(JAVA_LONG)
            val sample = a.allocate(ADDRESS)
            val r = call(reader, 9, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
                reader, FIRST_VIDEO, 0, MemorySegment.NULL, flags, stamp, sample) as Int
            if (r < 0) return null
            val s = sample.get(ADDRESS, 0)
            if (s.address() == 0L) { if ((flags.get(JAVA_INT, 0) and 2) != 0) return null else return@use }
            try {
                val ms = stamp.get(JAVA_LONG, 0) / 10_000
                if (ms < from) return@use // decoded on the way to it, not shown
                val bufOut = a.allocate(ADDRESS)
                if ((call(s, 41, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), s, bufOut) as Int) < 0) return@use
                val buf = bufOut.get(ADDRESS, 0)
                try { picture(a, buf)?.let { return Frame(ms, it) } } finally { release(buf) }
            } finally { release(s) }
        }
        @Suppress("UNREACHABLE_CODE") return null
    }

    /**
     * The picture in [buf]. Its rows may be wider than the picture (decoders pad them), which only the
     * buffer itself knows: asked as an IMF2DBuffer, it gives its first row and the step to the next.
     */
    private fun picture(a: Arena, buf: MemorySegment): BufferedImage? {
        val img = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE) // opaque, ready to draw as it is
        val dst = (img.raster.dataBuffer as DataBufferInt).data
        val ptr = a.allocate(ADDRESS); val num = a.allocate(JAVA_INT)
        val three = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
        val two = if ((call(buf, 0, three, buf, IID_2DBUFFER, ptr) as Int) >= 0) ptr.get(ADDRESS, 0) else null
        if (two != null) {
            try {
                if ((call(two, 3, three, two, ptr, num) as Int) < 0) return null
                val top = ptr.get(ADDRESS, 0).address(); val pitch = num.get(JAVA_INT, 0).toLong()
                for (y in 0 until height)
                    MemorySegment.copy(MemorySegment.ofAddress(top + y * pitch).reinterpret(width * 4L), JAVA_INT, 0, dst, y * width, width)
                call(two, 4, FunctionDescriptor.of(JAVA_INT, ADDRESS), two)
            } finally { release(two) }
        } else {
            if ((call(buf, 3, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS), buf, ptr, MemorySegment.NULL, num) as Int) < 0) return null
            val n = num.get(JAVA_INT, 0)
            val px = ptr.get(ADDRESS, 0).reinterpret(n.toLong())
            val pitch = kotlin.math.abs(stride).coerceAtLeast(width * 4)
            for (y in 0 until height) {
                val o = (if (stride < 0) height - 1 - y else y).toLong() * pitch
                if (o + width * 4L <= n) MemorySegment.copy(px, JAVA_INT, o, dst, y * width, width)
            }
            call(buf, 4, FunctionDescriptor.of(JAVA_INT, ADDRESS), buf)
        }
        for (i in dst.indices) dst[i] = dst[i] or -0x1000000
        return img
    }

    override fun close() = release(reader)

    companion object {
        private const val FIRST_VIDEO = 0xFFFFFFFC.toInt()
        private val global = Arena.global()
        private val linker = Linker.nativeLinker()
        private val ole32 = SymbolLookup.libraryLookup("ole32", global)
        private val mfplat = SymbolLookup.libraryLookup("mfplat", global)
        private val mfreadwrite = SymbolLookup.libraryLookup("mfreadwrite", global)
        private fun fn(lib: SymbolLookup, name: String, desc: FunctionDescriptor): MethodHandle =
            linker.downcallHandle(lib.find(name).orElseThrow(), desc)

        private val coInitializeEx = fn(ole32, "CoInitializeEx", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT))
        private val createReader = fn(mfreadwrite, "MFCreateSourceReaderFromURL", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS))
        private val createType = fn(mfplat, "MFCreateMediaType", FunctionDescriptor.of(JAVA_INT, ADDRESS))
        private val createAttributes = fn(mfplat, "MFCreateAttributes", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT))
        private val started: Boolean by lazy {
            coInit()
            (fn(mfplat, "MFStartup", FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT)).invokeWithArguments(0x00020070, 0) as Int) >= 0
        }

        private fun guid(s: String): MemorySegment {
            val h = s.replace("-", "")
            val g = global.allocate(16)
            g.set(JAVA_INT, 0, java.lang.Long.parseLong(h.substring(0, 8), 16).toInt())
            g.set(ValueLayout.JAVA_SHORT, 4, h.substring(8, 12).toInt(16).toShort())
            g.set(ValueLayout.JAVA_SHORT, 6, h.substring(12, 16).toInt(16).toShort())
            for (i in 0 until 8) g.set(JAVA_BYTE, 8L + i, h.substring(16 + i * 2, 18 + i * 2).toInt(16).toByte())
            return g
        }

        private val MT_MAJOR_TYPE = guid("48eba18e-f8c9-4687-bf11-0a74c9f96a8f")
        private val MT_SUBTYPE = guid("f7e34c9a-42e8-4714-b74b-cb29d72c35e5")
        private val MT_FRAME_SIZE = guid("1652c33d-d6b2-4012-b834-72030849a37d")
        private val MT_DEFAULT_STRIDE = guid("644b4e48-1e02-4516-b0eb-c01ca9d49ac6")
        private val TYPE_VIDEO = guid("73646976-0000-0010-8000-00aa00389b71")
        private val FORMAT_RGB32 = guid("00000016-0000-0010-8000-00aa00389b71")
        private val PD_DURATION = guid("6c990d33-bb8e-477a-8598-0d5d96fcd88a")
        private val IID_2DBUFFER = guid("7dc9d5f9-9ed9-44ec-9bbf-0600bb589fbb")
        /** The newer converter (Windows 8 on): the older one skews pictures whose width isn't a multiple of 16. */
        private val ADVANCED_VIDEO_PROCESSING = guid("0f81da2c-b537-4672-a8b2-a681b17307a3")

        private fun coInit() { coInitializeEx.invokeWithArguments(MemorySegment.NULL, 0) }

        private fun call(obj: MemorySegment, index: Int, desc: FunctionDescriptor, vararg args: Any): Any {
            val vtable = obj.reinterpret(8).get(ADDRESS, 0).reinterpret(8L * (index + 1))
            return linker.downcallHandle(vtable.get(ADDRESS, 8L * index), desc).invokeWithArguments(*args)
        }

        private fun release(obj: MemorySegment) {
            if (obj.address() != 0L) call(obj, 2, FunctionDescriptor.of(JAVA_INT, ADDRESS), obj)
        }

        /** Opens [f], or null when Windows can't play it. */
        fun open(f: File): VideoStream? {
            if (!started) return null
            return try {
                Arena.ofConfined().use { a ->
                    coInit()
                    val attrOut = a.allocate(ADDRESS)
                    if ((createAttributes.invokeWithArguments(attrOut, 1) as Int) < 0) return null
                    val attr = attrOut.get(ADDRESS, 0)
                    call(attr, 21, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT), attr, ADVANCED_VIDEO_PROCESSING, 1)
                    val path = f.absolutePath + "\u0000"
                    val wide = a.allocate(path.length * 2L)
                    path.forEachIndexed { i, ch -> wide.set(ValueLayout.JAVA_CHAR, i * 2L, ch) }
                    val out = a.allocate(ADDRESS)
                    val hr = createReader.invokeWithArguments(wide, attr, out) as Int
                    release(attr)
                    if (hr < 0) return null
                    val reader = out.get(ADDRESS, 0)
                    val typeOut = a.allocate(ADDRESS)
                    if ((createType.invokeWithArguments(typeOut) as Int) < 0) { release(reader); return null }
                    val want = typeOut.get(ADDRESS, 0)
                    val setGuid = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
                    call(want, 24, setGuid, want, MT_MAJOR_TYPE, TYPE_VIDEO)
                    call(want, 24, setGuid, want, MT_SUBTYPE, FORMAT_RGB32)
                    val set = call(reader, 7, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS), reader, FIRST_VIDEO, MemorySegment.NULL, want) as Int
                    release(want)
                    if (set < 0) { release(reader); return null }
                    val gotOut = a.allocate(ADDRESS)
                    if ((call(reader, 6, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS), reader, FIRST_VIDEO, gotOut) as Int) < 0) { release(reader); return null }
                    val got = gotOut.get(ADDRESS, 0)
                    val v64 = a.allocate(JAVA_LONG)
                    call(got, 8, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), got, MT_FRAME_SIZE, v64)
                    val size = v64.get(JAVA_LONG, 0)
                    val w = (size ushr 32).toInt(); val h = size.toInt()
                    val v32 = a.allocate(JAVA_INT)
                    val strideOk = (call(got, 7, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), got, MT_DEFAULT_STRIDE, v32) as Int) >= 0
                    val stride = if (strideOk) v32.get(JAVA_INT, 0) else w * 4
                    release(got)
                    if (w <= 0 || h <= 0) { release(reader); return null }
                    val pv = a.allocate(24)
                    val timed = (call(reader, 12, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS), reader, -1, PD_DURATION, pv) as Int) >= 0
                    VideoStream(reader, w, h, stride, if (timed) pv.get(JAVA_LONG, 8) / 10_000 else 0)
                }
            } catch (e: Throwable) { null }
        }

        /** [f]'s first picture, for its thumbnail. */
        fun firstFrame(f: File): BufferedImage? = try { open(f)?.use { s -> s.next()?.image } } catch (e: Throwable) { null }
    }
}
