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
    /** The app (or "web:" page) chosen for YouTube, WhatsApp or Game Streaming (AppPicks). */
    fun pick(kind: String): String? = sp.getString("pick_$kind", null)
    fun setPick(kind: String, v: String) = sp.edit().putString("pick_$kind", v).apply()
    /** Game › Game Streaming is shown (System Settings can hide it). */
    var gameStreaming: Boolean
        get() = bool("gameStreaming", true)
        set(v) = setBool("gameStreaming", v)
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
    /**
     * Theme Settings › Wave Style: "modern" (the default), "classic" (the PSP's waves) or "original"
     * (the PSP's soft layered background). Earlier versions kept only whether Classic was on.
     */
    var waveStyle: String
        get() = sp.getString("waveStyle", null) ?: if (bool("classicWaves", false)) "classic" else "modern"
        set(v) = sp.edit().putString("waveStyle", v).apply()
    /** Theme Settings › Font: the key of one of [Fonts]. */
    var font: String
        get() = sp.getString("font", null) ?: Fonts.DEFAULT
        set(v) = sp.edit().putString("font", v).apply()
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

    /** The first-run tour has been seen (finished or skipped). */
    var tutorialDone: Boolean
        get() = bool("tutorialDone", false)
        set(v) = setBool("tutorialDone", v)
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
            pool.play(sample, v, v, 1, 0, 1f)
        } else pending += sample
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    // ---- background music

    private var bgmReady = false // the player has read its file
    private var held = false     // something else has the sound (another app, the player's own music, a video)
    private var ducked = false   // a game's own music is playing
    private var gain = 1f        // where its fade is, 0..1
    private var leaving = false  // fading out for a game
    private val bgmLevel get() = BGM_VOLUME * prefs.bgmVolume

    /** Sets the music's loudness; also after the Volume sliders move. */
    fun applyBgmVolume() {
        val v = if (ducked) 0f else bgmLevel * gain
        bgmPlayer?.setVolume(v, v)
    }

    private var fader: Runnable? = null

    private fun fadeBgm(to: Float, ms: Long, then: () -> Unit = {}) {
        fader?.let { main.removeCallbacks(it) }
        val from = gain
        val begun = android.os.SystemClock.uptimeMillis()
        fader = object : Runnable {
            override fun run() {
                val f = ((android.os.SystemClock.uptimeMillis() - begun) / ms.toFloat()).coerceIn(0f, 1f)
                gain = from + (to - from) * f
                applyBgmVolume()
                if (f < 1f) main.postDelayed(this, 20) else { fader = null; then() }
            }
        }.also { it.run() }
    }

    /** The background music rises out of silence a second into the power-on sequence. */
    fun bgmInBoot() {
        main.postDelayed({ if (prefs.bgm) setBgm(true, BOOT_FADE_MS) }, BOOT_DELAY_MS)
    }

    fun setBgm(on: Boolean, fadeMs: Long = FADE_IN_MS) {
        val music = pack.sound("bgm")
        if (on && bgmPlayer == null && music != null) {
            gain = 0f
            leaving = false
            bgmReady = false
            bgmPlayer = MediaPlayer().apply {
                setDataSource(music.path)
                isLooping = true
                // Read in the background: the power-on sequence is moving meanwhile.
                setOnPreparedListener { p ->
                    if (p !== bgmPlayer) return@setOnPreparedListener
                    bgmReady = true
                    applyBgmVolume()
                    if (!held && !leaving) { p.start(); fadeBgm(1f, fadeMs) }
                }
                prepareAsync()
            }
        } else if (!on) {
            fader?.let { main.removeCallbacks(it) }
            fader = null
            bgmPlayer?.release(); bgmPlayer = null
            bgmReady = false
        }
    }

    /** Lowers the background music while a game's SND0 plays. */
    fun duckBgm(duck: Boolean) {
        ducked = duck
        applyBgmVolume()
    }

    /** A game is starting: the music fades away. [resumeBgm] brings it back. */
    fun fadeOutBgm() {
        if (ducked) gain = 0f // silent already, under the game's own music: it stays so
        leaving = true
        fadeBgm(0f, LAUNCH_FADE_MS) { if (bgmReady) bgmPlayer?.pause() }
    }

    fun pauseBgm() {
        held = true
        if (leaving && fader != null) return // the fade for a game ends in a pause of its own
        if (bgmReady) bgmPlayer?.pause()
    }

    fun resumeBgm() {
        held = false
        leaving = false
        if (!bgmReady) return
        bgmPlayer?.start()
        if (gain < 1f) fadeBgm(1f, FADE_IN_MS)
    }

    fun release() {
        main.removeCallbacksAndMessages(null)
        pool.release(); bgmPlayer?.release(); bgmPlayer = null
    }

    private companion object {
        const val BGM_VOLUME = 0.5f
        const val BOOT_DELAY_MS = 1000L
        const val BOOT_FADE_MS = 1800L
        const val FADE_IN_MS = 1000L
        const val LAUNCH_FADE_MS = 1000L
    }
}

/** Wave background palettes: top-left, middle and bottom-right of the diagonal gradient. */
object Themes {
    /**
     * A theme colour. [c0]..[c2] are the Waves Modern gradient, dark to light. [k] is the PSP's own
     * backdrop for it (Classic and Original): first its corners (top left, top right, bottom left and
     * bottom middle, for its swatch), then the six colours the backdrop is made from: left and right
     * at the top, the middle and the bottom of the screen (see WaveShader's pspBack). [o] is its Original
     * background: its backdrop at the left and right, at the top, the middle and the bottom; then how much
     * the upper and the lower wave's sheet each add to it, and the softer light both gain further under their edges (128 a
     * channel is none).
     */
    class Palette(val name: String, val c0: Int, val c1: Int, val c2: Int, val k: IntArray, val o: IntArray = originalOf(k),
                  /** Its Waves Classic backdrop (ClassicWaves.GRID): nine colours, red, green and blue. */
                  val g: FloatArray = ClassicWaves.gridOf(k))

    private fun shade(base: Int, f: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) * f).toInt().coerceIn(0, 255)
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun tint(base: Int, t: Float): Int {
        fun ch(s: Int) = (((base shr s) and 0xFF) + (255 - ((base shr s) and 0xFF)) * t).toInt()
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun mid(a: Int, b: Int): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) + ((b shr s) and 0xFF)) / 2
        return (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A PSP colour from its measured backdrop; the modern gradient is made from its main colour. */
    private fun psp(name: String, vararg k: Int): Palette {
        val base = mid(k[0], k[1])
        return Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f), k, ORIGINAL[name] ?: originalOf(k),
            ClassicWaves.GRID[name] ?: ClassicWaves.gridOf(k))
    }

    /** An Original background for a colour the PSP doesn't have: its backdrop, with sheets a little lighter. */
    fun originalOf(k: IntArray) = intArrayOf(k[4], k[5], k[6], k[7], k[8], k[9], 0x989898, 0x8C8C8C, 0x949494)

    /**
     * The PSP's Original background for each colour (system software 6.61 in PPSSPP), fitted to its screen
     * colour by colour (see [Palette.o]).
     */
    private val ORIGINAL = mapOf(
        "Pink" to intArrayOf(0xF86078, 0xF599B6, 0xFD6E92, 0xFFA2C0, 0xFE90AF, 0xFEA9C6, 0x81A592, 0x808582, 0x80978D),
        "Hot Pink" to intArrayOf(0xFF1B3C, 0xF954A6, 0xFE2868, 0xFF59AF, 0xFF4891, 0xFE60BC, 0x7FAF90, 0x809488, 0x81AB90),
        "Crimson" to intArrayOf(0xB6000D, 0xFF0A79, 0xDB002D, 0xFF007C, 0xFF003B, 0xFF0081, 0x83C1AE, 0x849D94, 0x79C3AF),
        "Magenta" to intArrayOf(0xDD38AE, 0xA92586, 0xE03BB3, 0xC12796, 0xD338B2, 0xDB2899, 0x9CA199, 0x8E948F, 0x7FA99F),
        "Plum" to intArrayOf(0xB6008A, 0x630D48, 0xC5068C, 0x850073, 0xBF0C98, 0xAF036C, 0x9EA098, 0x989E98, 0x92AAA0),
        "Wine" to intArrayOf(0x870050, 0x3D0E21, 0xA00867, 0x61002F, 0xB32089, 0x8C0A46, 0xB2A8AC, 0x8E8B8B, 0xA4A0A1),
        "Lavender" to intArrayOf(0xADA5DE, 0xBEAFD5, 0xA2A1D8, 0xAB9ED5, 0x9A98D5, 0xA9A0DA, 0x8C8C8E, 0x959295, 0x9D9985),
        "Periwinkle" to intArrayOf(0x6C6AB8, 0x8A75C5, 0x5E5EA8, 0x7A71CE, 0x4C47A0, 0x6F6CC0, 0x949293, 0x9F9B9F, 0xA6A395),
        "Indigo" to intArrayOf(0x514293, 0x7A67B9, 0x3D3D87, 0x5D55BA, 0x414484, 0x5F5CB9, 0xB4AAAF, 0x868586, 0xA29B9A),
        "Mint" to intArrayOf(0x01D72A, 0x00F486, 0x00D546, 0x06F0A4, 0x01D654, 0x07E4A8, 0x8B9097, 0x878C8F, 0x8D899E),
        "Emerald" to intArrayOf(0x02B533, 0x01E5A3, 0x01B22F, 0x03E3A2, 0x03B62F, 0x04D1A0, 0x959B9D, 0x8C8E91, 0x9895A2),
        "Forest" to intArrayOf(0x008026, 0x0CC166, 0x038E27, 0x00C466, 0x00AD27, 0x02B06D, 0x9C9FA2, 0x919696, 0x9F9AA7),
        "Slate" to intArrayOf(0x443F60, 0x5E587C, 0x333050, 0x534F7B, 0x434261, 0x6B6998, 0xA0A1A1, 0x868687, 0x9B9B9D),
        "Dusk" to intArrayOf(0x312842, 0x443C52, 0x29263E, 0x342D4A, 0x2D2E48, 0x423F61, 0x9A9B9B, 0x939393, 0x9A999A),
        "Midnight" to intArrayOf(0x180C28, 0x171220, 0x160F2B, 0x020011, 0x211E3C, 0x111121, 0xA1A1A2, 0x8C8D8D, 0x9B9A9C),
        "Charcoal" to intArrayOf(0x2B2B3A, 0x4F4F5D, 0x131320, 0x141422, 0x1B1B28, 0x12121E, 0xA1A1A1, 0x858585, 0x999999),
        "Lilac" to intArrayOf(0xE7B9D6, 0xEEBFD5, 0xBAB3D8, 0xE0BADA, 0xC2B5D7, 0xB7ADD6, 0x808886, 0x92908E, 0x949290),
        "Steel" to intArrayOf(0x8993A1, 0xCDD6E5, 0x696D75, 0xA8ACB4, 0xADB8BD, 0xA3A8AD, 0x91908F, 0x848383, 0x939292),
        "Violet" to intArrayOf(0x881FFC, 0xFFC1FF, 0x1C00A9, 0xD358FF, 0x00105C, 0x5210F0, 0xBEA3A0, 0x616C73, 0x636476),
        "Rose" to intArrayOf(0xFB3A8E, 0xFFD4C5, 0xAB004D, 0xFF70A8, 0x780040, 0xE90896, 0xB999A5, 0x67746B, 0x647A61),
        "Gold" to intArrayOf(0xE0B200, 0xF1E792, 0xCA9402, 0xF8D938, 0xBA8006, 0xDDBA31, 0x9FA580, 0x7C797E, 0x655D79),
        "Khaki" to intArrayOf(0x987C47, 0xFBEECA, 0x5A3A0C, 0xF1DFB0, 0x533911, 0xEFE0B2, 0x9D9A88, 0x787B7F, 0x5C5864),
        "January" to intArrayOf(0xD2D2D2, 0xC3C3C3, 0xABABAB, 0xCCCCCC, 0xBBBCBC, 0xBDBEBE, 0x999998, 0x858585, 0x838383),
        "February" to intArrayOf(0xF0CD32, 0xF1E957, 0xE6C01A, 0xEDC73E, 0xE8CA2C, 0xE9C647, 0x8B9384, 0x8B9384, 0x819383),
        "March" to intArrayOf(0x98F419, 0xCAD620, 0x7EC40F, 0x9EEC0B, 0xA2EB00, 0x70DB00, 0x9B8A82, 0x8F8D80, 0xA18389),
        "April" to intArrayOf(0xF28FA6, 0xE6B7BE, 0xF3799C, 0xF0B7BF, 0xF16991, 0xF2949B, 0x8EAF8E, 0x80817F, 0x7F9884),
        "May" to intArrayOf(0x089C08, 0x10DA12, 0x09A10A, 0x0BDD08, 0x08B107, 0x09BE07, 0x979287, 0xA49B8A, 0xA8978B),
        "June" to intArrayOf(0xC968E5, 0xDC92F0, 0xA16CDC, 0xBD7DF6, 0xB16DF1, 0xAC6DEF, 0xA99A8C, 0x8F8A84, 0x989C7F),
        "July" to intArrayOf(0x00B092, 0x0BDACC, 0x00B9AE, 0x04E8DE, 0x03D9C3, 0x14D0E3, 0x9A9489, 0x968E89, 0xA1898C),
        "August" to intArrayOf(0x00002F, 0x1964CB, 0x1C53BC, 0x008BB2, 0x47A9D6, 0x16BAD6, 0x98A4A9, 0x89908E, 0x959677),
        "September" to intArrayOf(0xBE4CC4, 0x853591, 0xC050CE, 0xA638B2, 0xB05CBF, 0xB83FC4, 0xB890A0, 0x8D8589, 0x878F96),
        "October" to intArrayOf(0xECB91D, 0xE9A016, 0xEBB112, 0xF0AE17, 0xF0C604, 0xEFB61A, 0x8D9A81, 0x838880, 0x809E80),
        "November" to intArrayOf(0x724310, 0x74481B, 0x855B21, 0x84591D, 0x9E7A32, 0xA58037, 0x999082, 0x938C81, 0x998E7D),
        "December" to intArrayOf(0xF91C17, 0xF91E1A, 0xF61916, 0xFF1814, 0xF82317, 0xF71C17, 0x85A484, 0x809D84, 0x82B085),
    )

    /** A colour of the player's own: a backdrop made the way the PSP's are, a little paler to the right. */
    private fun ownColour(name: String, base: Int) = Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f),
        intArrayOf(base, tint(base, 0.14f), shade(base, 0.92f), tint(base, 0.08f),
            base, tint(base, 0.22f), shade(base, 0.85f), tint(base, 0.12f), shade(base, 0.78f), tint(base, 0.06f)))

    /**
     * Every colour in the PSP's Theme Settings › Color (system software 6.61), in its order, measured
     * from its screen: 22 colours, then the twelve that By Month goes through, January to December.
     */
    val colours = listOf(
        psp("Pink", 0xF5708B, 0xFA7E98, 0xFE87B0, 0xFF99BB, 0xF16F8B, 0xFE758F, 0xFD749C, 0xFF99B4, 0xFF86B0, 0xFFAFCB),
        psp("Hot Pink", 0xF9316B, 0xFF3B79, 0xFE48A1, 0xFF4FA7, 0xF62F69, 0xFF3A73, 0xFF2F82, 0xFF5096, 0xFF3F9A, 0xFF63BC),
        psp("Crimson", 0xC30030, 0xE50042, 0xF21B5D, 0xFB005A, 0xBA0031, 0xE70036, 0xDF0045, 0xFD0058, 0xF3004B, 0xFF0078),
        psp("Magenta", 0xDB39AE, 0xC22C99, 0xEA4ABE, 0xDE36AE, 0xE33DB5, 0xBD2993, 0xE43CB6, 0xC82B9B, 0xE63CB5, 0xD02CA0),
        psp("Plum", 0xB3028A, 0x8B0167, 0xD41699, 0xC00284, 0xC10296, 0x83015F, 0xC50290, 0x990177, 0xCD028E, 0xA70271),
        psp("Wine", 0x8B005E, 0x600035, 0xAC1582, 0x9D005F, 0x98006B, 0x59002C, 0x9E0070, 0x76003B, 0xA5006F, 0x8C0042),
        psp("Lavender", 0xA098CD, 0xB5AADA, 0x8779AE, 0x8D89C8, 0x9891C7, 0xBCAFDF, 0x8A83BD, 0xAAA4DE, 0x8277B1, 0x9FA1E4),
        psp("Periwinkle", 0x6C66B4, 0x7F74C6, 0x474690, 0x565FB1, 0x6561AD, 0x837ACF, 0x51539F, 0x787CD0, 0x42449A, 0x717FD2),
        psp("Indigo", 0x514493, 0x6C5AB7, 0x353D75, 0x434C9D, 0x473C85, 0x735FC8, 0x363A7F, 0x605BC8, 0x2F3978, 0x5A5FCB),
        psp("Mint", 0x00D935, 0x00E76B, 0x15CE61, 0x00DE7D, 0x00D326, 0x00EB73, 0x00D348, 0x00ED99, 0x00D15D, 0x00F1B5),
        psp("Emerald", 0x02B83D, 0x02D075, 0x16AB37, 0x02C255, 0x02B02D, 0x02D57A, 0x02AE2F, 0x02DD88, 0x02B130, 0x02DE96),
        psp("Forest", 0x007E2D, 0x00A64A, 0x15792F, 0x009D3C, 0x007024, 0x00AF4F, 0x007A28, 0x00BE56, 0x007C27, 0x00CC5F),
        psp("Slate", 0x444061, 0x565077, 0x383852, 0x444269, 0x3D3957, 0x5B5483, 0x323150, 0x575380, 0x31314F, 0x595787),
        psp("Dusk", 0x302941, 0x3C344F, 0x29283D, 0x2B2946, 0x2B253C, 0x403655, 0x242138, 0x3E3755, 0x202036, 0x3B3558),
        psp("Midnight", 0x191028, 0x160D24, 0x211E34, 0x0F0D26, 0x1A112A, 0x160C24, 0x100A25, 0x0B0A1C, 0x110D29, 0x090B1C),
        psp("Charcoal", 0x323240, 0x3D3D4B, 0x15151E, 0x00000D, 0x2D2D3C, 0x3E3E4D, 0x040411, 0x131321, 0x00000D, 0x00000D),
        psp("Lilac", 0xDCB7D7, 0xE7BCD9, 0xA7ADD6, 0xA3A9D5, 0xD8B5D6, 0xEABDD9, 0xA6ACD5, 0xC5B3D6, 0xA3AAD5, 0xA1A7D5),
        psp("Steel", 0x8C95A4, 0xAFB7C6, 0x99A3A8, 0x9BA2A6, 0x828A99, 0xB3BCCA, 0x6E7279, 0x92979E, 0x98A2A6, 0x9DA1A4),
        psp("Violet", 0x792BEE, 0xD57BFD, 0x1B1E7B, 0x130A92, 0x5A0FE7, 0xEA89FF, 0x14078F, 0x9328FF, 0x050E6C, 0x3804E2),
        psp("Rose", 0xEC3284, 0xFD91AC, 0x921547, 0xA50250, 0xE41275, 0xFFAEBC, 0x9C0241, 0xFA4C9C, 0x890032, 0xD90F92),
        psp("Gold", 0xD4A50C, 0xF3D73A, 0xBE8215, 0xCC960B, 0xCB9500, 0xFAE345, 0xC58A02, 0xEAC92A, 0xBF8101, 0xE3B920),
        psp("Khaki", 0xA58C5D, 0xCFBB8F, 0x664A20, 0x83683C, 0x997F50, 0xD3BD92, 0x725526, 0xB69F73, 0x624518, 0xBCA578),
        psp("January", 0xDDDDDD, 0xD9D9D9, 0xAFB0B1, 0xB5B6B6, 0xDEDEDE, 0xD7D7D7, 0xB6B6B6, 0xCAC9C9, 0xACACAD, 0xC3C4C3),
        psp("February", 0xF3DF45, 0xF4E149, 0xEDE447, 0xECDA3E, 0xF3DE41, 0xF3DD48, 0xE8C525, 0xEBCB3C, 0xEADC38, 0xEED44B),
        psp("March", 0x98E916, 0xB0E51C, 0xA2D328, 0x8FDF06, 0x90E716, 0xB7E91D, 0x8AC812, 0x88E106, 0x90CC07, 0x8DFF04),
        psp("April", 0xF18FA7, 0xEEA9B4, 0xF85A8C, 0xF4688E, 0xF286A2, 0xEEAFB8, 0xF56995, 0xEEA2B0, 0xF75688, 0xEF8295),
        psp("May", 0x0AA10A, 0x0AC20A, 0x1CA11C, 0x0AB50A, 0x0A950A, 0x0AC90A, 0x0A9F0A, 0x0ACE0A, 0x0AA10A, 0x0AD50A),
        psp("June", 0xB567C7, 0xD380F1, 0x7E68B7, 0x8D68E0, 0xA85EB4, 0xDF85FF, 0x9065BD, 0xBE7CFF, 0x7C63C2, 0x9F6DFF),
        psp("July", 0x00B49A, 0x01CFBA, 0x15BCBF, 0x04D0D3, 0x00AB90, 0x01D4C0, 0x00B8B1, 0x05E1D8, 0x00C2C2, 0x0CE8E9),
        psp("August", 0x000B5A, 0x093392, 0x44A0D3, 0x2AAAD6, 0x00034A, 0x0B379B, 0x1452B4, 0x0B8EC4, 0x309FD3, 0x1EBCDC),
        psp("September", 0xBA4EC4, 0xA038A8, 0xD066E3, 0xC352D5, 0xC555D1, 0x9B31A1, 0xC555D3, 0xAA37B6, 0xCB5ADE, 0xB544C6),
        psp("October", 0xECB61C, 0xEDAC17, 0xE6D419, 0xECC10D, 0xECB91D, 0xECAA17, 0xEEB60F, 0xEDAD18, 0xE8C907, 0xEEB616),
        psp("November", 0x774A18, 0x774A18, 0x9C7A38, 0x98742E, 0x784A18, 0x784A18, 0x886023, 0x8A6126, 0x98742E, 0x98742E),
        psp("December", 0xF51B17, 0xFD1A16, 0xE62724, 0xF91915, 0xF01B17, 0xFF1A16, 0xEF1915, 0xFF1915, 0xED1914, 0xFF1916),
    )

    /** By Month: the last twelve colours, one for each month. */
    val months = colours.takeLast(12)

    /** Colours earlier versions offered, and the PSP colour each one now shows. */
    private val renamed = mapOf("Blue" to "August", "Baby Blue" to "July", "Lime Green" to "March", "White" to "January")

    /** The colour of the "Custom" theme, set from Theme Settings › Custom Colour. */
    @Volatile var customBase = 0x2F7FD8

    fun custom(base: Int) = ownColour("custom", base)

    /** [key] as the picker lists it: a colour saved under an older name finds its row. */
    fun key(key: String) = renamed[key] ?: key

    /** The picker's rows, as on the PSP: By Month, every colour, then the player's own colour. */
    val choices: List<Pair<String, String>> get() =
        listOf("original" to "By Month") + colours.map { it.name to it.name } + ("custom" to "Custom Colour")

    /** [p] with its colours made richer (more saturated, a touch deeper), for Vibrant Mode. */
    fun vivid(p: Palette): Palette {
        fun boost(c: Int): Int {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(c or 0xFF000000.toInt(), hsv)
            // Greys stay grey: a colour with almost no hue would otherwise be tinted red.
            if (hsv[1] >= 0.06f) hsv[1] = (hsv[1] * 1.22f + 0.03f).coerceAtMost(1f) // richer, still the same colour
            hsv[2] = (hsv[2] * 0.97f).coerceAtMost(1f)
            return android.graphics.Color.HSVToColor(hsv) and 0xFFFFFF
        }
        // The Classic patch's colours are boosted the same way (as far as they lie inside 0..1; any
        // overshoot is kept as it was).
        val g = p.g.copyOf()
        for (i in 0 until 9) {
            fun ch(c: Int) = (g[i * 3 + c].coerceIn(0f, 1f) * 255f + 0.5f).toInt()
            val b = boost((ch(0) shl 16) or (ch(1) shl 8) or ch(2))
            for (c in 0 until 3) g[i * 3 + c] += ((b shr (16 - 8 * c)) and 255) / 255f - ch(c) / 255f
        }
        return Palette(p.name, boost(p.c0), boost(p.c1), boost(p.c2), IntArray(p.k.size) { boost(p.k[it]) },
            IntArray(p.o.size) { if (it >= 6) p.o[it] else boost(p.o[it]) }, g)
    }

    fun current(key: String): Palette {
        val month = months[Calendar.getInstance().get(Calendar.MONTH)]
        if (key == "original") return month
        if (key == "custom") return custom(customBase)
        val name = renamed[key] ?: key
        return colours.firstOrNull { it.name == name } ?: month
    }

    /** The colour square the PSP shows beside a theme. */
    fun swatch(key: String): Int = 0xFF000000.toInt() or current(key).k[0]

    /** The swatch's lighter corner: the PSP's squares shade from one to the other. */
    fun swatchLight(key: String): Int = 0xFF000000.toInt() or current(key).k[1]

    fun label(key: String) = choices.firstOrNull { it.first == (renamed[key] ?: key) }?.second ?: "By Month"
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
