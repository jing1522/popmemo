package org.json;

import groovy.json.JsonOutput;
import groovy.json.JsonSlurper;
import java.util.ArrayList;
import java.util.List;

public final class JSONArray {
    final List<Object> values;
    public JSONArray() { values = new ArrayList<>(); }
    public JSONArray(String raw) { this(array(new JsonSlurper().parseText(raw))); }
    JSONArray(List<Object> values) { this.values = values; }
    @SuppressWarnings("unchecked")
    private static List<Object> array(Object value) {
        if (!(value instanceof List)) throw new IllegalArgumentException("Expected JSON array");
        return (List<Object>) value;
    }
    public JSONArray put(Object value) { values.add(JSONObject.unwrap(value)); return this; }
    public int length() { return values.size(); }
    public JSONObject optJSONObject(int index) {
        if (index < 0 || index >= values.size()) return null;
        Object value = JSONObject.wrap(values.get(index));
        return value instanceof JSONObject ? (JSONObject) value : null;
    }
    @Override public String toString() { return JsonOutput.toJson(values); }
}
