package com.rudra.xmb

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Settings › System Update, shared by the phone and the PC: the newest release on the project's GitHub
 * page (a version tag such as v1.0.6 with the app attached), compared with this copy's version.
 * Only GitHub's public release list is read; nothing about the player is sent.
 */
object Updates {
    private const val REPO = "Rudra8585/XMB-Launcher-for-PPSSPP"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    const val PAGE = "https://github.com/$REPO/releases/latest"

    class Asset(val name: String, val url: String, val size: Long)
    class Release(val tag: String, val page: String, val assets: List<Asset>) {
        /** "1.0.6", from the tag "v1.0.6". */
        val version get() = tag.removePrefix("v").removePrefix("V")
        fun asset(match: (String) -> Boolean) = assets.firstOrNull { match(it.name.lowercase()) }
    }

    /** The newest release, or null when there's none or GitHub can't be reached. Call off the main thread. */
    fun latest(): Release? = try {
        val c = URL(LATEST).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 10000
        c.setRequestProperty("User-Agent", "XMB-Launcher")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) null
            else {
                val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val list = j.optJSONArray("assets")
                val assets = (0 until (list?.length() ?: 0)).mapNotNull { i ->
                    val a = list!!.getJSONObject(i)
                    val url = a.optString("browser_download_url")
                    // Only files on GitHub itself are ever downloaded.
                    if (url.startsWith("https://github.com/$REPO/")) Asset(a.optString("name"), url, a.optLong("size")) else null
                }
                val tag = j.optString("tag_name")
                if (tag.isEmpty()) null else Release(tag, j.optString("html_url").ifEmpty { PAGE }, assets)
            }
        } finally { c.disconnect() }
    } catch (e: Exception) { null }

    private fun numbers(v: String): List<Int>? {
        val m = Regex("^v?(\\d+(?:\\.\\d+)*)").find(v.trim()) ?: return null
        return m.groupValues[1].split('.').map { it.toIntOrNull() ?: 0 }
    }

    /** A test build ("1.0-dev", "dev-12", "1.0.7-test"): not compared with releases on its own. */
    fun isTestBuild(version: String) = numbers(version) == null || Regex("dev|test|debug", RegexOption.IGNORE_CASE).containsMatchIn(version)

    /** Whether [release] ("1.0.6") is newer than [current] ("1.0.5"). */
    fun isNewer(release: String, current: String): Boolean {
        val a = numbers(release) ?: return false
        val b = numbers(current) ?: return true
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Downloads [asset] to [out], calling [progress] with 0..100; false if it failed or came up short. */
    fun download(asset: Asset, out: File, progress: (Int) -> Unit): Boolean = try {
        val c = URL(asset.url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000; c.readTimeout = 20000
        c.setRequestProperty("User-Agent", "XMB-Launcher")
        c.instanceFollowRedirects = true // GitHub sends release files from its download servers
        try {
            if (c.responseCode != 200) false
            else {
                val total = if (asset.size > 0) asset.size else c.contentLengthLong
                var got = 0L
                var shown = -1
                out.parentFile?.mkdirs()
                c.inputStream.use { inp ->
                    out.outputStream().use { o ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            o.write(buf, 0, n)
                            got += n
                            val p = if (total > 0) (got * 100 / total).toInt().coerceIn(0, 100) else 0
                            if (p != shown) { shown = p; progress(p) }
                        }
                    }
                }
                total <= 0 || got == total
            }
        } finally { c.disconnect() }
    } catch (e: Exception) { false }
}
