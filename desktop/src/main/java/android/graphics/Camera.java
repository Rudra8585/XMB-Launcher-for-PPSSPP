package android.graphics;

import java.util.ArrayDeque;

/** Android's 3D camera: rotations of a flat picture, seen from 576 pixels in front of it. */
public class Camera {
    private double[] r = identity();
    private final ArrayDeque<double[]> saved = new ArrayDeque<>();

    private static double[] identity() { return new double[]{1, 0, 0, 0, 1, 0, 0, 0, 1}; }

    private static double[] mul(double[] a, double[] b) {
        double[] o = new double[9];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) {
            double s = 0;
            for (int k = 0; k < 3; k++) s += a[i * 3 + k] * b[k * 3 + j];
            o[i * 3 + j] = s;
        }
        return o;
    }

    public void save() { saved.push(r.clone()); }
    public void restore() { if (!saved.isEmpty()) r = saved.pop(); }

    public void rotateX(float deg) {
        double a = Math.toRadians(deg), c = Math.cos(a), s = Math.sin(a);
        r = mul(r, new double[]{1, 0, 0, 0, c, -s, 0, s, c});
    }

    public void rotateY(float deg) {
        double a = Math.toRadians(deg), c = Math.cos(a), s = Math.sin(a);
        r = mul(r, new double[]{c, 0, s, 0, 1, 0, -s, 0, c});
    }

    public void rotateZ(float deg) {
        double a = Math.toRadians(-deg), c = Math.cos(a), s = Math.sin(a);
        r = mul(r, new double[]{c, -s, 0, s, c, 0, 0, 0, 1});
    }

    public void rotate(float x, float y, float z) { rotateX(x); rotateY(y); rotateZ(z); }

    /** The picture's plane (x, y, 0) rotated, then projected from the camera at 576 pixels. */
    public void getMatrix(Matrix out) {
        double d = 576;
        out.set(new float[]{
            (float) r[0], (float) r[1], 0,
            (float) r[3], (float) r[4], 0,
            (float) (r[6] / d), (float) (r[7] / d), 1});
    }
}
