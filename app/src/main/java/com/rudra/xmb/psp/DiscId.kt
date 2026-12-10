package com.rudra.xmb.psp

/**
 * The product ID (such as SLUS-20946) of a PlayStation or PlayStation 2 disc, read the way the console
 * does: from the BOOT line of SYSTEM.CNF in the root of the disc's ISO 9660 file system. Works on plain
 * 2048-byte-sector images (.iso) and raw 2352-byte ones (.bin, .img).
 */
object DiscId {
    private const val PVD_SECTOR = 16

    fun read(src: ByteSource): String? {
        try {
            val layout = layout(src) ?: return null
            val pvd = layout.sector(src, PVD_SECTOR)
            if (String(pvd, 1, 5, Charsets.US_ASCII) != "CD001") return null
            // The root directory record sits at offset 156 of the primary volume descriptor.
            val rootLba = le32(pvd, 156 + 2)
            val rootSize = le32(pvd, 156 + 10).coerceAtMost(64 * 1024)
            val cnf = findFile(src, layout, rootLba, rootSize, "SYSTEM.CNF") ?: return null
            return bootId(String(cnf, Charsets.ISO_8859_1))
        } catch (e: Exception) {
            return null
        }
    }

    /** "BOOT2 = cdrom0:\SLUS_209.46;1" → "SLUS-20946". */
    fun bootId(cnf: String): String? {
        val line = cnf.lines().firstOrNull { it.trim().startsWith("BOOT", ignoreCase = true) } ?: return null
        val file = line.substringAfter('=').trim().substringAfterLast('\\').substringAfterLast(':').substringBefore(';')
        return normalize(file)
    }

    /** An ID found in a file name such as "God of War [SCUS-97399].chd", for images that can't be read here. */
    fun fromName(name: String): String? =
        Regex("""\b([A-Z]{4})[-_ ]?(\d{3})\.?(\d{2})\b""").find(name.uppercase())?.let { m ->
            "${m.groupValues[1]}-${m.groupValues[2]}${m.groupValues[3]}"
        }

    private fun normalize(file: String): String? {
        val m = Regex("""^([A-Za-z]{4})[_-](\d{3})\.?(\d{2})""").find(file.trim()) ?: return null
        return "${m.groupValues[1].uppercase()}-${m.groupValues[2]}${m.groupValues[3]}"
    }

    private class Layout(val sectorSize: Int, val dataOffset: Int) {
        fun sector(src: ByteSource, lba: Int): ByteArray = src.readFully(lba.toLong() * sectorSize + dataOffset, 2048)
    }

    /** Plain 2048-byte sectors, or raw CD sectors (12-byte sync pattern, mode 1 or mode 2). */
    private fun layout(src: ByteSource): Layout? {
        val head = src.readFully(0, 16)
        val sync = head.size == 16 && head[0] == 0.toByte() && (1..10).all { head[it] == 0xFF.toByte() } && head[11] == 0.toByte()
        if (!sync) return Layout(2048, 0)
        return when (head[15].toInt()) {
            1 -> Layout(2352, 16)
            2 -> Layout(2352, 24) // mode 2 form 1, as PlayStation discs use
            else -> null
        }
    }

    private fun findFile(src: ByteSource, layout: Layout, dirLba: Int, dirSize: Int, name: String): ByteArray? {
        var lba = dirLba
        var left = dirSize
        while (left > 0) {
            val sec = layout.sector(src, lba)
            var p = 0
            while (p < 2048) {
                val len = sec[p].toInt() and 0xFF
                if (len == 0) break // records don't cross sectors; the rest of this one is padding
                val nameLen = sec[p + 32].toInt() and 0xFF
                val entry = String(sec, p + 33, nameLen, Charsets.US_ASCII).substringBefore(';')
                if (entry.equals(name, ignoreCase = true)) {
                    val fileLba = le32(sec, p + 2)
                    val size = le32(sec, p + 10).coerceAtMost(16 * 1024)
                    val out = ByteArray(size)
                    var done = 0
                    var s = fileLba
                    while (done < size) {
                        val chunk = layout.sector(src, s++)
                        val n = minOf(2048, size - done)
                        System.arraycopy(chunk, 0, out, done, minOf(n, chunk.size))
                        done += n
                    }
                    return out
                }
                p += len
            }
            lba++
            left -= 2048
        }
        return null
    }

    private fun le32(b: ByteArray, o: Int) =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8) or ((b[o + 2].toInt() and 0xFF) shl 16) or ((b[o + 3].toInt() and 0xFF) shl 24)
}
