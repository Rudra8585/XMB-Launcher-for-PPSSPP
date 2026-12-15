package android.view;

import android.content.Context;
import android.graphics.Canvas;

/**
 * Android's View, as far as the shared menu code needs it. The desktop window sets its size, draws
 * it every frame and hands it key and mouse events.
 */
public class View {
    private final Context context;
    private int width, height;
    private boolean focusable, focusableInTouchMode, focusHighlight = true;
    private float alpha = 1f;
    private int visibility = VISIBLE;
    public static final int VISIBLE = 0, INVISIBLE = 4, GONE = 8;

    public View(Context context) { this.context = context; }

    public final Context getContext() { return context; }
    public final int getWidth() { return width; }
    public final int getHeight() { return height; }

    /** The desktop window: the view fills it, in device pixels. */
    public void setSize(int w, int h) {
        if (w != width || h != height) {
            int ow = width, oh = height;
            width = w; height = h;
            onSizeChanged(w, h, ow, oh);
        }
    }

    protected void onSizeChanged(int w, int h, int oldw, int oldh) {}

    public boolean isFocusable() { return focusable; }
    public void setFocusable(boolean f) { focusable = f; }
    public boolean isFocusableInTouchMode() { return focusableInTouchMode; }
    public void setFocusableInTouchMode(boolean f) { focusableInTouchMode = f; }
    public boolean getDefaultFocusHighlightEnabled() { return focusHighlight; }
    public void setDefaultFocusHighlightEnabled(boolean f) { focusHighlight = f; }
    public float getAlpha() { return alpha; }
    public void setAlpha(float a) { alpha = a; }
    public int getVisibility() { return visibility; }
    public void setVisibility(int v) { visibility = v; }
    public boolean requestFocus() { return true; }

    // The window redraws every frame, so these only need to exist.
    /**
     * When this view next wants drawing (System.nanoTime), as Android's invalidate calls ask: the desktop
     * redraws the window only when a view asks or the waves move on.
     */
    private volatile long nextFrameAt = 0L;

    public long getNextFrameAt() { return nextFrameAt; }

    /** Called by the desktop after drawing: nothing is wanted until the view asks again. */
    public void frameDrawn() { nextFrameAt = Long.MAX_VALUE; }

    private void want(long at) { if (at < nextFrameAt) nextFrameAt = at; }

    public void invalidate() { want(System.nanoTime()); }
    public void postInvalidate() { want(System.nanoTime()); }
    public void postInvalidateOnAnimation() { want(System.nanoTime()); }
    public void postInvalidateDelayed(long ms) { want(System.nanoTime() + ms * 1_000_000L); }

    public boolean post(Runnable r) {
        javax.swing.SwingUtilities.invokeLater(r);
        return true;
    }

    public boolean postDelayed(Runnable r, long ms) {
        javax.swing.Timer t = new javax.swing.Timer((int) ms, a -> r.run());
        t.setRepeats(false);
        t.start();
        return true;
    }

    /** Draws the view; called by the window each frame. */
    public void draw(Canvas canvas) { if (visibility == VISIBLE) onDraw(canvas); }

    protected void onDraw(Canvas canvas) {}
    public boolean onKeyDown(int keyCode, KeyEvent event) { return false; }
    public boolean onKeyUp(int keyCode, KeyEvent event) { return false; }
    public boolean onTouchEvent(MotionEvent event) { return false; }
}
