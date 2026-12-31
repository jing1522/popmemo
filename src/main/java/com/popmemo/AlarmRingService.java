package com.popmemo;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

/** 单路本地闹铃；先进入前台，再申请音频焦点，最多播放两分钟。 */
public class AlarmRingService extends Service {
    private static final String TAG = "AlarmRingService";
    private static final String CHANNEL = "alarm_ring_v1";
    private static final int NOTIFICATION_ID = 0x7ffffffe;
    private static final long TIMEOUT_MS = 2 * 60 * 1000L;
    private static AlarmRingService active;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> finish(true);
    private Memo memo;
    private MediaPlayer player;
    private AudioManager audio;
    private AudioFocusRequest focus;

    static void start(Context context, long id) {
        // 无通知权限时不播放无法从通知停止的音频。
        if (!Notifications.canPost(context)) {
            return;
        }
        Intent intent = new Intent(context, AlarmRingService.class);
        intent.putExtra(ReminderScheduler.EXTRA_ID, id);
        try {
            context.startForegroundService(intent);
        } catch (RuntimeException e) {
            // Android 12+ 后台限制、精确闹钟权限被撤销等情况，保留已发的普通通知。
            Log.w(TAG, "无法启动响铃，保留普通提醒", e);
        }
    }

    static void stop(long id) {
        if (active != null && active.memo != null && active.memo.id == id) {
            active.finish(false);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        long id;
        try {
            id = intent == null ? 0 : intent.getLongExtra(ReminderScheduler.EXTRA_ID, 0L);
        } catch (RuntimeException e) {
            id = 0;
        }
        Memo next = null;
        for (Memo item : new MemoStore(this).load()) {
            if (id != 0 && item.id == id && item.ring && !item.isDone() && item.timed()
                    && item.latestOccurrenceAtOrBefore(System.currentTimeMillis()) > 0) {
                next = item;
                break;
            }
        }
        if (next == null || !Notifications.canPost(this)) {
            finish(true);
            return START_NOT_STICKY;
        }
        if (memo != null && memo.id == next.id && player != null) {
            return START_NOT_STICKY; // 重复投递不重播、不延长超时。
        }
        if (memo != null) {
            Notifications.showReminder(this, memo);
        }
        releaseAudio();
        memo = next;
        active = this;
        try {
            Notification notification = notification(next);
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
            Notifications.cancel(this, next.id);
            handler.postDelayed(timeout, TIMEOUT_MS);
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
            audio = getSystemService(AudioManager.class);
            final long ringingId = next.id;
            focus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(change -> {
                        if (change < 0 && memo != null && memo.id == ringingId) {
                            finish(true);
                        }
                    }, handler).build();
            // target35：音频焦点只在前台服务已建立后申请。
            if (audio == null || audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                finish(true);
                return START_NOT_STICKY;
            }
            Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
            if (uri == null) {
                throw new IllegalStateException("没有系统默认闹铃");
            }
            player = new MediaPlayer();
            player.setAudioAttributes(attributes);
            player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            player.setDataSource(this, uri);
            player.setLooping(true);
            player.setOnPreparedListener(prepared -> {
                if (prepared == player) {
                    try {
                        prepared.start();
                    } catch (RuntimeException e) {
                        Log.w(TAG, "播放失败", e);
                        finish(true);
                    }
                }
            });
            player.setOnErrorListener((failed, what, extra) -> {
                if (failed == player) {
                    finish(true);
                }
                return true;
            });
            player.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "响铃失败，恢复普通提醒", e);
            finish(true);
        }
        return START_NOT_STICKY;
    }

    private Notification notification(Memo item) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(CHANNEL, "本地闹铃",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null); // 声音由播放器管理，通知不再叠加一声。
        manager.createNotificationChannel(channel);
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE) {
            throw new IllegalStateException("本地闹铃通知通道已关闭");
        }
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent openPi = PendingIntent.getActivity(this, 30, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(item.text)
                .setContentText("到点了 · 最多响铃 2 分钟")
                .setContentIntent(openPi)
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setDeleteIntent(action(item.id, ReminderReceiver.ACTION_RING_STOP))
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_media_pause,
                        "停止", action(item.id, ReminderReceiver.ACTION_RING_STOP)).build())
                .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_recent_history,
                        "稍后 10 分钟", action(item.id, ReminderReceiver.ACTION_RING_SNOOZE)).build())
                .build();
    }

    private PendingIntent action(long id, String action) {
        Intent intent = new Intent(this, ReminderReceiver.class).setAction(action);
        intent.putExtra(ReminderScheduler.EXTRA_ID, id);
        return PendingIntent.getBroadcast(this, ReminderScheduler.requestCode(id), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private void releaseAudio() {
        handler.removeCallbacks(timeout);
        if (player != null) {
            player.release();
            player = null;
        }
        if (audio != null && focus != null) {
            audio.abandonAudioFocusRequest(focus);
        }
        focus = null;
        audio = null;
    }

    private void finish(boolean keepReminder) {
        Memo previous = memo;
        memo = null;
        releaseAudio();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        if (active == this) {
            active = null;
        }
        if (keepReminder && previous != null) {
            for (Memo current : new MemoStore(this).load()) {
                if (current.id == previous.id && !current.isDone()
                        && current.remindAt() == previous.remindAt()) {
                    Notifications.showReminder(this, current);
                    break;
                }
            }
        }
    }

    @Override
    public void onDestroy() {
        releaseAudio();
        if (active == this) {
            active = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
