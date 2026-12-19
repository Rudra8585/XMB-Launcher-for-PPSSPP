package com.rudra.xmb

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import com.rudra.xmb.media.Upscaler
import com.rudra.xmb.psp.ChannelSource
import com.rudra.xmb.psp.GameImage
import com.rudra.xmb.psp.ParamSfo
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.Executors

class Game(
    val uri: Uri,
    val fileName: String,
    val size: Long,
    title: String,
    val discId: String,
    val version: String,
    private val dir: File,
    /** Set for an entry of the Saved Data Utility rather than a playable game. */
    val save: SaveInfo? = null,
    val console: Console = Console.PSP,
    /** The game folder it was found in, so an emulator can be given the files next to it (.cue and .bin). */
    val tree: Uri? = null,
    /**
     * For a PSP game: the folder of art downloaded or chosen for it (Game Media), kept apart from the
     * disc's own; and whether downloaded art replaces the disc's ([Prefs.pspHdArt]). The player's own
     * picks are always used.
     */
    private val media: File? = null,
    private val hd: Boolean = false,
    /** Whether ICON0 and PIC1 enlarged on the phone ([GameLibrary.upscaleAll]) are used. */
    private val upscaled: Boolean = false,
) {
    /** The game's own name, from its files. */
    val originalTitle = title
    /** The name shown: the player's own, if they renamed it. */
    val title: String get() = GameNames.names[id] ?: originalTitle
    val id: String get() = if (console == Console.PSP) dir.name else "${console.key}/${dir.name}"
    val dirFile: File get() = dir
    /** Where Game Media keeps this game's icon, backdrop, movie and music. */
    val mediaDir: File get() = media ?: dir
    fun asset(name: String): File? = File(dir, name).takeIf { it.isFile && it.length() > 0 }
    private val disc get() = console != Console.PSP
    /** A PSP game's [kind] from Game Media: the player's pick, or a download when HD art is on. */
    private fun extra(kind: String): File? {
        val m = media ?: return null
        val f = DiscLibrary.file(m, kind) ?: return null
        return f.takeIf { hd || DiscLibrary.isManual(m, kind) }
    }
    private fun picked(kind: String) = media?.let { DiscLibrary.file(it, kind) != null && DiscLibrary.isManual(it, kind) } == true
    private fun x4(name: String) = if (upscaled) asset(name) else null
    val icon0 get() = if (disc) DiscLibrary.file(dir, DiscLibrary.ICON) else extra(DiscLibrary.ICON) ?: x4(GameLibrary.ICON0_X4) ?: asset("ICON0.PNG")
    /** The disc's moving icon, unless the player chose a movie of their own. */
    val icon1 get() = if (disc || picked(DiscLibrary.MOVIE)) null else asset("ICON1.PMF")
    /** PIC0 is drawn over the disc's own backdrop; not over another picture. */
    val pic0 get() = if (disc || extra(DiscLibrary.BACKDROP) != null) null else asset("PIC0.PNG")
    val pic1 get() = if (disc) DiscLibrary.file(dir, DiscLibrary.BACKDROP) else extra(DiscLibrary.BACKDROP) ?: x4(GameLibrary.PIC1_X4) ?: asset("PIC1.PNG")
    val snd0 get() = if (disc || picked(DiscLibrary.MUSIC)) null else asset("SND0.AT3")
    /** The moving icon, whose own music plays for a game without a SND0.AT3 (see Psmf.music). */
    val musicMovie get() = if (disc || snd0 != null || music != null) null else asset("ICON1.PMF")
    /**
     * Music and movie of games that don't carry PSP ones, in any format Android plays (see [DiscLibrary]);
     * for a PSP game, only where the disc has none of its own or the player chose one.
     */
    val music get() = if (disc) DiscLibrary.file(dir, DiscLibrary.MUSIC) else extra(DiscLibrary.MUSIC)?.takeIf { snd0 == null }
    val movie get() = if (disc) DiscLibrary.file(dir, DiscLibrary.MOVIE) else extra(DiscLibrary.MOVIE)?.takeIf { icon1 == null }
}

/** Names the player gave games (Rename in a game's options); kept in [Prefs.gameNames]. */
object GameNames {
    @Volatile var names: Map<String, String> = emptyMap()
}

/** A list of games that can be scanned: PSP games ([GameLibrary]) or another console's ([DiscLibrary]). */
interface Library {
    val state: GameLibrary.State
    val games: List<Game>
    var listener: (() -> Unit)?
    fun scan(trees: List<Uri>)
}

/** A PPSSPP save folder (PSP/SAVEDATA/<id>), as the Saved Data Utility lists it. */
class SaveInfo(val folder: Uri, val name: String, val saveTitle: String, val detail: String, val modified: Long)

/** Finds PSP games in the user's folder and caches their XMB assets on disk. */
class GameLibrary(
    private val ctx: Context,
    /** The Game Media folder for a game of this name (see [DiscLibrary.mediaDir]). */
    private val mediaDir: (String) -> File = { File(ctx.filesDir, "media-psp/$it") },
    /** Whether downloaded art replaces the discs' own ([Prefs.pspHdArt]). */
    private val hd: () -> Boolean = { false },
    /** Whether ICON0 and PIC1 are enlarged on the phone ([Prefs.pspUpscale]). */
    private val upscale: () -> Boolean = { false },
) : Library {
    /** Told the games of each finished scan, to fetch their art from the scrapers. */
    var onReady: ((List<Game>) -> Unit)? = null
    /** Told when pictures were enlarged, to draw them again. */
    var onArt: (() -> Unit)? = null

    /** Enlarging is slow: its own thread, at low priority, so scans and the menu aren't held up. */
    private val upscaler = Executors.newSingleThreadExecutor { r ->
        Thread({ android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); r.run() }, "upscale")
    }

    enum class State { NO_FOLDER, SCANNING, READY }

    override var state = State.NO_FOLDER
        private set
    override var games: List<Game> = emptyList()
        private set
    override var listener: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val cacheRoot = File(ctx.filesDir, "games").apply { mkdirs() }
    private var generation = 0

    override fun scan(trees: List<Uri>) {
        val gen = ++generation
        if (trees.isEmpty()) {
            state = State.NO_FOLDER; games = emptyList(); listener?.invoke(); return
        }
        state = State.SCANNING
        listener?.invoke()
        scanAttempt(gen, trees, 0)
    }

    /**
     * Right after power-on, before Android's storage service is up, folders can't be read yet:
     * a folder that fails, or a scan that finds nothing at all, is tried again for a while
     * before "There are no games" is believed.
     */
    private fun scanAttempt(gen: Int, trees: List<Uri>, attempt: Int): Unit = io.execute {
        val found = ArrayList<Game>()
        val seen = HashSet<String>() // overlapping folders list a game once
        var unreadable = false
        for (tree in trees) {
            try {
                val rootDoc = DocumentsContract.getTreeDocumentId(tree)
                walk(tree, rootDoc, 0) { uri, name, size, modified ->
                    if (!seen.add("$name|$size|$modified")) return@walk
                    load(uri, name, size, modified)?.let { found += it }
                    // Show games as they appear on big folders.
                    if (found.size % 8 == 0) post(gen, found.sortedBy { it.title.lowercase() }, State.SCANNING)
                }
            } catch (e: Exception) {
                Log.w("GameLibrary", "Scan failed for $tree (attempt ${attempt + 1})", e)
                unreadable = true
            }
        }
        val retry = (unreadable && attempt < MAX_RETRIES) || (found.isEmpty() && attempt < EMPTY_RETRIES)
        if (retry) {
            main.postDelayed({ if (gen == generation) scanAttempt(gen, trees, attempt + 1) }, RETRY_MS)
        } else {
            val list = found.sortedBy { it.title.lowercase() }
            post(gen, list, State.READY)
            main.post { if (gen == generation) onReady?.invoke(list) }
            if (upscale()) upscaleAll(gen, list)
        }
    }

    private fun post(gen: Int, list: List<Game>, s: State) = main.post {
        if (gen != generation) return@post
        games = list; state = s; listener?.invoke()
    }

    private fun walk(tree: Uri, docId: String, depth: Int, onFile: (Uri, String, Long, Long) -> Unit) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = ctx.contentResolver.query(children, cols, null, null, null)
        // No cursor for the folder itself means storage isn't available (yet), not an empty folder.
        if (cursor == null && depth == 0) throw IllegalStateException("Folder not readable: $tree")
        cursor?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < 4 && !name.startsWith(".")) walk(tree, id, depth + 1, onFile)
                    continue
                }
                val lower = name.lowercase()
                if (lower.endsWith(".iso") || lower.endsWith(".cso") || lower == "eboot.pbp") {
                    onFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3), c.getLong(4))
                }
            }
        }
    }

    private fun load(uri: Uri, name: String, size: Long, modified: Long): Game? {
        val key = sha1("$uri|$size|$modified")
        val dir = File(cacheRoot, key)
        val meta = File(dir, "meta.json")
        if (!meta.isFile) {
            try {
                val assets = ctx.contentResolver.openFileDescriptor(uri, "r")!!.use { pfd ->
                    ChannelSource(FileInputStream(pfd.fileDescriptor)).use { GameImage.extract(it, name) }
                }
                dir.mkdirs()
                fun save(n: String, b: ByteArray?) { if (b != null) File(dir, n).writeBytes(b) }
                save("ICON0.PNG", assets.icon0)
                save("ICON1.PMF", assets.icon1)
                save("PIC0.PNG", assets.pic0)
                save("PIC1.PNG", assets.pic1)
                save("SND0.AT3", assets.snd0)
                val json = JSONObject()
                assets.sfo.forEach { (k, v) -> json.put(k, v) }
                meta.writeText(json.toString())
            } catch (e: Exception) {
                Log.w("GameLibrary", "Could not read $name", e)
                if (name.lowercase().endsWith(".pbp")) return null
                // Still list it, by file name, but don't cache that: the next scan tries again.
            }
        }
        val json = try { JSONObject(meta.readText()) } catch (e: Exception) { JSONObject() } // none if unread
        val eboot = name.equals("EBOOT.PBP", true)
        val fallback = if (eboot) "Homebrew" else name.substringBeforeLast('.')
        val title = json.optString("TITLE").ifBlank { fallback }
        // Named by disc ID, which stays the same when the file is moved or renamed.
        val mediaName = json.optString("DISC_ID").ifBlank { if (eboot) title else name.substringBeforeLast('.') }
        return Game(
            uri = uri,
            fileName = name,
            size = size,
            title = title,
            discId = json.optString("DISC_ID"),
            version = json.optString("DISC_VERSION").ifBlank { json.optString("APP_VER") },
            dir = dir,
            media = mediaDir(mediaName),
            hd = hd(),
            upscaled = upscale(),
        )
    }

    /**
     * Enlarges each game's ICON0 and PIC1 four times with [Upscaler], once: the results are kept next
     * to them ([ICON0_X4], [PIC1_X4]); a picture that couldn't be done is marked and not tried again.
     */
    private fun upscaleAll(gen: Int, list: List<Game>) = upscaler.execute {
        val pics = listOf(Triple("ICON0.PNG", ICON0_X4, true), Triple("PIC1.PNG", PIC1_X4, false))
        fun todo(g: Game, src: String, dst: String) =
            File(g.dirFile, src).isFile && !File(g.dirFile, dst).isFile && !File(g.dirFile, "$dst.failed").exists()
        val work = list.filter { g -> pics.any { (src, dst) -> todo(g, src, dst) } }
        if (work.isEmpty()) return@execute
        var done = 0
        main.post { upscaling = 0 to work.size; onUpscale?.invoke(true) }
        try {
            work.forEachIndexed { n, g ->
                for ((src, dst, png) in pics) {
                    if (gen != generation || !upscale()) return@execute
                    if (!todo(g, src, dst)) continue
                    val t = android.os.SystemClock.elapsedRealtime()
                    if (Upscaler.upscale(ctx, File(g.dirFile, src), File(g.dirFile, dst), png)) {
                        Log.i("GameLibrary", "Enlarged $src of ${g.title} in ${android.os.SystemClock.elapsedRealtime() - t} ms")
                        if (++done % 4 == 0 || src == "PIC1.PNG") main.post { onArt?.invoke() }
                    } else {
                        File(g.dirFile, "$dst.failed").createNewFile()
                    }
                }
                if (gen != generation || !upscale()) return@execute // turned off: no "still going" update
                main.post { upscaling = (n + 1) to work.size; onUpscale?.invoke(true) }
            }
        } finally {
            main.post {
                upscaling = null
                onUpscale?.invoke(false)
                if (done > 0) onArt?.invoke()
            }
        }
    }

    /** While games' pictures are being enlarged: how many games are done, of how many. Main thread only. */
    var upscaling: Pair<Int, Int>? = null
        private set
    /** Told when enlarging starts (true), moves on a game (true) and ends (false). */
    var onUpscale: ((Boolean) -> Unit)? = null

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    companion object {
        /** ICON0 and PIC1 enlarged four times on the phone. */
        const val ICON0_X4 = "ICON0.x4.png"
        const val PIC1_X4 = "PIC1.x4.jpg"
        private const val RETRY_MS = 2000L
        private const val MAX_RETRIES = 30 // a minute of an unreadable folder
        private const val EMPTY_RETRIES = 3 // a few seconds of finding nothing at all
    }
}

/**
 * Reads PPSSPP's save data (PSP/SAVEDATA, never its save states) so the Saved Data Utility can show
 * each save's ICON0, PIC1, SND0 and ICON1 the way the PSP does.
 */
class SaveLibrary(private val ctx: Context) {
    var state = GameLibrary.State.NO_FOLDER
        private set
    var saves: List<Game> = emptyList()
        private set
    var listener: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val cacheRoot = File(ctx.filesDir, "saves").apply { mkdirs() }
    private var generation = 0

    fun scan(tree: Uri?) {
        val gen = ++generation
        if (tree == null) {
            state = GameLibrary.State.NO_FOLDER; saves = emptyList(); listener?.invoke(); return
        }
        state = GameLibrary.State.SCANNING
        listener?.invoke()
        scanAttempt(gen, tree, 0)
    }

    /** As for games: retry while the folder can't be read yet after power-on. */
    private fun scanAttempt(gen: Int, tree: Uri, attempt: Int) {
        io.execute {
            val found = ArrayList<Game>()
            try {
                var dirId = DocumentsContract.getTreeDocumentId(tree)
                // Throws when storage isn't available yet.
                ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId), arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)
                    ?.close() ?: throw IllegalStateException("Folder not readable: $tree")
                // The user may pick PSP or the memory stick root instead of SAVEDATA itself.
                for (step in listOf("PSP", "SAVEDATA")) {
                    children(tree, dirId).firstOrNull { it.dir && it.name.equals(step, true) }?.let { dirId = it.id }
                }
                for (d in children(tree, dirId).filter { it.dir }) load(tree, d)?.let { found += it }
            } catch (e: Exception) {
                Log.w("SaveLibrary", "Scan failed (attempt ${attempt + 1})", e)
                if (attempt < 30) {
                    main.postDelayed({ if (gen == generation) scanAttempt(gen, tree, attempt + 1) }, 2000L)
                    return@execute
                }
            }
            // Newest first, like the PSP.
            val sorted = found.sortedByDescending { it.save!!.modified }
            main.post {
                if (gen != generation) return@post
                saves = sorted; state = GameLibrary.State.READY; listener?.invoke()
            }
        }
    }

    /** Removes [save] from the list after its folder was deleted. */
    fun forget(save: Game) {
        saves = saves.filter { it !== save }
        listener?.invoke()
    }

    private class Doc(val id: String, val name: String, val dir: Boolean, val size: Long, val modified: Long)

    private fun children(tree: Uri, docId: String): List<Doc> {
        val out = ArrayList<Doc>()
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                out += Doc(c.getString(0), name, c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR, c.getLong(3), c.getLong(4))
            }
        }
        return out
    }

    private fun load(tree: Uri, folder: Doc): Game? {
        val files = children(tree, folder.id).filter { !it.dir }
        val sfoDoc = files.firstOrNull { it.name.equals("PARAM.SFO", true) } ?: return null
        val modified = files.maxOf { it.modified }
        val dir = File(cacheRoot, sha1("${folder.id}|$modified|${files.sumOf { it.size }}"))
        val meta = File(dir, "PARAM.SFO")
        fun read(d: Doc) = ctx.contentResolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, d.id))!!.use { it.readBytes() }
        if (!meta.isFile) {
            try {
                dir.mkdirs()
                for (name in listOf("ICON0.PNG", "ICON1.PMF", "PIC1.PNG", "SND0.AT3")) {
                    files.firstOrNull { it.name.equals(name, true) && it.size in 1..MAX_ASSET }?.let { File(dir, name).writeBytes(read(it)) }
                }
                meta.writeBytes(read(sfoDoc))
            } catch (e: Exception) {
                Log.w("SaveLibrary", "Could not read ${folder.name}", e)
                return null
            }
        }
        val sfo = ParamSfo.parse(meta.readBytes())
        fun str(k: String) = (sfo[k] as? String).orEmpty().trim()
        val title = str("TITLE").ifBlank { folder.name }
        return Game(
            uri = DocumentsContract.buildDocumentUriUsingTree(tree, folder.id),
            fileName = folder.name,
            size = files.sumOf { it.size },
            title = title,
            discId = folder.name,
            version = "",
            dir = dir,
            save = SaveInfo(
                folder = DocumentsContract.buildDocumentUriUsingTree(tree, folder.id),
                name = folder.name,
                saveTitle = str("SAVEDATA_TITLE"),
                detail = str("SAVEDATA_DETAIL"),
                modified = modified,
            ),
        )
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    companion object {
        private const val MAX_ASSET = 8L * 1024 * 1024
    }
}
