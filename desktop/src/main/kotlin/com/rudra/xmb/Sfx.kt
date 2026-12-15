package com.rudra.xmb

import com.rudra.xmb.desktop.AudioFile
import java.io.File
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl

/**
 * The menu's sounds, the Android app's own; a player's own sound files in [customDir] (any type
 * [AudioFile] reads) replace them. [volume] is 0..1, read each time a sound plays.
 */
class Sfx(private val enabled: () -> Boolean, private val customDir: File? = null, private val volume: () -> Float = { 1f }) {
    // Confirm and back reuse the "up" and "down" sounds, as on the PSP.
    enum class Id(val file: String) {
        UP("up"), DOWN("down"), OK("up"), CANCEL("down"), NOTICE("notice"), NOTICE_BACK("notice_back"),
        LAUNCH("launch"), BOOT("boot"),
        SLIDE("slide"),
        BUBBLE_UP("bubble_up"), BUBBLE_DOWN("bubble_down"), BUBBLE_OPEN("bubble_open"),
    }

    private val clips = HashMap<String, List<Clip>>()
    private val next = HashMap<String, Int>()

    /** Sounds that are part of an animation play even with menu sounds off. */
    fun play(id: Id, force: Boolean = false) {
        if (!enabled() && !force) return
        val name = when (id) { Id.SLIDE -> "notice"; Id.BUBBLE_UP, Id.BUBBLE_OPEN -> "up"; Id.BUBBLE_DOWN -> "down"; else -> id.file }
        try {
            val list = synchronized(clips) { clips.getOrPut(name) { List(3) { load(name) }.filterNotNull() } }
            if (list.isEmpty()) return
            val i = (next[name] ?: 0) % list.size
            next[name] = i + 1
            val c = list[i]
            c.stop(); c.framePosition = 0
            setGain(c, volume())
            c.start()
        } catch (e: Exception) {}
    }

    /** Loads the clips ahead of time, so the first press has no delay. */
    fun preload() = Id.values().forEach { id -> synchronized(clips) { clips.getOrPut(id.file) { List(3) { load(id.file) }.filterNotNull() } } }

    fun reload() = synchronized(clips) { clips.values.flatten().forEach { it.close() }; clips.clear() }

    /** The player's own file for the sound [name], of any type. */
    fun customFile(name: String): File? = customDir?.let { dir -> AudioFile.EXTENSIONS.map { File(dir, "$name.$it") }.firstOrNull { it.isFile } }

    private fun load(name: String): Clip? = try {
        val file = customFile(name)?.let { AudioFile.open(it) } ?: AudioFile.resource("/sounds/xmb_$name.wav")
        file?.use { a ->
            val pcm = a.readAll()
            AudioSystem.getClip().apply { open(a.format, pcm, 0, pcm.size) }
        }
    } catch (e: Exception) {
        null
    }

    companion object {
        /** Sets a line's loudness, 0..1, as a listener hears it (a curve, not straight). */
        fun setGain(line: javax.sound.sampled.Line, v: Float) {
            val g = try { line.getControl(FloatControl.Type.MASTER_GAIN) as FloatControl } catch (e: Exception) { return }
            val db = if (v <= 0.001f) g.minimum else (20.0 * Math.log10(v.toDouble())).toFloat()
            g.value = db.coerceIn(g.minimum, g.maximum)
        }
    }
}
