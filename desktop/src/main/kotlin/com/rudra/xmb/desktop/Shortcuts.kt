package com.rudra.xmb.desktop

import java.awt.image.BufferedImage
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What a Windows shortcut points at. [target] is null when it isn't a plain file (a store app, say). */
class Shortcut(val target: File?, val args: String, val workDir: String?, val iconPath: String?, val url: String?)

/** Windows shortcuts: .lnk (Shell Link) and .url (Internet Shortcut, e.g. steam://rungameid/...). */
object Shortcuts {
    fun read(f: File): Shortcut? = try {
        when (f.extension.lowercase()) {
            "lnk" -> lnk(f.readBytes())
            "url" -> url(f.readText())
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    private fun url(text: String): Shortcut {
        val kv = text.lines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim().lowercase() to l.substring(it + 1).trim() } }.toMap()
        return Shortcut(null, "", null, kv["iconfile"], kv["url"])
    }

    private fun env(s: String): String = Regex("%([^%]+)%").replace(s) { System.getenv(it.groupValues[1]) ?: it.value }

    /** [MS-SHLLINK]: the header, an optional item ID list, LinkInfo (the local path) and the string data. */
    private fun lnk(b: ByteArray): Shortcut? {
        val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        if (b.size < 0x4C || bb.getInt(0) != 0x4C) return null
        val flags = bb.getInt(0x14)
        var at = 0x4C
        if (flags and 0x1 != 0) at += 2 + (bb.getShort(at).toInt() and 0xFFFF)
        var target: String? = null
        if (flags and 0x2 != 0) {
            val size = bb.getInt(at)
            val headerSize = bb.getInt(at + 4)
            val infoFlags = bb.getInt(at + 8)
            if (infoFlags and 0x1 != 0) {
                val base = if (headerSize >= 0x24) bb.getInt(at + 0x1C).takeIf { it > 0 }?.let { utf16z(b, at + it) } else null
                val base8 = base ?: cstr(b, at + bb.getInt(at + 0x10))
                val suffix = if (headerSize >= 0x24) bb.getInt(at + 0x20).takeIf { it > 0 }?.let { utf16z(b, at + it) } else null
                val suffix8 = suffix ?: cstr(b, at + bb.getInt(at + 0x18))
                target = base8 + suffix8
            }
            at += size
        }
        val unicode = flags and 0x80 != 0
        fun str(): String {
            val n = bb.getShort(at).toInt() and 0xFFFF
            at += 2
            val s = if (unicode) String(b, at, n * 2, Charsets.UTF_16LE) else String(b, at, n, Charsets.ISO_8859_1)
            at += if (unicode) n * 2 else n
            return s
        }
        var relative: String? = null; var work: String? = null; var args = ""; var icon: String? = null
        if (flags and 0x4 != 0) str() // name
        if (flags and 0x8 != 0) relative = str()
        if (flags and 0x10 != 0) work = str()
        if (flags and 0x20 != 0) args = str()
        if (flags and 0x40 != 0) icon = str()
        val t = target?.takeIf { it.isNotBlank() }?.let { File(env(it)) }
        return Shortcut(t, args, work?.let(::env), icon?.let(::env), null)
    }

    private fun cstr(b: ByteArray, at: Int): String {
        var e = at
        while (e < b.size && b[e] != 0.toByte()) e++
        return String(b, at, e - at, Charsets.ISO_8859_1)
    }

    private fun utf16z(b: ByteArray, at: Int): String {
        var e = at
        while (e + 1 < b.size && (b[e] != 0.toByte() || b[e + 1] != 0.toByte())) e += 2
        return String(b, at, e - at, Charsets.UTF_16LE)
    }
}

/** Truevision TGA pictures, as Wii U games keep their icon and TV picture (meta/iconTex.tga). */
object Tga {
    fun read(f: File): BufferedImage? = try { decode(f.readBytes()) } catch (e: Exception) { null }

    fun decode(b: ByteArray): BufferedImage? {
        val idLen = b[0].toInt() and 255
        val cmapType = b[1].toInt()
        val type = b[2].toInt()
        if (cmapType != 0 || (type != 2 && type != 10)) return null
        val w = (b[12].toInt() and 255) or ((b[13].toInt() and 255) shl 8)
        val h = (b[14].toInt() and 255) or ((b[15].toInt() and 255) shl 8)
        val bpp = b[16].toInt() and 255
        val desc = b[17].toInt() and 255
        if (bpp != 24 && bpp != 32) return null
        val step = bpp / 8
        val px = IntArray(w * h)
        var at = 18 + idLen
        fun pixel(): Int {
            val bl = b[at].toInt() and 255; val g = b[at + 1].toInt() and 255; val r = b[at + 2].toInt() and 255
            val a = if (step == 4) b[at + 3].toInt() and 255 else 255
            at += step
            return (a shl 24) or (r shl 16) or (g shl 8) or bl
        }
        var i = 0
        if (type == 2) while (i < px.size) px[i++] = pixel()
        else while (i < px.size) {
            val head = b[at++].toInt() and 255
            val n = (head and 0x7F) + 1
            if (head and 0x80 != 0) { val p = pixel(); repeat(n) { if (i < px.size) px[i++] = p } }
            else repeat(n) { if (i < px.size) px[i++] = pixel() }
        }
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val topDown = desc and 0x20 != 0
        for (y in 0 until h) img.setRGB(0, if (topDown) y else h - 1 - y, w, 1, px, y * w, w)
        return img
    }
}
