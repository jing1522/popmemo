package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/** Executes the production classes, with no Android/mockable android.jar on classpath. */
public final class MemoryRuntimeTest {
    private static final String KEY = "ai_learned_memory";
    private static int assertions;
    private static int passed;
    private static int failed;
    private static Path output;

    private interface Checked { void run() throws Exception; }
    private static void check(boolean ok, String message) {
        assertions++;
        if (!ok) throw new AssertionError(message);
    }
    private static void test(String name, Checked action) {
        int before = assertions;
        try {
            action.run();
            passed++;
            System.out.println("PASS " + name + " assertions=" + (assertions - before));
        } catch (Throwable error) {
            failed++;
            System.out.println("FAIL " + name + " " + error);
            error.printStackTrace(System.out);
        }
    }
    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
    }
    private static String raw(Context c) { return prefs(c).getString(KEY, ""); }
    private static JSONObject update(String key, String text, String evidence, long expires) {
        return new JSONObject().put("op", "upsert").put("key", key).put("text", text)
                .put("category", "habit").put("evidence", evidence).put("expiresAt", expires);
    }
    private static JSONObject deletion(String key, String evidence) {
        return new JSONObject().put("op", "delete").put("key", key).put("evidence", evidence);
    }
    private static int apply(Context c, JSONObject update, String question) {
        // Each update crosses an actual JSON serialization+parse boundary before production sees it.
        return AiMemory.applyUpdates(c, new JSONArray(new JSONArray().put(update).toString()), question);
    }
    private static AiMemoryStore.Entry entry(Context c) {
        check(AiMemoryStore.load(c).size() == 1, "Expected one entry");
        return AiMemoryStore.load(c).get(0);
    }
    private static void write(String filename, String value) throws Exception {
        Files.writeString(output.resolve(filename), value, StandardCharsets.UTF_8);
    }

    public static void main(String[] args) throws Exception {
        output = Path.of(args[0]);
        test("real_json_roundtrip", () -> {
            JSONObject o = new JSONObject("{\"integer\":0,\"millis\":1800000000123,"
                    + "\"fraction\":0.5,\"boolean\":false,\"null\":null,\"string\":\"0\",\"items\":[{}]}");
            check(o.opt("integer") instanceof Integer, "Integer type preserved");
            check(o.opt("millis") instanceof Long, "Long timestamp type preserved");
            check(!(o.opt("fraction") instanceof Long), "Fraction not coerced into integer");
            check(o.opt("boolean") instanceof Boolean, "Boolean type preserved");
            check(o.opt("null") == null, "JSON null handled");
            check(o.opt("string") instanceof String, "Numeric string not coerced");
            check(o.optJSONArray("items").optJSONObject(0) != null, "Nested JSON object parsed");
            String text = "中文\n引号\"与反斜线\\还有😀";
            check(text.equals(new JSONObject(new JSONObject().put("text", text).toString())
                    .optString("text", "")), "Escaped Unicode JSON roundtrip");
        });

        test("upsert_persists_version_fields_and_reloads", () -> {
            Map<String, SharedPreferences> disk = new HashMap<>();
            Context c = new Context(disk);
            String q = "我每天晚上复习，备注\"重点\"\\章节\n记住。";
            long before = System.currentTimeMillis();
            check(apply(c, update("study.evening", q, q, 0), q) == 1, "Insert count");
            AiMemoryStore.Entry e = entry(new Context(disk));
            check(e.key.equals("study.evening") && e.text.equals(q), "Reload key and content");
            check(e.evidence.equals(q) && e.category.equals("habit"), "Evidence/category retained");
            check(e.updatedAt >= before && e.updatedAt <= System.currentTimeMillis(), "Local update timestamp");
            check(e.expiresAt == 0, "Permanent expiry");
            JSONObject saved = new JSONObject(raw(c));
            check(saved.optLong("formatVersion", -1) == 1, "Versioned JSON");
            check(saved.optJSONArray("items").length() == 1, "Serialized collection");
            write("escaped-memory.json", raw(c));
        });

        test("same_key_overwrites_without_duplicate", () -> {
            Context c = new Context();
            check(apply(c, update("study_time", "晚上复习", "晚上复习", 0), "晚上复习") == 1, "Seed");
            long expires = System.currentTimeMillis() + 60000;
            JSONObject change = update("study_time", "早上复习", "改成早上复习", expires).put("category", "study");
            check(apply(c, change, "请改成早上复习") == 1, "Overwrite count");
            AiMemoryStore.Entry e = entry(c);
            check(e.key.equals("study_time") && e.text.equals("早上复习"), "Stable key and replaced text");
            check(e.category.equals("study") && e.expiresAt == expires, "Replaced category/expiry");
            check(e.evidence.equals("改成早上复习"), "Replaced original evidence");
        });

        test("delete_requires_current_evidence_and_is_idempotent", () -> {
            Context c = new Context();
            apply(c, update("routine", "晚上复习", "晚上复习", 0), "晚上复习");
            String before = raw(c);
            check(apply(c, deletion("routine", "历史原话"), "删除复习习惯") == 0, "Reject historical evidence");
            check(raw(c).equals(before), "Rejected delete leaves storage intact");
            check(apply(c, deletion("missing", "删除复习习惯"), "删除复习习惯") == 0, "Missing key no-op");
            check(apply(c, deletion("routine", "删除复习习惯"), "请删除复习习惯") == 1, "Valid delete count");
            check(AiMemoryStore.load(c).isEmpty(), "Deleted from reload");
            check(apply(c, deletion("routine", "删除复习习惯"), "请删除复习习惯") == 0, "Repeated delete no-op");
            check(AiMemory.learnedSection(c, "复习").isEmpty(), "Deleted memory absent in prompt");
        });

        test("missing_empty_fabricated_evidence_rejected", () -> {
            Context c = new Context();
            apply(c, update("keep", "保留", "保留", 0), "保留");
            String before = raw(c);
            int writes = prefs(c).writes;
            String question = "我晚上复习，  请记住。";
            for (String evidence : new String[]{null, "", " ", "  ", "我早上复习", "晚上复习请记住"}) {
                check(apply(c, update("bad", "错误记忆", evidence, 0), question) == 0,
                        "Reject missing/blank/noncontiguous/fabricated evidence: " + evidence);
            }
            check(apply(c, update("bad", "错误记忆", "晚上复习", 0).put("evidence", 123), question) == 0,
                    "Reject non-string evidence");
            check(apply(c, update("bad", "错误记忆", "晚上复习", 0), null) == 0, "Null question");
            check(apply(c, update("bad", "错误记忆", "晚上复习", 0), "  ") == 0, "Blank question");
            check(AiMemory.applyUpdates(c, null, question) == 0, "Null update list");
            check(raw(c).equals(before) && prefs(c).writes == writes, "No rejected write performed");
        });

        test("strict_op_key_category_text_timestamp_validation", () -> {
            Context c = new Context();
            String question = "记住";
            JSONObject[] bad = {
                update("x", "事实", question, 0).put("op", "append"),
                update("x", "事实", question, 0).put("op", 1),
                update("x", "事实", question, 0).put("key", "bad key"),
                update("x", "事实", question, 0).put("key", "a".repeat(65)),
                update("x", "事实", question, 0).put("key", ""),
                update("x", "事实", question, 0).put("category", "unknown"),
                update("x", "事实", question, 0).put("category", 1),
                update("x", "事实", question, 0).put("text", ""),
                update("x", "事实", question, 0).put("text", "  "),
                update("x", "事实", question, 0).put("text", "字".repeat(161)),
                update("x", "事实", question, 0).put("text", 123),
                update("x", "事实", question, 0).put("expiresAt", "0"),
                update("x", "事实", question, 0).put("expiresAt", 0.5),
                update("x", "事实", question, 0).put("expiresAt", false),
                update("x", "事实", question, 0).put("expiresAt", null),
                update("x", "事实", question, -1),
                update("x", "事实", question, System.currentTimeMillis() - 1)
            };
            for (int i = 0; i < bad.length; i++) check(apply(c, bad[i], question) == 0, "Invalid input #" + i);
            check(AiMemory.applyUpdates(c, new JSONArray("[null,1,\"upsert\"]"), question) == 0, "Non-object updates");
            check(prefs(c).writes == 0 && raw(c).isEmpty(), "Validation precedes storage");
            for (String category : new String[]{"habit", "study", "shopping", "general"}) {
                check(apply(c, update(category, "字".repeat(160), question, 0)
                        .put("category", category), question) == 1, "Valid category and text length 160");
            }
            check(apply(c, update("k".repeat(64), "最大长度key", question, 0), question) == 1, "Key length 64 accepted");
        });

        test("future_expiry_disappears_after_wall_clock_passes", () -> {
            Context c = new Context();
            long expires = System.currentTimeMillis() + 1000;
            check(apply(c, update("temporary", "今晚复习", "今晚复习", expires), "今晚复习") == 1, "Future accepted");
            check(entry(c).expiresAt == expires, "Exact millisecond expiry persisted");
            check(!AiMemory.learnedSection(c, "复习").isEmpty(), "Visible before expiry");
            long wait = expires - System.currentTimeMillis() + 20;
            if (wait > 0) Thread.sleep(wait);
            check(AiMemoryStore.load(c).isEmpty(), "Expired item excluded from reload");
            check(AiMemory.learnedSection(c, "复习").isEmpty(), "Expired item excluded from prompt");
            check(apply(c, update("temporary", "今晚复习", "今晚复习", expires), "今晚复习") == 0, "Expired update refused");
            check(apply(c, update("permanent", "每天复习", "每天复习", 0), "每天复习") == 1, "Permanent accepted");
            check(new JSONObject(raw(c)).optJSONArray("items").length() == 1, "Next write prunes expired storage");
        });

        test("idempotent_replay_preserves_timestamp_evidence_and_storage", () -> {
            Context c = new Context();
            String q = "我晚上复习，请记住";
            JSONObject first = update("routine", "晚上复习", "晚上复习", 0);
            check(apply(c, first, q) == 1, "Initial write");
            String before = raw(c);
            int writes = prefs(c).writes;
            check(apply(c, first, q) == 0, "Same key replay");
            check(apply(c, update("routine", "晚上复习", "请记住", 0), q) == 0, "Evidence alone does not refresh memory");
            check(apply(c, update("renamed", "晚上复习", "晚上复习", 0), q) == 0, "Same content with new key deduplicated");
            check(raw(c).equals(before) && prefs(c).writes == writes, "No timestamp churn or unnecessary persistence");
            check(entry(c).key.equals("routine"), "Original stable key retained");
            Context batch = new Context();
            JSONArray repeated = new JSONArray().put(first).put(first).put(first);
            check(AiMemory.applyUpdates(batch, repeated, q) == 1, "Within-batch duplication counts once");
            check(AiMemory.applyUpdates(batch, repeated, q) == 0, "Batch replay no-op");
        });

        test("mixed_batch_counts_only_effective_valid_changes", () -> {
            Context c = new Context();
            JSONArray batch = new JSONArray().put(update("a", "甲", "记住", 0))
                    .put(update("b", "乙", "不存在的原话", 0))
                    .put(update("a", "甲", "记住", 0))
                    .put(update("c", "丙", "记住", 0))
                    .put(deletion("missing", "记住"));
            check(AiMemory.applyUpdates(c, batch, "请记住") == 2, "Only two mutations");
            check(AiMemoryStore.load(c).size() == 2, "Only valid entries saved");
        });

        test("capacity_40_evicts_oldest_and_emits_real_json", () -> {
            Context c = new Context();
            for (int i = 0; i < 45; i++) {
                check(apply(c, update("item_" + i, "记忆" + i, "记住", 0), "记住") == 1, "Insert #" + i);
            }
            check(AiMemoryStore.load(c).size() == 40, "Capacity exactly 40");
            check(!raw(c).contains("\"item_0\""), "Oldest evicted");
            check(raw(c).contains("\"item_44\""), "Newest retained");
            write("persisted-memory.json", raw(c));
            write("prefs-snapshot.json", new JSONObject().put("settings", new JSONObject()
                    .put(KEY, prefs(c).getAll().get(KEY))).toString());
        });

        test("prompt_prefers_related_old_memory_then_recent_fallback", () -> {
            Context c = new Context();
            for (int i = 0; i < 9; i++) {
                apply(c, update("rank_" + i, i == 0 ? "量子复习计划" : "购物项目" + i, "记住", 0), "记住");
            }
            JSONObject root = new JSONObject(raw(c));
            JSONArray items = root.optJSONArray("items");
            long base = System.currentTimeMillis() - 20000;
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.optJSONObject(i);
                int order = Integer.parseInt(item.optString("key", "").substring(5));
                item.put("updatedAt", base + order * 1000);
            }
            prefs(c).edit().putString(KEY, root.toString()).commit();
            String related = AiMemory.learnedSection(c, "量子怎么复习");
            check(related.indexOf("[rank_0]") < related.indexOf("[rank_8]"), "Old related beats newest unrelated");
            String fallback = AiMemory.learnedSection(c, "天气怎么样");
            check(fallback.contains("[rank_8]") && fallback.contains("[rank_7]"), "Recent fallback selected");
            check(!fallback.contains("[rank_6]"), "Does not replay all history");
            check(AiMemory.learnedSection(c, null).equals(AiMemory.learnedSection(c, "")), "Null question safe");
            write("prompt-related.txt", related);
            write("prompt-recent.txt", fallback);
        });

        test("prompt_1400_budget_stress_and_selection_limit", () -> {
            int max = 0;
            for (int keyLength : new int[]{1, 32, 64}) {
                Context c = new Context();
                for (int i = 0; i < 40; i++) {
                    String suffix = Integer.toString(i, 36);
                    String key = "k".repeat(Math.max(0, keyLength - suffix.length())) + suffix;
                    String text = "复习" + i + "长".repeat(155 - Integer.toString(i).length()) + "\n尾";
                    check(text.length() <= 160, "Stress content within input cap");
                    check(apply(c, update(key, text, "记住", 0), "记住") == 1, "Stress input saved");
                }
                for (String question : new String[]{"复习", "长长", "不存在的词", "", null}) {
                    String prompt = AiMemory.learnedSection(c, question);
                    check(!prompt.isEmpty() && prompt.length() <= 1400, "Complete prompt budget incl. header");
                    long lines = prompt.lines().filter(line -> line.startsWith("- [")).count();
                    check(lines > 0 && lines <= 6 && lines < 40, "Bounded selection, never full history");
                    if (question == null || question.isEmpty() || question.equals("不存在的词")) {
                        check(lines <= 2, "Unrelated recent fallback bounded");
                    }
                    max = Math.max(max, prompt.length());
                    if (keyLength == 64 && "复习".equals(question)) write("prompt-budget.txt", prompt);
                }
            }
            System.out.println("METRIC max_prompt_chars=" + max + " budget=1400");
            check(max > 1100, "Stress case exercises budget pressure");
        });

        test("manual_profile_and_new_chat_keep_long_term_memory", () -> {
            Context c = new Context();
            AiMemory.save(c, "手填习惯", "手填情况", "手填要求");
            String manual = prefs(c).getString("ai_memory", "");
            apply(c, update("routine", "复习", "复习", 0), "复习");
            String learned = raw(c);
            AiChatStore chat = new AiChatStore(c);
            for (int i = 0; i < 5; i++) chat.add("question" + i + "问".repeat(250), "answer" + i + "答".repeat(450));
            check(chat.load().size() == 3, "At most three turns");
            check(chat.load().get(0).q.startsWith("question2"), "Latest three retained");
            for (AiChatStore.Turn turn : chat.load()) {
                check(turn.q.length() <= 200 && turn.a.length() <= 400, "Question/answer limits include ellipsis");
            }
            chat.clear();
            check(chat.load().isEmpty() && chat.promptSection().isEmpty(), "New conversation clears short-term");
            check(raw(c).equals(learned), "New conversation preserves automatic memory");
            check(prefs(c).getString("ai_memory", "").equals(manual), "Manual JSON unchanged");
            check(AiMemory.promptSection(c).contains("手填习惯"), "Manual prompt stays compatible");
            check(AiMemoryStore.delete(c, "routine"), "Visible UI's single-delete store entry point");
            check(AiMemoryStore.load(c).isEmpty(), "Single delete effective");
            apply(c, update("routine", "复习", "复习", 0), "复习");
            check(AiMemoryStore.clear(c), "Visible UI's clear store entry point");
            check(AiMemoryStore.load(c).isEmpty(), "Clear effective");
            check(prefs(c).getString("ai_memory", "").equals(manual), "Automatic clear preserves manual profile");
        });

        test("legacy_chat_load_also_enforces_turn_and_character_caps", () -> {
            Context c = new Context();
            JSONArray legacy = new JSONArray();
            for (int i = 0; i < 6; i++) legacy.put(new JSONObject().put("q", "q" + i + "问".repeat(300))
                    .put("a", "a" + i + "答".repeat(500)).put("at", 1000 + i));
            prefs(c).edit().putString("ai_chat", legacy.toString()).commit();
            AiChatStore chat = new AiChatStore(c);
            check(chat.load().size() == 3 && chat.load().get(0).q.startsWith("q3"), "Legacy six rounds clipped to latest three");
            for (AiChatStore.Turn turn : chat.load()) {
                check(turn.q.length() <= 200 && turn.a.length() <= 400, "Legacy content clipped on read");
            }
        });

        test("failed_persistence_does_not_report_success", () -> {
            Context c = new Context();
            prefs(c).failCommit = true;
            check(apply(c, update("x", "事实", "记住", 0), "记住") == 0, "Failed commit reports zero");
            check(prefs(c).writes == 1, "Commit actually attempted");
        });

        System.out.println("SUMMARY cases=" + (passed + failed) + " passed=" + passed
                + " failed=" + failed + " assertions=" + assertions);
        if (failed > 0) throw new AssertionError("Runtime test failures: " + failed);
        System.out.println("ALL_CASES_PASSED");
    }
}
