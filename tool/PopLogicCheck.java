package com.popmemo;

import java.util.ArrayList;
import java.util.List;

/** JVM regression checks against the real domain classes; no Android runtime needed. */
public final class PopLogicCheck {
    private static int checks;
    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
        checks++;
    }
    private static Memo memo(long id, String text, long day, int time) {
        return new Memo(id, text, false, day - 21L * 86400000, 0, 0, day, "学习", time, 0, 0);
    }
    public static void main(String[] args) {
        long day = Memo.startOfDay(System.currentTimeMillis()) + 86400000L;
        Memo old = memo(1, "交数学作业", day, 15 * 60);
        List<Memo> all = new ArrayList<>();
        all.add(old);
        check(MemoDedup.find(all, memo(2, "交数学作业！", day, 900)) == old, "same title/date/time merges");
        check(MemoDedup.find(all, memo(2, "交数学作业", day + 7L * 86400000, 900)) == null, "different week kept");
        check(MemoDedup.find(all, memo(2, "交数学作业", day, 901)) == null, "different time kept");
        check(MemoDedup.find(all, memo(2, "交物理作业", day, 900)) == null, "different subject kept");
        List<Memo> numbered = new ArrayList<>();
        numbered.add(memo(4, "作业1.2", day, 900));
        check(MemoDedup.find(numbered, memo(5, "作业12", day, 900)) == null, "exercise punctuation preserved");
        Memo incoming = memo(3, "交数学作业", day, 900);
        incoming.ring = true;
        incoming.note = "第三章";
        MemoDedup.merge(old, incoming);
        MemoDedup.merge(old, incoming);
        check(old.ring && old.note.equals("第三章") && all.size() == 1, "merge preserves ring/note idempotently");
        old.doneAt = day;
        check(MemoDedup.find(all, incoming) == null, "completed task not merged");
        check(incoming.remindAt() == day + 900L * 60000, "alarm retains actual date");
        check(incoming.nextOccurrenceAfter(incoming.remindAt()) == 0, "one shot does not repeat");
        incoming.repeat = 2;
        check(incoming.nextOccurrenceAfter(incoming.remindAt()) == incoming.remindAt() + 7L * 86400000, "weekly recurrence");
        incoming.repeat = 0;
        incoming.early = true;
        long early = incoming.earlyRemindAt();
        check(incoming.latestReminderAtOrBefore(early) == early, "early reminder distinct from alarm");
        check(incoming.latestOccurrenceAtOrBefore(early) == 0, "early reminder must not ring");
        System.out.println("POP_DOMAIN_CHECKS_PASS " + checks);
    }
}
