package com.popmemo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 闹钟响了、通知上的按钮被点了，都从这里进。 */
public class ReminderReceiver extends BroadcastReceiver {

    static final String ACTION_DONE = "com.popmemo.action.REMINDER_DONE";
    static final String ACTION_SNOOZE = "com.popmemo.action.REMINDER_SNOOZE";
    static final String ACTION_RING_STOP = "com.popmemo.action.RING_STOP";
    static final String ACTION_RING_SNOOZE = "com.popmemo.action.RING_SNOOZE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        long id;
        boolean ring;
        try {
            id = intent.getLongExtra(ReminderScheduler.EXTRA_ID, 0L);
            ring = intent.getBooleanExtra(ReminderScheduler.EXTRA_RING, false);
        } catch (RuntimeException e) {
            return;
        }
        if (id == 0L) {
            return;
        }
        String action = intent.getAction();
        if (ReminderScheduler.ACTION_FIRE.equals(action)) {
            ReminderScheduler.handleFire(context, id);
        } else if (ReminderScheduler.ACTION_SNOOZE_FIRE.equals(action)) {
            ReminderScheduler.handleSnoozeFire(context, id, ring);
        } else if (ACTION_DONE.equals(action)) {
            AlarmRingService.stop(id);
            ReminderScheduler.handleDone(context, id);
        } else if (ACTION_SNOOZE.equals(action)) {
            AlarmRingService.stop(id);
            ReminderScheduler.snooze(context, id);
            Notifications.cancel(context, id);
        } else if (ACTION_RING_STOP.equals(action)) {
            AlarmRingService.stop(id);
        } else if (ACTION_RING_SNOOZE.equals(action)) {
            ReminderScheduler.snooze(context, id, true);
            AlarmRingService.stop(id);
            Notifications.cancel(context, id);
        }
    }
}
