package android.graphics;

public class RectF {
    public float left, top, right, bottom;
    public RectF() {}
    public RectF(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }
    public RectF(RectF o) { this(o.left, o.top, o.right, o.bottom); }
    public final float width() { return right - left; }
    public final float height() { return bottom - top; }
    public final float centerX() { return (left + right) / 2f; }
    public final float centerY() { return (top + bottom) / 2f; }
    public boolean contains(float x, float y) { return left < right && top < bottom && x >= left && x < right && y >= top && y < bottom; }
    public void set(float l, float t, float r, float b) { left = l; top = t; right = r; bottom = b; }
    public void offset(float dx, float dy) { left += dx; right += dx; top += dy; bottom += dy; }
    public void inset(float dx, float dy) { left += dx; right -= dx; top += dy; bottom -= dy; }
    @Override public boolean equals(Object o) {
        if (!(o instanceof RectF r)) return false;
        return r.left == left && r.top == top && r.right == right && r.bottom == bottom;
    }
    @Override public int hashCode() { return Float.hashCode(left) * 31 + Float.hashCode(top) * 17 + Float.hashCode(right) * 7 + Float.hashCode(bottom); }
}
