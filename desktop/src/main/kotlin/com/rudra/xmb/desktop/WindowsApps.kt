package com.rudra.xmb.desktop

import android.graphics.Bitmap
import com.rudra.xmb.AndroidApp
import com.rudra.xmb.AndroidApps
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * The PC's programs for the bubble tabs: the Start menu's shortcuts (yours and all users'), each with
 * its program's own icon in a glass bubble, as the phone shows its apps.
 */
object WindowsApps {
    private val bubbles = HashMap<String, Pair<Bitmap, Bitmap>>()

    private val roots: List<File> = listOfNotNull(
        System.getenv("APPDATA")?.let { File(it, "Microsoft\\Windows\\Start Menu\\Programs") },
        System.getenv("ProgramData")?.let { File(it, "Microsoft\\Windows\\Start Menu\\Programs") },
    ).filter { it.isDirectory }

    /** Shortcuts that are a program's helpers rather than the program. */
    private val SKIP = Regex("(?i)\\b(uninstall|uninst|readme|read me|help|manual|license|licence|website|release notes|changelog|documentation|support|faq|eula)\\b")

    /** Every program in the Start menu, by name. Slow the first time (icons): run off the screen's thread. */
    fun installed(): List<AndroidApp> {
        val seen = HashMap<String, File>()
        for (root in roots) {
            root.walkTopDown().maxDepth(4).filter { it.isFile && it.extension.equals("lnk", true) }.forEach { f ->
                val name = f.nameWithoutExtension.trim()
                if (SKIP.containsMatchIn(name)) return@forEach
                val key = name.lowercase()
                if (key in seen) return@forEach
                val s = Shortcuts.read(f) ?: return@forEach
                val target = s.target ?: return@forEach
                if (!target.isFile || !target.extension.equals("exe", true)) return@forEach
                seen[key] = f
            }
        }
        return seen.values.sortedBy { it.nameWithoutExtension.lowercase() }.mapNotNull { app(it) }
    }

    /** The programs whose shortcuts are [paths], in that order (the favourites). */
    fun of(paths: List<String>): List<AndroidApp> = paths.mapNotNull { p -> File(p).takeIf { it.isFile }?.let { app(it) } }

    fun launch(pkg: String): Boolean = try {
        java.awt.Desktop.getDesktop().open(File(pkg)); true
    } catch (e: Exception) {
        false
    }

    private fun app(lnk: File): AndroidApp? {
        val (art, bubble) = synchronized(bubbles) {
            bubbles.getOrPut(lnk.path) {
                val a = AndroidApps.artFor(icon(lnk)?.let { Bitmap.of(it) })
                a to AndroidApps.compose(a)
            }
        }
        return AndroidApp(lnk.path, lnk.nameWithoutExtension.trim(), art, bubble)
    }

    /** The program's own icon, as the game list reads it (Windows' own icon when the file has none). */
    private fun icon(lnk: File): BufferedImage? {
        val sc = Shortcuts.read(lnk) ?: return null
        val f = Library.exeIcon(lnk, sc, "app-" + Library.sha1(lnk.path)) ?: return null
        return try { ImageIO.read(f) } catch (e: Exception) { null }
    }
}
