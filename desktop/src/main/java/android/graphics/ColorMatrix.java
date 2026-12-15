package android.graphics;

/** A 4 × 5 colour matrix, as Android's: each output channel a mix of R, G, B, A plus an offset (0..255). */
public class ColorMatrix {
    final float[] a = new float[20];

    public ColorMatrix() { reset(); }
    public ColorMatrix(float[] src) { System.arraycopy(src, 0, a, 0, 20); }

    public void reset() {
        java.util.Arrays.fill(a, 0f);
        a[0] = a[6] = a[12] = a[18] = 1f;
    }

    public void setSaturation(float sat) {
        reset();
        float invSat = 1 - sat;
        float r = 0.213f * invSat, g = 0.715f * invSat, b = 0.072f * invSat;
        a[0] = r + sat; a[1] = g; a[2] = b;
        a[5] = r; a[6] = g + sat; a[7] = b;
        a[10] = r; a[11] = g; a[12] = b + sat;
    }

    /** this = post × this. */
    public void postConcat(ColorMatrix post) { set(concat(post.a, a)); }
    public void preConcat(ColorMatrix pre) { set(concat(a, pre.a)); }
    public void set(ColorMatrix o) { set(o.a); }
    private void set(float[] v) { System.arraycopy(v, 0, a, 0, 20); }

    private static float[] concat(float[] x, float[] y) {
        float[] o = new float[20];
        for (int j = 0; j < 20; j += 5) for (int i = 0; i < 4; i++) {
            o[j + i] = x[j] * y[i] + x[j + 1] * y[5 + i] + x[j + 2] * y[10 + i] + x[j + 3] * y[15 + i];
        }
        for (int j = 0; j < 20; j += 5) {
            o[j + 4] = x[j] * y[4] + x[j + 1] * y[9] + x[j + 2] * y[14] + x[j + 3] * y[19] + x[j + 4];
        }
        return o;
    }

    /** One straight (not premultiplied) ARGB pixel through the matrix. */
    int apply(int p) {
        float A = p >>> 24, R = (p >> 16) & 255, G = (p >> 8) & 255, B = p & 255;
        int r = clamp(a[0] * R + a[1] * G + a[2] * B + a[3] * A + a[4]);
        int g = clamp(a[5] * R + a[6] * G + a[7] * B + a[8] * A + a[9]);
        int b = clamp(a[10] * R + a[11] * G + a[12] * B + a[13] * A + a[14]);
        int al = clamp(a[15] * R + a[16] * G + a[17] * B + a[18] * A + a[19]);
        return (al << 24) | (r << 16) | (g << 8) | b;
    }

    private static int clamp(float v) { return v < 0 ? 0 : v > 255 ? 255 : (int) (v + 0.5f); }
}
