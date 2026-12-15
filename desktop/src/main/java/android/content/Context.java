package android.content;

/** The desktop app's context: the battery, as Android's sticky battery broadcast gives it. */
public class Context {
    public Intent registerReceiver(Object receiver, IntentFilter filter) {
        if (filter != null && Intent.ACTION_BATTERY_CHANGED.equals(filter.action)) return android.os.BatteryManager.sticky();
        return null;
    }

    public <T> T getSystemService(Class<T> type) { return null; }
}
