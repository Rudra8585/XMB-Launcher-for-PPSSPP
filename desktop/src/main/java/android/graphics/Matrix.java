package android.graphics;

/** A 3 × 3 matrix as Android's: [a b c; d e f; g h i] in getValues order. */
public class Matrix {
    final float[] m = {1, 0, 0, 0, 1, 0, 0, 0, 1};

    public void reset() { set(new float[]{1, 0, 0, 0, 1, 0, 0, 0, 1}); }
    void set(float[] v) { System.arraycopy(v, 0, m, 0, 9); }
    public void getValues(float[] v) { System.arraycopy(m, 0, v, 0, 9); }
    public void setValues(float[] v) { set(v); }

    private static float[] mul(float[] a, float[] b) {
        float[] r = new float[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            float s = 0;
            for (int k = 0; k < 3; k++) s += a[i * 3 + k] * b[k * 3 + j];
            r[i * 3 + j] = s;
        }
        return r;
    }

    private static float[] tr(float dx, float dy) { return new float[]{1, 0, dx, 0, 1, dy, 0, 0, 1}; }

    public boolean preTranslate(float dx, float dy) { set(mul(m, tr(dx, dy))); return true; }
    public boolean postTranslate(float dx, float dy) { set(mul(tr(dx, dy), m)); return true; }
    public boolean preScale(float sx, float sy) { set(mul(m, new float[]{sx, 0, 0, 0, sy, 0, 0, 0, 1})); return true; }
    public boolean postScale(float sx, float sy) { set(mul(new float[]{sx, 0, 0, 0, sy, 0, 0, 0, 1}, m)); return true; }
    public boolean preConcat(Matrix o) { set(mul(m, o.m)); return true; }
    public boolean postConcat(Matrix o) { set(mul(o.m, m)); return true; }
    public void setTranslate(float dx, float dy) { set(tr(dx, dy)); }

    /**
     * Java2D can't draw with perspective: the matrix as it is near the point the perspective is centred
     * on (where it maps to itself), which for the small tilts the menus use is very close.
     */
    java.awt.geom.AffineTransform toAffine() {
        float w = m[8] == 0 ? 1 : m[8];
        return new java.awt.geom.AffineTransform(m[0] / w, m[3] / w, m[1] / w, m[4] / w, m[2] / w, m[5] / w);
    }
}
