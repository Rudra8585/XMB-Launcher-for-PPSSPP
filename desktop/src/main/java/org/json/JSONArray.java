package org.json;

import java.util.ArrayList;
import java.util.List;

/** The desktop's stand-in for Android's org.json.JSONArray: the parts the shared code uses. */
public class JSONArray {
    final List<Object> list;

    public JSONArray() { list = new ArrayList<>(); }
    public JSONArray(String text) {
        Object v = new JSONTokener(text).value();
        if (!(v instanceof List)) throw new JSONException("Not a JSON array");
        @SuppressWarnings("unchecked") List<Object> l = (List<Object>) v;
        list = l;
    }
    JSONArray(List<Object> l) { list = l; }

    public int length() { return list.size(); }
    public Object opt(int i) { return i >= 0 && i < list.size() ? JSONObject.wrap(list.get(i)) : null; }
    public Object get(int i) { Object v = opt(i); if (v == null) throw new JSONException("No value at " + i); return v; }
    public JSONArray put(Object v) {
        if (v instanceof JSONObject) v = ((JSONObject) v).map;
        else if (v instanceof JSONArray) v = ((JSONArray) v).list;
        list.add(v == null ? JSONObject.NULL : v);
        return this;
    }
    public String getString(int i) { return String.valueOf(get(i)); }
    public String optString(int i) { return optString(i, ""); }
    public String optString(int i, String d) { Object v = opt(i); return v == null || v == JSONObject.NULL ? d : String.valueOf(v); }
    public int getInt(int i) { return JSONObject.num(get(i), i).intValue(); }
    public long getLong(int i) { return JSONObject.num(get(i), i).longValue(); }
    public int optInt(int i) { Object v = opt(i); return v instanceof Number ? ((Number) v).intValue() : 0; }
    public JSONObject getJSONObject(int i) { Object v = get(i); if (v instanceof JSONObject) return (JSONObject) v; throw new JSONException(i + " is not an object"); }
    public JSONObject optJSONObject(int i) { Object v = opt(i); return v instanceof JSONObject ? (JSONObject) v : null; }
    public JSONArray getJSONArray(int i) { Object v = get(i); if (v instanceof JSONArray) return (JSONArray) v; throw new JSONException(i + " is not an array"); }
    public JSONArray optJSONArray(int i) { Object v = opt(i); return v instanceof JSONArray ? (JSONArray) v : null; }

    @Override public String toString() {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) b.append(',');
            b.append(JSONTokener.write(JSONObject.wrap(list.get(i))));
        }
        return b.append(']').toString();
    }
}
