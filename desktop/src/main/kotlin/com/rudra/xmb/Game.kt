package com.rudra.xmb

import java.io.File

/** A PPSSPP save, listed by the Saved Data Utility. */
class SaveInfo(val folder: File, val name: String, val saveTitle: String, val detail: String, val modified: Long)

/**
 * One game, or one save in the Saved Data Utility. [file] is what is started: the shortcut for a PC
 * game, the image (or a PS3 game's EBOOT.BIN) for a console game. [icon0], [pic0] and [pic1] are the
 * pictures the menu shows, as files (the Android app's menu loads them the same way).
 */
class Game(
    val id: String,
    val console: Console,
    private val ownTitle: String,
    val file: File,
    val icon0: File?,
    val pic0: File? = null,
    val pic1: File? = null,
    val save: SaveInfo? = null,
    /** Steam's number for it (PC games), for Steam's own art. */
    val steamId: String? = null,
    val discId: String = "",
    val size: Long = 0L,
    /** The game's own music (a PSP or PS3 game's SND0.AT3), played while the cursor rests on it. */
    val snd0: File? = null,
    /** Music the player chose for it (Game Media › Music), played instead of any other. */
    val music: File? = null,
    /** The game as scanned, before its Game Media was put in place. */
    val origin: Game? = null,
    /** A PSP game's animated icon (ICON1.PMF), played on its icon while the cursor rests on it. */
    val icon1: File? = null,
) {
    /** This game with the player's (or downloaded) icon, backdrop and music. */
    fun withMedia(icon: File?, backdrop: File?, music: File?) =
        Game(id, console, ownTitle, file, icon, pic0, backdrop, save, steamId, discId, size, snd0, music, origin ?: this, icon1)

    val originalTitle get() = ownTitle
    /** The name shown: the player's own, if they renamed it. */
    val title: String get() = GameNames.names[id] ?: ownTitle
    val fileName: String get() = file.name
}

/** Names the player gave games (△ › Rename), by game ID. */
object GameNames {
    @Volatile var names: Map<String, String> = emptyMap()
}
