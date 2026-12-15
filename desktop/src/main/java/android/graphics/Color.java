package android.graphics;

public class Color {
    public static final int BLACK = 0xFF000000;
    public static final int WHITE = 0xFFFFFFFF;
    public static final int TRANSPARENT = 0;
    public static final int GRAY = 0xFF888888;
    public static int argb(int a, int r, int g, int b) { return (a << 24) | ((r & 255) << 16) | ((g & 255) << 8) | (b & 255); }
    public static int rgb(int r, int g, int b) { return argb(255, r, g, b); }
    public static int alpha(int c) { return c >>> 24; }
    public static int red(int c) { return (c >> 16) & 255; }
    public static int green(int c) { return (c >> 8) & 255; }
    public static int blue(int c) { return c & 255; }

    public static void colorToHSV(int c, float[] hsv) {
        float[] hsb = java.awt.Color.RGBtoHSB(red(c), green(c), blue(c), null);
        hsv[0] = hsb[0] * 360f; hsv[1] = hsb[1]; hsv[2] = hsb[2];
    }

    public static int HSVToColor(float[] hsv) {
        float h = ((hsv[0] % 360f) + 360f) % 360f / 360f;
        return 0xFF000000 | (java.awt.Color.HSBtoRGB(h, hsv[1], hsv[2]) & 0xFFFFFF);
    }

    static java.awt.Color awt(int c) { return new java.awt.Color(c, true); }
}
