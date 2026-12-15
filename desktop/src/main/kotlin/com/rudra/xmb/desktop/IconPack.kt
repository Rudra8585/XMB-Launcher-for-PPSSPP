package com.rudra.xmb.desktop

import java.io.File

/**
 * Theme Settings › XMB Icons, as on the phone: icons (and a font, and boot texts) loaded from a folder
 * of the player's, matched by file name, kept in %APPDATA%\XMB Launcher\pack. Switching between the
 * pack and the original look takes effect when the app starts again.
 */
object IconPack {
    private val dir = File(Config.dir, "pack")
    private const val MARKER = ".imported"
    private const val FONT = "font.ttf"

    /** Icon file names (.png) the menu uses: the same names as on the phone. */
    val ICONS = setOf(
        "browser", "cat_game", "cat_music", "cat_network", "cat_photo", "cat_settings", "cat_video",
        "date_time", "folder_music", "folder_photo", "game_sharing", "home", "memstick", "memstick_fill",
        "network_update", "psp", "ps1", "ps2", "psp_game", "ps1_game", "ps2_game", "remote_play", "rss", "sound", "system_settings", "theme",
        "theme_wallpaper", "umd", "android_apps",
    )

    /** Pack icons that trade places, as on the phone: the Settings category shows the toolbox, System Settings the wrench. */
    private val ICON_SWAPS = mapOf("cat_settings" to "system_settings", "system_settings" to "cat_settings")
    private val TEXTS = setOf("boot", "gameboot")

    val installed: Boolean get() = File(dir, MARKER).isFile

    /** Whether the pack's look is used now (chosen, and loaded). Read once, at start. */
    val active: Boolean = Config.useIconPack && installed

    private fun file(path: String): File? = if (active) File(dir, path).takeIf { it.isFile } else null

    fun icon(name: String): File? = file("icons/$name.png")
    fun font(): File? = file(FONT)
    fun text(name: String): String? = try { file("$name.txt")?.readText()?.trim()?.ifEmpty { null } } catch (e: Exception) { null }

    /** "23 icons and a font", or "Built-in". */
    fun summary(): String {
        if (!installed) return "Built-in"
        val icons = File(dir, "icons").list()?.size ?: 0
        return "$icons icons" + if (File(dir, FONT).isFile) " and a font" else ""
    }

    class Result(val font: Boolean, val icons: Int, val texts: Int) {
        val empty get() = icons == 0
    }

    /** Copies the recognised files under [folder] (subfolders included) over the current pack. */
    fun import(folder: File): Result {
        val staging = File(Config.dir, "pack.new").apply { deleteRecursively(); mkdirs() }
        var font: File? = null
        val icons = HashMap<String, File>()
        val texts = HashMap<String, File>()
        fun walk(d: File, depth: Int) {
            if (depth > 6) return
            for (f in d.listFiles() ?: return) {
                if (f.isDirectory) { walk(f, depth + 1); continue }
                val lower = f.name.lowercase()
                val base = lower.substringBeforeLast('.')
                when (lower.substringAfterLast('.', "")) {
                    // Prefer the XMB's own NewRodin when several fonts are present.
                    "ttf", "otf" -> if (font == null || ("rodin" in base && "rodin" !in font!!.name.lowercase())) font = f
                    "png" -> if (base in ICONS) icons[ICON_SWAPS[base] ?: base] = f
                    "txt" -> if (base in TEXTS) texts[base] = f
                }
            }
        }
        walk(folder, 0)
        font?.copyTo(File(staging, FONT), overwrite = true)
        icons.forEach { (name, f) -> f.copyTo(File(staging, "icons/$name.png"), overwrite = true) }
        texts.forEach { (name, f) -> f.copyTo(File(staging, "$name.txt"), overwrite = true) }
        val result = Result(font != null, icons.size, texts.size)
        if (result.empty) {
            staging.deleteRecursively()
            return result
        }
        File(staging, MARKER).writeText("1")
        dir.deleteRecursively()
        if (!staging.renameTo(dir)) System.err.println("Could not move the icon pack into place")
        return result
    }
}
