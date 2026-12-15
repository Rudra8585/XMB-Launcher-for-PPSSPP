package android.graphics;

import java.awt.MultipleGradientPaint;

public class LinearGradient extends Shader {
    private final float x0, y0, x1, y1;
    private final int[] colors;
    private final float[] pos;
    private final TileMode mode;

    public LinearGradient(float x0, float y0, float x1, float y1, int[] colors, float[] positions, TileMode mode) {
        this.x0 = x0; this.y0 = y0; this.x1 = x1; this.y1 = y1; this.colors = colors; this.pos = positions; this.mode = mode;
    }

    public LinearGradient(float x0, float y0, float x1, float y1, int c0, int c1, TileMode mode) {
        this(x0, y0, x1, y1, new int[]{c0, c1}, null, mode);
    }

    @Override java.awt.Paint toAwt() {
        if (colors.length == 1 || (x0 == x1 && y0 == y1)) return Color.awt(colors[colors.length - 1]);
        MultipleGradientPaint.CycleMethod cycle = mode == TileMode.REPEAT ? MultipleGradientPaint.CycleMethod.REPEAT
            : mode == TileMode.MIRROR ? MultipleGradientPaint.CycleMethod.REFLECT : MultipleGradientPaint.CycleMethod.NO_CYCLE;
        return new java.awt.LinearGradientPaint(x0, y0, x1, y1, stops(pos, colors.length), colors(colors), cycle);
    }
}
