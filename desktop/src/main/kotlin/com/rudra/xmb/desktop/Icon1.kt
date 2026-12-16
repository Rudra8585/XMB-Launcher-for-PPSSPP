package com.rudra.xmb.desktop

import com.rudra.xmb.media.H264
import com.rudra.xmb.media.Psmf
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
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
 * A PSP game's animated icon (ICON1.PMF) for the PC: the H.264 video is pulled out of the PSMF (the same
 * code as the phone's), put in a plain MP4 and decoded by Windows' own Media Foundation into pictures.
 */
object Icon1 {
    /** 29.97 frames a second, as PSP icons run. */
    const val FRAME_NS = 1_001_000_000L / 30

    /** The movie's pictures in order, or null if it can't be read or Windows can't decode it. */
    fun decode(pmf: ByteArray, maxFrames: Int = 900): List<BufferedImage>? {
        val units = try { Psmf.accessUnits(Psmf.demuxVideo(pmf)) } catch (e: Exception) { return null }
        val sps = units.sps ?: return null
        val pps = units.pps ?: return null
        if (units.frames.isEmpty()) return null
        val (w, h) = H264.spsSize(sps) ?: (144 to 80)
        val mp4 = File.createTempFile("xmb-icon1-", ".mp4")
        return try {
            mp4.writeBytes(mp4Of(sps, pps, units.frames, w, h))
            Reader.frames(mp4, maxFrames)
        } catch (e: Throwable) {
            null
        } finally {
            mp4.delete()
        }
    }

    // ------------------------------------------------------------------ MP4

    private fun box(type: String, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream(body.size + 8)
        DataOutputStream(o).apply { writeInt(body.size + 8); writeBytes(type); write(body) }
        return o.toByteArray()
    }

    private fun bytes(f: DataOutputStream.() -> Unit): ByteArray {
        val o = ByteArrayOutputStream()
        DataOutputStream(o).f()
        return o.toByteArray()
    }

    /** NAL units of an Annex-B access unit, without their start codes. */
    private fun nals(au: ByteArray): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        var i = 0; var start = -1
        while (i + 3 <= au.size) {
            if (au[i] == 0.toByte() && au[i + 1] == 0.toByte() && au[i + 2] == 1.toByte()) {
                if (start >= 0) { var e = i; while (e > start && au[e - 1] == 0.toByte()) e--; out += au.copyOfRange(start, e) }
                start = i + 3; i += 3
            } else i++
        }
        if (start in 0 until au.size) out += au.copyOfRange(start, au.size)
        return out
    }

    private fun mp4Of(sps: ByteArray, pps: ByteArray, frames: List<ByteArray>, w: Int, h: Int): ByteArray {
        // Samples in MP4's own form: each NAL unit led by its length. The parameter sets stay in the samples too: some movies change them part way.
        val samples = frames.map { au ->
            bytes { for (n in nals(au)) { val t = n[0].toInt() and 0x1F; if (t == 9) continue; writeInt(n.size); write(n) } }
        }
        val keys = frames.indices.filter { i -> nals(frames[i]).any { (it[0].toInt() and 0x1F) == 5 } }
        val scale = 30000; val delta = 1001
        val dur = samples.size * delta
        val matrix = intArrayOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)

        val ftyp = box("ftyp", bytes { writeBytes("isom"); writeInt(0x200); writeBytes("isomiso2avc1mp41") })
        val mvhd = box("mvhd", bytes {
            writeInt(0); writeInt(0); writeInt(0); writeInt(scale); writeInt(dur); writeInt(0x10000); writeShort(0x100); write(ByteArray(10))
            matrix.forEach { writeInt(it) }; write(ByteArray(24)); writeInt(2)
        })
        val tkhd = box("tkhd", bytes {
            writeInt(3); writeInt(0); writeInt(0); writeInt(1); writeInt(0); writeInt(dur); write(ByteArray(8)); writeShort(0); writeShort(0); writeShort(0); writeShort(0)
            matrix.forEach { writeInt(it) }; writeInt(w shl 16); writeInt(h shl 16)
        })
        val mdhd = box("mdhd", bytes { writeInt(0); writeInt(0); writeInt(0); writeInt(scale); writeInt(dur); writeShort(0x55C4); writeShort(0) })
        val hdlr = box("hdlr", bytes { writeInt(0); writeInt(0); writeBytes("vide"); write(ByteArray(12)); writeBytes("VideoHandler"); writeByte(0) })
        val vmhd = box("vmhd", bytes { writeInt(1); write(ByteArray(8)) })
        val dinf = box("dinf", box("dref", bytes { writeInt(0); writeInt(1); write(box("url ", bytes { writeInt(1) })) }))
        val avcC = box("avcC", bytes {
            writeByte(1); writeByte(sps[1].toInt()); writeByte(sps[2].toInt()); writeByte(sps[3].toInt()); writeByte(0xFF)
            writeByte(0xE1); writeShort(sps.size); write(sps); writeByte(1); writeShort(pps.size); write(pps)
        })
        val avc1 = box("avc1", bytes {
            write(ByteArray(6)); writeShort(1); write(ByteArray(16)); writeShort(w); writeShort(h)
            writeInt(0x480000); writeInt(0x480000); writeInt(0); writeShort(1); write(ByteArray(32)); writeShort(0x18); writeShort(-1)
            write(avcC)
        })
        val stsd = box("stsd", bytes { writeInt(0); writeInt(1); write(avc1) })
        val stts = box("stts", bytes { writeInt(0); writeInt(1); writeInt(samples.size); writeInt(delta) })
        val stsc = box("stsc", bytes { writeInt(0); writeInt(1); writeInt(1); writeInt(samples.size); writeInt(1) })
        val stsz = box("stsz", bytes { writeInt(0); writeInt(0); writeInt(samples.size); samples.forEach { writeInt(it.size) } })
        val stss = if (keys.isEmpty()) ByteArray(0) else box("stss", bytes { writeInt(0); writeInt(keys.size); keys.forEach { writeInt(it + 1) } })

        // The chunk offset depends on the size of everything before mdat, stco included (fixed size).
        fun moov(offset: Int): ByteArray {
            val stco = box("stco", bytes { writeInt(0); writeInt(1); writeInt(offset) })
            val stbl = box("stbl", stsd + stts + stsc + stsz + stco + stss)
            val minf = box("minf", vmhd + dinf + stbl)
            val mdia = box("mdia", mdhd + hdlr + minf)
            return box("moov", mvhd + box("trak", tkhd + mdia))
        }
        val head = ftyp.size + moov(0).size + 8
        val data = bytes { samples.forEach { write(it) } }
        return ftyp + moov(head) + box("mdat", data)
    }

    // ------------------------------------------------------------------ Media Foundation

    private object Reader {
        private const val FIRST_VIDEO = 0xFFFFFFFC.toInt()
        private val arena = Arena.global()
        private val linker = Linker.nativeLinker()
        private val ole32 = SymbolLookup.libraryLookup("ole32", arena)
        private val mfplat = SymbolLookup.libraryLookup("mfplat", arena)
        private val mfreadwrite = SymbolLookup.libraryLookup("mfreadwrite", arena)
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
            val g = arena.allocate(16)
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
        private val ENABLE_VIDEO_PROCESSING = guid("fb394f3d-ccf1-42ee-bbb3-f9b845d5681d")

        private fun coInit() { coInitializeEx.invokeWithArguments(MemorySegment.NULL, 0) }

        private fun call(obj: MemorySegment, index: Int, desc: FunctionDescriptor, vararg args: Any): Any {
            val vtable = obj.reinterpret(8).get(ADDRESS, 0).reinterpret(8L * (index + 1))
            return linker.downcallHandle(vtable.get(ADDRESS, 8L * index), desc).invokeWithArguments(*args)
        }

        private fun release(obj: MemorySegment) {
            if (obj.address() != 0L) call(obj, 2, FunctionDescriptor.of(JAVA_INT, ADDRESS), obj)
        }

        private fun debug(s: String) { if (System.getenv("XMB_DEBUG") != null) System.err.println("Icon1: $s") }

        fun frames(f: File, max: Int): List<BufferedImage>? {
            if (!started) return null
            Arena.ofConfined().use { a ->
                coInit()
                // The reader converts the decoded video to 32-bit RGB itself.
                val attrOut = a.allocate(ADDRESS)
                if ((createAttributes.invokeWithArguments(attrOut, 1) as Int) < 0) return null
                val attr = attrOut.get(ADDRESS, 0)
                call(attr, 21, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT), attr, ENABLE_VIDEO_PROCESSING, 1)
                val path = f.absolutePath + "\u0000"
                val wide = a.allocate(path.length * 2L)
                path.forEachIndexed { i, ch -> wide.set(ValueLayout.JAVA_CHAR, i * 2L, ch) }
                val out = a.allocate(ADDRESS)
                val hr = createReader.invokeWithArguments(wide, attr, out) as Int
                release(attr)
                if (hr < 0) { debug("not opened (0x%08x)".format(hr)); return null }
                val reader = out.get(ADDRESS, 0)
                try {
                    val typeOut = a.allocate(ADDRESS)
                    if ((createType.invokeWithArguments(typeOut) as Int) < 0) return null
                    val want = typeOut.get(ADDRESS, 0)
                    val setGuid = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS)
                    call(want, 24, setGuid, want, MT_MAJOR_TYPE, TYPE_VIDEO)
                    call(want, 24, setGuid, want, MT_SUBTYPE, FORMAT_RGB32)
                    val set = call(reader, 7, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS), reader, FIRST_VIDEO, MemorySegment.NULL, want) as Int
                    release(want)
                    if (set < 0) { debug("no RGB output (0x%08x)".format(set)); return null }
                    val gotOut = a.allocate(ADDRESS)
                    if ((call(reader, 6, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS), reader, FIRST_VIDEO, gotOut) as Int) < 0) return null
                    val got = gotOut.get(ADDRESS, 0)
                    val v64 = a.allocate(JAVA_LONG)
                    call(got, 8, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), got, MT_FRAME_SIZE, v64)
                    val size = v64.get(JAVA_LONG, 0)
                    val w = (size ushr 32).toInt(); val h = size.toInt()
                    val v32 = a.allocate(JAVA_INT)
                    val strideOk = (call(got, 7, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS), got, MT_DEFAULT_STRIDE, v32) as Int) >= 0
                    val stride = if (strideOk) v32.get(JAVA_INT, 0) else w * 4
                    release(got)
                    if (w <= 0 || h <= 0) return null
                    val list = ArrayList<BufferedImage>()
                    while (list.size < max) {
                        val flags = a.allocate(JAVA_INT)
                        val sample = a.allocate(ADDRESS)
                        val r = call(reader, 9, FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS),
                            reader, FIRST_VIDEO, 0, MemorySegment.NULL, flags, a.allocate(JAVA_LONG), sample) as Int
                        if (r < 0) { debug("read failed (0x%08x)".format(r)); break }
                        val s = sample.get(ADDRESS, 0)
                        val end = (flags.get(JAVA_INT, 0) and 2) != 0
                        if (s.address() != 0L) {
                            try {
                                val bufOut = a.allocate(ADDRESS)
                                if ((call(s, 41, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS), s, bufOut) as Int) >= 0) {
                                    val buf = bufOut.get(ADDRESS, 0)
                                    try {
                                        val data = a.allocate(ADDRESS); val len = a.allocate(JAVA_INT)
                                        call(buf, 3, FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS), buf, data, MemorySegment.NULL, len)
                                        val n = len.get(JAVA_INT, 0)
                                        val px = data.get(ADDRESS, 0).reinterpret(n.toLong())
                                        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
                                        val row = IntArray(w)
                                        val pitch = kotlin.math.abs(stride).coerceAtLeast(w * 4)
                                        for (y in 0 until h) {
                                            // A negative stride: the picture is stored bottom row first.
                                            val src = if (stride < 0) h - 1 - y else y
                                            val o = src.toLong() * pitch
                                            if (o + w * 4L > n) break
                                            for (x in 0 until w) row[x] = px.get(JAVA_INT, o + x * 4L)
                                            img.setRGB(0, y, w, 1, row, 0, w)
                                        }
                                        call(buf, 4, FunctionDescriptor.of(JAVA_INT, ADDRESS), buf)
                                        list += img
                                    } finally { release(buf) }
                                }
                            } finally { release(s) }
                        }
                        if (end) break
                    }
                    debug("${list.size} frames of ${w}x$h")
                    return list.ifEmpty { null }
                } catch (e: Throwable) {
                    debug("failed: $e"); return null
                } finally {
                    release(reader)
                }
            }
        }
    }
}
