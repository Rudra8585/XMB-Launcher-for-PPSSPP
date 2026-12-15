package com.rudra.xmb.desktop

import android.graphics.Canvas
import com.rudra.xmb.Themes

/** `--bench`: times the waves, the menu and the frame timer, for finding what makes the app slow. */
object Bench {
    fun run() {
        val w = Waves().apply { setPalette(Themes.current("original")) }
        repeat(5) { w.renderOnce(1920, 1080) }
        var t = System.nanoTime()
        repeat(30) { w.renderOnce(1920, 1080) }
        println("waves 1920x1080: ${(System.nanoTime() - t) / 30 / 100_000 / 10.0} ms, cores=${Runtime.getRuntime().availableProcessors()}")
        w.startBoot(-1f) // the middle of the scene: lines, colour and swell at once
        t = System.nanoTime()
        repeat(30) { w.renderOnce(1920, 1080) }
        println("boot waves: ${(System.nanoTime() - t) / 30 / 100_000 / 10.0} ms")

        val gl = GlWaves.create()
        if (gl != null) {
            val out = IntArray(1920 * 1080)
            val c = FloatArray(27) { 0.5f }
            repeat(5) { gl.render(1920, 1080, it.toFloat(), c, 1f, 1000f, out) }
            t = System.nanoTime()
            repeat(60) { gl.render(1920, 1080, it * 0.03f, c, 1f, 1000f, out) }
            println("OpenGL waves 1920x1080 (with read-back): ${(System.nanoTime() - t) / 60 / 100_000 / 10.0} ms")
            val img = java.awt.image.BufferedImage(1920, 1080, java.awt.image.BufferedImage.TYPE_INT_RGB)
            Themes.current("original").let { p ->
                fun rgb(v: Int) = floatArrayOf(((v shr 16) and 255) / 255f, ((v shr 8) and 255) / 255f, (v and 255) / 255f)
                val cc = rgb(p.c0) + rgb(p.c1) + rgb(p.c2) + rgb(p.k[4]) + rgb(p.k[5]) + rgb(p.k[6]) + rgb(p.k[7]) + rgb(p.k[8]) + rgb(p.k[9])
                gl.render(1920, 1080, 20f, cc, 1f, 1000f, (img.raster.dataBuffer as java.awt.image.DataBufferInt).data)
                javax.imageio.ImageIO.write(img, "png", java.io.File(System.getProperty("java.io.tmpdir"), "xmb-gl-waves.png"))
            }
            // XMB_SWATCHES=folder: every colour as Waves Classic, plain and vibrant, for checking against the PSP.
            System.getenv("XMB_SWATCHES")?.let { dir ->
                val small = java.awt.image.BufferedImage(480, 272, java.awt.image.BufferedImage.TYPE_INT_RGB)
                fun rgb(v: Int) = floatArrayOf(((v shr 16) and 255) / 255f, ((v shr 8) and 255) / 255f, (v and 255) / 255f)
                Themes.colours.forEachIndexed { i, base ->
                    for ((tag, p) in listOf("n" to base, "v" to Themes.vivid(base))) {
                        val cc = rgb(p.c0) + rgb(p.c1) + rgb(p.c2) + rgb(p.k[4]) + rgb(p.k[5]) + rgb(p.k[6]) + rgb(p.k[7]) + rgb(p.k[8]) + rgb(p.k[9])
                        gl.render(480, 272, 20f, cc, 1f, 1000f, (small.raster.dataBuffer as java.awt.image.DataBufferInt).data, style = 1)
                        javax.imageio.ImageIO.write(small, "png", java.io.File(dir, "c%02d_%s.png".format(i, tag)))
                    }
                }
            }
        }

        var prev = System.nanoTime(); var sum = 0L; var k = 0
        val timer = javax.swing.Timer(15) { val now = System.nanoTime(); sum += now - prev; prev = now; k++ }
        timer.start(); Thread.sleep(2000); timer.stop()
        println("Swing Timer(15): ${sum / maxOf(k, 1) / 100_000 / 10.0} ms between ticks")
    }
}
