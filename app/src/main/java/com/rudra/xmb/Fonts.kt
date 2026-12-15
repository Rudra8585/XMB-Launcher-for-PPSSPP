package com.rudra.xmb

import android.graphics.Typeface
import java.io.File

/** Theme Settings › Font: the menu's lettering. Shared by the phone and the PC version. */
object Fonts {
    const val DEFAULT = "default"
    /** A font file of the player's own, copied into the app's folder. */
    const val OWN = "own"
    /** Not a font: the row that opens the file picker. */
    const val PICK = "pick"

    private val families = listOf(
        "sans" to ("Sans" to "sans-serif"),
        "light" to ("Sans Light" to "sans-serif-light"),
        "medium" to ("Sans Medium" to "sans-serif-medium"),
        "condensed" to ("Condensed" to "sans-serif-condensed"),
        "serif" to ("Serif" to "serif"),
        "mono" to ("Monospace" to "monospace"),
    )

    /** The rows of the Font menu; Your Font only once one has been chosen. */
    fun choices(hasOwn: Boolean): List<Pair<String, String>> =
        listOf(DEFAULT to "XMB") + families.map { it.first to it.second.first } +
            (if (hasOwn) listOf(OWN to "Your Font") else emptyList()) + (PICK to "Choose Font File...")

    fun label(key: String, hasOwn: Boolean) = choices(hasOwn).firstOrNull { it.first == key }?.second ?: "XMB"

    /**
     * The typeface for [key]: [builtIn] is the menu's own (the app's, or an icon pack's), [own] the
     * player's file. Anything that can't be loaded falls back to the menu's own.
     */
    fun typeface(key: String, builtIn: Typeface, own: File?): Typeface = try {
        when (key) {
            OWN -> own?.takeIf { it.isFile }?.let { Typeface.createFromFile(it) } ?: builtIn
            else -> families.firstOrNull { it.first == key }?.let { Typeface.create(it.second.second, Typeface.NORMAL) } ?: builtIn
        }
    } catch (e: Exception) {
        builtIn
    }
}
