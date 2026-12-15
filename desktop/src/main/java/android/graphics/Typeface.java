package android.graphics;

import java.awt.Font;

/** A font. The menu's own (NewRodin-style) font is made with {@link #Typeface(Font)}. */
public class Typeface {
    public static final int NORMAL = 0, BOLD = 1, ITALIC = 2, BOLD_ITALIC = 3;
    public static final Typeface DEFAULT = new Typeface(new Font("Segoe UI", Font.PLAIN, 12));
    public static final Typeface DEFAULT_BOLD = new Typeface(new Font("Segoe UI", Font.BOLD, 12));
    public static final Typeface SANS_SERIF = DEFAULT;

    public final Font font;

    public Typeface(Font font) { this.font = font; }

    /** Android's family names, as Windows' own fonts. */
    public static Typeface create(String family, int style) {
        String name = family == null ? "Segoe UI" : switch (family) {
            case "sans-serif-light", "sans-serif-thin" -> "Segoe UI Light";
            case "sans-serif-medium" -> "Segoe UI Semibold";
            case "serif" -> "Times New Roman";
            case "monospace" -> "Consolas";
            default -> "Segoe UI";
        };
        return new Typeface(new Font(name, style & 3, 12));
    }
}
