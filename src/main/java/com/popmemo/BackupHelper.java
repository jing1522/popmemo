package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Iterator;
import java.util.Map;

/** 整库备份：待办、课表、课程、设置。不含 DeepSeek key 和图片。 */
final class BackupHelper {

    private static final String[] SKIP = {
            "memos", "stash", "deepseek_key", "snooze_until", "unlock_count", "popup_every",
            "popup_last_day", "digest_last_day", "review_last_week"
    };

    private BackupHelper() {
    }

    static String export(Context context) throws Exception {
        SharedPreferences prefs = context.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        SharedPreferences timetable = context.getSharedPreferences("timetable", Context.MODE_PRIVATE);

        JSONObject root = new JSONObject();
        root.put("version", 1);
        root.put("exportedAt", System.currentTimeMillis());
        try {
            root.put("memos", new JSONArray(prefs.getString("memos", "[]")));
        } catch (Exception e) {
            root.put("memos", new JSONArray());
        }
        try {
            root.put("stash", new JSONArray(prefs.getString("stash", "[]")));
        } catch (Exception e) {
            root.put("stash", new JSONArray());
        }

        JSONObject settings = new JSONObject();
        for (Map.Entry<String, ?> entry : prefs.getAll().entrySet()) {
            if (skip(entry.getKey())) {
                continue;
            }
            put(settings, entry.getKey(), entry.getValue());
        }
        root.put("settings", settings);

        JSONObject tt = new JSONObject();
        for (Map.Entry<String, ?> entry : timetable.getAll().entrySet()) {
            put(tt, entry.getKey(), entry.getValue());
        }
        root.put("timetable", tt);
        return root.toString(2);
    }

    static void restore(Context context, String json) throws Exception {
        JSONObject root = new JSONObject(json);
        JSONArray memos = root.optJSONArray("memos");
        if (memos == null) {
            throw new Exception("没有待办数据");
        }
        SharedPreferences prefs = context.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        SharedPreferences timetable = context.getSharedPreferences("timetable", Context.MODE_PRIVATE);
        String key = prefs.getString("deepseek_key", "");
        String memory = prefs.getString("ai_memory", "");
        String stash = prefs.getString("stash", "[]");
        JSONArray backupStash = root.optJSONArray("stash");
        if (backupStash != null) {
            stash = backupStash.toString();
        }

        SharedPreferences.Editor pe = prefs.edit();
        pe.clear();
        pe.putString("memos", memos.toString());
        pe.putString("stash", stash);
        if (!key.isEmpty()) {
            pe.putString("deepseek_key", key);
        }
        JSONObject settings = root.optJSONObject("settings");
        if (settings != null) {
            apply(pe, settings);
        }
        if (!memory.isEmpty() && (settings == null || !settings.has("ai_memory"))) {
            pe.putString("ai_memory", memory);
        }
        pe.commit();

        SharedPreferences.Editor te = timetable.edit();
        te.clear();
        JSONObject tt = root.optJSONObject("timetable");
        if (tt != null) {
            apply(te, tt);
        }
        te.commit();
    }

    private static boolean skip(String key) {
        for (String value : SKIP) {
            if (value.equals(key)) {
                return true;
            }
        }
        return false;
    }

    private static void put(JSONObject object, String key, Object value) throws Exception {
        if (value == null) {
            return;
        }
        if (value instanceof String || value instanceof Boolean || value instanceof Number) {
            object.put(key, value);
        }
    }

    private static void apply(SharedPreferences.Editor editor, JSONObject object) {
        Iterator<String> it = object.keys();
        while (it.hasNext()) {
            String key = it.next();
            Object value = object.opt(key);
            if (value instanceof Boolean) {
                editor.putBoolean(key, (Boolean) value);
            } else if (value instanceof Number) {
                editor.putInt(key, ((Number) value).intValue());
            } else if (value instanceof String) {
                editor.putString(key, (String) value);
            }
        }
    }
}
