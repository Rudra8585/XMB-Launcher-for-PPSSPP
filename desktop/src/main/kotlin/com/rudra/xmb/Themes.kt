package com.rudra.xmb

import java.util.Calendar

// Copied from the Android app's Support.kt, so the themes are the very same.
object Themes {
    class Palette(val name: String, val c0: Int, val c1: Int, val c2: Int)

    private fun shade(base: Int, f: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun tint(base: Int, t: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) + (255 - ((base shr s) and 0xFF)) * t).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun monthly(name: String, base: Int) = Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f))

    // The PSP's "Original" theme changes color every month.
    val months = listOf(
        monthly("January", 0xC4C4C8), monthly("February", 0xD8B81E), monthly("March", 0x6DBB18),
        monthly("April", 0xE6728A), monthly("May", 0x1E9C2A), monthly("June", 0x9A61C8),
        monthly("July", 0x00ACB4), monthly("August", 0x0F63D5), monthly("September", 0x7A3FB3),
        monthly("October", 0xD49416), monthly("November", 0x8D5A2B), monthly("December", 0xC82121),
    )

    // Sampled from the wave reference videos.
    val fixed = listOf(
        Palette("Blue", 0x0207B5, 0x0C85F3, 0x3EF0FB),
        Palette("Baby Blue", 0x39DAFA, 0x76F6FD, 0xB3FFFD),
        Palette("Lime Green", 0x40C805, 0x86E812, 0xBCFF4D),
        Palette("Violet", 0x260060, 0x3F00AA, 0xB900F6),
        Palette("White", 0xB8B6C4, 0xD6DEE8, 0xF4FAFE),
    )

    /** The colour of the "Custom" theme, set from Theme Settings › Custom Colour. */
    @Volatile var customBase = 0x2F7FD8

    fun custom(base: Int) = Palette("custom", shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f))

    val choices: List<Pair<String, String>> get() =
        listOf("original" to "Original") + fixed.map { it.name to it.name } + months.map { it.name to it.name } + ("custom" to "Custom Colour")

    /** [p] with its colours made richer (more saturated, a touch deeper), for Vibrant Mode. */
    fun vivid(p: Palette): Palette {
        fun boost(c: Int): Int {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c or 0xFF000000.toInt(), hsv)
            hsv[1] = (hsv[1] * 1.55f + 0.06f).coerceAtMost(1f)
            hsv[2] = (hsv[2] * 0.94f).coerceAtMost(1f)
            return android.graphics.Color.HSVToColor(hsv) and 0xFFFFFF
        }
        return Palette(p.name, boost(p.c0), boost(p.c1), boost(p.c2))
    }

    fun current(key: String): Palette {
        if (key == "original") return months[Calendar.getInstance().get(Calendar.MONTH)]
        if (key == "custom") return custom(customBase)
        return (fixed + months).firstOrNull { it.name == key } ?: months[Calendar.getInstance().get(Calendar.MONTH)]
    }

    /** The colour square the PSP shows beside a theme. */
    fun swatch(key: String): Int = 0xFF000000.toInt() or current(key).c1

    fun label(key: String) = choices.firstOrNull { it.first == key }?.second ?: "Original"
}
