package com.rudra.xmb

/**
 * Original as the PSP draws it (system software 6.61), replayed from PPSSPP's XMB.
 *
 * Two see-through sheets, a stronger and a fainter one, travel across the screen and sway past each
 * other. Their motion isn't a simple sum of swells, so it is kept as it was measured: each edge is
 * [MEAN] plus [MODES] shapes ([SHAPES]), and [TABLE] holds how much of each shape there is every [STEP]
 * seconds (points of a uniform cubic B-spline, so it runs smoothly in between). After [PHASES] steps,
 * about 8 minutes, it runs on from the start, where the two ends were blended together.
 * Heights are parts of the screen's height, 0 at the top. [rest] hands them to the shader as uEdge.
 */
object OriginalWaves {
    private const val STEP = 1.99759f
    private const val PHASES = 251
    private const val MODES = 5

    private fun smooth(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3f - 2f * t)
    }

    /** The stronger sheet's shapes, then the fainter one's, step by step. */
    private val table: FloatArray by lazy {
        val al = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        FloatArray(TABLE.length / 2) {
            val m = it % (2 * MODES)
            LOW[m] + (HIGH[m] - LOW[m]) * (al.indexOf(TABLE[2 * it]) * 64 + al.indexOf(TABLE[2 * it + 1])) / 4095f
        }
    }
    private val now = FloatArray(2 * MODES)

    /**
     * Where the two sheets' edges are at [time] and [boot] seconds into the power-on scene, into [out]:
     * four per sample (the stronger sheet, the fainter, then two unused). During the scene they are the
     * PSP's own (BootWaves), which run on into these.
     */
    @Synchronized
    fun rest(time: Float, boot: Float, out: FloatArray) {
        if (boot < ClassicWaves.BOOT_DONE) {
            if (boot < BootWaves.ORIGINAL_FROM) { BootWaves.edges(2, boot, out); return }
            val t = BootWaves.ORIGINAL_JOIN + boot - BootWaves.ORIGINAL_TO
            shift = t - time
            cycle(t, out)
            if (boot >= BootWaves.ORIGINAL_TO) return
            BootWaves.edges(2, boot, traced)
            val k = smooth(BootWaves.ORIGINAL_FROM, BootWaves.ORIGINAL_TO, boot)
            for (i in out.indices) out[i] = traced[i] + (out[i] - traced[i]) * k
        } else cycle(time + shift, out)
    }

    /** What the waves' clock is ahead by, so they run on from where the power-on scene left them. */
    private var shift = 0f
    private val traced = FloatArray(ClassicWaves.SAMPLES * 4)

    private fun cycle(t: Float, out: FloatArray) {
        var f = (t / STEP) % PHASES
        if (f < 0f) f += PHASES
        val j = f.toInt().coerceAtMost(PHASES - 1)
        val s = f - j
        val w0 = (1f - s) * (1f - s) * (1f - s) / 6f
        val w1 = (3f * s * s * s - 6f * s * s + 4f) / 6f
        val w2 = (-3f * s * s * s + 3f * s * s + 3f * s + 1f) / 6f
        val w3 = s * s * s / 6f
        val n = 2 * MODES
        val tb = table
        val r0 = j * n; val r1 = (j + 1) % PHASES * n; val r2 = (j + 2) % PHASES * n; val r3 = (j + 3) % PHASES * n
        for (m in 0 until n) now[m] = tb[r0 + m] * w0 + tb[r1 + m] * w1 + tb[r2 + m] * w2 + tb[r3 + m] * w3
        val count = ClassicWaves.SAMPLES
        for (i in 0 until count) {
            for (e in 0 until 2) {
                var y = 0f
                for (m in 0 until MODES) y += SHAPES[m * count + i] * now[e * MODES + m]
                out[i * 4 + e] = MEAN[i] + y
            }
            out[i * 4 + 2] = 0f; out[i * 4 + 3] = 0f
        }
    }

    private val MEAN = floatArrayOf(
        0.59503f, 0.59457f, 0.59413f, 0.59374f, 0.59339f, 0.5931f, 0.59287f, 0.5927f, 0.5926f, 0.59257f,
        0.59262f, 0.59275f, 0.59296f, 0.59326f, 0.59364f, 0.5941f, 0.59465f, 0.59528f, 0.59599f, 0.59679f,
        0.59767f, 0.59863f, 0.59967f, 0.60078f, 0.60197f, 0.60323f, 0.60455f, 0.60594f, 0.60739f, 0.6089f,
        0.61046f, 0.61206f, 0.61371f, 0.61539f, 0.6171f, 0.61884f, 0.62059f, 0.62234f, 0.6241f, 0.62584f,
        0.62756f,
    )
    private val SHAPES = floatArrayOf(
        -0.075383f, -0.066344f, -0.055773f, -0.043865f, -0.030814f, -0.016808f, -0.0020326f, 0.013333f, 0.029113f, 0.045139f,
        0.061248f, 0.077285f, 0.093099f, 0.10855f, 0.1235f, 0.13783f, 0.15141f, 0.16413f, 0.17591f, 0.18663f,
        0.19622f, 0.2046f, 0.2117f, 0.21748f, 0.22187f, 0.22484f, 0.22637f, 0.22642f, 0.22499f, 0.22208f,
        0.21768f, 0.21181f, 0.2045f, 0.19576f, 0.18565f, 0.1742f, 0.16146f, 0.1475f, 0.13237f, 0.11615f,
        0.098907f, -0.14451f, -0.15726f, -0.16908f, -0.17978f, -0.18918f, -0.19712f, -0.20349f, -0.2082f, -0.21118f,
        -0.21238f, -0.21179f, -0.2094f, -0.20523f, -0.19932f, -0.19172f, -0.1825f, -0.17175f, -0.15955f, -0.14602f,
        -0.13127f, -0.11542f, -0.098611f, -0.080982f, -0.062675f, -0.043838f, -0.024622f, -0.0051785f, 0.014339f, 0.033779f,
        0.052993f, 0.071833f, 0.090158f, 0.10783f, 0.12472f, 0.1407f, 0.15566f, 0.16949f, 0.1821f, 0.19341f,
        0.20334f, 0.21183f, -0.34596f, -0.31406f, -0.28444f, -0.25626f, -0.22887f, -0.20186f, -0.17498f, -0.14814f,
        -0.12135f, -0.094759f, -0.068573f, -0.043068f, -0.018565f, 0.0045916f, 0.026044f, 0.045439f, 0.06244f, 0.076735f,
        0.08805f, 0.096158f, 0.10088f, 0.1021f, 0.099768f, 0.09388f, 0.084514f, 0.071809f, 0.055966f, 0.037248f,
        0.015972f, -0.0074931f, -0.032739f, -0.059321f, -0.086775f, -0.11462f, -0.14239f, -0.16962f, -0.19588f, -0.22081f,
        -0.2441f, -0.26553f, -0.285f, -0.30786f, -0.25249f, -0.19658f, -0.14105f, -0.08691f, -0.03522f, 0.012972f,
        0.056663f, 0.094939f, 0.127f, 0.1522f, 0.17004f, 0.18025f, 0.18271f, 0.17754f, 0.16506f, 0.14581f,
        0.12053f, 0.090149f, 0.055769f, 0.01866f, -0.019784f, -0.058068f, -0.094631f, -0.12789f, -0.15627f, -0.1783f,
        -0.19258f, -0.19795f, -0.19347f, -0.17851f, -0.15286f, -0.11676f, -0.071016f, -0.017069f, 0.042894f, 0.10585f,
        0.16785f, 0.22388f, 0.26776f, 0.29207f, 0.28328f, 0.22499f, 0.14551f, 0.058971f, -0.024027f, -0.095941f,
        -0.15187f, -0.18912f, -0.20689f, -0.20585f, -0.18784f, -0.1556f, -0.11244f, -0.062034f, -0.008183f, 0.045396f,
        0.095228f, 0.13823f, 0.17185f, 0.19412f, 0.20378f, 0.20028f, 0.18383f, 0.15536f, 0.11653f, 0.069623f,
        0.017516f, -0.036476f, -0.088709f, -0.13538f, -0.1727f, -0.19714f, -0.20562f, -0.19579f, -0.16635f, -0.11732f,
        -0.050404f, 0.030662f, 0.1197f, 0.20768f, 0.28228f,
    )
    private val LOW = floatArrayOf(-1.1241f, -0.89125f, -0.23156f, -0.087233f, -0.036077f, -0.97338f, -0.91471f, -0.32378f, -0.15864f, -0.088266f)
    private val HIGH = floatArrayOf(0.86267f, 0.94492f, 0.38299f, 0.08394f, 0.02933f, 0.85027f, 0.84287f, 0.38453f, 0.13284f, 0.097261f)
    private const val TABLE =
        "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"
}
