package com.rudra.xmb

import java.util.Calendar

// Copied from the Android app's Support.kt, so the themes are the very same.
object Themes {
    /**
     * A theme colour. [c0]..[c2] are the Waves Modern gradient, dark to light. [k] is the PSP's own
     * backdrop for it (Classic and Original): first its corners (top left, top right, bottom left and
     * bottom middle, for its swatch), then the six colours the backdrop is made from: left and right
     * at the top, the middle and the bottom of the screen (see WaveShader's pspBack). [o] is its Original
     * background: its backdrop at the left and right, at the top, the middle and the bottom; then how much
     * the upper and the lower wave's sheet each add to it, and the softer light both gain further under their edges (128 a
     * channel is none).
     */
    class Palette(val name: String, val c0: Int, val c1: Int, val c2: Int, val k: IntArray, val o: IntArray = originalOf(k),
                  /** Its Waves Classic backdrop (ClassicWaves.GRID): nine colours, red, green and blue. */
                  val g: FloatArray = ClassicWaves.gridOf(k))

    private fun shade(base: Int, f: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun tint(base: Int, t: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) + (255 - ((base shr s) and 0xFF)) * t).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun mid(a: Int, b: Int): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) + ((b shr s) and 0xFF)) / 2
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A PSP colour from its measured backdrop; the modern gradient is made from its main colour. */
    private fun psp(name: String, vararg k: Int): Palette {
        val base = mid(k[0], k[1])
        return Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f), k, ORIGINAL[name] ?: originalOf(k),
            ClassicWaves.GRID[name] ?: ClassicWaves.gridOf(k))
    }

    /** An Original background for a colour the PSP doesn't have: its backdrop, with sheets a little lighter. */
    fun originalOf(k: IntArray) = intArrayOf(k[4], k[5], k[6], k[7], k[8], k[9], 0x989898, 0x8C8C8C, 0x949494)

    /**
     * The PSP's Original background for each colour (system software 6.61 in PPSSPP), fitted to its screen
     * colour by colour (see [Palette.o]).
     */
    private val ORIGINAL = mapOf(
        "Pink" to intArrayOf(0xF86078, 0xF599B6, 0xFD6E92, 0xFFA2C0, 0xFE90AF, 0xFEA9C6, 0x81A592, 0x808582, 0x80978D),
        "Hot Pink" to intArrayOf(0xFF1B3C, 0xF954A6, 0xFE2868, 0xFF59AF, 0xFF4891, 0xFE60BC, 0x7FAF90, 0x809488, 0x81AB90),
        "Crimson" to intArrayOf(0xB6000D, 0xFF0A79, 0xDB002D, 0xFF007C, 0xFF003B, 0xFF0081, 0x83C1AE, 0x849D94, 0x79C3AF),
        "Magenta" to intArrayOf(0xDD38AE, 0xA92586, 0xE03BB3, 0xC12796, 0xD338B2, 0xDB2899, 0x9CA199, 0x8E948F, 0x7FA99F),
        "Plum" to intArrayOf(0xB6008A, 0x630D48, 0xC5068C, 0x850073, 0xBF0C98, 0xAF036C, 0x9EA098, 0x989E98, 0x92AAA0),
        "Wine" to intArrayOf(0x870050, 0x3D0E21, 0xA00867, 0x61002F, 0xB32089, 0x8C0A46, 0xB2A8AC, 0x8E8B8B, 0xA4A0A1),
        "Lavender" to intArrayOf(0xADA5DE, 0xBEAFD5, 0xA2A1D8, 0xAB9ED5, 0x9A98D5, 0xA9A0DA, 0x8C8C8E, 0x959295, 0x9D9985),
        "Periwinkle" to intArrayOf(0x6C6AB8, 0x8A75C5, 0x5E5EA8, 0x7A71CE, 0x4C47A0, 0x6F6CC0, 0x949293, 0x9F9B9F, 0xA6A395),
        "Indigo" to intArrayOf(0x514293, 0x7A67B9, 0x3D3D87, 0x5D55BA, 0x414484, 0x5F5CB9, 0xB4AAAF, 0x868586, 0xA29B9A),
        "Mint" to intArrayOf(0x01D72A, 0x00F486, 0x00D546, 0x06F0A4, 0x01D654, 0x07E4A8, 0x8B9097, 0x878C8F, 0x8D899E),
        "Emerald" to intArrayOf(0x02B533, 0x01E5A3, 0x01B22F, 0x03E3A2, 0x03B62F, 0x04D1A0, 0x959B9D, 0x8C8E91, 0x9895A2),
        "Forest" to intArrayOf(0x008026, 0x0CC166, 0x038E27, 0x00C466, 0x00AD27, 0x02B06D, 0x9C9FA2, 0x919696, 0x9F9AA7),
        "Slate" to intArrayOf(0x443F60, 0x5E587C, 0x333050, 0x534F7B, 0x434261, 0x6B6998, 0xA0A1A1, 0x868687, 0x9B9B9D),
        "Dusk" to intArrayOf(0x312842, 0x443C52, 0x29263E, 0x342D4A, 0x2D2E48, 0x423F61, 0x9A9B9B, 0x939393, 0x9A999A),
        "Midnight" to intArrayOf(0x180C28, 0x171220, 0x160F2B, 0x020011, 0x211E3C, 0x111121, 0xA1A1A2, 0x8C8D8D, 0x9B9A9C),
        "Charcoal" to intArrayOf(0x2B2B3A, 0x4F4F5D, 0x131320, 0x141422, 0x1B1B28, 0x12121E, 0xA1A1A1, 0x858585, 0x999999),
        "Lilac" to intArrayOf(0xE7B9D6, 0xEEBFD5, 0xBAB3D8, 0xE0BADA, 0xC2B5D7, 0xB7ADD6, 0x808886, 0x92908E, 0x949290),
        "Steel" to intArrayOf(0x8993A1, 0xCDD6E5, 0x696D75, 0xA8ACB4, 0xADB8BD, 0xA3A8AD, 0x91908F, 0x848383, 0x939292),
        "Violet" to intArrayOf(0x881FFC, 0xFFC1FF, 0x1C00A9, 0xD358FF, 0x00105C, 0x5210F0, 0xBEA3A0, 0x616C73, 0x636476),
        "Rose" to intArrayOf(0xFB3A8E, 0xFFD4C5, 0xAB004D, 0xFF70A8, 0x780040, 0xE90896, 0xB999A5, 0x67746B, 0x647A61),
        "Gold" to intArrayOf(0xE0B200, 0xF1E792, 0xCA9402, 0xF8D938, 0xBA8006, 0xDDBA31, 0x9FA580, 0x7C797E, 0x655D79),
        "Khaki" to intArrayOf(0x987C47, 0xFBEECA, 0x5A3A0C, 0xF1DFB0, 0x533911, 0xEFE0B2, 0x9D9A88, 0x787B7F, 0x5C5864),
        "January" to intArrayOf(0xD2D2D2, 0xC3C3C3, 0xABABAB, 0xCCCCCC, 0xBBBCBC, 0xBDBEBE, 0x999998, 0x858585, 0x838383),
        "February" to intArrayOf(0xF0CD32, 0xF1E957, 0xE6C01A, 0xEDC73E, 0xE8CA2C, 0xE9C647, 0x8B9384, 0x8B9384, 0x819383),
        "March" to intArrayOf(0x98F419, 0xCAD620, 0x7EC40F, 0x9EEC0B, 0xA2EB00, 0x70DB00, 0x9B8A82, 0x8F8D80, 0xA18389),
        "April" to intArrayOf(0xF28FA6, 0xE6B7BE, 0xF3799C, 0xF0B7BF, 0xF16991, 0xF2949B, 0x8EAF8E, 0x80817F, 0x7F9884),
        "May" to intArrayOf(0x089C08, 0x10DA12, 0x09A10A, 0x0BDD08, 0x08B107, 0x09BE07, 0x979287, 0xA49B8A, 0xA8978B),
        "June" to intArrayOf(0xC968E5, 0xDC92F0, 0xA16CDC, 0xBD7DF6, 0xB16DF1, 0xAC6DEF, 0xA99A8C, 0x8F8A84, 0x989C7F),
        "July" to intArrayOf(0x00B092, 0x0BDACC, 0x00B9AE, 0x04E8DE, 0x03D9C3, 0x14D0E3, 0x9A9489, 0x968E89, 0xA1898C),
        "August" to intArrayOf(0x00002F, 0x1964CB, 0x1C53BC, 0x008BB2, 0x47A9D6, 0x16BAD6, 0x98A4A9, 0x89908E, 0x959677),
        "September" to intArrayOf(0xBE4CC4, 0x853591, 0xC050CE, 0xA638B2, 0xB05CBF, 0xB83FC4, 0xB890A0, 0x8D8589, 0x878F96),
        "October" to intArrayOf(0xECB91D, 0xE9A016, 0xEBB112, 0xF0AE17, 0xF0C604, 0xEFB61A, 0x8D9A81, 0x838880, 0x809E80),
        "November" to intArrayOf(0x724310, 0x74481B, 0x855B21, 0x84591D, 0x9E7A32, 0xA58037, 0x999082, 0x938C81, 0x998E7D),
        "December" to intArrayOf(0xF91C17, 0xF91E1A, 0xF61916, 0xFF1814, 0xF82317, 0xF71C17, 0x85A484, 0x809D84, 0x82B085),
    )

    /** A colour of the player's own: a backdrop made the way the PSP's are, a little paler to the right. */
    private fun ownColour(name: String, base: Int) = Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f),
        intArrayOf(base, tint(base, 0.14f), shade(base, 0.92f), tint(base, 0.08f),
            base, tint(base, 0.22f), shade(base, 0.85f), tint(base, 0.12f), shade(base, 0.78f), tint(base, 0.06f)))

    /**
     * Every colour in the PSP's Theme Settings › Color (system software 6.61), in its order, measured
     * from its screen: 22 colours, then the twelve that By Month goes through, January to December.
     */
    val colours = listOf(
        psp("Pink", 0xF5708B, 0xFA7E98, 0xFE87B0, 0xFF99BB, 0xF16F8B, 0xFE758F, 0xFD749C, 0xFF99B4, 0xFF86B0, 0xFFAFCB),
        psp("Hot Pink", 0xF9316B, 0xFF3B79, 0xFE48A1, 0xFF4FA7, 0xF62F69, 0xFF3A73, 0xFF2F82, 0xFF5096, 0xFF3F9A, 0xFF63BC),
        psp("Crimson", 0xC30030, 0xE50042, 0xF21B5D, 0xFB005A, 0xBA0031, 0xE70036, 0xDF0045, 0xFD0058, 0xF3004B, 0xFF0078),
        psp("Magenta", 0xDB39AE, 0xC22C99, 0xEA4ABE, 0xDE36AE, 0xE33DB5, 0xBD2993, 0xE43CB6, 0xC82B9B, 0xE63CB5, 0xD02CA0),
        psp("Plum", 0xB3028A, 0x8B0167, 0xD41699, 0xC00284, 0xC10296, 0x83015F, 0xC50290, 0x990177, 0xCD028E, 0xA70271),
        psp("Wine", 0x8B005E, 0x600035, 0xAC1582, 0x9D005F, 0x98006B, 0x59002C, 0x9E0070, 0x76003B, 0xA5006F, 0x8C0042),
        psp("Lavender", 0xA098CD, 0xB5AADA, 0x8779AE, 0x8D89C8, 0x9891C7, 0xBCAFDF, 0x8A83BD, 0xAAA4DE, 0x8277B1, 0x9FA1E4),
        psp("Periwinkle", 0x6C66B4, 0x7F74C6, 0x474690, 0x565FB1, 0x6561AD, 0x837ACF, 0x51539F, 0x787CD0, 0x42449A, 0x717FD2),
        psp("Indigo", 0x514493, 0x6C5AB7, 0x353D75, 0x434C9D, 0x473C85, 0x735FC8, 0x363A7F, 0x605BC8, 0x2F3978, 0x5A5FCB),
        psp("Mint", 0x00D935, 0x00E76B, 0x15CE61, 0x00DE7D, 0x00D326, 0x00EB73, 0x00D348, 0x00ED99, 0x00D15D, 0x00F1B5),
        psp("Emerald", 0x02B83D, 0x02D075, 0x16AB37, 0x02C255, 0x02B02D, 0x02D57A, 0x02AE2F, 0x02DD88, 0x02B130, 0x02DE96),
        psp("Forest", 0x007E2D, 0x00A64A, 0x15792F, 0x009D3C, 0x007024, 0x00AF4F, 0x007A28, 0x00BE56, 0x007C27, 0x00CC5F),
        psp("Slate", 0x444061, 0x565077, 0x383852, 0x444269, 0x3D3957, 0x5B5483, 0x323150, 0x575380, 0x31314F, 0x595787),
        psp("Dusk", 0x302941, 0x3C344F, 0x29283D, 0x2B2946, 0x2B253C, 0x403655, 0x242138, 0x3E3755, 0x202036, 0x3B3558),
        psp("Midnight", 0x191028, 0x160D24, 0x211E34, 0x0F0D26, 0x1A112A, 0x160C24, 0x100A25, 0x0B0A1C, 0x110D29, 0x090B1C),
        psp("Charcoal", 0x323240, 0x3D3D4B, 0x15151E, 0x00000D, 0x2D2D3C, 0x3E3E4D, 0x040411, 0x131321, 0x00000D, 0x00000D),
        psp("Lilac", 0xDCB7D7, 0xE7BCD9, 0xA7ADD6, 0xA3A9D5, 0xD8B5D6, 0xEABDD9, 0xA6ACD5, 0xC5B3D6, 0xA3AAD5, 0xA1A7D5),
        psp("Steel", 0x8C95A4, 0xAFB7C6, 0x99A3A8, 0x9BA2A6, 0x828A99, 0xB3BCCA, 0x6E7279, 0x92979E, 0x98A2A6, 0x9DA1A4),
        psp("Violet", 0x792BEE, 0xD57BFD, 0x1B1E7B, 0x130A92, 0x5A0FE7, 0xEA89FF, 0x14078F, 0x9328FF, 0x050E6C, 0x3804E2),
        psp("Rose", 0xEC3284, 0xFD91AC, 0x921547, 0xA50250, 0xE41275, 0xFFAEBC, 0x9C0241, 0xFA4C9C, 0x890032, 0xD90F92),
        psp("Gold", 0xD4A50C, 0xF3D73A, 0xBE8215, 0xCC960B, 0xCB9500, 0xFAE345, 0xC58A02, 0xEAC92A, 0xBF8101, 0xE3B920),
        psp("Khaki", 0xA58C5D, 0xCFBB8F, 0x664A20, 0x83683C, 0x997F50, 0xD3BD92, 0x725526, 0xB69F73, 0x624518, 0xBCA578),
        psp("January", 0xDDDDDD, 0xD9D9D9, 0xAFB0B1, 0xB5B6B6, 0xDEDEDE, 0xD7D7D7, 0xB6B6B6, 0xCAC9C9, 0xACACAD, 0xC3C4C3),
        psp("February", 0xF3DF45, 0xF4E149, 0xEDE447, 0xECDA3E, 0xF3DE41, 0xF3DD48, 0xE8C525, 0xEBCB3C, 0xEADC38, 0xEED44B),
        psp("March", 0x98E916, 0xB0E51C, 0xA2D328, 0x8FDF06, 0x90E716, 0xB7E91D, 0x8AC812, 0x88E106, 0x90CC07, 0x8DFF04),
        psp("April", 0xF18FA7, 0xEEA9B4, 0xF85A8C, 0xF4688E, 0xF286A2, 0xEEAFB8, 0xF56995, 0xEEA2B0, 0xF75688, 0xEF8295),
        psp("May", 0x0AA10A, 0x0AC20A, 0x1CA11C, 0x0AB50A, 0x0A950A, 0x0AC90A, 0x0A9F0A, 0x0ACE0A, 0x0AA10A, 0x0AD50A),
        psp("June", 0xB567C7, 0xD380F1, 0x7E68B7, 0x8D68E0, 0xA85EB4, 0xDF85FF, 0x9065BD, 0xBE7CFF, 0x7C63C2, 0x9F6DFF),
        psp("July", 0x00B49A, 0x01CFBA, 0x15BCBF, 0x04D0D3, 0x00AB90, 0x01D4C0, 0x00B8B1, 0x05E1D8, 0x00C2C2, 0x0CE8E9),
        psp("August", 0x000B5A, 0x093392, 0x44A0D3, 0x2AAAD6, 0x00034A, 0x0B379B, 0x1452B4, 0x0B8EC4, 0x309FD3, 0x1EBCDC),
        psp("September", 0xBA4EC4, 0xA038A8, 0xD066E3, 0xC352D5, 0xC555D1, 0x9B31A1, 0xC555D3, 0xAA37B6, 0xCB5ADE, 0xB544C6),
        psp("October", 0xECB61C, 0xEDAC17, 0xE6D419, 0xECC10D, 0xECB91D, 0xECAA17, 0xEEB60F, 0xEDAD18, 0xE8C907, 0xEEB616),
        psp("November", 0x774A18, 0x774A18, 0x9C7A38, 0x98742E, 0x784A18, 0x784A18, 0x886023, 0x8A6126, 0x98742E, 0x98742E),
        psp("December", 0xF51B17, 0xFD1A16, 0xE62724, 0xF91915, 0xF01B17, 0xFF1A16, 0xEF1915, 0xFF1915, 0xED1914, 0xFF1916),
    )

    /** By Month: the last twelve colours, one for each month. */
    val months = colours.takeLast(12)

    /** Colours earlier versions offered, and the PSP colour each one now shows. */
    private val renamed = mapOf("Blue" to "August", "Baby Blue" to "July", "Lime Green" to "March", "White" to "January")

    /** The colour of the "Custom" theme, set from Theme Settings › Custom Colour. */
    @Volatile var customBase = 0x2F7FD8

    fun custom(base: Int) = ownColour("custom", base)

    /** [key] as the picker lists it: a colour saved under an older name finds its row. */
    fun key(key: String) = renamed[key] ?: key

    /** The picker's rows, as on the PSP: By Month, every colour, then the player's own colour. */
    val choices: List<Pair<String, String>> get() =
        listOf("original" to "By Month") + colours.map { it.name to it.name } + ("custom" to "Custom Colour")

    /** [p] with its colours made richer (more saturated, a touch deeper), for Vibrant Mode. */
    fun vivid(p: Palette): Palette {
        fun boost(c: Int): Int {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c or 0xFF000000.toInt(), hsv)
            // Greys stay grey: a colour with almost no hue would otherwise be tinted red.
            if (hsv[1] >= 0.06f) hsv[1] = (hsv[1] * 1.22f + 0.03f).coerceAtMost(1f) // richer, still the same colour
            hsv[2] = (hsv[2] * 0.97f).coerceAtMost(1f)
            return android.graphics.Color.HSVToColor(hsv) and 0xFFFFFF
        }
        // The Classic patch's colours are boosted the same way (as far as they lie inside 0..1; any
        // overshoot is kept as it was).
        val g = p.g.copyOf()
        for (i in 0 until 9) {
            fun ch(c: Int) = (g[i * 3 + c].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val b = boost((ch(0) shl 16) or (ch(1) shl 8) or ch(2))
            for (c in 0 until 3) g[i * 3 + c] += ((b shr (16 - 8 * c)) and 255) / 255f - ch(c) / 255f
        }
        return Palette(p.name, boost(p.c0), boost(p.c1), boost(p.c2), IntArray(p.k.size) { boost(p.k[it]) },
            IntArray(p.o.size) { if (it >= 6) p.o[it] else boost(p.o[it]) }, g)
    }

    fun current(key: String): Palette {
        val month = months[Calendar.getInstance().get(Calendar.MONTH)]
        if (key == "original") return month
        if (key == "custom") return custom(customBase)
        val name = renamed[key] ?: key
        return colours.firstOrNull { it.name == name } ?: month
    }

    /** The colour square the PSP shows beside a theme. */
    fun swatch(key: String): Int = 0xFF000000.toInt() or current(key).k[0]

    /** The swatch's lighter corner: the PSP's squares shade from one to the other. */
    fun swatchLight(key: String): Int = 0xFF000000.toInt() or current(key).k[1]

    fun label(key: String) = choices.firstOrNull { it.first == (renamed[key] ?: key) }?.second ?: "By Month"
}
