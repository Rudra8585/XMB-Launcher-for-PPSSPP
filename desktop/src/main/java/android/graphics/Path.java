package android.graphics;

import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;

public class Path {
    public enum Direction { CW, CCW }
    public enum FillType { WINDING, EVEN_ODD, INVERSE_WINDING, INVERSE_EVEN_ODD }
    final Path2D.Float p = new Path2D.Float();

    public void reset() { p.reset(); }
    public void moveTo(float x, float y) { p.moveTo(x, y); }
    public void lineTo(float x, float y) {
        if (p.getCurrentPoint() == null) p.moveTo(0, 0);
        p.lineTo(x, y);
    }
    public void quadTo(float x1, float y1, float x2, float y2) { p.quadTo(x1, y1, x2, y2); }
    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) { p.curveTo(x1, y1, x2, y2, x3, y3); }
    public void close() { if (p.getCurrentPoint() != null) p.closePath(); }
    public void setFillType(FillType t) {
        p.setWindingRule(t == FillType.EVEN_ODD || t == FillType.INVERSE_EVEN_ODD ? Path2D.WIND_EVEN_ODD : Path2D.WIND_NON_ZERO);
    }
    public void addRect(float l, float t, float r, float b, Direction d) { p.append(new java.awt.geom.Rectangle2D.Float(l, t, r - l, b - t), false); }
    public void addCircle(float x, float y, float r, Direction d) { p.append(new Ellipse2D.Float(x - r, y - r, 2 * r, 2 * r), false); }
    public void addOval(RectF o, Direction d) { p.append(new Ellipse2D.Float(o.left, o.top, o.width(), o.height()), false); }
    public void addRoundRect(RectF r, float rx, float ry, Direction d) {
        p.append(new RoundRectangle2D.Float(r.left, r.top, r.width(), r.height(), rx * 2, ry * 2), false);
    }

    /** Corners as (rx, ry) pairs: top-left, top-right, bottom-right, bottom-left. Elliptical corners use their x radius. */
    public void addRoundRect(RectF r, float[] radii, Direction d) {
        float tl = radii[0], tr = radii[2], br = radii[4], bl = radii[6];
        float k = 0.5523f;
        Path2D.Float q = new Path2D.Float();
        q.moveTo(r.left + tl, r.top);
        q.lineTo(r.right - tr, r.top);
        q.curveTo(r.right - tr + tr * k, r.top, r.right, r.top + tr - tr * k, r.right, r.top + tr);
        q.lineTo(r.right, r.bottom - br);
        q.curveTo(r.right, r.bottom - br + br * k, r.right - br + br * k, r.bottom, r.right - br, r.bottom);
        q.lineTo(r.left + bl, r.bottom);
        q.curveTo(r.left + bl - bl * k, r.bottom, r.left, r.bottom - bl + bl * k, r.left, r.bottom - bl);
        q.lineTo(r.left, r.top + tl);
        q.curveTo(r.left, r.top + tl - tl * k, r.left + tl - tl * k, r.top, r.left + tl, r.top);
        q.closePath();
        p.append(q, false);
    }
}
