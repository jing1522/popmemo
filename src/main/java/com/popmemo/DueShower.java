package com.popmemo;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 解锁后要干的事：每天 12:30 之后第一次解锁，只摆今天到期/已过期的红卡；
 * 没有红卡就不弹。浮层全进程只有一个实例：两个入口同时触发，也只会弹一次。
 */
class DueShower {

    /** 每次弹完后叫一声，让入口方刷新自己的状态（比如常驻通知的文案）。 */
    interface After {
        void onChanged(List<Memo> pending);
    }

    private static final String PREF_SNOOZE_UNTIL = "snooze_until";
    private static final String PREF_LAST_DAY = "popup_last_day";

    private static UnlockOverlay overlay;

    static void show(Context context, After after) {
        SharedPreferences prefs = context.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        if (System.currentTimeMillis() < prefs.getLong(PREF_SNOOZE_UNTIL, 0L)) {
            return;
        }
        if (!Settings.canDrawOverlays(context)) {
            return;
        }
        if (overlay == null) {
            overlay = new UnlockOverlay(context.getApplicationContext());
        }
        if (overlay.isShowing()) {
            return;
        }

        final MemoStore store = new MemoStore(context);
        final List<Memo> all = store.load();
        final List<Memo> pending = pendingOf(all);
        long now = System.currentTimeMillis();

        // 只挑红卡：今天到期或已经过期。
        List<Memo> reds = new ArrayList<>();
        for (Memo memo : pending) {
            if (memo.dueAt > 0 && memo.daysLeft(now) <= 0) {
                reds.add(memo);
            }
        }
        if (reds.isEmpty()) {
            if (after != null) {
                after.onChanged(pending);
            }
            return;
        }

        if (!prefs.getBoolean("popup_enabled", true)) {
            if (after != null) {
                after.onChanged(pending);
            }
            return;
        }

        Calendar clock = Calendar.getInstance();
        if (clock.get(Calendar.HOUR_OF_DAY) * 60 + clock.get(Calendar.MINUTE) < 12 * 60 + 30) {
            if (after != null) {
                after.onChanged(pending);
            }
            return;
        }
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                .format(new Date(now));
        if (today.equals(prefs.getString(PREF_LAST_DAY, ""))) {
            if (after != null) {
                after.onChanged(pending);
            }
            return;
        }

        Collections.sort(reds, (a, b) -> {
            int byDue = Long.compare(a.dueAt, b.dueAt);
            return byDue != 0 ? byDue : Long.compare(a.lastSeenAt, b.lastSeenAt);
        });

        boolean shown = overlay.show(reds, new UnlockOverlay.Listener() {
            @Override
            public void onShown(Memo memo) {
                memo.lastSeenAt = System.currentTimeMillis();
                store.save(all);
            }

            @Override
            public void onDone(Memo memo) {
                long now = System.currentTimeMillis();
                boolean kept = memo.rollRepeatForward(Math.max(now, memo.remindAt()));
                if (!kept) {
                    memo.doneAt = now;
                }
                store.save(all);
                if (kept) {
                    ReminderScheduler.scheduleNext(context, memo);
                } else {
                    ReminderScheduler.cancel(context, memo);
                }
                MemoStore.notifyChanged();
                FloatingBall.refreshCount(context);
                if (after != null) {
                    after.onChanged(pendingOf(all));
                }
            }

            @Override
            public void onLater(Memo memo) {
                memo.lastSeenAt = System.currentTimeMillis();
                store.save(all);
                MemoStore.notifyChanged();
            }

            @Override
            public void onAdd() {
                Intent intent = new Intent(context, MainActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                intent.putExtra(MainActivity.EXTRA_FOCUS_INPUT, true);
                context.startActivity(intent);
            }
        });
        if (shown) {
            prefs.edit().putString(PREF_LAST_DAY, today).apply();
            FloatingBall.refreshCount(context);
        }
        if (after != null) {
            after.onChanged(pending);
        }
    }

    static List<Memo> pendingOf(List<Memo> memos) {
        List<Memo> out = new ArrayList<>();
        for (Memo memo : memos) {
            if (!memo.muted && !memo.isDone()) {
                out.add(memo);
            }
        }
        return out;
    }
}
