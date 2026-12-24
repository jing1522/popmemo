package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 暂存：随手记下、不设时间、不进待办的短内容。只存在本机 prefs 里；分私密和灵感两栏。 */
public class StashStore {

    /** 私密：AI 禁止读取。 */
    public static final String KIND_PRIVATE = "private";
    /** 灵感：AI 可以读取、起标题。 */
    public static final String KIND_IDEA = "idea";

    private static final String PREFS = "popmemo";
    private static final String KEY = "stash";
    private static final String EMPTY = "[]";

    private final SharedPreferences sp;

    public static class Item {
        public long id;
        public String text;
        public long createdAt;
        public String kind;
        public String title;

        public Item(long id, String text, long createdAt) {
            this(id, text, createdAt, KIND_PRIVATE, "");
        }

        public Item(long id, String text, long createdAt, String kind, String title) {
            this.id = id;
            this.text = text;
            this.createdAt = createdAt;
            this.kind = KIND_IDEA.equals(kind) ? KIND_IDEA : KIND_PRIVATE;
            this.title = title == null ? "" : title;
        }
    }

    public StashStore(Context context) {
        this.sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Item> load() {
        List<Item> out = new ArrayList<>();
        String raw = sp.getString(KEY, EMPTY);
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String text = o.optString("text", "");
                if (!text.isEmpty()) {
                    out.add(new Item(o.optLong("id"), text, o.optLong("createdAt"),
                            o.optString("kind", KIND_PRIVATE), o.optString("title", "")));
                }
            }
        } catch (Exception ignored) {
        }
        out.sort((a, b) -> Long.compare(b.createdAt, a.createdAt));
        return out;
    }

    public void save(List<Item> items) {
        JSONArray arr = new JSONArray();
        for (Item item : items) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", item.id);
                o.put("text", item.text);
                o.put("createdAt", item.createdAt);
                o.put("kind", KIND_IDEA.equals(item.kind) ? KIND_IDEA : KIND_PRIVATE);
                o.put("title", item.title == null ? "" : item.title);
            } catch (Exception ignored) {
            }
            arr.put(o);
        }
        sp.edit().putString(KEY, arr.toString()).apply();
    }
}
