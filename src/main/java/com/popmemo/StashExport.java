package com.popmemo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 把暂存按「私密 / 灵感」两栏导出成可读的 Markdown 或可再解析的 JSON。 */
public class StashExport {

    public static String toMarkdown(List<StashStore.Item> items, long now) {
        List<StashStore.Item> privateItems = new ArrayList<>();
        List<StashStore.Item> ideaItems = new ArrayList<>();
        split(items, privateItems, ideaItems);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        SimpleDateFormat head = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

        StringBuilder sb = new StringBuilder();
        sb.append("# PopMemo 暂存导出\n\n");
        sb.append("- 导出时间：").append(head.format(new Date(now))).append("\n");
        sb.append("- 共 ").append(privateItems.size() + ideaItems.size()).append(" 条：私密 ")
                .append(privateItems.size()).append(" · 灵感 ").append(ideaItems.size()).append("\n");

        sb.append("\n## 私密（").append(privateItems.size()).append(" 条）\n\n");
        sb.append("> 只保存在本机，AI 不读取。\n");
        appendMarkdownItems(sb, privateItems, fmt);

        sb.append("\n## 灵感（").append(ideaItems.size()).append(" 条）\n\n");
        sb.append("> 允许 AI 起标题，也会作为问 AI 时的参考。\n");
        appendMarkdownItems(sb, ideaItems, fmt);
        return sb.toString();
    }

    private static void appendMarkdownItems(StringBuilder sb, List<StashStore.Item> items,
                                            SimpleDateFormat fmt) {
        if (items.isEmpty()) {
            sb.append("\n（暂无）\n");
            return;
        }
        int index = 0;
        for (StashStore.Item item : items) {
            index++;
            sb.append("\n### ").append(index).append(". ")
                    .append(headingOf(item)).append("\n");
            sb.append("- 时间：").append(fmt.format(new Date(item.createdAt))).append("\n");
            if (item.title != null && !item.title.trim().isEmpty()) {
                sb.append("- AI 标题：").append(item.title.trim()).append("\n");
            }
            sb.append("\n").append(item.text).append("\n");
        }
    }

    private static String headingOf(StashStore.Item item) {
        String title = item.title == null ? "" : item.title.trim();
        if (!title.isEmpty()) {
            return oneLine(title, 32);
        }
        return oneLine(item.text, 24);
    }

    private static String oneLine(String raw, int max) {
        String s = raw == null ? "" : raw.replace("\r", " ").replace("\n", " ").trim();
        if (s.length() > max) {
            s = s.substring(0, max) + "…";
        }
        return s.isEmpty() ? "（无标题）" : s;
    }

    public static String toJson(List<StashStore.Item> items, long now) {
        List<StashStore.Item> privateItems = new ArrayList<>();
        List<StashStore.Item> ideaItems = new ArrayList<>();
        split(items, privateItems, ideaItems);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
        try {
            JSONObject root = new JSONObject();
            root.put("format", "popmemo-stash");
            root.put("formatVersion", 1);
            root.put("exportedAt", now);
            root.put("exportedAtText", fmt.format(new Date(now)));
            root.put("count", items.size());
            JSONObject counts = new JSONObject();
            counts.put("private", privateItems.size());
            counts.put("idea", ideaItems.size());
            root.put("counts", counts);

            JSONArray sections = new JSONArray();
            sections.put(section(StashStore.KIND_PRIVATE, "私密", false, privateItems, fmt));
            sections.put(section(StashStore.KIND_IDEA, "灵感", true, ideaItems, fmt));
            root.put("sections", sections);
            return root.toString(2);
        } catch (Exception e) {
            return "{}";
        }
    }

    private static JSONObject section(String kind, String label, boolean aiReadable,
                                      List<StashStore.Item> items, SimpleDateFormat fmt)
            throws Exception {
        JSONObject sec = new JSONObject();
        sec.put("kind", kind);
        sec.put("label", label);
        sec.put("aiReadable", aiReadable);
        sec.put("count", items.size());
        JSONArray arr = new JSONArray();
        for (StashStore.Item item : items) {
            JSONObject o = new JSONObject();
            o.put("id", item.id);
            o.put("kind", item.kind);
            o.put("title", item.title == null ? "" : item.title);
            o.put("text", item.text);
            o.put("createdAt", item.createdAt);
            o.put("createdAtText", fmt.format(new Date(item.createdAt)));
            arr.put(o);
        }
        sec.put("items", arr);
        return sec;
    }

    private static void split(List<StashStore.Item> items,
                              List<StashStore.Item> privateItems,
                              List<StashStore.Item> ideaItems) {
        for (StashStore.Item item : items) {
            if (StashStore.KIND_IDEA.equals(item.kind)) {
                ideaItems.add(item);
            } else {
                privateItems.add(item);
            }
        }
    }
}
