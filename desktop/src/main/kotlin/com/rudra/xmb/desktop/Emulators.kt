package com.rudra.xmb.desktop

import com.rudra.xmb.Console
import java.io.File

/**
 * The emulators the launcher knows: how to recognise each one's program and how to start a game in it
 * (full screen, straight into the game, where it allows that).
 */
class Emulator(
    val key: String,
    val name: String,
    val consoles: Set<Console>,
    /** Its program's file name, lower case, as a pattern. */
    private val exe: Regex,
    private val args: (File) -> List<String>,
) {
    fun matches(fileName: String) = exe.matches(fileName.lowercase())
    fun command(program: File, game: File): List<String> = listOf(program.path) + args(game)
}

object Emulators {
    val all = listOf(
        Emulator("ppsspp", "PPSSPP", setOf(Console.PSP), Regex("ppssppwindows(64)?\\.exe|ppsspp.*\\.exe")) { listOf("--fullscreen", it.path) },
        Emulator("duckstation", "DuckStation", setOf(Console.PS1), Regex("duckstation.*\\.exe")) { listOf("-fullscreen", "--", it.path) },
        Emulator("pcsx2", "PCSX2", setOf(Console.PS2), Regex("pcsx2.*\\.exe")) { listOf("-fullscreen", "--", it.path) },
        Emulator("rpcs3", "RPCS3", setOf(Console.PS3), Regex("rpcs3\\.exe")) { listOf("--no-gui", it.path) },
        Emulator("cemu", "Cemu", setOf(Console.WIIU), Regex("cemu\\.exe")) { listOf("-f", "-g", it.path) },
        Emulator("dolphin", "Dolphin", setOf(Console.GAMECUBE, Console.WII), Regex("dolphin\\.exe")) { listOf("-b", "-e", it.path) },
        Emulator("yuzu", "yuzu / suyu / sudachi", setOf(Console.SWITCH), Regex("(yuzu|suyu|sudachi|citron|eden)\\.exe")) { listOf("-f", "-g", it.path) },
        Emulator("ryujinx", "Ryujinx", setOf(Console.SWITCH), Regex("ryujinx\\.exe")) { listOf("--fullscreen", it.path) },
        Emulator("citra", "Citra / Lime3DS / Azahar", setOf(Console.N3DS), Regex("(citra-qt|citra|lime3ds.*|azahar.*)\\.exe")) { listOf(it.path) },
        Emulator("melonds", "melonDS / DeSmuME", setOf(Console.NDS), Regex("(melonds|desmume.*)\\.exe")) { listOf(it.path) },
        Emulator("project64", "Project64", setOf(Console.N64), Regex("project64\\.exe")) { listOf(it.path) },
        Emulator("mgba", "mGBA / VisualBoyAdvance", setOf(Console.GBA, Console.GB, Console.GBC), Regex("(mgba.*|visualboyadvance.*|vba.*)\\.exe")) { listOf("-f", it.path) },
        Emulator("snes9x", "Snes9x", setOf(Console.SNES), Regex("snes9x.*\\.exe")) { listOf("-fullscreen", it.path) },
        Emulator("fceux", "FCEUX", setOf(Console.NES), Regex("fceux.*\\.exe")) { listOf(it.path) },
    )

    fun byExe(fileName: String): Emulator? = all.firstOrNull { it.matches(fileName) }

    fun forConsole(c: Console): List<Emulator> = all.filter { c in it.consoles }

    /** The program to start [c]'s games with: [own] (a game's own choice), the console's, else one found while scanning. */
    fun programFor(c: Console, found: Map<String, File>, own: String? = null): Pair<Emulator, File>? {
        (own ?: Config.emulator(c))?.let { path ->
            val f = File(path)
            if (f.isFile) return (byExe(f.name)?.takeIf { c in it.consoles } ?: generic(c)) to f
        }
        for (e in forConsole(c)) found[e.key]?.takeIf { it.isFile }?.let { return e to it }
        return null
    }

    /** The emulators found on this PC for [c]: (program, name). */
    fun foundFor(c: Console, found: Map<String, File>): List<Pair<File, String>> =
        forConsole(c).mapNotNull { e -> found[e.key]?.takeIf { it.isFile }?.let { it to e.name } }

    /** "PPSSPP (PPSSPPWindows64.exe)", or the program's name for one the launcher doesn't know. */
    fun nameOf(program: File): String = byExe(program.name)?.name ?: program.nameWithoutExtension

    /** A program the launcher doesn't know: given just the game file. */
    private fun generic(c: Console) = Emulator("custom", "Custom", setOf(c), Regex(".*")) { listOf(it.path) }
}
