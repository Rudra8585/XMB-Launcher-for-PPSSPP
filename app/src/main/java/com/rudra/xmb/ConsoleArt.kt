package com.rudra.xmb

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface

/**
 * Plain white line-art of each console's hardware (its handheld, or its controller for a home
 * console) and of its game media (cartridge, card or disc), drawn in the style of the XMB's own
 * icons. Only generic shapes are drawn: no logos, brand names or copied artwork.
 */
class ConsoleArt(private val c: Canvas, n: Int) {
    private val k = n / 100f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }
    private fun p(hole: Boolean) = if (hole) cut else fill

    private fun rr(l: Float, t: Float, r: Float, b: Float, rad: Float, hole: Boolean = false) =
        c.drawRoundRect(RectF(l * k, t * k, r * k, b * k), rad * k, rad * k, p(hole))

    private fun circle(x: Float, y: Float, r: Float, hole: Boolean = false) = c.drawCircle(x * k, y * k, r * k, p(hole))

    /** A cut-out ring, e.g. an analog stick seen from above. */
    private fun stick(x: Float, y: Float, r: Float) { circle(x, y, r, true); circle(x, y, r * 0.55f) }

    private fun dpad(x: Float, y: Float, s: Float, hole: Boolean = true) {
        val a = s * 0.34f
        rr(x - s, y - a, x + s, y + a, a * 0.4f, hole)
        rr(x - a, y - s, x + a, y + s, a * 0.4f, hole)
    }

    private fun poly(vararg pts: Float, hole: Boolean = false) {
        val path = Path()
        path.moveTo(pts[0] * k, pts[1] * k)
        var i = 2
        while (i < pts.size) { path.lineTo(pts[i] * k, pts[i + 1] * k); i += 2 }
        path.close()
        c.drawPath(path, p(hole))
    }

    /** Four face buttons in a diamond around ([x], [y]). */
    private fun diamond(x: Float, y: Float, d: Float, r: Float) {
        circle(x, y - d, r, true); circle(x, y + d, r, true); circle(x - d, y, r, true); circle(x + d, y, r, true)
    }

    private fun text(s: String, x: Float, y: Float, size: Float, room: Float, hole: Boolean = false) {
        val t = Paint(p(hole)).apply {
            textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD; textSize = size * k
        }
        val w = t.measureText(s)
        if (w > room * k) t.textScaleX = room * k / w
        c.drawText(s, x * k, y * k - (t.ascent() + t.descent()) / 2, t)
    }

    /** The console's hardware. */
    fun device(con: Console) {
        // Drawn in the top 80 units: moved down to sit in the middle.
        c.save()
        c.translate(0f, 9f * k)
        drawDevice(con)
        c.restore()
    }

    private fun drawDevice(con: Console) {
        when (con) {
            Console.GB, Console.GBC -> {
                if (con == Console.GB) {
                    // Upright handheld with the one rounder corner.
                    val path = Path().apply {
                        addRoundRect(RectF(30 * k, 4 * k, 70 * k, 76 * k), floatArrayOf(4 * k, 4 * k, 4 * k, 4 * k, 14 * k, 14 * k, 4 * k, 4 * k), Path.Direction.CW)
                    }
                    c.drawPath(path, fill)
                } else rr(31f, 4f, 69f, 76f, 7f)
                rr(35f, 9f, 65f, 37f, 3f, true)
                dpad(40f, 51f, 6.5f)
                circle(62f, 48f, 3.6f, true); circle(55f, 53f, 3.6f, true)
                rr(42f, 64f, 48f, 66.5f, 1.2f, true); rr(52f, 64f, 58f, 66.5f, 1.2f, true)
            }
            Console.GBA -> {
                rr(6f, 22f, 94f, 66f, 20f)
                rr(31f, 27f, 69f, 58f, 3f, true)
                dpad(18f, 42f, 6.5f)
                circle(84f, 38f, 3.8f, true); circle(77f, 45f, 3.8f, true)
                circle(18f, 57f, 1.6f, true); circle(23f, 59f, 1.6f, true)
            }
            Console.GG -> {
                rr(4f, 20f, 96f, 68f, 22f)
                rr(33f, 26f, 67f, 60f, 4f, true)
                dpad(17f, 44f, 7f)
                circle(78f, 48f, 4.2f, true); circle(87f, 41f, 4.2f, true)
            }
            Console.LYNX -> {
                rr(2f, 24f, 98f, 66f, 9f)
                rr(29f, 29f, 71f, 61f, 3f, true)
                dpad(15f, 45f, 7f)
                circle(85f, 38f, 3.8f, true); circle(85f, 52f, 3.8f, true)
            }
            Console.NGP -> {
                rr(8f, 20f, 92f, 68f, 24f)
                rr(35f, 26f, 65f, 54f, 3f, true)
                stick(21f, 44f, 6.5f)
                circle(80f, 40f, 4f, true); circle(73f, 49f, 4f, true)
                rr(44f, 59f, 56f, 61.5f, 1.2f, true)
            }
            Console.WSWAN -> {
                rr(6f, 22f, 94f, 66f, 11f)
                rr(29f, 27f, 71f, 58f, 3f, true)
                dpad(17f, 44f, 6.5f)
                circle(85f, 41f, 3.6f, true); circle(80f, 50f, 3.6f, true)
            }
            Console.VB -> {
                // A goggle headset on its stand.
                rr(12f, 14f, 88f, 46f, 9f)
                rr(19f, 21f, 47f, 38f, 6f, true); rr(53f, 21f, 81f, 38f, 6f, true)
                rr(46f, 44f, 54f, 66f, 2f)
                poly(30f, 66f, 70f, 66f, 76f, 74f, 24f, 74f)
            }
            Console.NDS, Console.N3DS -> {
                val wide = con == Console.N3DS
                val l = if (wide) 18f else 23f
                val r = 100f - l
                rr(l, 4f, r, 37f, 4f)
                if (wide) rr(l + 4f, 8f, r - 4f, 33f, 2f, true) else rr(33f, 8f, 67f, 33f, 2f, true)
                rr(l, 40f, r, 76f, 4f)
                rr(36f, 44f, 64f, 68f, 2f, true)
                if (wide) { stick(26.5f, 49f, 4.5f); dpad(26.5f, 63f, 4.2f) } else dpad(29.5f, 55f, 4.8f)
                diamond(if (wide) 73.5f else 70.5f, 56f, 4.2f, 1.9f)
            }
            Console.SWITCH -> {
                rr(6f, 16f, 23f, 70f, 8f); rr(77f, 16f, 94f, 70f, 8f)
                rr(25f, 16f, 75f, 70f, 2f)
                rr(28.5f, 20f, 71.5f, 66f, 1.5f, true)
                // The square edges against the screen.
                rr(16f, 16f, 23f, 70f, 0f); rr(77f, 16f, 84f, 70f, 0f)
                stick(14.5f, 30f, 4f); diamond(14.5f, 49f, 3.5f, 1.6f)
                diamond(85.5f, 30f, 3.5f, 1.6f); stick(85.5f, 49f, 4f)
            }
            Console.NES, Console.SMS, Console.PCE -> {
                rr(6f, 28f, 94f, 62f, if (con == Console.PCE) 12f else 3f)
                dpad(22f, 45f, 9f)
                if (con == Console.SMS) {
                    rr(64f, 40f, 74f, 50f, 2f, true); rr(78f, 40f, 88f, 50f, 2f, true)
                } else {
                    circle(70f, 48f, 5f, true); circle(83f, 48f, 5f, true)
                    if (con == Console.PCE) { rr(66f, 33f, 74f, 36f, 1f, true); rr(79f, 33f, 87f, 36f, 1f, true) }
                    rr(40f, 46f, 48f, 50f, 2f, true); rr(52f, 46f, 60f, 50f, 2f, true)
                }
            }
            Console.SNES, Console.SATURN -> {
                circle(26f, 46f, 19f); circle(74f, 46f, 19f); rr(26f, 30f, 74f, 62f, 0f)
                dpad(26f, 46f, 9f)
                if (con == Console.SNES) diamond(74f, 46f, 7f, 3.4f)
                else {
                    for (i in 0..2) { circle(64f + i * 8f, 41f - i * 2f, 2.6f, true); circle(66f + i * 8f, 50f - i * 2f, 3.2f, true) }
                }
                rr(41f, 47f, 48f, 50.5f, 1.7f, true); rr(52f, 47f, 59f, 50.5f, 1.7f, true)
            }
            Console.GENESIS, Console.SEGACD, Console.S32X, Console.T3DO -> {
                // A crescent pad: wide body, rounder at the grips.
                rr(6f, 26f, 94f, 64f, 19f)
                circle(24f, 45f, 11f, true); circle(24f, 45f, 9f); dpad(24f, 45f, 8f)
                if (con == Console.GENESIS || con == Console.T3DO) {
                    for (i in 0..2) circle(62f + i * 10f, 52f - i * 5f, 4.2f, true)
                } else {
                    for (i in 0..2) { circle(62f + i * 9f, 52f - i * 4f, 3.4f, true); circle(64f + i * 9f, 42f - i * 4f, 2.4f, true) }
                }
                rr(44f, 34f, 54f, 38f, 2f, true)
            }
            Console.N64 -> {
                rr(10f, 24f, 90f, 46f, 10f)
                rr(12f, 32f, 30f, 72f, 9f); rr(41f, 36f, 59f, 78f, 9f); rr(70f, 32f, 88f, 72f, 9f)
                dpad(21f, 36f, 5.5f)
                stick(50f, 50f, 5f)
                circle(72f, 40f, 3f, true); circle(66f, 34f, 3f, true)
                diamond(81f, 37f, 4f, 1.8f)
            }
            Console.GAMECUBE -> {
                rr(14f, 26f, 86f, 56f, 15f)
                circle(25f, 58f, 13f); circle(75f, 58f, 13f)
                stick(27f, 40f, 6.5f)
                circle(72f, 40f, 6f, true); circle(62f, 47f, 3f, true)
                rr(78f, 29f, 86f, 33f, 2f, true); rr(66f, 30f, 70f, 36f, 2f, true)
                dpad(39f, 55f, 4.5f); stick(61f, 60f, 4.5f)
            }
            Console.WII -> {
                // An upright remote.
                rr(39f, 2f, 61f, 80f, 9f)
                dpad(50f, 15f, 6.5f)
                circle(50f, 31f, 4.6f, true)
                for (i in 0..2) circle(43f + i * 7f, 46f, 1.8f, true)
                circle(50f, 63f, 2.8f, true); circle(50f, 71f, 2.8f, true)
            }
            Console.WIIU -> {
                rr(4f, 20f, 96f, 70f, 13f)
                rr(25f, 24f, 75f, 66f, 2f, true)
                stick(14f, 31f, 4.2f); dpad(14f, 51f, 5f)
                stick(86f, 31f, 4.2f); diamond(86f, 51f, 4.2f, 1.9f)
            }
            Console.DREAMCAST -> {
                rr(12f, 22f, 88f, 52f, 14f)
                rr(14f, 38f, 34f, 76f, 10f); rr(66f, 38f, 86f, 76f, 10f)
                rr(41f, 26f, 59f, 46f, 3f, true)
                stick(25f, 33f, 5f); dpad(25f, 51f, 5f)
                diamond(75f, 38f, 5f, 2.4f)
            }
            Console.NEOGEO -> {
                // An arcade stick.
                rr(6f, 46f, 94f, 74f, 5f)
                rr(22f, 22f, 27f, 50f, 2.5f); circle(24.5f, 20f, 8f)
                circle(46f, 62f, 4.2f, true); circle(57f, 57f, 4.2f, true); circle(68f, 57f, 4.2f, true); circle(79f, 62f, 4.2f, true)
            }
            Console.ARCADE -> {
                // A cabinet.
                poly(28f, 4f, 72f, 4f, 72f, 13f, 68f, 15f, 68f, 40f, 75f, 49f, 75f, 78f, 25f, 78f, 25f, 49f, 32f, 40f, 32f, 15f, 28f, 13f)
                rr(36f, 18f, 64f, 38f, 2f, true)
                rr(33f, 7f, 67f, 11f, 1.5f, true)
                circle(37f, 46f, 2.4f, true); circle(56f, 46f, 2.2f, true); circle(63f, 46f, 2.2f, true)
                rr(42f, 60f, 58f, 64f, 1f, true)
            }
            Console.A2600, Console.A7800 -> {
                // A joystick.
                rr(24f, 50f, 76f, 78f, 6f)
                if (con == Console.A2600) {
                    rr(46.5f, 12f, 53.5f, 58f, 3.5f)
                    circle(33f, 56f, 4f, true)
                } else {
                    rr(42f, 12f, 58f, 56f, 8f)
                    circle(31f, 64f, 3.6f, true); circle(69f, 64f, 3.6f, true)
                }
            }
            Console.JAGUAR -> {
                rr(14f, 4f, 86f, 78f, 15f)
                dpad(31f, 21f, 7f)
                for (i in 0..2) circle(59f + i * 8f, 27f - i * 4f, 3.3f, true)
                for (row in 0..3) for (col in 0..2) rr(37f + col * 9f, 39f + row * 9f, 44f + col * 9f, 45f + row * 9f, 1.2f, true)
            }
            Console.MSX -> {
                // A home computer's keyboard.
                rr(4f, 26f, 96f, 70f, 4f)
                rr(60f, 30f, 88f, 34f, 1f, true)
                for (row in 0..3) for (col in 0..9) rr(10f + col * 8.2f + row * 1.6f, 39f + row * 7f, 15.5f + col * 8.2f + row * 1.6f, 44f + row * 7f, 1f, true)
                rr(28f, 63f, 68f, 66f, 1f, true)
            }
            Console.WINDOWS -> {
                // A PC monitor on its stand.
                rr(8f, 10f, 92f, 62f, 4f)
                rr(13f, 15f, 87f, 55f, 1.5f, true)
                rr(45f, 60f, 55f, 72f, 0f)
                rr(30f, 70f, 70f, 76f, 3f)
            }
            else -> rr(18f, 18f, 82f, 70f, 10f)
        }
    }

    /** The console's game media (cartridge, card or disc), with its short name on the label. */
    fun media(con: Console) {
        when (con) {
            Console.GAMECUBE, Console.WII, Console.WIIU, Console.SEGACD, Console.SATURN, Console.DREAMCAST, Console.T3DO, Console.WINDOWS -> {
                val r = if (con == Console.GAMECUBE) 31f else 38f
                circle(50f, 50f, r)
                circle(50f, 50f, 7f, true)
                circle(50f, 50f, 12f, true); circle(50f, 50f, 10.5f); circle(50f, 50f, 7f, true)
                text(con.short, 50f, 50f - r * 0.6f, 12f, r * 1.1f, true)
            }
            Console.NDS, Console.N3DS, Console.SWITCH, Console.PCE, Console.LYNX -> {
                // A small card with a cut corner.
                poly(26f, 16f, 66f, 16f, 74f, 24f, 74f, 84f, 26f, 84f)
                rr(31f, 28f, 69f, 66f, 3f, true)
                text(con.short, 50f, 47f, 15f, 34f)
                for (i in 0..4) rr(32f + i * 8f, 74f, 36f + i * 8f, 82f, 1f, true)
            }
            else -> {
                // A cartridge: grip ridges along the top, a label on the face.
                rr(18f, 10f, 82f, 86f, 4f)
                for (i in 0..5) rr(24f + i * 9f, 14f, 30f + i * 9f, 16.5f, 1f, true)
                rr(25f, 26f, 75f, 70f, 3f, true)
                text(con.short, 50f, 48f, 17f, 44f)
                rr(36f, 78f, 64f, 82f, 2f, true)
            }
        }
    }
}
