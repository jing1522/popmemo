package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 浮窗 AI 的短期对话记忆：存最近几轮「问题 + 回答」，下次打开浮窗接着聊。
 * 只存用户主动问的话和 AI 的回答；私密暂存永远不会进来。点「新对话」就清空。
 */
public class AiChatStore {

    private static final String PREFS = "popmemo";
    private static final String KEY = "ai_chat";
    private static final int MAX_TURNS = 3;
    private static final int MAX_Q = 200;
    private static final int MAX_A = 400;

    public static class Turn {
        public String q;
        public String a;
        public long at;
    }

    private final SharedPreferences sp;

    public AiChatStore(Context context) {
        this.sp = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public List<Turn> load() {
        List<Turn> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                Turn t = new Turn();
                t.q = clip(o.optString("q", ""), MAX_Q);
                t.a = clip(o.optString("a", ""), MAX_A);
                t.at = o.optLong("at", 0L);
                if (!t.q.isEmpty() && !t.a.isEmpty()) {
                    out.add(t);
                    if (out.size() > MAX_TURNS) out.remove(0);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    /** 记一轮问答；超过上限就把最早的丢掉。 */
    public void add(String question, String answer) {
        List<Turn> turns = load();
        Turn t = new Turn();
        t.q = clip(question, MAX_Q);
        t.a = clip(answer, MAX_A);
        t.at = System.currentTimeMillis();
        if (t.q.isEmpty() || t.a.isEmpty()) {
            return;
        }
        turns.add(t);
        while (turns.size() > MAX_TURNS) {
            turns.remove(0);
        }
        save(turns);
    }

    public void clear() {
        sp.edit().remove(KEY).apply();
    }

    /** 拼成给模型看的上下文；没有历史就返回空串。 */
    public String promptSection() {
        List<Turn> turns = load();
        if (turns.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder("之前的对话（可能过时，只作参考；和当前数据冲突时以当前数据为准）：\n");
        for (Turn t : turns) {
            sb.append("用户：").append(t.q.replace("\n", " ")).append("\n");
            sb.append("AI：").append(t.a.replace("\n", " ")).append("\n");
        }
        return sb.toString();
    }

    private void save(List<Turn> turns) {
        JSONArray arr = new JSONArray();
        for (Turn t : turns) {
            try {
                JSONObject o = new JSONObject();
                o.put("q", t.q);
                o.put("a", t.a);
                o.put("at", t.at);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        sp.edit().putString(KEY, arr.toString()).apply();
    }

    private static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        s = s.trim();
        return s.length() > max ? s.substring(0, max - 1) + "…" : s;
    }
}
