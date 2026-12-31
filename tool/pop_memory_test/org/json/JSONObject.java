package org.json;

import groovy.json.JsonOutput;
import groovy.json.JsonSlurper;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Only the org.json surface used by these classes, backed by real Groovy JSON. */
public final class JSONObject {
    final Map<String, Object> values;
    public JSONObject() { values = new LinkedHashMap<>(); }
    public JSONObject(String raw) { this(object(new JsonSlurper().parseText(raw))); }
    JSONObject(Map<String, Object> values) { this.values = values; }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value) {
        if (!(value instanceof Map)) throw new IllegalArgumentException("Expected JSON object");
        return (Map<String, Object>) value;
    }
    static Object unwrap(Object value) {
        if (value instanceof JSONObject) return ((JSONObject) value).values;
        if (value instanceof JSONArray) return ((JSONArray) value).values;
        return value;
    }
    @SuppressWarnings("unchecked")
    static Object wrap(Object value) {
        if (value instanceof Map) return new JSONObject((Map<String, Object>) value);
        if (value instanceof List) return new JSONArray((List<Object>) value);
        return value;
    }
    public JSONObject put(String key, Object value) {
        if (value == null) values.remove(key);
        else values.put(key, unwrap(value));
        return this;
    }
    public Object opt(String key) { return wrap(values.get(key)); }
    public Object remove(String key) { return wrap(values.remove(key)); }
    public String optString(String key, String fallback) {
        Object value = opt(key);
        return value == null ? fallback : value.toString();
    }
    public long optLong(String key, long fallback) {
        Object value = opt(key);
        if (value instanceof Number) return ((Number) value).longValue();
        try { return Long.parseLong(String.valueOf(value)); }
        catch (NumberFormatException ignored) { return fallback; }
    }
    public JSONArray optJSONArray(String key) {
        Object value = opt(key);
        return value instanceof JSONArray ? (JSONArray) value : null;
    }
    @Override public String toString() { return JsonOutput.toJson(values); }
}
