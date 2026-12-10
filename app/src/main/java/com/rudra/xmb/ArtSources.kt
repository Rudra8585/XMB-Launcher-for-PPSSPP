package com.rudra.xmb

import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Game picture databases besides SteamGridDB and ScreenScraper, as in Beacon: TheGamesDB and IGDB.
 * Each is searched by the game's title on its console and gives pictures for the icon (title screens,
 * screenshots) and the backdrop (fan art). Neither has movies or music. Each needs the player's own key.
 */
object ArtSources {
    /** Thrown when a site can't be reached, so the caller can try again later. */
    class Offline : Exception()

    /** Pictures for a game: [icon] and [backdrop] links, best first. */
    class Art(val icon: List<String>, val backdrop: List<String>)

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** The body of a request, or null for a refusal or "not found"; [Offline] if it can't be reached. */
    private fun request(tag: String, url: String, headers: Map<String, String> = emptyMap(), body: String? = null): String? {
        try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 20000
            c.setRequestProperty("User-Agent", "XMB-Launcher")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            try {
                if (c.responseCode != 200) {
                    Log.i(tag, "HTTP ${c.responseCode}")
                    return null
                }
                return c.inputStream.use { String(it.readBytes()) }
            } finally {
                c.disconnect()
            }
        } catch (e: FileNotFoundException) {
            return null
        } catch (e: Exception) {
            Log.w(tag, "Request failed: ${e.javaClass.simpleName}") // the link carries the key: not logged
            throw Offline()
        }
    }

    /** "Final Fantasy X" and "final fantasy x" are the same game; punctuation and "the" don't count. */
    private fun same(a: String, b: String): Boolean {
        fun k(s: String) = DiscLibrary.words(s).filter { it != "the" }.joinToString(" ")
        return k(a) == k(b)
    }

    // ---------------------------------------------------------------- TheGamesDB

    /** TheGamesDB (thegamesdb.net): the player asks for an API key on its forum and enters it here. */
    object TheGamesDb {
        private const val TAG = "TheGamesDb"
        private const val API = "https://api.thegamesdb.net/v1"
        const val KEY_PAGE = "https://forums.thegamesdb.net/"

        fun platform(c: Console): Int? = when (c.key) {
            "psp" -> 13; "ps1" -> 10; "ps2" -> 11
            "gba" -> 5; "gb" -> 4; "gbc" -> 41; "nes" -> 7; "snes" -> 6; "n64" -> 3; "vb" -> 4918
            "nds" -> 8; "3ds" -> 4912; "gc" -> 2; "wii" -> 9; "wiiu" -> 38; "switch" -> 4971
            "genesis" -> 18; "sms" -> 35; "gg" -> 20; "segacd" -> 21; "32x" -> 33; "saturn" -> 17; "dc" -> 16
            "pce" -> 34; "ngp" -> 4923; "neogeo" -> 24; "arcade" -> 23
            "atari2600" -> 22; "atari7800" -> 27; "lynx" -> 4924; "jaguar" -> 28
            "wswan" -> 4926; "3do" -> 25; "msx" -> 4929; "windows" -> 1
            else -> null
        }

        /** Whether [key] is accepted: true, false, or null when the site can't be reached. */
        fun check(key: String): Boolean? = try {
            request(TAG, "$API/Platforms?apikey=${enc(key)}") != null
        } catch (e: Offline) {
            null
        }

        fun art(key: String, c: Console, title: String): Art? {
            val platform = platform(c) ?: return null
            val found = request(TAG, "$API/Games/ByGameName?apikey=${enc(key)}&name=${enc(title)}&filter%5Bplatform%5D=$platform")
                ?.let { JSONObject(it).optJSONObject("data")?.optJSONArray("games") } ?: return null
            if (found.length() == 0) return null
            var id = found.getJSONObject(0).optInt("id")
            for (i in 0 until found.length()) {
                val g = found.getJSONObject(i)
                if (same(g.optString("game_title"), title)) { id = g.optInt("id"); break }
            }
            val json = request(TAG, "$API/Games/Images?apikey=${enc(key)}&games_id=$id")?.let { JSONObject(it) } ?: return null
            val data = json.optJSONObject("data") ?: return null
            val base = data.optJSONObject("base_url")?.optString("original") ?: return null
            val list = data.optJSONObject("images")?.optJSONArray(id.toString()) ?: return null
            val byType = HashMap<String, MutableList<String>>()
            for (i in 0 until list.length()) {
                val o = list.getJSONObject(i)
                val file = o.optString("filename")
                if (file.isEmpty()) continue
                byType.getOrPut(o.optString("type")) { ArrayList() } += base + file
            }
            fun of(vararg types: String) = types.flatMap { byType[it].orEmpty() }
            return Art(icon = of("titlescreen", "screenshot", "banner"), backdrop = of("fanart", "screenshot"))
        }
    }

    // ---------------------------------------------------------------- IGDB

    /**
     * IGDB (igdb.com), run by Twitch: the player makes a free application on dev.twitch.tv and enters
     * its Client ID and Client Secret, which buy a token that lasts about two months.
     */
    object Igdb {
        private const val TAG = "Igdb"
        const val KEY_PAGE = "https://dev.twitch.tv/console/apps"
        private const val IMAGES = "https://images.igdb.com/igdb/image/upload"

        @Volatile private var token: String? = null
        @Volatile private var tokenFor: String? = null
        @Volatile private var tokenUntil = 0L

        fun platform(c: Console): Int? = when (c.key) {
            "psp" -> 38; "ps1" -> 7; "ps2" -> 8
            "gba" -> 24; "gb" -> 33; "gbc" -> 22; "nes" -> 18; "snes" -> 19; "n64" -> 4; "vb" -> 87
            "nds" -> 20; "3ds" -> 37; "gc" -> 21; "wii" -> 5; "wiiu" -> 41; "switch" -> 130
            "genesis" -> 29; "sms" -> 64; "gg" -> 35; "segacd" -> 78; "32x" -> 30; "saturn" -> 32; "dc" -> 23
            "pce" -> 86; "ngp" -> 120; "neogeo" -> 80; "arcade" -> 52
            "atari2600" -> 59; "atari7800" -> 60; "lynx" -> 61; "jaguar" -> 62
            "wswan" -> 123; "3do" -> 50; "msx" -> 27; "windows" -> 6
            else -> null
        }

        /** A token for [id]/[secret]: true, false if refused, null if Twitch can't be reached. */
        fun check(id: String, secret: String): Boolean? = try {
            token = null
            tokenFor(id, secret) != null
        } catch (e: Offline) {
            null
        }

        private fun tokenFor(id: String, secret: String): String? {
            val now = SystemClock.elapsedRealtime()
            if (token != null && tokenFor == id && now < tokenUntil) return token
            val body = request(TAG, "https://id.twitch.tv/oauth2/token?client_id=${enc(id)}&client_secret=${enc(secret)}&grant_type=client_credentials", body = "")
                ?: return null
            val json = JSONObject(body)
            token = json.optString("access_token").ifEmpty { return null }
            tokenFor = id
            tokenUntil = now + (json.optLong("expires_in", 3600) - 600).coerceAtLeast(60) * 1000
            return token
        }

        fun art(id: String, secret: String, c: Console, title: String): Art? {
            val platform = platform(c) ?: return null
            val t = tokenFor(id, secret) ?: return null
            val q = "search \"${title.replace("\"", "")}\"; fields name,screenshots.image_id,artworks.image_id; " +
                "where platforms = ($platform); limit 10;"
            val arr = request(TAG, "https://api.igdb.com/v4/games",
                mapOf("Client-ID" to id, "Authorization" to "Bearer $t", "Accept" to "application/json"), q)
                ?.let { JSONArray(it) } ?: return null
            if (arr.length() == 0) return null
            var g = arr.getJSONObject(0)
            for (i in 0 until arr.length()) if (same(arr.getJSONObject(i).optString("name"), title)) { g = arr.getJSONObject(i); break }
            fun ids(field: String): List<String> {
                val a = g.optJSONArray(field) ?: return emptyList()
                return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("image_id")?.ifEmpty { null } }
            }
            val shots = ids("screenshots").map { "$IMAGES/t_screenshot_big/$it.jpg" }
            val artworks = ids("artworks").map { "$IMAGES/t_1080p/$it.jpg" }
            return Art(icon = shots + artworks, backdrop = artworks + shots)
        }
    }
}
