package com.rudra.xmb

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * The apps the Network and Game menus open for the player: YouTube (whichever version they have, such
 * as the official app or ReVanced), WhatsApp, and a game streaming app. Each is found on the device by
 * its package or its name; when there are several the player chooses one (△), and the choice is kept.
 * "web:" keys open a page in the browser instead (YouTube and WhatsApp when neither app is installed,
 * and the cloud gaming services that run in a browser).
 */
object AppPicks {
    class Kind(
        val key: String,
        val title: String,
        /** Known packages, with the name shown when the app's own label is no help. */
        val known: List<String>,
        /** Words an app's name contains to count as one (lower case). */
        val words: List<String>,
        /** Names that contain a word above but are something else (YouTube Music, ReVanced Manager). */
        val not: List<String>,
        /** Pages offered as well, or opened when no app is installed: ("web:url", label). */
        val web: List<Pair<String, String>>,
    )

    val YOUTUBE = Kind(
        "youtube", "YouTube",
        known = listOf(
            "com.google.android.youtube", "app.revanced.android.youtube", "app.rvx.android.youtube",
            "com.vanced.android.youtube", "com.google.android.apps.youtube.kids", "com.google.android.youtube.tv",
            "com.google.android.youtube.tvkids", "com.liskovsoft.smarttubetv.beta", "com.liskovsoft.smarttubetv",
            "com.teamsmart.videomanager.tv", "org.schabi.newpipe", "com.github.libretube", "com.google.android.apps.youtube.mango",
        ),
        words = listOf("youtube", "revanced", "vanced", "smarttube", "newpipe", "libretube"),
        not = listOf("music", "studio", "manager", "microg", "gmscore", "create", "downloader"),
        web = listOf("web:https://www.youtube.com/" to "YouTube (Web)"),
    )

    val WHATSAPP = Kind(
        "whatsapp", "WhatsApp",
        known = listOf("com.whatsapp", "com.whatsapp.w4b"),
        words = listOf("whatsapp"),
        not = emptyList(),
        web = listOf("web:https://web.whatsapp.com/" to "WhatsApp Web"),
    )

    val STREAMING = Kind(
        "streaming", "Game Streaming",
        known = listOf(
            "com.limelight", "com.limelight.noir", "com.valvesoftware.steamlink", "com.playstation.remoteplay",
            "com.microsoft.xboxone.smartglass", "com.gamepass", "com.nvidia.geforcenow", "com.metallic.chiaki",
            "io.github.streetpea.chiaking", "com.parsec.app", "com.boosteroid.streaming", "com.amazon.luna",
            "com.shadow.blade", "com.rainway", "com.antiless.artemis",
        ),
        words = listOf("moonlight", "artemis", "steam link", "remote play", "geforce now", "parsec", "chiaki",
            "xbox", "game pass", "luna", "boosteroid", "shadow pc", "pxplay", "psplay"),
        not = listOf("family", "settings"),
        web = listOf(
            "web:https://www.xbox.com/play" to "Xbox Cloud (Web)",
            "web:https://play.geforcenow.com/" to "GeForce NOW (Web)",
        ),
    )

    /** What was found, kind by kind; null until the first look (in the background: it reads every app's name). */
    @Volatile private var found: Map<String, List<Pair<String, String>>>? = null
    @Volatile private var looking = false

    /** Looks for every kind's apps off the main thread, then calls [done] on it. */
    fun scan(ctx: Context, done: () -> Unit) {
        if (looking) return
        looking = true
        val app = ctx.applicationContext
        Thread({
            val out = try { look(app) } catch (e: Exception) { emptyMap() }
            found = out
            looking = false
            android.os.Handler(android.os.Looper.getMainLooper()).post(done)
        }, "app-picks").apply { isDaemon = true; start() }
    }

    /** It has been looked for (the menu says "Looking for apps..." until then). */
    val ready get() = found != null

    private fun look(ctx: Context): Map<String, List<Pair<String, String>>> {
        val pm = ctx.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        val apps = try { pm.queryIntentActivities(main, 0) } catch (e: Exception) { emptyList() }
        val names = apps.filter { it.activityInfo.packageName != ctx.packageName }
            .associate { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        return listOf(YOUTUBE, WHATSAPP, STREAMING).associate { kind ->
            val f = LinkedHashMap<String, String>()
            for (p in kind.known) names[p]?.let { f[p] = it } ?: run { if (pm.getLaunchIntentForPackage(p) != null) f[p] = label(pm, p) }
            for ((p, name) in names) {
                if (p in f) continue
                val l = name.lowercase()
                if (kind.words.any { it in l } && kind.not.none { it in l }) f[p] = name
            }
            kind.key to f.entries.map { it.key to it.value }
        }
    }

    /** [kind]'s apps on this device as (package, name), the known ones first; none until [scan] is done. */
    fun installed(@Suppress("UNUSED_PARAMETER") ctx: Context, kind: Kind): List<Pair<String, String>> = found?.get(kind.key) ?: emptyList()

    /** What the player can choose from: the apps found, then the pages. */
    fun choices(ctx: Context, kind: Kind): List<Pair<String, String>> = installed(ctx, kind) + kind.web

    /** The chosen app (or page) if it's still there; else the only app found; else the first page. */
    fun current(ctx: Context, kind: Kind, saved: String?): Pair<String, String>? {
        val all = choices(ctx, kind)
        saved?.let { s -> all.firstOrNull { it.first == s }?.let { return it } }
        val apps = installed(ctx, kind)
        return when {
            apps.size == 1 -> apps[0]
            apps.isEmpty() -> kind.web.firstOrNull()
            else -> null // several: the player chooses
        }
    }

    /** Opens [key] (a package, or "web:" and a page). */
    fun open(ctx: Context, key: String): Boolean = try {
        val i = if (key.startsWith("web:")) Intent(Intent.ACTION_VIEW, android.net.Uri.parse(key.removePrefix("web:")))
            else ctx.packageManager.getLaunchIntentForPackage(key) ?: return false
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) { false }

    private fun label(pm: PackageManager, p: String): String = try {
        @Suppress("DEPRECATION") pm.getApplicationInfo(p, 0).loadLabel(pm).toString()
    } catch (e: Exception) { p }
}
