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
     * the waves' sheets add to it, and how much more just under their edge (128 a channel is none).
     */
    class Palette(val name: String, val c0: Int, val c1: Int, val c2: Int, val k: IntArray, val o: IntArray = originalOf(k))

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
        return Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f), k, ORIGINAL[name] ?: originalOf(k))
    }

    /** An Original background for a colour the PSP doesn't have: its backdrop, with sheets a little lighter. */
    fun originalOf(k: IntArray) = intArrayOf(k[4], k[5], k[6], k[7], k[8], k[9], 0x9E9E9E, 0x737373, 0x808080)

    /**
     * The PSP's Original background for each colour (system software 6.61 in PPSSPP), fitted to its screen
     * colour by colour (see [Palette.o]).
     */
    private val ORIGINAL = mapOf(
        "Pink" to intArrayOf(0xF86279, 0xF499B6, 0xFD698F, 0xFFA6C3, 0xFFA7BD, 0xFFC5D7, 0x80AB94, 0x817078, 0x808080),
        "Hot Pink" to intArrayOf(0xFD2F58, 0xFA4B9C, 0xFE1D6F, 0xFF60AD, 0xFF69A1, 0xFFA1D1, 0x7FBE97, 0x806071, 0x808080),
        "Crimson" to intArrayOf(0xB8061C, 0xFE0A74, 0xDB0029, 0xFF0075, 0xFF2F5F, 0xF961C0, 0x84D0BB, 0x86656B, 0x808080),
        "Magenta" to intArrayOf(0xDC3AB0, 0xAA2989, 0xE437B1, 0xBF2091, 0xD260D0, 0xDC4FB6, 0xA9AFA3, 0x7A686E, 0x808080),
        "Plum" to intArrayOf(0xB4008B, 0x68114D, 0xC6058B, 0x81006D, 0xD643C2, 0xBC1C7E, 0xB3B8AC, 0x757176, 0x808080),
        "Wine" to intArrayOf(0x79004A, 0x471727, 0xC02087, 0x4C001A, 0xF962D6, 0xC63777, 0xA49C9C, 0x808284, 0x808080),
        "Lavender" to intArrayOf(0xA09AD1, 0xC4B4D9, 0x9994CA, 0xABA0DB, 0xAFA0D4, 0xB6AFD6, 0xAAA6AA, 0x6F7175, 0x808080),
        "Periwinkle" to intArrayOf(0x6E6BBC, 0x8C78C6, 0x6065AC, 0x766DCD, 0x7772C1, 0x908DD1, 0xB8B0B4, 0x6F7170, 0x808080),
        "Indigo" to intArrayOf(0x56469E, 0x7E6ABF, 0x41418F, 0x6057BE, 0x6363A3, 0x7D76D2, 0xC3B6BD, 0x676C68, 0x808080),
        "Mint" to intArrayOf(0x00DA28, 0x0AEC99, 0x00D440, 0x00F3B2, 0x07EA6F, 0x0EE6D9, 0x9997A9, 0x777C6F, 0x808080),
        "Emerald" to intArrayOf(0x02BB37, 0x0ADBA4, 0x00AE26, 0x02E4AF, 0x0DCE42, 0x1EDACF, 0xA8A9B5, 0x72766D, 0x808080),
        "Forest" to intArrayOf(0x02812F, 0x07BD61, 0x00711A, 0x03D46F, 0x14A946, 0x2FE6A5, 0xAAADB5, 0x6A6F63, 0x808080),
        "Slate" to intArrayOf(0x4D476D, 0x5C5679, 0x2F2D4E, 0x524E79, 0x626084, 0x8D8BBD, 0xA2A3A3, 0x757473, 0x808080),
        "Dusk" to intArrayOf(0x342B46, 0x484057, 0x27243C, 0x312947, 0x50506C, 0x666286, 0xA5A6A6, 0x727271, 0x808080),
        "Midnight" to intArrayOf(0x170C27, 0x1C1625, 0x16102B, 0x000009, 0x474464, 0x2F2E42, 0xA7A7A8, 0x7D7D7E, 0x808080),
        "Charcoal" to intArrayOf(0x262634, 0x525260, 0x1C1C2A, 0x0F0F1D, 0x42424F, 0x32323F, 0x9F9F9F, 0x828282, 0x808080),
        "Lilac" to intArrayOf(0xEDBBD8, 0xF0C0D7, 0xBCB3D7, 0xDEB9D9, 0xDBC9E9, 0xCBBDE6, 0x949B97, 0x7E7878, 0x808080),
        "Steel" to intArrayOf(0x8C95A4, 0xCCD4E3, 0x656971, 0xAAAFB7, 0xC6D2D7, 0xC2C7CB, 0x8F8D8D, 0x808181, 0x808080),
        "Violet" to intArrayOf(0x851CFA, 0xFFC1FF, 0x2300AE, 0xD258FF, 0x00004F, 0x1F00DB, 0xA79499, 0xB6A692, 0x808080),
        "Rose" to intArrayOf(0xF83A8D, 0xFCCEC0, 0xB10052, 0xFF75A8, 0x5B0021, 0xD00078, 0xA78F95, 0xA596AF, 0x808080),
        "Gold" to intArrayOf(0xDDB000, 0xF0E692, 0xCF9802, 0xFADB38, 0x9F5F00, 0xE0BC30, 0x95957E, 0x9CB788, 0x808080),
        "Khaki" to intArrayOf(0x9D8350, 0xF4E7C3, 0x6B4D20, 0xF1DEAD, 0x452A0A, 0xDDCA9F, 0x86857D, 0xA6AA9B, 0x808080),
        "January" to intArrayOf(0xD3D3D3, 0xBABABB, 0xAAAAAA, 0xDCDCDB, 0xD3D3D2, 0xD4D4D3, 0x929292, 0x868686, 0x808080),
        "February" to intArrayOf(0xF2DC3F, 0xEBD649, 0xE4B519, 0xF0D341, 0xEEE437, 0xEBE24A, 0x93A184, 0x7F767E, 0x808080),
        "March" to intArrayOf(0x9BF41A, 0xCDD721, 0x79C30E, 0x99EB0A, 0xCBEE0B, 0x98DD06, 0xA79882, 0x727280, 0x808080),
        "April" to intArrayOf(0xF390A7, 0xE6B9BE, 0xF3799A, 0xEFB3BF, 0xF18494, 0xF2A79C, 0x8DB68F, 0x81707C, 0x808080),
        "May" to intArrayOf(0x099D08, 0x10D711, 0x09A20A, 0x09D907, 0x29CA0F, 0x2CCC11, 0xC8B494, 0x596374, 0x808080),
        "June" to intArrayOf(0xC36AD3, 0xDD8FF7, 0x9060C9, 0xCB87FF, 0xBA7DED, 0xCD8FF8, 0xBAA88B, 0x6C6A86, 0x808080),
        "July" to intArrayOf(0x00B395, 0x0FDDCF, 0x00B9AD, 0x00E8DD, 0x2DE1D8, 0x42D7F7, 0xA5A58D, 0x7D7379, 0x808080),
        "August" to intArrayOf(0x000032, 0x165FBF, 0x235BC4, 0x008AC0, 0x6EE3EC, 0x37E4E9, 0x949D9F, 0x7D808D, 0x808080),
        "September" to intArrayOf(0xBF47C3, 0x853390, 0xBE4CCB, 0xA435B0, 0xB06FD4, 0xB851DA, 0xCC96AD, 0x74796E, 0x808080),
        "October" to intArrayOf(0xECBC1D, 0xEA9F15, 0xEBA913, 0xF1B216, 0xF0D402, 0xEFE51B, 0x90A081, 0x7E7280, 0x808080),
        "November" to intArrayOf(0x744513, 0x754819, 0x825920, 0x80571E, 0xAE8534, 0xB88C37, 0xAB9A82, 0x727A83, 0x808080),
        "December" to intArrayOf(0xF81B16, 0xFA221B, 0xF61A16, 0xFF0F13, 0xFB681F, 0xF82A19, 0x85BE88, 0x7F647D, 0x808080),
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
        return Palette(p.name, boost(p.c0), boost(p.c1), boost(p.c2), IntArray(p.k.size) { boost(p.k[it]) },
            IntArray(p.o.size) { if (it >= 6) p.o[it] else boost(p.o[it]) })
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
