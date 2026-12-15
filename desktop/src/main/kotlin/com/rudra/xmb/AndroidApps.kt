package com.rudra.xmb

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * A program in the bubble tabs. [pkg] is what opens it: on the PC, its Start menu shortcut. [art] is the
 * bare picture (cut to a circle inside the bead), [icon] the finished bubble.
 */
class AndroidApp(val pkg: String, val label: String, val art: Bitmap, val icon: Bitmap)

/** The bubbles' glass, the same as the phone's (AndroidApps' drawing half). */
class AndroidApps {
    companion object {
        const val SIZE = 256
        private var glassCache: Bitmap? = null

        /** The bead's radius inside a square of side [n]. */
        fun radius(n: Float) = n / 2f - 2f * n / 128f

        /** A program's icon on the pale backing the phone gives icons that aren't full tiles. */
        fun artFor(icon: Bitmap?): Bitmap {
            val n = SIZE
            val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            p.shader = LinearGradient(0f, 0f, 0f, n.toFloat(), 0xFFF4F6FA.toInt(), 0xFFCFD5DE.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p)
            p.shader = null
            if (icon != null) {
                val inset = n / 2f * 0.34f
                c.drawBitmap(icon, null, RectF(inset, inset, n - inset, n - inset), p)
            }
            return b
        }

        /** A finished bubble for lists that don't animate: the art inside the glass. */
        fun compose(art: Bitmap): Bitmap {
            val n = SIZE
            val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val r = radius(n.toFloat())
            val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            c.save()
            c.clipPath(Path().apply { addCircle(n / 2f, n / 2f, r, Path.Direction.CW) })
            c.drawBitmap(art, null, RectF(0f, 0f, n.toFloat(), n.toFloat()), p)
            c.restore()
            c.drawBitmap(glass(n), 0f, 0f, p)
            return b
        }

        /** The glass bead laid over the art, the same for every bubble (as on the phone). */
        @Synchronized
        fun glass(n: Int = SIZE): Bitmap {
            glassCache?.let { if (it.width == n) return it }
            val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            val cx = n / 2f
            val cy = n / 2f
            val r = radius(n.toFloat())
            val k = n / 128f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.save()
            c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
            p.shader = RadialGradient(cx, cy, r, intArrayOf(0x00000000, 0x00000000, 0x22000000, 0x55000000, 0x90000000.toInt()),
                floatArrayOf(0f, 0.62f, 0.82f, 0.94f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = RadialGradient(cx, cy + r * 0.35f, r * 1.3f, intArrayOf(0x00000000, 0x00000000, 0x48000000),
                floatArrayOf(0f, 0.84f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = RadialGradient(cx, cy + r * 1.08f, r * 0.72f, intArrayOf(0x66FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            c.restore()
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.6f * k
            p.color = Color.argb(120, 255, 255, 255)
            c.drawCircle(cx, cy, r - 0.8f * k, p)
            p.strokeWidth = 1f * k
            p.color = Color.argb(80, 0, 0, 0)
            c.drawCircle(cx, cy, r + 0.5f * k, p)
            glassCache = b
            return b
        }
    }
}
