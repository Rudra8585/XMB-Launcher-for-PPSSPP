package android.view;

/** Android's key codes; the desktop turns keyboard and controller presses into these. */
public class KeyEvent {
    public static final int KEYCODE_BACK = 4, KEYCODE_DPAD_UP = 19, KEYCODE_DPAD_DOWN = 20, KEYCODE_DPAD_LEFT = 21,
        KEYCODE_DPAD_RIGHT = 22, KEYCODE_DPAD_CENTER = 23, KEYCODE_SPACE = 62, KEYCODE_ENTER = 66, KEYCODE_MENU = 82,
        KEYCODE_BUTTON_A = 96, KEYCODE_BUTTON_B = 97, KEYCODE_BUTTON_X = 99, KEYCODE_BUTTON_Y = 100,
        KEYCODE_BUTTON_L1 = 102, KEYCODE_BUTTON_R1 = 103, KEYCODE_BUTTON_THUMBL = 106, KEYCODE_BUTTON_THUMBR = 107,
        KEYCODE_BUTTON_START = 108, KEYCODE_BUTTON_SELECT = 109, KEYCODE_ESCAPE = 111, KEYCODE_NUMPAD_ENTER = 160;

    private final int keyCode;
    private final int repeatCount;

    public KeyEvent(int keyCode, int repeatCount) { this.keyCode = keyCode; this.repeatCount = repeatCount; }
    public static final int ACTION_DOWN = 0, ACTION_UP = 1;
    /** The desktop passes on key presses only. */
    public int getAction() { return ACTION_DOWN; }
    public int getKeyCode() { return keyCode; }
    public int getRepeatCount() { return repeatCount; }
}
