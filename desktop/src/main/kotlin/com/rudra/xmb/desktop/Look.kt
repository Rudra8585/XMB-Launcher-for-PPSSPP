package com.rudra.xmb.desktop

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.rudra.xmb.Console
import com.rudra.xmb.ConsoleArt
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max

/** The menu's font: the Android app's own. */
object Look {
    val font: Font = try {
        // An icon pack's own font (often the XMB's NewRodin), if it has one.
        IconPack.font()?.let { f -> try { Font.createFont(Font.TRUETYPE_FONT, f) } catch (e: Exception) { null } }
            ?: Look::class.java.getResourceAsStream("/font/xmb_default.ttf")!!.use { Font.createFont(Font.TRUETYPE_FONT, it) }
    } catch (e: Exception) {
        Font("Segoe UI", Font.PLAIN, 12)
    }
    val typeface = Typeface(font)
}

/**
 * The menu's icons, made the way the Android app's AssetPack makes them: each a 128-pixel white
 * symbol over a soft drop shadow, or a console drawn by ConsoleArt (shared with the app).
 */
object Icons {
    /** Drawn this many pixels across: sharp up to the icons' size on a 4K screen (the shapes are laid out for 128). */
    private const val ICON = 384
    private const val S = ICON / 128f
    private val cache = HashMap<String, Bitmap>()

    fun icon(name: String): Bitmap = cache.getOrPut(name) {
        IconPack.icon(name)?.let { f -> try { android.graphics.BitmapFactory.decodeFile(f.path) } catch (e: Exception) { null } } ?: defaultIcon(name)
    }

    /** A console's icon in the Game menu. */
    fun consoleIcon(c: Console): Bitmap = cache.getOrPut("console:${c.key}") {
        when (c) {
            // The PSP keeps the app's own drawing, also with an icon pack (as on the phone).
            Console.PSP -> defaultIcon("psp")
            Console.PS1, Console.PS2 -> icon(c.key)
            Console.PS3 -> icon("ps2")
            else -> shadowed { cv, n -> ConsoleArt(cv, n).device(c) }
        }
    }

    /** The icon a console's games show until they have their own. */
    fun consoleGameIcon(c: Console): Bitmap = cache.getOrPut("media:${c.key}") {
        when (c) {
            Console.PSP, Console.PS1, Console.PS2 -> icon("${c.key}_game")
            Console.PS3 -> icon("ps2_game")
            else -> shadowed { cv, n -> ConsoleArt(cv, n).media(c) }
        }
    }

    /** The "+" at the end of the Game menu. */
    fun addIcon(): Bitmap = cache.getOrPut("add") {
        shadowed { c, n ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 7f * S }
            c.drawCircle(n / 2f, n / 2f, n * 0.36f, p)
            p.strokeWidth = 9f * S
            p.strokeCap = Paint.Cap.ROUND
            c.drawLine(n / 2f, n * 0.32f, n / 2f, n * 0.68f, p)
            c.drawLine(n * 0.32f, n / 2f, n * 0.68f, n / 2f, p)
        }
    }

    /** Draws an [ICON]-pixel white shape with [draw], over the same soft shadow the built-in icons have. */
    private fun shadowed(draw: (Canvas, Int) -> Unit): Bitmap {
        val n = ICON
        val shape = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        draw(Canvas(shape), n)
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val blur = Paint().apply {
            alpha = 110
            maskFilter = BlurMaskFilter(5f * S, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawBitmap(shape.extractAlpha(), 0f, 4f * S, blur)
        c.drawBitmap(shape, 0f, 0f, null)
        return b
    }

    /** As AssetPack.defaultIcon: the drawable inset 10 pixels, tinted black for the shadow, then white. */
    private fun defaultIcon(name: String): Bitmap {
        val size = ICON
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val shape = drawable(name, size - (20 * S).toInt())
        if (shape == null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f * S; color = Color.WHITE }
            c.drawRoundRect(RectF(20f * S, 20f * S, size - 20f * S, size - 20f * S), 18f * S, 18f * S, p)
            return b
        }
        val white = tint(shape, 0xFFFFFF)
        val blur = Paint().apply {
            alpha = 110
            maskFilter = BlurMaskFilter(5f * S, BlurMaskFilter.Blur.NORMAL)
        }
        c.drawBitmap(white.extractAlpha(), 10f * S, 14f * S, blur)
        c.drawBitmap(white, 10f * S, 10f * S, null)
        return b
    }

    /** The app's drawable [name] ([px] square): a vector icon, or a picture scaled to fit. */
    private fun drawable(name: String, px: Int): BufferedImage? {
        Icons::class.java.getResourceAsStream("/icons/xmb_$name.xml")?.use { return VectorIcon.render(it.readBytes(), px) }
        val png = Icons::class.java.getResourceAsStream("/icons/xmb_$name.png")?.use { ImageIO.read(it) } ?: return null
        val out = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
        val g = out.createGraphics()
        g.hq()
        g.drawImage(png, 0, 0, px, px, null)
        g.dispose()
        return out
    }

    private fun tint(src: BufferedImage, rgb: Int): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h)
        src.getRGB(0, 0, w, h, px, 0, w)
        for (i in px.indices) px[i] = (px[i] and 0xFF000000.toInt()) or rgb
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}

fun Graphics2D.hq() {
    setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
    setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
    setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
    setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
    setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
}

/**
 * Android vector drawables (the app's icon files) drawn with Java2D. Only what those files use:
 * paths with M, L, H, V, C, S, Q, T, Z (and their relative forms), filled or stroked.
 */
object VectorIcon {
    fun render(xml: ByteArray, px: Int): BufferedImage {
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
            .newDocumentBuilder().parse(xml.inputStream())
        val root = doc.documentElement
        val vw = root.getAttribute("android:viewportWidth").toFloat()
        val vh = root.getAttribute("android:viewportHeight").toFloat()
        val img = BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.hq()
        val k = px / max(vw, vh)
        g.transform(AffineTransform.getTranslateInstance((px - vw * k) / 2.0, (px - vh * k) / 2.0))
        g.scale(k.toDouble(), k.toDouble())
        val paths = root.getElementsByTagName("path")
        for (i in 0 until paths.length) {
            val e = paths.item(i) as org.w3c.dom.Element
            val shape = parse(e.getAttribute("android:pathData"))
            if (e.getAttribute("android:fillType") == "evenOdd") shape.windingRule = Path2D.WIND_EVEN_ODD
            val fill = e.getAttribute("android:fillColor")
            if (fill.isNotEmpty() && fill != "#00000000") {
                g.color = color(fill, e.getAttribute("android:fillAlpha"))
                g.fill(shape)
            }
            val stroke = e.getAttribute("android:strokeColor")
            if (stroke.isNotEmpty()) {
                g.color = color(stroke, e.getAttribute("android:strokeAlpha"))
                val cap = when (e.getAttribute("android:strokeLineCap")) {
                    "round" -> java.awt.BasicStroke.CAP_ROUND; "square" -> java.awt.BasicStroke.CAP_SQUARE; else -> java.awt.BasicStroke.CAP_BUTT
                }
                g.stroke = java.awt.BasicStroke(e.getAttribute("android:strokeWidth").toFloatOrNull() ?: 1f, cap, java.awt.BasicStroke.JOIN_ROUND)
                g.draw(shape)
            }
        }
        g.dispose()
        return img
    }

    private fun color(s: String, alpha: String): java.awt.Color {
        val a = alpha.toFloatOrNull() ?: 1f
        if (!s.startsWith("#")) return java.awt.Color(1f, 1f, 1f, a) // @android:color/white and the like
        val hex = s.substring(1)
        val v = hex.toLong(16).toInt()
        val (argb, hasA) = when (hex.length) {
            8 -> v to true; 6 -> v to false
            4 -> { val r = (v shr 8) and 15; val gg = (v shr 4) and 15; val b = v and 15; ((r * 17 shl 16) or (gg * 17 shl 8) or b * 17) to false }
            else -> v to false
        }
        val base = java.awt.Color(argb, hasA)
        return java.awt.Color(base.red, base.green, base.blue, (base.alpha * a).toInt().coerceIn(0, 255))
    }

    fun parse(d: String): Path2D.Float {
        val p = Path2D.Float()
        val tokens = Regex("""[A-Za-z]|-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""").findAll(d).map { it.value }.toList()
        var i = 0
        var cmd = 'M'
        var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f
        var lcx = 0f; var lcy = 0f // last control point, for S and T
        var lastCmd = ' '
        fun num() = tokens[i++].toFloat()
        while (i < tokens.size) {
            if (tokens[i][0].isLetter()) { cmd = tokens[i][0]; i++; if (cmd == 'Z' || cmd == 'z') { p.closePath(); cx = sx; cy = sy; lastCmd = cmd; continue } }
            if (i >= tokens.size) break
            val rel = cmd.isLowerCase()
            val ox = if (rel) cx else 0f
            val oy = if (rel) cy else 0f
            when (cmd.uppercaseChar()) {
                'M' -> { cx = ox + num(); cy = oy + num(); p.moveTo(cx, cy); sx = cx; sy = cy; cmd = if (rel) 'l' else 'L' }
                'L' -> { cx = ox + num(); cy = oy + num(); p.lineTo(cx, cy) }
                'H' -> { cx = ox + num(); p.lineTo(cx, cy) }
                'V' -> { cy = (if (rel) cy else 0f) + num(); p.lineTo(cx, cy) }
                'C' -> {
                    val x1 = ox + num(); val y1 = oy + num(); val x2 = ox + num(); val y2 = oy + num()
                    cx = ox + num(); cy = oy + num(); p.curveTo(x1, y1, x2, y2, cx, cy); lcx = x2; lcy = y2
                }
                'S' -> {
                    val x1 = if (lastCmd.uppercaseChar() in "CS") 2 * cx - lcx else cx
                    val y1 = if (lastCmd.uppercaseChar() in "CS") 2 * cy - lcy else cy
                    val x2 = ox + num(); val y2 = oy + num()
                    cx = ox + num(); cy = oy + num(); p.curveTo(x1, y1, x2, y2, cx, cy); lcx = x2; lcy = y2
                }
                'Q' -> {
                    val x1 = ox + num(); val y1 = oy + num()
                    cx = ox + num(); cy = oy + num(); p.quadTo(x1, y1, cx, cy); lcx = x1; lcy = y1
                }
                'T' -> {
                    val x1 = if (lastCmd.uppercaseChar() in "QT") 2 * cx - lcx else cx
                    val y1 = if (lastCmd.uppercaseChar() in "QT") 2 * cy - lcy else cy
                    cx = ox + num(); cy = oy + num(); p.quadTo(x1, y1, cx, cy); lcx = x1; lcy = y1
                }
                else -> i++ // not used by the icons
            }
            lastCmd = cmd
        }
        return p
    }
}
