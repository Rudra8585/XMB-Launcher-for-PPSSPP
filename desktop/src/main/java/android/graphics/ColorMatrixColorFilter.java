package android.graphics;

public class ColorMatrixColorFilter extends ColorFilter {
    private final ColorMatrix m;
    public ColorMatrixColorFilter(ColorMatrix m) { this.m = new ColorMatrix(m.a); }
    public ColorMatrixColorFilter(float[] a) { this.m = new ColorMatrix(a); }
    @Override int apply(int p) { return m.apply(p); }
}
