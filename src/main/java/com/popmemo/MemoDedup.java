package com.popmemo;

import java.util.List;

/** 同标题、同日期和提醒时间才合并；不同周的同名作业必须保留。 */
final class MemoDedup {
    private MemoDedup() {}

    static String title(String text) {
        return text == null ? "" : text.toLowerCase(java.util.Locale.ROOT)
                .replaceAll("\\s+", "").replaceAll("[。！!？?，,；;]+$", "");
    }

    static Memo find(List<Memo> all, Memo incoming) {
        String key = title(incoming.text);
        if (key.isEmpty()) return null;
        for (Memo old : all) {
            if (!old.isDone() && old.dueAt == incoming.dueAt
                    && old.dueTime == incoming.dueTime && old.repeat == incoming.repeat
                    && title(old.text).equals(key)) return old;
        }
        return null;
    }

    static void merge(Memo old, Memo incoming) {
        old.ring = old.ring || incoming.ring;
        if (!old.hasNote() && incoming.hasNote()) old.note = incoming.note;
        if (old.tag.isEmpty()) old.tag = incoming.tag;
    }
}
