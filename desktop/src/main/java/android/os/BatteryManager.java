package android.os;

import android.content.Intent;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;

/** The battery, read from Windows (GetSystemPowerStatus). A PC without one shows it full. */
public class BatteryManager {
    public static final String EXTRA_LEVEL = "level", EXTRA_SCALE = "scale", EXTRA_PLUGGED = "plugged", EXTRA_STATUS = "status";
    public static final int BATTERY_STATUS_UNKNOWN = 1, BATTERY_STATUS_CHARGING = 2, BATTERY_STATUS_DISCHARGING = 3,
        BATTERY_STATUS_NOT_CHARGING = 4, BATTERY_STATUS_FULL = 5;
    public static final int BATTERY_PROPERTY_CURRENT_NOW = 2;

    public int getIntProperty(int id) { return 0; }

    private static MethodHandle status;
    private static MemorySegment buf;

    public static synchronized Intent sticky() {
        Intent i = new Intent().putExtra(EXTRA_SCALE, 100);
        try {
            if (status == null) {
                Arena arena = Arena.global();
                SymbolLookup k = SymbolLookup.libraryLookup("kernel32", arena);
                status = Linker.nativeLinker().downcallHandle(k.find("GetSystemPowerStatus").orElseThrow(),
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
                buf = arena.allocate(12);
            }
            if ((int) status.invokeExact(buf) == 0) return i.putExtra(EXTRA_LEVEL, 100);
            int ac = buf.get(ValueLayout.JAVA_BYTE, 0) & 255;
            int flag = buf.get(ValueLayout.JAVA_BYTE, 1) & 255;
            int percent = buf.get(ValueLayout.JAVA_BYTE, 2) & 255;
            if ((flag & 128) != 0 || percent == 255) return i.putExtra(EXTRA_LEVEL, 100); // no battery
            boolean charging = (flag & 8) != 0;
            i.putExtra(EXTRA_LEVEL, percent);
            i.putExtra(EXTRA_PLUGGED, ac == 1 ? 1 : 0);
            i.putExtra(EXTRA_STATUS, percent >= 100 ? BATTERY_STATUS_FULL : charging ? BATTERY_STATUS_CHARGING : BATTERY_STATUS_DISCHARGING);
        } catch (Throwable e) {
            i.putExtra(EXTRA_LEVEL, 100);
        }
        return i;
    }
}
