package android.util;

/** The desktop's stand-in for Android's Log: messages go to the error stream (seen with XMB_DEBUG). */
public final class Log {
    private static final boolean ON = System.getenv("XMB_DEBUG") != null;
    private Log() {}
    private static int out(String level, String tag, String msg, Throwable t) {
        if (ON) System.err.println(level + "/" + tag + ": " + msg + (t != null ? " (" + t + ")" : ""));
        return 0;
    }
    public static int d(String tag, String msg) { return out("D", tag, msg, null); }
    public static int i(String tag, String msg) { return out("I", tag, msg, null); }
    public static int w(String tag, String msg) { return out("W", tag, msg, null); }
    public static int w(String tag, String msg, Throwable t) { return out("W", tag, msg, t); }
    public static int e(String tag, String msg) { return out("E", tag, msg, null); }
    public static int e(String tag, String msg, Throwable t) { return out("E", tag, msg, t); }
}
