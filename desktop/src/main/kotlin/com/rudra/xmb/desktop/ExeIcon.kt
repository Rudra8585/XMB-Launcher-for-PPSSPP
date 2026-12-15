package com.rudra.xmb.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO

/**
 * A program's own icon, read from its .exe (or a .ico file): the largest picture it has. Windows'
 * icon lookup through Java often fails for big sizes, so the file is read directly.
 */
object ExeIcon {
    fun read(f: File): BufferedImage? = try {
        if (f.extension.equals("ico", true)) fromIco(f.readBytes()) else fromExe(f)
    } catch (e: Exception) {
        null
    }

    private class Entry(val size: Int, val bits: Int, val id: Int, val offset: Int, val length: Int)

    private fun best(entries: List<Entry>) = entries.sortedWith(compareByDescending<Entry> { it.size }.thenByDescending { it.bits })

    private fun fromIco(b: ByteArray): BufferedImage? {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val n = bb.getShort(4).toInt() and 0xFFFF
        val entries = (0 until n).map { i ->
            val o = 6 + i * 16
            val w = b[o].toInt() and 255
            Entry(if (w == 0) 256 else w, bb.getShort(o + 6).toInt(), 0, bb.getInt(o + 12), bb.getInt(o + 8))
        }
        for (e in best(entries)) decode(b.copyOfRange(e.offset, e.offset + e.length))?.let { return it }
        return null
    }

    private fun fromExe(f: File): BufferedImage? = RandomAccessFile(f, "r").use { raf ->
        fun bytes(at: Long, n: Int): ByteBuffer {
            val a = ByteArray(n); raf.seek(at); raf.readFully(a)
            return ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        }
        val dos = bytes(0, 64)
        if (dos.getShort(0).toInt() != 0x5A4D) return null // "MZ"
        val pe = dos.getInt(0x3C).toLong()
        val head = bytes(pe, 24 + 240)
        if (head.getInt(0) != 0x4550) return null // "PE\0\0"
        val sections = head.getShort(6).toInt() and 0xFFFF
        val optSize = head.getShort(20).toInt() and 0xFFFF
        val opt = 24
        val dirs = if ((head.getShort(opt).toInt() and 0xFFFF) == 0x20B) opt + 112 else opt + 96
        val resRva = head.getInt(dirs + 16)
        if (resRva == 0) return null
        val table = bytes(pe + 24 + optSize, sections * 40)
        var secRva = 0; var secRaw = 0; var secSize = 0
        for (i in 0 until sections) {
            val va = table.getInt(i * 40 + 12)
            val vs = maxOf(table.getInt(i * 40 + 8), table.getInt(i * 40 + 16))
            if (resRva >= va && resRva < va + vs) { secRva = va; secRaw = table.getInt(i * 40 + 20); secSize = table.getInt(i * 40 + 16) }
        }
        if (secSize <= 0 || secSize > 64 shl 20) return null
        val base = resRva - secRva
        val res = bytes(secRaw.toLong(), secSize).array()
        val rb = ByteBuffer.wrap(res).order(ByteOrder.LITTLE_ENDIAN)

        // The resource tree: type › name or number › language › data.
        fun entries(dir: Int): List<Pair<Int, Int>> {
            val n = (rb.getShort(dir + 12).toInt() and 0xFFFF) + (rb.getShort(dir + 14).toInt() and 0xFFFF)
            return (0 until n).map { i -> rb.getInt(dir + 16 + i * 8) to rb.getInt(dir + 16 + i * 8 + 4) }
        }
        fun sub(off: Int) = base + (off and 0x7FFFFFFF)
        fun dataOf(entryOff: Int): ByteArray? {
            var o = entryOff
            while (o < 0) o = entries(sub(o)).firstOrNull()?.second ?: return null // down to the first language
            val d = base + o
            val start = rb.getInt(d) - secRva
            val len = rb.getInt(d + 4)
            if (start < 0 || start + len > res.size) return null
            return res.copyOfRange(start, start + len)
        }
        val types = entries(base)
        val group = types.firstOrNull { it.first == 14 }?.second ?: return null
        val icons = types.firstOrNull { it.first == 3 }?.second ?: return null
        val iconById = entries(sub(icons)).filter { it.first >= 0 }.associate { it.first to it.second }
        val firstGroup = entries(sub(group)).firstOrNull()?.second ?: return null
        val g = dataOf(firstGroup) ?: return null
        val gb = ByteBuffer.wrap(g).order(ByteOrder.LITTLE_ENDIAN)
        val n = gb.getShort(4).toInt() and 0xFFFF
        val list = (0 until n).map { i ->
            val o = 6 + i * 14
            val w = g[o].toInt() and 255
            Entry(if (w == 0) 256 else w, gb.getShort(o + 6).toInt(), gb.getShort(o + 12).toInt() and 0xFFFF, 0, 0)
        }
        for (e in best(list)) {
            val data = iconById[e.id]?.let { dataOf(it) } ?: continue
            decode(data)?.let { return it }
        }
        null
    }

    /** One icon picture: a PNG, or a Windows bitmap: 32-bit colour with alpha, 24-bit, or an older 1/4/8-bit palette, with a mask. */
    private fun decode(d: ByteArray): BufferedImage? {
        if (d.size > 8 && d[0] == 0x89.toByte() && d[1] == 'P'.code.toByte()) return ImageIO.read(d.inputStream())
        val bb = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
        val hs = bb.getInt(0)
        val w = bb.getInt(4)
        val h = bb.getInt(8) / 2
        val bits = bb.getShort(14).toInt()
        if (w <= 0 || h <= 0 || w > 1024 || bits !in setOf(1, 4, 8, 24, 32)) return null
        val colours = if (bits <= 8) bb.getInt(32).takeIf { it in 1..(1 shl bits) } ?: (1 shl bits) else 0
        val palette = IntArray(colours) { i -> val o = hs + i * 4; ((d[o + 2].toInt() and 255) shl 16) or ((d[o + 1].toInt() and 255) shl 8) or (d[o].toInt() and 255) }
        val pixels = hs + colours * 4
        val stride = ((w * bits + 31) / 32) * 4
        val maskStride = ((w + 31) / 32) * 4
        val maskAt = pixels + stride * h
        if (maskAt > d.size) return null
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        var anyAlpha = false
        if (bits == 32) for (y in 0 until h) for (x in 0 until w) if (d[pixels + y * stride + x * 4 + 3].toInt() != 0) { anyAlpha = true; break }
        for (y in 0 until h) {
            val row = pixels + (h - 1 - y) * stride
            for (x in 0 until w) {
                val rgb = when (bits) {
                    32, 24 -> { val o = row + x * (bits / 8); ((d[o + 2].toInt() and 255) shl 16) or ((d[o + 1].toInt() and 255) shl 8) or (d[o].toInt() and 255) }
                    else -> {
                        val bit = x * bits
                        val v = ((d[row + bit / 8].toInt() and 255) shr (8 - bits - bit % 8)) and ((1 shl bits) - 1)
                        palette.getOrElse(v) { 0 }
                    }
                }
                val a = if (bits == 32 && anyAlpha) d[row + x * 4 + 3].toInt() and 255 else {
                    val m = maskAt + (h - 1 - y) * maskStride + x / 8
                    if (m < d.size && (d[m].toInt() shr (7 - x % 8)) and 1 == 1) 0 else 255
                }
                img.setRGB(x, y, (a shl 24) or rgb)
            }
        }
        return img
    }
}
