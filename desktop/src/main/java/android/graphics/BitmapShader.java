package android.graphics;

/** A bitmap as a fill. Used here by drawVertices to texture triangles (the bitmap's own pixels). */
public class BitmapShader extends Shader {
    final Bitmap bitmap;
    public BitmapShader(Bitmap b, TileMode x, TileMode y) { bitmap = b; }
    @Override java.awt.Paint toAwt() {
        java.awt.image.BufferedImage i = bitmap.img;
        return new java.awt.TexturePaint(i, new java.awt.geom.Rectangle2D.Float(0, 0, i.getWidth(), i.getHeight()));
    }
}
