package com.popmemo;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

/** 到点提醒、每日摘要、周回顾的通知出口，统一定义通道和按钮。 */
final class Notifications {

    private static final String CH_REMINDER = "reminder_v1";
    private static final String CH_DIGEST = "digest_v1";
    private static final String CH_REVIEW = "review_v1";

    private static final int ID_DIGEST = 90001;
    private static final int ID_REVIEW = 90002;

    private Notifications() {
    }

    static void ensure(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        NotificationChannel reminder = new NotificationChannel(
                CH_REMINDER, "到点提醒", NotificationManager.IMPORTANCE_HIGH);
        reminder.setDescription("到具体时间提醒你办事");
        reminder.enableVibration(true);
        nm.createNotificationChannel(reminder);

        NotificationChannel digest = new NotificationChannel(
                CH_DIGEST, "每日摘要", NotificationManager.IMPORTANCE_DEFAULT);
        digest.setDescription("每天第一次解锁后，说一句今天最该做的事");
        nm.createNotificationChannel(digest);

        NotificationChannel review = new NotificationChannel(
                CH_REVIEW, "周回顾", NotificationManager.IMPORTANCE_DEFAULT);
        review.setDescription("每周日晚上，回顾这一周");
        nm.createNotificationChannel(review);
    }

    static boolean canPost(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null || !nm.areNotificationsEnabled()) {
            return false;
        }
        return Build.VERSION.SDK_INT < 33
                || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    static void showReminder(Context context, Memo memo) {
        if (!canPost(context)) {
            return;
        }
        ensure(context);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }

        Intent open = new Intent(context, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(context, 10, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent done = new Intent(context, ReminderReceiver.class);
        done.setAction(ReminderReceiver.ACTION_DONE);
        done.putExtra(ReminderScheduler.EXTRA_ID, memo.id);
        PendingIntent donePi = PendingIntent.getBroadcast(context,
                11 + ReminderScheduler.requestCode(memo.id), done,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent snooze = new Intent(context, ReminderReceiver.class);
        snooze.setAction(ReminderReceiver.ACTION_SNOOZE);
        snooze.putExtra(ReminderScheduler.EXTRA_ID, memo.id);
        PendingIntent snoozePi = PendingIntent.getBroadcast(context,
                12 + ReminderScheduler.requestCode(memo.id), snooze,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        long now = System.currentTimeMillis();
        boolean early = memo.earlyActive() && now < memo.remindAt();
        String due = memo.dueLabel(now);
        String contentText = due == null ? "到点了" : due;
        if (early) {
            contentText = "提前提醒 · " + contentText;
        }
        String bigText = memo.text;
        if (memo.hasNote()) {
            bigText = bigText + "\n" + memo.notePreview(160);
        }
        Notification.Builder b = new Notification.Builder(context, CH_REMINDER)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(memo.text)
                .setContentText(contentText)
                .setStyle(new Notification.BigTextStyle().bigText(bigText))
                .setContentIntent(openPi)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setShowWhen(true);
        if (memo.timed()) {
            b.setWhen(early ? memo.earlyRemindAt() : memo.remindAt());
        }
        b.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_view, "办完", donePi).build());
        b.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_recent_history, "稍后 10 分钟", snoozePi).build());
        nm.notify(notificationId(memo.id), b.build());
    }

    static void showDigest(Context context, String title, String text) {
        showText(context, CH_DIGEST, ID_DIGEST, title, text);
    }

    static void showReview(Context context, String title, String text) {
        showText(context, CH_REVIEW, ID_REVIEW, title, text);
    }

    private static void showText(Context context, String channel, int id, String title, String text) {
        if (!canPost(context)) {
            return;
        }
        ensure(context);
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm == null) {
            return;
        }
        Intent open = new Intent(context, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(context, 20, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true);
        nm.notify(id, b.build());
    }

    static void cancel(Context context, long memoId) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        if (nm != null) {
            nm.cancel(notificationId(memoId));
        }
    }

    private static int notificationId(long memoId) {
        return ReminderScheduler.requestCode(memoId) & 0x3fffffff;
    }
}
