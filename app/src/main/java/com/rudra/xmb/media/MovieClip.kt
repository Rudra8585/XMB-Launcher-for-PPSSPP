package com.rudra.xmb.media

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A game's movie as the PSP keeps its ICON1: a short silent clip that loops on the icon. The first
 * [SECONDS] of a video are scaled to [HEIGHT]p (keeping its shape) and saved as H.264 (.mp4).
 * Frames go decoder → texture → GL scale → encoder, all on the GPU.
 */
object MovieClip {
    private const val TAG = "MovieClip"
    const val SECONDS = 7
    const val HEIGHT = 360
    private const val LENGTH_US = SECONDS * 1_000_000L
    private const val FPS = 30
    private const val BITRATE = 1_500_000

    /** Writes the clip of [uri] to [out]. False if the video couldn't be read. */
    fun make(ctx: Context, uri: Uri, out: File): Boolean {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var gl: Scaler? = null
        try {
            extractor.setDataSource(ctx, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: return false
            extractor.selectTrack(track)
            val inFormat = extractor.getTrackFormat(track)
            var srcW = inFormat.getInteger(MediaFormat.KEY_WIDTH)
            var srcH = inFormat.getInteger(MediaFormat.KEY_HEIGHT)
            val rotation = if (inFormat.containsKey(MediaFormat.KEY_ROTATION)) inFormat.getInteger(MediaFormat.KEY_ROTATION) else 0
            if (rotation == 90 || rotation == 270) { val t = srcW; srcW = srcH; srcH = t }
            // Same shape, HEIGHT tall (never larger than the source), width a multiple of 16 for the encoder.
            val h = minOf(HEIGHT, srcH) / 2 * 2
            val w = maxOf(16, ((h.toFloat() * srcW / srcH) / 16).toInt() * 16)

            val outFormat = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                configure(outFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            }
            gl = Scaler(encoder.createInputSurface(), w, h)
            encoder.start()
            decoder = MediaCodec.createDecoderByType(inFormat.getString(MediaFormat.KEY_MIME)!!).apply {
                configure(inFormat, gl.decoderSurface, null, 0); start()
            }
            out.delete()
            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var muxTrack = -1
            var muxing = false
            var frames = 0

            fun drain(endOfStream: Boolean) {
                val info = MediaCodec.BufferInfo()
                var waits = 0
                while (true) {
                    val o = encoder.dequeueOutputBuffer(info, if (endOfStream) 10_000 else 0)
                    if (o == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream || ++waits > 300) return // never hang on an encoder that stalls
                        continue
                    }
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        muxTrack = muxer.addTrack(encoder.outputFormat); muxer.start(); muxing = true
                    } else if (o >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                        if (info.size > 0 && muxing) muxer.writeSampleData(muxTrack, encoder.getOutputBuffer(o)!!, info)
                        encoder.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                }
            }

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var nextPts = 0L
            val step = 1_000_000L / FPS
            var done = false
            while (!done) {
                if (!inputDone) {
                    val i = decoder.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = extractor.readSampleData(decoder.getInputBuffer(i)!!, 0)
                        if (n < 0 || extractor.sampleTime > LENGTH_US) {
                            decoder.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true
                        } else {
                            decoder.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance()
                        }
                    }
                }
                val o = decoder.dequeueOutputBuffer(info, 5_000)
                if (o >= 0) {
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    // A steady 30 fps: frames in between are dropped.
                    val use = info.size > 0 && info.presentationTimeUs >= nextPts && info.presentationTimeUs <= LENGTH_US
                    decoder.releaseOutputBuffer(o, use)
                    if (use && gl.awaitFrame()) {
                        gl.draw(nextPts * 1000)
                        nextPts += step
                        frames++
                        drain(false)
                    }
                    if (eos || nextPts > LENGTH_US) done = true
                }
            }
            encoder.signalEndOfInputStream()
            drain(true)
            if (muxing) muxer.stop()
            return frames > 0 && muxing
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
            gl?.release()
            extractor.release()
        }
    }

    /** Draws decoded frames, scaled to the whole frame, into the encoder's input surface. */
    private class Scaler(encoderSurface: Surface, private val w: Int, private val h: Int) {
        private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: android.opengl.EGLContext
        private val surface: android.opengl.EGLSurface
        private val texSurface: SurfaceTexture
        val decoderSurface: Surface
        private val program: Int
        private val thread = HandlerThread("movie-frames").apply { start() }
        private val lock = Object()
        private var frameReady = false
        private val matrix = FloatArray(16)
        private val quad: java.nio.FloatBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(floatArrayOf(-1f, -1f, 0f, 0f, 1f, -1f, 1f, 0f, -1f, 1f, 0f, 1f, 1f, 1f, 1f, 1f)); position(0)
        }

        init {
            val v = IntArray(2)
            EGL14.eglInitialize(display, v, 0, v, 1)
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0)
            check(count[0] > 0) { "No recordable EGL config" }
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreateWindowSurface(display, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
            EGL14.eglMakeCurrent(display, surface, surface, context)
            val t = IntArray(1)
            GLES20.glGenTextures(1, t, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, t[0])
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            texSurface = SurfaceTexture(t[0])
            texSurface.setOnFrameAvailableListener({ synchronized(lock) { frameReady = true; lock.notifyAll() } }, Handler(thread.looper))
            decoderSurface = Surface(texSurface)
            program = link()
        }

        fun awaitFrame(): Boolean = synchronized(lock) {
            val until = System.currentTimeMillis() + 2500
            while (!frameReady) {
                val left = until - System.currentTimeMillis()
                if (left <= 0) return false
                lock.wait(left)
            }
            frameReady = false
            true
        }

        fun draw(ptsNs: Long) {
            texSurface.updateTexImage()
            texSurface.getTransformMatrix(matrix)
            GLES20.glViewport(0, 0, w, h)
            GLES20.glUseProgram(program)
            val pos = GLES20.glGetAttribLocation(program, "aPos")
            val tex = GLES20.glGetAttribLocation(program, "aTex")
            quad.position(0)
            GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 16, quad)
            GLES20.glEnableVertexAttribArray(pos)
            quad.position(2)
            GLES20.glVertexAttribPointer(tex, 2, GLES20.GL_FLOAT, false, 16, quad)
            GLES20.glEnableVertexAttribArray(tex)
            GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMatrix"), 1, false, matrix, 0)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            EGLExt.eglPresentationTimeANDROID(display, surface, ptsNs)
            EGL14.eglSwapBuffers(display, surface)
        }

        fun release() {
            decoderSurface.release()
            texSurface.release()
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            thread.quitSafely()
        }

        private fun link(): Int {
            fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also { GLES20.glShaderSource(it, src); GLES20.glCompileShader(it) }
            return GLES20.glCreateProgram().also {
                GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, VERTEX))
                GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT))
                GLES20.glLinkProgram(it)
            }
        }

        companion object {
            private const val EGL_RECORDABLE_ANDROID = 0x3142
            private const val VERTEX = """
                attribute vec4 aPos;
                attribute vec4 aTex;
                uniform mat4 uMatrix;
                varying vec2 vTex;
                void main() { gl_Position = aPos; vTex = (uMatrix * aTex).xy; }
            """
            private const val FRAGMENT = """
                #extension GL_OES_EGL_image_external : require
                precision mediump float;
                varying vec2 vTex;
                uniform samplerExternalOES uTex;
                void main() { gl_FragColor = texture2D(uTex, vTex); }
            """
        }
    }
}
