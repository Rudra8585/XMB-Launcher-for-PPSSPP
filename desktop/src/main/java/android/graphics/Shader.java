package android.graphics;

public abstract class Shader {
    public enum TileMode { CLAMP, REPEAT, MIRROR }
    abstract java.awt.Paint toAwt();

    /** Java wants strictly rising stops; Android allows repeats (a hard edge). */
    static float[] stops(float[] pos, int n) {
        float[] out = new float[n];
        for (int i = 0; i < n; i++) out[i] = pos != null ? pos[i] : (n == 1 ? 0f : i / (float) (n - 1));
        for (int i = 1; i < n; i++) if (out[i] <= out[i - 1]) out[i] = Math.min(1f, out[i - 1] + 1e-5f);
        for (int i = n - 2; i >= 0; i--) if (out[i] >= out[i + 1]) out[i] = out[i + 1] - 1e-5f;
        return out;
    }

    static java.awt.Color[] colors(int[] c) {
        java.awt.Color[] out = new java.awt.Color[c.length];
        for (int i = 0; i < c.length; i++) out[i] = Color.awt(c[i]);
        return out;
    }
}
