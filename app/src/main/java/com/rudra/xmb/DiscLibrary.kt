package com.rudra.xmb

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.util.Log
import com.rudra.xmb.media.MovieClip
import com.rudra.xmb.media.MusicClip
import com.rudra.xmb.psp.ByteSource
import com.rudra.xmb.psp.ChannelSource
import com.rudra.xmb.psp.CsoSource
import com.rudra.xmb.psp.DiscId
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.Executors

/**
 * Games of a console whose discs carry no XMB pictures or sound (PS1, PS2). What the PSP reads from the
 * disc is kept, untouched, in a folder per game, named like the game, inside a folder per console:
 * Android/data/com.rudra.xmb/files/Media/PS2/God of War (USA)/icon.png, backdrop.jpg, music.mp3, movie.webm.
 *
 * - Fetched automatically: the icon (a wide SteamGridDB grid, cropped to the PSP's shape when shown),
 *   the backdrop (a SteamGridDB hero) and the movie (an animated grid) when a SteamGridDB key is set;
 *   without one, or when it has nothing, libretro's title screens and screenshots.
 * - Music: from the player's music folder, matched by name ("God of War.mp3", or any song in a
 *   "God of War" folder), and copied in. No site offers game music that can be fetched legitimately.
 * - Chosen by the player (from SteamGridDB's choices or from a file): copied into the folder in place
 *   of what was there, and never replaced by a download or a match.
 */
class DiscLibrary(
    private val ctx: Context,
    val console: Console,
    private val sgdbKey: () -> String?,
    private val musicFolder: () -> Uri?,
    /** For [Console.ANDROID]: the packages of the apps chosen as games, instead of folders. */
    private val apps: (() -> List<String>)? = null,
    /** The player's ScreenScraper sign-in and what to take from it; null when it is off. */
    private val screenScraper: () -> ScreenScraper.Settings? = { null },
    /** TheGamesDB and IGDB, where the player has signed in: a name and a search for each. */
    private val artSources: () -> List<ArtSource> = { emptyList() },
    /** Whether libretro's free thumbnails fill what is still missing. */
    private val libretroOn: () -> Boolean = { true },
    /** Whether a kind of media (ICON, BACKDROP, MOVIE, MUSIC) is fetched at all. */
    private val wants: (String) -> Boolean = { true },
) : Library {
    /** A picture database searched by title: [name] is its key in info.json, [find] its search. */
    class ArtSource(val name: String, val label: String, val find: (Console, String) -> ArtSources.Art?)

    override var state = GameLibrary.State.NO_FOLDER
        private set
    override var games: List<Game> = emptyList()
        private set
    override var listener: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val cacheRoot = File(ctx.filesDir, "games-${console.key}").apply { mkdirs() }
    private var generation = 0

    override fun scan(trees: List<Uri>) {
        val gen = ++generation
        if (apps != null) {
            if (apps.invoke().isEmpty()) {
                state = GameLibrary.State.NO_FOLDER; games = emptyList(); listener?.invoke(); return
            }
            state = GameLibrary.State.SCANNING
            listener?.invoke()
            attempt(gen, emptyList(), 0)
            return
        }
        if (trees.isEmpty()) {
            state = GameLibrary.State.NO_FOLDER; games = emptyList(); listener?.invoke(); return
        }
        state = GameLibrary.State.SCANNING
        listener?.invoke()
        attempt(gen, trees, 0)
    }

    /** Set during a scan when a download couldn't reach its site. */
    @Volatile private var offline = false

    private class SsJob(val dir: File, val fileName: String, val size: Long)
    /** Games of this scan to complete from ScreenScraper, which allows about one look-up a second. */
    private val ssQueue = ArrayList<SsJob>()

    private fun attempt(gen: Int, trees: List<Uri>, attempt: Int): Unit = io.execute {
        offline = false
        ssQueue.clear()
        songs = try { musicFolder()?.let { songsIn(it) } ?: emptyList() } catch (e: Exception) { emptyList() }
        val found = ArrayList<Game>()
        val seen = HashSet<String>()
        val titles = HashSet<String>() // the same game in another folder or format is listed once
        var unreadable = false
        for (pkg in apps?.invoke().orEmpty()) {
            if (gen != generation) break
            loadApp(pkg)?.let { found += it }
            post(gen, found.sortedBy { it.title.lowercase() }, GameLibrary.State.SCANNING)
        }
        for (tree in trees) {
            try {
                walk(tree, DocumentsContract.getTreeDocumentId(tree), 0) { folder ->
                    for (g in gamesIn(folder)) {
                        if (gen != generation) return@walk
                        if (!seen.add("${g.name}|${g.size}|${g.modified}")) continue
                        if (!titles.add(withoutDisc(g.name.substringBeforeLast('.')).lowercase())) continue
                        load(tree, folder, g)?.let { found += it }
                        post(gen, found.sortedBy { it.title.lowercase() }, GameLibrary.State.SCANNING)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Scan failed for $tree (attempt ${attempt + 1})", e)
                unreadable = true
            }
        }
        if (unreadable && attempt < 30) {
            main.postDelayed({ if (gen == generation) attempt(gen, trees, attempt + 1) }, 2000L)
        } else {
            post(gen, found.sortedBy { it.title.lowercase() }, GameLibrary.State.READY)
            // ScreenScraper last, once every game is listed; the list is shown again as its art arrives.
            var changed = 0
            for (job in ssQueue) {
                if (gen != generation) break
                val meta = Meta(job.dir)
                fun files() = job.dir.listFiles()?.map { it.name + it.lastModified() }?.toSet()
                val before = files()
                try {
                    fetchScreenScraper(job.dir, meta, job.fileName, job.size)
                } catch (e: ScreenScraper.Offline) {
                    offline = true
                    break
                } catch (e: Exception) {
                    Log.w(TAG, "ScreenScraper: ${e.javaClass.simpleName}")
                }
                meta.save()
                if (files() != before) changed++
                if (changed >= 5) { changed = 0; post(gen, found.sortedBy { it.title.lowercase() }, GameLibrary.State.READY) }
            }
            if (changed > 0) post(gen, found.sortedBy { it.title.lowercase() }, GameLibrary.State.READY)
            // Art that couldn't be fetched (no network yet) is tried again a little later, not only
            // at the next scan the user happens to start.
            if (offline && attempt < OFFLINE_RETRIES) {
                main.postDelayed({ if (gen == generation) attempt(gen, trees, attempt + 1) }, OFFLINE_RETRY_MS)
            }
        }
    }

    private fun post(gen: Int, list: List<Game>, s: GameLibrary.State) = main.post {
        if (gen != generation) return@post
        games = list; state = s; listener?.invoke()
    }

    private class Doc(val id: String, val name: String, val size: Long, val modified: Long) {
        val lower = name.lowercase()
        val ext = lower.substringAfterLast('.', "")
    }

    private class Folder(val tree: Uri, val files: List<Doc>) {
        private val byName = files.associateBy { it.lower }
        fun find(name: String) = byName[name.lowercase()]
        fun uri(d: Doc): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, d.id)
    }

    private fun walk(tree: Uri, docId: String, depth: Int, onFolder: (Folder) -> Unit) {
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val cursor = ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null)
        if (cursor == null && depth == 0) throw IllegalStateException("Folder not readable: $tree")
        val files = ArrayList<Doc>()
        val dirs = ArrayList<Pair<String, String>>()
        cursor?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (name.startsWith(".")) continue
                if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) dirs += c.getString(0) to name
                else files += Doc(c.getString(0), name, c.getLong(3), c.getLong(4))
            }
        }
        if (files.isNotEmpty()) onFolder(Folder(tree, files))
        if (depth < 4) for ((id, _) in dirs) walk(tree, id, depth + 1, onFolder)
    }

    /** The games in a folder: one entry per game, not per file (a .cue's .bin files and an .m3u's discs are hidden). */
    private fun gamesIn(folder: Folder): List<Doc> {
        val hidden = HashSet<String>()
        for (d in folder.files) {
            when (d.ext) {
                "cue" -> cueFiles(folder, d).forEach { hidden += it.lowercase() }
                "m3u" -> listFiles(folder, d).forEach { hidden += it.lowercase() }
            }
        }
        val games = folder.files.filter { d ->
            d.ext in console.extensions && d.lower !in hidden && (console != Console.SWITCH || isSwitchBase(folder, d))
        }
        // A game on several discs without an .m3u is one entry, started from its first disc; the
        // emulator changes discs when the game asks. Its track files, or copies in other formats, are
        // the same entry too: the .cue (or best format) of its first disc, else its first track.
        return games.groupBy { withoutDisc(it.name.substringBeforeLast('.')).lowercase() }.values.map { files ->
            files.minWithOrNull(compareBy<Doc>({ discNumber(it.name) }, { FORMATS.indexOf(it.ext).let { i -> if (i < 0) 99 else i } }, { it.lower }))
                ?: files.first()
        }
    }

    /**
     * Whether a Switch file is a game itself, not an update or DLC for one. A Switch title ID ends in
     * 000 for a game, 800 for its update and something else for DLC; dumps carry it in the file name
     * ("Game [0100ABCD12340000][v0].nsp"), or else in the name of the ticket inside an .nsp.
     */
    private fun isSwitchBase(folder: Folder, d: Doc): Boolean {
        if (d.ext == "nca") return false // loose content pieces, never a game to start
        if (SWITCH_EXTRA.containsMatchIn(d.name)) return false
        val nsp = d.ext == "nsp" || d.ext == "nsz"
        val id = SWITCH_ID.findAll(d.name).lastOrNull()?.value?.lowercase() ?: if (nsp) ticketTitle(folder, d) else null
        if (id != null) return id.endsWith("000")
        // No title ID to go by: an .nsp with a later version than the first is an update.
        return !nsp || SWITCH_VERSION.find(d.name)?.groupValues?.get(1).let { it == null || it == "0" }
    }

    /** The title ID in the name of an .nsp's ticket (its rights ID starts with it), or null. */
    private fun ticketTitle(folder: Folder, d: Doc): String? = try {
        ctx.contentResolver.openInputStream(folder.uri(d))!!.use { input ->
            val head = ByteArray(16)
            if (input.read(head) != 16 || String(head, 0, 4) != "PFS0") return@use null
            val bb = java.nio.ByteBuffer.wrap(head).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val count = bb.getInt(4); val strings = bb.getInt(8)
            if (count !in 1..2000 || strings !in 1..(1 shl 20)) return@use null
            val rest = ByteArray(count * 24 + strings)
            var got = 0
            while (got < rest.size) { val r = input.read(rest, got, rest.size - got); if (r <= 0) break; got += r }
            val names = String(rest, count * 24, strings, Charsets.US_ASCII).split('\u0000')
            names.firstOrNull { it.endsWith(".tik", true) && it.length >= 16 }?.substring(0, 16)?.lowercase()
        }
    } catch (e: Exception) {
        null
    }

    private fun readText(folder: Folder, d: Doc): String = try {
        if (d.size > 64 * 1024) "" else ctx.contentResolver.openInputStream(folder.uri(d))!!.use { String(it.readBytes()) }
    } catch (e: Exception) {
        ""
    }

    private fun cueFiles(folder: Folder, cue: Doc) =
        Regex("""FILE\s+"([^"]+)"""", RegexOption.IGNORE_CASE).findAll(readText(folder, cue)).map { it.groupValues[1].substringAfterLast('/').substringAfterLast('\\') }.toList()

    private fun listFiles(folder: Folder, m3u: Doc) =
        readText(folder, m3u).lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { it.substringAfterLast('/').substringAfterLast('\\') }

    // ---------------------------------------------------------------- one game

    /** An Android game: art, music and movie as for a disc, found by the app's name. */
    private fun loadApp(pkg: String): Game? {
        val pm = ctx.packageManager
        val info = try { pm.getApplicationInfo(pkg, 0) } catch (e: Exception) { return null } // uninstalled
        val label = info.loadLabel(pm).toString()
        val dir = mediaDir(label).apply { mkdirs() }
        val meta = Meta(dir)
        try {
            fetchMissing(dir, meta, label, label)
        } catch (e: Sgdb.Offline) {
            offline = true
        }
        // With no artwork found, the app's own icon makes the 16:9 icon.
        // (An icon with no source recorded is a tile from before the smoother blur: it is made again.)
        if ((file(dir, ICON) == null || meta.source(ICON) == null) && !meta.manual(ICON)) {
            try {
                appTile(info.loadIcon(pm))?.let { b ->
                    replace(dir, ICON, "png") { f -> f.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
                    meta.setSource(ICON, APP_TILE)
                }
            } catch (e: Exception) {}
        }
        try { matchMusic(dir, meta, label) } catch (e: Exception) {}
        meta.save()
        return Game(
            uri = Uri.parse("package:$pkg"),
            fileName = pkg,
            size = 0,
            title = label,
            discId = "",
            version = "",
            dir = dir,
            console = console,
        )
    }

    /** The app icon, centred on a soft blur of itself, at 16:9. */
    private fun appTile(icon: android.graphics.drawable.Drawable): android.graphics.Bitmap? {
        val w = 640
        val h = 360
        val square = android.graphics.Bitmap.createBitmap(256, 256, android.graphics.Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 256, 256)
        icon.draw(android.graphics.Canvas(square))
        val out = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
        // Blur: shrink to a few pixels, then grow back in steps, so it comes out smooth rather than blocky.
        var b = android.graphics.Bitmap.createBitmap(8, 5, android.graphics.Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(b).drawBitmap(square, android.graphics.Rect(40, 72, 216, 171), android.graphics.Rect(0, 0, 8, 5), p)
        for ((sw, sh) in listOf(32 to 18, 128 to 72)) {
            val next = android.graphics.Bitmap.createBitmap(sw, sh, android.graphics.Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(next).drawBitmap(b, null, android.graphics.Rect(0, 0, sw, sh), p)
            b.recycle(); b = next
        }
        val small = b
        c.drawBitmap(small, null, android.graphics.Rect(0, 0, w, h), p)
        c.drawColor(0x55000000)
        val s = 220
        c.drawBitmap(square, null, android.graphics.Rect((w - s) / 2, (h - s) / 2, (w + s) / 2, (h + s) / 2), p)
        square.recycle(); small.recycle()
        return out
    }

    /** The disc's ID from its SYSTEM.CNF where the image can be read here, otherwise from the file name. */
    private fun discId(folder: Folder, doc: Doc): String? {
        if (!console.isPlayStation) return null // only PlayStation discs carry a disc ID
        fun fromImage(d: Doc): String? = try {
            ctx.contentResolver.openFileDescriptor(folder.uri(d), "r")!!.use { pfd ->
                val raw: ByteSource = ChannelSource(FileInputStream(pfd.fileDescriptor))
                raw.use { src -> if (d.ext == "cso") CsoSource(src).let { DiscId.read(it) } else DiscId.read(src) }
            }
        } catch (e: Exception) {
            null
        }
        val read = when (doc.ext) {
            "iso", "bin", "img", "cso" -> fromImage(doc)
            "cue" -> cueFiles(folder, doc).firstOrNull()?.let { folder.find(it) }?.let { fromImage(it) }
            "m3u" -> listFiles(folder, doc).firstOrNull()?.let { folder.find(it) }?.let { d ->
                if (d.ext == "cue") cueFiles(folder, d).firstOrNull()?.let { folder.find(it) }?.let { fromImage(it) } else fromImage(d)
            }
            else -> null
        }
        return read ?: DiscId.fromName(doc.name)
    }

    /** Media/PS2/<game file name without extension>: one folder per game, kept between scans. */
    fun mediaDir(base: String): File =
        File(File(File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "Media"), console.label), base.trim().replace(Regex("""[\\/:*?"<>|]"""), "_"))

    private fun load(tree: Uri, folder: Folder, doc: Doc): Game? {
        val base = withoutDisc(doc.name.substringBeforeLast('.'))
        val dir = mediaDir(base).apply { mkdirs() }
        val meta = Meta(dir)
        if (meta.id == null) meta.id = discId(folder, doc) ?: ""
        try {
            fetchMissing(dir, meta, meta.search ?: cleanTitle(base), base)
            matchMusic(dir, meta, cleanTitle(base))
            clipOldMusic(dir)
            ssQueue += SsJob(dir, doc.name, doc.size) // after the list is up: see [attempt]
        } catch (e: Sgdb.Offline) {
            offline = true // the scan tries again shortly
        } catch (e: ScreenScraper.Offline) {
            offline = true
        } catch (e: ArtSources.Offline) {
            offline = true
        }
        meta.save()
        return Game(
            uri = folder.uri(doc),
            fileName = doc.name,
            size = doc.size,
            title = cleanTitle(base),
            discId = meta.id.orEmpty(),
            version = "",
            dir = dir,
            console = console,
            tree = tree,
        )
    }

    /**
     * Downloads what the folder still lacks. Each kind is looked up once per source (a later key, or a
     * new pick, is what brings a new look-up), so a game nobody has art for isn't asked about every scan.
     */
    private fun fetchMissing(dir: File, meta: Meta, title: String, base: String, skip: Set<String> = emptySet()) {
        val key = sgdbKey()
        val sources = artSources()
        val found = HashMap<String, ArtSources.Art?>() // one search per source and game
        for (kind in listOf(ICON, BACKDROP, MOVIE)) {
            if (meta.manual(kind) || !wants(kind) || kind in skip) continue
            val have = file(dir, kind) != null
            val source = meta.source(kind)
            if (key != null && source != SGDB && !meta.tried(kind, SGDB)) {
                val gameId = meta.sgdbGame ?: Sgdb.findGame(key, title)?.also { meta.sgdbGame = it }
                val img = gameId?.let { Sgdb.images(key, it, sgdbKind(kind)).firstOrNull() }
                meta.setTried(kind, SGDB)
                if (img != null && save(dir, kind, img.url)) { meta.setSource(kind, SGDB); continue }
            }
            // Then TheGamesDB and IGDB, for pictures still missing.
            if (kind != MOVIE && source == null) for (src in sources) {
                if (file(dir, kind) != null || meta.tried(kind, src.name)) continue
                val art = if (found.containsKey(src.name)) found[src.name] else src.find(console, title).also { found[src.name] = it }
                meta.setTried(kind, src.name)
                val url = (if (kind == ICON) art?.icon else art?.backdrop)?.firstOrNull() ?: continue
                if (save(dir, kind, url)) { meta.setSource(kind, src.name); break }
            }
            if (file(dir, kind) == null && meta.source(kind) == null && libretroOn() && console.libretro != null && !meta.tried(kind, LIBRETRO)) {
                val url = when (kind) {
                    ICON -> libretro("Named_Titles", base)
                    BACKDROP -> libretro("Named_Snaps", base)
                    else -> null
                }
                meta.setTried(kind, LIBRETRO)
                if (url != null && save(dir, kind, url)) meta.setSource(kind, LIBRETRO)
            }
        }
    }

    // ---------------------------------------------------------------- ScreenScraper

    /** Past the day's quota, ScreenScraper isn't asked again until this time. */
    @Volatile private var ssRestUntil = 0L

    private fun ssWanted(dir: File, meta: Meta, ss: ScreenScraper.Settings, skip: Set<String>): List<String> {
        // Only gameplay movies: pictures come from the other sources, and the music cut from a video's
        // sound had the game's sound effects in it.
        val kinds = if (ss.movies) listOf(MOVIE) else emptyList()
        return kinds.filter { it !in skip && wants(it) && !meta.manual(it) && file(dir, it) == null && !meta.tried(it, SS) }
    }

    /** Fills in the game's movie from ScreenScraper, if it lacks one: its gameplay video, cut short. */
    private fun fetchScreenScraper(dir: File, meta: Meta, fileName: String, size: Long,
                                   search: String? = meta.search, skip: Set<String> = emptySet()) {
        val ss = screenScraper() ?: return
        if (android.os.SystemClock.elapsedRealtime() < ssRestUntil || ScreenScraper.systemId(console) == null) return
        val want = ssWanted(dir, meta, ss, skip)
        if (want.isEmpty()) return
        val media = try {
            ScreenScraper.media(ss.login, console, fileName, size, search)
        } catch (e: ScreenScraper.Busy) {
            ssRestUntil = android.os.SystemClock.elapsedRealtime() + SS_REST_MS
            return
        }
        for (k in want) meta.setTried(k, SS)
        for (k in want.filter { it == ICON || it == BACKDROP }) saveFromScreenScraper(dir, meta, media, listOf(k))
        // Movie and music come from the same video: download it once.
        saveFromScreenScraper(dir, meta, media, want.filter { it == MOVIE || it == MUSIC })
    }

    /** Saves [kinds] of the game from [media]: a picture each, or a movie and music both cut from one video. */
    private fun saveFromScreenScraper(dir: File, meta: Meta, media: List<ScreenScraper.Media>, kinds: List<String>) {
        if (kinds.isEmpty()) return
        if (kinds.first() == ICON || kinds.first() == BACKDROP) {
            val kind = kinds.first()
            val m = ScreenScraper.best(media, if (kind == ICON) ScreenScraper.ICON_TYPES else ScreenScraper.BACKDROP_TYPES) ?: return
            val bytes = fetch(m.url) ?: throw ScreenScraper.Offline()
            if (bytes.isEmpty()) return
            replace(dir, kind, m.format.ifEmpty { "png" }) { it.writeBytes(bytes) }
            meta.setSource(kind, SS)
            return
        }
        if (kinds.first() != MOVIE && kinds.first() != MUSIC) return
        val m = ScreenScraper.best(media, ScreenScraper.VIDEO_TYPES) ?: return
        val video = File(dir, ".ssvideo.tmp")
        try {
            val bytes = fetch(m.url) ?: throw ScreenScraper.Offline()
            if (bytes.isEmpty()) return
            video.writeBytes(bytes)
            val uri = Uri.fromFile(video)
            if (MOVIE in kinds) try {
                replace(dir, MOVIE, "mp4") { out -> if (!MovieClip.make(ctx, uri, out)) throw java.io.IOException("unreadable video") }
                meta.setSource(MOVIE, SS)
            } catch (e: Exception) {
                Log.w(TAG, "No movie from the ScreenScraper video: ${e.message}")
            }
            if (MUSIC in kinds) try {
                saveClip(dir, uri)
                meta.setSource(MUSIC, SS)
            } catch (e: Exception) {
                Log.w(TAG, "No music from the ScreenScraper video: ${e.message}")
            }
        } finally {
            video.delete()
        }
    }

    // ---------------------------------------------------------------- PSP games

    private var completeGen = 0

    /** A homebrew's file is always EBOOT.PBP: ScreenScraper can only find it by its title. */
    private fun ebootSearch(game: Game) = game.title.takeIf { game.fileName.equals("EBOOT.PBP", true) }

    /**
     * For PSP games, which [GameLibrary] lists: downloads what each lacks into its Game Media folder,
     * as a scan does for other consoles' games, telling the listener as art arrives. A movie or music
     * is only looked for where the disc has none of its own.
     */
    fun complete(games: List<Game>) {
        val gen = ++completeGen
        io.execute {
            var changed = 0
            for (g in games) {
                if (gen != completeGen) return@execute
                val dir = g.mediaDir.apply { mkdirs() }
                val meta = Meta(dir)
                val skip = HashSet<String>()
                if (g.asset("ICON1.PMF") != null) skip += MOVIE
                if (g.asset("SND0.AT3") != null) skip += MUSIC
                fun files() = dir.listFiles()?.map { it.name + it.lastModified() }?.toSet()
                val before = files()
                try {
                    fetchMissing(dir, meta, meta.search ?: g.title, g.fileName.substringBeforeLast('.'), skip)
                    fetchScreenScraper(dir, meta, g.fileName, g.size, meta.search ?: ebootSearch(g), skip)
                } catch (e: Sgdb.Offline) {
                    meta.save(); break // no network: the next scan tries again
                } catch (e: ScreenScraper.Offline) {
                    meta.save(); break
                } catch (e: ArtSources.Offline) {
                    meta.save(); break
                } catch (e: Exception) {
                    Log.w(TAG, "PSP art: ${e.javaClass.simpleName}")
                }
                meta.save()
                if (files() != before && ++changed >= 3) { changed = 0; main.post { listener?.invoke() } }
            }
            if (changed > 0) main.post { listener?.invoke() }
        }
    }

    /**
     * Forgets which sources were already asked for what every game still lacks, so the next scan asks
     * them again (after a new key, or when a database has since added the game); then [done].
     */
    fun forgetMissing(done: () -> Unit) = io.execute {
        val root = mediaDir("x").parentFile
        root?.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val meta = Meta(dir)
            for (kind in listOf(ICON, BACKDROP, MOVIE, MUSIC)) if (file(dir, kind) == null && !meta.manual(kind)) meta.clearTried(kind)
            meta.save()
        }
        ssRestUntil = 0L
        main.post(done)
    }

    // ---------------------------------------------------------------- △ › Game Media

    /** What a game has: for each kind, where it came from ("manual", a source's key, or null if none); its search name. */
    class MediaInfo(val sources: Map<String, String?>, val searchName: String?)

    fun mediaInfo(game: Game, done: (MediaInfo) -> Unit) = io.execute {
        val dir = game.mediaDir
        val meta = Meta(dir)
        val m = listOf(ICON, BACKDROP, MOVIE, MUSIC).associateWith { k ->
            when {
                file(dir, k) == null -> null
                meta.manual(k) -> "manual"
                else -> meta.source(k) ?: "auto"
            }
        }
        val info = MediaInfo(m, meta.search)
        main.post { done(info) }
    }

    /** One picture or video to choose from: [thumb] is its small preview, [media] set for ScreenScraper's. */
    class Choice(val url: String, val thumb: String?, val label: String, val media: ScreenScraper.Media? = null)

    /**
     * Every choice of [kind] for [game] from every source the player is signed in to, in one list;
     * null when none of them could be reached.
     */
    fun onlineChoices(game: Game, kind: String, done: (List<Choice>?) -> Unit) = io.execute {
        val meta = Meta(game.mediaDir)
        val title = meta.search ?: game.title
        val out = ArrayList<Choice>()
        var asked = 0
        var answered = 0
        val key = sgdbKey()
        if (key != null && kind != MUSIC) {
            asked++
            try {
                val id = meta.sgdbGame ?: Sgdb.findGame(key, title)?.also { meta.sgdbGame = it; meta.save() }
                id?.let { Sgdb.images(key, it, sgdbKind(kind)) }.orEmpty().take(20).forEachIndexed { i, img ->
                    out += Choice(img.url, img.thumb, "SteamGridDB ${i + 1}" + (if (img.width > 0) "   ${img.width} × ${img.height}" else ""))
                }
                answered++
            } catch (e: Exception) {}
        }
        if (kind == ICON || kind == BACKDROP) for (src in artSources()) {
            asked++
            try {
                val art = src.find(console, title)
                (if (kind == ICON) art?.icon else art?.backdrop).orEmpty().take(12).forEachIndexed { i, u ->
                    out += Choice(u, u, "${src.label} ${i + 1}")
                }
                answered++
            } catch (e: Exception) {}
        }
        val ss = screenScraper()
        if (ss != null && kind == MOVIE && ScreenScraper.systemId(console) != null) {
            asked++
            try {
                val media = ScreenScraper.media(ss.login, console, game.fileName, game.size, meta.search ?: ebootSearch(game))
                val types = when (kind) {
                    ICON -> ScreenScraper.ICON_TYPES
                    BACKDROP -> ScreenScraper.BACKDROP_TYPES
                    else -> ScreenScraper.VIDEO_TYPES
                }
                for (m in ScreenScraper.all(media, types)) {
                    val what = when (m.type) {
                        "sstitle" -> "title screen"; "ss" -> "screenshot"; "fanart" -> "fan art"
                        else -> if (kind == MUSIC) "video's sound" else "video"
                    }
                    val region = if (m.region.isNotEmpty()) " (${m.region})" else ""
                    val video = m.type.startsWith("video")
                    out += Choice(m.url, if (video) null else m.url + "&maxwidth=320", "ScreenScraper $what$region", m)
                }
                answered++
            } catch (e: Exception) {}
        }
        val result = if (asked > 0 && answered == 0) null else out
        main.post { done(result) }
    }

    /** Uses [choice] as [kind] of [game] (kept as the player's own pick); [done] says whether it worked. */
    fun chooseOnline(game: Game, kind: String, choice: Choice, done: (Boolean) -> Unit) = io.execute {
        val dir = game.mediaDir
        val meta = Meta(dir)
        val before = file(dir, kind)?.let { it.name + it.lastModified() }
        val ok = try {
            val m = choice.media
            if (m != null) saveFromScreenScraper(dir, meta, listOf(m), listOf(kind)) else save(dir, kind, choice.url)
            val now = file(dir, kind)
            now != null && now.name + now.lastModified() != before
        } catch (e: Exception) {
            Log.w(TAG, "Could not use that choice: ${e.javaClass.simpleName}")
            false
        }
        if (ok) { meta.setManual(kind, true); meta.save() }
        main.post { done(ok) }
    }

    /** △ › Game Media › Search Name: looks the game up by [name] (empty = its own) from now on, from every source. */
    fun setSearchName(game: Game, name: String?, done: () -> Unit) = io.execute {
        val meta = Meta(game.mediaDir)
        meta.search = name?.ifBlank { null }
        meta.sgdbGame = null
        forget(game.mediaDir, meta)
        main.post(done)
    }

    /** △ › Game Media › Find Missing Media: the next scan asks every source again for what [game] lacks. */
    fun forgetMissing(game: Game, done: () -> Unit) = io.execute {
        forget(game.mediaDir, Meta(game.mediaDir))
        ssRestUntil = 0L
        main.post(done)
    }

    private fun forget(dir: File, meta: Meta) {
        for (kind in listOf(ICON, BACKDROP, MOVIE, MUSIC)) if (file(dir, kind) == null && !meta.manual(kind)) meta.clearTried(kind)
        meta.save()
    }

    // ---------------------------------------------------------------- music folder

    /** A song in the music folder: the words of its name and of the folder it is in, to match games by. */
    private class Song(val uri: Uri, val name: String, val size: Long, val modified: Long, val words: List<String>, val folderWords: List<String>)

    /** The songs of the current scan's music folder. */
    @Volatile private var songs: List<Song> = emptyList()

    private fun songsIn(tree: Uri): List<Song> {
        val out = ArrayList<Song>()
        fun go(docId: String, folderWords: List<String>, depth: Int) {
            val cols = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            )
            ctx.contentResolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId), cols, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    if (c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        if (depth < 3) go(c.getString(0), words(name), depth + 1)
                    } else if (name.substringAfterLast('.', "").lowercase() in AUDIO) {
                        out += Song(DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)), name, c.getLong(3), c.getLong(4),
                            words(name.substringBeforeLast('.')), folderWords)
                    }
                }
            }
        }
        go(DocumentsContract.getTreeDocumentId(tree), emptyList(), 0)
        return out.sortedBy { it.name.lowercase() } // track 01 before track 02
    }

    /**
     * Copies in the song matching [title], unless the player chose this game's music themselves. A song
     * matches when its name, or the folder it is in, starts with the title's words, and doesn't go on
     * with a sequel number: "God of War" takes "God of War - Main Theme", not "God of War II".
     */
    private fun matchMusic(dir: File, meta: Meta, title: String) {
        if (meta.manual(MUSIC)) return
        val want = words(title)
        if (want.isEmpty()) return
        val song = songs.firstOrNull { startsWithTitle(it.words, want) } ?: songs.firstOrNull { startsWithTitle(it.folderWords, want) } ?: return
        // "clip": songs copied whole by earlier versions are cut down once.
        val signature = "clip:${song.name}:${song.size}:${song.modified}"
        if (meta.musicFrom == signature && file(dir, MUSIC) != null) return
        try {
            saveClip(dir, song.uri)
            meta.musicFrom = signature
            meta.setSource(MUSIC, "folder")
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy ${song.name}", e)
        }
    }

    private fun startsWithTitle(have: List<String>, want: List<String>): Boolean {
        if (have.size < want.size || have.subList(0, want.size) != want) return false
        val next = have.getOrNull(want.size) ?: return true
        return next !in SEQUELS && next.toIntOrNull() == null
    }

    private fun sgdbKind(kind: String) = when (kind) {
        ICON -> Sgdb.Kind.ICON
        BACKDROP -> Sgdb.Kind.BACKDROP
        else -> Sgdb.Kind.MOVIE
    }

    /** Downloads [url] as [kind] in [dir], replacing the old one. False if there was nothing there. */
    private fun save(dir: File, kind: String, url: String): Boolean {
        val bytes = fetch(url) ?: throw Sgdb.Offline()
        if (bytes.isEmpty()) return false
        val ext = url.substringBefore('?').substringAfterLast('.', "png").lowercase().take(5)
        replace(dir, kind, ext) { it.writeBytes(bytes) }
        return true
    }

    // ---------------------------------------------------------------- the player's choices

    /** Copies the file at [uri] (named [name]) in as [kind] of [game], deleting the one before it. */
    fun chooseFile(game: Game, kind: String, uri: Uri, name: String, clipStartMs: Long = 0L,
                   clipSeconds: Int = MusicClip.SECONDS, done: (Boolean) -> Unit) = io.execute {
        val ok = try {
            val ext = name.substringAfterLast('.', "").lowercase()
            if (kind == MUSIC) {
                saveClip(game.mediaDir, uri, clipStartMs * 1000L, clipSeconds)
            } else if (kind == MOVIE && ext !in ANIMATED_PICTURES) {
                // A video: like the PSP's ICON1, a short clip, not the whole thing.
                replace(game.mediaDir, MOVIE, "mp4") { out ->
                    if (!MovieClip.make(ctx, uri, out)) throw java.io.IOException("This video can't be read")
                }
            } else {
                replace(game.mediaDir, kind, ext.ifEmpty { "bin" }) { out ->
                    ctx.contentResolver.openInputStream(uri)!!.use { input -> out.outputStream().use { input.copyTo(it) } }
                }
            }
            true
        } catch (e: Exception) {
            Log.w(TAG, "Could not copy $name", e)
            false
        }
        if (ok) Meta(game.mediaDir).apply { setManual(kind, true) }.save()
        main.post { done(ok) }
    }

    /** Goes back to the downloaded [kind] for [game] (or none, for music). */
    fun useAutomatic(game: Game, kind: String, done: () -> Unit) = io.execute {
        file(game.mediaDir, kind)?.delete()
        Meta(game.mediaDir).apply { setManual(kind, false); clearTried(kind) }.save()
        main.post(done)
    }

    /** Small pictures for a list of choices, fetched off the main thread. */
    fun thumbnails(urls: List<String>, done: (List<android.graphics.Bitmap?>) -> Unit) = io.execute {
        // Several at once: one by one, a page of choices takes many seconds.
        val pool = Executors.newFixedThreadPool(6)
        val out = try {
            fun one(u: String) = if (u.isEmpty()) null else fetch(u)?.takeIf { it.isNotEmpty() }?.let { b ->
                android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size)
            }
            // ScreenScraper's, one at a time: a free account may only have one request open.
            val ss = urls.indices.filter { urls[it].contains("screenscraper") }
            val ssTask = java.util.concurrent.Callable { ss.associateWith { one(urls[it]) } }
            val tasks = urls.indices.map { i ->
                java.util.concurrent.Callable { if (i in ss) null else one(urls[i]) }
            }
            val ssResult = pool.submit(ssTask)
            val rest = pool.invokeAll(tasks).map { try { it.get() } catch (e: Exception) { null } }
            val ssMap = try { ssResult.get() } catch (e: Exception) { emptyMap() }
            rest.mapIndexed { i, b -> if (i in ss) ssMap[i] else b }
        } finally {
            pool.shutdown()
        }
        main.post { done(out) }
    }

    // ---------------------------------------------------------------- files

    /** Music picked before clips were made (a whole song, not an .m4a clip) is cut down to a clip once. */
    private fun clipOldMusic(dir: File) {
        val old = file(dir, MUSIC)?.takeIf { it.extension.lowercase() != "m4a" } ?: return
        val copy = File(dir, ".music.old").also { old.renameTo(it) }
        try {
            saveClip(dir, Uri.fromFile(copy))
            copy.delete()
        } catch (e: Exception) {
            Log.w(TAG, "Could not clip ${old.name}", e)
            copy.renameTo(old) // keep it as it was
        }
    }

    /** Saves a [MusicClip] of [uri] as the game's music, as the PSP keeps a short loop, not a whole song. */
    private fun saveClip(dir: File, uri: Uri, startUs: Long = 0L, seconds: Int = MusicClip.SECONDS) {
        replace(dir, MUSIC, "m4a") { out ->
            if (!MusicClip.make(ctx, uri, out, startUs, seconds)) throw java.io.IOException("This audio can't be read")
        }
    }

    /** Writes the new [kind] file, then removes any other [kind].* that was there. */
    private fun replace(dir: File, kind: String, ext: String, write: (File) -> Unit) {
        dir.mkdirs()
        val tmp = File(dir, ".$kind.tmp")
        write(tmp)
        dir.listFiles()?.filter { it.name.startsWith("$kind.") }?.forEach { it.delete() }
        tmp.renameTo(File(dir, "$kind.$ext"))
    }

    /** What the folder records: the disc ID, the SteamGridDB game, where each file came from. */
    private class Meta(dir: File) {
        private val file = File(dir, "info.json")
        private val json = try { JSONObject(file.readText()) } catch (e: Exception) { JSONObject() }
        var id: String?
            get() = json.optString("id").ifEmpty { null }
            set(v) { json.put("id", v ?: "") }
        /** The name the player gave for looking the game up, when its own didn't find it; null = its own. */
        var search: String?
            get() = json.optString("search").ifEmpty { null }
            set(v) { json.put("search", v ?: "") }
        var sgdbGame: Int?
            get() = json.optInt("sgdbGame", -1).takeIf { it >= 0 }
            set(v) { json.put("sgdbGame", v ?: -1) }
        fun manual(kind: String) = json.optJSONObject("manual")?.optBoolean(kind) == true
        fun setManual(kind: String, on: Boolean) = obj("manual").put(kind, on)
        fun source(kind: String): String? = json.optJSONObject("source")?.optString(kind)?.ifEmpty { null }
        fun setSource(kind: String, src: String) = obj("source").put(kind, src)
        fun tried(kind: String, src: String) = json.optJSONObject("tried")?.optBoolean("$kind:$src") == true
        fun setTried(kind: String, src: String) = obj("tried").put("$kind:$src", true)
        /** The music-folder song last copied in, to notice when it changes. */
        var musicFrom: String?
            get() = json.optString("musicFrom").ifEmpty { null }
            set(v) { json.put("musicFrom", v ?: "") }
        fun clearTried(kind: String) {
            obj("tried").remove("$kind:$SGDB"); obj("tried").remove("$kind:$LIBRETRO"); obj("source").remove(kind)
        }
        private fun obj(name: String): JSONObject = json.optJSONObject(name) ?: JSONObject().also { json.put(name, it) }
        fun save() = try { file.writeText(json.toString()) } catch (e: Exception) {}
    }

    private val libretroSystem get() = console.libretro.orEmpty()

    private fun libretro(kind: String, base: String): String {
        // libretro-thumbnails replaces these characters in its file names.
        val name = base.replace(Regex("""[&*/:`<>?\\|"]"""), "_")
        val path = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        return "https://raw.githubusercontent.com/libretro-thumbnails/$libretroSystem/master/$kind/$path.png"
    }

    /** The bytes at [url]; empty if there is no such file; null if it couldn't be reached. */
    private fun fetch(url: String): ByteArray? = try {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "XMB-Launcher")
        try {
            when (c.responseCode) {
                200 -> c.inputStream.use { s -> s.readBytes().takeIf { it.size < 64 * 1024 * 1024 } ?: ByteArray(0) }
                else -> ByteArray(0)
            }
        } finally {
            c.disconnect()
        }
    } catch (e: FileNotFoundException) {
        ByteArray(0)
    } catch (e: Exception) {
        // ScreenScraper's links carry the sign-in: never logged.
        Log.w(TAG, "Download failed: " + if (url.contains("screenscraper")) "(ScreenScraper)" else url, e)
        null
    }

    private fun sha1(s: String): String =
        MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)

    companion object {
        private const val TAG = "DiscLibrary"
        private const val OFFLINE_RETRIES = 10
        /** Movies kept as they are: moving pictures play as they come, with no clip to make. */
        private val ANIMATED_PICTURES = setOf("gif", "webp", "png", "apng")
        private val AUDIO = setOf("mp3", "ogg", "m4a", "aac", "wav", "flac", "opus")
        private val SEQUELS = setOf("ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "2", "3", "4", "5", "6")

        /** Lower-case words of a name, without punctuation or bracketed tags: "God of War (USA)" → god, of, war. */
        fun words(name: String): List<String> =
            name.lowercase().replace(Regex("""[(\[][^)\]]*[)\]]"""), " ").split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
        private const val OFFLINE_RETRY_MS = 60_000L
        const val ICON = "icon"
        const val BACKDROP = "backdrop"
        const val MUSIC = "music"
        const val MOVIE = "movie"
        private const val SGDB = "sgdb"
        private const val SS = "ss"
        private const val SS_REST_MS = 30 * 60_000L
        private const val LIBRETRO = "libretro"
        private const val APP_TILE = "app"

        /** Whether the player chose [kind] of the game whose media folder is [dir] themselves. */
        fun isManual(dir: File, kind: String): Boolean = try {
            JSONObject(File(dir, "info.json").readText()).optJSONObject("manual")?.optBoolean(kind) == true
        } catch (e: Exception) {
            false
        }

        /** The [kind] file in a game's folder, whatever its format. */
        fun file(dir: File, kind: String): File? =
            dir.listFiles()?.firstOrNull { it.name.startsWith("$kind.") && !it.name.endsWith(".tmp") && it.length() > 0 }

        /** "Final Fantasy X (USA)" → "Final Fantasy X": region, version and disc tags go. */
        fun cleanTitle(base: String): String =
            Regex("""\s*[(\[][^)\]]*[)\]]""").replace(base, "").trim().ifEmpty { base }

        private val DISC = Regex("""\s*[(\[]\s*(Disc|CD)\s*(\d+)[^)\]]*[)\]]""", RegexOption.IGNORE_CASE)

        private val SWITCH_ID = Regex("(?<![0-9a-fA-F])01[0-9a-fA-F]{14}(?![0-9a-fA-F])")
        private val SWITCH_VERSION = Regex("[\\[(]v(\\d+)[\\])]", RegexOption.IGNORE_CASE)
        private val SWITCH_EXTRA = Regex("[\\[(](UPD|Update|DLC|AddOn|Add-On)\\b", RegexOption.IGNORE_CASE)
        private val TRACK = Regex("""\s*[(\[]\s*Track\s*\d+\s*[)\]]""", RegexOption.IGNORE_CASE)

        /** Which file of a game is listed when it has several: the first that is present. */
        private val FORMATS = listOf("m3u", "cue", "chd", "pbp", "iso", "cso", "gz", "ecm", "img", "bin")

        /** "Resident Evil 2 (USA) (Disc 2)" or "Castlevania (USA) (Track 1)" → the game's name alone. */
        fun withoutDisc(base: String) = TRACK.replace(DISC.replace(base, ""), "").trim()

        private fun discNumber(name: String) = DISC.find(name)?.groupValues?.get(2)?.toIntOrNull() ?: 0
    }
}
