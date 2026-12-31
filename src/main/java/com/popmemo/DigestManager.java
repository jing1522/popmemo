package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 每日摘要和周回顾：解锁后到点检查一次，一天/一周只发一次。
 * AI 能用就用 AI 的话，不能用就给本地摘要，不会因为没网就消失。
 */
final class DigestManager {

    private static final String KEY_DIGEST_DAY = "digest_last_day";
    private static final String KEY_REVIEW_WEEK = "review_last_week";

    private DigestManager() {
    }

    static void check(Context context) {
        final Context app = context.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();

        if (prefs.getBoolean("digest_enabled", true) && after(now, 8, 0)) {
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(now));
            if (!today.equals(prefs.getString(KEY_DIGEST_DAY, ""))) {
                final String fallback = localDigest(app, now);
                if (fallback == null) {
                    prefs.edit().putString(KEY_DIGEST_DAY, today).apply();
                } else {
                    prefs.edit().putString(KEY_DIGEST_DAY, today).apply();
                    AiAssistant.digest(app,
                            "请用两三句话总结我今天的待办和课程，按轻重缓急告诉我先做什么。不要编课名，不要超过 60 字。",
                            result -> {
                                boolean ok = result.error == null && !result.answer.isEmpty();
                                String text = ok ? result.answer : "本地摘要：" + fallback;
                                Notifications.showDigest(app, "今天的安排", text);
                            });
                }
            }
        }

        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        if (prefs.getBoolean("review_enabled", true)
                && cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
                && after(now, 20, 0)) {
            String week = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                    .format(new Date(Memo.weekStart(now)));
            if (!week.equals(prefs.getString(KEY_REVIEW_WEEK, ""))) {
                final String fallback = localReview(app, now);
                if (fallback == null) {
                    prefs.edit().putString(KEY_REVIEW_WEEK, week).apply();
                } else {
                    prefs.edit().putString(KEY_REVIEW_WEEK, week).apply();
                    AiAssistant.digest(app,
                            "请用三四句话回顾我这一周：办完了什么、还剩什么、下周最该注意什么。不要编课名，不要超过 90 字。",
                            result -> {
                                boolean ok = result.error == null && !result.answer.isEmpty();
                                String text = ok ? result.answer : "本地摘要：" + fallback;
                                Notifications.showReview(app, "本周回顾", text);
                            });
                }
            }
        }
    }

    private static boolean after(long now, int hour, int minute) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        return c.get(Calendar.HOUR_OF_DAY) > hour
                || (c.get(Calendar.HOUR_OF_DAY) == hour && c.get(Calendar.MINUTE) >= minute);
    }

    private static String localDigest(Context context, long now) {
        List<Memo> pending = DueShower.pendingOf(new MemoStore(context).load());
        Timetable tt = new Timetable(context);
        List<int[]> blocks = tt.today();
        if (pending.isEmpty() && blocks.isEmpty()) {
            return null;
        }
        int red = 0;
        int unstarted = 0;
        String firstUnstarted = null;
        String nearest = null;
        long nearestDue = Long.MAX_VALUE;
        for (Memo memo : pending) {
            if (StartReminder.isDue(memo, now) && !StartReminder.isStarted(context, memo.id)) {
                unstarted++;
                if (firstUnstarted == null) {
                    firstUnstarted = memo.text;
                }
            }
            if (memo.dueAt > 0 && memo.daysLeft(now) <= 0) {
                red++;
            }
            if (memo.dueAt > 0 && memo.dueAt < nearestDue) {
                nearestDue = memo.dueAt;
                nearest = memo.text;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (pending.isEmpty()) {
            sb.append("今天没有待办。");
        } else {
            sb.append("还有 ").append(pending.size()).append(" 件待办");
            if (red > 0) {
                sb.append("，其中 ").append(red).append(" 件今天到期或已过期");
            }
            sb.append("。");
            if (nearest != null) {
                sb.append("先看：").append(nearest).append("。");
            }
        }
        if (unstarted > 0) {
            sb.append("有 ").append(unstarted).append(" 件长期学习任务还没开始，先做一点：")
                    .append(firstUnstarted).append("。");
        }
        if (!blocks.isEmpty()) {
            sb.append("今天有课：");
            for (int i = 0; i < blocks.size(); i++) {
                if (i > 0) {
                    sb.append("、");
                }
                sb.append(Timetable.hm(blocks.get(i)[0]))
                        .append("-")
                        .append(Timetable.hm(blocks.get(i)[1]));
            }
            sb.append("。");
        }
        return sb.toString();
    }

    private static String localReview(Context context, long now) {
        long weekStart = Memo.weekStart(now);
        List<Memo> all = new MemoStore(context).load();
        int done = 0;
        int pending = 0;
        for (Memo memo : all) {
            if (memo.doneAt >= weekStart) {
                done++;
            }
            if (!memo.isDone() && !memo.muted) {
                pending++;
            }
        }
        if (done == 0 && pending == 0) {
            return null;
        }
        return "本周办完 " + done + " 件，还剩 " + pending + " 件没办。";
    }
}
