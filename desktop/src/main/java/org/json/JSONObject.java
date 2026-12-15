package org.json;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The desktop's stand-in for Android's org.json.JSONObject: the parts the shared code uses. */
public class JSONObject {
    public static final Object NULL = new Object() { @Override public String toString() { return "null"; } };
    final Map<String, Object> map;

    public JSONObject() { map = new LinkedHashMap<>(); }
    public JSONObject(String text) {
        Object v = new JSONTokener(text).value();
        if (!(v instanceof Map)) throw new JSONException("Not a JSON object");
        @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) v;
        map = m;
    }
    JSONObject(Map<String, Object> m) { map = m; }

    @SuppressWarnings("unchecked")
    static Object wrap(Object v) {
        if (v instanceof Map) return new JSONObject((Map<String, Object>) v);
        if (v instanceof List) return new JSONArray((List<Object>) v);
        return v;
    }

    public boolean has(String k) { return map.containsKey(k); }
    public boolean isNull(String k) { Object v = map.get(k); return v == null || v == NULL; }
    public int length() { return map.size(); }
    public Iterator<String> keys() { return map.keySet().iterator(); }
    public Object opt(String k) { return wrap(map.get(k)); }
    public Object remove(String k) { return map.remove(k); }

    public JSONObject put(String k, Object v) {
        if (v instanceof JSONObject) v = ((JSONObject) v).map;
        else if (v instanceof JSONArray) v = ((JSONArray) v).list;
        map.put(k, v == null ? NULL : v);
        return this;
    }
    public JSONObject put(String k, int v) { map.put(k, v); return this; }
    public JSONObject put(String k, long v) { map.put(k, v); return this; }
    public JSONObject put(String k, double v) { map.put(k, v); return this; }
    public JSONObject put(String k, boolean v) { map.put(k, v); return this; }

    public Object get(String k) {
        Object v = opt(k);
        if (v == null) throw new JSONException("No value for " + k);
        return v;
    }
    public String getString(String k) { return String.valueOf(get(k)); }
    public int getInt(String k) { return num(get(k), k).intValue(); }
    public long getLong(String k) { return num(get(k), k).longValue(); }
    public double getDouble(String k) { return num(get(k), k).doubleValue(); }
    public boolean getBoolean(String k) { Object v = get(k); if (v instanceof Boolean) return (Boolean) v; return Boolean.parseBoolean(String.valueOf(v)); }
    public JSONObject getJSONObject(String k) { Object v = get(k); if (v instanceof JSONObject) return (JSONObject) v; throw new JSONException(k + " is not an object"); }
    public JSONArray getJSONArray(String k) { Object v = get(k); if (v instanceof JSONArray) return (JSONArray) v; throw new JSONException(k + " is not an array"); }

    public String optString(String k) { return optString(k, ""); }
    public String optString(String k, String d) { Object v = map.get(k); return v == null || v == NULL ? d : String.valueOf(v); }
    public int optInt(String k) { return optInt(k, 0); }
    public int optInt(String k, int d) { Number n = optNum(k); return n == null ? d : n.intValue(); }
    public long optLong(String k) { return optLong(k, 0L); }
    public long optLong(String k, long d) { Number n = optNum(k); return n == null ? d : n.longValue(); }
    public double optDouble(String k) { return optDouble(k, Double.NaN); }
    public double optDouble(String k, double d) { Number n = optNum(k); return n == null ? d : n.doubleValue(); }
    public boolean optBoolean(String k) { return optBoolean(k, false); }
    public boolean optBoolean(String k, boolean d) {
        Object v = map.get(k);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return Boolean.parseBoolean((String) v);
        return d;
    }
    public JSONObject optJSONObject(String k) { Object v = opt(k); return v instanceof JSONObject ? (JSONObject) v : null; }
    public JSONArray optJSONArray(String k) { Object v = opt(k); return v instanceof JSONArray ? (JSONArray) v : null; }

    private Number optNum(String k) {
        Object v = map.get(k);
        if (v instanceof Number) return (Number) v;
        if (v instanceof String) try { return Double.parseDouble((String) v); } catch (NumberFormatException e) { return null; }
        return null;
    }
    static Number num(Object v, Object k) {
        if (v instanceof Number) return (Number) v;
        try { return Double.parseDouble(String.valueOf(v)); } catch (NumberFormatException e) { throw new JSONException(k + " is not a number"); }
    }

    @Override public String toString() {
        StringBuilder b = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append(JSONTokener.quote(e.getKey())).append(':').append(JSONTokener.write(wrap(e.getValue())));
        }
        return b.append('}').toString();
    }
}
