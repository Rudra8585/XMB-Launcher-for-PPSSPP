package com.rudra.xmb.media

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer

/**
 * Plays a PSMF (ICON1.PMF) animated icon on a Surface, looping.
 * Android cannot open PSMF itself, so the MPEG-PS is demuxed here and the raw H.264 is fed to MediaCodec.
 */
class PmfPlayer {
    private class Session {
        @Volatile var stopRequested = false
    }

    private var session: Session? = null
    // Only one decoder may own the Surface at a time.
    private val surfaceLock = Object()

    fun play(pmf: ByteArray, surface: Surface, onFirstFrame: () -> Unit) {
        stop()
        val s = Session()
        session = s
        Thread({ synchronized(surfaceLock) { if (!s.stopRequested) run(pmf, surface, s, onFirstFrame) } }, "icon1").start()
    }

    /** Stops the current playback; never blocks the caller. */
    fun stop() {
        session?.stopRequested = true
        session = null
    }

    private fun run(pmf: ByteArray, surface: Surface, s: Session, onFirstFrame: () -> Unit) {
        val units = try {
            accessUnits(demuxVideo(pmf))
        } catch (e: Exception) {
            Log.w("Pmf", "Demux failed", e); return
        }
        val sps = units.sps ?: return
        val pps = units.pps ?: return
        if (units.frames.isEmpty()) return

        val (w, h) = H264.spsSize(sps) ?: (144 to 80)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(START + sps))
            setByteBuffer("csd-1", ByteBuffer.wrap(START + pps))
        }
        val codec = try {
            MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(format, surface, null, 0)
                start()
            }
        } catch (e: Exception) {
            Log.w("Pmf", "No decoder", e); return
        }

        val frameUs = 1_001_000L / 30 // PSMF icons run at 29.97 fps
        val info = MediaCodec.BufferInfo()
        var input = 0
        var loopBaseUs = 0L
        var startNs = System.nanoTime()
        var first = true
        try {
            while (!s.stopRequested) {
                val inIdx = codec.dequeueInputBuffer(2000)
                if (inIdx >= 0) {
                    if (input >= units.frames.size) {
                        input = 0
                        loopBaseUs += units.frames.size * frameUs
                    }
                    val buf = codec.getInputBuffer(inIdx)!!
                    val frame = units.frames[input]
                    buf.clear()
                    buf.put(frame)
                    codec.queueInputBuffer(inIdx, 0, frame.size, loopBaseUs + input * frameUs, 0)
                    input++
                }
                val outIdx = codec.dequeueOutputBuffer(info, 2000)
                if (outIdx >= 0) {
                    val dueNs = startNs + info.presentationTimeUs * 1000
                    val waitMs = (dueNs - System.nanoTime()) / 1_000_000
                    if (waitMs > 0) Thread.sleep(minOf(waitMs, 100))
                    codec.releaseOutputBuffer(outIdx, true)
                    if (first) {
                        first = false
                        startNs = System.nanoTime() - info.presentationTimeUs * 1000
                        onFirstFrame()
                    }
                }
            }
        } catch (e: Exception) {
            if (!s.stopRequested) Log.w("Pmf", "Playback failed", e)
        } finally {
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
        }
    }

    companion object {
        private val START = byteArrayOf(0, 0, 0, 1)
        fun demuxVideo(pmf: ByteArray) = Psmf.demuxVideo(pmf)
        fun accessUnits(es: ByteArray) = Psmf.accessUnits(es)
    }
}
