package com.rudra.xmb.media

/**
 * A PSP game's animated icon (ICON1.PMF, PSMF): its H.264 video pulled out of the MPEG program stream and
 * splitsplit into access units, and its music if it has any. Shared by the phone (PmfPlayer, MediaCodec) and the PC (Windows' own decoder).
 */
object Psmf {
    class Units(val sps: ByteArray?, val pps: ByteArray?, val frames: List<ByteArray>)

    private val START = byteArrayOf(0, 0, 0, 1)

    /** Pulls the H.264 elementary stream (PES id 0xE0) out of a PSMF file. */
    fun demuxVideo(pmf: ByteArray) = demux(pmf, 0xE0, 0)

    /**
     * The music inside a PSMF file, as a SND0.AT3 would hold it (a RIFF of ATRAC3+), or null when it has none.
     * Some games (LittleBigPlanet) have no SND0.AT3 and keep their music in the moving icon instead.
     */
    fun music(pmf: ByteArray): ByteArray? {
        // Private stream 1; each packet starts with four bytes of its own.
        val es = demux(pmf, 0xBD, 4)
        // Frames of the ATRAC3+ stream: 0F D0, two bytes of settings, four unused, then the sound itself.
        if (es.size < 8 || es[0] != 0x0F.toByte() || es[1] != 0xD0.toByte()) return null
        val b2 = es[2].toInt() and 0xFF
        val size = ((((b2 and 3) shl 8) or (es[3].toInt() and 0xFF)) * 8) + 8
        val channels = when ((b2 shr 2) and 7) { 1 -> 1; 2 -> 2; else -> return null }
        val rate = when (b2 shr 5) { 0 -> 32000; 1 -> 44100; 2 -> 48000; else -> return null }
        val sound = java.io.ByteArrayOutputStream(es.size)
        var o = 0
        while (o + 8 + size <= es.size && es[o] == 0x0F.toByte() && es[o + 1] == 0xD0.toByte()) {
            sound.write(es, o + 8, size)
            o += 8 + size
        }
        if (sound.size() == 0) return null
        val out = java.nio.ByteBuffer.allocate(68 + sound.size()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(60 + sound.size()).put("WAVEfmt ".toByteArray()).putInt(40)
        out.putShort(0xFFFE.toShort()).putShort(channels.toShort()).putInt(rate).putInt((rate.toLong() * size / 2048).toInt())
        out.putShort(size.toShort()).putShort(0).putShort(22).putShort(2048).putInt(if (channels == 2) 3 else 4)
        for (v in ATRAC3PLUS) out.put(v.toByte())
        out.put("data".toByteArray()).putInt(sound.size()).put(sound.toByteArray())
        return out.array()
    }

    private val ATRAC3PLUS = intArrayOf(0xBF, 0xAA, 0x23, 0xE9, 0x58, 0xCB, 0x71, 0x44, 0xA1, 0x19, 0xFF, 0xFA, 0x01, 0xE4, 0xCE, 0x62)

    /** The stream of the packets called [want], leaving out the first [skip] bytes of each. */
    private fun demux(pmf: ByteArray, want: Int, skip: Int): ByteArray {
        fun be32(o: Int) = ((pmf[o].toInt() and 0xFF) shl 24) or ((pmf[o + 1].toInt() and 0xFF) shl 16) or
            ((pmf[o + 2].toInt() and 0xFF) shl 8) or (pmf[o + 3].toInt() and 0xFF)
        var o = 0
        var end = pmf.size
        if (pmf.size > 16 && String(pmf, 0, 4, Charsets.US_ASCII) == "PSMF") {
            o = be32(8)
            end = minOf(pmf.size, o + be32(12))
        }
        val es = java.io.ByteArrayOutputStream(pmf.size)
        while (o + 4 <= end) {
            if (pmf[o] != 0.toByte() || pmf[o + 1] != 0.toByte() || pmf[o + 2] != 1.toByte()) { o++; continue }
            val id = pmf[o + 3].toInt() and 0xFF
            when {
                id == 0xBA -> { // MPEG-2 pack header
                    val stuffing = if (o + 13 < end) pmf[o + 13].toInt() and 7 else 0
                    o += 14 + stuffing
                }
                id == 0xB9 -> o += 4
                id >= 0xBB && o + 6 <= end -> {
                    val len = ((pmf[o + 4].toInt() and 0xFF) shl 8) or (pmf[o + 5].toInt() and 0xFF)
                    if (id == want && o + 9 <= end) {
                        val hdr = pmf[o + 8].toInt() and 0xFF
                        val payload = o + 9 + hdr + skip
                        val stop = minOf(end, o + 6 + len)
                        if (stop > payload) es.write(pmf, payload, stop - payload)
                    }
                    o += 6 + len
                }
                else -> o += 4
            }
        }
        return es.toByteArray()
    }

    /** Splits an Annex-B stream into decoder access units. */
    fun accessUnits(es: ByteArray): Units {
        val nals = ArrayList<IntArray>() // [start of payload, end]
        var i = 0
        var start = -1
        while (i + 3 <= es.size) {
            if (es[i] == 0.toByte() && es[i + 1] == 0.toByte() && es[i + 2] == 1.toByte()) {
                if (start >= 0) {
                    var e = i
                    while (e > start && es[e - 1] == 0.toByte()) e--
                    nals += intArrayOf(start, e)
                }
                start = i + 3
                i += 3
            } else i++
        }
        if (start >= 0 && start < es.size) nals += intArrayOf(start, es.size)

        var sps: ByteArray? = null
        var pps: ByteArray? = null
        val frames = ArrayList<ByteArray>()
        val cur = java.io.ByteArrayOutputStream()
        var hasSlice = false
        // Non-slice NALs (SPS/PPS/SEI) only end an access unit that already has a slice;
        // otherwise they stay as the prefix of the next one.
        fun flush() {
            if (!hasSlice) return
            frames += cur.toByteArray()
            cur.reset(); hasSlice = false
        }
        for ((s, e) in nals) {
            if (e <= s) continue
            val type = es[s].toInt() and 0x1F
            val firstMbZero = e > s + 1 && (es[s + 1].toInt() and 0x80) != 0
            when (type) {
                7 -> { if (sps == null) sps = es.copyOfRange(s, e); flush() }
                8 -> { if (pps == null) pps = es.copyOfRange(s, e); flush() }
                9, 6 -> flush()
                1, 5 -> if (hasSlice && firstMbZero) flush()
            }
            if (type == 9) continue
            cur.write(START); cur.write(es, s, e - s)
            if (type == 1 || type == 5) hasSlice = true
        }
        flush()
        return Units(sps, pps, frames)
    }
}

/** Tiny SPS parser for the picture size. */
object H264 {
    private class Bits(val b: ByteArray) {
        var pos = 0
        fun bit(): Int { val v = (b[pos shr 3].toInt() shr (7 - (pos and 7))) and 1; pos++; return v }
        fun bits(n: Int): Int { var v = 0; repeat(n) { v = (v shl 1) or bit() }; return v }
        fun ue(): Int { var z = 0; while (bit() == 0 && z < 32) z++; return (1 shl z) - 1 + bits(z) }
        fun se(): Int { val v = ue(); return if (v and 1 == 1) (v + 1) / 2 else -(v / 2) }
    }

    fun spsSize(sps: ByteArray): Pair<Int, Int>? = try {
        // Strip emulation-prevention bytes.
        val raw = java.io.ByteArrayOutputStream()
        var zeros = 0
        for (i in 1 until sps.size) {
            val v = sps[i].toInt() and 0xFF
            if (zeros >= 2 && v == 3) { zeros = 0; continue }
            zeros = if (v == 0) zeros + 1 else 0
            raw.write(v)
        }
        val r = Bits(raw.toByteArray())
        val profile = r.bits(8); r.bits(16); r.ue()
        if (profile in setOf(100, 110, 122, 244, 44, 83, 86, 118, 128)) {
            val chroma = r.ue(); if (chroma == 3) r.bit()
            r.ue(); r.ue(); r.bit()
            if (r.bit() == 1) repeat(if (chroma != 3) 8 else 12) { idx ->
                if (r.bit() == 1) {
                    var last = 8; var next = 8
                    repeat(if (idx < 6) 16 else 64) { if (next != 0) { next = (last + r.se() + 256) % 256 }; if (next != 0) last = next }
                }
            }
        }
        r.ue()
        val poc = r.ue()
        if (poc == 0) r.ue() else if (poc == 1) { r.bit(); r.se(); r.se(); repeat(r.ue()) { r.se() } }
        r.ue(); r.bit()
        val wMbs = r.ue() + 1
        val hMapUnits = r.ue() + 1
        val frameMbsOnly = r.bit()
        if (frameMbsOnly == 0) r.bit()
        r.bit()
        var w = wMbs * 16
        var h = (2 - frameMbsOnly) * hMapUnits * 16
        if (r.bit() == 1) {
            val l = r.ue(); val rr = r.ue(); val t = r.ue(); val bt = r.ue()
            w -= (l + rr) * 2; h -= (t + bt) * 2 * (2 - frameMbsOnly)
        }
        w to h
    } catch (e: Exception) { null }
}
