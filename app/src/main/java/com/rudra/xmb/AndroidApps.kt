package com.rudra.xmb

import kotlin.math.max

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable

/**
 * An installed app that can be launched from the XMB or the bubble tabs.
 * [art] is the bare artwork that sits deep inside a bubble; [icon] is the finished bubble (art under glass).
 */
class AndroidApp(val pkg: String, val label: String, val art: Bitmap, val icon: Bitmap)

/** Finds launchable apps and draws their icons as PS Vita glass bubbles. */
class AndroidApps(private val ctx: Context) {
    private val arts = HashMap<String, Pair<Bitmap, Bitmap>>()

    /** Every app on the device that can be opened (phone or TV launcher entry), by name. Slow: run off the main thread. */
    fun installed(): List<AndroidApp> {
        val pm = ctx.packageManager
        @Suppress("DEPRECATION")
        return pm.getInstalledApplications(0)
            .filter { it.packageName != ctx.packageName && launchIntent(it.packageName) != null }
            .map { app(it.packageName, it.loadLabel(pm).toString(), rawIcon(it)) }
            .sortedBy { it.label.lowercase() }
    }

    private fun launchIntent(pkg: String): Intent? = ctx.packageManager.let {
        it.getLaunchIntentForPackage(pkg) ?: it.getLeanbackLaunchIntentForPackage(pkg)
    }

    /** The apps in [packages] that are still installed, in that order. */
    fun of(packages: List<String>): List<AndroidApp> {
        val pm = ctx.packageManager
        return packages.mapNotNull { pkg ->
            try {
                val info = pm.getApplicationInfo(pkg, 0)
                app(pkg, info.loadLabel(pm).toString(), rawIcon(info))
            } catch (e: Exception) {
                null // uninstalled since it was added
            }
        }
    }

    fun launch(pkg: String): Boolean {
        val intent = launchIntent(pkg) ?: return false
        return try {
            ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * The app's own icon, straight from its resources. Some phones (Samsung's One UI) hand out icons
     * already shrunk into their own shape on a backing, which would leave a small icon in the bubble;
     * the app's resources still have the full adaptive icon.
     */
    private fun rawIcon(info: android.content.pm.ApplicationInfo): Drawable {
        val pm = ctx.packageManager
        var plain: Drawable? = null
        try {
            val res = pm.getResourcesForApplication(info)
            val launcher = launchIntent(info.packageName)?.let { pm.resolveActivity(it, 0)?.activityInfo }
            for (id in listOfNotNull(launcher?.iconResource?.takeIf { it != 0 }, info.icon.takeIf { it != 0 })) {
                @Suppress("DEPRECATION")
                val d = try { res.getDrawableForDensity(id, android.util.DisplayMetrics.DENSITY_XXXHIGH, null) } catch (e: Exception) { null }
                    ?: try { res.getDrawable(id, null) } catch (e: Exception) { null }
                if (d is AdaptiveIconDrawable) return d
                if (plain == null) plain = d
            }
        } catch (e: Exception) {}
        // An older (non-adaptive) icon as the app itself has it: the system's version may be
        // shrunk onto a tile of its own (Samsung's icon frames).
        val fallback = plain ?: info.loadIcon(pm)
        return fallback
    }

    /**
     * An older icon drawn as its own tile with empty margins round it: the tile alone, so it can fill
     * the bubble. Null when the icon has no such margins.
     */
    private fun trimmed(icon: Drawable): Drawable? {
        if (icon is AdaptiveIconDrawable) return null
        val n = 96
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, n, n)
        icon.draw(Canvas(b))
        val px = IntArray(n * n)
        b.getPixels(px, 0, n, 0, 0, n, n)
        var x0 = n; var y0 = n; var x1 = -1; var y1 = -1
        for (y in 0 until n) for (x in 0 until n) if ((px[y * n + x] ushr 24) > 40) {
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        b.recycle()
        if (x1 < 0) return null
        val w = x1 - x0 + 1; val h = y1 - y0 + 1
        if (max(w, h) > n * 0.9f || max(w, h) < n * 0.3f) return null
        // Redrawn large and cut to that box, so nothing is lost to the small sample.
        val big = 256
        val full = Bitmap.createBitmap(big, big, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, big, big)
        icon.draw(Canvas(full))
        val k = big / n.toFloat()
        val side = (max(w, h) * k).toInt()
        val cx = ((x0 + x1 + 1) / 2f * k).toInt(); val cy = ((y0 + y1 + 1) / 2f * k).toInt()
        val left = (cx - side / 2).coerceIn(0, big - side); val top = (cy - side / 2).coerceIn(0, big - side)
        val crop = Bitmap.createBitmap(full, left, top, side, side)
        val d = android.graphics.drawable.BitmapDrawable(ctx.resources, crop)
        return if (coverage(d) > 0.8f) d else null
    }

    /** How much of a square icon is solid (0..1): near 1 for an icon that is already a full tile. */
    private fun coverage(icon: Drawable): Float {
        val n = 48
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, n, n)
        icon.draw(Canvas(b))
        val px = IntArray(n * n)
        b.getPixels(px, 0, n, 0, 0, n, n)
        b.recycle()
        return px.count { (it ushr 24) > 200 } / (n * n).toFloat()
    }

    private fun app(pkg: String, label: String, icon: Drawable): AndroidApp {
        val (art, bubble) = synchronized(arts) {
            arts.getOrPut(pkg) {
                val a = drawArt(icon).let { if (pkg in FILL_APPS) zoom(it) else it }
                a to compose(a)
            }
        }
        return AndroidApp(pkg, label, art, bubble)
    }

    /** The bare artwork, filling a square (it is cut to a circle when drawn inside the bead). */
    private fun drawArt(original: Drawable): Bitmap {
        val n = SIZE
        val icon = trimmed(original) ?: original
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val h = n / 2f
        if (icon is AdaptiveIconDrawable) {
            // Full-bleed layers, a little larger than the square so the system's own mask shape is cut away.
            val grow = (n * 0.2f).toInt()
            icon.background?.let { it.setBounds(-grow, -grow, n + grow, n + grow); it.draw(c) }
            icon.foreground?.let { it.setBounds(-grow, -grow, n + grow, n + grow); it.draw(c) }
        } else if (coverage(icon) > 0.8f) {
            // Already a full tile (a squircle or rounded square). Samsung phones hand out icons like this,
            // with the real icon shrunk in the middle of a plain tile: that is lifted out and enlarged
            // onto the tile's colour. A tile that is all picture simply fills the bubble.
            if (!unwrapTile(icon, c, n)) {
                val grow = (n * 0.1f).toInt()
                icon.setBounds(-grow, -grow, n + grow, n + grow)
                icon.draw(c)
            }
        } else {
            // Legacy icons keep their own shape, on a pale backing.
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = LinearGradient(0f, 0f, 0f, n.toFloat(), 0xFFF4F6FA.toInt(), 0xFFCFD5DE.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, n.toFloat(), n.toFloat(), p)
            val inset = (h * 0.34f).toInt()
            icon.setBounds(inset, inset, n - inset, n - inset)
            icon.draw(c)
        }
        return b
    }

    /**
     * If [icon] is a plain-coloured tile with a small picture in its middle, draws the tile's colour
     * edge to edge with the picture enlarged as an adaptive icon's would be, and returns true.
     */
    private fun unwrapTile(icon: Drawable, c: Canvas, n: Int): Boolean {
        val src = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, n, n)
        icon.draw(Canvas(src))
        val px = IntArray(n * n)
        src.getPixels(px, 0, n, 0, 0, n, n)
        // The tile's colour: what most of a band just inside its edge shows.
        val band = (n * 0.1f).toInt()
        val counts = HashMap<Int, Int>()
        for (k in band until n - band step 4) for (p in intArrayOf(k + band * n, k + (n - 1 - band) * n, band + k * n, n - 1 - band + k * n)) {
            val col = px[p]
            if ((col ushr 24) < 250) continue
            val key = (col and 0xF0F0F0)
            counts[key] = (counts[key] ?: 0) + 1
        }
        val (key, hits) = counts.maxByOrNull { it.value } ?: run { src.recycle(); return false }
        if (hits < counts.values.sum() * 0.7f) { src.recycle(); return false } // not a plain tile
        // The picture: everything inside the tile that isn't its colour.
        var x0 = n; var y0 = n; var x1 = -1; var y1 = -1
        var tile = 0L; var tr = 0L; var tg = 0L; var tb = 0L
        for (y in 0 until n) for (x in 0 until n) {
            val col = px[y * n + x]
            if ((col ushr 24) < 250) continue
            if ((col and 0xF0F0F0) == key) {
                tile++; tr += (col shr 16) and 255; tg += (col shr 8) and 255; tb += col and 255
                continue
            }
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        val w = x1 - x0 + 1
        val h = y1 - y0 + 1
        // Nothing inside, or the picture already fills most of the tile: leave it as it is.
        if (x1 < 0 || tile == 0L || max(w, h) > n * 0.72f || max(w, h) < n * 0.15f) { src.recycle(); return false }
        val bg = (0xFF shl 24) or ((tr / tile).toInt() shl 16) or ((tg / tile).toInt() shl 8) or (tb / tile).toInt()
        c.drawColor(bg)
        // Enlarged to the share of the bubble an adaptive icon's picture takes.
        val scale = n * 0.62f / max(w, h)
        val cx = n / 2f; val cy = n / 2f
        val dst = android.graphics.RectF(cx - w * scale / 2, cy - h * scale / 2, cx + w * scale / 2, cy + h * scale / 2)
        c.drawBitmap(src, android.graphics.Rect(x0, y0, x1 + 1, y1 + 1), dst, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        src.recycle()
        return true
    }

    /**
     * [art] with its picture enlarged just enough to reach the bubble's rim, when it sits small on a
     * plain background (see [FILL_APPS]). Art whose picture already reaches the rim is left as it is.
     */
    private fun zoom(art: Bitmap): Bitmap {
        val n = art.width
        val px = IntArray(n * n)
        art.getPixels(px, 0, n, 0, 0, n, n)
        val bg = px[(n * 0.03f).toInt() * n + n / 2]
        fun near(c: Int): Boolean {
            val dr = ((c shr 16) and 255) - ((bg shr 16) and 255)
            val dg = ((c shr 8) and 255) - ((bg shr 8) and 255)
            val db = (c and 255) - (bg and 255)
            return dr * dr + dg * dg + db * db < 90 * 90 // faint shading round a logo counts as background
        }
        val h = n / 2f
        val rim = radius(n.toFloat())
        // A plain background shows all round just inside the rim; otherwise the picture is already full.
        var plain = 0
        for (i in 0 until 72) {
            val t = i / 72f * 2f * Math.PI.toFloat()
            val x = (h + kotlin.math.cos(t) * rim * 0.97f).toInt().coerceIn(0, n - 1)
            val y = (h + kotlin.math.sin(t) * rim * 0.97f).toInt().coerceIn(0, n - 1)
            if (near(px[y * n + x])) plain++
        }
        if (plain < 72 * 0.85f) return art
        // How far from the middle the picture reaches.
        var reach = 0f
        for (y in 0 until n step 2) for (x in 0 until n step 2) {
            if (near(px[y * n + x])) continue
            val d = kotlin.math.hypot(x - h, y - h)
            if (d < rim && d > reach) reach = d
        }
        if (reach < n * 0.1f) return art
        // A little past the rim: the logo's soft edge makes it measure slightly larger than it looks.
        val zoom = (rim * 1.09f / reach).coerceIn(1f, 1.7f)
        if (zoom < 1.03f) return art
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(bg or 0xFF000000.toInt())
        val sz = n * zoom
        val o = (n - sz) / 2f
        c.drawBitmap(art, null, RectF(o, o, o + sz, o + sz), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return b
    }

    /** A finished bubble for lists that don't animate: the art inside the glass. */
    private fun compose(art: Bitmap): Bitmap {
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

    companion object {
        private const val SIZE = 256
        /**
         * Apps whose icon is enlarged to fill the bubble: newer Chrome versions draw their logo small on
         * a white background, older ones edge to edge.
         */
        private val FILL_APPS = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")
        private var glassCache: Bitmap? = null

        /** The bead's radius inside a square of side [n]. */
        fun radius(n: Float) = n / 2f - 2f * n / 128f

        /**
         * The glass bead laid over the art, the same for every bubble. The art reads as sunk deep inside
         * it: a heavy shadow wells in from the rim and falls from the top edge onto the art, the dome
         * catches light across its top and glows along its bottom, and a thin rim marks the glass edge.
         */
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
            // Deep inner shadow from the rim inwards.
            p.shader = RadialGradient(cx, cy, r, intArrayOf(0x00000000, 0x00000000, 0x22000000, 0x55000000, 0x90000000.toInt()),
                floatArrayOf(0f, 0.62f, 0.82f, 0.94f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            // The top edge of the bead casts a shadow down onto the art below it.
            p.shader = RadialGradient(cx, cy + r * 0.35f, r * 1.3f, intArrayOf(0x00000000, 0x00000000, 0x48000000),
                floatArrayOf(0f, 0.84f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            // No fixed light across the top: the moving glint is the only highlight.
            // Light welling up through the bottom of the glass.
            p.shader = RadialGradient(cx, cy + r * 1.08f, r * 0.72f, intArrayOf(0x66FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            c.restore()
            // Thin glass rim.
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
