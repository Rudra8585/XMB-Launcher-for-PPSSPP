package com.rudra.xmb

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import com.rudra.xmb.media.ClipPlayer
import com.rudra.xmb.media.PmfPlayer
import com.rudra.xmb.media.Snd0Player
import java.util.concurrent.Executors
import kotlin.math.abs

class MainActivity : Activity(), XmbHost, BubbleHost {
    private lateinit var prefs: Prefs
    private lateinit var pack: AssetPack
    private lateinit var sfx: Sfx
    private lateinit var library: GameLibrary
    private lateinit var saveLibrary: SaveLibrary
    private lateinit var androidApps: AndroidApps
    private lateinit var root: AspectFrame
    private lateinit var waves: WaveView
    private lateinit var xmb: XmbView
    private lateinit var video: TextureView
    /** Plays an animated picture (SteamGridDB's animated grids are often WebP or APNG) as the movie. */
    private lateinit var animIcon: android.widget.ImageView
    /** Behind a movie narrower or shorter than the icon: the movie itself, blurred, filling the rest. */
    private lateinit var movieBack: android.widget.ImageView
    private lateinit var font: Typeface
    private var intro: IntroView? = null
    private var launching = false

    private val handler = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val snd0 = Snd0Player { prefs.gameMusicVolume }
    private val icon1 = PmfPlayer()
    private val clip = ClipPlayer { prefs.gameMusicVolume } // music and movies of games that don't carry PSP ones
    private val discLibraries = HashMap<Console, DiscLibrary>()

    /** The library for a console other than the PSP, made (and told how to report changes) on first use. */
    private fun discLib(c: Console): DiscLibrary = discLibraries.getOrPut(c) {
        DiscLibrary(this, c, { prefs.sgdbKey }, { prefs.musicFolder }, if (c == Console.ANDROID) ({ prefs.apps }) else null,
            { prefs.screenScraper() }, { artSources() }, { prefs.libretroArt }, { prefs.wantsArt(it) }).also { l ->
            l.listener = { xmb.forgetIcons("${c.key}/"); xmb.refresh() }
        }
    }
    /**
     * PSP games are listed by [GameLibrary]; this does their Game Media and art downloads only (it is
     * never scanned).
     */
    private val pspMedia: DiscLibrary by lazy {
        DiscLibrary(this, Console.PSP, { prefs.sgdbKey }, { null }, null,
            { prefs.screenScraper() }, { artSources() }, { prefs.libretroArt }, { prefs.wantsArt(it) }).also { l ->
            l.listener = { xmb.clearIconCache(); xmb.refresh() }
        }
    }

    /** The library that keeps [c]'s games' media: [pspMedia] for the PSP. */
    private fun mediaLib(c: Console): DiscLibrary? = if (c == Console.PSP) pspMedia else discLibraries[c]

    private var videoSurface: Surface? = null
    private var iconRect: RectF? = null
    private var videoPlaying = false
    private var hoverGame: Game? = null
    private val hoverToken = Any()
    private var installDialogShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // Every device boot starts the app from scratch, with the power-on sequence; nothing is restored.
        newBoot = isNewBoot()
        val restored = if (newBoot) null else savedInstanceState
        super.onCreate(restored)
        // Android hands every button to the on-screen keyboard app before the window in front. One left
        // active by another app (a browser's address bar) can keep the confirm button to itself until the
        // device sleeps. Nothing is typed in this window (text is entered in dialogs, which have their
        // own), so it stays out of the keyboard's reach.
        window.addFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        noteHomeLaunch(intent)
        start(restored)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        noteHomeLaunch(intent)
    }

    /** Started by the Home button or at boot: this is the home screen, whatever the package query says. */
    private var launchedAsHome = false

    private fun noteHomeLaunch(intent: Intent?) {
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) {
            launchedAsHome = true
            homeSinceLaunch = true
        }
    }

    /**
     * The Home button was pressed since the game started: PPSSPP was only sent to the background and
     * is still running. Without it, coming back here means PPSSPP closed itself (Exit, or Back from its
     * menu), as Android then simply returns to the home screen.
     */
    private var homeSinceLaunch = false

    private var newBoot = false

    /**
     * True the first time this runs after the device booted. Kept in device-protected storage, which
     * (unlike the normal settings) can be read before the user is unlocked at power-on.
     */
    private fun isNewBoot(): Boolean {
        val count = android.provider.Settings.Global.getInt(contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        val store = createDeviceProtectedStorageContext().getSharedPreferences("boot", MODE_PRIVATE)
        if (count < 0 || store.getInt("bootCount", -2) == count) return false
        store.edit().putInt("bootCount", count).apply()
        return true
    }

    private var started = false
    private var resumedNow = false

    private fun start(savedInstanceState: Bundle?) {
        started = true
        prefs = Prefs(this)
        Themes.customBase = prefs.customColor
        if (newBoot) prefs.ppssppOpen = false // nothing survives a restart of the device
        pack = AssetPack(this, prefs.useImported)
        sfx = Sfx(this, pack, prefs)
        font = Fonts.typeface(prefs.font, pack.font(), ownFontFile)
        library = GameLibrary(this, { pspMedia.mediaDir(it) }, { prefs.pspHdArt }, { prefs.pspUpscale })
        library.onArt = { xmb.clearIconCache(); xmb.refresh() }
        library.onUpscale = { upscaleChanged(it) }
        library.onReady = { if (prefs.pspHdArt) pspMedia.complete(it) }
        saveLibrary = SaveLibrary(this)
        androidApps = AndroidApps(this)

        root = AspectFrame(this).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            force169 = prefs.screen169
        }
        waves = WaveView(this).apply {
            setStyle(waveStyleNumber(prefs.waveStyle))
            setPalette(palette())
            setAnimated(true)
        }
        xmb = XmbView(this, this, font).apply { clock24 = prefs.clock24 }
        video = TextureView(this).apply {
            alpha = 0f
            isOpaque = false
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                    videoSurface = Surface(st)
                }
                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                    icon1.stop()
                    videoSurface?.release(); videoSurface = null
                    return true
                }
                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
            }
        }
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        root.addView(waves, FrameLayout.LayoutParams(match, match))
        background = android.widget.ImageView(this).apply {
            scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
            visibility = View.GONE
        }
        root.addView(background, FrameLayout.LayoutParams(match, match))
        root.addView(xmb, FrameLayout.LayoutParams(match, match))
        movieBack = android.widget.ImageView(this).apply {
            alpha = 0f
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
        }
        root.addView(movieBack, FrameLayout.LayoutParams(144, 80))
        root.addView(video, FrameLayout.LayoutParams(144, 80))
        animIcon = android.widget.ImageView(this).apply {
            alpha = 0f
            // The whole picture, never cropped: placed in the icon at its own shape, over [movieBack].
            scaleType = android.widget.ImageView.ScaleType.FIT_XY
        }
        root.addView(animIcon, FrameLayout.LayoutParams(144, 80))
        // The bubble tabs, to the right of the XMB: R1 / L1 or a two-finger swipe slide between them.
        favView = BubbleView(this, this, font, "Favorite Apps").apply {
            emptyText = "Press △ on an app in All Apps to add it here."
            visibility = View.GONE
        }
        allView = BubbleView(this, this, font, "All Apps").apply { emptyText = "Please wait..."; visibility = View.GONE }
        root.addView(favView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(allView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        // The tutorials, over everything.
        tour = TourView(this, font) { sfx.play(it) }.apply {
            paused = { xmb.hasDialog || intro != null || bootLocked || clipEditor != null }
        }
        root.addView(tour, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
        goFullscreen() // needs the decor view, so only after setContentView
        GameNames.names = prefs.gameNames
        applyPerformance()
        applyVibrant()

        val reopened = intent.getBooleanExtra(Restarter.EXTRA_REOPENED, false)
        xmb.setCategories(buildMenu(), start = if (reopened) 0 else 4)
        library.listener = { xmb.refresh(); refreshFreeSpace() }
        Media.onThumb = { xmb.invalidate() }
        AppPicks.scan(this) { xmb.refresh() }
        library.scan(prefs.gameFolders)
        for (c in prefs.consoles) if (c != Console.PSP) discLib(c).scan(prefs.folders(c))
        saveLibrary.listener = { xmb.refresh() }
        saveLibrary.scan(prefs.saveFolder)
        // The bubble tabs' icons take a few seconds to draw: ready them in the background, before R1.
        handler.postDelayed({ loadBubbles() }, BUBBLES_AFTER_START_MS)

        val debugIntro = if (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            intent.getStringExtra("debugIntro") // e.g. "boot@2.0" or "game@1.9"
        } else null
        if (debugIntro != null) {
            val mode = if (debugIntro.startsWith("game")) IntroView.Mode.GAME else IntroView.Mode.BOOT
            showIntro(mode, onCue = {}) {}
            val at = debugIntro.substringAfter('@').toFloatOrNull() ?: 1f
            intro?.frozenAt = at
            xmb.setChrome(0f, 0f, instant = true)
            if (mode == IntroView.Mode.BOOT) waves.freezeBoot(at)
        } else if (prefs.bootAnim && !reopened && (newBoot || (savedInstanceState == null && !launchedAsHome && !isHomeApp()))) {
            // While the device is locked the menu stays hidden behind the lock screen, so the power-on
            // sequence waits for the unlock instead of playing where nobody can see it.
            if (deviceLocked()) {
                bootWaiting = true
                xmb.setChrome(0f, 0f, instant = true)
                // Android says when the user has unlocked; the checks on resume can come a moment too early.
                try { registerReceiver(unlocked, android.content.IntentFilter(Intent.ACTION_USER_PRESENT)) } catch (e: Exception) {}
            }
            else playBoot() // the background music follows the power-on sound
        } else {
            sfx.setBgm(prefs.bgm)
            applyBackground()
            checkEmulator()
            handler.postDelayed({ firstTour() }, 800)
        }
        xmb.requestFocus()
    }

    private val bootToken = Any()

    /** The power-on sequence is waiting for the device to be unlocked. */
    private var bootWaiting = false

    private fun deviceLocked(): Boolean =
        (getSystemService(KEYGUARD_SERVICE) as? android.app.KeyguardManager)?.isKeyguardLocked == true

    private val unlocked = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: Intent) {
            handler.postDelayed({ bootAfterUnlock() }, 150)
        }
    }

    /** Plays the power-on sequence that waited for the unlock, once the menu can be seen. */
    private fun bootAfterUnlock() {
        if (!bootWaiting || deviceLocked()) return
        bootWaiting = false
        try { unregisterReceiver(unlocked) } catch (e: Exception) {}
        playBoot()
    }

    private fun warmIcons() {
        val icons = xmb.iconsToWarm()
        Thread({ icons.forEach(xmb::warm) }, "warm icons").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }

    // ------------------------------------------------------------ tutorials

    private lateinit var tour: TourView

    /** The controls tutorial, the first time the menu appears; it waits behind any message shown first. */
    private fun firstTour() {
        if (!prefs.tutorialDone && !tour.active) controlsTour()
    }

    private fun hasGamepad() = android.view.InputDevice.getDeviceIds().any { id ->
        val d = android.view.InputDevice.getDevice(id)
        d != null && !d.isVirtual && (d.sources and android.view.InputDevice.SOURCE_GAMEPAD) == android.view.InputDevice.SOURCE_GAMEPAD
    }

    /**
     * Settings › System Settings › Controls Tutorial, and the first run's: moving, selecting, going back,
     * options, the app tabs and the shortcuts, tried out for real where it can be. Worded for a controller
     * when one is connected, with the touch gestures too; for touch alone without one.
     */
    private fun controlsTour() {
        if (tab != 0) setTab(0)
        xmb.popToRoot("Game")
        val pad = hasGamepad()
        val touch = packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
        fun say(keys: String, gesture: String, start: Boolean = true) = when {
            !pad -> if (start) gesture.replaceFirstChar { it.uppercase() } else gesture
            !touch -> keys
            else -> "$keys (or ${gesture.replaceFirstChar { it.lowercase() }})"
        }
        var c0 = 0
        var s0 = 0
        val shortcuts = if (pad) "Select opens Android Settings. R3 opens your other home app, such as your device's usual home " +
            "screen: the first time, it asks which one. Both are also at the bottom of Settings."
            else "Android Settings and your other home app (such as your device's usual home screen) are at the bottom of Settings."
        tour.start(listOf(
            TourView.Step("Welcome to XMB Launcher", "This quick tutorial shows you the controls. It takes about a minute.",
                listOf("Start", "Skip")),
            TourView.Step("Moving", say("Press Left and Right", "swipe sideways") + " to move between the categories along the top.",
                begin = { c0 = xmb.categoryIndex }, done = { tab == 0 && xmb.categoryIndex != c0 }),
            TourView.Step("Moving", say("Press Up and Down", "swipe up and down") + " to move through a category's items.",
                begin = { c0 = xmb.categoryIndex; s0 = xmb.selectedItem },
                // A category with one item doesn't move, so a press counts too.
                done = { tab == 0 && (xmb.selectedItem != s0 || xmb.categoryIndex != c0 ||
                    tour.lastKey == android.view.KeyEvent.KEYCODE_DPAD_UP || tour.lastKey == android.view.KeyEvent.KEYCODE_DPAD_DOWN) }),
            TourView.Step("Selecting", say("Press A", "tap") + " to open the item you're on: a list opens, or on a game, the game starts.",
                done = { tab == 0 && (xmb.inLevel || tour.lastKey == android.view.KeyEvent.KEYCODE_BUTTON_A || tour.lastKey == android.view.KeyEvent.KEYCODE_DPAD_CENTER ||
                    tour.lastKey == android.view.KeyEvent.KEYCODE_ENTER) }),
            TourView.Step("Going Back", say("Press B", "tap the left side of the screen") + " to go back.",
                done = { tab == 0 && xmb.atTop }),
            TourView.Step("Options",
                say("Pressing Y", "holding a finger on an item") + " shows the options for the item you're on: for a game, its " +
                    "information, artwork and more. " + say("B", "a tap on the left side") + " closes them.",
                listOf("Next")),
            TourView.Step("Your Apps", say("Press R1", "swipe sideways with two fingers") + " to slide over to your Android apps: Favorite Apps, then All Apps.",
                done = { tab != 0 }),
            TourView.Step("Your Apps", "In All Apps, " + say("press Y on an app", "hold a finger on an app", start = false) +
                " to add it to Favorite Apps. " + say("Press L1", "swipe back with two fingers") + " to return to the XMB.",
                done = { tab == 0 }),
            TourView.Step("Shortcuts", shortcuts, listOf("Next")),
            TourView.Step("You're All Set",
                "To set XMB Launcher up like a game console, see Settings › System Settings › Console Setup Guide. " +
                    "You can take this tutorial again from Settings › System Settings › Controls Tutorial.",
                listOf("Done")),
        ), canLeave = { tab == 0 && xmb.atTop }) { prefs.tutorialDone = true }
    }

    /** Settings › System Settings › Console Setup Guide: what to set so the device works like a game console. */
    private fun consoleGuide() {
        if (tab != 0) setTab(0)
        val pad = hasGamepad()
        tour.start(listOf(
            TourView.Step("Use It Like a Console",
                "XMB Launcher can be the first thing you see when your device turns on, like a PSP. This guide goes through what to set up for that.",
                listOf("Start", "Close")),
            TourView.Step("Make It Your Home Screen",
                "Choose XMB Launcher as your home app. It then opens whenever the device starts or you press Home, and the power-on " +
                    "animation plays after each restart.",
                listOf("Choose Home App", "Next"), onButton = { i ->
                    if (i == 0) openHomeSettings()
                    i == 0
                }),
            TourView.Step("Black Wallpaper",
                "A plain black wallpaper keeps the rest of the device out of sight: it is what shows for a moment while apps open and " +
                    "close, and behind the lock screen. XMB Black is all black, and on Android 12 and later the system's own colours " +
                    "follow the colour of your waves.",
                listOf("Set XMB Black", "Next"), onButton = { i ->
                    if (i == 0) setBlackWallpaper()
                    i == 0
                }),
            TourView.Step("Your Games",
                "Add the folders your games are in under Settings › Game Folder Settings, and choose each console's emulator under " +
                    "Settings › Emulator Settings.",
                listOf("Next")),
            TourView.Step("Settings to Change",
                "In Settings › System Settings: turn on Power-On Animation and Game Boot Animation; set Hide Emulator Loading to " +
                    "cover the emulator's own start-up; on a wide phone, turn on 16:9 Screen. In Theme Settings, Wave Style Original " +
                    "or Classic gives the PSP's own look.",
                listOf("Next")),
            TourView.Step("The Rest of Your Device",
                (if (pad) "It stays close: R1 slides over to your apps, Select opens Android Settings and R3 opens your usual home screen."
                    else "It stays close: swipe sideways with two fingers for your apps, and find Android Settings and your usual home screen at the bottom of Settings.") +
                    " You're all set.",
                listOf("Done")),
        ), canLeave = { tab == 0 && xmb.atTop }) {}
    }

    /** Android's own choice of home app. */
    private fun openHomeSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_HOME_SETTINGS))
        } catch (e: Exception) {
            openAndroidSettings()
        }
    }

    /** Android's wallpaper preview for XMB Black, where the player sets it. */
    private fun setBlackWallpaper() {
        try {
            startActivity(Intent(android.app.WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                .putExtra(android.app.WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT, XmbWallpaper.component(this)))
        } catch (e: Exception) {
            try {
                startActivity(Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            } catch (e2: Exception) {
                xmb.showDialog("This device can't set the wallpaper from here.", listOf("OK")) { xmb.closeDialog() }
            }
        }
    }

    /** The power-on sequence. As on the PSP: the waves come first, then the clock, then the menu. */
    private fun playBoot() {
        handler.removeCallbacksAndMessages(bootToken)
        bootLocked = true
        xmb.setChrome(0f, 0f, instant = true)
        // A moment of plain black first, so the sequence starts from black once the screen is really up
        // (at power-on, after the boot screen has gone) rather than part-way through.
        waves.startBoot(BOOT_HOLD_MS / 1000f)
        // The menu's icons get their finish and glow while the lines play, not on the menu's first frame:
        // now, and again once the game list has loaded.
        warmIcons()
        handler.postAtTime({ warmIcons() }, bootToken, SystemClock.uptimeMillis() + 1500)
        handler.postAtTime({
            showIntro(IntroView.Mode.BOOT, onCue = {
                sfx.play(Sfx.Id.BOOT, force = true)
                sfx.bgmInBoot()
            }) {
                removeIntro()
                val now = SystemClock.uptimeMillis()
                handler.postAtTime({ xmb.setChrome(0f, 1f, speed = 12f) }, bootToken, now + CLOCK_AFTER_BOOT_MS)
                handler.postAtTime({
                    xmb.setChrome(1f, 1f, speed = 12f)
                    applyBackground(fade = true) // a picture of the player's own comes in with the menu
                    bootLocked = false // input comes back the moment the menu appears
                    checkEmulator()
                    firstTour()
                }, bootToken, now + MENU_AFTER_BOOT_MS)
            }
        }, bootToken, SystemClock.uptimeMillis() + BOOT_HOLD_MS)
    }


    override fun onResume() {
        if (!resumedNow) super.onResume()
        resumedNow = true
        goFullscreen()
        if (!started) return
        bootAfterUnlock()
        // Behind a lock screen (a swipe lock lets the menu start there) it isn't seen yet: the boot
        // cover stays ready to cover the moment of the unlock.
        if (!deviceLocked()) BootCover.dismiss()
        BootCover.setWanted(this, isHomeApp())
        if (tab > 0) loadBubbles()
        if (launching && SystemClock.uptimeMillis() - launchedAt < LAUNCH_SETTLE_MS) {
            // PPSSPP often hands back here for a moment while it restarts itself for the new game.
            // Stay black; only if it stays that way (PPSSPP failed or was closed) is this a real return.
            handler.postDelayed(endLaunch, BACK_FROM_LAUNCH_MS)
            return
        }
        endLaunch.run()
    }

    private var launchedAt = 0L
    /** Extra black for an emulator that only gets the game a moment after it opens. */
    private var launchExtraMs = 0L

    /** Back from PPSSPP (or the launch didn't happen): lift the black and bring the menu back. */
    private val endLaunch = Runnable {
        if (!backgroundShown && overlay !is VideoPlayerView) waves.onResume()
        if (overlay !is VideoPlayerView) sfx.resumeBgm()
        curtain.hide()
        if (launching) {
            launching = false
            if (!homeSinceLaunch) prefs.ppssppOpen = false
            removeIntro()
            xmb.setChrome(1f, 1f)
        }
        if (intro == null) checkEmulator()
        hoverGame?.let { startHover(it) }
        refreshFreeSpace()
        homeAppsCache = null
        AppPicks.scan(this) { xmb.refresh() } // apps may have come or gone
        refreshMedia()
        // Back from a game: its saves may have changed.
        if (!launching && intro == null && prefs.saveFolder != null) saveLibrary.scan(prefs.saveFolder)
    }

    override fun onPause() {
        super.onPause()
        resumedNow = false
        if (!started) return
        handler.removeCallbacks(endLaunch)
        waves.onPause()
        sfx.pauseBgm()
        stopPreview()
        // Nothing plays on behind another app: the player's music stops, a video waits paused.
        if (tracks.active) tracks.stop()
        (overlay as? VideoPlayerView)?.pause()
    }

    override fun onStop() {
        super.onStop()
        // PPSSPP is on screen: its loading screen stays covered for the chosen time from now. If it
        // restarts itself this happens again, and the time counts from the last one.
        if (started && launching) curtain.release(prefs.curtainMs + launchExtraMs)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (bootWaiting) try { unregisterReceiver(unlocked) } catch (e: Exception) {}
        if (!started) return
        stopPreview()
        sfx.release()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            goFullscreen()
            if (started) bootAfterUnlock()
            if (!deviceLocked()) BootCover.dismiss()
        }
    }

    /** True from power-on until the menu appears. */
    private var bootLocked = false

    // ------------------------------------------------------------ tabs: XMB, Favorite Apps, All Apps

    private lateinit var favView: BubbleView
    private lateinit var allView: BubbleView
    private var tab = 0
    private var tabPos = 0f // shown position, sliding towards [tab]
    private var tabAnim: android.animation.ValueAnimator? = null

    private fun tabView(i: Int): BubbleView? = when (i) { 1 -> favView; 2 -> allView; else -> null }

    /** Slides the XMB and the bubble tabs sideways; the waves behind them stay put. */
    private fun setTab(n: Int) {
        val to = n.coerceIn(0, 2)
        if (to == tab) return
        val from = tab
        tab = to
        if (from == 0) { handler.removeCallbacksAndMessages(hoverToken); stopPreview(); xmb.showPics(null, null) }
        sfx.play(Sfx.Id.SLIDE)
        if (to > 0) loadBubbles()
        tabAnim?.cancel()
        tabAnim = android.animation.ValueAnimator.ofFloat(tabPos, to.toFloat()).apply {
            duration = 380
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { placeTabs(it.animatedValue as Float) }
            start()
        }
        if (to == 0) hoverGame?.let { startHover(it) }
        // The bubbles shake as their tab slides past, like soft buttons on a moving tray.
        val direction = if (to > from) 1 else -1
        favView.kick(direction)
        allView.kick(direction)
    }

    /**
     * Performance Mode keeps every effect but draws it more cheaply: the waves on a smaller surface,
     * a little less often, and the menus' slow idle motion at a lower frame rate.
     */
    /** The theme's colours, richer in Vibrant Mode. */
    private fun palette(key: String = prefs.theme): Themes.Palette = Themes.current(key).let { if (prefs.vibrant) Themes.vivid(it) else it }

    /** Theme Settings › Wave Style, as [WaveView.setStyle] takes it. */
    private fun waveStyleNumber(key: String) = when (key) { "classic" -> 1; "original" -> 2; else -> 0 }

    // ------------------------------------------------------------ font

    /** Theme Settings › Font › Choose Font File: a copy of the player's font. */
    private val ownFontFile get() = java.io.File(filesDir, "font_own")

    private fun applyFont() {
        font = Fonts.typeface(prefs.font, pack.font(), ownFontFile)
        xmb.setFont(font)
        if (::tour.isInitialized) tour.setFont(font)
        favView.setFont(font)
        allView.setFont(font)
        xmb.refresh()
    }

    private fun pickFont() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf", "application/vnd.ms-opentype", "application/octet-stream"))
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_FONT)
        } catch (e: Exception) {
            xmb.showDialog("This device has no file picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun fontPicked(uri: Uri) {
        val ok = try {
            val tmp = java.io.File(filesDir, "font.new")
            contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            // Only a file Android can read as a font is kept.
            Typeface.createFromFile(tmp)
            tmp.length() > 0 && (!ownFontFile.exists() || ownFontFile.delete()) && tmp.renameTo(ownFontFile)
        } catch (e: Exception) { false }
        if (ok) { prefs.font = Fonts.OWN; applyFont() }
        else xmb.showDialog("That file is not a font that can be used.", listOf("OK")) { xmb.closeDialog() }
    }

    private fun applyVibrant() {
        waves.setPalette(palette())
        XmbWallpaper.refresh()
        favView.vibrant = prefs.vibrant
        allView.vibrant = prefs.vibrant
    }

    private fun applyPerformance() {
        val on = prefs.perfMode
        waves.lowPower = on
        xmb.lowPower = on
        favView.lowPower = on
        allView.lowPower = on
    }

    private fun placeTabs(pos: Float) {
        tabPos = pos
        val w = (root.width - root.paddingLeft - root.paddingRight).toFloat()
        for ((i, v) in listOf<View>(xmb, favView, allView).withIndex()) {
            v.translationX = (i - pos) * w
            val visible = abs(i - pos) < 0.999f
            v.visibility = if (visible) View.VISIBLE else View.GONE
        }
        tabView(tab)?.requestFocus() ?: xmb.requestFocus()
    }

    /** All installed apps and the favorites, as bubbles. */
    private fun loadBubbles() {
        loader.execute {
            val all = androidApps.installed()
            val favs = androidApps.of(prefs.favApps)
            runOnUiThread {
                allView.apps = all
                allView.emptyText = "No apps found."
                favView.apps = favs
            }
        }
    }

    override fun launchApp(app: AndroidApp) {
        if (!androidApps.launch(app.pkg)) {
            android.widget.Toast.makeText(this, "${app.label} could not be opened.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    /** △ on a bubble: favorites, Android Games, and the app's Android settings. */
    override fun bubbleOptions(app: AndroidApp): List<XOption> {
        val fav = app.pkg in prefs.favApps
        val game = app.pkg in prefs.apps
        return listOf(
            XOption(if (fav) "Remove from Favorite Apps" else "Add to Favorite Apps") {
                prefs.favApps = if (fav) prefs.favApps - app.pkg else prefs.favApps + app.pkg
                loadBubbles()
            },
            XOption(if (game) "Remove from Android Games" else "Add to Android Games") {
                prefs.apps = if (game) prefs.apps - app.pkg else prefs.apps + app.pkg
                lib(Console.ANDROID).scan(emptyList())
            },
            XOption("App Info") {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")))
                } catch (e: Exception) {}
            },
        )
    }

    override fun leaveBubbles() = setTab(0)

    override fun drawStatusBar(c: android.graphics.Canvas) = xmb.drawStatusBar(c)

    private var swipeX = 0f
    private var swiping = false // a two-finger swipe is under way: the views don't see it
    private var swiped = false

    /**
     * No input while an intro plays or the menu is still appearing after power-on; the sequences
     * can't be skipped.
     */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // The volume keys always reach Android, whatever is on screen (the music clip editor included).
        when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
            android.view.KeyEvent.KEYCODE_VOLUME_MUTE -> return super.dispatchKeyEvent(event)
        }
        if (!started || intro != null || bootLocked) return true
        clipEditor?.let { return it.onKey(event.keyCode, event) }
        overlay?.let { return it.onKey(event.keyCode, event) }
        if (tour.active) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) { if (tour.onKey(event.keyCode)) return true }
            else if (tour.modal) return true
        }
        val code = event.keyCode
        if (code == android.view.KeyEvent.KEYCODE_BUTTON_R1 || code == android.view.KeyEvent.KEYCODE_BUTTON_L1) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0 && !xmb.hasDialog) {
                setTab(tab + if (code == android.view.KeyEvent.KEYCODE_BUTTON_R1) 1 else -1)
            }
            return true
        }
        if (tab > 0 && (code == android.view.KeyEvent.KEYCODE_BUTTON_SELECT || code == android.view.KeyEvent.KEYCODE_BUTTON_THUMBR)) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                sfx.play(Sfx.Id.OK)
                if (code == android.view.KeyEvent.KEYCODE_BUTTON_SELECT) openAndroidSettings()
                else {
                    // Choosing a home app the first time happens in the XMB's own menu.
                    if (prefs.otherHome?.takeIf { c -> homeApps().any { it.first == c } } == null) setTab(0)
                    openOtherHome()
                }
            }
            return true
        }
        tabView(tab)?.let { v -> return v.onKey(code, event) || super.dispatchKeyEvent(event) }
        return super.dispatchKeyEvent(event)
    }

    private fun panelOpen() = if (tab == 0) xmb.hasPopup else tabView(tab)?.optionsOpen == true

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (!started || intro != null || bootLocked) return true
        if (tour.modal && clipEditor == null) return tour.onTouchEvent(event)
        if (clipEditor != null || overlay != null) return super.dispatchTouchEvent(event)
        // Two fingers swiped sideways change tabs, like R1 / L1.
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_POINTER_DOWN -> if (event.pointerCount == 2 && !panelOpen()) {
                swipeX = (event.getX(0) + event.getX(1)) / 2
                swiping = true
                swiped = false
                // The one-finger gesture that began is cancelled in the views.
                val cancel = android.view.MotionEvent.obtain(event).apply { action = android.view.MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
                return true
            }
            android.view.MotionEvent.ACTION_MOVE -> if (swiping && event.pointerCount >= 2) {
                val dx = (event.getX(0) + event.getX(1)) / 2 - swipeX
                if (!swiped && abs(dx) > root.width * 0.12f) {
                    swiped = true
                    setTab(tab + if (dx < 0) 1 else -1)
                }
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> if (swiping) {
                swiping = false
                return true
            }
        }
        if (swiping) return true
        return super.dispatchTouchEvent(event)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!started) return
        // The XMB handles back itself (it arrives as KEYCODE_BACK).
        xmb.onKeyDown(android.view.KeyEvent.KEYCODE_BACK, android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_BACK))
    }

    private fun goFullscreen() {
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.let {
                it.hide(WindowInsets.Type.systemBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
        }
    }

    // ------------------------------------------------------------ menu

    private fun icon(name: String): Bitmap = pack.icon(name).also { if (name.startsWith("memstick")) XmbView.Natural.icons += it }

    private val onOff = listOf("on" to "On", "off" to "Off")

    private fun toggle(title: String, icon: Bitmap, get: () -> Boolean, set: (Boolean) -> Unit, info: String? = null) = XItem(
        title = title, icon = icon, subtitle = info?.let { s -> { s } },
        value = { if (get()) "On" else "Off" },
        choices = { onOff }, current = { if (get()) "on" else "off" },
        onChoose = { set(it == "on") },
    )

    private fun level(vararg items: XItem) = XLevel(items = { items.toList() }, emptyText = { "" })

    private fun lib(c: Console): Library = if (c == Console.PSP) library else discLib(c)

    private val gameItemCache = HashMap<Console, Pair<List<Game>, List<XItem>>>()

    /** [games] in the order the player gave them (△ › Reorder); games never moved keep their place by name, after them. */
    private fun ordered(c: Console, games: List<Game>): List<Game> {
        val order = prefs.gameOrder(c)
        if (order.isEmpty()) return games
        val at = HashMap<String, Int>().apply { order.forEachIndexed { i, id -> put(id, i) } }
        return games.sortedBy { at[it.id] ?: Int.MAX_VALUE }
    }

    /** △ › Reorder on a game: lift it and carry it to its new place in the list. */
    private fun reorderGame(game: Game) {
        val c = game.console
        xmb.startReorder(canMove = { it.game != null }) { list ->
            // Hidden games keep their places after the shown ones.
            val hidden = prefs.hiddenGames(c)
            prefs.setGameOrder(c, list.mapNotNull { it.game?.id } + prefs.gameOrder(c).filter { it in hidden })
            gameItemCache.remove(c)
            xmb.refresh()
        }
    }

    /** A console's games, as the PSP lists them. */
    private fun gameListFor(c: Console, icon: Bitmap) = XLevel(
        items = {
            val games = lib(c).games
            val cached = gameItemCache[c]
            if (cached?.first === games) cached.second
            else {
                val hidden = if (c == Console.ANDROID) emptySet() else prefs.hiddenGames(c)
                ordered(c, games).filter { it.id !in hidden }.map { XItem(title = it.title, icon = icon, game = it) }.also { gameItemCache[c] = games to it }
            }
        },
        emptyText = {
            when (lib(c).state) {
                GameLibrary.State.NO_FOLDER -> if (c == Console.ANDROID) "No games are chosen." else "No game folder is set."
                GameLibrary.State.SCANNING -> "Please wait..."
                GameLibrary.State.READY -> "There are no games."
            }
        },
        gameList = true,
    )

    /** Game › PS2 Games and the like: the list, or the offer to pick a folder when there is none. */
    /** "12 games" under a console in the Game menu: the games its list shows, so hidden ones aren't counted. */
    private fun gameCount(c: Console, list: XLevel): String = when {
        c.hasFolders && prefs.folders(c).isEmpty() -> "No game folder is set"
        else -> {
            val n = list.items().size
            if (n == 0 && lib(c).state == GameLibrary.State.SCANNING) "Please wait..."
            else {
                val count = if (n == 1) "1 game" else "$n games"
                val up = if (c == Console.PSP) library.upscaling else null
                if (up != null) "$count   Upscaling art: ${up.first} of ${up.second}" else count
            }
        }
    }

    private fun consoleItem(c: Console, itemIcon: Bitmap, gameIcon: Bitmap): XItem {
        val list = gameListFor(c, gameIcon)
        lateinit var item: XItem
        item = XItem(title = c.listTitle, icon = itemIcon, subtitle = { gameCount(c, list) }, options = { consoleOptions(c) }, action = {
            if (prefs.folders(c).isEmpty()) {
                xmb.showDialog("No ${c.label} game folder is set.\nSelect the folder that contains your ${c.label} games?", listOf("Yes", "No")) { b ->
                    xmb.closeDialog()
                    if (b == 0) pickFolder(c)
                }
            } else xmb.openLevel(item, list)
        })
        return item
    }
    // ------------------------------------------------------------ the Game menu

    private lateinit var gameCat: XCategory
    private lateinit var savedDataItem: XItem
    private val consoleItems = HashMap<Console, XItem>()

    private fun consoleItemFor(c: Console): XItem = consoleItems.getOrPut(c) {
        when (c) {
            Console.ANDROID -> androidConsoleItem()
            else -> consoleItem(c, pack.consoleIcon(c), pack.consoleGameIcon(c))
        }
    }

    private val addConsoleItem by lazy {
        XItem(title = "Add Console", icon = pack.addIcon(), subtitle = { "Add a console's games to this menu" }, action = { addConsole() })
    }

    /** Saved Data Utility, then the consoles in the player's order, then Add Console. */
    private fun gameMenuItems(): List<XItem> =
        // At the top, as the PSP has Game Sharing: the player's game streaming app.
        (if (prefs.gameStreaming) listOf(streamingItem) else emptyList()) +
            (if (prefs.savedDataUtility) listOf(savedDataItem) else emptyList()) + prefs.consoles.map(::consoleItemFor) + addConsoleItem

    private val streamingItem by lazy { pickItem(AppPicks.STREAMING, icon("game_streaming")) }

    /**
     * An entry that opens the player's app of a kind (AppPicks): ✕ opens it, asking which one first
     * when there are several and none is chosen yet; △ changes it.
     */
    private fun pickItem(kind: AppPicks.Kind, icon: Bitmap): XItem {
        fun choose(then: Boolean) {
            xmb.showOptions(AppPicks.choices(this, kind).map { (key, label) ->
                XOption(label) {
                    prefs.setPick(kind.key, key)
                    xmb.refresh()
                    if (then) AppPicks.open(this, key)
                }
            })
        }
        return XItem(
            title = kind.title, icon = icon,
            subtitle = {
                val now = AppPicks.current(this, kind, prefs.pick(kind.key))
                when {
                    !AppPicks.ready -> "Looking for apps..."
                    now == null -> "Choose which app this opens"
                    else -> now.second.takeIf { it != kind.title }
                }
            },
            options = { listOf(XOption("Choose App") { choose(then = false) }) },
            action = {
                val now = AppPicks.current(this, kind, prefs.pick(kind.key))
                if (!AppPicks.ready) Unit
                else if (now == null) choose(then = true)
                else if (!AppPicks.open(this, now.first)) xmb.showDialog("${now.second} could not be opened.", listOf("OK")) { xmb.closeDialog() }
            },
        )
    }

    private fun refreshGameMenu(select: Console? = null) {
        val was = gameCat.items.getOrNull(gameCat.sel)
        gameCat.items = gameMenuItems()
        // The same entry stays selected when one is added or removed above it.
        gameCat.items.indexOf(was).takeIf { it >= 0 }?.let { gameCat.sel = it; gameCat.anim = it.toFloat() }
        if (select != null) gameCat.sel = gameCat.items.indexOf(consoleItemFor(select))
        gameCat.sel = gameCat.sel.coerceIn(0, gameCat.items.size - 1)
        xmb.refresh()
    }

    private fun consoleOf(item: XItem): Console? = consoleItems.entries.firstOrNull { it.value === item }?.key

    /** △ on a console in the Game menu. */
    private fun consoleOptions(c: Console): List<XOption> = listOfNotNull(
        XOption("Reorder") {
            xmb.startReorder(canMove = { consoleOf(it) != null }) { list ->
                prefs.consoles = list.mapNotNull { consoleOf(it) }
                refreshGameMenu()
            }
        },
        if (c != Console.ANDROID) XOption("Emulator") {
            xmb.openLevel(XItem(title = "${c.label} Emulator"), emulatorLevel(c))
        } else XOption("Choose Games") { openChooser() },
        if (c.hasFolders) XOption("Add Game Folder") { pickFolder(c) } else null,
        XOption("Launch Screen Text") { askLaunchWord(c) },
        if (c != Console.ANDROID && prefs.hiddenGames(c).isNotEmpty()) XOption("Hidden Games") { openHiddenGames(c) } else null,
        XOption("Remove Console") { removeConsole(c) },
    )

    /** △ on a console › Launch Screen Text: up to three letters or digits for its game boot screen. */
    private fun askLaunchWord(c: Console) {
        askText("Launch Screen Text", "Up to 3 letters or numbers, shown when a ${c.label} game starts. Leave it empty for none.",
            prefs.launchWord(c), "e.g. ${c.short.take(3)}") { t ->
            val w = t.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }
            if (w.length > 3 || w.length < t.trim().length) {
                xmb.showDialog("Use up to 3 letters (A to Z) or numbers.", listOf("OK")) { xmb.closeDialog() }
            } else prefs.setLaunchWord(c, w)
        }
    }

    /** △ › Hide Game: the game leaves its console's list until it's shown again from Hidden Games. */
    private fun hideGame(game: Game) {
        val c = game.console
        prefs.setHiddenGames(c, prefs.hiddenGames(c) + game.id)
        gameItemCache.remove(c)
        xmb.refresh()
    }

    /** △ on a console › Hidden Games: the games hidden from its list; ○ shows one again. */
    private fun openHiddenGames(c: Console) {
        val icon = pack.consoleGameIcon(c)
        xmb.openLevel(XItem(title = "Hidden Games"), XLevel(
            items = {
                val hidden = prefs.hiddenGames(c)
                lib(c).games.filter { it.id in hidden }.map { g ->
                    XItem(title = g.title, icon = icon, subtitle = { "Show this game in the list again" }, action = {
                        prefs.setHiddenGames(c, prefs.hiddenGames(c) - g.id)
                        gameItemCache.remove(c)
                        xmb.refresh()
                    })
                }
            },
            emptyText = { "No games are hidden." },
        ))
    }

    private fun removeConsole(c: Console) {
        xmb.showDialog(
            "Remove ${c.listTitle} from the Game menu?\nIts game folders, game order and hidden games are forgotten. Your game files are not deleted.\nAre you sure?",
            listOf("Remove", "Cancel"), selected = 1,
        ) { b ->
            xmb.closeDialog()
            if (b != 0) return@showDialog
            prefs.consoles = prefs.consoles - c
            if (c.hasFolders) prefs.setFolders(c, emptyList())
            prefs.setGameOrder(c, emptyList())
            prefs.setHiddenGames(c, emptySet())
            consoleItems.remove(c)
            gameItemCache.remove(c)
            refreshGameMenu()
        }
    }

    /** Game › Add Console: every console not in the menu yet, with the emulator found for it. */
    private fun addConsole() {
        val items = Console.values().filter { it !in prefs.consoles }.map { c ->
            XItem(
                title = c.listTitle, icon = pack.consoleIcon(c),
                subtitle = {
                    if (c == Console.ANDROID) "Apps you choose" else
                        Emulators.pick(this, c, null)?.let { "Emulator found: " + Emulators.nameOf(this, c, it.key) } ?: "No emulator found on this device"
                },
                action = {
                    prefs.consoles = prefs.consoles + c
                    xmb.closeLevel()
                    refreshGameMenu(select = c)
                    if (c.hasFolders) {
                        xmb.showDialog("Select the folder that contains your ${c.label} games?", listOf("Yes", "Later")) { b ->
                            xmb.closeDialog()
                            if (b == 0) pickFolder(c)
                        }
                    } else openChooser()
                },
            )
        }
        xmb.openLevel(addConsoleItem, XLevel(items = { items }, emptyText = { "Every console is in the menu." }))
    }

    private var saveItems: List<XItem> = emptyList()
    private var saveItemsFor: List<Game>? = null

    private val memstickIcon by lazy { icon("memstick") }

    private fun buildMenu(): List<XCategory> {
        val gameIcon = icon("cat_game")
        val savedData = icon("memstick") // same card as Game Folder Settings

        // Each console's games show its disc (a UMD for the PSP) until their own icon is loaded or when they have none.

        val settings = XCategory(
            "Settings", icon("cat_settings"), listOf(
                XItem(
                    title = "Game Folder Settings", icon = memstickIcon,
                    subtitle = { "Folder locations for games from each console" },
                    sub = run {
                        // Built once per console: making the entries (and their icons) on every frame made this slow.
                        val entries = HashMap<Console, XItem>()
                        var listed: List<Console>? = null
                        var items: List<XItem> = emptyList()
                        XLevel(items = {
                            val consoles = prefs.consoles
                            if (consoles != listed) {
                                listed = consoles
                                items = consoles.filter { it.hasFolders }.map { c ->
                                    entries.getOrPut(c) { XItem(title = c.listTitle, icon = memstickIcon, subtitle = { folderSummary(c) }, sub = folderLevel(c)) }
                                }
                            }
                            items
                        }, emptyText = { "" })
                    },
                ),
                XItem(
                    title = "Game Music Folder", icon = icon("folder_music"),
                    subtitle = { "Game music, matched by name" },
                    value = { prefs.musicFolder?.let { folderName(it) } ?: "Not set" },
                    action = { musicFolderMenu() },
                ),
                scraperItem(),
                upscaleItem(),
                XItem(
                    title = "Theme Settings", icon = icon("theme"), sub = level(
                        XItem(
                            title = "Colour", icon = icon("theme"),
                            value = { Themes.label(prefs.theme) },
                            swatch = { Themes.swatch(prefs.theme) },
                            choices = { Themes.choices }, current = { Themes.key(prefs.theme) },
                            // The PSP's picker: a square for each colour, the waves showing each one as it's passed.
                            colourSwatch = { k -> if (k == "original" || k == "custom") null else intArrayOf(Themes.swatch(k), Themes.swatchLight(k)) },
                            preview = { k -> waves.setPalette(palette(k)) },
                            onChoose = { prefs.theme = it; waves.setPalette(palette()); XmbWallpaper.refresh() },
                        ),
                        toggle("Vibrant Mode", icon("theme"), { prefs.vibrant }, {
                            prefs.vibrant = it
                            applyVibrant()
                        }, info = "Richer colours for the app icons and the waves, for screens that look washed out."),
                        XItem(
                            title = "Custom Colour", icon = icon("theme"),
                            subtitle = { "Your own colour for the waves, as the Custom Colour theme" },
                            swatch = { 0xFF000000.toInt() or prefs.customColor },
                            action = { colourSliders() },
                        ),
                        XItem(
                            title = "Background", icon = icon("theme_wallpaper"),
                            subtitle = { "The waves, or a picture or GIF of your own" },
                            value = { if (prefs.customBackground && backgroundFile.isFile) "Your Picture" else "Waves" },
                            choices = {
                                listOf("waves" to "Waves") + (if (backgroundFile.isFile) listOf("own" to "Your Picture") else emptyList()) +
                                    ("pick" to "Choose Picture or GIF...")
                            },
                            current = { if (prefs.customBackground && backgroundFile.isFile) "own" else "waves" },
                            onChoose = { k ->
                                when (k) {
                                    "waves" -> { prefs.customBackground = false; applyBackground() }
                                    "own" -> { prefs.customBackground = true; applyBackground(fade = true) }
                                    else -> pickBackground()
                                }
                            },
                        ),
                        XItem(
                            title = "Wave Style", icon = icon("theme_wallpaper"),
                            subtitle = { "Original and Classic: the PSP's own. Modern: shining ribbons." },
                            value = { WAVE_STYLES.firstOrNull { it.first == prefs.waveStyle }?.second ?: "Waves Modern" },
                            choices = { WAVE_STYLES }, current = { prefs.waveStyle },
                            preview = { waves.setStyle(waveStyleNumber(it)) },
                            onChoose = { prefs.waveStyle = it; waves.setStyle(waveStyleNumber(it)) },
                        ),
                        XItem(
                            title = "Font", icon = icon("theme"),
                            subtitle = { "The lettering of the menu" },
                            value = { Fonts.label(prefs.font, ownFontFile.isFile) },
                            choices = { Fonts.choices(ownFontFile.isFile) }, current = { prefs.font },
                            onChoose = { k -> if (k == Fonts.PICK) pickFont() else { prefs.font = k; applyFont() } },
                        ),
                        toggle("Wave Animation", icon("theme_wallpaper"), { waveAnimated }, {
                            waveAnimated = it; waves.setAnimated(it)
                        }),
                        XItem(
                            title = "XMB Icons", icon = icon("theme_wallpaper"),
                            subtitle = { if (pack.installed) pack.summary() else "Load an icon pack from a folder" },
                            value = { if (prefs.useImported && pack.installed) "Icon Pack" else "Original" },
                            choices = {
                                (if (pack.installed) listOf("imported" to "Icon Pack") else emptyList()) +
                                    listOf("builtin" to "Original", "load" to "Load Icon Pack...")
                            },
                            current = { if (prefs.useImported && pack.installed) "imported" else "builtin" },
                            onChoose = { if (it == "load") pickAssetFolder() else setLook(it == "imported") },
                        ),
                    )
                ),
                XItem(
                    title = "Sound Settings", icon = icon("sound"), sub = level(
                        toggle("Menu Sound Effects", icon("sound"), { prefs.sfx }, { prefs.sfx = it }),
                        toggle("Game Music Preview", icon("folder_music"), { prefs.gameMusic }, {
                            prefs.gameMusic = it
                            if (!it) snd0.stop()
                        }),
                        toggle("XMB Background Music", icon("cat_music"), { prefs.bgm }, { prefs.bgm = it; sfx.setBgm(it) }),
                        XItem(title = "Volume", icon = icon("sound"),
                            subtitle = { "Background music, game music and sound effects" },
                            action = { volumeSliders() }),
                        XItem(title = "Custom Sounds", icon = icon("sound"), subtitle = {
                            val n = AssetPack.SOUND_NAMES.count { pack.customSound(it.first) != null }
                            if (n == 0) "All default" else if (n == 1) "1 sound replaced" else "$n sounds replaced"
                        }, sub = XLevel(items = { soundItems() }, emptyText = { "" })),
                    )
                ),
                XItem(
                    title = "System Settings", icon = icon("system_settings"), sub = level(
                        XItem(
                            title = "Controls Tutorial", icon = icon("psp"),
                            subtitle = { "How to move around, select, reach your apps and more" },
                            action = { controlsTour() },
                        ),
                        XItem(
                            title = "Console Setup Guide", icon = icon("psp"),
                            subtitle = { "Set your device up to work like a game console" },
                            action = { consoleGuide() },
                        ),
                        toggle("Power-On Animation", icon("psp"), { prefs.bootAnim }, { prefs.bootAnim = it }),
                        XItem(
                            title = "Power-On Message", icon = icon("psp"),
                            subtitle = { "Shown between the lines at power-on" },
                            value = { if (bootMessage() != null) "Custom" else "None" },
                            action = {
                                askText("Power-On Message", "Leave it empty for none.", bootMessage().orEmpty(), "Message") { m ->
                                    prefs.bootMessage = m.trim()
                                    xmb.refresh()
                                }
                            },
                        ),
                        toggle("Game Boot Animation", icon("umd"), { prefs.launchAnim }, { prefs.launchAnim = it }),
                        toggle("Check for Updates at Start", icon("network_update"), { prefs.updateAtStart }, { prefs.updateAtStart = it },
                            info = "Once a day, asks GitHub whether a newer version of XMB Launcher is out, and offers to update."),
                        toggle("Saved Data Utility", icon("memstick"), { prefs.savedDataUtility }, {
                            prefs.savedDataUtility = it
                            refreshGameMenu()
                        }, info = "Shows PPSSPP's saved data at the top of the Game menu."),
                        toggle("Game Streaming", icon("game_streaming"), { prefs.gameStreaming }, {
                            prefs.gameStreaming = it
                            refreshGameMenu()
                        }, info = "Shows Game Streaming in the Game menu: your game streaming app (Moonlight, Steam Link, PS Remote Play and the like)."),
                        XItem(
                            title = "Hide Emulator Loading", icon = icon("umd"),
                            value = { curtainLabel(prefs.curtainMs) },
                            choices = { CURTAIN_CHOICES.map { it.toString() to curtainLabel(it) } },
                            current = { prefs.curtainMs.toString() },
                            onChoose = {
                                prefs.curtainMs = it.toInt()
                                if (prefs.curtainMs > 0 && !curtain.allowed) askCurtainPermission {}
                            },
                        ),
                        toggle("16:9 Screen", icon("theme_wallpaper"), { prefs.screen169 }, {
                            prefs.screen169 = it
                            root.force169 = it
                        }, info = "Shows everything in a 16:9 area with black bars at the edges, so wide phone screens look like a PSP or Vita screen."),
                        toggle("Performance Mode", icon("system_settings"), { prefs.perfMode }, {
                            prefs.perfMode = it
                            applyPerformance()
                        }, info = "For slower phones: smoother menus with the waves drawn at a lower resolution, and the bubbles' 3D curve and moving glint left out."),
                        toggle("Animated Game Icons", icon("remote_play"), { prefs.iconVideo }, {
                            prefs.iconVideo = it
                            if (!it) stopVideo()
                        }),
                        XItem(
                            title = "Time Format", icon = icon("date_time"),
                            value = { if (prefs.clock24) "24-Hour Clock" else "12-Hour Clock" },
                            choices = { listOf("24" to "24-Hour Clock", "12" to "12-Hour Clock") },
                            current = { if (prefs.clock24) "24" else "12" },
                            onChoose = { prefs.clock24 = it == "24"; xmb.clock24 = prefs.clock24 },
                        ),
                    )
                ),
                XItem(
                    title = "Emulator Settings", icon = icon("game_sharing"), sub = run {
                        val items = HashMap<Console, XItem>()
                        XLevel(items = {
                            prefs.consoles.filter { it != Console.ANDROID }.map { c -> items.getOrPut(c) { emulatorItem(c) } }
                        }, emptyText = { "" })
                    }
                ),
                XItem(
                    title = "System Update", icon = icon("network_update"),
                    subtitle = { "Check for a newer version of XMB Launcher" },
                    value = { "Version ${appVersion()}" },
                    action = { checkForUpdate(manual = true) },
                ),
                XItem(
                    title = "System Information", icon = icon("psp"), sub = level(
                        XItem(title = "System Software", icon = icon("psp"), value = { "Version ${appVersion()}" }),
                        XItem(title = "PSP Emulator", icon = icon("game_sharing"), value = { emulatorName(Console.PSP) }),
                        XItem(title = "PS2 Emulator", icon = icon("game_sharing"), value = { emulatorName(Console.PS2) }),
                        XItem(title = "PS1 Emulator", icon = icon("game_sharing"), value = { emulatorName(Console.PS1) }),
                        XItem(title = "Games", icon = icon("memstick"), value = { prefs.consoles.sumOf { lib(it).games.size }.toString() }),
                    )
                ),
                XItem(
                    title = "Open Home App", icon = icon("home"),
                    subtitle = { "Also opens with R3. △ changes the app." },
                    value = { homeApps().firstOrNull { it.first == prefs.otherHome }?.second ?: "Not set" },
                    choices = { homeApps() }, current = { prefs.otherHome ?: "" },
                    onChoose = { prefs.otherHome = it; openOtherHome() },
                    action = { openOtherHome() },
                ),
                XItem(
                    title = "Android Settings", icon = icon("system_settings"),
                    subtitle = { "Also opens with Select." },
                    action = { openAndroidSettings() },
                ),
            )
        )
        // The phone's own storage where the PSP has its Memory Stick, and each SD card or USB drive.
        mediaVolumes = Media.volumes(this)
        val photo = XCategory("Photo", icon("cat_photo"), mediaVolumes.map { storageItem(it, Media.Kind.PHOTO) }).also { photoCat = it }
        val music = XCategory("Music", icon("cat_music"), mediaVolumes.map { storageItem(it, Media.Kind.MUSIC) }).also { musicCat = it }
        val videoCat = XCategory("Video", icon("cat_video"), mediaVolumes.map { storageItem(it, Media.Kind.VIDEO) }).also { this.videoCat = it }
        refreshFreeSpaces()
        val saveList = XLevel(
            items = {
                if (saveItemsFor !== saveLibrary.saves) {
                    saveItemsFor = saveLibrary.saves
                    saveItems = saveLibrary.saves.map { XItem(title = it.title, icon = savedData, game = it) }
                }
                saveItems
            },
            emptyText = {
                when (saveLibrary.state) {
                    GameLibrary.State.NO_FOLDER -> "The PPSSPP SAVEDATA folder is not set."
                    GameLibrary.State.SCANNING -> "Please wait..."
                    GameLibrary.State.READY -> "There is no saved data."
                }
            },
            gameList = true,
        )
        savedDataItem = XItem(title = "Saved Data Utility", icon = savedData, action = {
            if (prefs.saveFolder == null) {
                xmb.showDialog(
                    "Select PPSSPP's save data folder (PSP/SAVEDATA on the storage PPSSPP uses).\nSave states are not shown.",
                    listOf("Select", "Cancel"),
                ) { b ->
                    xmb.closeDialog()
                    if (b == 0) pickSaveFolder()
                }
            } else {
                saveLibrary.scan(prefs.saveFolder) // saves change while playing
                xmb.openLevel(savedDataItem, saveList)
            }
        })
        // Game Streaming and Saved Data Utility sit above the consoles; the first console stays selected.
        val game = XCategory("Game", gameIcon, emptyList()).also { gameCat = it }
        game.items = gameMenuItems()
        game.sel = ((if (prefs.gameStreaming) 1 else 0) + (if (prefs.savedDataUtility) 1 else 0)).coerceAtMost(game.items.size - 1); game.anim = game.sel.toFloat()
        val network = XCategory(
            "Network", icon("cat_network"), listOf(
                XItem("Internet Browser", icon("browser"), action = { openBrowser() }),
                pickItem(AppPicks.YOUTUBE, icon("youtube")),
                pickItem(AppPicks.WHATSAPP, icon("whatsapp")),
            )
        )
        return listOf(settings, photo, music, videoCat, game, network)
    }

    private var waveAnimated = true

    // ------------------------------------------------------------ Photo, Music and Video

    private var mediaVolumes: List<Media.Volume> = emptyList()
    private lateinit var photoCat: XCategory
    private lateinit var musicCat: XCategory
    private lateinit var videoCat: XCategory
    private val mediaScans = HashMap<Pair<Media.Volume, Media.Kind>, List<Media.Folder>>()
    private val mediaScanning = HashSet<Pair<Media.Volume, Media.Kind>>()
    private val storageItems = HashMap<Pair<Media.Volume, Media.Kind>, XItem>()
    private val folderItemCache = HashMap<Pair<Media.Volume, Media.Kind>, Pair<List<Media.Folder>, List<XItem>>>()
    private val freeSpaces = HashMap<Media.Volume, String?>()
    /** A photo or video on screen over the menu, taking the keys. */
    private var overlay: MediaOverlay? = null
    private val tracks by lazy { MusicPlayer(this) { onTracksChange() } }

    private fun emptyMedia(kind: Media.Kind) = when (kind) {
        Media.Kind.PHOTO -> "There are no images."
        Media.Kind.MUSIC -> "There are no tracks."
        Media.Kind.VIDEO -> "There are no videos."
    }

    /** Internal Storage or an SD card in Photo, Music or Video: its folders of that kind. */
    private fun storageItem(v: Media.Volume, kind: Media.Kind): XItem = storageItems.getOrPut(v to kind) {
        val key = v to kind
        val folderIcon = icon(when (kind) { Media.Kind.PHOTO -> "folder_photo"; Media.Kind.MUSIC -> "folder_music"; Media.Kind.VIDEO -> "folder_video" })
        val level = XLevel(
            items = { folderItems(key, folderIcon) },
            emptyText = { if (key in mediaScanning && mediaScans[key] == null) "Please wait..." else emptyMedia(kind) },
        )
        lateinit var item: XItem
        item = XItem(title = v.label, icon = icon(if (v.removable) "memstick_sd" else "memstick_fill"), subtitle = { freeSpaces[v] }, action = {
            withMediaPermission(kind) {
                scanMedia(key)
                xmb.openLevel(item, level)
            }
        })
        item
    }

    private fun scanMedia(key: Pair<Media.Volume, Media.Kind>) {
        if (!mediaScanning.add(key)) return
        loader.execute {
            val folders = Media.folders(this, key.first, key.second)
            runOnUiThread {
                mediaScanning.remove(key)
                mediaScans[key] = folders
                xmb.refresh()
            }
        }
    }

    private fun folderItems(key: Pair<Media.Volume, Media.Kind>, icon: Bitmap): List<XItem> {
        val folders = mediaScans[key] ?: return emptyList()
        folderItemCache[key]?.takeIf { it.first === folders }?.let { return it.second }
        val kind = key.second
        val items = folders.map { f ->
            val n = f.files.size
            val files = fileItems(f, kind)
            XItem(title = f.name, icon = icon, subtitle = { if (n == 1) "1 ${kind.noun}" else "$n ${kind.plural}" },
                sub = XLevel(items = { files }, emptyText = { emptyMedia(kind) }, gameList = kind != Media.Kind.MUSIC))
        }
        folderItemCache[key] = folders to items
        return items
    }

    private fun fileItems(f: Media.Folder, kind: Media.Kind): List<XItem> {
        val photoIcon = icon("cat_photo")
        val videoIcon = icon("cat_video")
        val trackIcon = icon("cat_music")
        return f.files.mapIndexed { i, e ->
            when (kind) {
                Media.Kind.PHOTO -> XItem(title = e.name, icon = photoIcon, pictureOf = { Media.thumb(this, e, kind) }, action = { showPhoto(f.files, i) })
                Media.Kind.VIDEO -> XItem(title = e.title, icon = videoIcon, pictureOf = { Media.thumb(this, e, kind) }, action = { showVideo(f.files, i) })
                Media.Kind.MUSIC -> XItem(
                    title = e.title, icon = trackIcon,
                    subtitle = {
                        if (tracks.current?.uri == e.uri) {
                            val (pos, dur) = tracks.position()
                            (if (tracks.paused) "❚❚  " else "▶  ") + Media.clock(pos) + (if (dur > 0) " / " + Media.clock(dur) else "")
                        } else listOfNotNull(e.artist, e.duration.takeIf { it > 0 }?.let { Media.clock(it) }).joinToString("   ").ifEmpty { null }
                    },
                    options = {
                        val here = tracks.current?.uri == e.uri
                        listOf(XOption(if (here && !tracks.paused) "Pause" else "Play") { if (here) tracks.toggle() else tracks.play(f.files, i) }) +
                            (if (tracks.active) listOf(XOption("Stop") { tracks.stop() }) else emptyList())
                    },
                    // ✕ plays it (and the rest of the folder after it), or pauses it while it plays.
                    action = { if (tracks.current?.uri == e.uri) tracks.toggle() else tracks.play(f.files, i) },
                )
            }
        }
    }

    /** The background music steps aside while the player's own plays, and the time keeps moving. */
    private fun onTracksChange() {
        if (tracks.active && !tracks.paused) sfx.pauseBgm() else if (!tracks.active && resumedNow && !launching) sfx.resumeBgm()
        handler.removeCallbacks(tracksTick)
        if (tracks.active) handler.post(tracksTick)
        xmb.invalidate()
    }

    private val tracksTick = object : Runnable {
        override fun run() {
            xmb.invalidate()
            if (tracks.active) handler.postDelayed(this, 500)
        }
    }

    private fun refreshFreeSpaces() {
        val vols = mediaVolumes
        loader.execute {
            val found = vols.associateWith { Media.freeSpace(it) }
            runOnUiThread { freeSpaces.putAll(found); xmb.invalidate() }
        }
    }

    /** Back in the app: an SD card may have come or gone, and files changed. */
    private fun refreshMedia() {
        if (!::photoCat.isInitialized) return
        val now = Media.volumes(this)
        if (now != mediaVolumes) {
            mediaVolumes = now
            photoCat.items = now.map { storageItem(it, Media.Kind.PHOTO) }
            musicCat.items = now.map { storageItem(it, Media.Kind.MUSIC) }
            videoCat.items = now.map { storageItem(it, Media.Kind.VIDEO) }
            for (c in listOf(photoCat, musicCat, videoCat)) { c.sel = c.sel.coerceIn(0, c.items.size - 1); c.anim = c.sel.toFloat() }
            xmb.refresh()
        }
        refreshFreeSpaces()
        // Lists already seen are read again, so new photos show up.
        for (key in mediaScans.keys.toList()) if (key.first in now) scanMedia(key) else mediaScans.remove(key)
    }

    private var afterMediaPermission: (() -> Unit)? = null

    private fun mediaPermissions(kind: Media.Kind): List<String> = if (Build.VERSION.SDK_INT >= 33) listOf(
        when (kind) {
            Media.Kind.PHOTO -> android.Manifest.permission.READ_MEDIA_IMAGES
            Media.Kind.MUSIC -> android.Manifest.permission.READ_MEDIA_AUDIO
            Media.Kind.VIDEO -> android.Manifest.permission.READ_MEDIA_VIDEO
        }
    ) else listOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)

    /** Asks Android for leave to read the player's [kind] files the first time, then does [then]. */
    private fun withMediaPermission(kind: Media.Kind, then: () -> Unit) {
        val need = mediaPermissions(kind).filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (need.isEmpty()) { then(); return }
        afterMediaPermission = then
        mediaAsking = kind
        requestPermissions(need.toTypedArray(), REQ_READ_MEDIA)
    }

    private var mediaAsking = Media.Kind.PHOTO

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        @Suppress("DEPRECATION") super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_READ_MEDIA) return
        val then = afterMediaPermission
        afterMediaPermission = null
        if (grantResults.isNotEmpty() && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED }) { then?.invoke(); return }
        xmb.showDialog(
            "XMB Launcher needs permission to see your ${mediaAsking.plural} to list them here.\nAllow it in Android Settings › Apps › XMB Launcher › Permissions.",
            listOf("Open Settings", "Cancel"),
        ) { b ->
            xmb.closeDialog()
            if (b == 0) try {
                startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            } catch (e: Exception) {}
        }
    }

    private fun showOverlay(v: View, o: MediaOverlay) {
        overlay = o
        root.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun closedOverlay(v: View) {
        root.removeView(v)
        overlay = null
        xmb.requestFocus()
    }

    private fun showPhoto(files: List<Media.Entry>, i: Int) {
        if (overlay != null) return
        lateinit var v: PhotoViewer
        v = PhotoViewer(this, font, files, i, { sfx.play(it) }) { closedOverlay(v) }
        showOverlay(v, v)
    }

    private fun showVideo(files: List<Media.Entry>, i: Int) {
        if (overlay != null) return
        // The video has the sound to itself.
        if (tracks.active) tracks.stop()
        sfx.pauseBgm()
        waves.onPause()
        lateinit var v: VideoPlayerView
        v = VideoPlayerView(this, font, files, i, { sfx.play(it) }) {
            closedOverlay(v)
            if (!backgroundShown) waves.onResume()
            sfx.resumeBgm()
        }
        showOverlay(v, v)
    }

    // ------------------------------------------------------------ custom background

    private lateinit var background: android.widget.ImageView
    private val backgroundFile get() = java.io.File(filesDir, "background")
    /** A picture of the player's own is showing, so the waves underneath are paused. */
    private var backgroundShown = false

    /** Shows the player's picture or GIF behind the menu (fading in when [fade]), or the waves again. */
    private fun applyBackground(fade: Boolean = false) {
        val use = prefs.customBackground && backgroundFile.isFile
        if (!use) {
            if (backgroundShown) { backgroundShown = false; waves.onResume() }
            if (background.visibility == View.VISIBLE) {
                // The waves start underneath, and the picture fades away over them.
                background.animate().cancel()
                background.animate().alpha(0f).setDuration(900).withEndAction {
                    if (!backgroundShown) { background.setImageDrawable(null); background.visibility = View.GONE }
                }.start()
            }
            return
        }
        background.animate().cancel()
        val d = try {
            if (Build.VERSION.SDK_INT >= 28) android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(backgroundFile)) { dec, info, _ ->
                // Big photos are scaled to the screen; there is no point keeping more pixels.
                val max = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
                val big = maxOf(info.size.width, info.size.height)
                if (big > max) dec.setTargetSampleSize((big / max).coerceAtLeast(1))
            } else android.graphics.drawable.BitmapDrawable(resources, android.graphics.BitmapFactory.decodeFile(backgroundFile.path))
        } catch (e: Exception) { null }
        if (d == null) { prefs.customBackground = false; applyBackground(); return }
        background.setImageDrawable(d)
        if (Build.VERSION.SDK_INT >= 28 && d is android.graphics.drawable.AnimatedImageDrawable) { d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE; d.start() }
        background.visibility = View.VISIBLE
        if (fade) { background.alpha = 0f; background.animate().alpha(1f).setDuration(1200).start() } else background.alpha = 1f
        if (!backgroundShown) { backgroundShown = true; waves.onPause() }
    }

    private fun pickBackground() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_BACKGROUND)
        } catch (e: Exception) {
            xmb.showDialog("This device has no file picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun backgroundPicked(uri: Uri) {
        xmb.showDialog("Please wait...", emptyList()) {}
        loader.execute {
            val ok = try {
                val tmp = java.io.File(filesDir, "background.new")
                contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                tmp.length() > 0 && tmp.renameTo(backgroundFile)
            } catch (e: Exception) { false }
            runOnUiThread {
                xmb.closeDialog()
                if (ok) { prefs.customBackground = true; applyBackground(fade = true) }
                else xmb.showDialog("That picture could not be used.", listOf("OK")) { xmb.closeDialog() }
                xmb.refresh()
            }
        }
    }

    // ------------------------------------------------------------ volume

    /** Sound Settings › Volume: three sliders that act as they move; Cancel puts them back. */
    private fun volumeSliders() {
        val before = Triple(prefs.bgmVolume, prefs.gameMusicVolume, prefs.sfxVolume)
        val ramp = { v: Float -> android.graphics.Color.rgb((40 + 215 * v).toInt(), (40 + 215 * v).toInt(), (40 + 215 * v).toInt()) }
        val bgm = XSlider("Background Music", before.first, ramp)
        val game = XSlider("Game Music", before.second, ramp)
        val effects = XSlider("Sound Effects", before.third, ramp)
        fun apply() {
            val effectsMoved = effects.value != prefs.sfxVolume
            prefs.bgmVolume = bgm.value; prefs.gameMusicVolume = game.value; prefs.sfxVolume = effects.value
            sfx.applyBgmVolume(); clip.applyVolume()
            if (effectsMoved) sfx.play(Sfx.Id.UP, force = true) // heard at the new loudness
        }
        xmb.showSliders("Volume", listOf(bgm, game, effects), onChange = { apply() }) { b ->
            xmb.closeDialog()
            if (b != 0) { bgm.value = before.first; game.value = before.second; effects.value = before.third; apply() }
            xmb.refresh()
        }
    }

    // ------------------------------------------------------------ custom colour

    /**
     * A colour from the two sliders: [hue] round the colour wheel, and [shade] from dark (0) through
     * the full colour (0.5) to pale (1).
     */
    private fun sliderColour(hue: Float, shade: Float): Int {
        val sat = if (shade <= 0.5f) 1f else 1f - (shade - 0.5f) * 1.7f
        val v = if (shade >= 0.5f) 1f else 0.25f + shade * 1.5f
        return android.graphics.Color.HSVToColor(floatArrayOf(hue * 360f, sat, v))
    }

    /** Theme Settings › Custom Colour: Colour and Shade sliders, the waves following as they move. */
    private fun colourSliders() {
        val before = prefs.customColor
        val beforeTheme = prefs.theme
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
            XmbWallpaper.refresh()
            if (b != 0) {
                // Cancel puts back the colour (and theme) from before.
                prefs.customColor = before
                Themes.customBase = before
                prefs.theme = beforeTheme
                waves.setPalette(palette())
                xmb.refresh()
            }
        }
    }

    private fun setCustomColour(c: Int) {
        prefs.customColor = c and 0xFFFFFF
        Themes.customBase = prefs.customColor
        prefs.theme = "custom"
        waves.setPalette(palette())
        xmb.refresh()
    }

    private fun androidConsoleItem(): XItem {
        val androidList = gameListFor(Console.ANDROID, icon("android_apps"))
        lateinit var androidItem: XItem
        androidItem = XItem(title = Console.ANDROID.listTitle, icon = icon("android_apps"), subtitle = {
            if (prefs.apps.isEmpty()) "Choose the games to show here" else gameCount(Console.ANDROID, androidList)
        }, options = { consoleOptions(Console.ANDROID) }, action = {
            if (prefs.apps.isEmpty()) openChooser() else xmb.openLevel(androidItem, androidList)
        })
        return androidItem
    }

    /** "Free Space 119 GB" for the volume holding the games folder, shown under Memory Stick. */
    private var freeSpace: String? = null

    private fun refreshFreeSpace() {
        val tree = prefs.gameFolders.firstOrNull() ?: run { freeSpace = null; return }
        loader.execute {
            val bytes = try {
                val volume = DocumentsContract.getTreeDocumentId(tree).substringBefore(':')
                val dir = if (volume.equals("primary", true)) android.os.Environment.getExternalStorageDirectory()
                else java.io.File("/storage/$volume")
                android.os.StatFs(dir.path).availableBytes
            } catch (e: Exception) {
                -1L
            }
            val label = when {
                bytes < 0 -> null
                bytes >= 1L shl 30 -> "Free Space ${bytes / (1L shl 30)} GB"
                else -> "Free Space ${bytes / (1L shl 20)} MB"
            }
            runOnUiThread { freeSpace = label; xmb.invalidate() }
        }
    }

    private fun curtainLabel(ms: Int) = if (ms <= 0) "Off" else if (ms == 1000) "1 Second" else "${ms / 1000} Seconds"

    /** Emulator Settings › PS2 Emulator: the known emulators that are installed, or any other app. */
    private fun emulatorItem(c: Console): XItem = XItem(
        title = "${c.label} Emulator", icon = icon("game_sharing"),
        value = { Emulators.pick(this, c, prefs.emulatorFor(c))?.let { Emulators.nameOf(this, c, it.key) } ?: "Not found" },
        sub = emulatorLevel(c),
    )

    /** The known emulators for [c] that are installed (found automatically), or any other app. */
    private fun emulatorLevel(c: Console) = XLevel(items = {
        val known = Emulators.installedFor(this, c)
        known.map { (key, label) -> XItem(title = label, icon = icon("game_sharing"), action = { setEmulator(c, key) }) } +
            XItem(title = "Other App", icon = icon("android_apps"), subtitle = { "Any app that opens game files" }, action = { chooseOtherEmulator(c) })
    }, emptyText = { "" })

    private fun setEmulator(c: Console, pkg: String) {
        prefs.setEmulatorFor(c, pkg)
        xmb.closeLevel()
    }

    /** Set while "Other App" picks one game's emulator rather than its console's. */
    private var chooseOtherFor: ((String) -> Unit)? = null

    /** △ › Emulator on a game: its console's emulator (found automatically), or another just for it. */
    private fun chooseGameEmulator(game: Game) {
        val c = game.console
        val current = prefs.gameEmulator(game.id)
        val defaultName = Emulators.pick(this, c, prefs.emulatorFor(c))?.let { Emulators.nameOf(this, c, it.key) } ?: "none found"
        fun mark(on: Boolean) = if (on) "\u2713 " else ""
        val options = ArrayList<XOption>()
        options += XOption(mark(current == null) + "Console's Emulator ($defaultName)") { prefs.setGameEmulator(game.id, null) }
        for ((key, label) in Emulators.installedFor(this, c)) {
            options += XOption(mark(current == key) + label) { prefs.setGameEmulator(game.id, key) }
        }
        options += XOption("Other App...") {
            chooseOtherFor = { pkg -> prefs.setGameEmulator(game.id, pkg) }
            chooseOtherEmulator(c)
        }
        xmb.showOptions(options)
    }

    private fun chooseOtherEmulator(c: Console) {
        xmb.showDialog("Please wait...", emptyList()) {}
        loader.execute {
            val all = androidApps.installed()
            runOnUiThread {
                xmb.closeDialog()
                val items = all.map { app ->
                    XItem(title = app.label, icon = app.icon, plainIcon = true, action = {
                        val then = chooseOtherFor
                        if (then != null) { chooseOtherFor = null; then(app.pkg); xmb.closeLevel() }
                        else { prefs.setEmulatorFor(c, app.pkg); xmb.closeLevel(); xmb.closeLevel() }
                    })
                }
                xmb.openLevel(XItem(title = "Other App"), XLevel(items = { items }, emptyText = { "No apps found." }))
            }
        }
    }

    /** The emulator [c]'s games start in, by name; "Not set" when none is installed. */
    private fun emulatorName(c: Console): String =
        Emulators.pick(this, c, prefs.emulatorFor(c))?.let { Emulators.nameOf(this, c, it.key) } ?: "Not set"

    private fun appVersion(): String = try {
        @Suppress("DEPRECATION") packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0"
    } catch (e: Exception) { "1.0" }

    /** The default browser as the user left it (its own tabs), not a new page. */
    private fun openBrowser() {
        val pm = packageManager
        @Suppress("DEPRECATION")
        val pkg = pm.resolveActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://")), android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.takeIf { it != "android" } // "android" is the chooser: no default set
            ?: pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, Uri.parse("https://")), 0).firstOrNull()?.activityInfo?.packageName
        val open = pkg?.let { pm.getLaunchIntentForPackage(it) }
        if (open == null) { openUrl("https://www.google.com/"); return }
        try { startActivity(open) } catch (e: Exception) { openUrl("https://www.google.com/") }
    }

    private fun openUrl(url: String) = try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: Exception) {}

    private fun folderName(uri: Uri): String = try {
        DocumentsContract.getTreeDocumentId(uri).substringAfter(':').ifEmpty { "Internal storage" }
    } catch (e: Exception) { uri.toString() }

    // ------------------------------------------------------------ game folder

    /** Which console Add Folder is picking for, until the picker answers. */
    private var pickingFor = Console.PSP

    private fun folderSummary(c: Console): String {
        val folders = prefs.folders(c)
        return when (folders.size) {
            0 -> "Not set"
            1 -> folderName(folders[0])
            else -> "${folders.size} folders"
        }
    }

    private fun pickFolder(c: Console = Console.PSP) {
        pickingFor = c
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        // Start where PSP games usually live; the picker falls back to its default if it doesn't exist.
        intent.putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            prefs.folders(c).lastOrNull() ?: if (c == Console.PSP) Uri.parse("content://com.android.externalstorage.documents/document/primary%3APSP%2FGAME") else null,
        )
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_FOLDER)
        } catch (e: Exception) {
            xmb.showDialog("This device has no folder picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }


    // ------------------------------------------------------------ Android games

    /** Every installed app; selecting one adds it to Android Games or takes it off again. */
    private fun openChooser() {
        xmb.showDialog("Please wait...", emptyList()) {}
        loader.execute {
            val all = androidApps.installed()
            runOnUiThread {
                xmb.closeDialog()
                val items = all.map { app ->
                    XItem(
                        title = app.label, icon = app.icon, plainIcon = true,
                        value = { if (app.pkg in prefs.apps) "Added" else "" },
                        action = {
                            val list = prefs.apps
                            prefs.apps = if (app.pkg in list) list - app.pkg else list + app.pkg
                            lib(Console.ANDROID).scan(emptyList())
                        },
                    )
                }
                xmb.openLevel(XItem(title = "Choose Games"), XLevel(items = { items }, emptyText = { "No apps found." }))
            }
        }
    }

    /**
     * Restarts the whole app, as closing and opening it does, to load the new font, icons and sounds.
     * Rebuilding them in the running app left the colours washed out on the RP5 until a restart.
     * It opens again on Settings, without the power-on animation.
     */
    private fun restartApp() {
        stopPreview()
        sfx.release()
        startActivity(Intent(this, Restarter::class.java)
            .putExtra(Restarter.EXTRA_PID, android.os.Process.myPid())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        finish()
        @Suppress("DEPRECATION") overridePendingTransition(0, 0)
    }

    /** Switches between the imported (XMB) assets and the built-in originals, then reloads the screen. */
    private fun setLook(imported: Boolean) {
        if (imported && !pack.installed) {
            xmb.showDialog("No icon pack is loaded yet.\nSelect the folder that contains it?", listOf("Yes", "No")) { b ->
                xmb.closeDialog()
                if (b == 0) { prefs.useImported = true; pickAssetFolder() }
            }
            return
        }
        if (prefs.useImported == imported) return
        prefs.useImported = imported
        restartApp()
    }

    private var soundItemList: List<XItem>? = null

    /** Settings › Sound Settings › Custom Sounds: each sound is a local file of your own or the default. */
    private fun soundItems(): List<XItem> = soundItemList ?: AssetPack.SOUND_NAMES.map { (name, title) ->
        XItem(
            title = title, icon = icon("sound"),
            value = { if (pack.customSound(name) != null) "Custom" else if (name == "bgm") "None" else "Default" },
            choices = {
                listOf("file" to "Choose File...") +
                    (if (pack.customSound(name) != null) listOf("default" to (if (name == "bgm") "None" else "Default")) else emptyList())
            },
            current = { if (pack.customSound(name) != null) "file" else "default" },
            onChoose = { if (it == "file") pickSound(name) else { pack.removeSound(name); reloadSounds() } },
        )
    }.also { soundItemList = it }

    private var pickingSound: String? = null

    private fun pickSound(name: String) {
        pickingSound = name
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*")
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_SOUND)
        } catch (e: Exception) {
            pickingSound = null
            xmb.showDialog("This device has no file picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun soundPicked(uri: Uri) {
        val name = pickingSound ?: return
        pickingSound = null
        val file = try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) { null } ?: "sound.ogg"
        loader.execute {
            val ok = try {
                contentResolver.openInputStream(uri)!!.use { pack.setSound(name, file, it) }
            } catch (e: Exception) { false }
            runOnUiThread {
                if (ok) { reloadSounds(); sfx.play(soundId(name) ?: Sfx.Id.OK, force = true) }
                else xmb.showDialog("That file could not be used.\nChoose a sound file, such as MP3, M4A, OGG, FLAC or WAV.", listOf("OK")) { xmb.closeDialog() }
            }
        }
    }

    private fun soundId(name: String) = Sfx.Id.values().firstOrNull { it.file == name }

    /** Loads the sounds again after one was replaced. */
    private fun reloadSounds() {
        sfx.release()
        sfx = Sfx(this, pack, prefs)
        if (prefs.bgm) sfx.setBgm(true)
        xmb.refresh()
    }

    private fun pickAssetFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_ASSETS)
        } catch (e: Exception) {
            xmb.showDialog("This device has no folder picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun importAssets(tree: Uri) {
        xmb.showDialog("Importing...", emptyList()) {}
        loader.execute {
            val result = try { pack.import(tree) } catch (e: Exception) { null }
            runOnUiThread {
                xmb.closeDialog()
                when {
                    result == null -> xmb.showDialog("The folder could not be read.", listOf("OK")) { xmb.closeDialog() }
                    result.empty -> xmb.showDialog(
                        "No XMB icons were found in that folder.\nSee the README for the file names.", listOf("OK"),
                    ) { xmb.closeDialog() }
                    // Font, icons and sounds are loaded at start: rebuild the screen with them.
                    else -> { prefs.useImported = true; restartApp() }
                }
            }
        }
    }

    private fun pickSaveFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        intent.putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            prefs.saveFolder ?: Uri.parse("content://com.android.externalstorage.documents/document/primary%3APSP%2FSAVEDATA"),
        )
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_SAVES)
        } catch (e: Exception) {
            xmb.showDialog("This device has no folder picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FONT) {
            if (resultCode == RESULT_OK) data?.data?.let { fontPicked(it) }
            return
        }
        if (requestCode == REQ_BACKGROUND) {
            if (resultCode == RESULT_OK) data?.data?.let { backgroundPicked(it) }
            return
        }
        if (requestCode == REQ_SOUND) {
            if (resultCode == RESULT_OK) data?.data?.let { soundPicked(it) } else pickingSound = null
            return
        }
        if (requestCode == REQ_ASSETS && resultCode == RESULT_OK) {
            data?.data?.let { importAssets(it) }
            return
        }
        if (requestCode == REQ_MUSIC) {
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null) {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: SecurityException) {}
                prefs.musicFolder = uri
                xmb.refresh()
                for (c in discLibraries.keys) lib(c).scan(prefs.folders(c))
            }
            return
        }
        if (requestCode == REQ_MEDIA) {
            if (resultCode == RESULT_OK) data?.data?.let { mediaPicked(it) } else pickingMedia = null
            return
        }
        if (requestCode == REQ_SAVES && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            } catch (e: SecurityException) {
                try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e2: SecurityException) {}
            }
            prefs.saveFolder = uri
            xmb.popToRoot()
            saveLibrary.scan(uri)
            return
        }
        if (requestCode != REQ_FOLDER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {}
        val c = pickingFor
        if (uri !in prefs.folders(c)) prefs.setFolders(c, prefs.folders(c) + uri)
        xmb.refresh()
        lib(c).scan(prefs.folders(c))
        if (c == Console.PSP) refreshFreeSpace()
    }

    private fun rescan() {
        for (c in prefs.consoles) lib(c).scan(prefs.folders(c))
    }

    /** Settings › Game Folder Settings › PS2 Games: every scanned folder (select one to remove it), then Add Folder. */
    private fun folderLevel(c: Console): XLevel {
        val card = memstickIcon
        val add = XItem(title = "Add Folder", icon = icon("folder_photo"), action = { pickFolder(c) })
        var itemsFor: List<Uri>? = null
        var items: List<XItem> = emptyList()
        return XLevel(items = {
            val folders = prefs.folders(c)
            if (folders != itemsFor) {
                itemsFor = folders
                items = folders.map { uri ->
                    XItem(title = folderName(uri), icon = card, subtitle = { "Select to remove" }, action = { removeFolder(c, uri) })
                } + add
            }
            items
        }, emptyText = { "" })
    }

    private fun removeFolder(c: Console, uri: Uri) {
        xmb.showDialog("Remove this folder from the game list?\n${folderName(uri)}", listOf("Yes", "No"), selected = 1) { b ->
            xmb.closeDialog()
            if (b != 0) return@showDialog
            prefs.setFolders(c, prefs.folders(c) - uri)
            // The same folder may still be listed for another console.
            if (Console.values().filter { it.hasFolders }.none { uri in prefs.folders(it) }) {
                try {
                    contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } catch (e: SecurityException) {}
            }
            xmb.refresh()
            lib(c).scan(prefs.folders(c))
            refreshFreeSpace()
        }
    }

    // ------------------------------------------------------------ PPSSPP

    /** Nothing is required any more: each console asks for its emulator when one of its games starts. */
    private fun checkEmulator() {
        if (installDialogShown) { installDialogShown = false; xmb.closeDialog() }
        autoCheckForUpdate()
    }

    // ------------------------------------------------------------ Settings › System Update

    private var updateCheckedNow = false
    private var updateBusy = false

    /** At most once a day, once the menu is up: says so only when a newer release is out. */
    private fun autoCheckForUpdate() {
        if (updateCheckedNow || !prefs.updateAtStart || Updates.isTestBuild(appVersion())) return
        if (System.currentTimeMillis() - prefs.lastUpdateCheck < 20 * 3600_000L) return
        updateCheckedNow = true
        checkForUpdate(manual = false)
    }

    /** Settings › System Update (manual), or the check at start: finds the newest release and offers it. */
    private fun checkForUpdate(manual: Boolean) {
        if (updateBusy) return
        updateBusy = true
        if (manual) xmb.showDialog("Checking for updates...", emptyList()) {}
        Thread({
            val r = Updates.latest()
            runOnUiThread {
                updateBusy = false
                if (isFinishing) return@runOnUiThread
                // The check at start never covers a dialog that's open, the boot, or a game being played:
                // it's tried again the next time the menu comes up.
                if (!manual && (r == null || xmb.hasDialog || !resumedNow || bootLocked || intro != null)) {
                    updateCheckedNow = false
                    return@runOnUiThread
                }
                if (!manual) prefs.lastUpdateCheck = System.currentTimeMillis()
                if (manual) xmb.closeDialog()
                offerUpdate(r, manual)
            }
        }, "update-check").start()
    }

    private fun offerUpdate(r: Updates.Release?, manual: Boolean) {
        val cur = appVersion()
        if (r == null) {
            xmb.showDialog("The update server could not be reached.\nCheck the internet connection and try again.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        val apk = r.asset { it.endsWith(".apk") }
        val test = Updates.isTestBuild(cur)
        when {
            apk == null -> if (manual) xmb.showDialog("Version ${r.version} has no Android download yet.\nYou have version $cur.", listOf("OK")) { xmb.closeDialog() }
            !test && Updates.isNewer(r.version, cur) ->
                xmb.showDialog("A new version of XMB Launcher is available.\nVersion ${r.version} (you have $cur)\nDo you want to update now?", listOf("Update", "Not Now")) { b ->
                    xmb.closeDialog()
                    if (b == 0) downloadUpdate(apk)
                }
            test && manual ->
                xmb.showDialog("This is a test build ($cur).\nThe latest release is version ${r.version}.\nDo you want to install it?", listOf("Install", "Cancel"), selected = 1) { b ->
                    xmb.closeDialog()
                    if (b == 0) downloadUpdate(apk)
                }
            manual -> xmb.showDialog("XMB Launcher is up to date.\nVersion $cur", listOf("OK")) { xmb.closeDialog() }
        }
    }

    /** Downloads the release's APK, showing how far it has got, then hands it to Android's installer. */
    private fun downloadUpdate(apk: Updates.Asset) {
        if (updateBusy) return
        updateBusy = true
        val mb = if (apk.size > 0) " (%.1f MB)".format(apk.size / 1048576.0) else ""
        xmb.showDialog("Downloading the update$mb...\n0%", emptyList()) {}
        val out = java.io.File(cacheDir, "update/XMB-Launcher.apk")
        Thread({
            val ok = Updates.download(apk, out) { p ->
                runOnUiThread { if (updateBusy) xmb.showDialog("Downloading the update$mb...\n$p%", emptyList()) {} }
            }
            runOnUiThread {
                updateBusy = false
                if (!ok) {
                    out.delete()
                    xmb.showDialog("The update could not be downloaded.\nCheck the internet connection and try again.", listOf("OK")) { xmb.closeDialog() }
                } else {
                    xmb.showDialog("Installing the update...", emptyList()) {}
                    installUpdate(out)
                }
            }
        }, "update-download").start()
    }

    private val updateStatus = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: android.content.Context, intent: Intent) {
            val status = intent.getIntExtra(android.content.pm.PackageInstaller.EXTRA_STATUS, -999)
            when (status) {
                // Android asks the player to confirm (and, the first time, to allow this app to install updates).
                android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    xmb.closeDialog()
                    if (confirm != null) try { startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) {}
                }
                android.content.pm.PackageInstaller.STATUS_SUCCESS -> xmb.closeDialog()
                else -> {
                    try { unregisterReceiver(this) } catch (e: Exception) {}
                    java.io.File(cacheDir, "update").deleteRecursively()
                    if (status == android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED) { xmb.closeDialog(); return }
                    xmb.showDialog("The update could not be installed.\n" +
                        (intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE) ?: ""), listOf("OK")) { xmb.closeDialog() }
                }
            }
        }
    }

    /** Installs [apk] over this app through a PackageInstaller session; Android shows its own confirmation. */
    private fun installUpdate(apk: java.io.File) {
        try {
            val action = "$packageName.UPDATE_STATUS"
            val filter = android.content.IntentFilter(action)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(updateStatus, filter, RECEIVER_NOT_EXPORTED)
            else @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(updateStatus, filter)
            val installer = packageManager.packageInstaller
            val params = android.content.pm.PackageInstaller.SessionParams(android.content.pm.PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(packageName)
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                s.openWrite("XMB-Launcher.apk", 0, apk.length()).use { o ->
                    apk.inputStream().use { it.copyTo(o) }
                    s.fsync(o)
                }
                val flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) android.app.PendingIntent.FLAG_MUTABLE else 0)
                val pi = android.app.PendingIntent.getBroadcast(this, id, Intent(action).setPackage(packageName), flags)
                s.commit(pi.intentSender)
            }
        } catch (e: Exception) {
            android.util.Log.w("XMB", "Update install failed", e)
            xmb.showDialog("The update could not be installed.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    override fun onLaunch(game: Game) {
        if (game.save != null) {
            // Saved data isn't playable; the confirm button opens its options, as on the PSP.
            xmb.showOptions(gameOptions(game))
            return
        }
        val own = prefs.gameEmulator(game.id)?.takeIf { game.console != Console.ANDROID }
        val app = game.console == Console.ANDROID
        val other = if (app) null else Emulators.pick(this, game.console, own ?: prefs.emulatorFor(game.console))
        // PPSSPP needs closing before it takes another game (see [Prefs.ppssppOpen]).
        val psp = other?.how == Emulator.How.PPSSPP
        if (!app && other == null) {
            xmb.showDialog(
                "No ${game.console.label} emulator was found on this device.\nInstall one, or choose an app with △ › Emulator on ${game.console.listTitle}.",
                listOf("OK"),
            ) { xmb.closeDialog() }
            return
        }
        val pkg = if (app) game.fileName else other!!.pkg
        if (psp && prefs.ppssppOpen && Ppsspp.isStopped(this, pkg)) prefs.ppssppOpen = false // closed with Force stop
        if (psp && prefs.ppssppOpen) {
            // Every time, until PPSSPP is closed: with Force stop or a swipe in Recents (both leave it
            // marked stopped), by its own Exit, or by restarting the device.
            xmb.showDialog("PPSSPP is still running.\nClose it first, then start the game again.", listOf("OK")) {
                xmb.closeDialog()
            }
            return
        }
        if (prefs.curtainMs > 0 && !curtain.allowed && !prefs.curtainAsked) {
            prefs.curtainAsked = true
            askCurtainPermission { onLaunch(game) }
            return
        }
        // From here on no preview may start, even one still loading; a playing one fades out quickly
        // and the game boot sound waits for it.
        handler.removeCallbacksAndMessages(hoverToken)
        launching = true
        val musicPlaying = snd0.playing || clip.playing
        sfx.fadeOutBgm() // before the preview stops, which would let it back in
        stopPreview()
        val go = {
            // Black over everything until PPSSPP has the game running, hiding the app switch and its loading screen.
            launchedAt = SystemClock.uptimeMillis()
            homeSinceLaunch = false
            if (psp) prefs.ppssppOpen = true
            if (prefs.curtainMs > 0) curtain.show()
            launchExtraMs = if (app) 0L else Emulators.startDelayMs(other!!)
            val started = when {
                app -> androidApps.launch(pkg)
                else -> Emulators.launch(this, other!!, game.uri, game.tree)
            }
            if (!started) {
                if (psp) prefs.ppssppOpen = false
                launching = false
                sfx.resumeBgm()
                curtain.hide()
                removeIntro()
                xmb.setChrome(1f, 1f)
                val name = if (app) game.title else Emulators.nameOf(this, game.console, other!!.key)
                xmb.showDialog("Could not start $name.", listOf("OK")) { xmb.closeDialog() }
            }
        }
        val begin = {
            if (prefs.launchAnim) {
                // The menu and clock drop away first, leaving only the waves for the game boot to wash over.
                xmb.setChrome(0f, 0f, speed = 25f)
                showIntro(IntroView.Mode.GAME, word = prefs.launchWord(game.console), onCue = { sfx.play(Sfx.Id.LAUNCH, force = true) }) { go() }
            } else {
                sfx.play(Sfx.Id.LAUNCH)
                go()
            }
        }
        if (musicPlaying) handler.postDelayed(begin, Snd0Player.FADE_OUT_MS + 60) else begin()
    }

    private val curtain by lazy { LaunchCurtain(applicationContext) }

    /** Asks to draw over other apps, which the black screen while PPSSPP loads needs; then [after]. */
    private fun askCurtainPermission(after: () -> Unit) {
        xmb.showDialog(
            "To keep the screen black while the emulator loads the game, allow XMB Launcher to display over other apps.\nOpen that setting now?",
            listOf("Yes", "No"),
        ) { b ->
            xmb.closeDialog()
            if (b == 0) {
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } catch (e: Exception) {
                    after()
                }
            } else after()
        }
    }

    private fun showIntro(mode: IntroView.Mode, word: String? = null, onCue: () -> Unit, onDone: () -> Unit) {
        removeIntro()
        val v = IntroView(this, mode, bootMessage(), pack.text("gameboot"), word, onCue, onDone)
        if (::font.isInitialized) v.font = font
        intro = v
        goFullscreen()
        root.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** The message set in System Settings; before one is set, an icon pack's boot.txt. */
    private fun bootMessage(): String? = (prefs.bootMessage ?: pack.text("boot"))?.ifEmpty { null }

    private fun removeIntro() {
        intro?.let { root.removeView(it) }
        intro = null
        xmb.requestFocus()
    }

    private var homeAppsCache: List<Pair<String, String>>? = null

    /** Other installed home screens as ("package/activity", label); re-read when the app comes back. */
    private fun homeApps(): List<Pair<String, String>> = homeAppsCache ?: queryHomeApps().also { homeAppsCache = it }

    private fun queryHomeApps(): List<Pair<String, String>> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        return packageManager.queryIntentActivities(home, 0)
            .map { it.activityInfo }
            .filter { it.packageName != packageName && it.packageName != "com.android.settings" } // Settings' is only a boot placeholder
            .map { "${it.packageName}/${it.name}" to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }

    /** Starts the chosen home app, or asks which one when none is chosen yet. */
    private fun openOtherHome() {
        val chosen = prefs.otherHome?.takeIf { c -> homeApps().any { it.first == c } }
        if (chosen == null) {
            val apps = homeApps()
            if (apps.isEmpty()) {
                xmb.showDialog("No other home app is installed.", listOf("OK")) { xmb.closeDialog() }
                return
            }
            xmb.showOptions(apps.map { (key, label) -> XOption(label) { prefs.otherHome = key; openOtherHome() } })
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setClassName(chosen.substringBefore('/'), chosen.substringAfter('/'))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            xmb.showDialog("That home app could not be opened.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun isHomeApp(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        val info = packageManager.resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)
        return info?.activityInfo?.packageName == packageName
    }

    // ------------------------------------------------------------ XmbHost

    override fun sfx(id: Sfx.Id) = sfx.play(id)

    /** Select: Android Settings. */
    override fun onSelectButton() = openAndroidSettings()

    /** R3 (right stick press): the home app chosen under Settings › Open Home App. */
    override fun onR3Button() = openOtherHome()

    private fun openAndroidSettings() {
        try {
            startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
        } catch (e: Exception) {
            xmb.showDialog("Android Settings could not be opened.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    override fun onExit() {
        if (installDialogShown) return
        if (launchedAsHome || isHomeApp()) return // the home screen has nothing to exit to
        xmb.showDialog("Do you want to exit?", listOf("Yes", "No"), selected = 1) { b ->
            xmb.closeDialog()
            if (b == 0) finish()
        }
    }

    override fun gameOptions(game: Game): List<XOption> = game.save?.let { saveOptions(game, it) } ?: listOf(
        XOption("Information") {
            val size = "%.1f MB".format(game.size / 1048576.0)
            val lines = buildString {
                append(game.title)
                if (game.discId.isNotEmpty()) append("\n").append(game.discId)
                if (game.version.isNotEmpty()) append("   Version ").append(game.version)
                append("\n").append(game.fileName).append("   ").append(size)
            }
            xmb.showDialog(lines, listOf("OK")) { xmb.closeDialog() }
        },
        XOption("Rename") { renameGame(game) },
        XOption("Reorder") { reorderGame(game) },
    ) + (if (game.console == Console.ANDROID) emptyList() else listOf(
        XOption("Emulator") { chooseGameEmulator(game) },
        XOption("Hide Game") { hideGame(game) },
    )) + listOf(
        XOption("Game Media") { openGameMedia(game) },
    ) + (if (game.console == Console.ANDROID) listOf(
        XOption("Choose Games") { openChooser() },
        XOption("Remove from Android Games") {
            prefs.apps = prefs.apps - game.fileName
            lib(Console.ANDROID).scan(emptyList())
        },
    ) else listOf(
        XOption("Rescan Games") { rescan() },
    ))

    // ------------------------------------------------------------ PS1 / PS2 art

    private fun mediaName(kind: String) = when (kind) {
        DiscLibrary.ICON -> "icon"
        DiscLibrary.BACKDROP -> "backdrop"
        DiscLibrary.MUSIC -> "music"
        else -> "movie"
    }

    /** A line of text from the on-screen keyboard (or a controller's), then [done] with it. */
    private fun askText(title: String, message: String?, start: String, hint: String, password: Boolean = false, done: (String) -> Unit) {
        val field = android.widget.EditText(this).apply {
            this.hint = hint
            isSingleLine = true
            if (password) inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(start)
            setSelection(text.length)
            // The keyboard leaves the dialog in view (no full-screen typing box in landscape).
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title)
            .apply { if (message != null) setMessage(message) }
            .setView(field)
            .setPositiveButton("OK") { _, _ -> done(field.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { goFullscreen(); xmb.requestFocus() }
            .create()
        field.setOnEditorActionListener { _, action, ev ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
                (ev?.keyCode == android.view.KeyEvent.KEYCODE_ENTER && ev.action == android.view.KeyEvent.ACTION_DOWN)) {
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick(); true
            } else false
        }
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    /** △ › Rename: the name shown for the game; its files keep theirs. Left empty, its own name comes back. */
    private fun renameGame(game: Game) {
        askText("Rename", "Leave it empty to go back to \"${game.originalTitle}\".", game.title, game.originalTitle) { name ->
            val names = prefs.gameNames.toMutableMap()
            if (name.isEmpty() || name == game.originalTitle) names.remove(game.id) else names[game.id] = name
            prefs.gameNames = names
            GameNames.names = names
            gameItemCache.remove(game.console) // the list's names are made once per scan
            xmb.refresh()
        }
    }

    /** Reloads the open Game Media page's values after a change; null when no page is open. */
    private var mediaPageReload: (() -> Unit)? = null

    /**
     * △ › Game Media: one page for a game's icon, backdrop, movie and music, each showing where it came
     * from and opening the same three choices; then the name it is looked up by, and a fresh look-up.
     */
    private fun openGameMedia(game: Game) {
        val lib = mediaLib(game.console) ?: return
        var info: DiscLibrary.MediaInfo? = null
        val reload = { lib.mediaInfo(game) { info = it; xmb.refresh() } }
        mediaPageReload = reload
        val psp = game.console == Console.PSP
        fun from(kind: String): String {
            val i = info ?: return ""
            val src = i.sources[kind]
            // A PSP game's own art is used unless HD art is on or the player chose something.
            if (psp && src != "manual" && (src == null || !prefs.pspHdArt)) {
                val own = when (kind) {
                    DiscLibrary.ICON -> game.asset("ICON0.PNG"); DiscLibrary.BACKDROP -> game.asset("PIC1.PNG")
                    DiscLibrary.MOVIE -> game.asset("ICON1.PMF"); else -> game.asset("SND0.AT3") ?: game.musicMovie?.takeIf { com.rudra.xmb.media.Psmf.music(it.readBytes()) != null }
                }
                val x4 = when (kind) {
                    DiscLibrary.ICON -> game.asset(GameLibrary.ICON0_X4); DiscLibrary.BACKDROP -> game.asset(GameLibrary.PIC1_X4); else -> null
                }
                return if (own == null) "None" else if (x4 != null && prefs.pspUpscale) "Disc, Upscaled" else "Disc"
            }
            return when (src) {
                null -> "None"
                "manual" -> "Your choice"
                "sgdb" -> "SteamGridDB"
                "ss" -> "ScreenScraper"
                "tgdb" -> "TheGamesDB"
                "igdb" -> "IGDB"
                "libretro" -> "Libretro"
                "folder" -> "Music folder"
                "app" -> "App icon"
                else -> "Automatic"
            }
        }
        fun kindItem(kind: String, title: String, iconName: String, about: String): XItem {
            val music = kind == DiscLibrary.MUSIC
            // Music has no online source: it comes from the Game Music Folder or a file you choose.
            val choices = listOfNotNull(
                if (music) null else XItem(
                    title = "Browse Online", icon = icon("network_update"),
                    subtitle = { "Choices from every source you're signed in to" },
                    action = { browseOnline(game, kind) },
                ),
                XItem(
                    title = "Choose a File", icon = icon("memstick"),
                    subtitle = {
                        when (kind) {
                            DiscLibrary.MUSIC -> "A song or sound file on this device"
                            DiscLibrary.MOVIE -> "A video, GIF or animated picture on this device"
                            else -> "A picture on this device"
                        }
                    },
                    action = { pickMediaFile(game, kind) },
                ),
                XItem(
                    title = if (music && !psp) "Remove Music" else "Use Automatic", icon = icon("system_settings"),
                    subtitle = {
                        when {
                            psp -> "Go back to the game's own" + (if (prefs.pspHdArt) ", or downloaded HD art" else "")
                            music -> "No music for this game, unless the music folder has some"
                            else -> "Go back to what was found on its own"
                        }
                    },
                    action = { lib.useAutomatic(game, kind) { mediaChanged(game) } },
                ),
            )
            return XItem(
                title = title, icon = icon(iconName),
                subtitle = { about },
                value = { from(kind) },
                sub = XLevel(items = { choices }, emptyText = { "" }),
            )
        }
        val items = listOf(
            kindItem(DiscLibrary.ICON, "Icon", "umd", "The picture shown in the game list"),
            kindItem(DiscLibrary.BACKDROP, "Backdrop", "theme_wallpaper", "Shown behind the menu while the game is selected"),
            kindItem(DiscLibrary.MOVIE, "Movie", "cat_video", "Plays in the icon while the game is selected"),
            kindItem(DiscLibrary.MUSIC, "Music", "cat_music", "Plays while the game is selected"),
            XItem(
                title = "Search Name", icon = icon("browser"),
                subtitle = { "The name every source looks the game up by. Change it if the wrong game is found" },
                value = { info?.searchName ?: game.title },
                action = {
                    askText("Search Name", "The name to look this game up by. Leave it empty to use \"${game.title}\".",
                        info?.searchName ?: game.title, game.title) { name ->
                        lib.setSearchName(game, name.takeIf { it.isNotEmpty() && it != game.title }) { mediaChanged(game) }
                    }
                },
            ),
            XItem(
                title = "Find Missing Media", icon = icon("network_update"),
                subtitle = { "Asks every source again for what this game doesn't have" },
                action = {
                    lib.forgetMissing(game) {
                        mediaChanged(game)
                        if (psp && !prefs.pspHdArt) xmb.showDialog("Downloads for PSP games are off.\nTurn on HD Art for PSP Games in Settings › Screen Scraper, or use Browse Online.", listOf("OK")) { xmb.closeDialog() }
                        else xmb.showDialog("Looking for this game's missing media.\nIt arrives in the background as it is found.", listOf("OK")) { xmb.closeDialog() }
                    }
                },
            ),
        )
        xmb.openLevel(XItem(title = "Game Media"), XLevel(items = { items }, emptyText = { "" }))
        reload()
    }

    /** Game Media › Icon (or another) › Browse Online: every source's choices, shown like games to pick from. */
    private fun browseOnline(game: Game, kind: String) {
        val lib = mediaLib(game.console) ?: return
        val ss = prefs.screenScraper() != null
        val any = if (kind == DiscLibrary.MUSIC) false
            else if (kind == DiscLibrary.MOVIE) ss || prefs.sgdbKey != null
            else prefs.sgdbKey != null || ((kind == DiscLibrary.ICON || kind == DiscLibrary.BACKDROP) && artSources().isNotEmpty())
        if (!any) {
            val which = when (kind) {
                DiscLibrary.MOVIE -> "SteamGridDB or ScreenScraper"
                else -> "a source"
            }
            xmb.showDialog("Sign in to $which first:\nSettings › Screen Scraper.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        xmb.showDialog("Searching...", emptyList()) {}
        lib.onlineChoices(game, kind) { list ->
            when {
                list == null -> xmb.showDialog("The sources can't be reached. Check the connection and try again.", listOf("OK")) { xmb.closeDialog() }
                list.isEmpty() -> xmb.showDialog("Nothing was found for \"${game.title}\".\nIf it is listed under another name, change the Search Name.", listOf("OK")) { xmb.closeDialog() }
                else -> lib.thumbnails(list.map { it.thumb.orEmpty() }) { thumbs ->
                    xmb.closeDialog()
                    val fallback = pack.consoleGameIcon(game.console)
                    val items = list.mapIndexed { i, c ->
                        val thumb = thumbs[i]
                        XItem(
                            title = c.label, icon = fallback, picture = thumb,
                            onFocus = if (kind == DiscLibrary.BACKDROP && thumb != null) ({ xmb.showPics(thumb, null) }) else null,
                            action = {
                                xmb.showDialog("Please wait...", emptyList()) {}
                                lib.chooseOnline(game, kind, c) { ok ->
                                    xmb.closeDialog()
                                    if (ok) { xmb.closeLevel(); mediaChanged(game) }
                                    else xmb.showDialog("That ${mediaName(kind)} could not be used.", listOf("OK")) { xmb.closeDialog() }
                                }
                            },
                        )
                    }
                    xmb.openLevel(XItem(title = "Browse Online"), XLevel(items = { items }, emptyText = { "" }, gameList = true))
                }
            }
        }
    }

    /** The game and kind a file is being picked for, until the picker answers. */
    private var pickingMedia: Pair<Game, String>? = null

    private fun pickMediaFile(game: Game, kind: String) {
        pickingMedia = game to kind
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        when (kind) {
            DiscLibrary.MUSIC -> intent.type = "audio/*"
            DiscLibrary.MOVIE -> {
                intent.type = "*/*"
                intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("video/*", "image/gif", "image/webp", "image/apng"))
            }
            else -> intent.type = "image/*"
        }
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_MEDIA)
        } catch (e: Exception) {
            xmb.showDialog("This device has no file picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    private fun mediaPicked(uri: Uri) {
        val (game, kind) = pickingMedia ?: return
        pickingMedia = null
        val lib = mediaLib(game.console) ?: return
        val name = try {
            contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) { null } ?: "file"
        if (kind == DiscLibrary.MUSIC) { openClipEditor(game, uri, name); return }
        lib.chooseFile(game, kind, uri, name) { ok ->
            if (ok) mediaChanged(game)
            else xmb.showDialog("That file could not be used.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    /** Game Media › Music › Choose a File, once a song is picked: the screen that picks its part. */
    private var clipEditor: MusicClipView? = null

    private fun openClipEditor(game: Game, uri: Uri, name: String) {
        val lib = mediaLib(game.console) ?: return
        val durMs = try {
            android.media.MediaMetadataRetriever().run {
                try {
                    setDataSource(this@MainActivity, uri)
                    extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally { release() }
            }
        } catch (e: Exception) { null }
        if (durMs == null || durMs <= 0) {
            xmb.showDialog("That file could not be used.\nChoose a sound file, such as MP3, M4A, OGG, FLAC or WAV.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        if (durMs < com.rudra.xmb.media.MusicClip.MIN_SECONDS * 1000L) {
            xmb.showDialog("This music file is too short.\nIt needs to be at least ${com.rudra.xmb.media.MusicClip.MIN_SECONDS} seconds long.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        // The game's own music and the background music hush while the song is listened to.
        stopPreview()
        sfx.duckBgm(true)
        fun close() {
            clipEditor?.let { it.release(); root.removeView(it) }
            clipEditor = null
            sfx.duckBgm(false)
        }
        val listen = try {
            val mp = android.media.MediaPlayer().apply { setDataSource(this@MainActivity, uri); prepare() }
            object : MusicClipView.SongPlayer {
                override fun play(ms: Long) { mp.seekTo(ms, android.media.MediaPlayer.SEEK_CLOSEST); mp.start() }
                override fun pause() = mp.pause()
                override val position get() = mp.currentPosition.toLong()
                override fun release() = mp.release()
            }
        } catch (e: Exception) { null }
        val view = MusicClipView(this, font, listen, name.substringBeforeLast('.'), durMs, { sfx.play(it) },
            onDone = { startMs, seconds ->
                close()
                xmb.showDialog("Saving the music clip...", emptyList()) {}
                lib.chooseFile(game, DiscLibrary.MUSIC, uri, name, startMs, seconds) { ok ->
                    xmb.closeDialog()
                    if (ok) mediaChanged(game)
                    else xmb.showDialog("That file could not be used.", listOf("OK")) { xmb.closeDialog() }
                }
            },
            onCancel = {
                close()
                hoverGame?.let { startHover(it) }
            })
        clipEditor = view
        root.addView(view, android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        view.requestFocus()
    }

    /** Shows a game's new art: icons are loaded again, and its backdrop, music and movie restart. */
    private fun mediaChanged(game: Game) {
        mediaPageReload?.invoke()
        xmb.clearIconCache()
        lib(game.console).scan(prefs.folders(game.console))
        if (hoverGame === game) {
            stopPreview()
            xmb.showPics(null, null)
            startHover(game)
        }
    }

    /** Settings › Game Music Folder: pick the folder, or stop using it. */
    private fun musicFolderMenu() {
        if (prefs.musicFolder == null) { pickMusicFolder(); return }
        xmb.showOptions(listOf(
            XOption("Change Folder") { pickMusicFolder() },
            XOption("Stop Using This Folder") {
                prefs.musicFolder?.let { uri ->
                    try { contentResolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e: Exception) {}
                }
                prefs.musicFolder = null
                xmb.refresh()
            },
        ))
    }

    private fun pickMusicFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
        )
        prefs.musicFolder?.let { intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, it) }
        try {
            @Suppress("DEPRECATION") startActivityForResult(intent, REQ_MUSIC)
        } catch (e: Exception) {
            xmb.showDialog("This device has no folder picker.", listOf("OK")) { xmb.closeDialog() }
        }
    }

    /** TheGamesDB and IGDB, for those the player has entered keys for. */
    private fun artSources(): List<DiscLibrary.ArtSource> {
        val out = ArrayList<DiscLibrary.ArtSource>()
        prefs.tgdbKey?.let { key -> out += DiscLibrary.ArtSource("tgdb", "TheGamesDB") { c, t -> ArtSources.TheGamesDb.art(key, c, t) } }
        val id = prefs.igdbId
        val secret = prefs.igdbSecret
        if (id != null && secret != null) out += DiscLibrary.ArtSource("igdb", "IGDB") { c, t -> ArtSources.Igdb.art(id, secret, c, t) }
        return out
    }

    /** Checks a key in the background; on success [save]s it and looks for missing pictures again. */
    private fun checkSource(name: String, check: () -> Boolean?, save: () -> Unit) {
        xmb.showDialog("Checking...", emptyList()) {}
        loader.execute {
            val ok = check()
            runOnUiThread {
                xmb.closeDialog()
                when (ok) {
                    true -> {
                        save()
                        xmb.refresh()
                        xmb.showDialog("Signed in to $name.\nMissing game pictures will be fetched from it.", listOf("OK")) { xmb.closeDialog() }
                        rescanForArt()
                    }
                    false -> xmb.showDialog("$name didn't accept that.", listOf("OK")) { xmb.closeDialog() }
                    null -> xmb.showDialog("$name can't be reached.", listOf("OK")) { xmb.closeDialog() }
                }
            }
        }
    }

    private fun askSsLogin() {
        askText("ScreenScraper", "Your ScreenScraper user name.", prefs.ssUser.orEmpty(), "User name") { user ->
            if (user.isEmpty()) return@askText
            askText("ScreenScraper", "The password for $user.", "", "Password", password = true) { pass ->
                if (pass.isEmpty()) return@askText
                val login = ScreenScraper.Login(user, pass)
                xmb.showDialog("Signing in...", emptyList()) {}
                loader.execute {
                    val ok = ScreenScraper.check(login)
                    runOnUiThread {
                        xmb.closeDialog()
                        when (ok) {
                            true -> {
                                prefs.ssUser = user
                                prefs.ssPassword = pass
                                xmb.refresh()
                                xmb.showDialog("Signed in to ScreenScraper.\nMissing gameplay movies will be fetched from it.", listOf("OK")) { xmb.closeDialog() }
                                rescanForArt()
                            }
                            false -> xmb.showDialog("ScreenScraper didn't accept that user name and password.", listOf("OK")) { xmb.closeDialog() }
                            null -> xmb.showDialog("ScreenScraper can't be reached.", listOf("OK")) { xmb.closeDialog() }
                        }
                    }
                }
            }
        }
    }

    /** Scans the consoles that fetch art again, so a new source fills in what is missing. */
    private fun rescanForArt() {
        for (c in discLibraries.keys) lib(c).scan(prefs.folders(c))
        if (prefs.pspHdArt && Console.PSP in prefs.consoles) library.scan(prefs.folders(Console.PSP))
    }

    // ------------------------------------------------------------ Settings › Screen Scraper

    /**
     * Settings › Screen Scraper: what to download, then a page for each source (what it gives, its
     * account, its own switches), laid out like the rest of the settings.
     */
    /** Settings › Upscale PSP Art: whether PSP games' own icons and backdrops are enlarged on the phone. */
    private fun upscaleItem(): XItem = XItem(
        title = "Upscale PSP Art", icon = icon("umd"),
        subtitle = {
            library.upscaling?.let { (done, all) -> "Upscaling now: $done of $all games done" }
                ?: "Upscales each PSP game's own icon and backdrop 4x on this phone, once, in the background"
        },
        value = { if (prefs.pspUpscale) "On" else "Off" },
        choices = { onOff }, current = { if (prefs.pspUpscale) "on" else "off" },
        onChoose = {
            prefs.pspUpscale = it == "on"
            if (prefs.pspUpscale) upscaleNoticeShown = false
            xmb.clearIconCache()
            library.scan(prefs.folders(Console.PSP)) // enlarges what isn't yet, or shows the originals again
        },
    )

    /** The "please wait" notice is shown once per run of the upscaler. */
    private var upscaleNoticeShown = false

    /** The upscaler started, moved on, or finished: tell the player once, and keep the menu's counts current. */
    private fun upscaleChanged(running: Boolean) {
        xmb.refresh()
        if (!running || !prefs.pspUpscale || upscaleNoticeShown || xmb.hasPopup || launching) return
        val (_, all) = library.upscaling ?: return
        upscaleNoticeShown = true
        xmb.showDialog(
            "Upscaling the art of $all PSP game" + (if (all == 1) "" else "s") + ".\n" +
                "Please wait a minute: icons update as each one is done.\n" +
                "You can keep using the menu meanwhile.",
            listOf("OK"),
        ) { xmb.closeDialog() }
    }

    private fun scraperItem(): XItem {
        val net = icon("network_update")
        fun signedIn(on: Boolean) = if (on) "Signed in" else "Off"
        fun link(title: String, info: String, url: String) = XItem(title = title, icon = icon("browser"), subtitle = { info }, action = { openUrl(url) })
        fun signOut(isIn: () -> Boolean, out: () -> Unit) = XItem(
            title = "Sign Out", icon = icon("system_settings"),
            subtitle = { if (isIn()) "Stop using this source" else "Not signed in" },
            action = {
                if (isIn()) { out(); xmb.refresh() }
                else xmb.showDialog("You're not signed in to this source.", listOf("OK")) { xmb.closeDialog() }
            },
        )
        fun kindToggle(title: String, get: () -> Boolean, set: (Boolean) -> Unit, info: String) =
            toggle(title, icon("game_sharing"), get, { set(it); if (it) rescanForArt() }, info = info)

        val download = XItem(
            title = "What to Download", icon = icon("game_sharing"),
            subtitle = { "Choose which kinds of media are fetched" },
            value = {
                listOfNotNull("Icons".takeIf { prefs.artIcons }, "Backdrops".takeIf { prefs.artBackdrops },
                    "Movies".takeIf { prefs.artMovies }, "Music".takeIf { prefs.artMusic }).size.let { "$it of 4" }
            },
            sub = level(
                kindToggle("Icons", { prefs.artIcons }, { prefs.artIcons = it }, "Title screens and wide pictures, shown as each game's icon"),
                kindToggle("Backdrops", { prefs.artBackdrops }, { prefs.artBackdrops = it }, "Fan art shown behind the menu while a game is selected"),
                kindToggle("Movies", { prefs.artMovies }, { prefs.artMovies = it }, "Short gameplay clips that play in the icon (ScreenScraper, SteamGridDB)"),
                kindToggle("Music", { prefs.artMusic }, { prefs.artMusic = it }, "A song from your Game Music Folder, matched by name"),
            ),
        )
        val findNow = XItem(
            title = "Find Missing Media Now", icon = icon("network_update"),
            subtitle = { "Looks again for anything games are missing, from every source that's on" },
            action = { retryMissingArt() },
        )
        val sgdb = XItem(
            title = "SteamGridDB", icon = net,
            subtitle = { "Icons, backdrops and moving icons" },
            value = { signedIn(prefs.sgdbKey != null) },
            sub = level(
                link("Get an API Key", "Sign in on steamgriddb.com, then open Preferences › API", Sgdb.KEY_PAGE),
                XItem(title = "Enter API Key", icon = icon("system_settings"), subtitle = { "Paste the key copied from the website" }, action = { askSgdbKey() }),
                signOut({ prefs.sgdbKey != null }) { prefs.sgdbKey = null },
            ),
        )
        val ss = XItem(
            title = "ScreenScraper", icon = net,
            subtitle = { "Gameplay movies" },
            value = { if (!ScreenScraper.available) "Unavailable" else signedIn(prefs.ssUser != null) },
            sub = XLevel(items = {
                if (!ScreenScraper.available) listOf(XItem(
                    title = "Not Available in This Build", icon = icon("system_settings"),
                    subtitle = { "ScreenScraper only lets in apps it has registered" },
                    action = { xmb.showDialog("This build of the app has no ScreenScraper access.\nScreenScraper only lets in apps it has registered.", listOf("OK")) { xmb.closeDialog() } },
                )) else listOf(
                    link("Create an Account", "Free, on screenscraper.fr", ScreenScraper.SIGN_UP_PAGE),
                    XItem(title = "Sign In", icon = icon("system_settings"), subtitle = { "Your ScreenScraper user name and password" },
                        value = { prefs.ssUser ?: "" }, action = { askSsLogin() }),
                    signOut({ prefs.ssUser != null }) { prefs.ssUser = null; prefs.ssPassword = null },
                )
            }, emptyText = { "" }),
        )
        val tgdb = XItem(
            title = "TheGamesDB", icon = net,
            subtitle = { "Title screens, screenshots and fan art" },
            value = { signedIn(prefs.tgdbKey != null) },
            sub = level(
                link("Ask for an API Key", "Keys are given out on the TheGamesDB forum", ArtSources.TheGamesDb.KEY_PAGE),
                XItem(title = "Enter API Key", icon = icon("system_settings"), subtitle = { "The key TheGamesDB gave you" }, action = { askTgdbKey() }),
                signOut({ prefs.tgdbKey != null }) { prefs.tgdbKey = null },
            ),
        )
        val igdb = XItem(
            title = "IGDB", icon = net,
            subtitle = { "Screenshots and artwork" },
            value = { signedIn(prefs.igdbId != null) },
            sub = level(
                link("Make a Twitch Application", "Free on dev.twitch.tv: register an application to get a Client ID", ArtSources.Igdb.KEY_PAGE),
                XItem(title = "Enter Client ID and Secret", icon = icon("system_settings"), subtitle = { "From the application's page on dev.twitch.tv" }, action = { askIgdbLogin() }),
                signOut({ prefs.igdbId != null }) { prefs.igdbId = null; prefs.igdbSecret = null },
            ),
        )
        val libretro = toggle("Libretro Thumbnails", net, { prefs.libretroArt }, {
            prefs.libretroArt = it
            if (it) rescanForArt()
        }, info = "Title screens and snaps for older consoles' games, with no account")
        val pspHd = toggle("HD Art for PSP Games", icon("umd"), { prefs.pspHdArt }, {
            prefs.pspHdArt = it
            xmb.clearIconCache()
            library.scan(prefs.folders(Console.PSP)) // shows the disc's art again, or downloads
        }, info = "Downloaded icons and backdrops replace the discs' small ones. Off: each disc's own art")
        return XItem(
            title = "Screen Scraper", icon = net,
            subtitle = { "Art, movies and music for your games" },
            value = {
                val on = listOf(prefs.sgdbKey != null, prefs.screenScraper() != null, prefs.tgdbKey != null,
                    prefs.igdbId != null, prefs.libretroArt).count { it }
                "$on of 5 on"
            },
            sub = level(findNow, download, pspHd, sgdb, ss, tgdb, igdb, libretro),
        )
    }

    private fun askTgdbKey() {
        askText("TheGamesDB API Key", "Ask for a key on the TheGamesDB forum, then enter it here.", "", "API key") { key ->
            if (key.isEmpty()) return@askText
            checkSource("TheGamesDB", { ArtSources.TheGamesDb.check(key) }) { prefs.tgdbKey = key }
        }
    }

    private fun askIgdbLogin() {
        askText("IGDB", "On dev.twitch.tv, register an application, then copy its Client ID here.", prefs.igdbId.orEmpty(), "Client ID") { id ->
            if (id.isEmpty()) return@askText
            askText("IGDB", "Now its Client Secret (New Secret on the application's page).", "", "Client Secret", password = true) { secret ->
                if (secret.isEmpty()) return@askText
                checkSource("IGDB", { ArtSources.Igdb.check(id, secret) }) { prefs.igdbId = id; prefs.igdbSecret = secret }
            }
        }
    }

    /** Settings › Screen Scraper › Find Missing Media Now: forgets past look-ups that found nothing, then scans. */
    private fun retryMissingArt() {
        val libs = discLibraries.values.toList() + (if (prefs.pspHdArt && Console.PSP in prefs.consoles) listOf(pspMedia) else emptyList())
        if (libs.isEmpty()) {
            xmb.showDialog("There are no games to look for yet.", listOf("OK")) { xmb.closeDialog() }
            return
        }
        var left = libs.size
        for (l in libs) l.forgetMissing {
            if (--left == 0) {
                rescanForArt()
                xmb.showDialog("Looking for missing media.\nIt arrives in the background as it is found.", listOf("OK")) { xmb.closeDialog() }
            }
        }
    }

    private fun askSgdbKey() {
        val field = android.widget.EditText(this).apply {
            hint = "API key"
            isSingleLine = true
            // A copied key is filled in, so pasting needs no keyboard.
            val clip = (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim()
            if (clip != null && Regex("^[0-9a-fA-F]{32}$").matches(clip)) setText(clip)
        }
        android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("SteamGridDB API Key")
            .setMessage("Sign in on steamgriddb.com, open Preferences › API, copy your key and paste it here.")
            .setView(field)
            .setPositiveButton("OK") { _, _ ->
                val key = field.text.toString().trim()
                if (key.isNotEmpty()) checkSgdbKey(key)
            }
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { goFullscreen(); xmb.requestFocus() }
            .show()
    }

    private fun checkSgdbKey(key: String) {
        xmb.showDialog("Checking the key...", emptyList()) {}
        loader.execute {
            val ok = Sgdb.check(key)
            runOnUiThread {
                xmb.closeDialog()
                when (ok) {
                    true -> {
                        prefs.sgdbKey = key
                        xmb.refresh()
                        xmb.showDialog("Signed in to SteamGridDB.\nMissing game art will be fetched from it.", listOf("OK")) { xmb.closeDialog() }
                        for (c in discLibraries.keys) lib(c).scan(prefs.folders(c))
                    }
                    false -> xmb.showDialog("SteamGridDB didn't accept that key.", listOf("OK")) { xmb.closeDialog() }
                    null -> xmb.showDialog("SteamGridDB can't be reached.", listOf("OK")) { xmb.closeDialog() }
                }
            }
        }
    }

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

    private fun deleteSave(game: Game, save: SaveInfo) {
        loader.execute {
            val ok = try {
                DocumentsContract.deleteDocument(contentResolver, save.folder)
            } catch (e: Exception) {
                false
            }
            runOnUiThread {
                if (ok) {
                    saveLibrary.forget(game)
                    xmb.showDialog("The saved data was deleted.", listOf("OK")) { xmb.closeDialog() }
                } else {
                    xmb.showDialog(
                        "The saved data could not be deleted.\nSelect the SAVEDATA folder again to allow changes.",
                        listOf("OK"),
                    ) { xmb.closeDialog() }
                }
            }
        }
    }

    /** The PSP waits a moment on a game before showing its backdrop and playing its music and icon movie. */
    override fun onGameFocus(game: Game?) {
        hoverGame = game
        handler.removeCallbacksAndMessages(hoverToken)
        stopPreview()
        xmb.showPics(null, null)
        if (game != null) startHover(game)
    }

    private fun startHover(game: Game) {
        handler.removeCallbacksAndMessages(hoverToken)
        val now = SystemClock.uptimeMillis()
        handler.postAtTime({
            loader.execute {
                val p1 = game.pic1?.let { BitmapFactory.decodeFile(it.path) }
                val p0 = game.pic0?.let { BitmapFactory.decodeFile(it.path) }
                runOnUiThread { if (hoverGame === game && tab == 0) xmb.showPics(p1, p0) }
            }
        }, hoverToken, now + 400)
        handler.postAtTime({ startPreview(game) }, hoverToken, now + 900)
    }

    private fun startPreview(game: Game) {
        loader.execute {
            val sound = if (!prefs.gameMusic || tracks.active) null
                else game.snd0?.readBytes() ?: game.musicMovie?.let { com.rudra.xmb.media.Psmf.music(it.readBytes()) }
            val movie = if (prefs.iconVideo) game.icon1?.readBytes() else null
            val music = if (prefs.gameMusic && !tracks.active) game.music else null
            val clipMovie = if (prefs.iconVideo) game.movie else null
            runOnUiThread {
                if (hoverGame !== game || launching || tab != 0) return@runOnUiThread
                if (sound != null) {
                    sfx.duckBgm(true)
                    snd0.play(sound)
                } else if (music != null) {
                    sfx.duckBgm(true)
                    clip.playMusic(music)
                }
                val surface = videoSurface
                if (clipMovie != null && isAnimatedPicture(clipMovie)) {
                    if (playAnimatedPicture(clipMovie) && hoverGame === game) {
                        videoPlaying = true
                        placeVideo()
                    }
                } else if (clipMovie != null && surface != null) {
                    // Its own player: the music above may be playing on the other one.
                    movieClip.playMovie(clipMovie, surface) { w, h ->
                        runOnUiThread {
                            if (hoverGame === game) {
                                videoAspect = if (w > 0 && h > 0) w.toFloat() / h else 0f
                                videoPlaying = true
                                placeVideo()
                            }
                        }
                    }
                }
                if (movie != null && surface != null) {
                    icon1.play(movie, surface) {
                        runOnUiThread {
                            if (hoverGame === game) {
                                videoAspect = 0f // ICON1 is made for the icon's own shape
                                videoPlaying = true
                                placeVideo()
                            }
                        }
                    }
                }
            }
        }
    }

    private val movieClip = ClipPlayer()

    /** Bumped whenever a movie stops or starts, so a fade that finishes late leaves the new one alone. */
    private var movieGen = 0

    /** Stops the movie; its last frame (and the blurred bars) fade out rather than vanish. */
    private fun stopVideo() {
        icon1.stop()
        movieClip.stop()
        videoPlaying = false
        handler.removeCallbacks(blurTick)
        (animIcon.drawable as? android.graphics.drawable.AnimatedImageDrawable)?.stop()
        val gen = ++movieGen
        fadeOut(video)
        fadeOut(movieBack)
        fadeOut(animIcon) { if (movieGen == gen) animIcon.setImageDrawable(null) }
    }

    /** Views fading out now: asked again, a fade carries on rather than starting over. */
    private val fadingViews = HashSet<View>()

    private fun fadeOut(v: View, then: (() -> Unit)? = null) {
        if (v.alpha == 0f) { v.animate().cancel(); fadingViews.remove(v); then?.invoke(); return }
        if (then == null && v in fadingViews) return
        v.animate().cancel()
        fadingViews += v
        v.animate().alpha(0f).setDuration(MOVIE_FADE_MS).withEndAction { fadingViews.remove(v); then?.invoke() }.start()
    }

    private fun show(v: View) {
        v.animate().cancel()
        fadingViews.remove(v)
        v.alpha = 1f
    }

    // ------------------------------------------------------------ the blurred bars beside a movie

    private var grab: Bitmap? = null
    private val backs = arrayOfNulls<Bitmap>(2)
    private var backTurn = 0
    private val backPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

    /** Refreshes [movieBack] from the playing movie a dozen times a second, while it shows. */
    private val blurTick = object : Runnable {
        override fun run() {
            if (!videoPlaying || movieBack.alpha == 0f) return
            blurFrame()
            handler.postDelayed(this, BLUR_FRAME_MS)
        }
    }

    /**
     * The movie's current frame, cropped to the icon's shape, shrunk to a few pixels and darkened: stretched
     * over the icon it is the same soft blur a still picture of another shape gets (see XmbView.tile).
     */
    private fun blurFrame() {
        val src: View = if (animIcon.drawable != null) animIcon else video
        if (src.width <= 0 || src.height <= 0) return
        val gw = 48
        val gh = (gw * src.height / src.width).coerceIn(4, 96)
        val g = grab?.takeIf { it.width == gw && it.height == gh }
            ?: Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888).also { grab?.recycle(); grab = it }
        try {
            if (src === video) {
                if (video.getBitmap(g) == null) return
            } else {
                g.eraseColor(0)
                val c = android.graphics.Canvas(g)
                c.scale(gw.toFloat() / src.width, gh.toFloat() / src.height)
                src.draw(c)
            }
        } catch (e: Exception) {
            return
        }
        // Crop the frame's middle to the icon's 144:80, as the still icons do.
        val box = 144f / 80f
        val crop = if (gw.toFloat() / gh > box) {
            val w = gh * box
            android.graphics.Rect(((gw - w) / 2).toInt(), 0, ((gw + w) / 2).toInt(), gh)
        } else {
            val h = gw / box
            android.graphics.Rect(0, ((gh - h) / 2).toInt(), gw, ((gh + h) / 2).toInt())
        }
        backTurn = 1 - backTurn
        val out = backs[backTurn] ?: Bitmap.createBitmap(24, 13, Bitmap.Config.ARGB_8888).also { backs[backTurn] = it }
        out.eraseColor(android.graphics.Color.BLACK)
        val c = android.graphics.Canvas(out)
        c.drawBitmap(g, crop, android.graphics.Rect(0, 0, out.width, out.height), backPaint)
        c.drawColor(0x66000000)
        movieBack.setImageBitmap(out)
    }

    private fun isAnimatedPicture(f: java.io.File) = f.extension.lowercase() in setOf("webp", "gif", "png", "apng")

    private fun playAnimatedPicture(f: java.io.File): Boolean = try {
        movieGen++
        animIcon.animate().cancel()
        fadingViews.remove(animIcon)
        val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(f))
        animIcon.setImageDrawable(d)
        (d as? android.graphics.drawable.AnimatedImageDrawable)?.apply { repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE; start() }
        true
    } catch (e: Exception) {
        false
    }

    private fun stopPreview() {
        snd0.stop()
        clip.stop()
        sfx.duckBgm(false)
        stopVideo()
    }

    override fun onIconRect(rect: RectF?, still: Boolean) {
        if (still) {
            iconRect = rect
            unfollow()
            placeVideo()
            wasStill = true
            return
        }
        // The box is moving away (or something covers it): the movie fades out once, carried along with it.
        if (wasStill || iconRect != null) { iconRect = null; placeVideo() }
        wasStill = false
        if (rect != null) follow(rect)
    }

    /** The box was resting (the movie may be showing) when last told. */
    private var wasStill = false

    /** Where the box was while the movie played, and where each of its views sat then. */
    private var stillRect: RectF? = null
    private val bases = HashMap<View, android.graphics.PointF>()

    /** Moves and scales the movie's views with the box, now at [rect]. */
    private fun follow(rect: RectF) {
        val s0 = stillRect ?: return
        if (s0.width() <= 0f) return
        val k = rect.width() / s0.width()
        for (v in listOf(video, animIcon, movieBack)) {
            val b = bases[v] ?: continue
            v.pivotX = 0f; v.pivotY = 0f
            v.scaleX = k; v.scaleY = k
            v.translationX = rect.left + (b.x - s0.left) * k
            v.translationY = rect.top + (b.y - s0.top) * k
        }
    }

    private fun unfollow() {
        for (v in listOf(video, animIcon, movieBack)) { v.scaleX = 1f; v.scaleY = 1f }
    }

    /** The playing movie's width / height; 0 when it already has the icon's shape. */
    private var videoAspect = 0f

    /** Notes where everything sits while the box rests, for [follow] to carry it from. */
    private fun noteBases() {
        stillRect = iconRect
        for (v in listOf(video, animIcon, movieBack)) bases[v] = android.graphics.PointF(v.translationX, v.translationY)
    }

    private fun placeVideo() {
        placeVideoViews()
        if (iconRect != null) noteBases()
    }

    private fun placeVideoViews() {
        val r0 = iconRect
        // The movie plays on one of the two: a picture that moves, or a video.
        val v: View = if (animIcon.drawable != null) animIcon else video
        val other: View = if (v === video) animIcon else video
        if (r0 == null || !videoPlaying) {
            fadeOut(v)
            fadeOut(movieBack)
            handler.removeCallbacks(blurTick)
            return
        }
        other.animate().cancel()
        fadingViews.remove(other)
        other.alpha = 0f
        // A movie of another shape is shown whole, centred in the icon, not stretched or cropped.
        val aspect = if (v === video) videoAspect else animIcon.drawable?.let { d ->
            if (d.intrinsicWidth > 0 && d.intrinsicHeight > 0) d.intrinsicWidth.toFloat() / d.intrinsicHeight else 0f
        } ?: 0f
        var r: RectF = r0
        val box = r0.width() / r0.height()
        val fills = aspect <= 0f || kotlin.math.abs(aspect / box - 1f) < 0.02f
        if (!fills) {
            val videoAspect = aspect
            r = if (videoAspect > box) {
                val h = r0.width() / videoAspect
                RectF(r0.left, r0.centerY() - h / 2, r0.right, r0.centerY() + h / 2)
            } else {
                val w = r0.height() * videoAspect
                RectF(r0.centerX() - w / 2, r0.top, r0.centerX() + w / 2, r0.bottom)
            }
        }
        val lp = v.layoutParams
        if (lp.width != r.width().toInt() || lp.height != r.height().toInt()) {
            lp.width = r.width().toInt(); lp.height = r.height().toInt()
            v.layoutParams = lp
        }
        v.translationX = r.left
        v.translationY = r.top
        show(v)
        if (fills) {
            fadeOut(movieBack)
            handler.removeCallbacks(blurTick)
        } else {
            val bp = movieBack.layoutParams
            if (bp.width != r0.width().toInt() || bp.height != r0.height().toInt()) {
                bp.width = r0.width().toInt(); bp.height = r0.height().toInt()
                movieBack.layoutParams = bp
            }
            movieBack.translationX = r0.left
            movieBack.translationY = r0.top
            // The first blurred frame is taken once the movie has been laid out at its new size.
            if (movieBack.alpha == 0f || movieBack.drawable == null) movieBack.setImageDrawable(null)
            show(movieBack)
            handler.removeCallbacks(blurTick)
            handler.postDelayed(blurTick, 50)
        }
    }

    companion object {
        private const val MOVIE_FADE_MS = 200L
        /** How often the blurred bars beside a movie follow it. */
        private const val BLUR_FRAME_MS = 80L
        private const val REQ_FOLDER = 1
        private const val REQ_SAVES = 2
        private const val REQ_ASSETS = 3
        private const val REQ_MEDIA = 4
        private const val REQ_MUSIC = 5
        private const val REQ_SOUND = 6
        private const val REQ_BACKGROUND = 7
        private const val REQ_FONT = 31
        private const val REQ_READ_MEDIA = 40
        private val WAVE_STYLES = listOf("original" to "Original", "classic" to "Waves Classic", "modern" to "Waves Modern")

        // Measured from a real PSP: after the boot veil lifts, the clock appears, then the menu.
        private const val CLOCK_AFTER_BOOT_MS = 0L
        private val MENU_AFTER_BOOT_MS = (350L * WaveShader.BOOT_PACE).toLong()
        /** Black held before the power-on sequence begins. */
        private const val BOOT_HOLD_MS = 600L
        private const val BUBBLES_AFTER_START_MS = 6000L

        /** Resuming this soon after starting a game may be PPSSPP handing over, not the user coming back. */
        private const val LAUNCH_SETTLE_MS = 15_000L
        /** ...unless this stays the screen in front for this long. */
        private const val BACK_FROM_LAUNCH_MS = 1_500L

        /** How long the screen stays black once PPSSPP shows; 0 turns it off. */
        private val CURTAIN_CHOICES = listOf(0, 1000, 2000, 3000, 4000, 5000, 6000)
    }
}
