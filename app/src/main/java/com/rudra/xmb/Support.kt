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
    /**
     * A theme colour. [c0]..[c2] are the Waves Modern gradient, dark to light. [k] is the PSP's own
     * backdrop for it (Classic and Original): first its corners (top left, top right, bottom left and
     * bottom middle, for its swatch), then the six colours the backdrop is made from: left and right
     * at the top, the middle and the bottom of the screen (see WaveShader's pspBack). [o] is its Original
     * background: its backdrop at the left and right, at the top, the middle and the bottom; then how much
     * the waves' sheets add to it, and how much more just under their edge (128 a channel is none).
     */
    class Palette(val name: String, val c0: Int, val c1: Int, val c2: Int, val k: IntArray, val o: IntArray = originalOf(k))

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
        return Palette(name, shade(base, 0.42f), shade(base, 0.85f), tint(base, 0.45f), k, ORIGINAL[name] ?: originalOf(k))
    }

    /** An Original background for a colour the PSP doesn't have: its backdrop, with sheets a little lighter. */
    fun originalOf(k: IntArray) = intArrayOf(k[4], k[5], k[6], k[7], k[8], k[9], 0x9E9E9E, 0x737373, 0x808080)

    /**
     * The PSP's Original background for each colour (system software 6.61 in PPSSPP), fitted to its screen
     * colour by colour (see [Palette.o]).
     */
    private val ORIGINAL = mapOf(
        "Pink" to intArrayOf(0xF86279, 0xF499B6, 0xFD698F, 0xFFA6C3, 0xFFA7BD, 0xFFC5D7, 0x80AB94, 0x817078, 0x808080),
        "Hot Pink" to intArrayOf(0xFD2F58, 0xFA4B9C, 0xFE1D6F, 0xFF60AD, 0xFF69A1, 0xFFA1D1, 0x7FBE97, 0x806071, 0x808080),
        "Crimson" to intArrayOf(0xB8061C, 0xFE0A74, 0xDB0029, 0xFF0075, 0xFF2F5F, 0xF961C0, 0x84D0BB, 0x86656B, 0x808080),
        "Magenta" to intArrayOf(0xDC3AB0, 0xAA2989, 0xE437B1, 0xBF2091, 0xD260D0, 0xDC4FB6, 0xA9AFA3, 0x7A686E, 0x808080),
        "Plum" to intArrayOf(0xB4008B, 0x68114D, 0xC6058B, 0x81006D, 0xD643C2, 0xBC1C7E, 0xB3B8AC, 0x757176, 0x808080),
        "Wine" to intArrayOf(0x79004A, 0x471727, 0xC02087, 0x4C001A, 0xF962D6, 0xC63777, 0xA49C9C, 0x808284, 0x808080),
        "Lavender" to intArrayOf(0xA09AD1, 0xC4B4D9, 0x9994CA, 0xABA0DB, 0xAFA0D4, 0xB6AFD6, 0xAAA6AA, 0x6F7175, 0x808080),
        "Periwinkle" to intArrayOf(0x6E6BBC, 0x8C78C6, 0x6065AC, 0x766DCD, 0x7772C1, 0x908DD1, 0xB8B0B4, 0x6F7170, 0x808080),
        "Indigo" to intArrayOf(0x56469E, 0x7E6ABF, 0x41418F, 0x6057BE, 0x6363A3, 0x7D76D2, 0xC3B6BD, 0x676C68, 0x808080),
        "Mint" to intArrayOf(0x00DA28, 0x0AEC99, 0x00D440, 0x00F3B2, 0x07EA6F, 0x0EE6D9, 0x9997A9, 0x777C6F, 0x808080),
        "Emerald" to intArrayOf(0x02BB37, 0x0ADBA4, 0x00AE26, 0x02E4AF, 0x0DCE42, 0x1EDACF, 0xA8A9B5, 0x72766D, 0x808080),
        "Forest" to intArrayOf(0x02812F, 0x07BD61, 0x00711A, 0x03D46F, 0x14A946, 0x2FE6A5, 0xAAADB5, 0x6A6F63, 0x808080),
        "Slate" to intArrayOf(0x4D476D, 0x5C5679, 0x2F2D4E, 0x524E79, 0x626084, 0x8D8BBD, 0xA2A3A3, 0x757473, 0x808080),
        "Dusk" to intArrayOf(0x342B46, 0x484057, 0x27243C, 0x312947, 0x50506C, 0x666286, 0xA5A6A6, 0x727271, 0x808080),
        "Midnight" to intArrayOf(0x170C27, 0x1C1625, 0x16102B, 0x000009, 0x474464, 0x2F2E42, 0xA7A7A8, 0x7D7D7E, 0x808080),
        "Charcoal" to intArrayOf(0x262634, 0x525260, 0x1C1C2A, 0x0F0F1D, 0x42424F, 0x32323F, 0x9F9F9F, 0x828282, 0x808080),
        "Lilac" to intArrayOf(0xEDBBD8, 0xF0C0D7, 0xBCB3D7, 0xDEB9D9, 0xDBC9E9, 0xCBBDE6, 0x949B97, 0x7E7878, 0x808080),
        "Steel" to intArrayOf(0x8C95A4, 0xCCD4E3, 0x656971, 0xAAAFB7, 0xC6D2D7, 0xC2C7CB, 0x8F8D8D, 0x808181, 0x808080),
        "Violet" to intArrayOf(0x851CFA, 0xFFC1FF, 0x2300AE, 0xD258FF, 0x00004F, 0x1F00DB, 0xA79499, 0xB6A692, 0x808080),
        "Rose" to intArrayOf(0xF83A8D, 0xFCCEC0, 0xB10052, 0xFF75A8, 0x5B0021, 0xD00078, 0xA78F95, 0xA596AF, 0x808080),
        "Gold" to intArrayOf(0xDDB000, 0xF0E692, 0xCF9802, 0xFADB38, 0x9F5F00, 0xE0BC30, 0x95957E, 0x9CB788, 0x808080),
        "Khaki" to intArrayOf(0x9D8350, 0xF4E7C3, 0x6B4D20, 0xF1DEAD, 0x452A0A, 0xDDCA9F, 0x86857D, 0xA6AA9B, 0x808080),
        "January" to intArrayOf(0xD3D3D3, 0xBABABB, 0xAAAAAA, 0xDCDCDB, 0xD3D3D2, 0xD4D4D3, 0x929292, 0x868686, 0x808080),
        "February" to intArrayOf(0xF2DC3F, 0xEBD649, 0xE4B519, 0xF0D341, 0xEEE437, 0xEBE24A, 0x93A184, 0x7F767E, 0x808080),
        "March" to intArrayOf(0x9BF41A, 0xCDD721, 0x79C30E, 0x99EB0A, 0xCBEE0B, 0x98DD06, 0xA79882, 0x727280, 0x808080),
        "April" to intArrayOf(0xF390A7, 0xE6B9BE, 0xF3799A, 0xEFB3BF, 0xF18494, 0xF2A79C, 0x8DB68F, 0x81707C, 0x808080),
        "May" to intArrayOf(0x099D08, 0x10D711, 0x09A20A, 0x09D907, 0x29CA0F, 0x2CCC11, 0xC8B494, 0x596374, 0x808080),
        "June" to intArrayOf(0xC36AD3, 0xDD8FF7, 0x9060C9, 0xCB87FF, 0xBA7DED, 0xCD8FF8, 0xBAA88B, 0x6C6A86, 0x808080),
        "July" to intArrayOf(0x00B395, 0x0FDDCF, 0x00B9AD, 0x00E8DD, 0x2DE1D8, 0x42D7F7, 0xA5A58D, 0x7D7379, 0x808080),
        "August" to intArrayOf(0x000032, 0x165FBF, 0x235BC4, 0x008AC0, 0x6EE3EC, 0x37E4E9, 0x949D9F, 0x7D808D, 0x808080),
        "September" to intArrayOf(0xBF47C3, 0x853390, 0xBE4CCB, 0xA435B0, 0xB06FD4, 0xB851DA, 0xCC96AD, 0x74796E, 0x808080),
        "October" to intArrayOf(0xECBC1D, 0xEA9F15, 0xEBA913, 0xF1B216, 0xF0D402, 0xEFE51B, 0x90A081, 0x7E7280, 0x808080),
        "November" to intArrayOf(0x744513, 0x754819, 0x825920, 0x80571E, 0xAE8534, 0xB88C37, 0xAB9A82, 0x727A83, 0x808080),
        "December" to intArrayOf(0xF81B16, 0xFA221B, 0xF61A16, 0xFF0F13, 0xFB681F, 0xF82A19, 0x85BE88, 0x7F647D, 0x808080),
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
        return Palette(p.name, boost(p.c0), boost(p.c1), boost(p.c2), IntArray(p.k.size) { boost(p.k[it]) },
            IntArray(p.o.size) { if (it >= 6) p.o[it] else boost(p.o[it]) })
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
