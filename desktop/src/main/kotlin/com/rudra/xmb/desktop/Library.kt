package com.rudra.xmb.desktop

import com.rudra.xmb.Console
import com.rudra.xmb.Game
import com.rudra.xmb.SaveInfo
import com.rudra.xmb.psp.ChannelSource
import com.rudra.xmb.psp.GameImage
import com.rudra.xmb.psp.ParamSfo
import java.awt.image.BufferedImage
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import javax.imageio.ImageIO

/**
 * Finds games in the chosen folders, in the background: PC game shortcuts and console games of every
 * kind, sorted into consoles as the Android app lists them. Each game's pictures are made ready as
 * files (from the disc, Steam's own art, or the program's icon), as the shared menu loads them.
 */
class Library(private val onChange: () -> Unit) {
    @Volatile var games: List<Game> = emptyList()
        private set
    @Volatile var scanning = false
        private set
    /** Emulator programs seen while scanning (shortcuts to them, or the programs themselves). */
    val foundEmulators = ConcurrentHashMap<String, File>()

    private val io = Executors.newSingleThreadExecutor { Thread(it, "scan").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    @Volatile private var generation = 0

    fun scan() {
        val gen = ++generation
        scanning = true
        onChange()
        io.execute {
            GameMusic.index(Config.musicFolder?.let { File(it) })
            val found = ArrayList<Game>()
            val seen = HashSet<String>()
            var lastPost = 0L
            for (folder in Config.folders) {
                val root = File(folder)
                if (!root.isDirectory) continue
                try {
                    walk(root, 0, Config.folderConsole(folder) ?: guess(root)) { g ->
                        if (gen == generation && seen.add(g.id)) {
                            found += GameMedia.apply(g)
                            val now = System.currentTimeMillis()
                            if (now - lastPost > 400) { lastPost = now; games = sorted(found); onChange() }
                        }
                    }
                } catch (e: Exception) {
                    System.err.println("Scan of $folder failed: $e")
                }
            }
            if (gen == generation) {
                games = sorted(found); scanning = false; onChange()
                GameMedia.fetchMissing(games) { if (gen == generation) reapply() }
            }
            System.err.println("Scan: ${found.size} games")
        }
    }

    fun games(c: Console) = games.filter { it.console == c }

    /** Puts each game's Game Media in place again, after a choice or a download. */
    fun reapply() {
        games = games.map { GameMedia.apply(it) }
        onChange()
    }

    private fun sorted(l: List<Game>) = l.sortedBy { it.originalTitle.lowercase() }

    /** A folder's name tells what its .iso files are: "PSP Games", "PS2", "GameCube"... */
    private fun guess(dir: File, parent: Console? = null): Console? {
        val n = dir.name.lowercase()
        return when {
            "psp" in n -> Console.PSP
            "ps2" in n || "playstation 2" in n -> Console.PS2
            "ps1" in n || "psx" in n || "playstation 1" in n -> Console.PS1
            "ps3" in n -> Console.PS3
            "gamecube" in n || n == "gc" -> Console.GAMECUBE
            n == "wii" || n.startsWith("wii ") && "wii u" !in n -> Console.WII
            else -> parent
        }
    }

    private fun walk(dir: File, depth: Int, hint: Console?, add: (Game) -> Unit) {
        val children = dir.listFiles() ?: return
        // A PS3 game folder, as dumped from the disc: PS3_GAME holds its picture, icon and name.
        File(dir, "PS3_GAME/PARAM.SFO").takeIf { it.isFile }?.let { ps3(dir, it)?.let(add); return }
        // A Wii U game folder (code, content, meta); updates and DLC have the same shape.
        File(dir, "meta/meta.xml").takeIf { it.isFile && File(dir, "code").isDirectory }?.let { wiiu(dir, it)?.let(add); return }
        for (f in children.sortedBy { it.name.lowercase() }) {
            if (f.isDirectory) {
                if (depth < 5 && !f.name.startsWith(".") && !f.name.equals("\$RECYCLE.BIN", true)) walk(f, depth + 1, guess(f, hint), add)
                continue
            }
            val ext = f.extension.lowercase()
            try {
                when {
                    ext == "lnk" || ext == "url" -> pc(f)?.let(add)
                    ext == "exe" -> noteEmulator(f)
                    ext in DISC_EXTS -> disc(f, hint)?.let(add)
                    else -> ROM_CONSOLES.firstOrNull { ext in it.extensions && ext != "zip" && ext != "7z" }
                        ?.let { c -> add(Game("${c.key}/${f.name}", c, cleanTitle(f.nameWithoutExtension), f, null, size = f.length())) }
                }
            } catch (e: Exception) {
                System.err.println("Could not read ${f.name}: $e")
            }
        }
    }

    // ---------------------------------------------------------------- PC games

    private fun pc(f: File): Game? {
        val s = Shortcuts.read(f) ?: return null
        val target = s.target
        if (target != null) {
            if (!target.exists()) return null // the game was uninstalled: the shortcut is left over
            if (noteEmulator(target)) return null
        }
        val title = cleanTitle(f.nameWithoutExtension.replace(Regex("""(?i)(\.exe)?\s*-\s*shortcut$"""), "").replace(Regex("""(?i)\.exe$"""), ""))
        fun plain(t: String) = t.lowercase().filter { it.isLetterOrDigit() }
        if (TOOLS.any { plain(title) == plain(it) }) return null
        val steam = s.url?.let { Regex("""steam://rungameid/(\d+)""").find(it)?.groupValues?.get(1) }
            ?: target?.let { steamIdFor(it) }
        val key = sha1(f.path)
        val icon = steam?.let { steamArt(it, "header.jpg") } ?: exeIcon(f, s, key)
        val backdrop = steam?.let { steamArt(it, "library_hero.jpg") }
        return Game("windows/${f.name}", Console.WINDOWS, title, f, icon, pic1 = backdrop, steamId = steam, size = target?.length() ?: 0L)
    }

    /** True if [exe] is an emulator (remembered for its consoles). */
    private fun noteEmulator(exe: File): Boolean {
        val e = Emulators.byExe(exe.name) ?: return false
        foundEmulators.putIfAbsent(e.key, exe)
        return true
    }

    /** A game installed by Steam: its folder name is in an appmanifest next to steamapps\common. */
    private fun steamIdFor(exe: File): String? {
        var d: File? = exe.parentFile
        while (d != null && d.parentFile != null) {
            if (d.parentFile.name.equals("common", true) && d.parentFile.parentFile?.name.equals("steamapps", true)) {
                val apps = d.parentFile.parentFile
                return manifests.getOrPut(apps.path) { readManifests(apps) }[d.name.lowercase()]
            }
            d = d.parentFile
        }
        return null
    }

    private val manifests = HashMap<String, Map<String, String>>()

    private fun readManifests(steamapps: File): Map<String, String> =
        steamapps.listFiles { f -> f.name.startsWith("appmanifest_") && f.name.endsWith(".acf") }?.mapNotNull { f ->
            val text = f.readText()
            val id = Regex(""""appid"\s+"(\d+)"""").find(text)?.groupValues?.get(1)
            val dir = Regex(""""installdir"\s+"([^"]+)"""").find(text)?.groupValues?.get(1)
            if (id != null && dir != null) dir.lowercase() to id else null
        }?.toMap() ?: emptyMap()

    /** Steam's own art for app [id]: from Steam's local cache when it has it, else downloaded once. */
    private fun steamArt(id: String, name: String): File? {
        for (root in STEAM_ROOTS) {
            File(root, "appcache/librarycache/$id/$name").takeIf { it.isFile }?.let { return it }
            File(root, "appcache/librarycache/${id}_${name.removeSuffix(".jpg")}.jpg").takeIf { it.isFile }?.let { return it }
        }
        val cached = File(Config.cache, "steam-$id-$name")
        if (cached.isFile) return cached
        val missing = File(Config.cache, "steam-$id-$name.missing")
        if (missing.isFile && System.currentTimeMillis() - missing.lastModified() < 7L * 24 * 3600 * 1000) return null
        return try {
            val c = java.net.URI("https://cdn.cloudflare.steamstatic.com/steam/apps/$id/$name").toURL().openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 6000; c.readTimeout = 15000
            if (c.responseCode != 200) { missing.writeText(""); return null }
            val bytes = c.inputStream.use { it.readBytes() }
            cached.writeBytes(bytes)
            cached
        } catch (e: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- console games

    /** An .iso or the like: a PSP game (read for its pictures), else a PS2/PS1 disc or the folder's console. */
    private fun disc(f: File, hint: Console?): Game? {
        val ext = f.extension.lowercase()
        if (ext in setOf("iso", "cso", "pbp") && hint != Console.PS2 && hint != Console.PS1 && hint != Console.GAMECUBE && hint != Console.WII) {
            psp(f)?.let { return it }
        }
        if (hint == Console.PSP) return null // not a PSP game after all
        if (ext == "bin" && hint == null) return null // a CD track, not a game by itself
        if (ext == "bin" && File(f.parentFile, f.nameWithoutExtension + ".cue").isFile) return null
        val c = when {
            ext in setOf("gcm", "rvz", "wbfs", "gcz", "ciso") -> hint?.takeIf { it == Console.WII } ?: Console.GAMECUBE
            ext == "iso" && isGameCube(f) -> Console.GAMECUBE
            hint == Console.PS1 || ext == "cue" || ext == "m3u" || ext == "pbp" -> Console.PS1
            hint != null -> hint
            ext == "iso" || ext == "chd" || ext == "cso" -> Console.PS2
            else -> return null
        }
        return Game("${c.key}/${f.name}", c, cleanTitle(f.nameWithoutExtension.removeSuffix(".iso")), f, null, size = f.length())
    }

    private fun isGameCube(f: File): Boolean = try {
        FileInputStream(f).use { s ->
            val b = ByteArray(0x20)
            s.read(b)
            fun be(o: Int) = ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)
            be(0x1C) == 0xC2339F3D.toInt() || be(0x18) == 0x5D1C9EA3
        }
    } catch (e: Exception) { false }

    /** A PSP game: its pictures and name are pulled out of the image once and kept in the cache. */
    private fun psp(f: File): Game? {
        val key = sha1("${f.path}|${f.length()}|${f.lastModified()}")
        val dir = File(Config.cache, "psp-$key")
        val titleFile = File(dir, "title.txt")
        val idFile = File(dir, "id.txt")
        // "snd": folders read before game music was kept are read again once, for their SND0.AT3.
        val sndMark = File(dir, "snd.v1")
        // "icon1": and again for the animated icon (ICON1.PMF).
        val icon1Mark = File(dir, "icon1.v1")
        if (!titleFile.isFile || !sndMark.isFile || !icon1Mark.isFile) {
            val assets = try {
                ChannelSource(FileInputStream(f)).use { GameImage.extract(it, f.name) }
            } catch (e: Exception) {
                return null // not a PSP image
            }
            dir.mkdirs()
            assets.icon0?.let { File(dir, "ICON0.PNG").writeBytes(it) }
            assets.pic0?.let { File(dir, "PIC0.PNG").writeBytes(it) }
            assets.pic1?.let { File(dir, "PIC1.PNG").writeBytes(it) }
            assets.snd0?.let { File(dir, "SND0.AT3").writeBytes(it) }
            assets.icon1?.let { File(dir, "ICON1.PMF").writeBytes(it) }
            sndMark.writeText("")
            icon1Mark.writeText("")
            idFile.writeText((assets.sfo["DISC_ID"] as? String).orEmpty())
            val t = (assets.sfo["TITLE"] as? String)?.takeIf { it.isNotBlank() } ?: cleanTitle(f.nameWithoutExtension)
            titleFile.writeText(t)
        }
        fun pic(n: String) = File(dir, n).takeIf { it.isFile }
        return Game(
            "psp/${f.name}", Console.PSP, titleFile.readText().replace('\n', ' '), f, pic("ICON0.PNG"), pic("PIC0.PNG"), pic("PIC1.PNG"),
            discId = if (idFile.isFile) idFile.readText() else "", size = f.length(), snd0 = pic("SND0.AT3"),
            icon1 = pic("ICON1.PMF"),
        )
    }

    private fun ps3(dir: File, sfo: File): Game? {
        val m = ParamSfo.parse(sfo.readBytes())
        val title = (m["TITLE"] as? String)?.replace('\n', ' ')?.takeIf { it.isNotBlank() } ?: cleanTitle(dir.name)
        val eboot = File(dir, "PS3_GAME/USRDIR/EBOOT.BIN")
        val g = File(dir, "PS3_GAME")
        fun pic(n: String) = File(g, n).takeIf { it.isFile }
        return Game("ps3/${dir.name}", Console.PS3, title, if (eboot.isFile) eboot else dir, pic("ICON0.PNG"), pic("PIC0.PNG"), pic("PIC1.PNG"),
            discId = (m["TITLE_ID"] as? String).orEmpty(), snd0 = pic("SND0.AT3"))
    }

    private fun wiiu(dir: File, meta: File): Game? {
        val xml = meta.readText()
        val titleId = Regex("""<title_id[^>]*>([0-9A-Fa-f]+)</title_id>""").find(xml)?.groupValues?.get(1) ?: ""
        if (titleId.length >= 8 && !titleId.startsWith("00050000")) return null // an update or DLC
        // Updates carry the game's own ID in meta.xml; their folders say what they are.
        val path = dir.path.lowercase()
        if (Regex("""[\\/](updates?|dlc)[\\/]""").containsMatchIn(path) || Regex("""\[0005000[ce]""").containsMatchIn(path)) return null
        val name = Regex("""<longname_en[^>]*>([^<]*)</longname_en>""").find(xml)?.groupValues?.get(1)
            ?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: cleanTitle(dir.name)
        val rpx = File(dir, "code").listFiles { f -> f.extension.equals("rpx", true) }?.firstOrNull() ?: return null
        val key = sha1(dir.path)
        fun tga(n: String, out: String): File? {
            val o = File(Config.cache, "wiiu-$key-$out.png")
            if (o.isFile) return o
            val img = Tga.read(File(dir, "meta/$n")) ?: return null
            return try { ImageIO.write(img, "png", o); o } catch (e: Exception) { null }
        }
        return Game("wiiu/${dir.name}", Console.WIIU, name, rpx, tga("iconTex.tga", "icon"), pic1 = tga("bootTvTex.tga", "tv"))
    }

    // ---------------------------------------------------------------- saved data

    /** PPSSPP's saves: the chosen SAVEDATA folder, or the one next to a PPSSPP found while scanning. */
    fun saveFolder(): File? {
        Config.saveFolder?.let { return File(it).takeIf { f -> f.isDirectory } }
        val exe = foundEmulators["ppsspp"]
        val candidates = listOfNotNull(
            exe?.parentFile?.let { File(it, "memstick/PSP/SAVEDATA") },
            File(System.getProperty("user.home"), "Documents/PPSSPP/PSP/SAVEDATA"),
        )
        return candidates.firstOrNull { it.isDirectory }
    }

    /** The saves in [folder], newest first, as games for the Saved Data Utility. */
    fun saves(folder: File): List<Game> = (folder.listFiles { f -> f.isDirectory } ?: emptyArray()).mapNotNull { d ->
        val sfo = File(d, "PARAM.SFO").takeIf { it.isFile } ?: return@mapNotNull null
        val m = try { ParamSfo.parse(sfo.readBytes()) } catch (e: Exception) { return@mapNotNull null }
        val title = (m["TITLE"] as? String)?.replace('\n', ' ')?.takeIf { it.isNotBlank() } ?: d.name
        val saveTitle = (m["SAVEDATA_TITLE"] as? String)?.replace('\n', ' ').orEmpty()
        val detail = (m["SAVEDATA_DETAIL"] as? String).orEmpty()
        val files = d.listFiles() ?: emptyArray()
        val modified = files.maxOfOrNull { it.lastModified() } ?: d.lastModified()
        fun pic(n: String) = File(d, n).takeIf { it.isFile }
        Game("save/${d.name}", Console.PSP, title, d, pic("ICON0.PNG"), pic("PIC0.PNG"), pic("PIC1.PNG"),
            save = SaveInfo(d, d.name, saveTitle, detail, modified), size = files.sumOf { it.length() })
    }.sortedByDescending { it.save!!.modified }

    companion object {
        private val DISC_EXTS = setOf("iso", "cso", "pbp", "chd", "cue", "m3u", "bin", "img", "gcm", "rvz", "wbfs", "gcz", "ciso")

        /** Consoles whose games are single files with their own kind of name. */
        private val ROM_CONSOLES = listOf(
            Console.N64, Console.NES, Console.SNES, Console.GB, Console.GBC, Console.GBA, Console.NDS, Console.N3DS,
            Console.SWITCH, Console.WIIU, Console.GENESIS, Console.SMS, Console.GG, Console.S32X, Console.PCE,
            Console.NGP, Console.A2600, Console.A7800, Console.LYNX, Console.JAGUAR, Console.VB, Console.WSWAN,
        )

        private val STEAM_ROOTS = listOf(File("C:\\Program Files (x86)\\Steam"), File("C:\\Program Files\\Steam")).filter { it.isDirectory }

        /** Launchers and tools that are often among game shortcuts but aren't games. */
        private val TOOLS = listOf(
            "Steam", "Epic Games Launcher", "GeForce Experience", "CurseForge", "ModOrganizer", "Mod Organizer",
            "Controller Companion", "UniversalPauseButton_x64", "UniversalPauseButton", "Ubisoft Connect", "EA", "EA app",
            "Battle.net", "GOG Galaxy", "Discord", "Ruffle", "Xbox", "Rockstar Games Launcher",
        )

        /** "God of War (USA) (En,Fr)" → "God of War"; dots and underscores as spaces. */
        fun cleanTitle(s: String): String {
            val t = Regex("""\s*[(\[][^)\]]*[)\]]""").replace(s, "").trim()
            val spaced = if (' ' !in t && ('.' in t || '_' in t)) t.replace('.', ' ').replace('_', ' ') else t
            return spaced.replace("®", "").replace("™", "").trim().ifEmpty { s }
        }

        /** The program's own icon, large, saved as a picture for the menu. */
        fun exeIcon(f: File, s: Shortcut, key: String): File? {
            val out = File(Config.cache, "icon5-$key.png")
            if (out.isFile) return out
            val src = s.iconPath?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { File(expandEnv(it)) }?.takeIf { it.isFile } ?: s.target?.takeIf { it.isFile } ?: f
            // Some programs have no icon at the size asked: Windows then gives its blank page, and Java
            // sometimes its own stand-in. Smaller sizes are tried before giving up.
            val img = (if (src.extension.lowercase() in setOf("exe", "ico", "dll")) ExeIcon.read(src) else null)
                ?: listOf(256, 128, 64, 48, 32).firstNotNullOfOrNull { n -> systemIcon(src, n)?.takeIf { !isBlankPage(it, n) } }
                ?: return null
            return try { ImageIO.write(img, "png", out); out } catch (e: Exception) { null }
        }

        private val view by lazy { javax.swing.filechooser.FileSystemView.getFileSystemView() }

        private fun systemIcon(f: File, n: Int): BufferedImage? {
            val icon = try { view.getSystemIcon(f, n, n) } catch (e: Exception) { null } ?: return null
            if (icon is javax.swing.plaf.UIResource || icon.iconWidth < 32) return null
            val img = BufferedImage(icon.iconWidth, icon.iconHeight, BufferedImage.TYPE_INT_ARGB)
            img.createGraphics().apply { hq(); icon.paintIcon(null, this, 0, 0); dispose() }
            return img
        }

        /**
         * Windows' blank page, which it shows for programs without an icon: nearly every visible pixel is
         * pale and colourless. Real icons have colour or dark parts.
         */
        private fun isBlankPage(img: BufferedImage, @Suppress("UNUSED_PARAMETER") n: Int): Boolean {
            var seen = 0; var odd = 0
            for (y in 0 until img.height step 2) for (x in 0 until img.width step 2) {
                val p = img.getRGB(x, y)
                if ((p ushr 24) < 128) continue
                seen++
                val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
                if (maxOf(r, g, b) - minOf(r, g, b) > 24 || minOf(r, g, b) < 150) odd++
            }
            return seen > 0 && odd * 50 < seen
        }

        /** "%ProgramFiles%\\x.exe" as a path. */
        private fun expandEnv(p: String) = Regex("%([^%]+)%").replace(p) { System.getenv(it.groupValues[1]) ?: it.value }

        fun sha1(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
    }
}
