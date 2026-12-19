package com.rudra.xmb.desktop

import android.graphics.Canvas
import com.rudra.xmb.Themes

/** `--bench`: times the waves, the menu and the frame timer, for finding what makes the app slow. */
object Bench {
    /** --gameframes FOLDER TIMES: the game boot drawn over grey at set moments, for checking against the PSP. */
    fun gameFrames(dir: String, times: List<Float>, caption: String?) {
        val v = com.rudra.xmb.IntroView(android.content.Context(), com.rudra.xmb.IntroView.Mode.GAME, null, caption, "PSP", {}, {})
        for (t in times) {
            val im = java.awt.image.BufferedImage(960, 544, java.awt.image.BufferedImage.TYPE_INT_RGB)
            val g = im.createGraphics()
            g.color = java.awt.Color(0xA03CA6); g.fillRect(0, 0, 960, 544)
            v.frozenAt = t
            v.setSize(960, 544); v.draw(android.graphics.Canvas(g))
            javax.imageio.ImageIO.write(im, "png", java.io.File(dir, "g%04d.png".format((t * 1000).toInt())))
        }
    }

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

        // XMB_SWATCHCPU=folder: the same swatches drawn by the processor fallback (style from XMB_SWATCHSTYLE).
        System.getenv("XMB_SWATCHCPU")?.let { dir ->
            Themes.colours.forEachIndexed { i, base ->
                val cw = Waves().apply { style = System.getenv("XMB_SWATCHSTYLE")?.toInt() ?: 1; setPalette(base) }
                repeat(120) { cw.renderOnce(480, 272) } // the colours ease in
                javax.imageio.ImageIO.write(cw.lastFrame(), "png", java.io.File(dir, "c%02d_n.png".format(i)))
            }
        }

        // XMB_BOOTCPU=folder: the power-on scene drawn by the processor fallback, at XMB_BOOTTIMES, each style.
        System.getenv("XMB_BOOTCPU")?.let { dir ->
            val times = (System.getenv("XMB_BOOTTIMES") ?: "2.6,3.0,3.4,4.0").split(',').map { it.toFloat() }
            for (style in 0..2) {
                val cw = Waves().apply { this.style = style; setPalette(Themes.current(System.getenv("XMB_BOOTTHEME") ?: "Pink")) }
                for (bt in times) {
                    cw.renderBootAt(480, 270, bt)
                    javax.imageio.ImageIO.write(cw.lastFrame(), "png", java.io.File(dir, "c%d_%04d.png".format(style, (bt * 1000).toInt())))
                }
            }
        }

        val gl = GlWaves.create()
        if (gl != null) {
            val out = IntArray(1920 * 1080)
            val c = FloatArray(81) { 0.5f }
            repeat(5) { gl.render(1920, 1080, it.toFloat(), c, 1f, 1000f, out) }
            t = System.nanoTime()
            repeat(60) { gl.render(1920, 1080, it * 0.03f, c, 1f, 1000f, out) }
            println("OpenGL waves 1920x1080 (with read-back): ${(System.nanoTime() - t) / 60 / 100_000 / 10.0} ms")
            val img = java.awt.image.BufferedImage(1920, 1080, java.awt.image.BufferedImage.TYPE_INT_RGB)
            Themes.current("original").let { p ->
                fun rgb(v: Int) = floatArrayOf(((v shr 16) and 255) / 255f, ((v shr 8) and 255) / 255f, (v and 255) / 255f)
                val cc = rgb(p.c0) + rgb(p.c1) + rgb(p.c2) + rgb(p.k[4]) + rgb(p.k[5]) + rgb(p.k[6]) + rgb(p.k[7]) + rgb(p.k[8]) + rgb(p.k[9]) + p.o.map { rgb(it) }.reduce { a, b -> a + b } + p.g
                gl.render(1920, 1080, 20f, cc, 1f, 1000f, (img.raster.dataBuffer as java.awt.image.DataBufferInt).data)
                javax.imageio.ImageIO.write(img, "png", java.io.File(System.getProperty("java.io.tmpdir"), "xmb-gl-waves.png"))
            }
            // XMB_BOOTFRAMES=folder: the power-on scene in Pink at set moments, each style, for checking against the PSP.
            System.getenv("XMB_BOOTFRAMES")?.let { dir ->
                // XMB_BOOTSIZE=WxH renders larger (default 480x270).
                val (bw, bh) = (System.getenv("XMB_BOOTSIZE") ?: "480x270").split('x').map { it.toInt() }
                val small = java.awt.image.BufferedImage(bw, bh, java.awt.image.BufferedImage.TYPE_INT_RGB)
                fun rgb(v: Int) = floatArrayOf(((v shr 16) and 255) / 255f, ((v shr 8) and 255) / 255f, (v and 255) / 255f)
                val p = Themes.current(System.getenv("XMB_BOOTTHEME") ?: "Pink")
                val cc = rgb(p.c0) + rgb(p.c1) + rgb(p.c2) + rgb(p.k[4]) + rgb(p.k[5]) + rgb(p.k[6]) + rgb(p.k[7]) + rgb(p.k[8]) + rgb(p.k[9]) + p.o.map { rgb(it) }.reduce { a, b -> a + b } + p.g
                val times = (System.getenv("XMB_BOOTTIMES") ?: "2.1,2.28,2.41,2.48,2.58,2.67,2.79,2.93,3.13,3.28,3.49,3.83,4.34,5.51").split(',').map { it.toFloat() }
                for (style in 0..2) for (bt in times) {
                    gl.render(bw, bh, bt, cc, 1f, bt, (small.raster.dataBuffer as java.awt.image.DataBufferInt).data, style = style)
                    javax.imageio.ImageIO.write(small, "png", java.io.File(dir, "s%d_%04d.png".format(style, (bt * 1000).toInt())))
                }
            }
            // XMB_SWATCHES=folder: every colour as Waves Classic, plain and vibrant, for checking against the PSP.
            System.getenv("XMB_SWATCHES")?.let { dir ->
                val small = java.awt.image.BufferedImage(480, 272, java.awt.image.BufferedImage.TYPE_INT_RGB)
                fun rgb(v: Int) = floatArrayOf(((v shr 16) and 255) / 255f, ((v shr 8) and 255) / 255f, (v and 255) / 255f)
                Themes.colours.forEachIndexed { i, base ->
                    for ((tag, p) in listOf("n" to base, "v" to Themes.vivid(base))) {
                        val cc = rgb(p.c0) + rgb(p.c1) + rgb(p.c2) + rgb(p.k[4]) + rgb(p.k[5]) + rgb(p.k[6]) + rgb(p.k[7]) + rgb(p.k[8]) + rgb(p.k[9]) + p.o.map { rgb(it) }.reduce { a, b -> a + b } + p.g
                        gl.render(480, 272, 20f, cc, 1f, 1000f, (small.raster.dataBuffer as java.awt.image.DataBufferInt).data,
                            style = System.getenv("XMB_SWATCHSTYLE")?.toInt() ?: 1)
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
