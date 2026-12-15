package org.json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reads JSON text into maps, lists, strings, numbers, booleans and JSONObject.NULL. */
final class JSONTokener {
    private final String s;
    private int i;

    JSONTokener(String s) { this.s = s; }

    Object value() {
        skip();
        if (i >= s.length()) throw new JSONException("End of input");
        char c = s.charAt(i);
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return JSONObject.NULL; }
        return number();
    }

    Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<>();
        i++;
        skip();
        if (peek() == '}') { i++; return m; }
        while (true) {
            skip();
            String k = string();
            skip();
            expect(':');
            m.put(k, value());
            skip();
            char c = s.charAt(i++);
            if (c == '}') return m;
            if (c != ',') throw new JSONException("Expected , or } at " + (i - 1));
        }
    }

    List<Object> array() {
        List<Object> l = new ArrayList<>();
        i++;
        skip();
        if (peek() == ']') { i++; return l; }
        while (true) {
            l.add(value());
            skip();
            char c = s.charAt(i++);
            if (c == ']') return l;
            if (c != ',') throw new JSONException("Expected , or ] at " + (i - 1));
        }
    }

    private String string() {
        expect('"');
        StringBuilder b = new StringBuilder();
        while (true) {
            char c = s.charAt(i++);
            if (c == '"') return b.toString();
            if (c != '\\') { b.append(c); continue; }
            char e = s.charAt(i++);
            switch (e) {
                case 'n': b.append('\n'); break;
                case 't': b.append('\t'); break;
                case 'r': b.append('\r'); break;
                case 'b': b.append('\b'); break;
                case 'f': b.append('\f'); break;
                case 'u': b.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; break;
                default: b.append(e);
            }
        }
    }

    private Object number() {
        int start = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        String n = s.substring(start, i);
        if (n.isEmpty()) throw new JSONException("Unexpected character at " + start);
        if (n.contains(".") || n.contains("e") || n.contains("E")) return Double.parseDouble(n);
        long v = Long.parseLong(n);
        return (v >= Integer.MIN_VALUE && v <= Integer.MAX_VALUE) ? (Object) (int) v : (Object) v;
    }

    private char peek() { return i < s.length() ? s.charAt(i) : 0; }
    private void expect(char c) {
        if (peek() != c) throw new JSONException("Expected " + c + " at " + i);
        i++;
    }
    private void skip() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }

    static String quote(String v) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
            }
        }
        return b.append('"').toString();
    }

    static String write(Object v) {
        if (v == null || v == JSONObject.NULL) return "null";
        if (v instanceof String) return quote((String) v);
        return v.toString();
    }
}
