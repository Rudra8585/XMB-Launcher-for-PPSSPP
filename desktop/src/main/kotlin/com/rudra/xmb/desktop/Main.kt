package com.rudra.xmb.desktop

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.RectF
import android.view.KeyEvent
import android.view.MotionEvent
import com.rudra.xmb.Updates
import com.rudra.xmb.Console
import com.rudra.xmb.Game
import com.rudra.xmb.GameNames
import com.rudra.xmb.IntroView
import com.rudra.xmb.SaveInfo
import com.rudra.xmb.Sfx
import com.rudra.xmb.Themes
import com.rudra.xmb.XCategory
import com.rudra.xmb.XItem
import com.rudra.xmb.XLevel
import com.rudra.xmb.XOption
import com.rudra.xmb.XSlider
import com.rudra.xmb.XmbHost
import com.rudra.xmb.XmbView
import java.awt.Color
import java.awt.Cursor
import java.awt.Desktop
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.event.KeyAdapter
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.WindowAdapter
import java.awt.event.WindowEvent
import java.awt.geom.AffineTransform
import java.awt.image.BufferedImage
import java.io.File
import java.util.concurrent.Executors
import javax.swing.JFileChooser
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.filechooser.FileNameExtensionFilter
import java.awt.event.KeyEvent as AwtKey
import kotlin.math.abs

fun main(args: Array<String>) {
    System.setProperty("sun.java2d.d3d", "true")
    // Pictures are read in memory: by default Java copies each one to a temporary file on disk first,
    // which held up the power-on scene for a sixth of a second as the game menu's pictures loaded.
    javax.imageio.ImageIO.setUseCache(false)
    if (args.firstOrNull() == "--gameframes") { Bench.gameFrames(args[1], args[2].split(',').map { it.toFloat() }, args.getOrNull(3)); System.exit(0) }
    if ("--bench" in args) { Bench.run(); System.exit(0) }
    // --play-silent FILE: runs the music player for 3 s at volume 0 (checks it streams; nothing is heard).
    if (args.firstOrNull() == "--play-silent") {
        val f = File(args[1])
        val p = MusicPlayer("check") { 0f }
        p.play { if (f.name.endsWith(".AT3", true)) AtracFile.open(f.readBytes()) else AudioFile.open(f) }
        Thread.sleep(3000)
        println("streamed ${p.frames} frames in 3 s")
        p.stop(); Thread.sleep(400); System.exit(0)
    }
    // --decode FILE...: checks that sound files can be read (type, length).
    if (args.firstOrNull() == "--decode") {
        // "@list.txt": the files named in a UTF-8 list, one a line (names Windows' command line can't carry).
        val paths = args.drop(1).flatMap { if (it.startsWith("@")) File(it.drop(1)).readLines(Charsets.UTF_8).filter { l -> l.isNotBlank() } else listOf(it) }
        for (p in paths) {
            val t = System.nanoTime()
            val a = if (p.endsWith(".AT3", true)) AtracFile.open(File(p).readBytes())
                else if (p.endsWith(".PMF", true)) com.rudra.xmb.media.Psmf.music(File(p).readBytes())?.let { AtracFile.open(it) }
                else AudioFile.open(File(p))
            val pcm = a?.use { it.readAll() }
            val n = pcm?.size ?: -1
            var peak = 0; var sum = 0.0
            if (pcm != null) for (i in 0 until pcm.size - 1 step 2) { val v = (pcm[i].toInt() and 255) or (pcm[i + 1].toInt() shl 8); peak = maxOf(peak, kotlin.math.abs(v)); sum += v.toDouble() * v }
            if (pcm != null) println("  peak $peak, rms ${Math.sqrt(sum / maxOf(1, n / 2)).toInt()}")
            println("$p: ${a?.format} ${if (a != null) "%.2f s".format(n / a.format.frameSize / a.format.sampleRate) else "unreadable"}, ${(System.nanoTime() - t) / 1_000_000} ms")
        }
        System.exit(0)
    }
    SwingUtilities.invokeLater { App().start() }
}

/**
 * The window and everything behind the menu: the desktop's MainActivity. The menu itself is the
 * Android app's own XmbView, and the boot animations its IntroView, drawn through the desktop
 * versions of Android's graphics classes; this builds the same menu contents, settings and options.
 */
class App : XmbHost {
    private val frame = JFrame("XMB Launcher")
    private val ctx = Context()
    private val library = Library { SwingUtilities.invokeLater { libraryChanged() } }
    private val sfx = Sfx({ Config.sfx && !quietMinimized }, Config.soundsDir, { Config.sfxVolume })
    /** A game's music while the cursor rests on it, and the menu's background music (half as loud, as on the phone). */
    private val gameMusic = MusicPlayer("game-music") { Config.gameMusicVolume }
    private val bgm = MusicPlayer("bgm") { 0.5f * Config.bgmVolume }
    private val waves = Waves()
    private lateinit var xmb: XmbView
    private var intro: IntroView? = null
    private val loader = Executors.newSingleThreadExecutor { Thread(it, "loader").apply { isDaemon = true } }
    private var background: java.awt.Image? = null
    private var dpi = 1.0

    private val panel = object : JPanel() {
        override fun paintComponent(g: Graphics) { paintFrame(g as Graphics2D, width, height) }
    }
    private val gamepad = Gamepad { code, repeat -> SwingUtilities.invokeLater { key(code, repeat) } }

    fun start() {
        GameNames.names = Config.gameNames
        Themes.customBase = Config.customColor
        xmb = XmbView(ctx, this, Look.typeface)
        xmb.clock24 = Config.clock24
        xmb.setCategories(buildMenu(), start = 4)
        tour = com.rudra.xmb.TourView(ctx, Look.typeface) { sfx.play(it) }.apply {
            paused = { xmb.hasDialog || intro != null || bootLocked || clipEditor != null || text != null }
        }
        applyVibrant()
        waves.setPalette(palette())
        waves.animated = Config.waveAnimation
        waves.style = waveStyleNumber(Config.waveStyle)
        applyFont()
        applyBackground()
        setupWindow()
        sfx.preload()
        library.scan()
        if (Config.bootAnim) playBoot() else { xmb.setChrome(1f, 1f, instant = true); waves.finishBoot(); startBgm(); later(800) { firstTour() } }
        later(if (Config.bootAnim) 9000 else 2000) { autoCheckForUpdate() }
        System.getenv("XMB_SCRIPT")?.let { runScript(it) }
        waves.onFrame = { panel.repaint() }
        PcPicks.look { xmb.refresh() }
        PcMedia.onThumb = { SwingUtilities.invokeLater { xmb.invalidate(); panel.repaint() } }
        // About 60 frames a second; the controller is read on the same beat.
        // Read the controller about 60 times a second; redraw only when something moved, as on the phone.
        Timer(15) {
            gamepad.poll()
            if (!frame.isVisible || frame.state == JFrame.ICONIFIED) return@Timer
            waves.keepAlive()
            val now = System.nanoTime()
            val viewWants = clipEditor?.let { now >= it.nextFrameAt } == true || now >= xmb.nextFrameAt || now >= tour.nextFrameAt || overlay?.busy == true
            if ((intro != null && !waves.booting) || waves.frames != paintedWaves || viewWants || (background != null && Config.customBackground)) panel.repaint()
        }.start()
    }

    // ---------------------------------------------------------------- the window

    private var frames = 0
    private var tWaves = 0L
    private var tMenu = 0L
    private var statAt = System.nanoTime()
    private var statWaves = 0L
    @Volatile private var paintedWaves = -1L
    private val born = System.nanoTime()

    private fun paintFrame(g: Graphics2D, w: Int, h: Int) {
        val f0 = System.nanoTime()
        // Draw in device pixels, as the phone does: Windows' display scaling is the menu's scale too.
        val t = g.transform
        dpi = t.scaleX
        val dw = Math.round(w * t.scaleX).toInt()
        val dh = Math.round(h * t.scaleY).toInt()
        g.transform = AffineTransform(1.0, 0.0, 0.0, 1.0, t.translateX, t.translateY)
        val bg = background
        if (bg != null && Config.customBackground && waves.booting.not()) {
            g.color = Color.BLACK
            g.fillRect(0, 0, dw, dh)
            drawCover(g, bg, dw, dh)
        } else {
            waves.draw(g, dw, dh)
        }
        val f1 = System.nanoTime()
        paintedWaves = waves.frames
        xmb.setSize(dw, dh)
        xmb.frameDrawn() // before drawing: what the view asks for while drawing is its next frame
        xmb.draw(Canvas(g))
        drawMovie(g)
        clipEditor?.let { it.setSize(dw, dh); it.frameDrawn(); it.draw(Canvas(g)) }
        overlay?.draw(Canvas(g), dw, dh)
        intro?.let { it.setSize(dw, dh); it.draw(Canvas(g)) }
        tour.setSize(dw, dh); tour.frameDrawn(); tour.draw(Canvas(g))
        g.transform = t
        if (DEBUG) {
            val f2 = System.nanoTime()
            tWaves += f1 - f0; tMenu += f2 - f1; frames++
            if (f2 - statAt > 5_000_000_000L) {
                System.err.println("last 5 s: $frames frames, waves blit %.2f ms, menu %.2f ms, wave renders ${waves.frames - statWaves}".format(tWaves / 1e6 / frames, tMenu / 1e6 / frames))
                frames = 0; tWaves = 0; tMenu = 0; statAt = f2; statWaves = waves.frames
            }
        }
    }

    private fun drawCover(g: Graphics2D, img: java.awt.Image, w: Int, h: Int) {
        val iw = img.getWidth(null).toDouble(); val ih = img.getHeight(null).toDouble()
        if (iw <= 0 || ih <= 0) return
        val k = maxOf(w / iw, h / ih)
        val dw = (iw * k).toInt(); val dh = (ih * k).toInt()
        g.drawImage(img, (w - dw) / 2, (h - dh) / 2, dw, dh, panel)
    }

    private val held = HashMap<Int, Int>()

    private fun setupWindow() {
        panel.background = Color.BLACK
        panel.isFocusable = true
        panel.focusTraversalKeysEnabled = false // Tab opens the options
        panel.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: java.awt.event.KeyEvent) {
                if (text != null) { textKey(e); return }
                if (e.keyCode == AwtKey.VK_F11) { setFullscreen(!Config.fullscreen); return }
                val code = when (e.keyCode) {
                    AwtKey.VK_UP, AwtKey.VK_W -> KeyEvent.KEYCODE_DPAD_UP
                    AwtKey.VK_DOWN, AwtKey.VK_S -> KeyEvent.KEYCODE_DPAD_DOWN
                    AwtKey.VK_LEFT, AwtKey.VK_A -> KeyEvent.KEYCODE_DPAD_LEFT
                    AwtKey.VK_RIGHT, AwtKey.VK_D -> KeyEvent.KEYCODE_DPAD_RIGHT
                    AwtKey.VK_ENTER, AwtKey.VK_SPACE -> KeyEvent.KEYCODE_ENTER
                    AwtKey.VK_ESCAPE, AwtKey.VK_BACK_SPACE -> KeyEvent.KEYCODE_ESCAPE
                    AwtKey.VK_TAB, AwtKey.VK_T, AwtKey.VK_CONTEXT_MENU -> KeyEvent.KEYCODE_BUTTON_Y
                    else -> return
                }
                val n = held[e.keyCode]?.plus(1) ?: 0
                held[e.keyCode] = n
                key(code, n)
            }

            override fun keyReleased(e: java.awt.event.KeyEvent) { held.remove(e.keyCode) }
            override fun keyTyped(e: java.awt.event.KeyEvent) { if (text != null) textTyped(e.keyChar) }
        })
        val mouse = object : MouseAdapter() {
            override fun mousePressed(e: MouseEvent) {
                if (blocked()) return
                // Over a photo or video: a click is ✕, the right button ○.
                if (overlay != null) { key(if (SwingUtilities.isRightMouseButton(e)) KeyEvent.KEYCODE_ESCAPE else KeyEvent.KEYCODE_ENTER, 0); return }
                when {
                    SwingUtilities.isRightMouseButton(e) -> key(KeyEvent.KEYCODE_BUTTON_Y, 0)
                    SwingUtilities.isMiddleMouseButton(e) -> key(KeyEvent.KEYCODE_ESCAPE, 0)
                    else -> { touched = true; currentView().onTouchEvent(MotionEvent(MotionEvent.ACTION_DOWN, (e.x * dpi).toFloat(), (e.y * dpi).toFloat())) }
                }
            }

            override fun mouseDragged(e: MouseEvent) {
                if (!blocked() && SwingUtilities.isLeftMouseButton(e)) currentView().onTouchEvent(MotionEvent(MotionEvent.ACTION_MOVE, (e.x * dpi).toFloat(), (e.y * dpi).toFloat()))
            }

            override fun mouseReleased(e: MouseEvent) {
                if (!blocked() && SwingUtilities.isLeftMouseButton(e)) currentView().onTouchEvent(MotionEvent(MotionEvent.ACTION_UP, (e.x * dpi).toFloat(), (e.y * dpi).toFloat()))
            }

            override fun mouseWheelMoved(e: java.awt.event.MouseWheelEvent) {
                key(if (e.wheelRotation < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN, 0)
            }
        }
        panel.addMouseListener(mouse)
        panel.addMouseMotionListener(mouse)
        panel.addMouseWheelListener(mouse)
        frame.contentPane.add(panel)
        frame.defaultCloseOperation = JFrame.EXIT_ON_CLOSE
        // The app's own wave icon (desktop/icon), as on the exe; the menu's game icon if it's missing.
        frame.iconImage = IconPack::class.java.getResource("/app_icon.png")?.let { javax.imageio.ImageIO.read(it) } ?: Icons.icon("cat_game").img
        frame.addWindowListener(object : WindowAdapter() {
            override fun windowActivated(e: WindowEvent) { wakeFromQuiet(); backFromGame(); panel.requestFocusInWindow() }
            override fun windowDeiconified(e: WindowEvent) { wakeFromQuiet(); backFromGame() }
        })
        setFullscreen(Config.fullscreen)
        frame.isVisible = true
        panel.requestFocusInWindow()
    }

    private fun setFullscreen(on: Boolean) {
        Config.fullscreen = on
        val wasVisible = frame.isVisible
        frame.dispose()
        frame.isUndecorated = on
        if (on) {
            frame.bounds = GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration.bounds
            panel.cursor = Toolkit.getDefaultToolkit().createCustomCursor(BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB), Point(0, 0), "none")
        } else {
            // 16:9, most of the screen, whatever its scaling.
            val sb = GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
            val ww = minOf(sb.width * 0.8, sb.height * 0.8 * 16 / 9).toInt()
            frame.setSize(ww, ww * 9 / 16)
            frame.setLocationRelativeTo(null)
            panel.cursor = Cursor.getDefaultCursor()
        }
        if (wasVisible) { frame.isVisible = true; panel.requestFocusInWindow() }
    }

    // ---------------------------------------------------------------- input

    /** No input during the power-on sequence, or while a game starts. */
    private var bootLocked = false
    private var launching = false

    private fun blocked() = bootLocked || launching

    private fun key(code: Int, repeat: Int) {
        if (blocked()) return
        touched = true
        clipEditor?.let { it.onKey(code, KeyEvent(code, repeat)); return }
        overlay?.let { it.key(code); return }
        if (tour.active && (tour.onKey(code) || tour.modal)) { panel.repaint(); return }
        xmb.onKeyDown(code, KeyEvent(code, repeat))
    }

    /** The view under the pointer: the XMB, or whatever is over it. */
    private fun currentView(): android.view.View = clipEditor ?: (if (tour.modal) tour else null) ?: xmb

    private fun applyVibrant() {
        waves.setPalette(palette())
    }

    // ---------------------------------------------------------------- power on

    /** The power-on sequence. As on the PSP: the waves come first, then the clock, then the menu. */
    private fun playBoot() {
        if (DEBUG) System.err.println("boot at ${(System.nanoTime() - born) / 1_000_000} ms")
        bootLocked = true
        xmb.setChrome(0f, 0f, instant = true)
        waves.startBoot(BOOT_HOLD_MS / 1000f)
        // The menu's icons get their finish and glow while the lines play, not on the menu's first frame:
        // now, and again once the game list has loaded.
        warmIcons()
        later(1500) { warmIcons() }
        later(BOOT_HOLD_MS) {
            showIntro(IntroView.Mode.BOOT, onCue = {
                sfx.play(Sfx.Id.BOOT, force = true)
                later(1000) { startBgm(1800) } // it rises out of silence a second into the sequence
            }) {
                removeIntro()
                later(CLOCK_AFTER_BOOT_MS) { xmb.setChrome(0f, 1f, speed = 12f) }
                later(MENU_AFTER_BOOT_MS) {
                    xmb.setChrome(1f, 1f, speed = 12f)
                    bootLocked = false
                    firstTour()
                }
            }
        }
    }

    /**
     * Builds the menu's icons ahead of time in the background, with the smaller copies they are drawn
     * from, so the menu's first frame doesn't wait for them.
     */
    private fun warmIcons() {
        val icons = xmb.iconsToWarm()
        Thread({
            for (b in icons) {
                xmb.warm(b)
                for (p in listOf(b) + xmb.warmed(b)) Canvas.warmHalves(p.img, 24)
            }
        }, "warm icons").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    private fun showIntro(mode: IntroView.Mode, word: String? = null, onCue: () -> Unit, onDone: () -> Unit) {
        removeIntro()
        intro = IntroView(ctx, mode, bootMessage(), IconPack.text("gameboot"), word, onCue) { SwingUtilities.invokeLater(onDone) }
            .also {
                it.font = com.rudra.xmb.Fonts.typeface(Config.font, Look.typeface, Config.ownFontFile)
                if (mode == IntroView.Mode.BOOT && waves.booting) it.clock = { waves.bootSeconds }
            }
    }

    private fun removeIntro() { intro = null }

    private fun bootMessage(): String? =
        (System.getenv("XMB_BOOTTEXT")?.takeIf { System.getenv("XMB_SCRIPT") != null } // test runs only
            ?: Config.bootMessage ?: IconPack.text("boot"))?.ifEmpty { null }

    /**
     * For testing without touching other windows: XMB_SCRIPT="wait:9000,DOWN,wait:800,shot:list,..." presses the
     * menu's own keys (UP DOWN LEFT RIGHT OK BACK TRI) and saves pictures of this window to XMB_SHOTS.
     */
    private fun runScript(script: String) {
        val dir = File(System.getenv("XMB_SHOTS") ?: System.getProperty("java.io.tmpdir"))
        val steps = script.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        var at = 0L
        for (step in steps) {
            when {
                step.startsWith("wait:") -> at += step.substring(5).toLong()
                step.startsWith("shot:") -> later(at.coerceAtLeast(1)) {
                    val img = BufferedImage(panel.width, panel.height, BufferedImage.TYPE_INT_RGB)
                    val g = img.createGraphics(); paintFrame(g, panel.width, panel.height); g.dispose()
                    javax.imageio.ImageIO.write(img, "png", File(dir, step.substring(5) + ".png"))
                }
                step == "quit" -> later(at.coerceAtLeast(1)) { System.exit(0) }
                else -> {
                    val code = when (step) {
                        "UP" -> KeyEvent.KEYCODE_DPAD_UP; "DOWN" -> KeyEvent.KEYCODE_DPAD_DOWN
                        "LEFT" -> KeyEvent.KEYCODE_DPAD_LEFT; "RIGHT" -> KeyEvent.KEYCODE_DPAD_RIGHT
                        "OK" -> KeyEvent.KEYCODE_ENTER; "BACK" -> KeyEvent.KEYCODE_ESCAPE
                        "TRI" -> KeyEvent.KEYCODE_BUTTON_Y; "L1" -> KeyEvent.KEYCODE_BUTTON_L1
                        "R1" -> KeyEvent.KEYCODE_BUTTON_R1; else -> null
                    }
                    if (code != null) later(at.coerceAtLeast(1)) { key(code, 0) }
                    at += 120
                }
            }
        }
    }

    private fun later(ms: Long, run: () -> Unit) = Timer(ms.toInt()) { run() }.apply { isRepeats = false; start() }

    // ---------------------------------------------------------------- the menu

    // ---------------------------------------------------------------- tutorials

    private lateinit var tour: com.rudra.xmb.TourView

    /** The controls tutorial the first time the menu appears (test runs only with XMB_TOUR, and never saved). */
    private fun firstTour() {
        val testing = System.getenv("XMB_SCRIPT") != null
        if (testing && System.getenv("XMB_TOUR") == null) return
        if (!testing && Config.tutorialDone) return
        controlsTour()
    }

    private fun step(title: String, text: String, buttons: List<String> = emptyList(), begin: () -> Unit = {},
                     done: (() -> Boolean)? = null, onButton: ((Int) -> Boolean)? = null) =
        com.rudra.xmb.TourView.Step(title, text, buttons, begin, done, onButton)

    /**
     * Settings › System Settings › Controls Tutorial, and the first run's: the keyboard's keys with a
     * controller's beside them, tried out for real where it can be.
     */
    private fun controlsTour() {
        xmb.popToRoot("Game")
        var c0 = 0
        var s0 = 0
        tour.start(listOf(
            step("Welcome to XMB Launcher", "This quick tutorial shows you the controls, on the keyboard and on a controller. It takes about a minute.",
                listOf("Start", "Skip")),
            step("Moving", "Press Left and Right (the arrow keys, or the D-pad on a controller) to move between the categories along the top.",
                begin = { c0 = xmb.categoryIndex }, done = { xmb.categoryIndex != c0 }),
            step("Moving", "Press Up and Down to move through a category's items. The mouse wheel works too.",
                begin = { c0 = xmb.categoryIndex; s0 = xmb.selectedItem },
                // A category with one item doesn't move, so a press counts too.
                done = { (xmb.selectedItem != s0 || xmb.categoryIndex != c0 ||
                    tour.lastKey == KeyEvent.KEYCODE_DPAD_UP || tour.lastKey == KeyEvent.KEYCODE_DPAD_DOWN) }),
            step("Selecting", "Press Enter (A on a controller), or click, to open the item you're on: a list opens, or on a game, the game starts.",
                done = { (xmb.inLevel || tour.lastKey == KeyEvent.KEYCODE_BUTTON_A || tour.lastKey == KeyEvent.KEYCODE_DPAD_CENTER ||
                    tour.lastKey == KeyEvent.KEYCODE_ENTER) }),
            step("Going Back", "Press Esc (B on a controller) to go back.", done = { xmb.atTop }),
            step("Options", "Tab (Y on a controller, or a right-click) shows the options for the item you're on: for a game, its " +
                "information, artwork and more. Esc closes them.", listOf("Next")),
            step("Shortcuts", "On a controller, the View button opens Windows Settings, and pressing the right stick (R3) " +
                "exits to the desktop: minimized with its sound off, or closed. Both are also at the bottom of Settings. " +
                "F11 switches between full screen and a window.", listOf("Next")),
            step("You're All Set", "To set XMB Launcher up like a game console, see Settings › System Settings › Console Setup Guide. " +
                "You can take this tutorial again from Settings › System Settings › Controls Tutorial.", listOf("Done")),
        ), canLeave = { xmb.atTop }) {
            if (System.getenv("XMB_SCRIPT") == null) Config.tutorialDone = true
        }
    }

    /** Settings › System Settings › Console Setup Guide: what to set so the PC works like a game console. */
    private fun consoleGuide() {
        tour.start(listOf(
            step("Use It Like a Console",
                "XMB Launcher can be the first thing you see when your PC starts, like a PSP. This guide goes through what to set up for that.",
                listOf("Start", "Close")),
            step("Start with Windows",
                "To have the XMB come up when you sign in, put a shortcut to XMB Launcher in your Startup folder: copy the one on " +
                    "your desktop or Start menu into it.",
                listOf("Open Startup Folder", "Next"), onButton = { i ->
                    if (i == 0) try { ProcessBuilder("explorer.exe", "shell:startup").start() } catch (e: Exception) {}
                    i == 0
                }),
            step("Full Screen and a Controller",
                "Turn on Settings › System Settings › Full Screen (F11 switches too), and connect an Xbox-style controller: the " +
                    "D-pad moves, A selects, B goes back and Y shows options.",
                listOf("Next")),
            step("Your Games",
                "Add the folders your games and shortcuts are in under Settings › Game Folder Settings, and choose each console's " +
                    "emulator under Settings › Emulator Settings.",
                listOf("Next")),
            step("Settings to Change",
                "In Settings › System Settings: turn on Power-On Animation and Game Boot Animation. In Theme Settings, Wave Style " +
                    "Original or Classic gives the PSP's own look. In Sound Settings, turn on Animated Game Icons and Game Music Preview.",
                listOf("Next")),
            step("The Rest of Your PC",
                "It stays close: View opens Windows Settings, and the right stick (R3) or Settings › Exit to Desktop takes you to " +
                    "the desktop, leaving XMB Launcher minimized and silent or closing it. You're all set.",
                listOf("Done")),
        ), canLeave = { xmb.atTop }) {}
    }

    private fun icon(name: String): Bitmap = Icons.icon(name).also { if (name.startsWith("memstick")) com.rudra.xmb.XmbView.Natural.icons += it }

    private lateinit var gameCat: XCategory

    private fun buildMenu(): List<XCategory> {
        val settings = XCategory("Settings", icon("cat_settings"), settingsItems())
        // The PC's own storage where the PSP has its Memory Stick, and each SD card or USB drive.
        mediaVolumes = PcMedia.volumes()
        val photo = XCategory("Photo", icon("cat_photo"), mediaVolumes.map { storageItem(it, PcMedia.Kind.PHOTO) }).also { photoCat = it }
        val music = XCategory("Music", icon("cat_music"), mediaVolumes.map { storageItem(it, PcMedia.Kind.MUSIC) }).also { musicCat = it }
        val video = XCategory("Video", icon("cat_video"), mediaVolumes.map { storageItem(it, PcMedia.Kind.VIDEO) }).also { videoCat = it }
        val game = XCategory("Game", icon("cat_game"), emptyList()).also { gameCat = it }
        game.items = gameMenuItems()
        game.sel = ((if (Config.gameStreaming) 1 else 0) + (if (Config.savedDataUtility) 1 else 0)).coerceAtMost(maxOf(0, game.items.size - 1)); game.anim = game.sel.toFloat()
        val network = XCategory("Network", icon("cat_network"), listOf(
            XItem("Internet Browser", icon("browser"), action = { openBrowser() }),
            // On the PC these open in the browser.
            XItem("YouTube", icon("youtube"), subtitle = { "Opens in the browser" }, action = { openWebApp("https://www.youtube.com/") }),
            XItem("WhatsApp", icon("whatsapp"), subtitle = { "WhatsApp Web, in the browser" }, action = { openWebApp("https://web.whatsapp.com/") }),
        ))
        return listOf(settings, photo, music, video, game, network)
    }

    /** Opens [url] in the browser and steps aside, minimized and silent, as Exit to Desktop does. */
    private fun openWebApp(url: String) {
        try {
            Desktop.getDesktop().browse(java.net.URI(url))
            minimizeQuietly()
        } catch (e: Exception) {
            xmb.showDialog("The web browser could not be opened.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    // ---------------------------------------------------------------- Game Streaming

    private val streamingItem by lazy {
        fun choose(then: Boolean) {
            val all = PcPicks.choices()
            xmb.showOptions(all.map { (key, label) ->
                XOption(label) {
                    Config.setPick("streaming", key)
                    xmb.refresh()
                    if (then) openStreaming(key, label)
                }
            })
        }
        XItem(
            title = "Game Streaming", icon = icon("game_streaming"),
            subtitle = {
                val now = PcPicks.current(Config.pick("streaming"))
                if (!PcPicks.ready) "Looking for apps..." else if (now == null) "Choose which app this opens" else now.second
            },
            options = { listOf(XOption("Choose App") { choose(then = false) }) },
            action = {
                val now = PcPicks.current(Config.pick("streaming"))
                if (!PcPicks.ready) Unit else if (now == null) choose(then = true) else openStreaming(now.first, now.second)
            },
        )
    }

    private fun openStreaming(key: String, label: String) {
        if (PcPicks.open(key)) minimizeQuietly()
        else xmb.showDialog("$label could not be opened.", listOf("OK")) { xmb.closeDialog() }
    }

    // ---------------------------------------------------------------- Photo, Music and Video

    private var mediaVolumes: List<PcMedia.Volume> = emptyList()
    private lateinit var photoCat: XCategory
    private lateinit var musicCat: XCategory
    private lateinit var videoCat: XCategory
    private val mediaScans = HashMap<Pair<PcMedia.Volume, PcMedia.Kind>, List<PcMedia.Folder>>()
    private val mediaScanning = HashSet<Pair<PcMedia.Volume, PcMedia.Kind>>()
    private val storageItems = HashMap<Pair<PcMedia.Volume, PcMedia.Kind>, XItem>()
    private val folderItemCache = HashMap<Pair<PcMedia.Volume, PcMedia.Kind>, Pair<List<PcMedia.Folder>, List<XItem>>>()
    private val mediaLoader = Executors.newSingleThreadExecutor { Thread(it, "media-scan").apply { isDaemon = true } }
    /** A photo or video over the menu, taking the keys. */
    private var overlay: PcOverlay? = null
    private val tracks = PcTracks({ Config.bgmVolume.coerceAtLeast(0.05f) }) { SwingUtilities.invokeLater { onTracksChange() } }

    private fun emptyMedia(kind: PcMedia.Kind) = when (kind) {
        PcMedia.Kind.PHOTO -> "There are no images."
        PcMedia.Kind.MUSIC -> "There are no tracks."
        PcMedia.Kind.VIDEO -> "There are no videos."
    }

    private fun storageItem(v: PcMedia.Volume, kind: PcMedia.Kind): XItem = storageItems.getOrPut(v to kind) {
        val key = v to kind
        val folderIcon = icon(when (kind) { PcMedia.Kind.PHOTO -> "folder_photo"; PcMedia.Kind.MUSIC -> "folder_music"; PcMedia.Kind.VIDEO -> "folder_video" })
        val level = XLevel(
            items = { folderItems(key, folderIcon) },
            emptyText = { if (key in mediaScanning && mediaScans[key] == null) "Please wait..." else emptyMedia(kind) },
        )
        lateinit var item: XItem
        item = XItem(title = v.label, icon = icon(if (v.removable) "memstick_sd" else "memstick_fill"), action = {
            scanMedia(key)
            xmb.openLevel(item, level)
        })
        item
    }

    private fun scanMedia(key: Pair<PcMedia.Volume, PcMedia.Kind>) {
        if (!mediaScanning.add(key)) return
        mediaLoader.execute {
            val folders = try { PcMedia.folders(key.first, key.second) } catch (e: Exception) { emptyList() }
            SwingUtilities.invokeLater {
                mediaScanning.remove(key)
                mediaScans[key] = folders
                xmb.refresh()
            }
        }
    }

    private fun folderItems(key: Pair<PcMedia.Volume, PcMedia.Kind>, icon: Bitmap): List<XItem> {
        val folders = mediaScans[key] ?: return emptyList()
        folderItemCache[key]?.takeIf { it.first === folders }?.let { return it.second }
        val kind = key.second
        val items = folders.map { f ->
            val n = f.files.size
            val files = fileItems(f, kind)
            XItem(title = f.name, icon = icon, subtitle = { if (n == 1) "1 ${kind.noun}" else "$n ${kind.plural}" },
                sub = XLevel(items = { files }, emptyText = { emptyMedia(kind) }, gameList = kind != PcMedia.Kind.MUSIC))
        }
        folderItemCache[key] = folders to items
        return items
    }

    private fun fileItems(f: PcMedia.Folder, kind: PcMedia.Kind): List<XItem> {
        val photoIcon = icon("cat_photo"); val videoIcon = icon("cat_video"); val trackIcon = icon("cat_music")
        return f.files.mapIndexed { i, e ->
            when (kind) {
                PcMedia.Kind.PHOTO -> XItem(title = e.file.name, icon = photoIcon, pictureOf = { PcMedia.thumb(e, kind) }, action = { showOverlay(PcPhotoView(Look.typeface, f.files, i, { sfx.play(it) }, { panel.repaint() }) { closeOverlay() }) })
                PcMedia.Kind.VIDEO -> XItem(title = e.title, icon = videoIcon, pictureOf = { PcMedia.thumb(e, kind) }, action = {
                    if (tracks.active) tracks.stop()
                    bgm.stop()
                    showOverlay(PcVideoView(Look.typeface, f.files, i, { Config.bgmVolume.coerceAtLeast(0.05f) }, { sfx.play(it) }, { panel.repaint() }) { closeOverlay(); startBgm() })
                })
                PcMedia.Kind.MUSIC -> XItem(
                    title = e.title, icon = trackIcon,
                    subtitle = {
                        if (tracks.current?.file == e.file) (if (tracks.paused) "Paused   " else "▶  ") + PcMedia.clock(tracks.position().first)
                        else e.file.extension.uppercase()
                    },
                    options = {
                        val here = tracks.current?.file == e.file
                        listOf(XOption(if (here && !tracks.paused) "Pause" else "Play") { if (here) tracks.toggle() else tracks.play(f.files, i) }) +
                            (if (tracks.active) listOf(XOption("Stop") { tracks.stop() }) else emptyList())
                    },
                    action = { if (tracks.current?.file == e.file) tracks.toggle() else tracks.play(f.files, i) },
                )
            }
        }
    }

    private fun showOverlay(o: PcOverlay) {
        if (overlay != null) return
        overlay = o
        hoverTimer?.stop(); musicTimer?.stop()
        panel.repaint()
    }

    private fun closeOverlay() {
        overlay = null
        panel.repaint()
    }

    /** The background music steps aside while the player's own plays; the time shown keeps moving. */
    private fun onTracksChange() {
        if (tracks.active) bgm.stop() else if (!quietMinimized && overlay == null) startBgm()
        tracksTimer?.stop()
        if (tracks.active) tracksTimer = Timer(500) { xmb.invalidate(); panel.repaint() }.apply { start() }
        xmb.invalidate()
        panel.repaint()
    }

    private var tracksTimer: Timer? = null

    /** Back at the menu: a drive may have come or gone. */
    private fun refreshMedia() {
        if (!::photoCat.isInitialized) return
        mediaLoader.execute {
            val now = PcMedia.volumes()
            SwingUtilities.invokeLater {
                if (now != mediaVolumes) {
                    mediaVolumes = now
                    photoCat.items = now.map { storageItem(it, PcMedia.Kind.PHOTO) }
                    musicCat.items = now.map { storageItem(it, PcMedia.Kind.MUSIC) }
                    videoCat.items = now.map { storageItem(it, PcMedia.Kind.VIDEO) }
                    for (c in listOf(photoCat, musicCat, videoCat)) { c.sel = c.sel.coerceIn(0, c.items.size - 1); c.anim = c.sel.toFloat() }
                    xmb.refresh()
                }
                for (key in mediaScans.keys.toList()) if (key.first in now) scanMedia(key) else mediaScans.remove(key)
            }
        }
    }

    private fun toggle(title: String, icon: Bitmap, get: () -> Boolean, set: (Boolean) -> Unit, info: String? = null) = XItem(
        title = title, icon = icon, subtitle = info?.let { s -> { s } },
        value = { if (get()) "On" else "Off" },
        choices = { listOf("on" to "On", "off" to "Off") },
        current = { if (get()) "on" else "off" },
        onChoose = { set(it == "on") },
    )

    private fun level(vararg items: XItem) = XLevel(items = { items.toList() }, emptyText = { "" })

    private fun settingsItems(): List<XItem> = listOf(
        XItem(
            title = "Game Folder Settings", icon = icon("memstick"),
            subtitle = { "Folders with your game shortcuts and console games" },
            sub = XLevel(items = { folderItems() }, emptyText = { "" }),
        ),
        XItem(
            title = "Theme Settings", icon = icon("theme"), sub = level(
                XItem(
                    title = "Colour", icon = icon("theme"),
                    value = { Themes.label(Config.theme) },
                    swatch = { Themes.swatch(Config.theme) },
                    choices = { Themes.choices }, current = { Themes.key(Config.theme) },
                    // The PSP's picker: a square for each colour, the waves showing each one as it's passed.
                    colourSwatch = { k -> if (k == "original" || k == "custom") null else intArrayOf(Themes.swatch(k), Themes.swatchLight(k)) },
                    preview = { k -> waves.setPalette(palette(k)) },
                    onChoose = { Config.theme = it; waves.setPalette(palette()) },
                ),
                toggle("Vibrant Mode", icon("theme"), { Config.vibrant }, {
                    Config.vibrant = it
                    applyVibrant()
                }, info = "Richer colours for the waves, for screens that look washed out."),
                XItem(
                    title = "Custom Colour", icon = icon("theme"),
                    subtitle = { "Your own colour for the waves, as the Custom Colour theme" },
                    swatch = { 0xFF000000.toInt() or Config.customColor },
                    action = { colourSliders() },
                ),
                XItem(
                    title = "Background", icon = icon("theme_wallpaper"),
                    subtitle = { "The waves, or a picture or GIF of your own" },
                    value = { if (Config.customBackground && Config.backgroundFile.isFile) "Your Picture" else "Waves" },
                    choices = {
                        listOf("waves" to "Waves") + (if (Config.backgroundFile.isFile) listOf("own" to "Your Picture") else emptyList()) +
                            ("pick" to "Choose Picture or GIF...")
                    },
                    current = { if (Config.customBackground && Config.backgroundFile.isFile) "own" else "waves" },
                    onChoose = { k ->
                        when (k) {
                            "waves" -> { Config.customBackground = false; applyBackground() }
                            "own" -> { Config.customBackground = true; applyBackground() }
                            else -> pickBackground()
                        }
                    },
                ),
                XItem(
                    title = "Wave Style", icon = icon("theme_wallpaper"),
                    subtitle = { "Original and Classic: the PSP's own. Modern: shining ribbons." },
                    value = { WAVE_STYLES.firstOrNull { it.first == Config.waveStyle }?.second ?: "Waves Modern" },
                    choices = { WAVE_STYLES }, current = { Config.waveStyle },
                    preview = { waves.style = waveStyleNumber(it) },
                    onChoose = { Config.waveStyle = it; waves.style = waveStyleNumber(it) },
                ),
                XItem(
                    title = "Font", icon = icon("theme"),
                    subtitle = { "The lettering of the menu" },
                    value = { com.rudra.xmb.Fonts.label(Config.font, Config.ownFontFile.isFile) },
                    choices = { com.rudra.xmb.Fonts.choices(Config.ownFontFile.isFile) }, current = { Config.font },
                    onChoose = { k -> if (k == com.rudra.xmb.Fonts.PICK) pickFont() else { Config.font = k; applyFont() } },
                ),
                toggle("Wave Animation", icon("theme_wallpaper"), { Config.waveAnimation }, {
                    Config.waveAnimation = it; waves.animated = it
                }),
                XItem(
                    title = "XMB Icons", icon = icon("theme_wallpaper"),
                    subtitle = { if (IconPack.installed) IconPack.summary() else "Load an icon pack from a folder" },
                    value = { if (IconPack.active) "Icon Pack" else "Original" },
                    choices = {
                        (if (IconPack.installed) listOf("imported" to "Icon Pack") else emptyList()) +
                            listOf("builtin" to "Original", "load" to "Load Icon Pack...")
                    },
                    current = { if (IconPack.active) "imported" else "builtin" },
                    onChoose = { if (it == "load") loadIconPack() else setLook(it == "imported") },
                ),
            ),
        ),
        XItem(
            title = "Screen Scraper", icon = icon("network_update"),
            subtitle = { "Icons and backdrops for games that have none of their own" },
            value = { "${listOf(Config.sgdbKey != null, Config.libretroArt).count { it }} of 2 on" },
            sub = XLevel(items = { artItems() }, emptyText = { "" }),
        ),
        XItem(
            title = "Sound Settings", icon = icon("sound"), sub = level(
                toggle("Menu Sound Effects", icon("sound"), { Config.sfx }, { Config.sfx = it }),
                toggle("Animated Game Icons", icon("remote_play"), { Config.iconVideo }, {
                    Config.iconVideo = it
                    if (!it) stopMovie()
                }, info = "Plays a PSP game's animated icon (ICON1) while the cursor rests on it."),
                toggle("Game Music Preview", icon("folder_music"), { Config.gameMusic }, {
                    Config.gameMusic = it
                    if (!it) stopGameMusic()
                }),
                toggle("XMB Background Music", icon("cat_music"), { Config.bgm }, {
                    Config.bgm = it
                    startBgm()
                    if (it && sfx.customFile("bgm") == null) {
                        xmb.showDialog("Choose your music in Custom Sounds › Background Music.", listOf("OK")) { xmb.closeDialog() }
                    }
                }),
                XItem(
                    title = "Game Music Folder", icon = icon("folder_music"),
                    subtitle = { "Game music, matched by name" },
                    value = { Config.musicFolder?.let { File(it).name.ifEmpty { it } } ?: "Not set" },
                    action = { musicFolderMenu() },
                ),
                XItem(title = "Custom Sounds", icon = icon("sound"), subtitle = {
                    val n = SOUND_NAMES.count { sfx.customFile(it.first) != null }
                    if (n == 0) "All default" else if (n == 1) "1 sound replaced" else "$n sounds replaced"
                }, sub = XLevel(items = { soundItems() }, emptyText = { "" })),
                XItem(title = "Volume", icon = icon("sound"),
                    subtitle = { "Background music, game music and sound effects" },
                    action = { volumeSliders() }),
            ),
        ),
        XItem(
            title = "System Settings", icon = icon("system_settings"), sub = level(
                XItem(
                    title = "Controls Tutorial", icon = icon("psp"),
                    subtitle = { "How to move around, select, reach your programs and more" },
                    action = { controlsTour() },
                ),
                XItem(
                    title = "Console Setup Guide", icon = icon("psp"),
                    subtitle = { "Set your PC up to work like a game console" },
                    action = { consoleGuide() },
                ),
                toggle("Power-On Animation", icon("psp"), { Config.bootAnim }, { Config.bootAnim = it }),
                XItem(
                    title = "Power-On Message", icon = icon("psp"),
                    subtitle = { "Shown between the lines at power-on" },
                    value = { if (bootMessage() != null) "Custom" else "None" },
                    action = {
                        askText("Power-On Message", "Leave it empty for none.", bootMessage().orEmpty()) { m ->
                            Config.bootMessage = m.trim()
                        }
                    },
                ),
                toggle("Game Boot Animation", icon("umd"), { Config.launchAnim }, { Config.launchAnim = it }),
                toggle("Check for Updates at Start", icon("network_update"), { Config.updateAtStart }, { Config.updateAtStart = it },
                    info = "Once a day, asks GitHub whether a newer version of XMB Launcher is out, and offers to update."),
                toggle("Saved Data Utility", icon("memstick"), { Config.savedDataUtility }, {
                    Config.savedDataUtility = it
                    refreshGameMenu()
                }, info = "Shows PPSSPP's saved data at the top of the Game menu."),
                toggle("Game Streaming", icon("game_streaming"), { Config.gameStreaming }, {
                    Config.gameStreaming = it
                    refreshGameMenu()
                }, info = "Shows Game Streaming in the Game menu: your game streaming app (Moonlight, Steam Link, Parsec and the like)."),
                toggle("Full Screen", icon("theme_wallpaper"), { Config.fullscreen }, { setFullscreen(it) },
                    info = "Fill the screen, or show the menu in a window. F11 switches too."),
                XItem(
                    title = "Time Format", icon = icon("date_time"),
                    value = { if (Config.clock24) "24-Hour Clock" else "12-Hour Clock" },
                    choices = { listOf("24" to "24-Hour Clock", "12" to "12-Hour Clock") },
                    current = { if (Config.clock24) "24" else "12" },
                    onChoose = { Config.clock24 = it == "24"; xmb.clock24 = Config.clock24 },
                ),
            ),
        ),
        XItem(
            title = "Emulator Settings", icon = icon("game_sharing"), sub = XLevel(items = {
                EMULATED.filter { c -> c in shownConsoles() || Emulators.programFor(c, library.foundEmulators) != null }.map { emulatorItem(it) }
            }, emptyText = { "" }),
        ),
        XItem(
            title = "System Update", icon = icon("network_update"),
            subtitle = { "Check for a newer version of XMB Launcher" },
            value = { "Version $version" },
            action = { checkForUpdate(manual = true) },
        ),
        XItem(
            title = "System Information", icon = icon("psp"), sub = level(
                XItem(title = "System Software", icon = icon("psp"), value = { "Version $VERSION (PC)" }),
                XItem(title = "PSP Emulator", icon = icon("game_sharing"), value = { emulatorName(Console.PSP) }),
                XItem(title = "PS2 Emulator", icon = icon("game_sharing"), value = { emulatorName(Console.PS2) }),
                XItem(title = "PS1 Emulator", icon = icon("game_sharing"), value = { emulatorName(Console.PS1) }),
                XItem(title = "Games", icon = icon("memstick"), value = { library.games.size.toString() }),
            ),
        ),
        XItem(
            title = "Windows Settings", icon = icon("system_settings"),
            subtitle = { "Also opens with Select." },
            action = { openWindowsSettings() },
        ),
        XItem(
            title = "Exit to Desktop", icon = icon("system_settings"),
            subtitle = { "Minimize with the sound off, or close. Also R3." },
            action = { exitToDesktop() },
        ),
    )

    private fun palette(key: String = Config.theme): Themes.Palette = Themes.current(key).let { if (Config.vibrant) Themes.vivid(it) else it }

    /** Theme Settings › Wave Style, as [Waves.style] takes it. */
    private fun waveStyleNumber(key: String) = when (key) { "classic" -> 1; "original" -> 2; else -> 0 }

    private fun applyFont() {
        val f = com.rudra.xmb.Fonts.typeface(Config.font, Look.typeface, Config.ownFontFile)
        xmb.setFont(f)
        tour.setFont(f)
        xmb.refresh()
    }

    /** Theme Settings › Font › Choose Font File: a copy of the player's font, if Java can read it. */
    private fun pickFont() {
        val f = pick(JFileChooser.FILES_ONLY, "Choose a font", FileNameExtensionFilter("Fonts", "ttf", "otf", "ttc")) ?: return
        try {
            java.awt.Font.createFont(java.awt.Font.TRUETYPE_FONT, f)
            f.copyTo(Config.ownFontFile, overwrite = true)
            Config.font = com.rudra.xmb.Fonts.OWN
            applyFont()
        } catch (e: Exception) {
            xmb.showDialog("That file is not a font that can be used.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun sliderColour(hue: Float, shade: Float): Int {
        val sat = if (shade <= 0.5f) 1f else 1f - (shade - 0.5f) * 1.7f
        val v = if (shade >= 0.5f) 1f else 0.25f + shade * 1.5f
        return android.graphics.Color.HSVToColor(floatArrayOf(hue * 360f, sat, v))
    }

    /** Theme Settings › Custom Colour: Colour and Shade sliders, the waves following as they move. */
    private fun colourSliders() {
        val before = Config.customColor
        val beforeTheme = Config.theme
        val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(0xFF000000.toInt() or before, it) }
        val shade = if (hsv[1] < 0.999f) 0.5f + (1f - hsv[1]) / 1.7f else ((hsv[2] - 0.25f) / 1.5f).coerceAtMost(0.5f)
        lateinit var colour: XSlider
        lateinit var tone: XSlider
        colour = XSlider("Colour", hsv[0] / 360f) { h -> sliderColour(h, tone.value) }
        tone = XSlider("Shade", shade.coerceIn(0f, 1f)) { t -> sliderColour(colour.value, t) }
        xmb.showSliders("Custom Colour", listOf(colour, tone), onChange = {
            setCustomColour(sliderColour(colour.value, tone.value))
        }) { b ->
            xmb.closeDialog()
            if (b != 0) {
                // Cancel puts back the colour (and theme) from before.
                Config.customColor = before
                Themes.customBase = before
                Config.theme = beforeTheme
                waves.setPalette(palette())
                xmb.refresh()
            }
        }
    }

    private fun setCustomColour(c: Int) {
        Config.customColor = c and 0xFFFFFF
        Themes.customBase = Config.customColor
        Config.theme = "custom"
        waves.setPalette(palette())
        xmb.refresh()
    }

    private fun applyBackground() {
        background = if (Config.customBackground && Config.backgroundFile.isFile) {
            // The toolkit's own image: GIFs play by themselves.
            Toolkit.getDefaultToolkit().createImage(Config.backgroundFile.readBytes())
        } else null
    }

    private fun pickBackground() {
        val f = pick(JFileChooser.FILES_ONLY, "Choose a picture or GIF", FileNameExtensionFilter("Pictures", "png", "jpg", "jpeg", "gif", "bmp")) ?: return
        try {
            f.copyTo(Config.backgroundFile, overwrite = true)
            Config.customBackground = true
            applyBackground()
        } catch (e: Exception) {
            xmb.showDialog("That picture could not be used.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun soundItems(): List<XItem> = SOUND_NAMES.map { (key, label) ->
        val none = if (key == "bgm") "None" else "Default"
        XItem(
            title = label, icon = icon("sound"),
            value = { if (sfx.customFile(key) != null) "Custom" else none },
            choices = { listOf("pick" to "Choose File...") + (if (sfx.customFile(key) != null) listOf("default" to none) else emptyList()) },
            current = { "" },
            onChoose = { k ->
                if (k == "default") { removeSound(key); if (key == "bgm") startBgm() }
                else pick(JFileChooser.FILES_ONLY, "Choose a sound",
                    FileNameExtensionFilter("Sounds", *AudioFile.EXTENSIONS.toTypedArray()))?.let { setSound(key, it) }
                sfx.reload()
            },
        )
    }

    private fun removeSound(key: String) = AudioFile.EXTENSIONS.forEach { File(Config.soundsDir, "$key.$it").delete() }

    /** Keeps a copy of [f] as the sound [key], if it can be played; says so if not. */
    private fun setSound(key: String, f: File) {
        val ok = AudioFile.open(f)?.use { it.read() != null } == true
        if (!ok) {
            xmb.showDialog(AudioFile.problem(f), listOf("OK")) { xmb.closeDialog() }
            return
        }
        removeSound(key)
        Config.soundsDir.mkdirs()
        f.copyTo(File(Config.soundsDir, "$key." + f.extension.lowercase()), overwrite = true)
        sfx.reload()
        if (key == "bgm") startBgm() else Sfx.Id.values().firstOrNull { it.file == key }?.let { sfx.play(it, force = true) }
    }

    /** Sound Settings › Game Music Folder: choose one, or stop using it. */
    private fun musicFolderMenu() {
        fun choose() {
            val f = pick(JFileChooser.DIRECTORIES_ONLY, "Choose your game music folder") ?: return
            Config.musicFolder = f.path
            loader.execute { GameMusic.index(f) }
            xmb.refresh()
        }
        if (Config.musicFolder == null) { choose(); return }
        xmb.showOptions(listOf(
            XOption("Choose Another Folder") { choose() },
            XOption("Stop Using This Folder") { Config.musicFolder = null; GameMusic.index(null); xmb.refresh() },
        ))
    }

    /** Sound Settings › Volume: three sliders that act as they move; Cancel puts them back. */
    private fun volumeSliders() {
        val before = Triple(Config.bgmVolume, Config.gameMusicVolume, Config.sfxVolume)
        val ramp = { v: Float -> android.graphics.Color.rgb((40 + 215 * v).toInt(), (40 + 215 * v).toInt(), (40 + 215 * v).toInt()) }
        val bgm = XSlider("Background Music", before.first, ramp)
        val game = XSlider("Game Music", before.second, ramp)
        val effects = XSlider("Sound Effects", before.third, ramp)
        fun apply() {
            val effectsMoved = effects.value != Config.sfxVolume
            Config.bgmVolume = bgm.value; Config.gameMusicVolume = game.value; Config.sfxVolume = effects.value
            if (effectsMoved) sfx.play(Sfx.Id.UP, force = true) // heard at the new loudness
        }
        xmb.showSliders("Volume", listOf(bgm, game, effects), onChange = { apply() }) { b ->
            xmb.closeDialog()
            if (b != 0) { bgm.value = before.first; game.value = before.second; effects.value = before.third; apply() }
            xmb.refresh()
        }
    }

    // ---------------------------------------------------------------- Game Folder Settings

    private fun folderItems(): List<XItem> = Config.folders.map { f ->
        XItem(
            title = File(f).name.ifEmpty { f }, icon = icon("folder_photo"),
            subtitle = { f + if (!File(f).isDirectory) "   (not found)" else "" },
            options = { listOf(XOption("Remove Folder") { removeFolder(f) }) },
            action = { xmb.showOptions(listOf(XOption("Remove Folder") { removeFolder(f) })) },
        )
    } + XItem(title = "Add Folder", icon = icon("folder_photo"), subtitle = { "Choose another folder to look for games in" }, action = { pickFolder() })

    private fun removeFolder(f: String) {
        xmb.showDialog("Stop looking for games in this folder?\n$f\nYour game files are not deleted.", listOf("Remove", "Cancel"), selected = 1) { b ->
            xmb.closeDialog()
            if (b == 0) { Config.folders = Config.folders - f; xmb.refresh(); rescan() }
        }
    }

    /** Adds a folder to look for games in; [c]: the console it was chosen for, which its unclear games are taken as. */
    private fun pickFolder(c: Console? = null) {
        val dir = pick(JFileChooser.DIRECTORIES_ONLY, if (c == null) "Choose a folder with games" else "Choose the folder with your ${c.label} games") ?: return
        if (c != null) {
            Config.setFolderConsole(dir.path, c)
            Config.removedConsoles = Config.removedConsoles - c
        }
        if (dir.path !in Config.folders) Config.folders = Config.folders + dir.path
        xmb.refresh()
        rescan()
    }

    // ---------------------------------------------------------------- the Game menu

    private val consoleItems = HashMap<Console, XItem>()
    private val gameItemCache = HashMap<Console, Pair<List<Game>, List<XItem>>>()
    private var savesShown: List<Game> = emptyList()
    private var savesState = "Please wait..."

    private val savedDataItem: XItem by lazy {
        val list = XLevel(
            items = { savesShown.map { XItem(title = it.title, icon = icon("memstick"), game = it) } },
            emptyText = { savesState },
            gameList = true,
        )
        lateinit var item: XItem
        item = XItem(title = "Saved Data Utility", icon = icon("memstick"), action = {
            val folder = library.saveFolder()
            if (folder == null) {
                xmb.showDialog("Select PPSSPP's save data folder (PSP/SAVEDATA in PPSSPP's memstick folder).\nSave states are not shown.", listOf("Select", "Cancel")) { b ->
                    xmb.closeDialog()
                    if (b == 0) pickSaveFolder()
                }
            } else {
                savesState = "Please wait..."
                savesShown = emptyList()
                loader.execute {
                    val s = library.saves(folder)
                    SwingUtilities.invokeLater { savesShown = s; savesState = "There is no saved data."; xmb.refresh() }
                }
                xmb.openLevel(item, list)
            }
        })
        item
    }

    private val addFolderItem by lazy {
        XItem(title = "Add Game Folder", icon = Icons.addIcon(), subtitle = { "Choose a folder with game shortcuts or console games" }, action = { pickFolder() })
    }

    /** The consoles that have games, and those the player added, in the player's order; not the removed ones. */
    private fun shownConsoles(): List<Console> {
        val removed = Config.removedConsoles
        val have = (library.games.map { it.console } + Config.addedConsoles).toSet() - removed
        val order = Config.consoleOrder ?: emptyList()
        return order.filter { it in have } + Console.values().filter { it in have && it !in order }
    }

    /** Saved Data Utility, then the consoles, then Add Console (as on the phone). */
    private fun gameMenuItems(): List<XItem> {
        val consoles = shownConsoles()
        // At the top, as the PSP has Game Sharing: the player's game streaming app.
        val items = (if (Config.gameStreaming) listOf(streamingItem) else emptyList()) +
            (if (Config.savedDataUtility) listOf(savedDataItem) else emptyList()) + consoles.map(::consoleItemFor)
        return if (consoles.isEmpty() && library.scanning) items + waitItem else items + addConsoleItem
    }

    private val addConsoleItem by lazy {
        XItem(title = "Add Console", icon = Icons.addIcon(), subtitle = { "Add a console's games to this menu" }, action = { addConsole() })
    }

    /** Game › Add Console: every console not in the menu, with the emulator found for it. */
    private fun addConsole() {
        val shown = shownConsoles()
        val items = Console.values().filter { it !in shown && it != Console.ANDROID }.map { c ->
            XItem(
                title = c.listTitle, icon = Icons.consoleIcon(c),
                subtitle = {
                    if (c == Console.WINDOWS) "Shortcuts to games installed on this PC"
                    else Emulators.programFor(c, library.foundEmulators, null)?.let { "Emulator found: " + Emulators.nameOf(it.second) } ?: "No emulator found yet"
                },
                action = {
                    Config.removedConsoles = Config.removedConsoles - c
                    if (c !in Config.addedConsoles) Config.addedConsoles = Config.addedConsoles + c
                    xmb.closeLevel()
                    refreshGameMenu()
                    consoleItems[c]?.let { item -> gameCat.items.indexOf(item).takeIf { it >= 0 }?.let { gameCat.sel = it; gameCat.anim = it.toFloat() } }
                    xmb.refresh()
                    if (library.games(c).isEmpty()) {
                        xmb.showDialog("Select the folder that contains your ${c.label} games?", listOf("Yes", "Later")) { b ->
                            xmb.closeDialog()
                            if (b == 0) pickFolder(c)
                        }
                    }
                },
            )
        }
        xmb.openLevel(addConsoleItem, XLevel(items = { items }, emptyText = { "Every console is in the menu." }))
    }

    private fun removeConsole(c: Console) {
        xmb.showDialog(
            "Remove ${c.listTitle} from the Game menu?\nIts game folders, game order and hidden games are forgotten. Your game files are not deleted.\nAre you sure?",
            listOf("Remove", "Cancel"), selected = 1,
        ) { b ->
            xmb.closeDialog()
            if (b != 0) return@showDialog
            Config.removedConsoles = Config.removedConsoles + c
            Config.addedConsoles = Config.addedConsoles - c
            // Folders added for this console only; folders shared with other consoles stay.
            val own = Config.folders.filter { Config.folderConsole(it) == c }
            if (own.isNotEmpty()) {
                Config.folders = Config.folders - own.toSet()
                own.forEach { Config.setFolderConsole(it, null) }
            }
            Config.setGameOrder(c, emptyList())
            Config.setHiddenGames(c, emptySet())
            consoleItems.remove(c)
            gameItemCache.remove(c)
            refreshGameMenu()
            if (own.isNotEmpty()) rescan()
        }
    }

    private val waitItem by lazy { XItem(title = "Looking for Games", icon = icon("memstick"), subtitle = { "Please wait..." }) }

    private var lastConsoles: List<Console> = emptyList()

    private fun libraryChanged() {
        gameItemCache.clear()
        val consoles = shownConsoles()
        if (consoles != lastConsoles || gameCat.items.contains(waitItem) != library.scanning) {
            lastConsoles = consoles
            refreshGameMenu()
        }
        xmb.refresh()
    }

    /** The player has pressed something: from then on the cursor stays where they put it. */
    private var touched = false

    private fun refreshGameMenu() {
        val was = gameCat.items.getOrNull(gameCat.sel)
        gameCat.items = gameMenuItems()
        gameCat.items.indexOf(was).takeIf { it >= 0 }?.let { gameCat.sel = it; gameCat.anim = it.toFloat() }
        gameCat.sel = gameCat.sel.coerceIn(0, maxOf(0, gameCat.items.size - 1))
        // While the consoles are still coming in after the start, it waits on the first of them.
        if (!touched) gameCat.items.indexOfFirst { consoleOf(it) != null }.takeIf { it >= 0 }?.let { gameCat.sel = it; gameCat.anim = it.toFloat() }
        xmb.refresh()
    }

    private fun consoleOf(item: XItem): Console? = consoleItems.entries.firstOrNull { it.value === item }?.key

    private fun consoleItemFor(c: Console): XItem = consoleItems.getOrPut(c) {
        val list = gameListFor(c)
        lateinit var item: XItem
        item = XItem(title = c.listTitle, icon = Icons.consoleIcon(c), subtitle = { gameCount(list) }, options = { consoleOptions(c) }, action = {
            if (library.games(c).isEmpty() && !library.scanning) {
                xmb.showDialog("No ${c.label} games were found.\nSelect the folder that contains your ${c.label} games?", listOf("Yes", "No")) { b ->
                    xmb.closeDialog()
                    if (b == 0) pickFolder(c)
                }
            } else xmb.openLevel(item, list)
        })
        item
    }

    private fun ordered(c: Console, games: List<Game>): List<Game> {
        val order = Config.gameOrder(c)
        if (order.isEmpty()) return games
        val at = HashMap<String, Int>().apply { order.forEachIndexed { i, id -> put(id, i) } }
        return games.sortedBy { at[it.id] ?: Int.MAX_VALUE }
    }

    /** A console's games, as the PSP lists them. */
    private fun gameListFor(c: Console) = XLevel(
        items = {
            val games = library.games
            val cached = gameItemCache[c]
            if (cached?.first === games) cached.second
            else {
                val hidden = Config.hiddenGames(c)
                val icon = Icons.consoleGameIcon(c)
                ordered(c, library.games(c)).filter { it.id !in hidden }.map { XItem(title = it.title, icon = icon, game = it) }
                    .also { gameItemCache[c] = games to it }
            }
        },
        emptyText = { if (library.scanning) "Please wait..." else "There are no games." },
        gameList = true,
    )

    private fun gameCount(list: XLevel): String {
        val n = list.items().size
        return if (n == 0 && library.scanning) "Please wait..." else if (n == 1) "1 game" else "$n games"
    }

    /** △ on a console in the Game menu. */
    private fun consoleOptions(c: Console): List<XOption> = listOfNotNull(
        XOption("Reorder") {
            xmb.startReorder(canMove = { consoleOf(it) != null }) { list ->
                Config.consoleOrder = list.mapNotNull { consoleOf(it) }
                refreshGameMenu()
            }
        },
        if (c != Console.WINDOWS) XOption("Emulator") { xmb.openLevel(XItem(title = "${c.label} Emulator"), emulatorLevel(c)) } else null,
        XOption("Add Game Folder") { pickFolder(c) },
        XOption("Launch Screen Text") { askLaunchWord(c) },
        if (Config.hiddenGames(c).isNotEmpty()) XOption("Hidden Games") { openHiddenGames(c) } else null,
        XOption("Rescan Games") { rescan() },
        XOption("Remove Console") { removeConsole(c) },
    )

    /** △ on a console › Launch Screen Text: up to three letters or digits for its game boot screen. */
    private fun askLaunchWord(c: Console) {
        askText("Launch Screen Text", "Up to 3 letters or numbers, shown when a ${c.label} game starts. Leave it empty for none.",
            Config.launchWord(c)) { t ->
            val w = t.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
            if (w.length > 3 || w.length < t.trim().length) {
                xmb.showDialog("Use up to 3 letters (A to Z) or numbers.", listOf("OK")) { xmb.closeDialog() }
            } else Config.setLaunchWord(c, w)
        }
    }

    private fun hideGame(game: Game) {
        val c = game.console
        Config.setHiddenGames(c, Config.hiddenGames(c) + game.id)
        gameItemCache.remove(c)
        xmb.refresh()
    }

    private fun openHiddenGames(c: Console) {
        val icon = Icons.consoleGameIcon(c)
        xmb.openLevel(XItem(title = "Hidden Games"), XLevel(
            items = {
                val hidden = Config.hiddenGames(c)
                library.games(c).filter { it.id in hidden }.map { g ->
                    XItem(title = g.title, icon = icon, subtitle = { "Show this game in the list again" }, action = {
                        Config.setHiddenGames(c, Config.hiddenGames(c) - g.id)
                        gameItemCache.remove(c)
                        xmb.refresh()
                    })
                }
            },
            emptyText = { "No games are hidden." },
        ))
    }

    private fun reorderGame(game: Game) {
        val c = game.console
        xmb.startReorder(canMove = { it.game != null }) { list ->
            // Hidden games keep their places after the shown ones.
            val hidden = Config.hiddenGames(c)
            Config.setGameOrder(c, list.mapNotNull { it.game?.id } + Config.gameOrder(c).filter { it in hidden })
            gameItemCache.remove(c)
            xmb.refresh()
        }
    }

    private fun renameGame(game: Game) {
        askText("Rename", "Leave it empty to go back to \"${game.originalTitle}\".", game.title) { name ->
            val names = Config.gameNames.toMutableMap()
            if (name.isEmpty() || name == game.originalTitle) names.remove(game.id) else names[game.id] = name
            Config.gameNames = names
            GameNames.names = names
            gameItemCache.remove(game.console)
            xmb.refresh()
        }
    }

    private fun rescan() {
        gameItemCache.clear()
        library.scan()
    }

    // ---------------------------------------------------------------- emulators

    private fun emulatorName(c: Console): String =
        Emulators.programFor(c, library.foundEmulators)?.let { Emulators.nameOf(it.second) } ?: "Not found"

    private fun emulatorItem(c: Console): XItem = XItem(
        title = "${c.label} Emulator", icon = icon("game_sharing"),
        value = { emulatorName(c) },
        sub = emulatorLevel(c),
    )

    /** The known emulators for [c] found on this PC, or any other program. */
    private fun emulatorLevel(c: Console) = XLevel(items = {
        Emulators.foundFor(c, library.foundEmulators).map { (exe, label) ->
            XItem(title = label, icon = icon("game_sharing"), subtitle = { exe.path }, action = { Config.setEmulator(c, exe.path); xmb.closeLevel() })
        } + XItem(title = "Other Program", icon = icon("home"), subtitle = { "Any program that opens game files" }, action = {
            pick(JFileChooser.FILES_ONLY, "Choose the ${c.label} emulator", FileNameExtensionFilter("Programs", "exe"))?.let {
                Config.setEmulator(c, it.path); xmb.closeLevel()
            }
        })
    }, emptyText = { "" })

    /** △ › Emulator on a game: its console's emulator (found automatically), or another just for it. */
    private fun chooseGameEmulator(game: Game) {
        val c = game.console
        val current = Config.gameEmulator(game.id)
        fun mark(on: Boolean) = if (on) "✓ " else ""
        val options = ArrayList<XOption>()
        options += XOption(mark(current == null) + "Console's Emulator (${emulatorName(c)})") { Config.setGameEmulator(game.id, null) }
        for ((exe, label) in Emulators.foundFor(c, library.foundEmulators)) {
            options += XOption(mark(current == exe.path) + label) { Config.setGameEmulator(game.id, exe.path) }
        }
        options += XOption("Other Program...") {
            pick(JFileChooser.FILES_ONLY, "Choose the emulator for this game", FileNameExtensionFilter("Programs", "exe"))?.let {
                Config.setGameEmulator(game.id, it.path)
            }
        }
        xmb.showOptions(options)
    }

    // ---------------------------------------------------------------- XmbHost

    override fun sfx(id: Sfx.Id) = sfx.play(id)

    private var hoverGame: Game? = null
    private var hoverTimer: Timer? = null
    private var musicTimer: Timer? = null

    /** The game's own SND0, else a song from the Game Music Folder; the background music dips under it. */
    private fun startGameMusic(game: Game) {
        if (!Config.gameMusic || launching || quietMinimized || hoverGame !== game) return
        // The player's own choice first, then the game's own music, then a song from the music folder.
        val chosen = game.music
        val snd0 = if (chosen == null) game.snd0 else null
        // A game without one may have music in its moving icon instead (LittleBigPlanet).
        val inMovie = if (chosen == null && snd0 == null) game.icon1?.let { f ->
            try { com.rudra.xmb.media.Psmf.music(f.readBytes()) } catch (e: Exception) { null }
        } else null
        val song = chosen ?: if (snd0 == null && inMovie == null) GameMusic.songFor(game.title) ?: GameMusic.songFor(game.originalTitle) else null
        if (snd0 == null && inMovie == null && song == null) return
        bgm.duck = 0f
        gameMusic.play {
            if (snd0 != null) AtracFile.open(snd0.readBytes()) else if (inMovie != null) AtracFile.open(inMovie) else AudioFile.open(song!!)
        }
    }

    // The game's animated icon (ICON1.PMF): its pictures, decoded once, drawn over the icon in [paintFrame].
    private var movie: List<java.awt.image.BufferedImage>? = null
    private var movieStart = 0L
    private var movieGame: Game? = null
    @Volatile private var iconRect: RectF? = null
    private var movieTimer: Timer? = null

    private fun startMovie(game: Game) {
        val f = game.icon1 ?: return
        if (!Config.iconVideo || launching || quietMinimized || hoverGame !== game) return
        loader.execute {
            val frames = try { Icon1.decode(f.readBytes()) } catch (e: Exception) { null } ?: return@execute
            SwingUtilities.invokeLater {
                if (hoverGame !== game || launching || quietMinimized) return@invokeLater
                movie = frames; movieGame = game; movieStart = System.nanoTime(); movieFade = 0L
                movieTimer?.stop()
                movieTimer = Timer(15) { panel.repaint() }.apply { start() }
            }
        }
    }

    private fun stopMovie() {
        movieTimer?.stop(); movieTimer = null
        movie = null; movieGame = null; movieFade = 0L
        panel.repaint()
    }

    /** When the playing movie began to fade out; 0 while it plays. */
    private var movieFade = 0L

    /** Fades the movie out over a fifth of a second, wherever its box goes meanwhile. */
    private fun fadeMovie() {
        if (movie != null && movieFade == 0L) movieFade = System.nanoTime()
    }

    /** The movie's current picture over the game's icon, fading in over its first fifth of a second. */
    private fun drawMovie(g: Graphics2D) {
        val frames = movie ?: return
        val r = iconRect ?: return
        val t = System.nanoTime() - movieStart
        val img = frames[((t / Icon1.FRAME_NS) % frames.size).toInt()]
        var a = (t / 200_000_000f).coerceIn(0f, 1f)
        if (movieFade != 0L) {
            a *= 1f - (System.nanoTime() - movieFade) / 200_000_000f
            if (a <= 0f) { SwingUtilities.invokeLater { if (movieFade != 0L) stopMovie() }; return }
        }
        val old = g.composite
        if (a < 1f) g.composite = java.awt.AlphaComposite.getInstance(java.awt.AlphaComposite.SRC_OVER, a)
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.drawImage(img, Math.round(r.left), Math.round(r.top), Math.round(r.width()), Math.round(r.height()), null)
        g.composite = old
    }

    private fun stopGameMusic() {
        if (gameMusic.playing) gameMusic.stop()
        bgm.duck = 1f
    }

    /** The player's own background music, if switched on and chosen (rising over [fadeInMs]). */
    private fun startBgm(fadeInMs: Long = 1000) {
        if (launching || gameRunning || quietMinimized) return // silent until the player is back
        if (tracks.active || overlay is PcVideoView) return // the player's own music or video has the sound
        val f = sfx.customFile("bgm")
        if (!Config.bgm || f == null) { bgm.stop(); return }
        bgm.play(fadeInMs) { AudioFile.open(f) }
    }

    /** As on the phone: a game's backdrop (PIC1) and logo (PIC0) fade in a moment after the cursor stops. */
    override fun onGameFocus(game: Game?) {
        hoverGame = game
        hoverTimer?.stop()
        musicTimer?.stop()
        stopGameMusic()
        fadeMovie() // carried along with its box as it moves away
        xmb.showPics(null, null)
        if (game == null) return
        musicTimer = later(900) { startGameMusic(game); startMovie(game) }
        hoverTimer = later(400) {
            loader.execute {
                val p1 = game.pic1?.let { BitmapFactory.decodeFile(it.path) }
                val p0 = game.pic0?.let { BitmapFactory.decodeFile(it.path) }?.let { fitPic0(it) }
                SwingUtilities.invokeLater { if (hoverGame === game && !launching) xmb.showPics(p1, p0) }
            }
        }
    }

    /** PIC0 is drawn at its own size in PSP pixels (310 × 180 on a PSP disc); bigger ones are fitted to that. */
    private fun fitPic0(b: Bitmap): Bitmap {
        if (b.width <= 310 && b.height <= 180) return b
        val k = minOf(310f / b.width, 180f / b.height)
        val out = Bitmap.createBitmap((b.width * k).toInt(), (b.height * k).toInt(), Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(b, null, RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return out
    }

    override fun onIconRect(rect: RectF?, still: Boolean) {
        iconRect = rect
        // The menu moved on (another game, a popup, the options, another level): the movie fades out,
        // carried along with the box, as on the PSP.
        if (rect == null) { if (movie != null) stopMovie() } else if (!still) fadeMovie()
    }

    override fun onSelectButton() = openWindowsSettings()

    override fun onR3Button() = exitToDesktop()

    /** Minimized by Exit to Desktop: every sound off until the window comes back. */
    @Volatile private var quietMinimized = false

    /**
     * Settings › Exit to Desktop, and R3 (pressing the right stick): back to the Windows desktop, either
     * keeping XMB Launcher open, minimized and silent, or closing it.
     */
    private fun exitToDesktop() {
        xmb.showDialog("Exit to the desktop?\nMinimize keeps XMB Launcher open, with its sound off, ready to come back to.",
            listOf("Minimize", "Close", "Cancel"), selected = 0) { b ->
            xmb.closeDialog()
            when (b) {
                0 -> minimizeQuietly()
                1 -> System.exit(0)
            }
        }
    }

    private fun minimizeQuietly() {
        quietMinimized = true
        if (tracks.active) tracks.stop()
        (overlay as? PcVideoView)?.close()
        hoverTimer?.stop(); musicTimer?.stop()
        stopGameMusic()
        stopMovie()
        bgm.stop()
        frame.state = JFrame.ICONIFIED
    }

    /** Back from Exit to Desktop's minimize: the sound comes back on. */
    private fun wakeFromQuiet() {
        if (!quietMinimized) return
        quietMinimized = false
        PcPicks.look { xmb.refresh() } // apps may have come or gone
        refreshMedia()
        startBgm()
        hoverGame?.let { onGameFocus(it) }
    }

    override fun onExit() {
        xmb.showDialog("Do you want to exit?", listOf("Yes", "No"), selected = 1) { b ->
            xmb.closeDialog()
            if (b == 0) System.exit(0)
        }
    }

    override fun gameOptions(game: Game): List<XOption> = game.save?.let { saveOptions(game, it) } ?: (listOf(
        XOption("Information") {
            val lines = buildString {
                append(game.title)
                if (game.discId.isNotEmpty()) append("\n").append(game.discId)
                append("\n").append(game.fileName)
                if (game.size > 0) append("   ").append("%.1f MB".format(game.size / 1048576.0))
                if (game.console != Console.WINDOWS) {
                    val emu = Emulators.programFor(game.console, library.foundEmulators, Config.gameEmulator(game.id))
                    append("\nEmulator: ").append(emu?.let { Emulators.nameOf(it.second) } ?: "none found")
                }
            }
            xmb.showDialog(lines, listOf("OK")) { xmb.closeDialog() }
        },
        XOption("Rename") { renameGame(game) },
        XOption("Reorder") { reorderGame(game) },
    ) + (if (game.console == Console.WINDOWS) emptyList() else listOf(
        XOption("Emulator") { chooseGameEmulator(game) },
    )) + listOf(
        XOption("Hide Game") { hideGame(game) },
        XOption("Game Media") { openGameMedia(game) },
        XOption("Show in Folder") { try { Runtime.getRuntime().exec(arrayOf("explorer.exe", "/select,", game.file.path)) } catch (e: Exception) {} },
        XOption("Rescan Games") { rescan() },
    ))

    private fun saveOptions(game: Game, save: SaveInfo): List<XOption> = listOf(
        XOption("Information") {
            val date = java.text.SimpleDateFormat("yyyy/MM/dd  H:mm", java.util.Locale.US).format(java.util.Date(save.modified))
            val size = if (game.size >= 1048576) "%.1f MB".format(game.size / 1048576.0) else "${(game.size + 1023) / 1024} KB"
            val lines = buildString {
                append(game.title)
                if (save.saveTitle.isNotEmpty()) append("\n").append(save.saveTitle)
                if (save.detail.isNotEmpty()) append("\n").append(save.detail.replace('\n', ' ').take(160))
                append("\n").append(save.name).append("   ").append(date).append("   ").append(size)
            }
            xmb.showDialog(lines, listOf("OK")) { xmb.closeDialog() }
        },
        XOption("Delete") {
            xmb.showDialog("Do you want to delete this saved data?\n${game.title}", listOf("Yes", "No"), selected = 1) { b ->
                xmb.closeDialog()
                if (b == 0) deleteSave(game, save)
            }
        },
        XOption("Change Save Data Folder") { pickSaveFolder() },
    )

    /** Deleted saves go to the Recycle Bin, so a mistake can be undone. */
    private fun deleteSave(game: Game, save: SaveInfo) {
        val ok = try { Desktop.getDesktop().moveToTrash(save.folder) } catch (e: Exception) { false }
        if (ok) {
            savesShown = savesShown - game
            xmb.refresh()
            xmb.showDialog("The saved data was moved to the Recycle Bin.", listOf("OK")) { xmb.closeDialog() }
        } else {
            xmb.showDialog("The saved data could not be deleted.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun pickSaveFolder() {
        val f = pick(JFileChooser.DIRECTORIES_ONLY, "Choose PPSSPP's SAVEDATA folder") ?: return
        Config.saveFolder = f.path
    }

    // ---------------------------------------------------------------- starting games

    override fun onLaunch(game: Game) {
        if (game.save != null) return
        val program = if (game.console == Console.WINDOWS) null
        else Emulators.programFor(game.console, library.foundEmulators, Config.gameEmulator(game.id)) ?: run {
            xmb.showDialog(
                "No ${game.console.label} emulator was found on this PC.\nChoose its program with △ › Emulator on ${game.console.listTitle}.",
                listOf("OK"),
            ) { xmb.closeDialog() }
            return
        }
        launching = true
        hoverTimer?.stop()
        musicTimer?.stop()
        bgm.stop(1000) // it fades away under the launch; before the game's music stops, which would let it back in
        stopGameMusic(); stopMovie()
        val go = {
            val started = try {
                if (program == null) {
                    Desktop.getDesktop().open(game.file)
                } else {
                    val (emu, exe) = program
                    val p = ProcessBuilder(emu.command(exe, game.file)).directory(exe.parentFile).start()
                    p.onExit().thenRun { SwingUtilities.invokeLater { comeBack() } }
                }
                true
            } catch (e: Exception) {
                System.err.println("Could not start ${game.title}: $e")
                false
            }
            if (started) {
                frame.state = JFrame.ICONIFIED
                gameRunning = true
            } else {
                launching = false
                startBgm()
                removeIntro()
                xmb.setChrome(1f, 1f)
                val name = if (program == null) game.title else program.first.name
                xmb.showDialog("Could not start $name.", listOf("OK")) { xmb.closeDialog() }
            }
        }
        if (Config.launchAnim) {
            // The menu and clock drop away first, leaving only the waves for the game boot to wash over.
            xmb.setChrome(0f, 0f, speed = 25f)
            showIntro(IntroView.Mode.GAME, word = Config.launchWord(game.console), onCue = { sfx.play(Sfx.Id.LAUNCH, force = true) }) { go() }
        } else {
            sfx.play(Sfx.Id.LAUNCH)
            go()
        }
    }

    private var gameRunning = false

    /** Back from a game: the menu returns, as when the phone comes back to the launcher. */
    private fun backFromGame() {
        if (!gameRunning && !launching) return
        if (frame.state == JFrame.ICONIFIED) return
        gameRunning = false
        launching = false
        removeIntro()
        xmb.setChrome(1f, 1f)
        startBgm()
    }

    private fun comeBack() {
        if (!gameRunning) return
        frame.state = JFrame.NORMAL
        frame.toFront()
        backFromGame()
        panel.requestFocusInWindow()
    }

    private fun openBrowser() {
        try { Desktop.getDesktop().browse(java.net.URI("https://www.google.com/")) } catch (e: Exception) {
            xmb.showDialog("The web browser could not be opened.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun openWindowsSettings() {
        try { Desktop.getDesktop().browse(java.net.URI("ms-settings:")) } catch (e: Exception) {
            xmb.showDialog("Windows Settings could not be opened.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    // ---------------------------------------------------------------- typing

    /** A line being typed: shown in a dialog, as the phone shows its keyboard's text. */
    private class TextEntry(val title: String, val message: String?, var text: String, val done: (String) -> Unit, val secret: Boolean = false) { var sel = 0 }

    private var text: TextEntry? = null

    private fun askText(title: String, message: String?, start: String, secret: Boolean = false, done: (String) -> Unit) {
        text = TextEntry(title, message, start, done, secret)
        showText()
    }

    private fun showText() {
        val t = text ?: return
        val body = buildString {
            append(t.title)
            if (!t.message.isNullOrEmpty()) append("\n").append(t.message)
            // A key is shown as dots, so it isn't seen on screen.
            append("\n\n").append(if (t.secret) "•".repeat(t.text.length.coerceAtMost(40)) else t.text).append("_")
        }
        xmb.showDialog(body, listOf("OK", "Cancel"), selected = t.sel) { b -> finishText(b == 0) }
    }

    private fun finishText(ok: Boolean) {
        val t = text ?: return
        text = null
        xmb.closeDialog()
        sfx.play(if (ok) Sfx.Id.OK else Sfx.Id.CANCEL)
        if (ok) t.done(t.text)
    }

    private fun textKey(e: java.awt.event.KeyEvent) {
        val t = text ?: return
        when (e.keyCode) {
            AwtKey.VK_ENTER -> finishText(t.sel == 0)
            AwtKey.VK_ESCAPE -> finishText(false)
            AwtKey.VK_LEFT -> { t.sel = 0; showText() }
            AwtKey.VK_RIGHT -> { t.sel = 1; showText() }
            AwtKey.VK_BACK_SPACE -> { t.text = t.text.dropLast(1); showText() }
            AwtKey.VK_V -> if (e.isControlDown) {
                val clip = try { Toolkit.getDefaultToolkit().systemClipboard.getData(java.awt.datatransfer.DataFlavor.stringFlavor) as String } catch (x: Exception) { "" }
                t.text = (t.text + clip.lines().firstOrNull().orEmpty()).take(200); showText()
            }
        }
    }

    private fun textTyped(ch: Char) {
        val t = text ?: return
        if (ch.isISOControl() || t.text.length >= 200) return
        t.text += ch
        showText()
    }

    // ---------------------------------------------------------------- Settings › System Update

    /** This copy's version; in test mode XMB_FAKE_VERSION stands in for it, to try the update offer. */
    private val version: String = System.getenv("XMB_FAKE_VERSION")?.takeIf { System.getenv("XMB_SCRIPT") != null } ?: VERSION
    private var updateCheckedNow = false
    private var updateBusy = false

    /** At most once a day, once the menu is up: says so only when a newer release for Windows is out. */
    private fun autoCheckForUpdate() {
        if (updateCheckedNow || !Config.updateAtStart || Updates.isTestBuild(version)) return
        if (System.currentTimeMillis() - Config.lastUpdateCheck < 20 * 3600_000L && System.getenv("XMB_SCRIPT") == null) return
        updateCheckedNow = true
        checkForUpdate(manual = false)
    }

    private fun windowsAsset(r: Updates.Release) = r.asset { n ->
        (n.endsWith(".exe") || n.endsWith(".msi") || n.endsWith(".zip")) && ("windows" in n || "-pc" in n || "win64" in n)
    }

    private fun checkForUpdate(manual: Boolean) {
        if (updateBusy) return
        updateBusy = true
        if (manual) xmb.showDialog("Checking for updates...", emptyList()) {}
        Thread({
            val r = Updates.latest()
            SwingUtilities.invokeLater {
                updateBusy = false
                // The check at start never covers a dialog that's open, or a game being played: it's tried
                // again a minute later.
                if (!manual && (r == null || xmb.hasDialog || clipEditor != null || gameRunning || bootLocked)) {
                    if (r != null) later(60_000) { updateCheckedNow = false; autoCheckForUpdate() }
                    return@invokeLater
                }
                if (!manual) Config.lastUpdateCheck = System.currentTimeMillis()
                if (manual) xmb.closeDialog()
                offerUpdate(r, manual)
            }
        }, "update-check").apply { isDaemon = true }.start()
    }

    private fun offerUpdate(r: Updates.Release?, manual: Boolean) {
        if (r == null) {
            xmb.showDialog("The update server could not be reached.\nCheck the internet connection and try again.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        val test = Updates.isTestBuild(version)
        val newer = !test && Updates.isNewer(r.version, version)
        val win = windowsAsset(r)
        when {
            test && manual && win != null ->
                xmb.showDialog("This is a test build ($version).\nThe latest release is version ${r.version}.\nDo you want to install it?", listOf("Install", "Cancel"), selected = 1) { b ->
                    xmb.closeDialog()
                    if (b == 0) startUpdate(r, win)
                }
            test && manual ->
                xmb.showDialog("This is a test build ($version).\nThe latest release is version ${r.version}.", listOf("Open Release Page", "OK"), selected = 1) { b ->
                    xmb.closeDialog()
                    if (b == 0) openPage(r.page)
                }
            newer && win != null ->
                xmb.showDialog("A new version of XMB Launcher is available.\nVersion ${r.version} (you have $version)\nDo you want to update now?", listOf("Update", "Not Now")) { b ->
                    xmb.closeDialog()
                    if (b == 0) startUpdate(r, win)
                }
            newer && manual ->
                xmb.showDialog("Version ${r.version} is out, but it has no Windows download yet.\nYou have version $version.", listOf("Open Release Page", "OK"), selected = 1) { b ->
                    xmb.closeDialog()
                    if (b == 0) openPage(r.page)
                }
            manual -> xmb.showDialog("XMB Launcher is up to date.\nVersion $version", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun openPage(url: String) {
        try { Desktop.getDesktop().browse(java.net.URI(url)) } catch (e: Exception) {
            xmb.showDialog("The page could not be opened.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    /** An installer (.exe or .msi) is downloaded and started, and the app closes for it; a .zip opens its release page. */
    private fun startUpdate(r: Updates.Release, a: Updates.Asset) {
        if (a.name.lowercase().endsWith(".zip")) { openPage(r.page); return }
        updateBusy = true
        val mb = if (a.size > 0) " (%.1f MB)".format(a.size / 1048576.0) else ""
        xmb.showDialog("Downloading the update$mb...\n0%", emptyList()) {}
        val out = File(System.getProperty("java.io.tmpdir"), "XMB Launcher update/" + a.name.replace(Regex("[\\\\/:*?\"<>|]"), "_"))
        Thread({
            val ok = Updates.download(a, out) { p -> SwingUtilities.invokeLater { if (updateBusy) xmb.showDialog("Downloading the update$mb...\n$p%", emptyList()) {} } }
            SwingUtilities.invokeLater {
                updateBusy = false
                if (!ok) {
                    out.delete()
                    xmb.showDialog("The update could not be downloaded.\nCheck the internet connection and try again.", listOf("OK")) { xmb.closeDialog() }
                    return@invokeLater
                }
                try {
                    Desktop.getDesktop().open(out) // the installer asks Windows for permission itself
                    System.exit(0)
                } catch (e: Exception) {
                    xmb.showDialog("The installer could not be started.\nIt was saved to:\n${out.path}", listOf("OK")) { xmb.closeDialog() }
                }
            }
        }, "update-download").apply { isDaemon = true }.start()
    }

    // ---------------------------------------------------------------- icon packs

    /** Theme Settings › XMB Icons › Load Icon Pack: icons, a font and boot texts, matched by file name. */
    private fun loadIconPack() {
        val folder = pick(JFileChooser.DIRECTORIES_ONLY, "Choose the folder with the icon pack") ?: return
        xmb.showDialog("Loading the icon pack...", emptyList()) {}
        loader.execute {
            val r = try { IconPack.import(folder) } catch (e: Exception) { null }
            SwingUtilities.invokeLater {
                xmb.closeDialog()
                when {
                    r == null -> xmb.showDialog("The icon pack could not be loaded.", listOf("OK")) { xmb.closeDialog() }
                    r.empty -> xmb.showDialog("No XMB icons were found in that folder.\nIcons are PNG files named like cat_game.png or psp.png.", listOf("OK")) { xmb.closeDialog() }
                    else -> {
                        val what = buildString {
                            append("${r.icons} icons")
                            if (r.font) append(", a font")
                            if (r.texts > 0) append(", ${r.texts} boot text" + if (r.texts > 1) "s" else "")
                        }
                        xmb.showDialog("Loaded $what.\nThe app restarts to use the icon pack.", listOf("OK", "Later")) { b ->
                            xmb.closeDialog()
                            Config.useIconPack = true
                            if (b == 0) restartApp()
                        }
                    }
                }
            }
        }
    }

    private fun setLook(pack: Boolean) {
        if (pack == IconPack.active) return
        Config.useIconPack = pack
        xmb.showDialog("The app restarts to change the icons.", listOf("OK", "Later")) { b ->
            xmb.closeDialog()
            if (b == 0) restartApp()
        }
    }

    /** Starts the app again (the same program and arguments) and closes this one. */
    private fun restartApp() {
        try {
            val info = ProcessHandle.current().info()
            val cmd = listOf(info.command().orElseThrow()) + info.arguments().orElse(emptyArray()).toList()
            ProcessBuilder(cmd).start()
            System.exit(0)
        } catch (e: Exception) {
            xmb.showDialog("Close and open the app again to see the change.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    // ---------------------------------------------------------------- Game Media and art sources

    /** Settings › Screen Scraper: where missing game art comes from, as on the phone. */
    private fun artItems(): List<XItem> = listOf(
        XItem(
            title = "Find Missing Media Now", icon = icon("network_update"),
            subtitle = { "Looks again for anything games are missing, from every source that's on" },
            action = {
                for (g in library.games) GameMedia.forgetMissing(g)
                rescan()
                xmb.showDialog("Looking for missing icons and backdrops.\nThey arrive in the background as they are found.", listOf("OK")) { xmb.closeDialog() }
            },
        ),
        XItem(
            title = "SteamGridDB", icon = icon("network_update"),
            subtitle = { "Icons and backdrops made by fans, for every kind of game" },
            value = { if (Config.sgdbKey != null) "Signed in" else "Off" },
            sub = level(
                XItem(title = "Get an API Key", icon = icon("browser"), subtitle = { "Free on steamgriddb.com: Preferences › API" },
                    action = { try { Desktop.getDesktop().browse(java.net.URI(com.rudra.xmb.Sgdb.KEY_PAGE)) } catch (e: Exception) {} }),
                XItem(title = "Enter API Key", icon = icon("system_settings"), subtitle = { "Paste the key copied from the website (Ctrl+V)" },
                    action = { askSgdbKey() }),
                XItem(title = "Sign Out", icon = icon("system_settings"), subtitle = { "Forget the key" },
                    action = {
                        if (Config.sgdbKey == null) xmb.showDialog("No key is saved.", listOf("OK")) { xmb.closeDialog() }
                        else { Config.sgdbKey = null; xmb.refresh(); xmb.showDialog("The key was removed.", listOf("OK")) { xmb.closeDialog() } }
                    }),
            ),
        ),
        toggle("Libretro Thumbnails", icon("network_update"), { Config.libretroArt }, {
            Config.libretroArt = it
            if (it) rescan()
        }, info = "Title screens and snaps for older consoles' games, with no account"),
    )

    private fun askSgdbKey() {
        askText("SteamGridDB API Key", "Paste the key from steamgriddb.com (Preferences › API).", "", secret = true) { key ->
            val k = key.trim()
            if (k.isEmpty()) return@askText
            xmb.showDialog("Checking the key...", emptyList()) {}
            loader.execute {
                val ok = com.rudra.xmb.Sgdb.check(k)
                SwingUtilities.invokeLater {
                    xmb.closeDialog()
                    when (ok) {
                        true -> {
                            Config.sgdbKey = k
                            rescan()
                            xmb.showDialog("Signed in to SteamGridDB.\nMissing icons and backdrops will be fetched from it.", listOf("OK")) { xmb.closeDialog() }
                        }
                        false -> xmb.showDialog("SteamGridDB did not accept that key.", listOf("OK")) { xmb.closeDialog() }
                        null -> xmb.showDialog("SteamGridDB could not be reached.\nCheck the connection and try again.", listOf("OK")) { xmb.closeDialog() }
                    }
                }
            }
        }
    }

    /** △ › Game Media: the game's icon, backdrop and music, as on the phone. */
    private fun openGameMedia(game: Game) {
        fun current(): Game = library.games.firstOrNull { it.id == game.id } ?: game
        fun from(kind: String): String {
            val g = current()
            return when (GameMedia.source(g, kind)) {
                GameMedia.MANUAL -> "Your choice"
                "sgdb" -> "SteamGridDB"
                "libretro" -> "Libretro"
                else -> when (kind) {
                    GameMedia.ICON -> if (g.icon0 != null) "Own" else "None"
                    GameMedia.BACKDROP -> if (g.pic1 != null) "Own" else "None"
                    else -> when {
                        g.snd0 != null -> "Disc"
                        g.icon1?.let { f -> try { com.rudra.xmb.media.Psmf.music(f.readBytes()) } catch (e: Exception) { null } } != null -> "Disc"
                        GameMusic.songFor(g.title) != null || GameMusic.songFor(g.originalTitle) != null -> "Music folder"
                        else -> "None"
                    }
                }
            }
        }
        fun kindItem(kind: String, title: String, iconName: String, about: String): XItem {
            val music = kind == GameMedia.MUSIC
            // Music has no online source: it comes from the Game Music Folder or a file you choose.
            val choices = listOfNotNull(
                if (music) null else XItem(
                    title = "Browse Online", icon = icon("network_update"),
                    subtitle = { "Choices from every source you're signed in to" },
                    action = { browseOnline(current(), kind) },
                ),
                XItem(
                    title = "Choose a File", icon = icon("memstick"),
                    subtitle = { if (music) "A song or sound file on this PC" else "A picture on this PC" },
                    action = { if (music) chooseMusicFile(current()) else choosePictureFile(current(), kind) },
                ),
                XItem(
                    title = if (music) "Remove Music" else "Use Automatic", icon = icon("system_settings"),
                    subtitle = { if (music) "The game's own music, or the music folder's" else "Go back to the game's own, or what was found online" },
                    action = {
                        GameMedia.useAutomatic(current(), kind)
                        mediaChanged(kind != GameMedia.MUSIC)
                    },
                ),
            )
            return XItem(title = title, icon = icon(iconName), subtitle = { about }, value = { from(kind) },
                sub = XLevel(items = { choices }, emptyText = { "" }))
        }
        val items = listOf(
            kindItem(GameMedia.ICON, "Icon", "umd", "The picture shown in the game list"),
            kindItem(GameMedia.BACKDROP, "Backdrop", "theme_wallpaper", "Shown behind the menu while the game is selected"),
            kindItem(GameMedia.MUSIC, "Music", "cat_music", "Plays while the game is selected"),
            XItem(
                title = "Search Name", icon = icon("browser"),
                subtitle = { "The name every source looks the game up by. Change it if the wrong game is found" },
                value = { GameMedia.searchName(current()) ?: current().title },
                action = {
                    val g = current()
                    askText("Search Name", "The name to look this game up by. Leave it empty to use \"${g.title}\".", GameMedia.searchName(g) ?: g.title) { name ->
                        GameMedia.setSearchName(g, name.trim().takeIf { it.isNotEmpty() && it != g.title })
                        rescan()
                    }
                },
            ),
            XItem(
                title = "Find Missing Media", icon = icon("network_update"),
                subtitle = { "Asks every source again for what this game doesn't have" },
                action = {
                    GameMedia.forgetMissing(current())
                    rescan()
                    val any = Config.sgdbKey != null || (Config.libretroArt && current().console.libretro != null)
                    xmb.showDialog(if (any) "Looking for this game's missing media.\nIt arrives in the background as it is found."
                        else "No source is on for this game.\nEnter a SteamGridDB key in Settings › Screen Scraper.", listOf("OK")) { xmb.closeDialog() }
                },
            ),
        )
        xmb.openLevel(XItem(title = "Game Media"), XLevel(items = { items }, emptyText = { "" }))
    }

    /** Game Media › Icon (or Backdrop) › Browse Online: every source's pictures, shown like games to pick from. */
    private fun browseOnline(game: Game, kind: String) {
        if (Config.sgdbKey == null && !(Config.libretroArt && game.console.libretro != null)) {
            xmb.showDialog("Sign in to a source first:\nSettings › Screen Scraper › SteamGridDB.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        xmb.showDialog("Searching...", emptyList()) {}
        loader.execute {
            val list = GameMedia.onlineChoices(game, kind)
            // Previews first, so choices with nothing behind them (libretro's guesses) are left out.
            val thumbs = list?.let { l -> GameMedia.thumbnails(l.map { it.thumb }) }
            SwingUtilities.invokeLater {
                xmb.closeDialog()
                val found = list?.indices?.filter { thumbs!![it] != null }.orEmpty()
                when {
                    list == null -> xmb.showDialog("The sources can't be reached. Check the connection and try again.", listOf("OK")) { xmb.closeDialog() }
                    found.isEmpty() -> xmb.showDialog("Nothing was found for \"${GameMedia.searchName(game) ?: game.title}\".\nIf it is listed under another name, change the Search Name.", listOf("OK")) { xmb.closeDialog() }
                    else -> {
                        val fallback = Icons.consoleGameIcon(game.console)
                        val items = found.map { i ->
                            val c = list[i]
                            val thumb = Bitmap(thumbs!![i]!!)
                            XItem(
                                title = c.label, icon = fallback, picture = thumb,
                                onFocus = if (kind == GameMedia.BACKDROP) ({ xmb.showPics(thumb, null) }) else null,
                                action = {
                                    xmb.showDialog("Please wait...", emptyList()) {}
                                    loader.execute {
                                        val ok = GameMedia.chooseOnline(game, kind, c)
                                        SwingUtilities.invokeLater {
                                            xmb.closeDialog()
                                            if (ok) { xmb.closeLevel(); mediaChanged() }
                                            else xmb.showDialog("That picture could not be used.", listOf("OK")) { xmb.closeDialog() }
                                        }
                                    }
                                },
                            )
                        }
                        xmb.openLevel(XItem(title = "Browse Online"), XLevel(items = { items }, emptyText = { "" }, gameList = true))
                    }
                }
            }
        }
    }

    /** Shows a game's new media: pictures are loaded again, and its music restarts. */
    private fun mediaChanged(pictures: Boolean = true) {
        library.reapply()
        if (pictures) xmb.clearIconCache()
        xmb.refresh()
        hoverGame?.let { h -> library.games.firstOrNull { it.id == h.id }?.let { onGameFocus(it) } }
    }

    private fun choosePictureFile(game: Game, kind: String) {
        val f = pick(JFileChooser.FILES_ONLY, if (kind == GameMedia.ICON) "Choose the game's icon" else "Choose the game's backdrop",
            FileNameExtensionFilter("Pictures", "png", "jpg", "jpeg", "gif", "bmp")) ?: return
        if (GameMedia.choosePicture(game, kind, f)) mediaChanged()
        else xmb.showDialog("That file could not be used.\nChoose a picture, such as PNG or JPEG.", listOf("OK")) { xmb.closeDialog() }
    }

    /** Game Media › Music › Choose a File: the song is read, then the clip screen picks its part. */
    private var clipEditor: com.rudra.xmb.MusicClipView? = null

    private fun chooseMusicFile(game: Game) {
        val f = pick(JFileChooser.FILES_ONLY, "Choose the game's music",
            FileNameExtensionFilter("Sound files", *AudioFile.EXTENSIONS.toTypedArray())) ?: return
        xmb.showDialog("Reading the song...", emptyList()) {}
        loader.execute {
            val song = GameMedia.Song.open(f)
            SwingUtilities.invokeLater {
                xmb.closeDialog()
                when {
                    song == null -> xmb.showDialog(AudioFile.problem(f), listOf("OK")) { xmb.closeDialog() }
                    song.durMs < com.rudra.xmb.MusicClipView.MIN_SECONDS * 1000L ->
                        xmb.showDialog("This music file is too short.\nIt needs to be at least ${com.rudra.xmb.MusicClipView.MIN_SECONDS} seconds long.", listOf("OK")) { xmb.closeDialog() }
                    else -> openClipEditor(game, song)
                }
            }
        }
    }

    private fun openClipEditor(game: Game, song: GameMedia.Song) {
        // The game's music and the background music hush while the song is listened to.
        stopGameMusic(); stopMovie()
        bgm.duck = 0f
        fun close() {
            clipEditor?.release()
            clipEditor = null
            bgm.duck = 1f
            panel.repaint()
        }
        clipEditor = com.rudra.xmb.MusicClipView(ctx, Look.typeface, song.player { Config.gameMusicVolume }, song.name, song.durMs,
            { sfx.play(it) },
            onDone = { startMs, seconds ->
                close()
                xmb.showDialog("Saving the music clip...", emptyList()) {}
                loader.execute {
                    val ok = GameMedia.chooseMusic(game, song, startMs, seconds)
                    SwingUtilities.invokeLater {
                        xmb.closeDialog()
                        if (ok) mediaChanged(pictures = false)
                        else xmb.showDialog("The music clip could not be saved.", listOf("OK")) { xmb.closeDialog() }
                    }
                }
            },
            onCancel = {
                close()
                hoverGame?.let { onGameFocus(it) }
            })
        panel.repaint()
    }

    // ---------------------------------------------------------------- file dialogs

    /** Windows' file dialog, over the menu; the cursor shows while it is open. */
    private fun pick(mode: Int, title: String, filter: FileNameExtensionFilter? = null): File? {
        // Test mode (with XMB_SCRIPT): the file to use, in place of the dialog.
        if (System.getenv("XMB_SCRIPT") != null) System.getenv("XMB_PICK")?.let { return File(it) }
        // Windows' own Explorer-style picker; Java's only if that can't be shown.
        val cursor0 = panel.cursor
        panel.cursor = Cursor.getDefaultCursor()
        try {
            val types = filter?.let { listOf(it.description to it.extensions.toList()) } ?: emptyList()
            val f = WinDialog.open(title, mode == JFileChooser.DIRECTORIES_ONLY, types, frame.title,
                okLabel = if (mode == JFileChooser.DIRECTORIES_ONLY) "Use This Folder" else null)
            return f
        } catch (e: WinDialog.Unavailable) {
            // falls through to Java's dialog
        } finally {
            panel.cursor = cursor0
            panel.requestFocusInWindow()
        }
        try { javax.swing.UIManager.setLookAndFeel(javax.swing.UIManager.getSystemLookAndFeelClassName()) } catch (e: Exception) {}
        val ch = JFileChooser().apply {
            fileSelectionMode = mode
            dialogTitle = title
            if (filter != null) fileFilter = filter
        }
        val cursor = panel.cursor
        panel.cursor = Cursor.getDefaultCursor()
        val ok = ch.showOpenDialog(frame) == JFileChooser.APPROVE_OPTION
        panel.cursor = cursor
        panel.requestFocusInWindow()
        return if (ok) ch.selectedFile else null
    }

    companion object {
        /** "1.0.8" in a release, "1.0-dev" in a build made on this PC (see desktop/build.gradle.kts). */
        val VERSION: String = App::class.java.getResource("/xmb-version.txt")?.readText()?.trim()?.ifEmpty { null } ?: "1.0-dev"
        private val DEBUG = System.getenv("XMB_DEBUG") != null
        private const val CLOCK_AFTER_BOOT_MS = 0L
        private val WAVE_STYLES = listOf("original" to "Original", "classic" to "Waves Classic", "modern" to "Waves Modern")
        private val MENU_AFTER_BOOT_MS = (350L * com.rudra.xmb.WaveShader.BOOT_PACE).toLong()
        private const val BOOT_HOLD_MS = 600L

        /** Consoles an emulator can be chosen for. */
        private val EMULATED = Console.values().filter { it != Console.WINDOWS && it != Console.ANDROID }

        /** The sounds that can be replaced, with their names in Settings (as on the phone). */
        private val SOUND_NAMES = listOf(
            "up" to "Cursor and Confirm", "down" to "Cursor Back and Cancel", "notice" to "Options Open",
            "notice_back" to "Options Close", "launch" to "Game Boot", "boot" to "Power-On", "bgm" to "Background Music",
        )
    }
}
