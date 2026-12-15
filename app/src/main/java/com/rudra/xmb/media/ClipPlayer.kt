package com.rudra.xmb.media

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import java.io.File

/**
 * Loops a game's music (.m4a) or icon movie (.mp4) made by [MediaShrink], with the same gentle fade in
 * and quick fade out as the PSP's own SND0 ([Snd0Player]).
 */
/** [level] is the Game Music volume, 0..1, read as the music plays. */
class ClipPlayer(private val level: () -> Float = { 1f }) {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null

    val playing: Boolean get() = player != null

    fun playMusic(file: File) {
        stop()
        muted = false
        val p = start(file) ?: return
        var v = 0f
        p.setVolume(0f, 0f)
        val step = object : Runnable {
            override fun run() {
                if (player !== p) return
                v = minOf(1f, v + 0.03f) // about a second, like Snd0Player
                p.setVolume(v * level(), v * level())
                if (v < 1f) handler.postDelayed(this, 33)
            }
        }
        handler.post(step)
    }

    /** Plays [file] silently on [surface]; [onFirstFrame] gets the movie's width and height. */
    fun playMovie(file: File, surface: Surface, onFirstFrame: (Int, Int) -> Unit) {
        stop()
        val p = MediaPlayer()
        muted = true
        try {
            p.setDataSource(file.path)
            p.setSurface(surface)
            p.isLooping = true
            p.setVolume(0f, 0f)
            p.setOnInfoListener { _, what, _ ->
                if (what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) onFirstFrame(p.videoWidth, p.videoHeight)
                false
            }
            p.prepare()
            p.start()
            player = p
        } catch (e: Exception) {
            Log.w("ClipPlayer", "Movie failed", e)
            p.release()
        }
    }

    /** After the Volume sliders move: music already playing follows. */
    fun applyVolume() { if (!muted) try { player?.setVolume(level(), level()) } catch (e: Exception) {} }

    /** Movies play silently: their fade-out must not make them heard. */
    private var muted = false

    private fun start(file: File): MediaPlayer? {
        val p = MediaPlayer()
        return try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            p.setDataSource(file.path)
            p.isLooping = true
            p.prepare()
            p.start()
            player = p
            p
        } catch (e: Exception) {
            Log.w("ClipPlayer", "Music failed", e)
            p.release()
            null
        }
    }

    /** Fades out over [Snd0Player.FADE_OUT_MS] and releases; never blocks the caller. */
    fun stop() {
        val p = player ?: return
        player = null // also ends a fade-in still running for it
        val loud = if (muted) 0f else level()
        val steps = 8
        for (i in 1..steps) {
            handler.postDelayed({
                val v = (1f - i.toFloat() / steps) * loud
                try { p.setVolume(v, v) } catch (e: Exception) {}
                if (i == steps) p.release()
            }, Snd0Player.FADE_OUT_MS * i / steps)
        }
    }
}
