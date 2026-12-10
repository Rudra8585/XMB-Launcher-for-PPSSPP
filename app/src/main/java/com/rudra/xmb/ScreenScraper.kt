package com.rudra.xmb

import android.os.SystemClock
import android.util.Log
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * ScreenScraper (screenscraper.fr), the game database Beacon and most frontends scrape from: title
 * screens, fan art and, unlike SteamGridDB, gameplay videos for nearly every console game. The video's
 * sound doubles as the game's music.
 *
 * The site lets in apps that carry developer credentials it issued (set at build time, never in the
 * source: see build.gradle.kts), and each player signs in with their own free ScreenScraper account.
 * Its media links carry those credentials, so they are never written to the log.
 */
object ScreenScraper {
    private const val TAG = "ScreenScraper"
    private const val API = "https://api.screenscraper.fr/api2"
    const val SIGN_UP_PAGE = "https://www.screenscraper.fr/membreinscription.php"
    private const val SOFT = "XMB-Launcher"
    /** ScreenScraper asks for no more than about one request a second. */
    private const val GAP_MS = 1200L

    /** Whether this build carries developer credentials; without them the site turns every request away. */
    val available: Boolean get() = BuildConfig.SS_DEV_ID.isNotEmpty()

    class Login(val user: String, val password: String)

    /** The player's sign-in, and whether to take movies and music (from the gameplay video) too. */
    class Settings(val login: Login, val movies: Boolean, val music: Boolean)

    /** One picture or video of a game. */
    class Media(val type: String, val url: String, val region: String, val format: String)

    /** The site can't be reached: try again later. */
    class Offline : Exception()
    /** The day's quota, or the account's threads, are used up: stop asking for now. */
    class Busy : Exception()

    /** What each kind of file is made from, best first. */
    val ICON_TYPES = listOf("sstitle", "ss")
    val BACKDROP_TYPES = listOf("fanart", "ss")
    val VIDEO_TYPES = listOf("video-normalized", "video")
    private val REGIONS = listOf("wor", "us", "eu", "ss", "uk", "jp")

    /** ScreenScraper's number for [c]; null where it has nothing to look up (Android apps, PC shortcuts). */
    fun systemId(c: Console): Int? = when (c.key) {
        "psp" -> 61; "ps1" -> 57; "ps2" -> 58
        "gba" -> 12; "gb" -> 9; "gbc" -> 10; "nes" -> 3; "snes" -> 4; "n64" -> 14; "vb" -> 11
        "nds" -> 15; "3ds" -> 17; "gc" -> 13; "wii" -> 16; "wiiu" -> 18; "switch" -> 225
        "genesis" -> 1; "sms" -> 2; "gg" -> 21; "segacd" -> 20; "32x" -> 19; "saturn" -> 22; "dc" -> 23
        "pce" -> 31; "ngp" -> 82; "neogeo" -> 142; "arcade" -> 75
        "atari2600" -> 26; "atari7800" -> 41; "lynx" -> 28; "jaguar" -> 27
        "wswan" -> 46; "3do" -> 29; "msx" -> 113
        else -> null
    }

    @Volatile private var lastCall = 0L

    private fun base(login: Login?): String {
        val sb = StringBuilder()
        sb.append("devid=").append(enc(BuildConfig.SS_DEV_ID))
        sb.append("&devpassword=").append(enc(BuildConfig.SS_DEV_PASSWORD))
        sb.append("&softname=").append(enc(SOFT)).append("&output=json")
        if (login != null) sb.append("&ssid=").append(enc(login.user)).append("&sspassword=").append(enc(login.password))
        return sb.toString()
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** Whether [login] is accepted: true, false, or null when the site can't be reached. */
    fun check(login: Login): Boolean? = try {
        val json = get("ssuserInfos.php", base(login))
        json?.optJSONObject("response")?.optJSONObject("ssuser") != null
    } catch (e: Busy) {
        true // signed in, just out of requests for today
    } catch (e: Offline) {
        null
    }

    /**
     * The media of the game in file [fileName] ([size] bytes) on console [c]; empty when ScreenScraper
     * doesn't know it. Matching is by name and size: hashing a whole disc image would take minutes.
     */
    fun media(login: Login?, c: Console, fileName: String, size: Long, searchName: String? = null): List<Media> {
        val system = systemId(c) ?: return emptyList()
        val jeu = if (searchName != null) {
            // The player's own name for it: a search by name, best match first.
            get("jeuRecherche.php", base(login) + "&systemeid=$system&recherche=" + enc(searchName))
                ?.optJSONObject("response")?.optJSONArray("jeux")?.optJSONObject(0)
        } else {
            val q = base(login) + "&systemeid=$system&romtype=rom&romnom=" + enc(fileName) +
                (if (size > 0) "&romtaille=$size" else "")
            get("jeuInfos.php", q)?.optJSONObject("response")?.optJSONObject("jeu")
        } ?: return emptyList()
        val arr = jeu.optJSONArray("medias") ?: return emptyList()
        val out = ArrayList<Media>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url")
            if (url.isEmpty()) continue
            out += Media(o.optString("type"), url, o.optString("region"), o.optString("format").lowercase())
        }
        return out
    }

    /** The best of [media] whose type is one of [types] (in that order), preferring world-wide, then western regions. */
    fun best(media: List<Media>, types: List<String>): Media? {
        for (t in types) {
            val of = media.filter { it.type == t }
            if (of.isEmpty()) continue
            return of.minByOrNull { m -> REGIONS.indexOf(m.region).let { if (it < 0) REGIONS.size else it } }
        }
        return null
    }

    /** All of [media] whose type is one of [types], for the player to choose from. */
    fun all(media: List<Media>, types: List<String>): List<Media> = types.flatMap { t -> media.filter { it.type == t } }

    /** The parsed answer; null when there is no such game or the request is refused. */
    private fun get(endpoint: String, query: String): JSONObject? {
        synchronized(this) {
            val wait = lastCall + GAP_MS - SystemClock.elapsedRealtime()
            if (wait > 0) Thread.sleep(wait)
            lastCall = SystemClock.elapsedRealtime()
        }
        try {
            val c = URL("$API/$endpoint?$query").openConnection() as HttpURLConnection
            c.connectTimeout = 10000
            c.readTimeout = 30000
            c.setRequestProperty("User-Agent", SOFT)
            try {
                when (val code = c.responseCode) {
                    200 -> {}
                    429, 430, 431 -> { Log.i(TAG, "Busy ($code) on $endpoint"); throw Busy() }
                    else -> { Log.i(TAG, "HTTP $code on $endpoint"); return null }
                }
                val text = c.inputStream.use { String(it.readBytes()) }
                return try { JSONObject(text) } catch (e: Exception) { null }
            } finally {
                c.disconnect()
            }
        } catch (e: Busy) {
            throw e
        } catch (e: FileNotFoundException) {
            return null
        } catch (e: Exception) {
            Log.w(TAG, "Request failed on $endpoint: ${e.javaClass.simpleName}")
            throw Offline()
        }
    }
}
