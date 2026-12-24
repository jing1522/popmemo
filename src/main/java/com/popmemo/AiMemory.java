package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

/**
 * AI 记忆库：用户写的习惯 / 情况 / 长期要求，拼进 AI 提示词。
 * 存在 prefs 的 ai_memory 字符串里，跟着整库备份走，不上传，只在调用 AI 时发给 DeepSeek。
 */
public final class AiMemory {

    private static final String PREFS = "popmemo";
    private static final String KEY = "ai_memory";
    private static final int MAX_CHARS = 600;

    public static class Data {
        public String habit = "";
        public String level = "";
        public String custom = "";
    }

    private AiMemory() {
    }

    public static Data load(Context context) {
        Data data = new Data();
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "");
        if (raw == null || raw.isEmpty()) {
            return data;
        }
        try {
            JSONObject o = new JSONObject(raw);
            data.habit = o.optString("habit", "");
            data.level = o.optString("level", "");
            data.custom = o.optString("custom", "");
        } catch (Exception ignored) {
        }
        return data;
    }

    public static void save(Context context, String habit, String level, String custom) {
        try {
            JSONObject o = new JSONObject();
            o.put("habit", clean(habit));
            o.put("level", clean(level));
            o.put("custom", clean(custom));
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY, o.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static int totalChars(Context context) {
        Data data = load(context);
        return clean(data.habit).length() + clean(data.level).length() + clean(data.custom).length();
    }

    /** 给提示词用的一节；全空返回空串，提示词里就不出现这一节。 */
    public static String promptSection(Context context) {
        Data data = load(context);
        StringBuilder sb = new StringBuilder();
        add(sb, "我的习惯", data.habit);
        add(sb, "我的情况", data.level);
        add(sb, "长期要求", data.custom);
        if (sb.length() == 0) {
            return "";
        }
        return "## 用户档案（来自 AI 记忆库，回答和建提醒时照顾这些情况，但不要复述档案本身）\n\n" + sb;
    }

    private static void add(StringBuilder sb, String label, String raw) {
        String text = clean(raw);
        if (text.isEmpty()) {
            return;
        }
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS) + "…";
        }
        sb.append("- ").append(label).append("：")
                .append(text.replace('\n', ' ').replace('\r', ' ')).append('\n');
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }
}
