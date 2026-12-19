package com.rudra.xmb

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import java.io.File
import java.util.concurrent.Executors

/**
 * The phone's own photos, music and videos for the Photo, Music and Video menus, as the PSP lists a
 * Memory Stick's: one entry for the internal storage and one for each SD card (or USB drive) in the
 * device, each with its folders, each folder with its files. Read from Android's media index.
 */
object Media {
    enum class Kind(val noun: String, val plural: String) {
        PHOTO("photo", "photos"), MUSIC("track", "tracks"), VIDEO("video", "videos")
    }

    /** A storage: [id] is its MediaStore volume, or "external" with a [path] prefix before Android 10. */
    class Volume(val id: String, val label: String, val removable: Boolean, val dir: File?, val path: String?) {
        override fun equals(other: Any?) = other is Volume && other.id == id && other.path == path && other.label == label
        override fun hashCode() = id.hashCode() * 31 + (path?.hashCode() ?: 0)
    }

    class Entry(
        val uri: Uri, val id: Long, val name: String, val title: String, val date: Long,
        val duration: Long, val artist: String?,
    )

    class Folder(val key: String, val name: String, val files: List<Entry>)

    /** The internal storage, then each removable one ("SD Card", "SD Card 2", "USB Storage"). */
    fun volumes(ctx: Context): List<Volume> {
        val sm = ctx.getSystemService(StorageManager::class.java)
        val svs = try { sm.storageVolumes } catch (e: Exception) { emptyList() }
        val out = ArrayList<Volume>()
        val counts = HashMap<String, Int>()
        fun name(desc: String?): String {
            val base = if (desc?.contains("USB", ignoreCase = true) == true) "USB Storage" else "SD Card"
            val n = (counts[base] ?: 0) + 1
            counts[base] = n
            return if (n == 1) base else "$base $n"
        }
        if (Build.VERSION.SDK_INT >= 29) {
            val names = try { MediaStore.getExternalVolumeNames(ctx).toList() } catch (e: Exception) { listOf(MediaStore.VOLUME_EXTERNAL_PRIMARY) }
            val primary = svs.firstOrNull { it.isPrimary }
            out += Volume(MediaStore.VOLUME_EXTERNAL_PRIMARY, "Internal Storage", false, primary?.let { dirOf(it) }, null)
            for (n in names.filter { it != MediaStore.VOLUME_EXTERNAL_PRIMARY && it != MediaStore.VOLUME_EXTERNAL }.sorted()) {
                val sv = svs.firstOrNull { !it.isPrimary && it.uuid?.equals(n, ignoreCase = true) == true }
                out += Volume(n, name(sv?.getDescription(ctx)), true, sv?.let { dirOf(it) }, null)
            }
        } else {
            @Suppress("DEPRECATION")
            val root = android.os.Environment.getExternalStorageDirectory()
            out += Volume("external", "Internal Storage", false, root, root.path)
            for (sv in svs.filter { !it.isPrimary && it.state == android.os.Environment.MEDIA_MOUNTED }) {
                val dir = dirOf(sv) ?: continue
                out += Volume("external", name(sv.getDescription(ctx)), true, dir, dir.path)
            }
        }
        return out
    }

    private fun dirOf(sv: android.os.storage.StorageVolume): File? = try {
        if (Build.VERSION.SDK_INT >= 30) sv.directory
        else (sv.javaClass.getMethod("getPath").invoke(sv) as? String)?.let(::File)
    } catch (e: Exception) { null }

    /** "Free Space 12 GB" for [v], or null. */
    fun freeSpace(v: Volume): String? {
        val bytes = try { android.os.StatFs((v.dir ?: return null).path).availableBytes } catch (e: Exception) { return null }
        return if (bytes >= 1L shl 30) "Free Space ${bytes / (1L shl 30)} GB" else "Free Space ${bytes / (1L shl 20)} MB"
    }

    /** [v]'s folders holding [kind] files, by name; photos and videos newest first, music by name. Blocking. */
    fun folders(ctx: Context, v: Volume, kind: Kind): List<Folder> {
        val vol = v.id
        val uri = when (kind) {
            Kind.PHOTO -> MediaStore.Images.Media.getContentUri(vol)
            Kind.MUSIC -> MediaStore.Audio.Media.getContentUri(vol)
            Kind.VIDEO -> MediaStore.Video.Media.getContentUri(vol)
        }
        val q = Build.VERSION.SDK_INT >= 29
        @Suppress("DEPRECATION")
        val cols = arrayListOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATA)
        if (q) { cols += MediaStore.MediaColumns.RELATIVE_PATH; cols += MediaStore.MediaColumns.BUCKET_DISPLAY_NAME }
        when (kind) {
            Kind.PHOTO -> cols += MediaStore.Images.Media.DATE_TAKEN
            Kind.MUSIC -> { cols += MediaStore.Audio.Media.TITLE; cols += MediaStore.Audio.Media.ARTIST; cols += MediaStore.Audio.Media.DURATION }
            Kind.VIDEO -> { cols += MediaStore.Video.Media.DURATION; cols += MediaStore.Video.Media.DATE_TAKEN }
        }
        val sel = ArrayList<String>()
        val args = ArrayList<String>()
        if (kind == Kind.MUSIC) sel += "${MediaStore.Audio.Media.IS_RINGTONE} = 0 AND ${MediaStore.Audio.Media.IS_NOTIFICATION} = 0 AND ${MediaStore.Audio.Media.IS_ALARM} = 0"
        @Suppress("DEPRECATION")
        if (v.path != null) {
            // Before Android 10 every storage is in one index: each is told apart by where its files are.
            sel += "${MediaStore.MediaColumns.DATA} LIKE ?"
            args += v.path.trimEnd('/') + "/%"
        }
        val groups = LinkedHashMap<String, Pair<String, ArrayList<Entry>>>()
        try {
            ctx.contentResolver.query(uri, cols.toTypedArray(), sel.joinToString(" AND ").ifEmpty { null }, args.toTypedArray().ifEmpty { null }, null)?.use { c ->
                fun col(n: String) = c.getColumnIndex(n)
                val iId = col(MediaStore.MediaColumns._ID)
                val iName = col(MediaStore.MediaColumns.DISPLAY_NAME)
                val iMod = col(MediaStore.MediaColumns.DATE_MODIFIED)
                @Suppress("DEPRECATION") val iData = col(MediaStore.MediaColumns.DATA)
                val iRel = if (q) col(MediaStore.MediaColumns.RELATIVE_PATH) else -1
                val iBucket = if (q) col(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME) else -1
                val iTaken = col("datetaken")
                val iTitle = col(MediaStore.Audio.Media.TITLE)
                val iArtist = col(MediaStore.Audio.Media.ARTIST)
                val iDur = col("duration")
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: continue
                    val data = if (iData >= 0) c.getString(iData) else null
                    val rel = if (iRel >= 0) c.getString(iRel) else null
                    val key = rel ?: data?.substringBeforeLast('/', "") ?: ""
                    val folder = (if (iBucket >= 0) c.getString(iBucket) else null)
                        ?: key.trimEnd('/').substringAfterLast('/').ifEmpty { v.label }
                    val taken = if (iTaken >= 0) c.getLong(iTaken) else 0L
                    val date = if (taken > 0) taken else c.getLong(iMod) * 1000
                    val title = (if (iTitle >= 0) c.getString(iTitle) else null)?.takeIf { it.isNotBlank() } ?: name.substringBeforeLast('.')
                    val artist = (if (iArtist >= 0) c.getString(iArtist) else null)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                    val dur = if (iDur >= 0) c.getLong(iDur) else 0L
                    groups.getOrPut(key) { folder to ArrayList() }.second += Entry(ContentUris.withAppendedId(uri, id), id, name, title, date, dur, artist)
                }
            }
        } catch (e: Exception) {
            return emptyList()
        }
        return groups.map { (key, g) ->
            val files = if (kind == Kind.MUSIC) g.second.sortedBy { it.title.lowercase() } else g.second.sortedByDescending { it.date }
            Folder(key, g.first, files)
        }.sortedBy { it.name.lowercase() }
    }

    // ------------------------------------------------------------------ thumbnails

    private val thumbs = object : LruCache<Long, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: Long, value: Bitmap) = value.byteCount
    }
    private val asked = HashSet<Long>()
    private val none = HashSet<Long>()
    private val loader = Executors.newFixedThreadPool(2) { Thread(it, "thumbs").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }
    private val main = Handler(Looper.getMainLooper())
    /** Called on the main thread when a thumbnail has come in. */
    var onThumb: (() -> Unit)? = null

    /** [f]'s thumbnail if it's ready; otherwise null, and it's loaded in the background. */
    fun thumb(ctx: Context, f: Entry, kind: Kind): Bitmap? {
        val key = if (kind == Kind.VIDEO) -f.id - 1 else f.id
        thumbs.get(key)?.let { return it }
        synchronized(asked) { if (key in none || !asked.add(key)) return null }
        val app = ctx.applicationContext
        loader.execute {
            val b = try {
                if (Build.VERSION.SDK_INT >= 29) app.contentResolver.loadThumbnail(f.uri, Size(320, 180), null)
                else @Suppress("DEPRECATION") when (kind) {
                    Kind.VIDEO -> MediaStore.Video.Thumbnails.getThumbnail(app.contentResolver, f.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
                    else -> MediaStore.Images.Thumbnails.getThumbnail(app.contentResolver, f.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
                }
            } catch (e: Throwable) { null }
            main.post {
                synchronized(asked) { asked.remove(key); if (b == null) none += key }
                if (b != null) { thumbs.put(key, b); onThumb?.invoke() }
            }
        }
        return null
    }

    fun clock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
