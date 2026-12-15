package android.graphics;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import javax.imageio.ImageIO;

public class BitmapFactory {
    public static Bitmap decodeFile(String path) {
        try {
            BufferedImage img = ImageIO.read(new File(path));
            return img == null ? null : Bitmap.of(img);
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    public static Bitmap decodeStream(InputStream in) {
        try {
            BufferedImage img = ImageIO.read(in);
            return img == null ? null : Bitmap.of(img);
        } catch (Exception e) {
            return null;
        }
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        return decodeStream(new java.io.ByteArrayInputStream(data, offset, length));
    }
}
