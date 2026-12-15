package android.view;

import android.content.Context;

/** Taps, drags and long presses from the mouse, as Android's detector reports them from a finger. */
public class GestureDetector {
    public interface OnGestureListener {
        boolean onDown(MotionEvent e);
        boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy);
        boolean onSingleTapUp(MotionEvent e);
        void onLongPress(MotionEvent e);
    }

    public static class SimpleOnGestureListener implements OnGestureListener {
        public boolean onDown(MotionEvent e) { return false; }
        public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) { return false; }
        public boolean onSingleTapUp(MotionEvent e) { return false; }
        public void onLongPress(MotionEvent e) {}
    }

    private static final float SLOP = 10f;
    private final OnGestureListener listener;
    private MotionEvent down;
    private float lastX, lastY;
    private boolean moved, longPressed;
    private javax.swing.Timer longTimer;

    public GestureDetector(Context context, OnGestureListener listener) { this.listener = listener; }

    public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                down = e; lastX = e.getX(); lastY = e.getY(); moved = false; longPressed = false;
                listener.onDown(e);
                if (longTimer != null) longTimer.stop();
                longTimer = new javax.swing.Timer(500, a -> { if (!moved && down != null) { longPressed = true; listener.onLongPress(down); } });
                longTimer.setRepeats(false);
                longTimer.start();
            }
            case MotionEvent.ACTION_MOVE -> {
                if (down == null) return false;
                if (!moved && Math.hypot(e.getX() - down.getX(), e.getY() - down.getY()) > SLOP) { moved = true; longTimer.stop(); }
                if (moved) listener.onScroll(down, e, lastX - e.getX(), lastY - e.getY());
                lastX = e.getX(); lastY = e.getY();
            }
            case MotionEvent.ACTION_UP -> {
                if (longTimer != null) longTimer.stop();
                if (down != null && !moved && !longPressed) listener.onSingleTapUp(e);
                down = null;
            }
            default -> {}
        }
        return true;
    }
}
