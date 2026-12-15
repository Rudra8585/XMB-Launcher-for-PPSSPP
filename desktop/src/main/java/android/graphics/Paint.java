package android.graphics;

import java.awt.Font;
import java.awt.font.FontRenderContext;
import java.awt.font.LineMetrics;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.util.HashMap;
import java.util.Map;

/** Android's Paint, with what the shared menu code uses. */
public class Paint {
    public enum Style { FILL, STROKE, FILL_AND_STROKE }
    public enum Align { LEFT, CENTER, RIGHT }
    public enum Cap { BUTT, ROUND, SQUARE }
    public enum Join { MITER, ROUND, BEVEL }

    public static final int ANTI_ALIAS_FLAG = 1;
    public static final int FILTER_BITMAP_FLAG = 2;
    public static final int DITHER_FLAG = 4;
    public static final int SUBPIXEL_TEXT_FLAG = 0x80;
    public static final int LINEAR_TEXT_FLAG = 0x40;

    int color = 0xFF000000;
    Style style = Style.FILL;
    float strokeWidth = 0f;
    Cap cap = Cap.BUTT;
    Join join = Join.MITER;
    float textSize = 12f;
    Align align = Align.LEFT;
    Typeface typeface;
    float letterSpacing = 0f;
    float textScaleX = 1f;
    Shader shader;
    Xfermode xfermode;
    MaskFilter maskFilter;
    boolean filterBitmap;
    boolean antiAlias;
    float shadowRadius, shadowDx, shadowDy;
    int shadowColor;

    public Paint() {}

    public Paint(int flags) {
        antiAlias = (flags & ANTI_ALIAS_FLAG) != 0;
        filterBitmap = (flags & FILTER_BITMAP_FLAG) != 0;
    }

    public Paint(Paint o) { set(o); }

    public void set(Paint o) {
        color = o.color; style = o.style; strokeWidth = o.strokeWidth; cap = o.cap; join = o.join;
        textSize = o.textSize; align = o.align; typeface = o.typeface; letterSpacing = o.letterSpacing;
        textScaleX = o.textScaleX; shader = o.shader; colorFilter = o.colorFilter; xfermode = o.xfermode; maskFilter = o.maskFilter;
        filterBitmap = o.filterBitmap; antiAlias = o.antiAlias; shadowRadius = o.shadowRadius;
        shadowDx = o.shadowDx; shadowDy = o.shadowDy; shadowColor = o.shadowColor;
    }

    public int getColor() { return color; }
    public void setColor(int c) { color = c; }
    public int getAlpha() { return color >>> 24; }
    public void setAlpha(int a) { color = (Math.max(0, Math.min(255, a)) << 24) | (color & 0xFFFFFF); }
    public void setARGB(int a, int r, int g, int b) { color = Color.argb(a, r, g, b); }
    public Style getStyle() { return style; }
    public void setStyle(Style s) { style = s; }
    public float getStrokeWidth() { return strokeWidth; }
    public void setStrokeWidth(float w) { strokeWidth = w; }
    public Cap getStrokeCap() { return cap; }
    public void setStrokeCap(Cap c) { cap = c; }
    public Join getStrokeJoin() { return join; }
    public void setStrokeJoin(Join j) { join = j; }
    public float getTextSize() { return textSize; }
    public void setTextSize(float s) { textSize = s; }
    public Align getTextAlign() { return align; }
    public void setTextAlign(Align a) { align = a; }
    public Typeface getTypeface() { return typeface; }
    public Typeface setTypeface(Typeface t) { typeface = t; return t; }
    public float getLetterSpacing() { return letterSpacing; }
    public void setLetterSpacing(float s) { letterSpacing = s; }
    public float getTextScaleX() { return textScaleX; }
    public void setTextScaleX(float s) { textScaleX = s; }
    ColorFilter colorFilter;
    public ColorFilter getColorFilter() { return colorFilter; }
    public ColorFilter setColorFilter(ColorFilter f) { colorFilter = f; return f; }
    public Shader getShader() { return shader; }
    public Shader setShader(Shader s) { shader = s; return s; }
    public Xfermode getXfermode() { return xfermode; }
    public Xfermode setXfermode(Xfermode x) { xfermode = x; return x; }
    public MaskFilter getMaskFilter() { return maskFilter; }
    public MaskFilter setMaskFilter(MaskFilter m) { maskFilter = m; return m; }
    public boolean isFilterBitmap() { return filterBitmap; }
    public void setFilterBitmap(boolean f) { filterBitmap = f; }
    public boolean isAntiAlias() { return antiAlias; }
    public void setAntiAlias(boolean a) { antiAlias = a; }
    public void setDither(boolean d) {}
    public int getFlags() { return (antiAlias ? ANTI_ALIAS_FLAG : 0) | (filterBitmap ? FILTER_BITMAP_FLAG : 0); }

    public void setShadowLayer(float radius, float dx, float dy, int color) {
        shadowRadius = radius; shadowDx = dx; shadowDy = dy; shadowColor = color;
    }

    public void clearShadowLayer() { shadowRadius = 0f; shadowColor = 0; }

    // ---------------------------------------------------------------- text

    static final FontRenderContext FRC = new FontRenderContext(new AffineTransform(), true, true);
    private static final Map<String, Font> FONTS = new HashMap<>();

    Font baseFont() { return (typeface != null ? typeface : Typeface.DEFAULT).font; }

    /** The Java font for this paint's size, spacing and width, at [scale] times its size. */
    Font awtFont(float scale) {
        Font base = baseFont();
        String key = base.getFontName() + "|" + base.getStyle() + "|" + textSize * scale + "|" + letterSpacing + "|" + textScaleX;
        synchronized (FONTS) {
            Font f = FONTS.get(key);
            if (f == null) {
                Map<TextAttribute, Object> a = new HashMap<>();
                a.put(TextAttribute.SIZE, textSize * scale);
                if (letterSpacing != 0f) a.put(TextAttribute.TRACKING, letterSpacing);
                if (textScaleX != 1f) a.put(TextAttribute.TRANSFORM, AffineTransform.getScaleInstance(textScaleX, 1));
                f = base.deriveFont(a);
                if (FONTS.size() > 4000) FONTS.clear();
                FONTS.put(key, f);
            }
            return f;
        }
    }

    public float measureText(String s) {
        if (s == null || s.isEmpty()) return 0f;
        return (float) awtFont(1f).getStringBounds(s, FRC).getWidth();
    }

    public float measureText(CharSequence s, int start, int end) { return measureText(s.subSequence(start, end).toString()); }
    public float measureText(String s, int start, int end) { return measureText(s.substring(start, end)); }

    private LineMetrics metrics() { return awtFont(1f).getLineMetrics("Ag", FRC); }

    /** Above the baseline: negative, as on Android. */
    public float ascent() { return -metrics().getAscent(); }
    public float descent() { return metrics().getDescent(); }

    public static class FontMetrics {
        public float top, ascent, descent, bottom, leading;
    }

    public FontMetrics getFontMetrics() {
        LineMetrics m = metrics();
        FontMetrics f = new FontMetrics();
        f.ascent = -m.getAscent(); f.top = f.ascent * 1.1f;
        f.descent = m.getDescent(); f.bottom = f.descent * 1.1f;
        f.leading = m.getLeading();
        return f;
    }

    public void getTextBounds(String s, int start, int end, Rect out) {
        java.awt.geom.Rectangle2D r = awtFont(1f).createGlyphVector(FRC, s.substring(start, end)).getVisualBounds();
        out.left = (int) Math.floor(r.getMinX()); out.top = (int) Math.floor(r.getMinY());
        out.right = (int) Math.ceil(r.getMaxX()); out.bottom = (int) Math.ceil(r.getMaxY());
    }
}
