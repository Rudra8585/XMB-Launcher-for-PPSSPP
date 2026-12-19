package com.rudra.xmb.desktop

import com.rudra.xmb.Console
import java.io.File
import java.util.Properties

/**
 * Settings, kept in %APPDATA%\XMB Launcher\settings.properties: the same settings as the Android
 * app's Prefs, plus the PC's own (game folders, emulator programs, full screen).
 */
object Config {
    val dir: File = File(System.getenv("APPDATA") ?: System.getProperty("user.home"), "XMB Launcher").apply { mkdirs() }
    val cache: File = File(dir, "cache").apply { mkdirs() }
    val soundsDir: File = File(dir, "sounds")
    val backgroundFile: File = File(dir, "background")
    /** Theme Settings › Font › Choose Font File: a copy of the player's font. */
    val ownFontFile: File = File(dir, "font_own")
    private val file = File(dir, "settings.properties")
    private val p = Properties().apply { if (file.isFile) file.reader(Charsets.UTF_8).use { load(it) } }

    @Synchronized private fun save() = try { file.writer(Charsets.UTF_8).use { p.store(it, "XMB Launcher") } } catch (e: Exception) {}

    private fun str(key: String): String? = p.getProperty(key)
    private fun setStr(key: String, v: String?) { if (v == null) p.remove(key) else p.setProperty(key, v); save() }
    private fun bool(key: String, def: Boolean) = p.getProperty(key)?.let { it == "true" } ?: def
    private fun setBool(key: String, v: Boolean) { p.setProperty(key, v.toString()); save() }
    private fun list(key: String): List<String> = p.getProperty(key)?.split('|')?.filter { it.isNotEmpty() } ?: emptyList()
    private fun setList(key: String, v: Collection<String>) { p.setProperty(key, v.joinToString("|")); save() }

    // ---------------------------------------------------------------- the PC's own

    /** Folders searched for games: shortcuts (PC games) and console games, in any mix. */
    var folders: List<String>
        get() = if (p.containsKey("folders")) list("folders") else listOf(System.getProperty("user.home") + "\\Desktop")
        set(v) = setList("folders", v)

    var fullscreen: Boolean
        get() = bool("fullscreen", true)
        set(v) = setBool("fullscreen", v)

    /** The emulator program chosen for [c], or null to use the one found automatically. */
    fun emulator(c: Console): String? = str("emulator.${c.key}")?.takeIf { it.isNotEmpty() }
    fun setEmulator(c: Console, path: String?) = setStr("emulator.${c.key}", path)

    /** A program chosen for one game (△ › Emulator), by game ID. */
    fun gameEmulator(id: String): String? = str("gameEmulator.$id")
    fun setGameEmulator(id: String, path: String?) = setStr("gameEmulator.$id", path)

    // ---------------------------------------------------------------- as on Android

    var theme: String
        get() = str("theme") ?: "original"
        set(v) = setStr("theme", v)

    var vibrant: Boolean
        get() = bool("vibrant", false)
        set(v) = setBool("vibrant", v)

    var customColor: Int
        get() = str("customColor")?.toIntOrNull() ?: 0x2F7FD8
        set(v) = setStr("customColor", v.toString())

    var customBackground: Boolean
        get() = bool("customBackground", false)
        set(v) = setBool("customBackground", v)

    /** Theme Settings › Wave Style: "modern" (the default), "classic" or "original", as on the phone. */
    var waveStyle: String
        get() = str("waveStyle") ?: if (bool("classicWaves", false)) "classic" else "modern"
        set(v) = setStr("waveStyle", v)
    /** Theme Settings › Font: the key of one of [com.rudra.xmb.Fonts]. */
    var font: String
        get() = str("font") ?: com.rudra.xmb.Fonts.DEFAULT
        set(v) = setStr("font", v)
    var waveAnimation: Boolean
        get() = bool("waveAnimation", true)
        set(v) = setBool("waveAnimation", v)

    private fun level(key: String) = p.getProperty(key)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f

    /** Sound Settings › Volume, each 0..1. */
    var bgmVolume: Float
        get() = level("bgmVolume")
        set(v) = setStr("bgmVolume", v.toString())
    var gameMusicVolume: Float
        get() = level("gameMusicVolume")
        set(v) = setStr("gameMusicVolume", v.toString())
    var sfxVolume: Float
        get() = level("sfxVolume")
        set(v) = setStr("sfxVolume", v.toString())

    /** A game's own music plays while the cursor rests on it. */
    var iconVideo: Boolean
        get() = bool("iconVideo", true)
        set(v) = setBool("iconVideo", v)

    var gameMusic: Boolean
        get() = bool("gameMusic", true)
        set(v) = setBool("gameMusic", v)
    /** The player's own background music (Custom Sounds › Background Music) plays in the menu. */
    var bgm: Boolean
        get() = bool("bgm", false)
        set(v) = setBool("bgm", v)
    /** Theme Settings › XMB Icons: the loaded icon pack's look, or the original. */
    var useIconPack: Boolean
        get() = (System.getenv("XMB_ICONPACK") == "1" && System.getenv("XMB_SCRIPT") != null) || bool("useIconPack", false) // the first: test runs only
        set(v) = setBool("useIconPack", v)
    /** The player's own SteamGridDB API key, for game art (never shown or logged). */
    var sgdbKey: String?
        get() = str("sgdbKey")?.takeIf { it.isNotBlank() }
        set(v) = setStr("sgdbKey", v)
    /** Title screens and snaps from libretro's thumbnails, for console games with no art of their own. */
    var libretroArt: Boolean
        get() = bool("libretroArt", true)
        set(v) = setBool("libretroArt", v)
    /** A folder of the player's game music, matched to games by name. */
    var musicFolder: String?
        get() = str("musicFolder")
        set(v) = setStr("musicFolder", v)

    var sfx: Boolean
        get() = bool("sfx", true)
        set(v) = setBool("sfx", v)

    var bootAnim: Boolean
        get() = bool("bootAnim", true)
        set(v) = setBool("bootAnim", v)

    /** The first-run tour has been seen (finished or skipped). */
    var tutorialDone: Boolean
        get() = bool("tutorialDone", false)
        set(v) = setBool("tutorialDone", v)

    var bootMessage: String?
        get() = str("bootMessage")
        set(v) = setStr("bootMessage", v)

    var launchAnim: Boolean
        get() = bool("launchAnim", true)
        set(v) = setBool("launchAnim", v)

    /** System Settings › Check for Updates at Start: looks for a newer release once a day. */
    var updateAtStart: Boolean
        get() = bool("updateAtStart", true)
        set(v) = setBool("updateAtStart", v)
    var lastUpdateCheck: Long
        get() = str("lastUpdateCheck")?.toLongOrNull() ?: 0L
        set(v) = setStr("lastUpdateCheck", v.toString())
    /** The app (or "web:" page) chosen for Game › Game Streaming (PcPicks). */
    fun pick(kind: String): String? = str("pick.$kind")
    fun setPick(kind: String, v: String) = setStr("pick.$kind", v)
    /** Game › Game Streaming is shown (System Settings can hide it). */
    var gameStreaming: Boolean
        get() = bool("gameStreaming", true)
        set(v) = setBool("gameStreaming", v)
    var savedDataUtility: Boolean
        get() = bool("savedDataUtility", true)
        set(v) = setBool("savedDataUtility", v)

    /** PPSSPP's SAVEDATA folder, when the player chose one; otherwise it is looked for. */
    var saveFolder: String?
        get() = str("saveFolder")
        set(v) = setStr("saveFolder", v)

    var clock24: Boolean
        get() = bool("clock24", true)
        set(v) = setBool("clock24", v)

    fun launchWord(c: Console): String = str("word.${c.key}") ?: ""
    fun setLaunchWord(c: Console, w: String) = setStr("word.${c.key}", w)

    fun hiddenGames(c: Console): Set<String> = list("hidden.${c.key}").toSet()
    fun setHiddenGames(c: Console, v: Set<String>) = setList("hidden.${c.key}", v)

    fun gameOrder(c: Console): List<String> = list("order.${c.key}")
    fun setGameOrder(c: Console, v: List<String>) = setList("order.${c.key}", v)

    /** The consoles in the Game menu, in the player's order; null until they reorder them. */
    var consoleOrder: List<Console>?
        get() = if (p.containsKey("consoles")) list("consoles").mapNotNull { Console.of(it) } else null
        set(v) = if (v == null) setStr("consoles", null) else setList("consoles", v.map { it.key })

    /** Consoles the player added (Game › Add Console), shown even before they have games. */
    var addedConsoles: List<Console>
        get() = list("addedConsoles").mapNotNull { Console.of(it) }
        set(v) = setList("addedConsoles", v.map { it.key })
    /** Consoles the player removed (△ › Remove Console): their games stay out of the menu. */
    var removedConsoles: Set<Console>
        get() = list("removedConsoles").mapNotNull { Console.of(it) }.toSet()
        set(v) = setList("removedConsoles", v.map { it.key })

    /** The console a game folder was added for (its games are taken as that console's when unsure). */
    fun folderConsole(path: String): Console? = str("folderConsole.$path")?.let { Console.of(it) }
    fun setFolderConsole(path: String, c: Console?) = setStr("folderConsole.$path", c?.key)


    /** Names the player gave games, by game ID. */
    var gameNames: Map<String, String>
        get() = p.stringPropertyNames().filter { it.startsWith("name.") }.associate { it.removePrefix("name.") to p.getProperty(it) }
        set(v) {
            p.stringPropertyNames().filter { it.startsWith("name.") }.forEach { p.remove(it) }
            v.forEach { (k, n) -> p.setProperty("name.$k", n) }
            save()
        }
}
