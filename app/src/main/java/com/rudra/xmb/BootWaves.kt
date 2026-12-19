package com.rudra.xmb

/**
 * The waves' power-on scene for Waves Classic and Original, replayed from the PSP's own (system software
 * 6.61 in PPSSPP, traced frame by frame): where every edge is and how bright the scene is, from the lines
 * until the waves have slowed to their resting pace. The two styles do quite different things:
 *
 * Classic: the two main lines bend apart from the left into the four edges, which sweep off the screen and
 * back while it is still dark; then all of it brightens evenly.
 *
 * Original: the lines stay straight. A glow swells out of them and dissolves as they fade, and the two
 * sheets are already rolling past behind it at many times their resting pace, slowing over several seconds.
 *
 * Times are frames of the PSP's screen, 60 a second, since the first light. [edges] is for ClassicWaves.rest and
 * OriginalWaves.rest, [light] for the shader's uScene.
 */
object BootWaves {
    /** When the lines give way to the waves (seconds, both styles). */
    const val BURST = 2.2f
    /** From here to there the traced edges hand over to the resting loop, which is at [CLASSIC_JOIN] / [ORIGINAL_JOIN] then. */
    const val CLASSIC_FROM = 198f / 60f
    const val CLASSIC_TO = 214f / 60f
    const val CLASSIC_JOIN = 22.3f
    const val ORIGINAL_FROM = 620f / 60f
    const val ORIGINAL_TO = 756f / 60f
    const val ORIGINAL_JOIN = 86.7f

    private const val N = ClassicWaves.SAMPLES

    private class Track(val keys: IntArray, val per: Int, text: String) {
        val y: FloatArray
        init {
            val al = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            y = FloatArray(text.length / 2) { (al.indexOf(text[2 * it]) * 64 + al.indexOf(text[2 * it + 1])) / 4095f * 2f - 0.5f }
        }

        /** The edges at [boot] seconds into [out] (four per sample), smoothly between the traced moments. */
        fun at(boot: Float, out: FloatArray) {
            val f = (boot * 60f).coerceIn(keys.first().toFloat(), keys.last().toFloat())
            var j = 0
            while (j < keys.size - 2 && keys[j + 1] <= f) j++
            val a = maxOf(j - 1, 0); val b = j + 1; val c = minOf(j + 2, keys.size - 1)
            val h = (keys[b] - keys[j]).toFloat()
            val s = (f - keys[j]) / h
            val h00 = (1 + 2 * s) * (1 - s) * (1 - s); val h10 = s * (1 - s) * (1 - s) * h
            val h01 = s * s * (3 - 2 * s); val h11 = s * s * (s - 1) * h
            val ta = (keys[b] - keys[a]).toFloat(); val tb = (keys[c] - keys[j]).toFloat()
            val n = N * per
            for (i in 0 until N) for (e in 0 until per) {
                val q = i * per + e
                val p1 = y[j * n + q]; val p2 = y[b * n + q]
                out[i * 4 + e] = h00 * p1 + h10 * (p2 - y[a * n + q]) / ta + h01 * p2 + h11 * (y[c * n + q] - p1) / tb
            }
        }
    }

    private val classic by lazy { Track(intArrayOf(138, 140, 142, 144, 146, 148, 150, 152, 154, 156, 158, 160, 162, 164, 166, 168, 170, 172, 174, 176, 178, 180, 182, 184, 186, 188, 190, 192, 194, 196, 198, 200, 202, 204, 206, 208, 210, 212, 214), 4, CLASSIC) }
    private val original by lazy { Track(intArrayOf(142, 144, 146, 148, 150, 152, 154, 156, 158, 160, 162, 164, 166, 168, 170, 172, 174, 176, 178, 180, 182, 184, 186, 188, 190, 192, 194, 196, 198, 200, 202, 204, 206, 208, 210, 212, 214, 216, 218, 220, 224, 228, 232, 236, 240, 244, 248, 252, 256, 260, 264, 268, 272, 276, 280, 284, 288, 292, 296, 300, 312, 324, 336, 348, 360, 372, 384, 396, 408, 420, 432, 444, 456, 468, 480, 492, 504, 516, 528, 540, 552, 564, 576, 588, 600, 612, 624, 636, 648, 660, 672, 684, 696, 708, 720, 732, 744, 756), 2, ORIGINAL) }

    /** Where [style]'s edges are [boot] seconds into the scene (1 Classic, 2 Original), into [out]. */
    fun edges(style: Int, boot: Float, out: FloatArray) {
        if (style == 2) { original.at(boot, out); return }
        if (boot >= classic.keys[0] / 60f) { classic.at(boot, out); return }
        // Still the two main lines (see WaveShader), spreading slowly.
        val spread = 0.8f + 0.2f * (boot / 2.35f).coerceIn(0f, 1f)
        for (i in 0 until N) {
            out[i * 4] = 0.4975f - 0.0225f * spread; out[i * 4 + 2] = out[i * 4]
            out[i * 4 + 1] = 0.4975f + 0.0229f * spread; out[i * 4 + 3] = out[i * 4 + 1]
        }
    }

    // The light, at frames of the scene: how far the finished scene has come in; the haze round the lines,
    // its strength and how far up and down it reaches; and how far the glow from the
    // bottom has risen (Classic) or gone (Original).
    private val CF = floatArrayOf(138f, 140f, 142f, 144f, 146f, 148f, 150f, 152f, 154f, 156f, 160f, 164f, 168f, 200f)
    private val CA = floatArrayOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
    private val CH = floatArrayOf(0.28f, 0.25f, 0.24f, 0.24f, 0.21f, 0.19f, 0.17f, 0.16f, 0.16f, 0.15f, 0.14f, 0.08f, 0f, 0f)
    private val CS = floatArrayOf(0.045f, 0.07f, 0.11f, 0.165f, 0.22f, 0.32f, 0.5f, 0.8f, 1.2f, 2f, 2f, 2f, 2f, 2f)
    private val CG = floatArrayOf(0f, 0.1f, 0.2f, 0.33f, 0.45f, 0.58f, 0.72f, 0.84f, 0.93f, 1f, 1f, 1f, 1f, 1f)
    private val OF = floatArrayOf(132f, 134f, 136f, 138f, 140f, 142f, 144f, 146f, 148f, 150f, 152f, 156f, 160f, 164f, 168f)
    private val OA = floatArrayOf(0f, 0.02f, 0.06f, 0.12f, 0.20f, 0.27f, 0.35f, 0.41f, 0.46f, 0.52f, 0.58f, 0.70f, 0.84f, 0.94f, 1f)
    private val OH = floatArrayOf(0.3f, 0.33f, 0.34f, 0.32f, 0.26f, 0.18f, 0.13f, 0.1f, 0.07f, 0.04f, 0.02f, 0.01f, 0f, 0f, 0f)
    private val OS = floatArrayOf(0.035f, 0.05f, 0.105f, 0.165f, 0.21f, 0.24f, 0.25f, 0.26f, 0.28f, 0.3f, 0.3f, 0.3f, 0.3f, 0.3f, 0.3f)

    private fun read(x: FloatArray, y: FloatArray, f: Float): Float {
        if (f <= x[0]) return y[0]
        for (i in 1 until x.size) if (f < x[i]) return y[i - 1] + (y[i] - y[i - 1]) * (f - x[i - 1]) / (x[i] - x[i - 1])
        return y[y.size - 1]
    }

    /** The scene's light [boot] seconds in, into [out]: scene, haze, its reach, the risen glow. */
    fun light(style: Int, boot: Float, out: FloatArray) {
        val f = boot * 60f
        if (style == 2) { out[0] = read(OF, OA, f); out[1] = read(OF, OH, f); out[2] = read(OF, OS, f); out[3] = 0.4f * ((f - 136f) / 10f).coerceIn(0f, 1f) }
        else { out[0] = read(CF, CA, f); out[1] = read(CF, CH, f); out[2] = read(CF, CS, f); out[3] = read(CF, CG, f) }
    }

    private const val CLASSIC =
        "fNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgp" +
        "fNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgp" +
        "fNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfNgpfBgrflgvfEgrfggvfDgrffgvfCgrfggv" +
        "fBgrfhgufCgqfhgufDgqfggufEgqfggufFgqffgtfFgqffgtfFgqffgtfFgqfggsfEgpfhgsfEgpfigsfEgpfigsfFgpfigsfHgpfhgsfJgpffgrfNgpfcgr" +
        "fRgpfYgrfVgpfUgrfZgpfQgrfdgpfNgrfhgpfJgrfjgpfHgrflgpfGgrflgpfFgrflgpfFgrflgpfGgqfkgpfHgqfjgpfIgqfjgpfIgqfjgqfIgqfjgqfHgp" +
        "fkgqfHgpflgqfGgpflgqfGgpflgqfGgofkgqfIgofkgqfIgofpgqfDgoeTh3fEhVeXh1fBhVeYhzfBhUeZhxfChTeahvfChRechtfChQefhrfChPeihofChN" +
        "elhmfDhMenhkfEhLephifGhKeshgfHhJeuhefJhIewhcfLhHezhbfMhHe2hafMhGe5hYfMhGe9hXfLhGfChWfJhGfHhVfHhGfLhUfFhGfQhTfDhGfUhTfBhG" +
        "fXhSfAhGfahSe/hGfchRe/hGfdhRfAhGfehQfBhGffhQfChGfghOfChGfhhNfDhHfjhLfDhIfkhJfChJfnhHfBhKfphEe/hLfrhCe+hMfthBe+hNfthAe+hM" +
        "ftg/e/hMfug/e/hLfyg8e7hMc+j+eHijdDj3eHijdIjzeGigdMjueGiddSjpeHiZdYjjeIiWdfjdeKiTdmjXeMiQdtjQePiMd1jKeSiJd8jFeViGeCjAeZiD" +
        "eJi7eciBePi3efh/eVizeih9ebiwelh8egisenh8emipeph8erimerh8ewijeth8e1iheuh9e6ifevh9e/idewh9fEicewh8fIibexh8fMiaexh7fRiZexh7" +
        "fViXexh7fZiVexh7fdiSexh8fhiOewh+fliJewiAfqiEeviEfuh9euiHfzh3etiKf3hyesiMf7hueqiNf/hsepiNgChqeoiLgFhoemiJgIhjeliLbJm/cukT" +
        "bUmzcrkTbemqcrkObomicskIb0mZcwkBcAmOc0j7cOmCc5j1cbl2c/jvcolqdHjpc1ledMjjdClUdSjddNlKdYjYdXlCdfjTdhk6dljPdpkydsjMdxksdzjK" +
        "d5kld5jJeAkfd+jJeGkZeDjKeNkUeIjKeUkQeLjLebkMeNjLeikJePjLepkHeQjLewkFeRjKe4kDeRjIfAkBeQjIfHj+ePjHfPj6eOjIfYj0eNjKfgjseMjN" +
        "fojjeKjSfwjYeIjYf4jMeGjfgAjBeEjlgIi3eCjpgQivd/jrgXird8jpgdiod5jlgiild3jigmiad0jmZMqjbAmaZeqPa/mVZvp+bBmNaBpubFmDaTpdbLl5" +
        "ampKbSlua5o3balkbLokbjlabcoRbtlRbsn/b2lJb7nvb/lCcHngcJk8cTnTcTk3cdnHcdk0cmm8cmkycvmycwkyc3mpc4kyc/mgc/kzdHmYdFk0dQmRdKk2" +
        "dZmLdNk3djmFdPk3dumAdRk3d5l7dRk2eEl3dQk0eQlzdPkzecludOkxeolodMkwe1lhdKkwfBlZdHkxfOlOdFkzfblBdCk2fokyc/k6f1kic7k+gBkTc3lB" +
        "gNkFczlCgYj5cvlBghjvcqk8gqjocmk2gxjgcikyg4jPcdk1XNt+Y3omXotdY2oeX/tCY6oRYVsoZCoEYrsOZNn2ZArzZbnoZWrZZpnbZrq+Z1nQaAqkaAnG" +
        "aTqMaLm9akp2aVm1azpiafmvbApPaomrbLo/aymobVowa8mnbdoibHmnbkoVbSmobqoJbcmqbxn+bkmrb5n0brmtcBnqbvmucLnhbymucWnZbymtcjnRbxmq" +
        "cynJbvmndCnCbrmidTm6bnmddlmybjmXd4mpbemReLmfbamLeemTbVmGewmGbQmBfCl3bLl9fTlmbFl6fklUa+l2f0lCa4lygCkxaxltgQkharlngckTallf" +
        "gmkFaflYgrj1aWlVVUwhV7q1V1v9WcqkWQvaWwqUWpu5W/qEW1uVXOp0XCtwXdpkXStNXvpVXisrYDpGXxsKYio5X9rsY2ouYJrPZIolYUq0ZXoeYfqbZkoY" +
        "YpqDZvoUY1ptZ3oSZApYZ+oQZTpFaDoOZco0aFoNZkokaGoMZuoVaDoKZ6oHaBoIaIn5Z/oFaXnsZ8oBannfZ3n8a7nSZ1n1bQnGZwntbnm5Zrnkb+mtZknY" +
        "cVmhZcnLcrmVZVm9c/mKZNmtdTl/ZFmbdkl0Y+mJdzloY3l3eAlbYwlmeMlMYolWeXk6YhlHeiknYYk6eskSYQkvezj/YIkjeyj0YDkSSrxxT1sRS3xHUPsA" +
        "TIweUsrxTbv0VJrhTwvKVmrQUEuhWBrAUYt3WaqvUstNWyqfU+smXIqQVQsBXdqCVhrdXvp1Vxq6X/pqV/qZYNpgWNp4YYpXWapaYgpPWno+YkpHWzokYmpA" +
        "W/oLYmo6XMn1YjozXbnhYeorXrnOYXojX8m8YQobYQmpYJoRYlmXYBoGY8mEX6n5ZUlvXznsZslaXsncaElDXmnLabktXfm4avkXXXmkbBkCXPmObQjwXGl3" +
        "bcjgW9lebljTWylFbrjJWnksbvjBWdkTbzi6WTj7b3i0WLjkb6iuWFjPb7ipV+i6b2ilVzisPLxfSWsoPqwzS2saQHwHTUsKQkvbTyr5RCuyUQroRhuFUurW" +
        "SAtXVKrESespVkqyS6r8V9qgTUrQWSqOTsqlWlp9UBp5W1ptUUpOXDpdUlokXOpOU0n7XWpAVDnUXcoyVSmvXgokVgmMXhoXVwlsXhoKV/lPXfn9WQk1Xbnv" +
        "WikdXWngWzkIXPnRXFj1XGnAXXjlW8mvXojWWxmbX4jJWlmHYHi+WZlxYVi1WOlZYgiuWDlAYqioV4kmYyijVvkLY5ieVmjwY+iYVejUZDiQVWi4ZGiEVPid" +
        "ZJh1VGiEZLhiU9hrZNhOU1hWZOhAUuhCZOhDUugyNEwHRur3NpvaSKroOLuwSnrZOtuCTErIPQtSThq3P0shT+qlQZrwUaqSQ+q/U0p+RjqPVNpqSHphVkpW" +
        "SpozV5pCTKoIWLouTonfWboaUDm4WnoGUcmTWxnyUylyW4neVGlTW8nLVYk3W+m4VokeW9mlV2kHW7mTWCj0W3mAWNjjWyltWWjUWslZWejHWllFWli8Wekw" +
        "WriyWXkbWwiqWPkEW0ijWIjsW4idWBjUW8iYV6i6W/iUVyifXBiRVriEXDiPVkhoXFiOVdhNXHiNVWgxXIiNVQgXXIiNVLf+XIiOVHfoXHiOVEfUXIiQVAfD" +
        "XMiUU6e1L9unR9pPMfuGSRpDNAtiSno0Nhs9S/oiOCsXTWoPOlrxTtn7PHrMUDnnPrqnUXnTQOqEUrm+QypiU8mpRVpBVMmVR3oiVbmASZoEVnlrS4noVylX" +
        "TWnPV7lDTym3WCkvUMmhWIkcUjmNWLkJU4l7WOj3VLlrWPjlVbldWPjTVplRWOjCV1lGWNixWAk8WMigWIk0WKiOWPktWIh9WUknWHhrWZkiWGhYWckdWFhF" +
        "WfkaWFgxWhkXWFgdWikUWFgIWjkTWGf0WjkRWHffWkkRWJfLWkkQWLe4WkkRWOelWlkSWReUWnkTWUeDWqkVWWd0WukYWXdmMmtKTWm8NCszTmmxNfscT2mm" +
        "N8sGUGmbOZrvUWmOO2rXUmmAPTrBU1lxPxqrVDliQOqWVQlTQsqCVclERKpwVnk2RnpfVxkoSDpQV5kaSepDWAkNS3o3WGkATPosWKjzTmojWOjmT6oaWRjZ" +
        "UMoTWTjLUdoMWVi9UroGWWivU4oAWXihVDn7WXiSVNn2WYiDVVnyWYh0VcnuWZhkVinqWZhTVnnnWahCVsnkWcgvVvnhWegcVznfWggHV1ndWjfyV4nbWnfb" +
        "V5naWsfCV7nZWxeqV8nYW3eRV+nYW9d4V/nZXEdhWAnaXLdNWCnbXTc7WEndXcctNfr6VAl+N5rtVLl4OSrgVXlyOqrUVilrPDrIVslkPcq7V3ldP2qwWBlW" +
        "QPqlWKlPQoqcWSlIRBqUWZlARZqOWek5RwqJWjkySGqGWmkqSbqEWpkjSvqDWqkbTBqDWrkTTSqDWskKThqEWskATvqEWsj2T7qFWrjrUGqFWrjfUPqFWrjS" +
        "UYqEWqjDUfqDWqi0UlqCWrijUrqBWriRUwqAWth/U0p+WuhrU4p8WxhWU7p7W0hBU+p5W4grVBp4W8gVVEp3XCgAVHp2XIfrVJp1XPfXVMp0XXfEVOp0Xgez" +
        "VRp0XpekVTp0X0eWVVp1X/eIVYp1YMd5Opq6WTmuO/qzWbmpPUqtWjmkPpqnWrmgP+qhWymbQTqcW5mWQoqYW/mQQ9qUXFmLRSqSXJmGRlqRXNmBR4qSXPl9" +
        "SJqUXQl4SZqXXQlzSoqcXQluS2qgXPloTCqmXNlhTNqrXMlaTXqwXKlRThq0XJlITpq5XHk9Twq8XGkwT3q/XFkjT9rBXFkUUCrDXEkEUGrFXFj0ULrGXFji" +
        "UOrGXHjQUSrHXJi+UVrHXLirUYrIXPiZUbrIXTiHUfrIXYh2UirHXfhlUmrHXmhVUprGXuhGUtrGX2g4UwrFYAgrU0rFYKgfU3rFYVgVU7rGYhgLVArIYwgC" +
        "PYp7XNnyPqp3XQntP8p0XUnoQOpxXZnkQhpvXcnfQzpuXgnbRFptXinWRWptXknSRnpuXlnOR2pxXlnKSEp0XknHSRp5XinDSdp+XgnASoqFXdm8SyqMXam3" +
        "S7qTXWmxTDqbXTmrTKqiXQmjTRqpXNmZTXqwXKmPTdq2XImDTiq8XGl2TnrBXFloTrrFXElZTvrJXElKTzrMXFk6T2rPXHkqT6rSXJkaT9rVXNkKUBrXXRj7" +
        "UFrZXVjtUJrcXbjfUNreXijSUSrgXqjFUWrhXyi6UarjX8iwUfrkYGinUjrmYRieUornYdiWUtrpYriOUzrrY6iEPtpEXvoTP8pBXvoOQLpAXvoJQco/XwoF" +
        "Qso+XwoCQ8o+Xwn/RLo+Xwn8RZo/Xun6RnpBXsn4RzpFXon2R/pJXkn0SJpPXgnySTpWXbnvScpdXWnrSkpmXRnnSspuXLniSzp3XGncS5p/XBnVS/qIW8nM" +
        "TFqQW4nDTKqYW1m4TPqfWymsTUqmWwmgTYqtWumTTcq0WumFThq6Wul3TlrAWwloTprGWylaTtrLW2lNTyrQW6lAT2rVW/k0T7rZXFkoUArdXMkeUFrhXVkU" +
        "UKrlXekKUProXnkBUUrtXyj5UarxX+jwUfr2YLjpUkr6YZjjUqr8YojgQFoaYJoeQRoXYHoZQeoWYFoXQsoWYCoXQ6oVX/oYRIoWX8oXRVoXX5oWRhoZX1oU" +
        "RtodXwoSR4ohXqoPSConXkoMSLotXdoKSUo1XWoHSco9XPoESjpFXIoASqpOXAn8SxpYW6n3S2phWznxS8prWunqTBp1WpniTHp+WknYTLqHWhnOTQqQWfnD" +
        "TVqZWdm4TZqhWcmsTeqpWcmgTjqxWdmVTnq4WfmJTsq/Wjl+TxrHWnl0T2rOWslqT7rVWylhUArbW6lYUFriXClQULroXMlIUQruXXlCUWr0Xik8Ucr5Xvk3" +
        "Uhr+X8kzUnsCYLkuUtsIYcknQcn1Yho1Qon0YdotQ1n0YYopRCn1YTolROn2YOohRan4YIodRln6YCoZRwn9X7oWR6oBX0oSSEoGXtoOSNoMXloLSVoTXdoJ" +
        "SdobXUoGSkojXLoESrosXDoBSyo2W6n/S4pAWzn7S+pKWrn3TEpVWlnyTJpfWfnsTPppWanmTUp0WWnfTap+WTnXTfqIWRnOTkqSWQnGTpqcWQm9TvqmWSm1" +
        "T0qvWUmtT6q4WYmmT/rBWcmfUFrJWimZULrRWpmTUQrZWxmNUWrhW6mIUcroXEmDUirvXPl9Upr3Xbl4Uvr+XolzU1sFX2luU7sLYGlqVCsQYXlpQ4nYY3o+" +
        "REnYYwo6RQnZYpo2RcnaYjoyRnncYbovRyneYUorR8nhYLonSGnlYDojSQnqX6ofSZnwXxobSin3XnoXSqn+XdoTSxoGXToPS4oPXKoLS/oZXAoHTGojW3oE" +
        "TMouWvoATSo4Wnn9TYpEWgn6TdpPWan2TjpaWVnyTpplWRnuTupxWNnqT0p8WLnlT5qGWKngT/qRWKnbUFqcWMnVUKqmWOnQUQqxWSnLUWq7WXnGUcrFWdnB" +
        "UirOWlm9UprYWtm5UvrhW3m1U1rqXCmyU8ryXOmvVCr5XbmsVJsAXompVQsHX3mnVXsNYImlVesVYamkRam+ZKpPRlm/ZCpGRvnBY6pBR6nEYxo+SEnGYoo7" +
        "SOnKYeo4SXnOYUo1SgnTYKoxSpnYYAotSxnfX1opS5nmXrolTBnuXgohTIn2XVoeTPoAXKobTWoKXAoYTcoUW3oVTjofWuoTTpoqWloQTwo2WeoNT2pCWYoL" +
        "T8pOWToIUDpaWPoEUJpmWMoBUPpyWKn+UWp9WJn7UcqJWKn4UiqVWMn1UpqgWPnyUvqrWTnwU2q2WZnuU8rAWfnsVDrKWnnqVKrUWwnoVRreW6nmVYroXFnk" +
        "VerxXRnhVlr6XfngVssCXtneVzsKX9ncV6sRYOnbWCsWYgnbR8mpZdpdSGmrZTpaSQmtZJpXSamwY/pUSjm0Y0pRStm4YppNS2m9YepKS/nDYSpHTHnJYGpD" +
        "TQnQX6pATYnYXvo9TfnhXjo7TnnqXYo4Tun0XNo1T1n+XCozT7oJW4oxUCoUWvouUJogWnosUPosWgoqUWo4WZooUcpEWUolUipQWQojUppdWNohUvppWMof" +
        "U2p1WLoeU8qCWMocVCqOWPoaVJqaWSoZVQqmWXoXVXqyWdoWVeq9WkoUVlrIWtoTVsrSW2oSVzrcXBoRV7rmXNoQWCrvXaoPWJr3XooPWRr/X3oOWYsHYIoN" +
        "WgsOYZoNWosVYroMShmUZsp1SpmZZjpySymdZYpvS7mgZLptTEmlY/pqTNmpYzpnTVmvYmpkTdm1YapiTlm8YNpfTtnEYBpdT1nNX0paT9nWXnpYUFngXbpW" +
        "UMnqXPpUUTn1XFpSUboBW6pQUioMWxpPUpoYWppNUwokWipLU2oxWdpKU9o9WYpIVEpKWVpHVLpXWSpGVSpkWRpFVZpwWRpEVhp9WRpDVoqJWTpCVwqVWXpC" +
        "V3qhWbpBV+qtWhpBWGq5WppAWNrEWyo/WUrPW9o/WbrZXJo+WirjXXo+WprtXlo+Wwr2X0o+W3r+YEo+W/sFYUo+XHsMYlo9XOsSY5o9TDmHZ+qOTMmKZxqM" +
        "TVmNZkqKTemSZYqITnmXZLqFTvmdY9qDT4mjYvqBUAmqYip/UImyYUp+UQm6YGp8UYnEX5p6UgnNXsp5UnnYXgp3UunjXVp2U2nuXKp0U9n6XApzVEoGW2py" +
        "VLoSWupxVSofWmpwVZosWgpvVgo4WbpuVnpFWWptVvpSWUptV2peWSptV+puWSppWGp6WTpqWOqHWWpqWWqTWapqWdqfWgpqWlqrWnppWtq2WwppW0rBW5pp" +
        "W7rMXFppXCrWXRpoXJrgXfpoXQrpXupoXXryX+poXfr6YPpoXmsCYipoXtsIY1poXzsNZIpoTkl6aMqnTtl9Z9qlT2mCZwqjT+mHZjqiUHmMZVqhUPmSZHqf" +
        "UYmZY4qeUgmhYpqdUompYbqbUwmyYNqaU4m8X/qZVAnGXyqYVInRXlqXVQndXaqWVXnoXPqVVfn0XEqUVnoBW7qTVuoOWyqTV1obWrqSV9ooWkqRWDo1WfqR" +
        "WKpCWcqQWQpPWaqQWWpcWbqQWcppWdqQWip2WhqQWpqCWmqRWvqTWtqMW1qeW1qNW9qpW+qOXEq0XHqOXNq/XRqOXWrJXaqPXfrUXlqPXprdXvqOXyrmX7qO" +
        "X8ruYIqOYFr2YYqOYMr8YqqOYTsCY/qPYZsHZVqPUFlwaWq+UMlzaKq9UVl4Z8q8Uel9Ztq7UmmDZeq7UvmKZPq6U3mRZAq5U/mZYxq4VHmiYjq3VPmsYUq3" +
        "VXm2YGq2VfnBX5q1VnnMXrq1VwnYXfq0V4nkXTq0V/nxXIqzWHn9W/qzWOoKW3qyWUoYWxqyWZolWtqyWeoyWqqxWkpAWoqxWqpNWnqxWxpaWnqwW3poWpqw" +
        "W/p0WrqwXHqBWvqwXPqNW0qxXYqaW6qxXhqkXCqyXpq2XLqsXyrAXWquX6rJXjqvYCrRXwqxYLrbX/qxYVrjYNqxYgrrYaqxYtryYmqxY8r4YvqxZLr+Y4qy" +
        "ZbsBZBqzUkloadrSUolraVrSUwlwaHrRU6l1Z3rRVDl8ZmrQVMmDZWrQVUmLZHrQVcmTY5rPVjmcYqrPVrmmYcrPV0mxYNrOV9m8X/rOWGnIXxrOWOnUXjrN" +
        "WWnhXXrNWdntXNrNWjn7XFrNWqoIW9rNWwoVW3rNW3ojWyrNW+owWvrNXFo+WurNXMpLWurNXVpZWurNXfpmWvrNXqpzWxrNX0qAW0rNX9qNW6rNYGqZXBrN" +
        "YOqkXKrNYUqwXUrOYaq6XgrOYfrEXurPYlrTX9rKYrraYMrMYzrhYcrNY8rnYsrOZGruY7rPZSrzZLrPZer4ZZrPZor8ZlrQU/lhakrjVBllafrjVJlqaQrj" +
        "VTlwZ+rjVdl2ZtrjVll+ZdrjVtmGZOrjV0mPZArjV8mYYyrjWFmjYjrjWOmtYTrjWXm5YEriWgnFX1riWpnRXnriWwneXcriW1nrXTriW9n5XKriXEoGXCri" +
        "XMoUW8riXSoiW6rjXZovW4rjXjo9W2rjXtpLW1rjX4pYW0rjYCplW1rjYMpyW4rjYVp/W9rjYdqMXErkYkqYXNrkYrqjXWrkYxqvXhrkY4q5XtrkY/rDX6rk" +
        "ZHrNYHrlZOrVYVrlZVrcYlrmZcroY3rhZhrtZKriZprxZcrjZwr1ZwrmZ2r4aFrnVRlcatrzVXlhanrzVglmaXr0VplsaFr0VylzZ0r0V6l7Zkr0WCmDZVr0" +
        "WKmMZHr0WSmWY3r0WcmgYnr0WlmrYXr0Wum3YHr0W3nDX4r0W+nQXrr0XDndXir0XInqXar1XQn3XSr1XYoFXLr1XhoTXFr1XpohXCr1XzovW/r1X+o9W8r2" +
        "YJpKW6r2YUpYW6r2YdplW8r2YlpyXAr2Ysp/XGr2YyqLXOr2Y4qXXXr2Y/qjXir3ZGqtXtr3ZPq4X5r3ZZrBYFr3ZjrLYRr3ZsrTYgr3ZyraYwr3Z2rhZCr3" +
        "Z6rmZWr3Z7rrZsr2Z8r2aHrvaCr6aqrtVdlaa4sBVoleassBVxljabsBV6lqaKsBWClxZ6sCWKl5ZqsCWSmBZbsCWbmLZLsDWlmUY7sDWumfYqsDW4mqYZsD" +
        "XBm2YKsDXInDX8sDXOnPXysDXSndXpsEXZnqXgsEXhn3XYsEXqoFXRsEXzoTXMsEX8ohXIsFYHovXEsFYSo8XBsFYdpKW/sFYnpYXAsGYwplXCsGY3pyXHsG" +
        "Y+p/XNsGZEqMXVsGZKqYXfsGZRqjXqsGZZqtX1sGZiq3YBsGZsrBYOsGZ2rJYbsGaArRYpsGaGrYY6sGaKreZMsGaLrkZhsGaNroZ2sGaZrraHsGa5rraPsG" +
        "VllZbCsLVzldausLV9ljadsLWFlpaNsMWMlxZ+sMWUl5ZvsNWdmBZfsNWnmKZOsOWxmUY8sOW7mfYrsOXFmqYbsOXNm2YMsOXTnDYAsOXYnQX4sOXendXusP" +
        "XlnqXmsPXun4XesPX3oGXXsQYBoUXQsQYLoiXMsQYVovXIsRYgo9XFsRYqpLXEsRY0pYXEsRY8pmXHsRZEpzXLsRZLqAXSsSZRqMXasSZYqYXksSZeqjXvsS" +
        "ZmquX7sSZvq4YHsSZ4rBYUsSaCrJYisSaLrQYwsSaTrXZBsSaYrdZTsSabriZnsRaermZ8sRakrpaPsRa4rpabsRVtlZbHsVV8ldawsVWGljafsVWNlqaQsW" +
        "WUlxaBsWWcl5ZxsXWlmCZgsXWwmLZPsXW6mVY9sYXFmgYssYXOmsYdsYXWm4YQsYXbnEYGsYXknRX6sYXrneXwsZXznsXosZX8n6XgsZYGoIXYsZYNoVXTsa" +
        "YWojXPsaYgoxXLsaYqo/XJsbY0pMXIsbY9paXIsbZGpnXLscZOp0XQscZVqBXXscZcqNXfscZjqZXpscZqqlX0scZyqvX/scZ6q5YMscaCrCYZscaLrKYnsc" +
        "aUrRY2scabrXZHscaircZZscaorhZtscasrkaCsbavrnaVsba7rnalsbVzlZbIsdWDldaxsdWNljagseWUlqaSseWblyaDseWjl6ZysfWtmDZhsfW3mNZPsf" +
        "XCmXY+sgXMmiYtsgXVmtYfsgXcm5YTshXmnGYFshXunTX6shX3ngXwshX/nuXnsiYIn7XesiYOoJXasiYWoXXVsiYfolXRsiYoozXNsiYypBXLsjY7pOXLsj" +
        "ZEpcXMsjZNppXPsjZVp2XUsjZdqDXbsjZkqPXjsjZsqaXtsjZzqmX4skZ7qwYEskaDq6YQskaLrDYeskaTrLYsskabrSY8skairYZNskaprdZfsjawrhZzsj" +
        "a2rkaHsja8rlabsjbGrlarsjV4lZbJsiWJleaysjWTlkaisjWZlraTskWglyaEskWpl7Z0skWzmEZislW9mOZQslXImYY/slXSmjYusmXbmuYhsmXhm6YWsm" +
        "XrnHYHsnX0nUX8snX8nhXysnYEnvXpsnYOn9XgsnYUoLXbsoYcoZXXsoYlonXSsoYuo0XPsoY4pCXNsoZBpQXNsoZKpdXOsoZTpqXSspZbp3XXspZjqEXesp" +
        "ZqqQXmspZyqbXwspZ5qmX7spaBqxYHspaJq6YUspaRrDYhspaZrLYwspahrSZAspaprYZRspavrdZkspa2rhZ3soa8rjaLsobDrlafsobNrlawsoV8lYbLso" +
        "WOlea0soWYlkajspWflraVspWmlzaFspWul7Z1sqW4mFZjsqXDmOZRsqXOmZY/srXYmkYwsrXgmvYisrXmm8YXssXwnIYKssX5nVX+ssYBniX0ssYJnwXrss" +
        "YTn+XistYaoMXdstYioaXYstYrooXUstY0o2XRstY+pEXPstZHpRXPstZQpfXRstZYpsXUsuZgp5XasuZoqFXhsuZwqRXpsuZ3qcXzsuZ/qnX+suaHqxYKsu" +
        "aPq7YXsuaXrDYlsuafrLY0suanrSZEsuaurYZVsta1rdZosta8rhZ7stbCrjaPstbJrkajstbSrka1stWAlYbNstWTlea1suWdllalsuWjlsaWsuWql0aHsv" +
        "Wzl8Z2svW9mFZksvXJmPZSswXUmaZAswXdmlYwswXlmxYjswXwm9YUsxX5nJYHsxYBnWX8sxYJnkXysxYSnxXosxYXn/XksxYfoNXesyYnobXZsyYwopXVsy" +
        "Y6o3XSsyZDpFXQsyZMpTXRsyZVpgXTsyZdptXXsyZlp6XcsyZtqGXjsyZ1qSXssyZ9qdX2syaEqoYBsyaMqyYNsyaUq7YasyacrEYosyakrLY3syasrSZHsy" +
        "azrYZZsya6rdZrsybBrhZ/sybHrjaSsybOrkamsybXria5sxWElYbOsxWXlea2syWhllamsyWnlsaXsyWul0aIszW3l9Z3szXCmGZlszXNmQZSs0XYmaZBs0" +
        "XimmYxs0XqmxYls1X0m+YWs1X9nKYJs1YFnXX+s1YNnlX0s1YWnyXqs1YcoAXls1YjoOXgs1YsocXbs1Y1oqXWs1Y+o4XTs1ZIpGXSs1ZRpTXSs2ZZphXUs2" +
        "ZipuXYs2Zqp7Xes2ZyqHXms2Z5qTXus2aBqeX4s2aJqoYDs2aQqyYPs2aYq7Ycs1agrEYrs1aorLY6s1awrSZKs1a3rYZcs1a+rdZus1bFrgaCs1bLrjaVs1" +
        "bSrjaps1barha8s1WIlYbQs3Wclfa4s3Wlllans3WsltaZs4Wzl0aJs4W8l9Z4s4XHmGZms4XTmRZUs5XembZCs5XnmnYzs5XvmyYms5X5m/YYs5YCnLYLs6" +
        "YKnYYAs6YSnmX2s6YbnzXts6YhoBXns6YpoPXis6YyodXcs6Y7orXYs6ZEo5XVs6ZNpHXTs6ZWpUXUs6ZfpiXXs6ZnpvXbs6Zvp8Xhs6Z3qIXos6Z+qTXxs6" +
        "aGqeX7s6aOqpYGs6aWqzYSs5aeq8Ygs5amrEYus5atrLY9s5a1rSZOs5a8rXZgs5bDrcZys5bKrgaFs5bQriaZs4bXriats4berfbBs4WLlZbRs7Wflfa5s7" +
        "Wpllaps7Wvltaas7W3l1aKs8XAl+Z5s8XLmHZns8XWmRZUs8XhmcZDs9XrmnY0s9XymzYos9X8nAYZs9YFnMYNs9YNnZYCs9YWnnX4s+Yen0Xvs+YloCXps+" +
        "YtoQXjs+Y2oeXds+Y/osXZs+ZIo6XWs+ZSpIXVs+ZapVXVs+ZjpjXYs+ZrpwXcs9Zzp8Xjs9Z7qJXqs9aCqUXzs9aKqfX9s9aSqqYIs9aaqzYUs8ahq8Yis8" +
        "aprEYws8axrLZAs8a4rRZQs8bArXZis8bGrcZ1s7bNrfaIs7bUrhabs7bbrhavs7bhrfbEs7"
    private const val ORIGINAL =
        "gkijgLiBfwhjfWhIe8guejgWeNf/d5fodofTdae/dQesdKeadIeLdJd9dOdzdXdrdjdndzdmeGdqecdxe0d8fPeMfsefgLe3gqfShLfwhsgRiNg0ithZjNh/" +
        "jsilkIjLkjjwk7kSlQkylilOlxlll7l3mAmEmBmLl9mLh3jghWjIg2iugXiRf6hzfehVfDg3eqgZeUf8eAfhdufHdgewdVebdNeIdJd5dJdsdNdjdVdddgdb" +
        "dwddeDdjeadse0d5fQeLfwefgRe4gzfUhXfzh7gVifg6jDhgjliIkFixkjjZk/kBlXkmlslIl9llmKl9mUmLmbmQjekni6kYiXkDh2jrhWjOg3ivgYiPf7ht" +
        "ffhLfEgpergIeUfpeAfLdvewdheXdWeCdPdwdMdidOdYdTdSdddQdrdSd9dZeUdketdzfLeGfredgOe3gyfVhZf2iAgZing+jOhlj0iNkYi2k6jelYkGl0ks" +
        "mLlQmelxmtmNk+lmkdlYj9lIjdk1i8kfibkGh6jqhZjMg5irgaiJf7hmffhDfEgferf9eWfceDe9dzehdneJdfdzdbdidbdWdgdNdodKd1dMeGdTecdfe1dv" +
        "fReEfxedgUe6g5fbhff+iHgkiwhMjZh0kBidknjGlLjultkUmKk5mjlbmcnDl/mllhmMlCl1kilgkAlKjekzi8kbiZkAh3jjhVjFg0ikgViCf3hffbg7fCgY" +
        "esf2eZfUeKe1d+eZd2eBdydsdydcd3dQd/dKeMdKeddPeydafKdrfmeBgFecgme8hKfghwgIiXgyi+hejmiLkNi2kzjglYkHl6kpnhnznNnbm1nFmbmwl/mc" +
        "lgmIlAlzkeldj7lGjXktizkSiQj2htjYhLi4griXgNh1fyhSfZgvfDgNexfseifNeXeveQeVeOd+ePdreUddeddUerdRe8dUfQdcfodsgDeBghedhBe+hjfl" +
        "iGgQirg+jRhuj3ifkdjOlDj5n8oBn4n7nunynenlnKnVmynEmXmwl4mblYmFk1ltkSlUjuk6jKkfimkCiDjkhhjGhBimgkiGgJhlfwhFfbglfJgFe7fnexfK" +
        "eqeweneZepeFeud2e3drfFdmfVdmfqdsgCd5gceMg6emhafFh8frifgVjDhEjoh0kNiloHn6oMn9oLn9oFn5n5nxnpnnnVnam9nKmim5mFmlllmQlEl4kilg" +
        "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" +
        "ndnEnjnhgjgngggfgfgdgggfgigjglgogpgtgugyg0g1g6g3hBg3hIg3hQg3hZg2hig2hrg3h1g5h/g+iKhEiWhNiihYivhmi8h2jLiJjaidjqizj7jKkMjh" +
        "kej4kxkPlEkllYk6lslNmAlemVlumol9m7mLnOmZnempntm+n6nYgpgzgmglgjgegggcgfgdgfgggggkgigoglgrgpgsgtgsgzgrg5gohBglhJgihRgfhage" +
        "hkgfhvghh7gniHgwiUg8iihLixhdjAhyjQiJjiiij0i8kHjXkbjykwkMlFkllbk9lxlTmIlnmfl5m1mKnKmanfmqnym8oDnQgzg/gwgwgqglglgfgggcgcgc" +
        "gagdgZgfgZghgagigdghghgfglgcgrgYgxgUg5gPhBgLhLgIhVgIhggJhsgOh6gWiIgiiXgxinhEi3hajJhzjciOjxirkGjJkcjokzkHlLkklklAl9lamWlz" +
        "mumInFmcnbmunvm+oDnOhBhNg9g+g2gygugogmghgfgdgZgagUgYgRgYgPgXgPgWgQgUgSgRgWgNgbgIghgDgof+gxf6g7f2hGf0hSf1hff5htgAh9gLiNga" +
        "ifgtiyhEjGhfjbh8jyickJi+kijhk7kElVkmlvlHmKlmmkmCm9mbnUmwnrnCn/nOhXhchNhNhDhBg4g2gugrgkgigbgbgTgVgNgQgIgMgFgKgDgHgDgFgEgC" +
        "gHf+gLf6gRf1gYfvghfqgrfmg2fjhDfjhSflhifshzf2iGgFiagZivgxjGhOjehuj2iRkQi3kqjdlFkElgkrl7lQmWlzmxmSnLmunlnDn9nPhthvhfhfhShS" +
        "hGhFg5g5gtgsghgggWgWgMgNgEgGf+gAf5f8f2f5f1f3f1f0f4fwf7fsgBfngIfhgRfcgbfXgofUg2fShGfUhYfahrfkiBfziYgIiwghjJhAjjhjj9iJkYiy" +
        "k0jclPkHlrkxmHlZmkmAnAmincm/n2nWiAiFhxhxhjhjhVhWhHhIg4g5gqgpgcgbgPgOgEgDf6f6fyf0fsfvfofsfmfpfmfmfnfjfrfefwfZf3fUgAfOgMfJ" +
        "gZfFgpfEg7fFhPfLhmfWh9fmiXf8ixgXjMg3johdkEiGkhixk9jflbkNl4k6mWllm1mOnSmxnsnOiVibiDiEh0h1hlhnhVhXhFhHg0g1gkgjgVgTgHgEf6f4" +
        "fvfufmfnfgfifbfefYfbfXfYfYfVfbfRfgfMfnfGfxfBf+e8gNe4gee3gye5hJe/hhfLh7fciWfzizgPjQgyjuhZkMiFkqizlJjjlpkUmJlDmplxnImdnjnF" +
        "iqiviXiYiHiHh3h4hmhohThWhBhCgugvgcgbgMgKf9f6fvftfjfjfafbfSfVfNfRfJfNfHfKfIfGfLfCfQe+fYe5fje0fxewgBetgUetgqewhDe3hdfDh5fV" +
        "iXfui2gMjVgwj1hakViIk2i4lYjrl6kdmclPm9mAnZmxi8i/irisiaiaiIiKh2h3hihkhOhPg5g6gmglgTgSgBgAfyfwfjfifXfXfNfOfFfIe+fCe6e+e4e6" +
        "e5e3e8ezfCevfLerfXenflekf3ejgMekgkeog+exhbe/h6fTiafti8gNjfgzkChfkmiOlJjBltj2mQkqmwlfnOmUjOjOi+i+itisiaiZiFiFhwhwhahbhEhF" +
        "gvgvgbgagIgHf2f1fmfkfXfWfLfLfAfBe3e6ewe0erevepereqeoetele0eie+effLecfcebfvebgHeeghekg9euhce+h9fUigfwjEgSjpg6kOhnk0iZlajN" +
        "l/kCmlk5nIlzjbjejOjRi+i+iripiWiUh/h+hohohRhRg6g7gkglgPgQf7f8fpfpfZfYfKfKe9e9exezeoereheledegebedeceaegeXeoeVezeUfCeTfUeT" +
        "fqeVgDeZgfehg+euhffAiCfYinf2jNgaj0hEkchzlEimlrjbmTkTm6lPjrjtjejhjMjPi4i6ihikiKiNhzh2hbhfhEhHgugwgYgagDgEfvfvfdfcfMfLe8e8" +
        "evevejeleaedeTeXePeTeOeQeQeOeVeMeeeLereKe7eLfPeMfmeQgBeXgfehhAewhkfFiJffixf/jZglkChRkriClUi2l+jumokpj5j9jsjwjbjdjGjHiwiw" +
        "iYiZiBiChohqhQhTg5g7gigkgLgMf2f2fhfhfOfOe9e9eteuegeieUeYeLeceFeKeCeGeCeDeFeBeMeAeWeAekeBe2eDfMeHfleNgCeWgjekhGe2hsfNiUfq" +
        "i+gMjog1kUhjk/iVlqjLmVkDkJkPj5j8jmjrjSjdi9jPinjAiQixh4ighgiNhIh5gvhjgXhMf/g0fogcfTgEfAfteufYeefEeRexeHeid/eUd6eJd4eBd5d7" +
        "d9d3eFd2eRd2egd5ezd+fLeFfmeOgGebgperhPe/h3fYiif3jOgcj6hHkmh4lTismBjhkUkZkGkJj0j6jfjrjKjdizjOici/iFiuhsichTiIg6hzghhcgIhE" +
        "fwgrfZgSfDf5ewfheffKeQe0eDehd5eRdyeDdvd5dudxdwdtd2drd/dseNdveed0e0d7fNeFfreRgNeggzeyhbfJiGfliygHjfgwkMhek5iQlpjCkgkmkSkU" +
        "kAkFjrj3jVjpi/jbiojMiQi8h3iqheiXhEiCgqhrgQhTf3g6ffggfIgFezfregfSePe6eBekd1eRdseBdnd0dkdrdkdkdodidwdid7dleKdqeedye2d8fTeI" +
        "fzeWgYeohAe9hqfXiWf3jDgcjxhIkfh3lQimkokwkekfkNkRj5kDjjj1jMjni0jYibjIiCi3hoikhOiQgzh6gYhif+hIflgufNgSe2f2eifbePfBeAeodyeT" +
        "doeAdgdwdcdldbdddddZdidYdsdbd5dgeLdoeidye9d+fceMf/edgmexhQfKh8foipgMjXg1kGhik2iNk4lJkxk1kjklkQkXj6kJjjj7jKjsiwjdiWjNh7i7" +
        "hfiohDiTgnh8gLhjfxhIfXgre+gOeofxeTfTeAe3dweddieFdXdxdQdgdLdUdKdLdMdHdTdHdddLdsdSd/dbeXdoezd3fUeJf4edgfe2hKfSh2fyikgXjUg/" +
        "kHholMlblElIk2k4kkkqkPkcj4kNjfj/jEjvipjfiMjOhvi8hSiog1iSgYh7f8hhfhhFfHgneugJeXfqeDfLdwetdgeRdTd4dJdidBdRc+dEc+c7dBc4dJc4" +
        "dVc9dldFd6dReTdhewdzfReIf2ehgee+hJfeh3gBingmjYhJlflrlUlYlGlIk2k5kikrkMkcjzkNjYj+i7jviejfiAjNhhi7hDimgliPgIh3frhcfQg/e2gg" +
        "edgBeGfhdyfBdfejdQeHdDdtc6dXc0dFcyc4c0cvc5crdDcsdRcydjc8d5dKeUdceydyfUeMf6epgjfJhQfsh+gRiug1lul7lilnlVlYlGlJk0k6kekskGkc" +
        "jrkNjOj9iwjsiRjbhyjJhSi2gzihgUiJf2hwfZhUe+g3ejgXeLf3d0fWdge2dOeXdAd7c0dhcsdLcoc5cncscrckczchc/cjdPcpdkc1d9dGeZdbe5d0fdeT" +
        "gEe0gufZhbf+iLggl7mHlvlzljlllVlYlElKkvk7kYkrj+kajhkKjCj5ijjoiCjWhhjDhBivghiagCiCfjhofGhLeqgteQgNd4frdifKdPeqc+eLcxducmdV" +
        "cgc/cdcucfciclcacvcYc+cbdRckdpcxeEdEejddfGd7fredgSfEg7fthlgUmHmNl4mAlulyljlklUlVlBlGkqk3kPknjykWjTkGizj0iTjihyjPhRi7gwim" +
        "gQiPfwh2fQhceyg/eVghd7gBdjfgdOe+c9edcvd9ckdgcddGcacwcacfcecUclcPcwcRdAcXdVcjdvc0ePdIe0dhfbeAf+eqgTfngGhEmRmPmCmHl5l8lwlv" +
        "lilhlQlTk5lDkfkzkDkijlkRjFj/ikjsiDjZhijGhAixgeibf8iDfbhqe7hPedgyeAgTdnfzdQfRc9evcteOchdvcZdScUc5cTclcVcWcacNckcKcycNdGcW" +
        "dfcjd+c0ejdLfJdpfreTf7fTfng4mWmSmKmNmDmEl7l5lulslelelIlPkvk/kTkuj1kcjWkKi2j3iVjjhzjPhQi6gtilgKiOfoh2fGhcelhBeHgjdrgEdTfj" +
        "c+fBctefcgd+cWdfcQdDcOcscPcZcTcNcbcGcncFc5cKdRcVdvcjeSc4e4dUfad8fre8fXgimcmSmRmRmKmLmDmCl4l2lplplVlak9lKkjk5kGknjnkUjHkA" +
        "iljtiDjYhgjEg8iugYiYf0iBfRhoevhNePgwdygSdYfydBfRcuevcfeOcTducMdQcIc2cHchcLcRcScGcdcBcucDdEcJdhcWeCcoendCfJdofgehfaf6mhmS" +
        "mXmTmQmQmJmJl/mAlyl0lglllKlVkxlDkVkxj3kdjXkKi1j2iSjhhujNhKi3glihgBiKfdhye6hYeZg8d6gedef/dGffcxe+cfedcSd9cIdfcDdDcBcrcEcX" +
        "cKcIcVcAclb9c6cBdUcLdycceVc1e5dWfaeDfvfBmkmSmamUmVmTmPmPmGmHl6l9lplvlVlfk9lOkjk7kFknjmkTjEj/ihjqh9jVhYjAgziqgOiTfph7fFhh" +
        "ejhGeDgqdlgMdLfsc0fMchercSeLcGdsb/dPb8c1b+cfcDcOcNcCcbb8cvb8dHcEdlcSeGcnerdEfRdrfyedmjmRmbmWmYmWmUmTmNmNmCmDlyl3lflplJlY" +
        "kvlFkSkyjzkdjTkIiwjziMjdhnjIhBixgbiaf2iDfRhqethQeMg0dtgXdRf4c4fZcke5cTeZcGd5b9dbb5dAb5cpb9cVcFcHcSb+ckb7c8b/dYcJd6cbefc0" +
        "fFdYfneJmemQmamXmamZmYmWmSmRmJmJl7l+lolxlSlhk6lQkek8kAkojgkSi+j9iajmh1jQhPi5gpiigDiKfdhye4hYeVg9d1ghdYgDc+fkcnfFcVelcHeF" +
        "b9dnb3dLb1czb3ceb+cOcKcCcbb9cxb9dNcDdvcQeUcme6dHfZd7mYmOmYmYmbmambmZmXmUmOmNmBmElwl4lblqlDlZkplHkMkyjskdjLkGiojviDjYhdjB" +
        "g3ipgPiSfph5fDhgefhGd+gqdfgNdEfvcsfQcYewcJeRb9dzb2dWbyc9bzcnb5cVcDcIcScAcob8dDb/dkcIeJcaeuc5fMdumSmMmWmYmamcmcmbmamXmTmR" +
        "mHmJl3l/ljlylMljkzlRkXk9j4knjYkQi1j4iQjhhrjJhEixgciZf1iAfPhneqhNeHgydngWdLf4cyfacce7cLecb+d+b2dhbxdHbxcwb1cdb+cOcMcDcgb9" +
        "c6b8dacCd+cRejctfBdfmNmJmTmXmamcmdmcmcmZmWmVmMmOl9mFlql6lUlrk8lakhlGkDkwjjkZjBkBidjph3jQhQi3gpifgBiGfahte1hUeRg5dwgddSgA" +
        "c4fjchfEcPemcAeIb2drbwdRbuc5bxckb5cUcGcHcZb/cyb8dRb/d0cLeYcje3dRmJmFmRmVmZmbmemcmembmZmYmPmSmCmLlwmAlclzlElikqlPkNk5juki" +
        "jMkKipjxiDjXhdi+g1ilgNiMfmhzfAhZebg/d5gkdagIc+frcmfOcSewcDeSb3d1bwdabtdCbvcsb2cZcCcLcUcBcrb8dJb9dqcHeOcceudEmFmAmPmSmYma" +
        "mdmcmemcmbmamTmWmGmPl2mFljl5lMlpkzlXkXlBj4kqjXkSi0j5iPjfhojFhBirgZiSfyh4fLheemhEeDgqdigPdFfzcsfWcXe5cFecb5d/bwdkbtdKbucz" +
        "b0cfb/cPcQcDcmb9dBb9dhcFeEcXemc4mCl7mMmPmWmYmcmcmfmdmcmcmWmYmLmTl8mKlpl/lTlwk7lekflJkBkyjhkai+kAiajmh0jMhNixgliXf9h9fWhj" +
        "ewhJeMgvdrgVdNf5cyfecbfBcJelb7eIbxdtbtdTbtc6byclb8cUcMcHchb/c6b+dZcEd7cTeecul+l3mJmLmTmWmbmbmfmdmemdmYmbmOmWmAmPlvmElal2" +
        "lCllknlRkKk6jqkijIkIikjth/jShYi3gwidgIiCfhhoe7hOeWg0d0gadVf/c5fkchfJcNetb+eRbzd2btdbbsdDbwctb5cacHcMcbcDczcAdRcEdycQeXck" +
        "lylsl+mAmLmOmVmWmcmcmemfmcmfmWmdmLmYl8mQlqmElVl2k8lkkhlPkDk3jjkejBkDicjnh2jKhQiugoiSgBh2fahbe0hBeQgndugNdQf0c0facdfAcKem" +
        "b8eMbzdybudZbudCb0cub+cdcNcRcicLc8cLdccOeEcTljlil0l1mDmEmPmPmYmXmcmcmcmfmYmemQmcmEmWl1mNlimBlMlyk0lfkYlKj6kyjZkXi3j7iTje" +
        "htjAhGiigfiFf4hofRhNesgyeJgZdogAdKfncwfPcae2cJeeb8eFb1dsbydVb0dAb7cucHchcYcYcucVdLcUdwcRlWlYlplrl6l6mImHmSmRmYmYmbmdmZmf" +
        "mTmfmKmcl9mVltmLlal+lDlukqlakNlDjukqjNkPiqjyiGjUhgi1g5iXgSh5fshcfGhAeigkeAgKdhfxdFfYctfAcZepcKeRb/d7b5dlb4dSb8dAcFcycTco" +
        "cmchc/cddfcXlIlPlflhlxlxmAl/mMmKmUmUmYmbmYmfmVmhmPmfmEmbl2mTllmIlQl6k5lokelTkBk7jhkhi/kEibjnh3jIhRipgriKgFhsfghOe7gxeZgW" +
        "d5f7dcfidCfKcsezcaedcMeIcDd0b/dicAdScGdDcQc4chcvc3codUcjk0lBlZlMlwldl/lvmKl/mQmNmUmXmWmemVmhmQmhmJmel9mYlumPlcmClGlzktlg" +
        "kRlKjykyjSkXivj6iMjbhni7hCibgdh7f5hbfVg9eyggeRgFdyfrdXfTc/e9creocbeUcQeBcKdwcIdgcMdRcTdFcfc8cwc1dFcxkok5lRk+lslNl+lgmKlz" +
        "mSmDmXmPmZmYmYmdmVmfmOmemEmal2mTllmJlRl7k5lrkflXkClBjjknjCkLifjth8jNhXitgziMgPhrfrhLfJgseogQeJf1dtfcdTfFc+ewcsedcfeLcWd7" +
        "cSdscTdfcZdTcidKcudDc8c/kdk0lFk0lilCl3lUmHlnmSl3mZmEmdmOmdmUmbmXmUmYmLmWl+mSlumLlbmBlFlzksljkQlPjyk3jSkcixj/iOjghri/hHid" +
        "gkh8gBhbffg7e+gdefgBeCfndpfPdSe5c/elcweUcleEcfd2cddqcgdgcndXcxdPc+dFkYklk8kmlXk3lulLl/lemNlumYl5memBmhmHmhmKmcmLmUmLmImK" +
        "l5mGlmmAlQl3k4lqkdlakAlFjiktjCkRigjzh+jShciwg5iOgWhsf1hLfUgre1gOeYfzd9fadmfDdSeudCecc2eMcud+cqdzcrdqcvdjc3dcdEdRkfkBk1kU" +
        "lNkslilDl2lWmHlmmUlxmdl5mil/mjmDmgmFmZmGmPmGmBmFlwmBlbl6lElvkrlikPlQjxk6jSkhiykFiQjmhvjFhNijgriAgJhefpg9fKgdeugAeTfld7fN" +
        "dme3dVekdHeUc+eGc4d7c3dyc6dsdBdndKdikPjtkpkGlCkglZk3lulMmAldmOlqmZl0mgl7mjmBmimEmdmHmVmHmImGl5mClml8lQlzk4lnkdlYkAlFjiku" +
        "jCkViij4iBjZhfi4g+iWgehzf+hRffgvfDgQeofyeQfYd6fAdoesdZeadPeNdIeCdFd5dGdzdLdvdTdsj+jYkcj3k3kTlQkslllBl4lTmIlimUlumdl3mil+" +
        "mjmDmgmGmZmHmPmGmBmDlwl+lbl2lElrkqlekPlNjxk5jSkiizkIiSjrhxjMhRirgxiJgRhmfzhEfXgie8gDekfmeOfMd7e1dseidgeTdYeIdUd/dUd6dXd2" +
        "ded0jujFkOjmkrkElEkflck2lwlKmBlamPlomalymhl6mkmAmjmEmemFmWmFmJmCl5l+lml3lQltk3likdlTkAlCjiktjDkWijj8iDjfhji/hDieglh8gHhZ" +
        "fqg2fPgVe3f2ehfaeOfBd+esdyebdpeOdkeFdjd+dld3dodvjeixj/jVkdj0k5kQlRkplnk/l5lRmJlhmVltmel2mjl8mlmAmimBmcmBmRl/mDl7lyl1ldlt" +
        "lFljkrlXkPlIjxk3jTkiizkKiUjvh0jShViyg3iRgZhuf9hMfigqfJgKezfseffQePe5eCekd6eUd1eHd0d9d0d3dzd3jOifjvjDkPjjkskBlFkclckzlwlI" +
        "mBlZmPlmmalwmhl3mll8mkl9mgl9mYl7mMl4l8lylplslSljk5lZkelMkBk9jjkrjEkWikj+iFjjhmjFhIimgriEgOhif0hAfbgffEf/ewfhegfGeTeveKeb" +
        "eFeMeDeCeBd+d8eEi+iLjfiwkAjSkdjxk5kNlRknlmk9l5lQmIlfmVlrmelzmjl4mll6mjl6mdl4mTl1mFlwlzlqlelilHlZkslOkQlBjzkxjUkfi1kKiWjy" +
        "h3jXhZi5g8iaggh4gFhXfsg1fVgUfBf1ewfYeje/eZeqeTeZePeOeLeIeBeJith2jPicjwi/kOjgkrj+lEkZlbkxlvlGmBlXmPlkmalumhl0mll3mll3mhl2" +
        "mZlymMlul9lolplglTlYk6lOkflDkCk1jkkmjGkTinj+iJjmhqjLhNiugxiOgVhtf8hLflgqfRgJe/frexfQene4egemeaeYeUeQeIeOidhgi/iGjfirj+jN" +
        "kbjtk2kKlPkkllk7l4lOmIldmVlomelvmkl0mll1mjl0mdlxmSlsmFlmlzlelflWlHlNkulDkSk3j1kpjXkZi4kHiajyh7jbhejAhBijgmiEgNhjf2hBfhgf" +
        "fPgAe/fjezfJeqe1elekejeXeleKiOhKiuhxjPiWjui6kMjbkoj6lCkWlZkvlulEmAlVmOlimZlrmhlwmklymklymglvmYlqmMlkl8ldlplVlUlMk7lCkhk3" +
        "kFkrjnkdjJkOirj8iNjnhvjQhTi1g3iYgdh5gFhZfwg4fdgXfNf5fAfde3fGexeyeweheyeRh+g0idhci+iCjeimj8jIkZjokzkGlMkhlik4l1lLmFlamSll" +
        "mclsmilwmklwmilumclpmSljmElclzlTlflKlIlBkvk3kUksj3kfjakSi9kCifjwiCjchljFhJirguiPgVhwf/hQfrgwfagRfNf0fEfae+fDe8eve7echvgg" +
        "iMhHishtjNiRjsi0kJjVkkj1k9kRlUkrlplAl6lSmJlfmVlomdltmilumiltmelpmXljmLlbl7lSlplJlTk/k8k1kikrkHkfjrkTjPkGiyj2iVjlh4jRhbi7" +
        "hAiigmiGgOhpf5hKfogrfagMfRfwfKfXfDfDe3ezhggMh8gzichYi8h8jbifj5jBkVjikukAlGkclbk0lvlHl/lXmNlimXlpmelsmglsmflpmZljmQlbmClS" +
        "lylJlek+lIk0kwkpkXkej8kTjgkHjEj6injriKjahujHhSiyg3iZgeh+gIhif2hEfnglfcgIfVftfNfWfAfEhRf6hsgfiLhDirhnjLiKjpitkEjOkejuk3kL" +
        "lNkllik7l0lNmDlbmPlkmYlpmclrmdlomaljmTlcmIlTl5lJlok+lTkzk9koklkdkLkTjxkHjVj8i5jvidjhiAjQhki+hJipgwiRgZh3gFhcf0g/fogiffgG" +
        "fYfsfOfThDfmhdgLh7gvibhTi6h2jYiZj0i6kOjbknj5k+kUlTktlnlBl3lSmFlemPllmWlomZlomYlkmTldmLlUl/lKlwk/lekzlJkokzkdkakSkBkHjmj9" +
        "jLjxivjliTjXh3jHhci1hCihgqiKgVhxgDhXf0g9fqghfjgFfefng1fUhOf4hsgbiLg/iqhijHiEjkimj+jHkXjmkvkClEkdlYkzlqlGl5lVmFlfmOllmTln" +
        "mUlkmSlfmMlWmClMl1lBllk1lTkok+kdkokSkQkHj2j8jcjyjBjnimjbiKjOhvi+hVitg8iZgmiDgShsgChUf2g7fughfngDgofIhAfmhdgHh7gqiahNi3hw" +
        "jTiSjuiykHjSkfjwk1kLlKkklck5ltlKl6lXmElgmLlkmPlkmOlgmKlYmDlPl4lDlrk3lbkqlIkdk0kRkdkGkGj8jtjyjTjoi5jdiejSiDjFhoi2hPilg3iT" +
        "gjh+gRhpgEhSf6g6fygfgce7gyfXhOf2hsgXiKg5inhbjDh9jeiej3i+kPjcklj5k6kTlOkqlfk+lulNl5lYmClfmHlhmJlfmHlamClRl5lHluk6lgktlPkg" +
        "k9kSkokGkSj7j7jwjijmjJjdivjTiVjJh7i9hiiwhKigg0iOghh6gShlgHhQf/g7gQevglfJhAfnhdgHh7gniYhIizhpjOiKjniqj/jJkVjmkrkBk/kalQkv" +
        "lglBltlOl3lYl+ldmClemClal/lUl5lKlvk+ljkxlUkjlEkVkxkHkdj7kHjvjwjljYjbi/jTimjKiNjBh1i3hdirhGicgziLgih4gVhjgNhOgDelgYe9gzfa" +
        "hPf4hsgYiIg4ijhYi+h4jXiXjvi2kGjTkbjvkvkIlCkflSkzlglDlrlOlzlWl5lal7lZl6lUl2lNlulClkk2lYkolJkZk4kLklj9kQjwj7jkjkjajNjRi1jJ" +
        "idjCiFi6huixhYimhEiZgziJglh3gbhkf2ecgMezgmfNhBfrhdgJh5goiUhHiuhmjHiFjfijj2jAkMjckgj2kzkOlDkjlSk1lelDlolNlulUlylWlzlUlxlO" +
        "lrlFlkk6lZktlMkek9kPkrkAkZjykEjljvjajZjQjCjIisjBiVi6h/izhqishWiihFiWg2iJgqh6foeSf/epgZfDg0fehPf8hqgZiEg4iehWi3h0jQiSjniu" +
        "j9jKkRjkkkj8k1kSlEkllQk1lblBlilKlnlPlqlQlplOlmlHlgk+lYkylNkklAkVkwkFkfj2kNjoj5jbjljRjQjIi6jBili7iQi1h8ivhoinhXiehHiVg6iM" +
        "fYeGfyefgMe5gmfUhBfvhbgMh1gqiPhHiohljAiCjXiejti4kCjSkVjqkmkAk1kUlDkllOk0lWk/lclHlglLlhlLlflIlblAlUk2lLkplAkakzkLkkj7kUjs" +
        "kCjejvjTjbjJjHjCizi8ifi2iMixh5irhoijhYichKiZfNd5fkeWf9ewgYfJgyfkhNgAhmgdiAg6iYhXiwhzjIiOjeinjzjAkGjXkYjtkokCk1kVlBkllKkz" +
        "lRk+lVlFlXlJlWlIlTlElOk7lHkwk+khkzkRkmkBkYjxkIjij3jWjljLjSjDi/i9iti4iaiziJith5imhqihhaiifFdwfXeNfvemgKe/gkfZg+f1hXgShwgu" +
        "iIhKighli3h/jNiXjjivj3jFkKjbkajwkpkDk0kVk9kllEkzlIk9lKlElKlGlIlFlFk/k/k1k5kokwkZkmkJkaj4kNjoj+jajtjOjbjFjJi+i3i4imiziXiu" +
        "iJioh6ikhoile+drfLeEfhecf7e1gVfPgvfrhIgGhggih4g9iPhXimhwi9iHjTiejoi0j7jKkNjekcjykokEkykVk5kkk9kwlAk5lAk/k/lAk8k9k3k3kykt" +
        "krkgkjkRkZkBkOjxkBjhjyjUjjjIjSi+jCi3iyixijisiWioiJilh5ine1dofAd9fUeTfsergFfFgffgg4f8hQgYhogyiAhLiXhkiuh7jEiQjZimjsi6j+jO" +
        "kOjhkbj0kmkFkvkUk1khk4ksk6k0k5k4k2k4kyk1kskukmklkdkYkUkKkKj7j/jsjzjdjmjQjYjEjKi7i7iyitisigimiUiiiKigetdme3d2fJeKfeehf2e7" +
        "gOfWgnfyhAgNhYgohwhBiIhZifhvi1iEjJiZjdisjvi/j/jSkOjkkaj0kkkEkrkSkwkdkzkmk0kskykvkvkvkpkrkiklkakckQkRkFkFj6j4jujrjhjfjUjS" +
        "jIjHi8i8ixiyioioigigiaibeldlevdye+eDfSeYfoexf/fLgXfngvgDhHgdhfg3h3hPiOhlilh6i6iOjOigjhiyjxjEkAjVkNjlkYj0kgkCkmkOkqkYkskg" +
        "ksklkqknkmkmkgkikZkbkQkSkGkIj7j8jvjvjjjijXjWjLjKi/i/i1i1isitilimihiiefdkepdve3d+fJeSfdepfzfDgKffghf7g5gWhSgwhqhIiBhfiYhz" +
        "iuiGjCiYjVipjmi6j2jKkDjZkOjokXj2kekCkjkNkmkVkmkbklkfkikgkdkdkWkZkPkRkGkIj8j+jyjyjnjmjbjajPjOjEjDi5i5iviwioiqilin"
}
