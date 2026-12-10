package com.rudra.xmb

import android.util.Log
import org.json.JSONObject
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * SteamGridDB (steamgriddb.com), searched for game artwork with the user's own API key. There is no
 * sign-in for apps: the user creates a key on the site (Preferences › API) and pastes it here.
 */
object Sgdb {
    private const val TAG = "Sgdb"
    private const val API = "https://www.steamgriddb.com/api/v2"
    const val KEY_PAGE = "https://www.steamgriddb.com/profile/preferences/api"

    class Image(val url: String, val thumb: String, val width: Int, val height: Int, val mime: String)

    /** What a game's art can be: a wide grid (the icon), a hero (the backdrop), an animated grid (the movie). */
    enum class Kind { ICON, BACKDROP, MOVIE }

    /** Thrown when the site can't be reached, so the caller can try again later. */
    class Offline : Exception()

    /** Whether [key] is accepted: true, false, or null when the site can't be reached. */
    fun check(key: String): Boolean? = try {
        val c = URL("$API/search/autocomplete/zelda").openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 15000
        c.setRequestProperty("Authorization", "Bearer $key")
        c.setRequestProperty("User-Agent", "XMB-Launcher")
        try { c.responseCode == 200 } finally { c.disconnect() }
    } catch (e: Exception) {
        null
    }

    /** The SteamGridDB game for [name]: an exact name match if there is one, otherwise the best match. */
    fun findGame(key: String, name: String): Int? {
        val json = get(key, "/search/autocomplete/" + URLEncoder.encode(name, "UTF-8").replace("+", "%20")) ?: return null
        val data = json.optJSONArray("data") ?: return null
        if (data.length() == 0) return null
        for (i in 0 until data.length()) {
            val g = data.getJSONObject(i)
            if (g.optString("name").equals(name, ignoreCase = true)) return g.getInt("id")
        }
        return data.getJSONObject(0).getInt("id")
    }

    class Found(val id: Int, val name: String)

    /** SteamGridDB games whose names match what the player typed, best match first. */
    fun search(key: String, term: String): List<Found> {
        val json = get(key, "/search/autocomplete/" + URLEncoder.encode(term, "UTF-8").replace("+", "%20")) ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Found>()
        for (i in 0 until data.length()) {
            val g = data.getJSONObject(i)
            val year = g.optLong("release_date", 0L).takeIf { it > 0 }?.let {
                java.util.Calendar.getInstance().apply { timeInMillis = it * 1000 }.get(java.util.Calendar.YEAR)
            }
            out += Found(g.getInt("id"), g.optString("name") + (year?.let { " ($it)" } ?: ""))
        }
        return out
    }

    /** The artwork of [kind] for SteamGridDB game [gameId], best rated first. */
    fun images(key: String, gameId: Int, kind: Kind): List<Image> {
        val safe = "nsfw=false&humor=false&epilepsy=false"
        val (path, query) = when (kind) {
            // Wide grids: the closest to the PSP's 144×80 icon.
            Kind.ICON -> "/grids/game/$gameId" to "dimensions=920x430,460x215&types=static&$safe"
            Kind.BACKDROP -> "/heroes/game/$gameId" to "types=static&$safe"
            Kind.MOVIE -> "/grids/game/$gameId" to "dimensions=920x430,460x215&types=animated&$safe"
        }
        // If a filter isn't accepted, ask without it and keep the wide pictures ourselves.
        val json = get(key, "$path?$query") ?: get(key, "$path?${query.replace(Regex("dimensions=[^&]*&"), "")}") ?: return emptyList()
        val data = json.optJSONArray("data") ?: return emptyList()
        val out = ArrayList<Image>()
        for (i in 0 until data.length()) {
            val o = data.getJSONObject(i)
            val img = Image(o.optString("url"), o.optString("thumb", o.optString("url")), o.optInt("width"), o.optInt("height"), o.optString("mime"))
            if (img.url.isEmpty()) continue
            if (kind != Kind.BACKDROP && img.width > 0 && img.height > 0 && img.width <= img.height) continue // upright covers don't fit
            out += img
        }
        return out
    }

    /** The parsed answer; null for "not found" or a refused request; [Offline] if the site can't be reached. */
    private fun get(key: String, path: String): JSONObject? {
        try {
            val c = URL(API + path).openConnection() as HttpURLConnection
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("User-Agent", "XMB-Launcher")
            try {
                if (c.responseCode != 200) {
                    Log.i(TAG, "HTTP ${c.responseCode} for ${path.substringBefore('?')}")
                    return null
                }
                return JSONObject(c.inputStream.use { String(it.readBytes()) }).takeIf { it.optBoolean("success") }
            } finally {
                c.disconnect()
            }
        } catch (e: FileNotFoundException) {
            return null
        } catch (e: Exception) {
            Log.w(TAG, "Request failed: ${path.substringBefore('?')}", e)
            throw Offline()
        }
    }
}
