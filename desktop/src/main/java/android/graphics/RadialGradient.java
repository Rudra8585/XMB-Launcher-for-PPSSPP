package android.graphics;

public class RadialGradient extends Shader {
    private final float x, y, r;
    private final int[] colors;
    private final float[] pos;

    public RadialGradient(float x, float y, float r, int[] colors, float[] stops, TileMode mode) {
        this.x = x; this.y = y; this.r = r; this.colors = colors; this.pos = stops;
    }

    public RadialGradient(float x, float y, float r, int c0, int c1, TileMode mode) {
        this(x, y, r, new int[]{c0, c1}, null, mode);
    }

    @Override java.awt.Paint toAwt() {
        if (r <= 0f) return Color.awt(colors[colors.length - 1]);
        return new java.awt.RadialGradientPaint(x, y, r, stops(pos, colors.length), colors(colors));
    }
}
