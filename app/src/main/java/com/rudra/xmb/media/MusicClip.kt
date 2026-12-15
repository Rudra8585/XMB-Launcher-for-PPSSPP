package com.rudra.xmb.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.util.Log
import java.io.File
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/**
 * A game's music as the PSP keeps it: a short clip that loops in the menu. A part of a song (the first
 * [SECONDS], or the part the player chose) is decoded, faded in and out so the loop doesn't click, and
 * saved as high-quality AAC (.m4a).
 */
object MusicClip {
    private const val TAG = "MusicClip"
    const val SECONDS = 20
    private const val FADE_IN_US = 300_000L
    private const val FADE_OUT_US = 1_500_000L
    private const val BITRATE = 192_000

    /** The shortest and longest clip the player can choose. */
    const val MIN_SECONDS = com.rudra.xmb.MusicClipView.MIN_SECONDS
    const val MAX_SECONDS = com.rudra.xmb.MusicClipView.MAX_SECONDS

    /**
     * Writes the clip of [uri] to [out]: [seconds] long, from [startUs] into the song. False if the song
     * couldn't be read (an unsupported format).
     */
    fun make(ctx: Context, uri: Uri, out: File, startUs: Long = 0L, seconds: Int = SECONDS): Boolean {
        val LENGTH_US = seconds * 1_000_000L
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return false
            extractor.selectTrack(track)
            if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val inFormat = extractor.getTrackFormat(track)
            decoder = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!).apply {
                configure(inFormat, null, null, 0); start()
            }
            var inRate = inFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var inChannels = inFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            // AAC tops out at 48 kHz: higher rates are halved (dropping every other frame) until they fit.
            var step = 1
            while (inRate / step > 48_000) step *= 2
            val rate = inRate / step
            val channels = min(2, inChannels)
            val outFormat = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); start()
            }
            out.delete()
            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxTrack = -1
            var muxing = false

            val total = LENGTH_US * rate / 1_000_000 // frames (per channel) in the clip
            val fadeIn = FADE_IN_US * rate / 1_000_000
            val fadeOutFrom = total - FADE_OUT_US * rate / 1_000_000
            var made = 0L
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var decodeDone = false
            var eosSent = false
            var pending: ShortArray? = null
            var pendingAt = 0
            var pendingStart = 0L // the frame [pending] begins at

            while (true) {
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (n < 0 || extractor.sampleTime > startUs + LENGTH_US + 500_000) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance()
                        }
                    }
                }
                if (pending == null && !decodeDone) {
                    val o = decoder.dequeueOutputBuffer(info, 5_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        inChannels = decoder.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    } else if (o >= 0) {
                        if (info.size > 0 && made < total) {
                            val buf = decoder.getOutputBuffer(o)!!
                            buf.position(info.offset); buf.limit(info.offset + info.size)
                            val pcm = ShortArray(info.size / 2)
                            buf.order(ByteOrder.nativeOrder()).asShortBuffer().get(pcm)
                            // Sound from before the chosen start (the decoder begins at a sync point) is dropped.
                            val available = pcm.size / inChannels
                            val skip = if (made == 0L && info.presentationTimeUs < startUs)
                                min(available.toLong(), (startUs - info.presentationTimeUs) * inRate / 1_000_000).toInt() else 0
                            val frames = max(0L, min(((available - skip) / step).toLong(), total - made)).toInt()
                            val clip = ShortArray(frames * channels)
                            for (f in 0 until frames) {
                                val at = made + f
                                val gain = when {
                                    at < fadeIn -> at.toFloat() / fadeIn
                                    at >= fadeOutFrom -> max(0f, (total - at).toFloat() / (total - fadeOutFrom))
                                    else -> 1f
                                }
                                for (ch in 0 until channels) clip[f * channels + ch] = (pcm[(skip + f * step) * inChannels + ch] * gain).toInt().toShort()
                            }
                            if (frames > 0) { // nothing to encode from a piece that was all before the start
                                pendingStart = made
                                made += frames
                                pending = clip
                                pendingAt = 0
                            }
                        }
                        decoder.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0 || made >= total) decodeDone = true
                    }
                }
                val p = pending
                if (p != null || (decodeDone && !eosSent)) {
                    val i = encoder.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buf = encoder.getInputBuffer(i)!!
                        buf.clear()
                        if (p != null) {
                            val n = min(p.size - pendingAt, buf.capacity() / 2 / channels * channels)
                            buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(p, pendingAt, n)
                            val pts = (pendingStart + pendingAt / channels) * 1_000_000L / rate
                            encoder.queueInputBuffer(i, 0, n * 2, pts, 0)
                            pendingAt += n
                            if (pendingAt >= p.size) pending = null
                        } else {
                            encoder.queueInputBuffer(i, 0, 0, made * 1_000_000L / rate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        }
                    }
                }
                var finished = false
                while (true) {
                    val o = encoder.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxTrack = muxer.addTrack(encoder.outputFormat); muxer.start(); muxing = true
                    } else if (o >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing) muxer.writeSampleData(muxTrack, encoder.getOutputBuffer(o)!!, info)
                        encoder.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { finished = true; break }
                    } else break
                }
                if (finished) break
            }
            if (muxing) muxer.stop()
            return muxing && made > 0
        } catch (e: Exception) {
            Log.w(TAG, "No clip made from $uri", e)
            out.delete()
            return false
        } finally {
            try { decoder?.stop() } catch (e: Exception) {}
            decoder?.release()
            try { encoder?.stop() } catch (e: Exception) {}
            encoder?.release()
            try { muxer?.release() } catch (e: Exception) {}
            extractor.release()
        }
    }
}
