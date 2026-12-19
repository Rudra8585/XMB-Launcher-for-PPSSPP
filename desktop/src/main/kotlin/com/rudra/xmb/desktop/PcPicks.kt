package com.rudra.xmb.desktop

import java.awt.Desktop
import java.io.File

/**
 * Game › Game Streaming on the PC: the streaming apps found in the Start menu (Moonlight, Steam Link,
 * Parsec, PS Remote Play, GeForce NOW and the like), the Xbox app, and the cloud services that play in
 * a browser. Keys: "lnk:" a Start menu shortcut, "uwp:" a Store app's ID, "web:" a page.
 */
object PcPicks {
    private val words = listOf("moonlight", "artemis", "steam link", "remote play", "geforce now", "parsec", "chiaki",
        "boosteroid", "shadow pc", "amazon luna", "xbox cloud", "rainway")
    private val not = listOf("uninstall", "readme", "help", "website", "server", "sunshine")

    /** Store apps, by their package folder, with the ID that starts them. */
    private val stores = listOf(
        Triple("Microsoft.GamingApp_8wekyb3d8bbwe", "Microsoft.GamingApp_8wekyb3d8bbwe!Microsoft.Xbox.App", "Xbox"),
    )

    val web = listOf(
        "web:https://www.xbox.com/play" to "Xbox Cloud (Web)",
        "web:https://play.geforcenow.com/" to "GeForce NOW (Web)",
        "web:https://luna.amazon.com/" to "Amazon Luna (Web)",
    )

    @Volatile private var found: List<Pair<String, String>>? = null

    /** It has been looked for (the menu says "Looking for apps..." until then). */
    val ready get() = found != null

    /** Reads the Start menu for them in the background, then calls [done] on the UI thread. */
    fun look(done: () -> Unit) {
        Thread({
            found = try { scan() } catch (e: Exception) { emptyList() }
            javax.swing.SwingUtilities.invokeLater(done)
        }, "streaming-apps").apply { isDaemon = true; start() }
    }

    /** The streaming apps on this PC as (key, name); none until [look] is done. */
    fun installed(): List<Pair<String, String>> = found ?: emptyList()

    private fun scan(): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        val roots = listOfNotNull(
            System.getenv("ProgramData")?.let { File(it, "Microsoft/Windows/Start Menu/Programs") },
            System.getenv("APPDATA")?.let { File(it, "Microsoft/Windows/Start Menu/Programs") },
        )
        for (r in roots) r.walkTopDown().maxDepth(4).filter { it.isFile && it.extension.lowercase() in setOf("lnk", "url") }.forEach { f ->
            val name = f.nameWithoutExtension
            val l = name.lowercase()
            if (words.any { it in l } && not.none { it in l } && out.values.none { it.equals(name, true) }) out["lnk:" + f.path] = name
        }
        val local = System.getenv("LOCALAPPDATA")
        for ((pkg, id, name) in stores) if (local != null && File(local, "Packages/$pkg").isDirectory) out["uwp:$id"] = name
        return out.entries.map { it.key to it.value }.sortedBy { it.second.lowercase() }
    }

    fun choices(): List<Pair<String, String>> = installed() + web

    /** The chosen one if it's still there; else the only app found; else null (the player chooses). */
    fun current(saved: String?): Pair<String, String>? {
        val all = choices()
        saved?.let { s -> all.firstOrNull { it.first == s }?.let { return it } }
        val apps = installed()
        return if (apps.size == 1) apps[0] else null
    }

    fun open(key: String): Boolean = try {
        when {
            key.startsWith("web:") -> { Desktop.getDesktop().browse(java.net.URI(key.removePrefix("web:"))); true }
            key.startsWith("uwp:") -> { ProcessBuilder("explorer.exe", "shell:AppsFolder\\" + key.removePrefix("uwp:")).start(); true }
            key.startsWith("lnk:") -> { Desktop.getDesktop().open(File(key.removePrefix("lnk:"))); true }
            else -> false
        }
    } catch (e: Exception) { false }
}
