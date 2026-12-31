package com.popmemo;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import java.util.List;

/**
 * 到点提醒的排程。每条带具体时间的待办最多挂一个闹钟；
 * 截止任务默认当天 08:00 响、前一天 23:00 先提前提一次；
 * 重复的事每次响完再排下一次，不一次性排满。
 */
final class ReminderScheduler {

    static final String ACTION_FIRE = "com.popmemo.action.REMINDER_FIRE";
    static final String ACTION_SNOOZE_FIRE = "com.popmemo.action.REMINDER_SNOOZE_FIRE";
    static final String EXTRA_ID = "memo_id";
    static final String EXTRA_RING = "ring_snooze";

    private static final long SNOOZE_MS = 10 * 60 * 1000L;
    private static final int SNOOZE_XOR = 0x40000000;

    private ReminderScheduler() {
    }

    static void scheduleAll(Context context) {
        for (Memo memo : new MemoStore(context).load()) {
            if (memo.isDone()) {
                cancel(context, memo);
            } else {
                scheduleNext(context, memo);
            }
        }
    }

    static void scheduleNext(Context context, Memo memo) {
        if (memo == null || memo.isDone() || !memo.timed()) {
            if (memo != null) {
                cancel(context, memo);
            }
            return;
        }
        long now = System.currentTimeMillis();
        long at = memo.nextOccurrenceAfter(now + 500L);
        if (at <= 0) {
            cancelRegular(context, memo);
            return;
        }
        long earlyAt = memo.earlyRemindAt();
        if (earlyAt > now + 500L && earlyAt < at) {
            at = earlyAt;
        }
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        PendingIntent pi = fireIntent(context, memo, ACTION_FIRE, requestCode(memo.id));
        setAlarm(am, at, pi);
    }

    static void cancel(Context context, Memo memo) {
        AlarmRingService.stop(memo.id);
        cancelAlarms(context, memo);
    }

    private static void cancelAlarms(Context context, Memo memo) {
        cancelRegular(context, memo);
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        am.cancel(fireIntent(context, memo, ACTION_SNOOZE_FIRE, requestCode(memo.id) ^ SNOOZE_XOR));
    }

    private static void cancelRegular(Context context, Memo memo) {
        AlarmManager am = context.getSystemService(AlarmManager.class);
        if (am != null) am.cancel(fireIntent(context, memo, ACTION_FIRE, requestCode(memo.id)));
    }

    static void snooze(Context context, long memoId) {
        snooze(context, memoId, false);
    }

    static void snooze(Context context, long memoId, boolean ring) {
        Memo memo = find(new MemoStore(context).load(), memoId);
        if (memo == null || memo.isDone() || !memo.timed()) {
            return;
        }
        AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        Intent intent = new Intent(context, ReminderReceiver.class);
        intent.setAction(ACTION_SNOOZE_FIRE);
        intent.putExtra(EXTRA_ID, memoId);
        intent.putExtra(EXTRA_RING, ring && memo.ring);
        PendingIntent pi = PendingIntent.getBroadcast(context,
                requestCode(memoId) ^ SNOOZE_XOR, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        setAlarm(am, System.currentTimeMillis() + SNOOZE_MS, pi);
    }

    /** 重启、改时间、解锁时补一遍：12 小时内漏掉的响一次，别追旧账。 */
    static void catchUp(Context context) {
        long now = System.currentTimeMillis();
        long window = now - 12 * 60 * 60 * 1000L;
        MemoStore store = new MemoStore(context);
        List<Memo> all = store.load();
        boolean changed = false;
        for (Memo memo : all) {
            if (memo.isDone() || !memo.timed()) {
                continue;
            }
            long moment = memo.latestReminderAtOrBefore(now);
            if (moment > window && memo.notifiedAt < moment) {
                memo.notifiedAt = now;
                changed = true;
                Notifications.showReminder(context, memo);
                // 到点刚好解锁时，补漏与广播竞争；新近正式提醒也交由本地响铃，避免先去重后吞铃。
                if (memo.ring && moment == memo.latestOccurrenceAtOrBefore(now)
                        && now - moment <= 2 * 60 * 1000L) {
                    AlarmRingService.start(context, memo.id);
                }
            }
            scheduleNext(context, memo);
        }
        if (changed) {
            store.save(all);
            MemoStore.notifyChanged();
        }
    }

    /** 闹钟到了。补发只发一次，同一时刻不重复。 */
    static void handleFire(Context context, long memoId) {
        MemoStore store = new MemoStore(context);
        List<Memo> all = store.load();
        Memo memo = find(all, memoId);
        if (memo == null || memo.isDone() || !memo.timed()) {
            return;
        }
        long now = System.currentTimeMillis();
        long moment = memo.latestReminderAtOrBefore(now);
        if (moment <= 0 || memo.notifiedAt >= moment) {
            scheduleNext(context, memo);
            return;
        }
        memo.notifiedAt = now;
        store.save(all);
        Notifications.showReminder(context, memo);
        // 提前提醒与正式提醒共用排程，只允许正式到点的这一轮启动响铃。
        if (memo.ring && moment == memo.latestOccurrenceAtOrBefore(now)) {
            AlarmRingService.start(context, memo.id);
        }
        scheduleNext(context, memo);
        MemoStore.notifyChanged();
    }

    static void handleSnoozeFire(Context context, long memoId) {
        handleSnoozeFire(context, memoId, false);
    }

    static void handleSnoozeFire(Context context, long memoId, boolean ring) {
        Memo memo = find(new MemoStore(context).load(), memoId);
        if (memo != null && !memo.isDone() && memo.timed()) {
            Notifications.showReminder(context, memo);
            if (ring && memo.ring) {
                AlarmRingService.start(context, memo.id);
            }
        }
    }

    /** 通知上点「办完」：重复的滚到下一次，不重复的归档。 */
    static void handleDone(Context context, long memoId) {
        MemoStore store = new MemoStore(context);
        List<Memo> all = store.load();
        Memo memo = find(all, memoId);
        if (memo == null || memo.isDone()) {
            return;
        }
        long now = System.currentTimeMillis();
        boolean kept = memo.rollRepeatForward(Math.max(now, memo.remindAt()));
        if (!kept) {
            memo.doneAt = now;
            memo.notifiedAt = 0;
        }
        store.save(all);
        Notifications.cancel(context, memoId);
        cancel(context, memo);
        if (kept) {
            scheduleNext(context, memo);
        } else {
            cancel(context, memo);
        }
        MemoStore.notifyChanged();
        FloatingBall.refreshCount(context);
    }

    private static void setAlarm(AlarmManager am, long at, PendingIntent pi) {
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            return;
        }
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
    }

    private static PendingIntent fireIntent(Context context, Memo memo, String action, int requestCode) {
        Intent intent = new Intent(context, ReminderReceiver.class);
        intent.setAction(action);
        intent.putExtra(EXTRA_ID, memo.id);
        return PendingIntent.getBroadcast(context, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static int requestCode(long id) {
        return (int) (id ^ (id >>> 32)) & 0x3fffffff;
    }

    private static Memo find(List<Memo> all, long id) {
        for (Memo memo : all) {
            if (memo.id == id) {
                return memo;
            }
        }
        return null;
    }
}
