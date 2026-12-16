package android.graphics;

import java.awt.AlphaComposite;
import java.awt.BasicStroke;
import java.awt.Composite;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.LineMetrics;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Android's Canvas, drawn with Java2D: the shared menu code draws on the PC exactly as it does on the
 * phone. Blur (glows, shadows) works as Skia's does: its radius follows the canvas's scale, with
 * sigma = radius × 0.57735 + 0.5.
 */
public class Canvas {
    private final Graphics2D g;
    private final Bitmap target;
    private float layer = 1f;
    private final ArrayDeque<Object[]> stack = new ArrayDeque<>();

    public Canvas(Bitmap bitmap) {
        target = bitmap;
        g = bitmap.img.createGraphics();
        hints(g);
    }

    /** The desktop: a window's graphics, in device pixels. */
    public Canvas(Graphics2D graphics) {
        target = null;
        g = graphics;
        hints(g);
    }

    static void hints(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_COLOR_RENDERING, RenderingHints.VALUE_COLOR_RENDER_QUALITY);
    }

    public int getWidth() { return target != null ? target.getWidth() : g.getDeviceConfiguration().getBounds().width; }
    public int getHeight() { return target != null ? target.getHeight() : g.getDeviceConfiguration().getBounds().height; }

    // ---------------------------------------------------------------- state

    public int save() {
        int n = stack.size() + 1;
        stack.push(new Object[]{g.getTransform(), g.getClip(), layer});
        return n;
    }

    /** Android draws the layer apart and blends it in; here its opacity carries to what is drawn in it. */
    public int saveLayerAlpha(float l, float t, float r, float b, int alpha) {
        int n = save();
        layer *= Math.max(0, Math.min(255, alpha)) / 255f;
        return n;
    }

    public int saveLayerAlpha(RectF r, int alpha) { return saveLayerAlpha(r.left, r.top, r.right, r.bottom, alpha); }

    public void restore() {
        Object[] s = stack.pop();
        g.setTransform((AffineTransform) s[0]);
        g.setClip((Shape) s[1]);
        layer = (Float) s[2];
    }

    public void restoreToCount(int n) {
        while (stack.size() >= n && !stack.isEmpty()) restore();
    }

    public int getSaveCount() { return stack.size() + 1; }

    public void scale(float sx, float sy) { g.scale(sx, sy); }

    public void scale(float sx, float sy, float px, float py) {
        g.translate(px, py);
        g.scale(sx, sy);
        g.translate(-px, -py);
    }

    public void translate(float dx, float dy) { g.translate(dx, dy); }
    public void rotate(float degrees) { g.rotate(Math.toRadians(degrees)); }
    public void rotate(float degrees, float px, float py) { g.rotate(Math.toRadians(degrees), px, py); }

    public boolean clipRect(float l, float t, float r, float b) {
        g.clip(new Rectangle2D.Float(l, t, r - l, b - t));
        return true;
    }

    public boolean clipRect(RectF r) { return clipRect(r.left, r.top, r.right, r.bottom); }

    private float scaleNow() {
        AffineTransform t = g.getTransform();
        return (float) Math.sqrt(Math.abs(t.getDeterminant()));
    }

    // ---------------------------------------------------------------- shapes

    public void drawRect(float l, float t, float r, float b, Paint p) { shape(new Rectangle2D.Float(l, t, r - l, b - t), p); }
    public void drawRect(RectF r, Paint p) { drawRect(r.left, r.top, r.right, r.bottom, p); }
    public void drawRect(Rect r, Paint p) { drawRect(r.left, r.top, r.right, r.bottom, p); }

    public void drawRoundRect(RectF r, float rx, float ry, Paint p) {
        shape(new RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), rx * 2, ry * 2), p);
    }

    public void drawRoundRect(float l, float t, float r, float b, float rx, float ry, Paint p) {
        drawRoundRect(new RectF(l, t, r, b), rx, ry, p);
    }

    public void drawCircle(float cx, float cy, float r, Paint p) { shape(new Ellipse2D.Float(cx - r, cy - r, 2 * r, 2 * r), p); }
    public void drawOval(RectF o, Paint p) { shape(new Ellipse2D.Float(o.left, o.top, o.width(), o.height()), p); }
    public void drawPath(Path path, Paint p) { shape(path.p, p); }

    public void drawLine(float x0, float y0, float x1, float y1, Paint p) {
        Paint q = new Paint(p);
        q.style = Paint.Style.STROKE;
        shape(new Line2D.Float(x0, y0, x1, y1), q);
    }

    public void drawColor(int color) {
        AffineTransform t = g.getTransform();
        g.setTransform(new AffineTransform());
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, layer));
        g.setColor(new java.awt.Color(color, true));
        g.fill(new Rectangle(0, 0, getWidth(), getHeight()));
        g.setTransform(t);
    }

    public void drawARGB(int a, int r, int gr, int b) { drawColor(Color.argb(a, r, gr, b)); }

    private Shape outline(Shape s, Paint p) {
        if (p.style == Paint.Style.FILL) return s;
        Shape stroked = stroke(p).createStrokedShape(s);
        if (p.style == Paint.Style.STROKE) return stroked;
        java.awt.geom.Area a = new java.awt.geom.Area(s);
        a.add(new java.awt.geom.Area(stroked));
        return a;
    }

    private BasicStroke stroke(Paint p) {
        float w = p.strokeWidth > 0f ? p.strokeWidth : 1f / Math.max(0.0001f, scaleNow());
        int cap = switch (p.cap) { case ROUND -> BasicStroke.CAP_ROUND; case SQUARE -> BasicStroke.CAP_SQUARE; default -> BasicStroke.CAP_BUTT; };
        int join = switch (p.join) { case ROUND -> BasicStroke.JOIN_ROUND; case BEVEL -> BasicStroke.JOIN_BEVEL; default -> BasicStroke.JOIN_MITER; };
        return new BasicStroke(w, cap, join, 4f);
    }

    private PorterDuff.Mode mode(Paint p) {
        return p != null && p.xfermode instanceof PorterDuffXfermode x ? x.mode : null;
    }

    private Composite composite(Paint p, float alpha) {
        alpha = Math.max(0f, Math.min(1f, alpha));
        PorterDuff.Mode m = mode(p);
        if (m == null) return AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha);
        return switch (m) {
            case CLEAR -> AlphaComposite.Clear;
            case DST_OUT -> AlphaComposite.getInstance(AlphaComposite.DST_OUT, alpha);
            case DST_IN -> AlphaComposite.getInstance(AlphaComposite.DST_IN, alpha);
            case SRC_IN -> AlphaComposite.getInstance(AlphaComposite.SRC_IN, alpha);
            case SRC_ATOP -> AlphaComposite.getInstance(AlphaComposite.SRC_ATOP, alpha);
            case SRC -> AlphaComposite.getInstance(AlphaComposite.SRC, alpha);
            default -> AlphaComposite.getInstance(AlphaComposite.SRC_OVER, alpha);
        };
    }

    private void shape(Shape s, Paint p) {
        if (mode(p) == PorterDuff.Mode.MULTIPLY) { multiply(s, p); return; }
        float alpha = p.getAlpha() / 255f * layer;
        if (p.shadowRadius > 0f && (p.shadowColor >>> 24) > 0 && p.maskFilter == null) {
            blurred(outline(s, p), p.shadowColor & 0xFFFFFF, (p.shadowColor >>> 24) / 255f * layer * (p.getAlpha() / 255f),
                p.shadowRadius, p.shadowDx, p.shadowDy, null);
        }
        if (p.maskFilter instanceof BlurMaskFilter b) {
            blurred(outline(s, p), p.color & 0xFFFFFF, alpha, b.radius, 0f, 0f, p);
            return;
        }
        if (alpha <= 0f && mode(p) == null) return;
        if (p.shader != null) g.setPaint(p.shader.toAwt());
        else g.setColor(new java.awt.Color(p.color | 0xFF000000));
        g.setComposite(composite(p, alpha));
        g.fill(outline(s, p));
    }

    /**
     * [s] (already outlined, in canvas units) as a soft shape of [rgb]: drawn in device pixels on a
     * small image, blurred, and laid on the canvas.
     */
    private void blurred(Shape s, int rgb, float alpha, float radius, float dx, float dy, Paint p) {
        if (alpha <= 0f) return;
        AffineTransform t = g.getTransform();
        float sigma = (radius * 0.57735f + 0.5f) * scaleNow();
        AffineTransform at = new AffineTransform(t);
        at.translate(dx, dy);
        Shape dev = at.createTransformedShape(s);
        Rectangle b = dev.getBounds();
        int pad = (int) Math.ceil(sigma * 3) + 2;
        int w = b.width + 2 * pad, h = b.height + 2 * pad;
        if (w <= 0 || h <= 0 || (long) w * h > 40_000_000L) return;
        // The same soft shapes (a selection glow, a button) come back every frame, often only brighter
        // or dimmer: their blurred pictures are kept, keyed by the shape's outline, blur and colour.
        String key = shapeKey(dev, b) + "|" + Math.round(sigma * 8) + "|" + rgb;
        BufferedImage tmp = BLURS.get(key);
        if (tmp == null) {
            tmp = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D tg = tmp.createGraphics();
            hints(tg);
            tg.translate(pad - b.x, pad - b.y);
            tg.setColor(java.awt.Color.WHITE);
            tg.fill(dev);
            tg.dispose();
            Blur.alpha(tmp, sigma, rgb);
            BLURS.put(key, tmp);
        }
        g.setTransform(new AffineTransform());
        g.setComposite(composite(p, alpha));
        g.drawImage(tmp, b.x - pad, b.y - pad, null);
        g.setTransform(t);
    }

    private static final java.util.Map<String, BufferedImage> BLURS = java.util.Collections.synchronizedMap(
        new java.util.LinkedHashMap<String, BufferedImage>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, BufferedImage> e) { return size() > 96; }
        });

    /** A shape's outline relative to its pixel bounds, to 1/8 pixel: equal keys blur to equal pictures. */
    private static String shapeKey(Shape dev, Rectangle b) {
        StringBuilder sb = new StringBuilder(64);
        sb.append(b.width).append('x').append(b.height);
        float[] c = new float[6];
        for (java.awt.geom.PathIterator it = dev.getPathIterator(null); !it.isDone(); it.next()) {
            int type = it.currentSegment(c);
            sb.append(type);
            int n = type == java.awt.geom.PathIterator.SEG_CUBICTO ? 6 : type == java.awt.geom.PathIterator.SEG_QUADTO ? 4 : type == java.awt.geom.PathIterator.SEG_CLOSE ? 0 : 2;
            for (int i = 0; i < n; i += 2) {
                sb.append(',').append(Math.round((c[i] - b.x) * 8)).append(',').append(Math.round((c[i + 1] - b.y) * 8));
            }
        }
        return sb.toString();
    }

    /** PorterDuff MULTIPLY on a bitmap: colours and alpha multiplied where the shape is drawn. */
    private void multiply(Shape s, Paint p) {
        if (target == null) return;
        int w = target.getWidth(), h = target.getHeight();
        BufferedImage tmp = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D tg = tmp.createGraphics();
        hints(tg);
        tg.setTransform(g.getTransform());
        if (p.shader != null) tg.setPaint(p.shader.toAwt()); else tg.setColor(new java.awt.Color(p.color, true));
        tg.fill(s);
        tg.dispose();
        int[] src = new int[w * h], dst = new int[w * h];
        tmp.getRGB(0, 0, w, h, src, 0, w);
        target.img.getRGB(0, 0, w, h, dst, 0, w);
        for (int i = 0; i < dst.length; i++) {
            int sp = src[i], sa = sp >>> 24;
            if (sa == 0) continue;
            int dp = dst[i], da = dp >>> 24;
            int a = sa * da / 255;
            int r = ((sp >> 16) & 255) * ((dp >> 16) & 255) / 255;
            int gg = ((sp >> 8) & 255) * ((dp >> 8) & 255) / 255;
            int bb = (sp & 255) * (dp & 255) / 255;
            dst[i] = (a << 24) | (r << 16) | (gg << 8) | bb;
        }
        target.img.setRGB(0, 0, w, h, dst, 0, w);
    }

    // ---------------------------------------------------------------- bitmaps

    public void drawBitmap(Bitmap b, float left, float top, Paint p) {
        drawBitmap(b, null, new RectF(left, top, left + b.getWidth(), top + b.getHeight()), p);
    }

    public void drawBitmap(Bitmap b, Rect src, Rect dst, Paint p) {
        drawBitmap(b, src, new RectF(dst.left, dst.top, dst.right, dst.bottom), p);
    }

    public void drawBitmap(Bitmap b, Rect src, RectF dst, Paint p) {
        BufferedImage img = b.img;
        boolean kept = true; // a picture that lasts beyond this call, so its halves can be kept
        if (src != null) {
            int l = Math.max(0, src.left), t = Math.max(0, src.top);
            int r = Math.min(img.getWidth(), src.right), bt = Math.min(img.getHeight(), src.bottom);
            if (r <= l || bt <= t) return;
            if (l != 0 || t != 0 || r != img.getWidth() || bt != img.getHeight()) { img = img.getSubimage(l, t, r - l, bt - t); kept = false; }
        }
        if (b.alphaMask) { img = tint(img, p == null ? 0 : p.color & 0xFFFFFF); kept = false; }
        if (p != null && p.colorFilter != null && !b.alphaMask) img = filtered(img, p.colorFilter);
        float alpha = (p == null ? 1f : p.getAlpha() / 255f) * layer;
        AffineTransform at = new AffineTransform();
        at.translate(dst.left, dst.top);
        at.scale(dst.width() / img.getWidth(), dst.height() / img.getHeight());
        if (p != null && p.maskFilter instanceof BlurMaskFilter bm) {
            AffineTransform t = g.getTransform();
            AffineTransform full = new AffineTransform(t);
            full.concatenate(at);
            Rectangle bounds = full.createTransformedShape(new Rectangle2D.Float(0, 0, img.getWidth(), img.getHeight())).getBounds();
            float sigma = (bm.radius * 0.57735f + 0.5f) * scaleNow();
            int pad = (int) Math.ceil(sigma * 3) + 2;
            BufferedImage tmp = new BufferedImage(bounds.width + 2 * pad, bounds.height + 2 * pad, BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D tg = tmp.createGraphics();
            hints(tg);
            tg.translate(pad - bounds.x, pad - bounds.y);
            tg.transform(full);
            tg.drawImage(img, 0, 0, null);
            tg.dispose();
            Blur.alpha(tmp, sigma, p.color & 0xFFFFFF);
            g.setTransform(new AffineTransform());
            g.setComposite(composite(p, alpha));
            g.drawImage(tmp, bounds.x - pad, bounds.y - pad, null);
            g.setTransform(t);
            return;
        }
        if (alpha <= 0f && mode(p) == null) return;
        // Shrunk to well under half, one bilinear step skips pixels and looks rough: use a copy halved
        // (smoothly) as often as needed first, as a mipmap would.
        float k = scaleNow() * Math.max(dst.width() / img.getWidth(), dst.height() / img.getHeight());
        while (kept && k > 0f && k < 0.5f && img.getWidth() >= 4 && img.getHeight() >= 4) {
            img = half(img);
            k *= 2f;
        }
        at = new AffineTransform();
        at.translate(dst.left, dst.top);
        at.scale(dst.width() / img.getWidth(), dst.height() / img.getHeight());
        g.setComposite(composite(p, alpha));
        g.drawImage(img, at, null);
    }

    private static final java.util.Map<BufferedImage, BufferedImage> HALVES =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** Makes [img]'s halved copies ahead of time (on any thread), down to about [min] pixels across. */
    public static void warmHalves(BufferedImage img, int min) {
        while (img.getWidth() / 2 >= min && img.getHeight() / 2 >= min) img = half(img);
    }

    /** [src] at half its size, each pixel the average of four (kept while the picture is in use). */
    private static BufferedImage half(BufferedImage src) {
        BufferedImage out = HALVES.get(src);
        if (out != null) return out;
        int w = src.getWidth(), h = src.getHeight(), hw = w / 2, hh = h / 2;
        int[] in = src.getRGB(0, 0, w, h, null, 0, w);
        int[] px = new int[hw * hh];
        for (int y = 0; y < hh; y++) for (int x = 0; x < hw; x++) {
            int a = 0, r = 0, gr = 0, bl = 0;
            for (int j = 0; j < 4; j++) {
                int c = in[(y * 2 + (j >> 1)) * w + x * 2 + (j & 1)];
                int ca = c >>> 24;
                a += ca; r += ((c >> 16) & 255) * ca; gr += ((c >> 8) & 255) * ca; bl += (c & 255) * ca;
            }
            // Colours weighted by alpha, so the edges don't darken.
            px[y * hw + x] = a == 0 ? 0 : ((a / 4) << 24) | ((r / a) << 16) | ((gr / a) << 8) | (bl / a);
        }
        out = new BufferedImage(hw, hh, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, hw, hh, px, 0, hw);
        HALVES.put(src, out);
        return out;
    }

    private static BufferedImage tint(BufferedImage src, int rgb) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getRGB(0, 0, w, h, px, 0, w);
        for (int i = 0; i < px.length; i++) px[i] = (px[i] & 0xFF000000) | rgb;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        out.setRGB(0, 0, w, h, px, 0, w);
        return out;
    }


    // ---------------------------------------------------------------- colour filters, paths, meshes

    private static final java.util.Map<BufferedImage, java.util.Map<ColorFilter, BufferedImage>> FILTERED =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /** [src] through [f], kept for as long as the picture is in use. */
    private static BufferedImage filtered(BufferedImage src, ColorFilter f) {
        java.util.Map<ColorFilter, BufferedImage> m = FILTERED.computeIfAbsent(src, k -> new java.util.WeakHashMap<>());
        synchronized (m) {
            BufferedImage out = m.get(f);
            if (out != null) return out;
            int w = src.getWidth(), h = src.getHeight();
            int[] px = new int[w * h];
            src.getRGB(0, 0, w, h, px, 0, w);
            for (int i = 0; i < px.length; i++) px[i] = f.apply(px[i]);
            out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
            out.setRGB(0, 0, w, h, px, 0, w);
            m.put(f, out);
            return out;
        }
    }

    public boolean clipPath(Path path) {
        g.clip(path.p);
        return true;
    }

    public void concat(Matrix m) {
        if (m != null) g.transform(m.toAffine());
    }

    public enum VertexMode { TRIANGLES, TRIANGLE_STRIP, TRIANGLE_FAN }

    private static final java.util.Map<Bitmap, int[]> TEXELS = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    /**
     * Triangles textured from the paint's BitmapShader (the only use in the menus): drawn in device
     * pixels on a small picture, then laid on the canvas with the paint's alpha.
     */
    public void drawVertices(VertexMode mode, int vertexCount, float[] verts, int vertOffset, float[] texs, int texOffset,
                             int[] colors, int colorOffset, short[] indices, int indexOffset, int indexCount, Paint p) {
        if (!(p.shader instanceof BitmapShader bs) || texs == null) return;
        Bitmap tb = bs.bitmap;
        int tw = tb.getWidth(), th = tb.getHeight();
        int[] tex = TEXELS.computeIfAbsent(tb, k -> {
            int[] px = new int[tw * th];
            k.img.getRGB(0, 0, tw, th, px, 0, tw);
            if (p.colorFilter != null) for (int i = 0; i < px.length; i++) px[i] = p.colorFilter.apply(px[i]);
            return px;
        });
        int n = vertexCount / 2;
        AffineTransform t = g.getTransform();
        float[] dev = new float[n * 2];
        for (int i = 0; i < n; i++) {
            java.awt.geom.Point2D q = t.transform(new java.awt.geom.Point2D.Float(verts[vertOffset + i * 2], verts[vertOffset + i * 2 + 1]), null);
            dev[i * 2] = (float) q.getX(); dev[i * 2 + 1] = (float) q.getY();
        }
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            minX = Math.min(minX, dev[i * 2]); maxX = Math.max(maxX, dev[i * 2]);
            minY = Math.min(minY, dev[i * 2 + 1]); maxY = Math.max(maxY, dev[i * 2 + 1]);
        }
        int x0 = (int) Math.floor(minX), y0 = (int) Math.floor(minY);
        int w = (int) Math.ceil(maxX) - x0 + 1, h = (int) Math.ceil(maxY) - y0 + 1;
        if (w <= 0 || h <= 0 || (long) w * h > 8_000_000L) return;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE);
        int[] dst = ((java.awt.image.DataBufferInt) out.getRaster().getDataBuffer()).getData();
        int count = indices != null ? indexCount : n;
        for (int k = 0; k + 2 < count; k += 3) {
            int a = indices != null ? indices[indexOffset + k] : k;
            int b = indices != null ? indices[indexOffset + k + 1] : k + 1;
            int c = indices != null ? indices[indexOffset + k + 2] : k + 2;
            triangle(dst, w, h, x0, y0, dev, texs, texOffset, a, b, c, tex, tw, th);
        }
        g.setTransform(new AffineTransform());
        g.setComposite(composite(p, p.getAlpha() / 255f * layer));
        g.drawImage(out, x0, y0, null);
        g.setTransform(t);
    }

    /** One textured triangle, sampled at pixel centres with bilinear filtering. */
    private static void triangle(int[] dst, int w, int h, int x0, int y0, float[] d, float[] tx, int to,
                                 int a, int b, int c, int[] tex, int tw, int th) {
        float ax = d[a * 2] - x0, ay = d[a * 2 + 1] - y0;
        float bx = d[b * 2] - x0, by = d[b * 2 + 1] - y0;
        float cx = d[c * 2] - x0, cy = d[c * 2 + 1] - y0;
        float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        if (Math.abs(area) < 1e-6f) return;
        float ua = tx[to + a * 2], va = tx[to + a * 2 + 1];
        float ub = tx[to + b * 2], vb = tx[to + b * 2 + 1];
        float uc = tx[to + c * 2], vc = tx[to + c * 2 + 1];
        int minX = Math.max(0, (int) Math.floor(Math.min(ax, Math.min(bx, cx))));
        int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(ax, Math.max(bx, cx))));
        int minY = Math.max(0, (int) Math.floor(Math.min(ay, Math.min(by, cy))));
        int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(ay, Math.max(by, cy))));
        float inv = 1f / area;
        for (int y = minY; y <= maxY; y++) {
            float py = y + 0.5f;
            for (int x = minX; x <= maxX; x++) {
                float px = x + 0.5f;
                float w0 = ((bx - px) * (cy - py) - (by - py) * (cx - px)) * inv;
                float w1 = ((cx - px) * (ay - py) - (cy - py) * (ax - px)) * inv;
                float w2 = 1f - w0 - w1;
                if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue;
                float u = w0 * ua + w1 * ub + w2 * uc - 0.5f;
                float v = w0 * va + w1 * vb + w2 * vc - 0.5f;
                dst[y * w + x] = sample(tex, tw, th, u, v);
            }
        }
    }

    private static int sample(int[] tex, int tw, int th, float u, float v) {
        int iu = (int) Math.floor(u), iv = (int) Math.floor(v);
        float fu = u - iu, fv = v - iv;
        int u0 = Math.max(0, Math.min(tw - 1, iu)), u1 = Math.max(0, Math.min(tw - 1, iu + 1));
        int v0 = Math.max(0, Math.min(th - 1, iv)), v1 = Math.max(0, Math.min(th - 1, iv + 1));
        int p00 = tex[v0 * tw + u0], p10 = tex[v0 * tw + u1], p01 = tex[v1 * tw + u0], p11 = tex[v1 * tw + u1];
        int out = 0;
        for (int sh = 0; sh <= 24; sh += 8) {
            float c00 = (p00 >>> sh) & 255, c10 = (p10 >>> sh) & 255, c01 = (p01 >>> sh) & 255, c11 = (p11 >>> sh) & 255;
            float top = c00 + (c10 - c00) * fu, bot = c01 + (c11 - c01) * fu;
            out |= ((int) (top + (bot - top) * fv + 0.5f) & 255) << sh;
        }
        // Premultiply for the picture it goes into.
        int al = out >>> 24;
        if (al == 255) return out;
        int r = ((out >> 16) & 255) * al / 255, gg = ((out >> 8) & 255) * al / 255, bb = (out & 255) * al / 255;
        return (al << 24) | (r << 16) | (gg << 8) | bb;
    }

    // ---------------------------------------------------------------- text

    public void drawText(String s, float x, float y, Paint p) {
        if (s == null || s.isEmpty()) return;
        float w = p.measureText(s);
        if (p.align == Paint.Align.CENTER) x -= w / 2f;
        else if (p.align == Paint.Align.RIGHT) x -= w;
        float alpha = p.getAlpha() / 255f * layer;
        if (p.shadowRadius > 0f && (p.shadowColor >>> 24) > 0) textShadow(s, x + p.shadowDx, y + p.shadowDy, p, (p.shadowColor >>> 24) / 255f * layer);
        if (alpha <= 0f) return;
        g.setFont(p.awtFont(1f));
        if (p.shader != null) g.setPaint(p.shader.toAwt()); else g.setColor(new java.awt.Color(p.color | 0xFF000000));
        g.setComposite(composite(p, alpha));
        g.drawString(s, x, y);
    }

    public void drawText(CharSequence s, int start, int end, float x, float y, Paint p) {
        drawText(s.subSequence(start, end).toString(), x, y, p);
    }

    private record Shadow(BufferedImage img, float ox, float oy, float k) {}

    private static final Map<String, Shadow> SHADOWS = new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Shadow> e) { return size() > 3000; }
    };

    /** A text's blurred shadow, made once at the screen's scale and kept. */
    private void textShadow(String s, float x, float y, Paint p, float alpha) {
        if (alpha <= 0f) return;
        AffineTransform t = g.getTransform();
        float k = scaleNow();
        float kq = Math.max(0.05f, Math.round(k * 50f) / 50f);
        Font f = p.awtFont(kq);
        String key = s + "\u0000" + f.getFontName() + "|" + f.getSize2D() + "|" + p.letterSpacing + "|" + p.textScaleX + "|" + p.shadowRadius + "|" + (p.shadowColor & 0xFFFFFF);
        Shadow sh;
        synchronized (SHADOWS) { sh = SHADOWS.get(key); }
        if (sh == null) {
            float sigma = (p.shadowRadius * 0.57735f + 0.5f) * kq;
            int pad = (int) Math.ceil(sigma * 3) + 2;
            Rectangle2D bounds = f.getStringBounds(s, Paint.FRC);
            LineMetrics lm = f.getLineMetrics(s, Paint.FRC);
            int w = (int) Math.ceil(bounds.getWidth()) + 2 * pad + 4;
            int h = (int) Math.ceil(lm.getAscent() + lm.getDescent()) + 2 * pad;
            BufferedImage img = new BufferedImage(Math.max(1, w), Math.max(1, h), BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D tg = img.createGraphics();
            hints(tg);
            tg.setFont(f);
            tg.setColor(java.awt.Color.WHITE);
            tg.drawString(s, pad, pad + lm.getAscent());
            tg.dispose();
            Blur.alpha(img, sigma, p.shadowColor & 0xFFFFFF);
            // A fresh copy: an image whose pixels were touched directly can't be kept on the graphics card.
            BufferedImage kept = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_ARGB_PRE);
            Graphics2D kg = kept.createGraphics();
            kg.setComposite(AlphaComposite.Src);
            kg.drawImage(img, 0, 0, null);
            kg.dispose();
            sh = new Shadow(kept, pad, pad + lm.getAscent(), kq);
            synchronized (SHADOWS) { SHADOWS.put(key, sh); }
        }
        Point2D d = t.transform(new Point2D.Float(x, y), null);
        float z = k / sh.k;
        g.setTransform(new AffineTransform());
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, Math.min(1f, alpha)));
        AffineTransform at = new AffineTransform();
        at.translate(d.getX() - sh.ox * z, d.getY() - sh.oy * z);
        if (z != 1f) at.scale(z, z);
        g.drawImage(sh.img, at, null);
        g.setTransform(t);
    }

    /** Gaussian-like blur (three box passes) of an image's alpha, filled with one colour. */
    static final class Blur {
        static void alpha(BufferedImage img, float sigma, int rgb) {
            int w = img.getWidth(), h = img.getHeight();
            int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
            float[] a = new float[w * h];
            for (int i = 0; i < a.length; i++) a[i] = (px[i] >>> 24);
            int r = (int) Math.round((-1 + Math.sqrt(1 + 4 * sigma * sigma)) / 2);
            if (r >= 1) {
                float[] tmp = new float[a.length];
                for (int pass = 0; pass < 3; pass++) {
                    box(a, tmp, w, h, r, true);
                    box(tmp, a, w, h, r, false);
                }
            }
            int cr = (rgb >> 16) & 255, cg = (rgb >> 8) & 255, cb = rgb & 255;
            for (int i = 0; i < a.length; i++) {
                int al = Math.max(0, Math.min(255, Math.round(a[i])));
                px[i] = (al << 24) | ((cr * al / 255) << 16) | ((cg * al / 255) << 8) | (cb * al / 255);
            }
        }

        private static void box(float[] in, float[] out, int w, int h, int r, boolean horizontal) {
            float norm = 1f / (2 * r + 1);
            int lines = horizontal ? h : w, len = horizontal ? w : h, step = horizontal ? 1 : w;
            for (int l = 0; l < lines; l++) {
                int base = horizontal ? l * w : l;
                float sum = 0f;
                for (int i = 0; i <= r && i < len; i++) sum += in[base + i * step];
                for (int i = 0; i < len; i++) {
                    out[base + i * step] = sum * norm;
                    int add = i + r + 1, rem = i - r;
                    if (add < len) sum += in[base + add * step];
                    if (rem >= 0) sum -= in[base + rem * step];
                }
            }
        }
    }
}
