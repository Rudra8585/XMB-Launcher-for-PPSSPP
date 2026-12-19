package com.rudra.xmb

import android.app.WallpaperColors
import android.content.ComponentName
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import java.util.Collections
import java.util.WeakHashMap

/**
 * Settings › System Settings › Console Setup Guide's wallpaper: plain black, so nothing of the phone shows
 * behind the XMB while apps open and close, or behind the lock screen. It tells Android its colours are
 * the waves' theme colour, so on Android 12 and later the system's own colours (Material You) follow
 * the waves; [refresh] after the theme changes.
 */
class XmbWallpaper : WallpaperService() {

    override fun onCreateEngine(): Engine = Black()

    inner class Black : Engine() {
        init { engines.add(this) }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            draw(holder)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            draw(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) draw(surfaceHolder)
        }

        private fun draw(holder: SurfaceHolder) {
            val c = try { holder.lockCanvas() } catch (e: Exception) { null } ?: return
            try { c.drawColor(Color.BLACK) } finally { holder.unlockCanvasAndPost(c) }
        }

        override fun onComputeColors(): WallpaperColors? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return null
            val p = Prefs(this@XmbWallpaper)
            Themes.customBase = p.customColor
            val pal = Themes.current(p.theme).let { if (p.vibrant) Themes.vivid(it) else it }
            // The theme's main colour first, then its lighter and darker ends.
            val main = 0xFF000000.toInt() or pal.k[0]
            return WallpaperColors(Color.valueOf(main), Color.valueOf(0xFF000000.toInt() or pal.k[1]), Color.valueOf(0xFF000000.toInt() or pal.c0))
        }

        override fun onDestroy() {
            engines.remove(this)
            super.onDestroy()
        }
    }

    companion object {
        private val engines: MutableSet<Engine> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

        /** Tells Android the theme colour changed, if this is the wallpaper. */
        fun refresh() {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O_MR1) return
            synchronized(engines) { engines.toList() }.forEach { try { it.notifyColorsChanged() } catch (e: Exception) {} }
        }

        fun component(ctx: Context) = ComponentName(ctx, XmbWallpaper::class.java)

        /** This is the wallpaper now. */
        fun isSet(ctx: Context) = try {
            android.app.WallpaperManager.getInstance(ctx).wallpaperInfo?.component == component(ctx)
        } catch (e: Exception) { false }
    }
}
