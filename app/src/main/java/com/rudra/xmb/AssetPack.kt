package com.rudra.xmb

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.File

/**
 * The XMB's font, icons, sounds and branding text. The app ships its own original defaults (Material
 * Symbols icons, the M PLUS 1p font and synthesized sounds). An icon pack (icons, and a font if the
 * folder has one) can be loaded from a folder; it is copied into private storage. Each sound can be
 * replaced on its own with a local file (see [setSound]).
 */
class AssetPack(private val ctx: Context, private val enabled: Boolean = true) {
    private val dir = File(ctx.filesDir, "pack")
    private val soundDir = File(ctx.filesDir, "sounds")

    init {
        // Sounds imported with an older pack become custom sounds, which are set one by one now.
        val old = File(dir, "sfx")
        if (old.isDirectory) {
            if (enabled) old.listFiles()?.forEach { f ->
                val name = f.name.substringBeforeLast('.')
                if (customSound(name) == null) { soundDir.mkdirs(); f.renameTo(File(soundDir, f.name)) }
            }
            old.deleteRecursively()
        }
    }

    val installed: Boolean get() = File(dir, MARKER).isFile

    /** An imported file, unless the imported look is switched off (it stays stored either way). */
    private fun imported(path: String): File? = if (enabled) File(dir, path).takeIf { it.isFile } else null

    fun font(): Typeface = imported(FONT)?.let {
        try { Typeface.createFromFile(it) } catch (e: Exception) { null }
    } ?: try { ctx.resources.getFont(R.font.xmb_default) } catch (e: Exception) { Typeface.DEFAULT }

    fun icon(name: String): Bitmap =
        imported("icons/$name.png")?.let { BitmapFactory.decodeFile(it.path) } ?: defaultIcon(name)

    /** The custom sound file, if any; otherwise see [defaultSound]. */
    fun sound(name: String): File? = customSound(name)

    fun customSound(name: String): File? = AUDIO.firstNotNullOfOrNull { File(soundDir, "$name.$it").takeIf { f -> f.isFile } }

    /**
     * Stores [input] as the sound [name]. Any file Android can decode is taken: its type comes from
     * [fileName], or from the sound inside when the name doesn't say. False when it holds no sound.
     */
    fun setSound(name: String, fileName: String, input: java.io.InputStream): Boolean {
        soundDir.mkdirs()
        val tmp = File(soundDir, "$name.tmp")
        tmp.outputStream().use { input.copyTo(it) }
        val mime = audioMime(tmp)
        if (tmp.length() == 0L || mime == null) { tmp.delete(); return false }
        val named = fileName.substringAfterLast('.', "").lowercase().let { if (it == "oga" || it == "opus") "ogg" else it }
        val ext = named.takeIf { it in AUDIO } ?: when {
            mime == "audio/mpeg" -> "mp3"
            mime == "audio/flac" -> "flac"
            mime == "audio/vorbis" || mime == "audio/opus" -> "ogg"
            mime == "audio/raw" -> "wav"
            mime.startsWith("audio/3gpp") || mime == "audio/amr-wb" -> "amr"
            else -> "m4a"
        }
        removeSound(name)
        return tmp.renameTo(File(soundDir, "$name.$ext"))
    }

    /** The type of the first sound track in [f], or null if Android finds none it can play. */
    private fun audioMime(f: File): String? = try {
        val x = android.media.MediaExtractor()
        try {
            x.setDataSource(f.path)
            (0 until x.trackCount).firstNotNullOfOrNull { i ->
                x.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)?.takeIf { it.startsWith("audio/") }
            }
        } finally { x.release() }
    } catch (e: Exception) { null }

    fun removeSound(name: String) = AUDIO.forEach { File(soundDir, "$name.$it").delete() }

    /** The built-in sound's raw resource, for names that have one (all but background music). */
    fun defaultSound(name: String): Int? = DEFAULT_SOUNDS[name]

    /** Optional text: "boot" is shown between the lines at power-on, "gameboot" under the game boot logo. */
    fun text(name: String): String? = imported("$name.txt")?.readText()?.trim()?.ifEmpty { null }

    /** "23 icons and a font", or "Built-in" when nothing is loaded. */
    fun summary(): String {
        if (!installed) return "Built-in"
        val icons = File(dir, "icons").list()?.size ?: 0
        return "$icons icons" + if (File(dir, FONT).isFile) " and a font" else ""
    }

    class Result(val font: Boolean, val icons: Int, val texts: Int) {
        val empty get() = icons == 0
    }

    /**
     * Copies the recognised files under [tree] (subfolders included) over the current pack.
     * Files are recognised by name; see [ICONS] and [SOUNDS]. Runs on the caller's thread.
     */
    fun import(tree: Uri): Result {
        val staging = File(ctx.filesDir, "pack.new").apply { deleteRecursively(); mkdirs() }
        var font: Doc? = null
        val icons = HashMap<String, Doc>()
        val texts = HashMap<String, Doc>()
        walk(tree, DocumentsContract.getTreeDocumentId(tree), 0) { doc ->
            val lower = doc.name.lowercase()
            val base = lower.substringBeforeLast('.')
            val ext = lower.substringAfterLast('.', "")
            when {
                ext == "ttf" || ext == "otf" ->
                    // Prefer the XMB's own NewRodin when several fonts are present.
                    if (font == null || ("rodin" in base && "rodin" !in font!!.name.lowercase())) font = doc
                ext == "png" && base in ICONS -> icons[ICON_SWAPS[base] ?: base] = doc
                ext == "txt" && base in TEXTS -> texts[base] = doc
            }
        }
        fun copy(doc: Doc, to: File) {
            to.parentFile?.mkdirs()
            ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, doc.id))!!.use { input ->
                to.outputStream().use { input.copyTo(it) }
            }
        }
        font?.let { copy(it, File(staging, FONT)) }
        icons.forEach { (name, doc) -> copy(doc, File(staging, "icons/$name.png")) }
        texts.forEach { (name, doc) -> copy(doc, File(staging, "$name.txt")) }
        val result = Result(font != null, icons.size, texts.size)
        if (result.empty) {
            staging.deleteRecursively()
            return result
        }
        File(staging, MARKER).writeText("1")
        dir.deleteRecursively()
        if (!staging.renameTo(dir)) Log.w("AssetPack", "Could not move the imported pack into place")
        return result
    }

    private class Doc(val id: String, val name: String)

    private fun walk(tree: Uri, docId: String, depth: Int, onFile: (Doc) -> Unit) {
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
        )
        ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < 3 && !name.startsWith(".")) walk(tree, c.getString(0), depth + 1, onFile)
                } else onFile(Doc(c.getString(0), name))
            }
        }
    }

    /**
     * The built-in icon for [name]: a white Material Symbol over a soft drop shadow, like the XMB's
     * own icons; a plain outlined square for anything without one.
     */
    /** A console's icon in the Game menu: its own where the app has one, otherwise a line drawing of its hardware. */
    fun consoleIcon(c: Console): Bitmap = when (c) {
        // The PSP keeps the app's own drawing, also with an icon pack.
        Console.PSP -> defaultIcon("psp")
        Console.PS1, Console.PS2 -> icon(c.key)
        Console.ANDROID -> icon("android_apps")
        else -> imported("icons/${c.key}.png")?.let { BitmapFactory.decodeFile(it.path) } ?: shadowed { cv, n -> ConsoleArt(cv, n).device(c) }
    }

    /** The icon a console's games show until they have their own. */
    fun consoleGameIcon(c: Console): Bitmap = when (c) {
        Console.PSP, Console.PS1, Console.PS2 -> icon("${c.key}_game")
        Console.ANDROID -> icon("android_apps")
        else -> imported("icons/${c.key}_game.png")?.let { BitmapFactory.decodeFile(it.path) } ?: shadowed { cv, n -> ConsoleArt(cv, n).media(c) }
    }

    /** The "+" at the end of the Game menu. */
    fun addIcon(): Bitmap = imported("icons/add.png")?.let { BitmapFactory.decodeFile(it.path) } ?: shadowed { c, n ->
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 7f * S }
        c.drawCircle(n / 2f, n / 2f, n * 0.36f, p)
        p.strokeWidth = 9f * S
        p.strokeCap = Paint.Cap.ROUND
        c.drawLine(n / 2f, n * 0.32f, n / 2f, n * 0.68f, p)
        c.drawLine(n * 0.32f, n / 2f, n * 0.68f, n / 2f, p)
    }
    /** Draws an [ICON]-pixel white shape with [draw], over the same soft shadow the built-in icons have. */
    private fun shadowed(draw: (Canvas, Int) -> Unit): Bitmap {
        val n = ICON
        val shape = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        draw(Canvas(shape), n)
        val b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val blur = Paint().apply {
            alpha = 110
            maskFilter = android.graphics.BlurMaskFilter(5f * S, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        c.drawBitmap(shape.extractAlpha(), 0f, 4f * S, blur)
        c.drawBitmap(shape, 0f, 0f, null)
        shape.recycle()
        return b
    }

    private fun defaultIcon(name: String): Bitmap {
        val size = ICON
        val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val res = DEFAULT_ICONS[name]
        val drawable = res?.let { ctx.getDrawable(it)?.mutate() }
        if (drawable == null) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 9f * S; color = Color.WHITE }
            c.drawRoundRect(RectF(20f * S, 20f * S, size - 20f * S, size - 20f * S), 18f * S, 18f * S, p)
            return b
        }
        val inset = (10 * S).toInt()
        drawable.setBounds(inset, inset, size - inset, size - inset)
        // Shadow: the same shape in translucent black, a little lower, softened.
        val shadow = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        drawable.setTint(Color.BLACK)
        drawable.draw(Canvas(shadow))
        val blur = Paint().apply {
            alpha = 110
            maskFilter = android.graphics.BlurMaskFilter(5f * S, android.graphics.BlurMaskFilter.Blur.NORMAL)
        }
        c.drawBitmap(shadow.extractAlpha(), 0f, 4f * S, blur)
        shadow.recycle()
        drawable.setTint(Color.WHITE)
        drawable.draw(c)
        return b
    }

    companion object {
        /** Built-in icons are drawn this many pixels across, sharp on large phone screens (laid out for 128). */
        private const val ICON = 256
        private const val S = ICON / 128f
        private const val MARKER = ".imported"
        private const val FONT = "font.ttf"
        private val AUDIO = listOf("ogg", "flac", "wav", "mp3", "m4a", "aac", "amr", "3gp", "mp4", "webm", "mkv")

        /** Icon file names (.png) the menu uses. */
        val ICONS = setOf(
            "browser", "cat_game", "cat_music", "cat_network", "cat_photo", "cat_settings", "cat_video",
            "date_time", "folder_music", "folder_photo", "game_sharing", "home", "memstick", "memstick_fill",
            "network_update", "psp", "ps1", "ps2", "psp_game", "ps1_game", "ps2_game", "remote_play", "rss", "sound", "system_settings", "theme",
            "theme_wallpaper", "umd", "android_apps",
            "youtube", "whatsapp", "game_streaming", "memstick_sd", "folder_video",
        )

        /**
         * Imported icons that trade places: the Settings category shows the system-settings
         * toolbox, and System Settings and Android Settings show the category's wrench.
         */
        private val ICON_SWAPS = mapOf("cat_settings" to "system_settings", "system_settings" to "cat_settings")

        /** The sounds that can be replaced, with their names in Settings. */
        val SOUND_NAMES = listOf(
            "up" to "Cursor and Confirm", "down" to "Cursor Back and Cancel", "notice" to "Options Open",
            "notice_back" to "Options Close", "launch" to "Game Boot", "boot" to "Power-On", "bgm" to "Background Music",
            "bubble_up" to "Bubble Cursor", "bubble_down" to "Bubble Cursor Back", "bubble_open" to "Bubble Open",
            "slide" to "Tab Slide",
        )

        private val TEXTS = setOf("boot", "gameboot")

        private val DEFAULT_ICONS = mapOf(
            "browser" to R.drawable.xmb_browser, "cat_game" to R.drawable.xmb_cat_game,
            "cat_music" to R.drawable.xmb_cat_music, "cat_network" to R.drawable.xmb_cat_network,
            "cat_photo" to R.drawable.xmb_cat_photo, "cat_settings" to R.drawable.xmb_cat_settings,
            "cat_video" to R.drawable.xmb_cat_video, "date_time" to R.drawable.xmb_date_time,
            "folder_music" to R.drawable.xmb_folder_music, "folder_photo" to R.drawable.xmb_folder_photo,
            "game_sharing" to R.drawable.xmb_game_sharing, "home" to R.drawable.xmb_home,
            "memstick" to R.drawable.xmb_memstick, "memstick_fill" to R.drawable.xmb_memstick_fill,
            "network_update" to R.drawable.xmb_network_update, "psp" to R.drawable.xmb_psp,
            "ps1" to R.drawable.xmb_ps1, "ps2" to R.drawable.xmb_ps2,
            // Console and disc icons from libretro's retroarch-assets (XMB Monochrome), CC BY 4.0.
            "psp_game" to R.drawable.xmb_psp_game, "ps1_game" to R.drawable.xmb_ps1_game, "ps2_game" to R.drawable.xmb_ps2_game,
            "android_apps" to R.drawable.xmb_android_apps,
            "remote_play" to R.drawable.xmb_remote_play, "rss" to R.drawable.xmb_rss,
            "sound" to R.drawable.xmb_sound, "system_settings" to R.drawable.xmb_system_settings,
            "theme" to R.drawable.xmb_theme, "theme_wallpaper" to R.drawable.xmb_theme_wallpaper,
            "umd" to R.drawable.xmb_umd,
            "youtube" to R.drawable.xmb_youtube, "whatsapp" to R.drawable.xmb_whatsapp,
            "game_streaming" to R.drawable.xmb_game_streaming, "memstick_sd" to R.drawable.xmb_memstick_sd,
            "folder_video" to R.drawable.xmb_folder_video,
        )

        private val DEFAULT_SOUNDS = mapOf(
            "up" to R.raw.xmb_up, "down" to R.raw.xmb_down, "notice" to R.raw.xmb_notice,
            "notice_back" to R.raw.xmb_notice_back, "boot" to R.raw.xmb_boot, "launch" to R.raw.xmb_launch,
            "slide" to R.raw.xmb_notice, "bubble_up" to R.raw.xmb_up, "bubble_down" to R.raw.xmb_down, "bubble_open" to R.raw.xmb_up,
        )
    }
}
