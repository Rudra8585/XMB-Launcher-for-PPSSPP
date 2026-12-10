package com.rudra.xmb.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.File

/**
 * Enlarges small pictures four times with Real-ESRGAN's compact "animevideov3" network, run on the
 * phone's processor (upscale_jni.cpp; weights in assets/upscale, BSD-3 licensed, see the LICENSE there).
 * Used for PSP games' ICON0 (144 × 80) and PIC1 (480 × 272), once per game, the results kept on disk.
 * Slow work: call it off the main thread, one picture at a time.
 */
object Upscaler {
    private const val TAG = "Upscaler"
    private const val MODEL = "upscale/realesr-animevideov3.bin"

    private val loaded: Boolean by lazy {
        try { System.loadLibrary("xmbupscale"); true } catch (e: Throwable) { Log.w(TAG, "No native library", e); false }
    }
    private var net = 0L

    @Synchronized
    private fun net(ctx: Context): Long {
        if (net != 0L || !loaded) return net
        net = try {
            nativeLoad(ctx.assets.open(MODEL).use { it.readBytes() })
        } catch (e: Exception) {
            Log.w(TAG, "Could not load the model", e); 0L
        }
        return net
    }

    /**
     * Writes [src] enlarged 4x to [dst] (PNG when [png], else JPEG); false if it couldn't be done.
     * Transparency is kept by enlarging it smoothly on its own.
     */
    @Synchronized
    fun upscale(ctx: Context, src: File, dst: File, png: Boolean): Boolean {
        val handle = net(ctx)
        if (handle == 0L) return false
        val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = BitmapFactory.decodeFile(src.path, opts) ?: return false
        val w = bmp.width
        val h = bmp.height
        if (w > 1024 || h > 1024) { bmp.recycle(); return false } // already big: not a PSP picture
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        if (bmp.hasAlpha()) bleed(px, w, h)
        val threads = (Runtime.getRuntime().availableProcessors() - 2).coerceIn(1, 4) // leave the menu room
        val big = nativeRun(handle, px, w, h, threads) ?: run { bmp.recycle(); return false }
        if (bmp.hasAlpha()) {
            val alpha = Bitmap.createScaledBitmap(bmp, w * 4, h * 4, true)
            val a = IntArray(big.size)
            alpha.getPixels(a, 0, w * 4, 0, 0, w * 4, h * 4)
            alpha.recycle()
            for (i in big.indices) big[i] = (big[i] and 0xffffff) or (a[i] and 0xff000000.toInt())
        }
        bmp.recycle()
        val out = Bitmap.createBitmap(big, w * 4, h * 4, Bitmap.Config.ARGB_8888)
        val tmp = File(dst.parentFile, dst.name + ".tmp")
        return try {
            tmp.outputStream().use { out.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 92, it) }
            tmp.renameTo(dst)
        } catch (e: Exception) {
            Log.w(TAG, "Could not save ${dst.name}", e)
            tmp.delete()
            false
        } finally {
            out.recycle()
        }
    }

    /**
     * Gives see-through pixels the colour of their nearest visible neighbours, so the network doesn't
     * draw the black behind them as a dark rim when the edge is enlarged.
     */
    private fun bleed(px: IntArray, w: Int, h: Int) {
        val solid = BooleanArray(px.size) { (px[it] ushr 24) >= 16 }
        repeat(8) {
            val next = solid.copyOf()
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (solid[i]) continue
                var r = 0; var g = 0; var b = 0; var n = 0
                for ((dx, dy) in NEIGHBOURS) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                    val j = ny * w + nx
                    if (!solid[j]) continue
                    val c = px[j]
                    r += (c shr 16) and 0xff; g += (c shr 8) and 0xff; b += c and 0xff; n++
                }
                if (n > 0) {
                    px[i] = (px[i] and 0xff000000.toInt()) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
                    next[i] = true
                }
            }
            System.arraycopy(next, 0, solid, 0, solid.size)
        }
    }

    private val NEIGHBOURS = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)

    @JvmStatic private external fun nativeLoad(data: ByteArray): Long
    @JvmStatic private external fun nativeRun(handle: Long, pixels: IntArray, w: Int, h: Int, threads: Int): IntArray?
    @JvmStatic private external fun nativeFree(handle: Long)
    @JvmStatic private external fun nativeCancel(on: Boolean)
}
