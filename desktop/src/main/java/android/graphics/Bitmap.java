package android.graphics;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;

/**
 * The desktop stand-in for Android's Bitmap, over a Java image, so the shared menu code runs unchanged.
 * Pixels are kept premultiplied, as Java draws those fastest.
 */
public class Bitmap {
    public enum Config { ARGB_8888, ALPHA_8, RGB_565 }

    public final BufferedImage img;
    /** Made by {@link #extractAlpha()}: only its alpha counts; it is drawn in the paint's colour. */
    final boolean alphaMask;

    public Bitmap(BufferedImage img) { this(img, false); }

    Bitmap(BufferedImage img, boolean alphaMask) {
        this.img = img;
        this.alphaMask = alphaMask;
    }

    /** [src] as a premultiplied ARGB image, converted if it is another kind. */
    public static Bitmap of(BufferedImage src) {
        if (src.getType() == BufferedImage.TYPE_INT_ARGB_PRE) return new Bitmap(src);
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB_PRE);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return new Bitmap(out);
    }

    public int getWidth() { return img.getWidth(); }
    public int getHeight() { return img.getHeight(); }
    public void recycle() {}
    public boolean isRecycled() { return false; }

    public static Bitmap createBitmap(int w, int h, Config config) {
        return new Bitmap(new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB_PRE));
    }

    public static Bitmap createBitmap(int[] px, int w, int h, Config config) {
        Bitmap b = createBitmap(w, h, config);
        b.img.setRGB(0, 0, w, h, px, 0, w);
        return b;
    }

    public Bitmap copy(Config config, boolean mutable) {
        Bitmap b = createBitmap(getWidth(), getHeight(), config);
        Graphics2D g = b.img.createGraphics();
        g.drawImage(img, 0, 0, null);
        g.dispose();
        return b;
    }

    /** Straight (not premultiplied) ARGB, as Android gives. */
    public void getPixels(int[] px, int offset, int stride, int x, int y, int w, int h) {
        img.getRGB(x, y, w, h, px, offset, stride);
    }

    public int getPixel(int x, int y) { return img.getRGB(x, y); }

    public Bitmap extractAlpha() {
        int w = getWidth(), h = getHeight();
        int[] px = new int[w * h];
        img.getRGB(0, 0, w, h, px, 0, w);
        for (int i = 0; i < px.length; i++) px[i] &= 0xFF000000;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        out.setRGB(0, 0, w, h, px, 0, w);
        return new Bitmap(out, true);
    }
}
