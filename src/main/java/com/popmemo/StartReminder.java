package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;

/** 长期学习任务的启动提醒。划走只表示看过，开始状态由显式操作写入。 */
public final class StartReminder {

    private static final long DAY_MS = 86400000L;
    private static final String PREFS = "start_reminder";
    private static final String SEEN = "seen_";
    private static final String STARTED = "started_";

    private StartReminder() {
    }

    /** 资格按创建时间计算，进入截止前七天后也不会退出启动提醒规则。 */
    public static boolean isLongTask(Memo memo) {
        if (memo == null || memo.createdAt <= 0 || memo.dueAt <= memo.createdAt) {
            return false;
        }
        long deadline = memo.timed() ? memo.remindAt() : memo.dueAt;
        if (deadline - memo.createdAt < 7 * DAY_MS) {
            return false;
        }
        String text = memo.text == null ? "" : memo.text;
        return "学习".equals(memo.tag) || text.contains("作业") || text.contains("报告")
                || text.contains("论文") || text.contains("复习") || text.contains("考试");
    }

    /** 无状态判定：创建满一天即可成为候选，不依赖距离截止还有几天。 */
    public static boolean isDue(Memo memo, long now) {
        return isLongTask(memo) && !memo.muted && !memo.isDone()
                && now >= memo.createdAt && now - memo.createdAt >= DAY_MS;
    }

    /** 加入独立的开始状态和每条至少 72 小时的展示间隔。只读，不写状态。 */
    public static boolean isDue(Context context, Memo memo, long now) {
        if (!isDue(memo, now)) {
            return false;
        }
        SharedPreferences prefs = prefs(context);
        if (prefs.getBoolean(STARTED + memo.id, false)) {
            return false;
        }
        long seen = prefs.getLong(SEEN + memo.id, 0L);
        return seen == 0L || (now >= seen && now - seen >= 3 * DAY_MS);
    }

    public static String label(Memo memo) {
        return isLongTask(memo) ? "还没开始？先做一点" : "";
    }

    public static boolean isStarted(Context context, long id) {
        return prefs(context).getBoolean(STARTED + id, false);
    }

    /** 供浮窗或主界面的显式“开始”按钮调用；重复调用不会产生额外记录。 */
    public static void markStarted(Context context, long id) {
        markStarted(context, id, true);
    }

    /** false 重置为未开始；保留 seen，避免重置绕过三天展示间隔。 */
    public static void markStarted(Context context, long id, boolean started) {
        prefs(context).edit().putBoolean(STARTED + id, started).apply();
    }

    /** 仅在卡片实际展示后调用，不能在入选、划走或展示失败时调用。 */
    public static void markSeen(Context context, long id, long now) {
        SharedPreferences prefs = prefs(context);
        long previous = prefs.getLong(SEEN + id, 0L);
        if (now > previous) {
            prefs.edit().putLong(SEEN + id, now).apply();
        }
    }

    static long lastSeen(Context context, long id) {
        return prefs(context).getLong(SEEN + id, 0L);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
