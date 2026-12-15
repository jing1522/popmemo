package com.popmemo;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

/** 开机后自己把服务拉起来，免得每次重启都要开一次 App。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        boolean clock = Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action);
        // 重启和改时间会清掉闹钟，全部重排一遍；开机顺手补发 12 小时内漏掉的。
        ReminderScheduler.scheduleAll(context);
        if (boot || clock) {
            ReminderScheduler.catchUp(context);
        }
        if (!boot || !Settings.canDrawOverlays(context)) {
            return;
        }
        try {
            context.startForegroundService(new Intent(context, UnlockService.class));
        } catch (Exception ignored) {
            // 新版安卓可能不让开机直接起前台服务，那就等用户打开 App。
        }
    }
}
