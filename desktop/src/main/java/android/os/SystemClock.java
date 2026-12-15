package android.os;

/** The desktop's stand-in for Android's SystemClock: milliseconds since the program started. */
public final class SystemClock {
    private static final long START = System.nanoTime();
    private SystemClock() {}
    public static long uptimeMillis() { return (System.nanoTime() - START) / 1_000_000L; }
    public static long elapsedRealtime() { return uptimeMillis(); }
}
