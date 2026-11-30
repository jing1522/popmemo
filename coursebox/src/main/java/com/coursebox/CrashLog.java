package com.coursebox;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** 自用工具没有崩溃上报：把异常写进 filesDir/crash.txt，出事了自己翻。 */
public class CrashLog {

    private static boolean installed;

    public static void install(Context ctx) {
        if (installed) return;
        installed = true;
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        final File file = new File(ctx.getApplicationContext().getFilesDir(), "crash.txt");
        Thread.setDefaultUncaughtExceptionHandler((t, e) -> {
            try {
                FileWriter w = new FileWriter(file, true);
                w.write("\n==== " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
                        .format(new Date()) + " ====\n");
                e.printStackTrace(new PrintWriter(w));
                w.close();
            } catch (Exception ignored) {
            }
            if (prev != null) prev.uncaughtException(t, e);
        });
    }
}
