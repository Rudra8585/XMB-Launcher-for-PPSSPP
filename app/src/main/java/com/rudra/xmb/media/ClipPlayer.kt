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
class ClipPlayer {
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null

    val playing: Boolean get() = player != null

    fun playMusic(file: File) {
        stop()
        val p = start(file) ?: return
        var v = 0f
        p.setVolume(0f, 0f)
        val step = object : Runnable {
            override fun run() {
                if (player !== p) return
                v = minOf(1f, v + 0.03f) // about a second, like Snd0Player
                p.setVolume(v, v)
                if (v < 1f) handler.postDelayed(this, 33)
            }
        }
        handler.post(step)
    }

    /** Plays [file] silently on [surface]; [onFirstFrame] gets the movie's width and height. */
    fun playMovie(file: File, surface: Surface, onFirstFrame: (Int, Int) -> Unit) {
        stop()
        val p = MediaPlayer()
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
        val steps = 8
        for (i in 1..steps) {
            handler.postDelayed({
                val v = 1f - i.toFloat() / steps
                try { p.setVolume(v, v) } catch (e: Exception) {}
                if (i == steps) p.release()
            }, Snd0Player.FADE_OUT_MS * i / steps)
        }
    }
}
