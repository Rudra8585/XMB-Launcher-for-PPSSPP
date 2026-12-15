package com.rudra.xmb

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import android.net.Uri
import android.os.Build
import java.util.Calendar

class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("xmb", Context.MODE_PRIVATE)

    private fun bool(key: String, def: Boolean) = sp.getBoolean(key, def)
    private fun setBool(key: String, v: Boolean) = sp.edit().putBoolean(key, v).apply()

    /** Sound Settings › Volume, each 0..1 (1 is the loudness the app always had). */
    var bgmVolume: Float
        get() = sp.getFloat("bgmVolume", 1f)
        set(v) = sp.edit().putFloat("bgmVolume", v).apply()
    var gameMusicVolume: Float
        get() = sp.getFloat("gameMusicVolume", 1f)
        set(v) = sp.edit().putFloat("gameMusicVolume", v).apply()
    var sfxVolume: Float
        get() = sp.getFloat("sfxVolume", 1f)
        set(v) = sp.edit().putFloat("sfxVolume", v).apply()

    /** Folders scanned for games. The first version kept a single folder under "folder". */
    var gameFolders: List<Uri>
        get() = sp.getString("folders", null)?.split('\n')?.filter { it.isNotEmpty() }?.map(Uri::parse)
            ?: listOfNotNull(sp.getString("folder", null)?.let(Uri::parse))
        set(v) = sp.edit().putString("folders", v.joinToString("\n")).remove("folder").apply()
    /** Folders scanned for [c]'s games; PSP keeps the original setting. */
    fun folders(c: Console): List<Uri> = if (c == Console.PSP) gameFolders
        else sp.getString("folders_${c.key}", "")!!.split('\n').filter { it.isNotEmpty() }.map(Uri::parse)
    fun setFolders(c: Console, v: List<Uri>) {
        if (c == Console.PSP) gameFolders = v
        else sp.edit().putString("folders_${c.key}", v.joinToString("\n")).apply()
    }
    /** The emulator app picked for [c] (not PSP, which has [emulator]); null = the first known one installed. */
    fun emulatorFor(c: Console): String? = sp.getString("emu_${c.key}", null)
        // The PSP's choice from before every console had its own: PPSSPP or PPSSPP Gold.
        ?: if (c == Console.PSP) when (sp.getString("emulator", "auto")) {
            "free" -> Ppsspp.FREE
            "gold" -> Ppsspp.GOLD
            else -> null
        } else null
    /** Whether the app was set up before (a game folder chosen), from before the menu started empty. */
    private fun usedBefore() = sp.all.keys.any { it == "folders" || it.startsWith("folders_") || it == "apps" }
    fun setEmulatorFor(c: Console, pkg: String) = sp.edit().putString("emu_${c.key}", pkg).apply()
    /**
     * The consoles in the Game menu, in their order there. A new install starts with none (only Add
     * Console); one updated from a version that showed a set of consoles by default keeps that set.
     */
    var consoles: List<Console>
        get() = sp.getString("consoles", null)?.split('\n')?.mapNotNull { Console.of(it) }?.distinct()
            ?: if (usedBefore()) Console.DEFAULT else emptyList()
        set(v) = sp.edit().putString("consoles", v.joinToString("\n") { it.key }).apply()
    /** The order the player gave [c]'s games, by [Game.id]; games not in it follow by name. */
    fun gameOrder(c: Console): List<String> = sp.getString("order_${c.key}", "")!!.split('\n').filter { it.isNotEmpty() }
    fun setGameOrder(c: Console, ids: List<String>) = sp.edit().putString("order_${c.key}", ids.joinToString("\n")).apply()
    /** Up to three letters shown on [c]'s game boot screen, as the PSP shows "PSP"; none by default. */
    fun launchWord(c: Console): String = sp.getString("word_${c.key}", "")!!
    fun setLaunchWord(c: Console, w: String) = sp.edit().putString("word_${c.key}", w).apply()
    /** The games the player hid from [c]'s list (△ › Hide Game), by [Game.id]. */
    fun hiddenGames(c: Console): Set<String> = sp.getStringSet("hidden_${c.key}", null)?.toSet() ?: emptySet()
    fun setHiddenGames(c: Console, ids: Set<String>) = sp.edit().putStringSet("hidden_${c.key}", ids).apply()
    /** The emulator chosen for one game, overriding its console's; null = the console's. */
    fun gameEmulator(id: String): String? = sp.getString("emu_game_$id", null)
    fun setGameEmulator(id: String, key: String?) = sp.edit().putString("emu_game_$id", key).apply()
    /** The colour picked for the "Custom" theme (RGB). */
    var customColor: Int
        get() = sp.getInt("customColor", 0x2F7FD8)
        set(v) = sp.edit().putInt("customColor", v).apply()
    /** A picture or GIF of the user's own behind the menu instead of the waves. */
    var customBackground: Boolean
        get() = bool("customBackground", false)
        set(v) = setBool("customBackground", v)
    /** The user's own SteamGridDB API key, for game artwork; null until they add one. */
    var sgdbKey: String?
        get() = sp.getString("sgdbKey", null)?.ifBlank { null }
        set(v) = sp.edit().putString("sgdbKey", v).apply()
    /** The player's own ScreenScraper account (they type it in the app); null until they sign in. */
    var ssUser: String?
        get() = sp.getString("ssUser", null)?.ifBlank { null }
        set(v) = sp.edit().putString("ssUser", v).apply()
    var ssPassword: String?
        get() = sp.getString("ssPassword", null)
        set(v) = sp.edit().putString("ssPassword", v).apply()
    /** Settings › Screen Scraper › What to Download: which kinds of media are fetched for games. */
    var artIcons: Boolean
        get() = bool("artIcons", true)
        set(v) = setBool("artIcons", v)
    var artBackdrops: Boolean
        get() = bool("artBackdrops", true)
        set(v) = setBool("artBackdrops", v)
    var artMovies: Boolean
        get() = bool("artMovies", true)
        set(v) = setBool("artMovies", v)
    var artMusic: Boolean
        get() = bool("artMusic", true)
        set(v) = setBool("artMusic", v)
    fun wantsArt(kind: String) = when (kind) {
        DiscLibrary.ICON -> artIcons
        DiscLibrary.BACKDROP -> artBackdrops
        DiscLibrary.MOVIE -> artMovies
        DiscLibrary.MUSIC -> artMusic
        else -> true
    }
    fun screenScraper(): ScreenScraper.Settings? {
        if (!ScreenScraper.available) return null
        val user = ssUser ?: return null
        return ScreenScraper.Settings(ScreenScraper.Login(user, ssPassword.orEmpty()), artMovies, artMusic)
    }
    /** The player's own TheGamesDB API key; null until they enter one. */
    var tgdbKey: String?
        get() = sp.getString("tgdbKey", null)?.ifBlank { null }
        set(v) = sp.edit().putString("tgdbKey", v).apply()
    /** The Client ID and Secret of the player's own Twitch application, for IGDB. */
    var igdbId: String?
        get() = sp.getString("igdbId", null)?.ifBlank { null }
        set(v) = sp.edit().putString("igdbId", v).apply()
    var igdbSecret: String?
        get() = sp.getString("igdbSecret", null)?.ifBlank { null }
        set(v) = sp.edit().putString("igdbSecret", v).apply()
    /** libretro's free thumbnails, used for pictures nothing else had. */
    /** Whether PSP games use downloaded HD icons and backdrops instead of their discs' own; off at first. */
    var pspHdArt: Boolean
        get() = bool("pspHdArt", false)
        set(v) = setBool("pspHdArt", v)
    /** Whether PSP games' small icons and backdrops are enlarged on the phone (Real-ESRGAN); on at first. */
    var pspUpscale: Boolean
        get() = bool("pspUpscale", true)
        set(v) = setBool("pspUpscale", v)
    var libretroArt: Boolean
        get() = bool("libretroArt", true)
        set(v) = setBool("libretroArt", v)
    /** A folder of the user's own game music, matched to games by name. */
    var musicFolder: Uri?
        get() = sp.getString("musicFolder", null)?.let(Uri::parse)
        set(v) = sp.edit().putString("musicFolder", v?.toString()).apply()
    var saveFolder: Uri?
        get() = sp.getString("saveFolder", null)?.let(Uri::parse)
        set(v) = sp.edit().putString("saveFolder", v?.toString()).apply()
    /** Milliseconds the screen stays black while an emulator loads a game; 0 = off. */
    var curtainMs: Int
        get() = sp.getInt("curtainMs", 3000)
        set(v) = sp.edit().putInt("curtainMs", v).apply()
    /**
     * PPSSPP was left running with a game. While it runs it ignores any new game it is sent and goes
     * back to the old one, and apps can't close it; so the next launch asks the user to close it first.
     */
    var ppssppOpen: Boolean
        get() = bool("ppssppOpen", false)
        set(v) = setBool("ppssppOpen", v)
    /** Asked once, at the first game launch, for the permission the black screen needs. */
    var curtainAsked: Boolean
        get() = bool("curtainAsked", false)
        set(v) = setBool("curtainAsked", v)
    /** "package/activity" of the home app Settings › Open Home App starts. */
    var otherHome: String?
        get() = sp.getString("otherHome", null)
        set(v) = sp.edit().putString("otherHome", v).apply()
    /** Use the imported font, icons and sounds (true) or the built-in ones (false). */
    var useImported: Boolean
        get() = bool("useImported", true)
        // Written at once: the app restarts right after this changes, before a background write lands.
        set(v) { sp.edit().putBoolean("useImported", v).commit() }
    /** Packages of the Android apps listed under Game › Android Apps, in the order they were added. */
    var apps: List<String>
        get() = sp.getString("apps", "")!!.split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("apps", v.joinToString("\n")).apply()
    /** Packages on the Favorite Apps tab, in the order they were added. */
    /** Text between the power-on lines; null = never set (an icon pack's boot.txt), "" = none. */
    var bootMessage: String?
        get() = sp.getString("bootMessage", null)
        set(v) = sp.edit().putString("bootMessage", v).apply()
    /** Vibrant Mode: richer colours for screens that look washed out. */
    var vibrant: Boolean
        get() = bool("vibrant", false)
        set(v) = setBool("vibrant", v)
    /** 16:9 Screen: the app uses a 16:9 area in the middle of a wider (or taller) screen. */
    var screen169: Boolean
        get() = bool("screen169", false)
        set(v) = setBool("screen169", v)
    /** Performance Mode: lighter drawing for low-end phones (see MainActivity.applyPerformance). */
    var perfMode: Boolean
        get() = bool("perfMode", false)
        set(v) = setBool("perfMode", v)
    /** Names the player gave games, by [Game.id]; the files keep theirs. */
    var gameNames: Map<String, String>
        get() = try {
            val o = org.json.JSONObject(sp.getString("gameNames", "{}")!!)
            o.keys().asSequence().associateWith { o.getString(it) }
        } catch (e: Exception) { emptyMap() }
        set(v) = sp.edit().putString("gameNames", org.json.JSONObject(v).toString()).apply()
    var favApps: List<String>
        get() = sp.getString("favApps", "")!!.split('\n').filter { it.isNotEmpty() }
        set(v) = sp.edit().putString("favApps", v.joinToString("\n")).apply()
    /** The first-run note about importing your own assets has been shown. */
    var packOffered: Boolean
        get() = bool("packOffered", false)
        set(v) = setBool("packOffered", v)
    /**
     * The waves' colours. A new install starts with the classic PSP blue; one updated from a version
     * that started with the monthly colours keeps those. Written on first read, so it stays put.
     */
    var theme: String
        get() = sp.getString("theme", null) ?: (if (usedBefore()) "original" else "Blue").also { theme = it }
        set(v) = sp.edit().putString("theme", v).apply()
    var sfx: Boolean
        get() = bool("sfx", true)
        set(v) = setBool("sfx", v)
    var gameMusic: Boolean
        get() = bool("gameMusic", true)
        set(v) = setBool("gameMusic", v)
    var iconVideo: Boolean
        get() = bool("iconVideo", true)
        set(v) = setBool("iconVideo", v)
    var bgm: Boolean
        get() = bool("bgm", false)
        set(v) = setBool("bgm", v)
    /** Theme Settings › Wave Style: the PSP's classic two bands, or the modern ribbons (the default). */
    var classicWaves: Boolean
        get() = bool("classicWaves", false)
        set(v) = setBool("classicWaves", v)
    /** System Settings › Check for Updates at Start: looks for a newer release once a day. */
    var updateAtStart: Boolean
        get() = bool("updateAtStart", true)
        set(v) = setBool("updateAtStart", v)
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) = sp.edit().putLong("lastUpdateCheck", v).apply()
    /** Saved Data Utility shows at the top of the Game menu (off by default). */
    var savedDataUtility: Boolean
        get() = bool("savedDataUtility", false)
        set(v) = setBool("savedDataUtility", v)
    var bootAnim: Boolean
        get() = bool("bootAnim", true)
        set(v) = setBool("bootAnim", v)
    var launchAnim: Boolean
        get() = bool("launchAnim", true)
        set(v) = setBool("launchAnim", v)
    var clock24: Boolean
        get() = bool("clock24", true)
        set(v) = setBool("clock24", v)
}

/** XMB sound effects: imported ones from the [AssetPack], otherwise the built-in sounds. */
class Sfx(private val ctx: Context, private val pack: AssetPack, private val prefs: Prefs) {
    // Confirm and back reuse the "up" and "down" sounds, as on the PSP.
    enum class Id(val file: String) {
        UP("up"), DOWN("down"), OK("up"), CANCEL("down"), NOTICE("notice"), NOTICE_BACK("notice_back"),
        LAUNCH("launch"), BOOT("boot"),
        /** Sliding between the XMB and the bubble tabs. */
        SLIDE("slide"),
        /** The bubble tabs' own cursor and open sounds. */
        BUBBLE_UP("bubble_up"), BUBBLE_DOWN("bubble_down"), BUBBLE_OPEN("bubble_open"),
    }

    private val pool = SoundPool.Builder().setMaxStreams(4).setAudioAttributes(
        AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    ).build()
    private val ids = HashMap<Id, Int>()
    private val ready = HashSet<Int>()
    private val pending = HashSet<Int>() // asked to play before loading finished
    private var bgmPlayer: MediaPlayer? = null

    init {
        pool.setOnLoadCompleteListener { _, sample, status ->
            if (status != 0) return@setOnLoadCompleteListener
            ready += sample
            if (pending.remove(sample)) { val v = prefs.sfxVolume; pool.play(sample, v, v, 1, 0, 1f) }
        }
        // Ids that share a file (confirm and cursor-up both use "up") share one loaded sample.
        val loaded = HashMap<String, Int>()
        for (id in Id.values()) {
            val file = pack.sound(id.file)
            if (file != null) {
                ids[id] = loaded.getOrPut(file.path) { pool.load(file.path, 1) }
            } else {
                val res = pack.defaultSound(id.file) ?: continue
                ids[id] = loaded.getOrPut("res:$res") { pool.load(ctx, res, 1) }
            }
        }
    }

    fun has(id: Id) = id in ids

    /** Sounds that are part of an animation play even with menu sounds off. */
    fun play(id: Id, force: Boolean = false) {
        if (!prefs.sfx && !force) return
        val sample = ids[id] ?: return
        if (sample in ready) {
            val v = prefs.sfxVolume
            val stream = pool.play(sample, v, v, 1, 0, 1f)
            if (id == Id.BOOT) bootStream = stream
        } else pending += sample
    }

    private var bootStream = 0
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** How long the power-on sound lasts, in milliseconds (a guess if it can't be read). */
    private fun bootLengthMs(): Long = try {
        val r = android.media.MediaMetadataRetriever()
        val file = pack.sound("boot")
        if (file != null) r.setDataSource(file.path)
        else ctx.resources.openRawResourceFd(pack.defaultSound("boot") ?: 0).use { fd -> r.setDataSource(fd.fileDescriptor, fd.startOffset, fd.length) }
        val ms = r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
        r.release()
        ms ?: 3000L
    } catch (e: Exception) { 3000L }

    /**
     * Starts the background music as the power-on sound ends: the music rises from silence while the
     * end of the power-on sound fades away under it.
     */
    fun bgmAfterBoot() {
        val fade = 1800L
        val startAt = (bootLengthMs() - fade / 2).coerceAtLeast(300L)
        main.postDelayed({
            setBgm(true, startVolume = 0f)
            val begun = android.os.SystemClock.uptimeMillis()
            val step = object : Runnable {
                override fun run() {
                    val f = ((android.os.SystemClock.uptimeMillis() - begun) / fade.toFloat()).coerceIn(0f, 1f)
                    bgmPlayer?.setVolume(bgmLevel * f, bgmLevel * f)
                    if (bootStream != 0) pool.setVolume(bootStream, (1f - f) * prefs.sfxVolume, (1f - f) * prefs.sfxVolume)
                    if (f < 1f) main.postDelayed(this, 40) else bootStream = 0
                }
            }
            main.post(step)
        }, startAt)
    }

    private val bgmLevel get() = BGM_VOLUME * prefs.bgmVolume
    private var ducked = false

    /** After the Volume sliders move. */
    fun applyBgmVolume() { if (!ducked) bgmPlayer?.setVolume(bgmLevel, bgmLevel) }

    fun setBgm(on: Boolean, startVolume: Float = bgmLevel) {
        val music = pack.sound("bgm")
        if (on && bgmPlayer == null && music != null) {
            bgmPlayer = MediaPlayer().apply {
                setDataSource(music.path)
                isLooping = true
                setVolume(startVolume, startVolume)
                prepare()
                start()
            }
        } else if (!on) {
            bgmPlayer?.release(); bgmPlayer = null
        }
    }

    /** Lowers the background music while a game's SND0 plays. */
    fun duckBgm(duck: Boolean) {
        ducked = duck
        val v = if (duck) 0f else bgmLevel
        bgmPlayer?.setVolume(v, v)
    }

    fun pauseBgm() = bgmPlayer?.pause()
    fun resumeBgm() = bgmPlayer?.start()

    fun release() {
        main.removeCallbacksAndMessages(null)
        pool.release(); bgmPlayer?.release(); bgmPlayer = null
    }

    private companion object { const val BGM_VOLUME = 0.5f }
}

/** Wave background palettes: top-left, middle and bottom-right of the diagonal gradient. */
object Themes {
    class Palette(val name: String, val c0: Int, val c1: Int, val c2: Int)

    private fun shade(base: Int, f: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun tint(base: Int, t: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) + (255 - ((base shr s) and 0xFF)) * t).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun monthly(name: String, base: Int) = Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f))

    // The PSP's "Original" theme changes color every month.
    val months = listOf(
        monthly("January", 0xC4C4C8), monthly("February", 0xD8B81E), monthly("March", 0x6DBB18),
        monthly("April", 0xE6728A), monthly("May", 0x1E9C2A), monthly("June", 0x9A61C8),
        monthly("July", 0x00ACB4), monthly("August", 0x0F63D5), monthly("September", 0x7A3FB3),
        monthly("October", 0xD49416), monthly("November", 0x8D5A2B), monthly("December", 0xC82121),
    )

    // Sampled from the wave reference videos.
    val fixed = listOf(
        Palette("Blue", 0x0207B5, 0x0C85F3, 0x3EF0FB),
        Palette("Baby Blue", 0x39DAFA, 0x76F6FD, 0xB3FFFD),
        Palette("Lime Green", 0x40C805, 0x86E812, 0xBCFF4D),
        Palette("Violet", 0x260060, 0x3F00AA, 0xB900F6),
        Palette("White", 0xB8B6C4, 0xD6DEE8, 0xF4FAFE),
    )

    /** The colour of the "Custom" theme, set from Theme Settings › Custom Colour. */
    @Volatile var customBase = 0x2F7FD8

    fun custom(base: Int) = Palette("custom", shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f))

    val choices: List<Pair<String, String>> get() =
        listOf("original" to "Original") + fixed.map { it.name to it.name } + months.map { it.name to it.name } + ("custom" to "Custom Colour")

    /** [p] with its colours made richer (more saturated, a touch deeper), for Vibrant Mode. */
    fun vivid(p: Palette): Palette {
        fun boost(c: Int): Int {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c or 0xFF000000.toInt(), hsv)
            hsv[1] = (hsv[1] * 1.55f + 0.06f).coerceAtMost(1f)
            hsv[2] = (hsv[2] * 0.94f).coerceAtMost(1f)
            return android.graphics.Color.HSVToColor(hsv) and 0xFFFFFF
        }
        return Palette(p.name, boost(p.c0), boost(p.c1), boost(p.c2))
    }

    fun current(key: String): Palette {
        if (key == "original") return months[Calendar.getInstance().get(Calendar.MONTH)]
        if (key == "custom") return custom(customBase)
        return (fixed + months).firstOrNull { it.name == key } ?: months[Calendar.getInstance().get(Calendar.MONTH)]
    }

    /** The colour square the PSP shows beside a theme. */
    fun swatch(key: String): Int = 0xFF000000.toInt() or current(key).c1

    fun label(key: String) = choices.firstOrNull { it.first == key }?.second ?: "Original"
}

/** Starts PSP games in PPSSPP, one of the PSP's emulators (see [Emulators]). */
object Ppsspp {
    const val FREE = "org.ppsspp.ppsspp"
    const val GOLD = "org.ppsspp.ppssppgold"
    private const val ACTIVITY = "org.ppsspp.ppsspp.PpssppActivity"

    fun installed(ctx: Context): List<String> = listOf(GOLD, FREE).filter { pkg ->
        try {
            if (Build.VERSION.SDK_INT >= 33) ctx.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            else @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(pkg, 0)
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }

    /** Force-stopped (from Settings or a game overlay) and not started since: certainly not running. */
    fun isStopped(ctx: Context, pkg: String): Boolean = try {
        ctx.packageManager.getApplicationInfo(pkg, 0).flags and android.content.pm.ApplicationInfo.FLAG_STOPPED != 0
    } catch (e: Exception) {
        false
    }

    fun launch(ctx: Context, pkg: String, game: Uri): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(game, "application/octet-stream")
            setClassName(pkg, ACTIVITY)
            // No window animation: the game boot ends in black and PPSSPP starts in black.
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        return try {
            ctx.startActivity(intent); true
        } catch (e: ActivityNotFoundException) {
            // Older builds: let PPSSPP's own launcher activity take the intent.
            try {
                ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(game, "application/octet-stream")
                    setPackage(pkg)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }); true
            } catch (e2: Exception) {
                false
            }
        } catch (e: SecurityException) {
            false
        }
    }

}
