"""离线纯 JVM 回归：真实 Memo/StartReminder，Android 与未使用的 JSON 路径用 stub。

运行：python tool/test_start_reminder.py
输出：_tmp/start-reminder-jvm/result.log（不依赖 Android SDK、Gradle 或第三方包）。
"""

import os
from pathlib import Path
import shutil
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "_tmp" / "start-reminder-jvm"
STUBS = {
    "android/content/Context.java": r'''
package android.content;
import java.util.HashMap;
import java.util.Map;
public class Context {
    public static final int MODE_PRIVATE = 0;
    private final Map<String, SharedPreferences> stores = new HashMap<>();
    public SharedPreferences getSharedPreferences(String name, int mode) {
        return stores.computeIfAbsent(name, key -> new SharedPreferences());
    }
}
''',
    "android/content/SharedPreferences.java": r'''
package android.content;
import java.util.HashMap;
import java.util.Map;
public class SharedPreferences {
    private final Map<String, Object> values = new HashMap<>();
    public boolean getBoolean(String key, boolean fallback) {
        return (Boolean) values.getOrDefault(key, fallback);
    }
    public long getLong(String key, long fallback) {
        return (Long) values.getOrDefault(key, fallback);
    }
    public Editor edit() { return new Editor(); }
    public class Editor {
        private final Map<String, Object> pending = new HashMap<>();
        public Editor putBoolean(String key, boolean value) {
            pending.put(key, value); return this;
        }
        public Editor putLong(String key, long value) {
            pending.put(key, value); return this;
        }
        public void apply() { values.putAll(pending); }
    }
}
''',
    "org/json/JSONException.java": r'''
package org.json;
public class JSONException extends Exception {}
''',
    "org/json/JSONObject.java": r'''
package org.json;
// 测试不走序列化；若误走此路径，立即失败，避免 stub 掩盖问题。
public class JSONObject {
    public Object opt(String key) { throw new UnsupportedOperationException(); }
    public JSONObject put(String key, Object value) throws JSONException {
        throw new UnsupportedOperationException("JSON not exercised");
    }
    public long optLong(String key) { return optLong(key, 0); }
    public long optLong(String key, long fallback) { throw new UnsupportedOperationException(); }
    public int optInt(String key, int fallback) { throw new UnsupportedOperationException(); }
    public String optString(String key) { return optString(key, ""); }
    public String optString(String key, String fallback) { throw new UnsupportedOperationException(); }
    public boolean optBoolean(String key) { return optBoolean(key, false); }
    public boolean optBoolean(String key, boolean fallback) { throw new UnsupportedOperationException(); }
}
''',
    "com/popmemo/StartReminderJvmTest.java": r'''
package com.popmemo;
import android.content.Context;
import java.util.TimeZone;

public class StartReminderJvmTest {
    private static final long DAY = 86400000L;
    private static final long CREATED = Memo.startOfDay(1800000000000L);
    private static int checks;

    private static Memo task(long id, long days) {
        return new Memo(id, "课程作业", false, CREATED, 0L, 0L,
                CREATED + days * DAY, "");
    }

    private static void check(String name, boolean result) {
        if (!result) { throw new AssertionError(name); }
        checks++;
        System.out.println("PASS " + name);
    }

    private static void ageAndQualification() {
        Memo memo = task(1, 7);
        check("24h: before boundary", !StartReminder.isDue(memo, CREATED + DAY - 1));
        check("24h: exact boundary", StartReminder.isDue(memo, CREATED + DAY));
        check("24h: future creation", !StartReminder.isDue(memo, CREATED - 1));
        check("7d: exact qualification", StartReminder.isLongTask(memo));
        memo.dueAt--;
        check("7d: one millisecond short", !StartReminder.isLongTask(memo));
        memo.dueAt++;
        memo.createdAt += 8 * 60 * 60000L;
        memo.dueTime = 8 * 60;
        check("7d: real Memo timed deadline", StartReminder.isLongTask(memo));
        memo.createdAt++;
        check("7d: timed deadline short", !StartReminder.isLongTask(memo));
        memo = task(2, 6);
        check("7d: short task never enters", !StartReminder.isDue(memo, CREATED + 2 * DAY));
        memo = task(3, 14);
        check("deadline: no need to wait until final week", StartReminder.isDue(memo, CREATED + DAY));
        check("deadline: stays eligible at 7d left", StartReminder.isDue(memo, CREATED + 7 * DAY));
        check("deadline: stays eligible at 1d left", StartReminder.isDue(memo, CREATED + 13 * DAY));
        check("deadline: stays eligible when due", StartReminder.isDue(memo, memo.dueAt));
        check("deadline: stays eligible when overdue", StartReminder.isDue(memo, memo.dueAt + DAY));
        memo.dueAt = 0;
        check("qualification: no deadline", !StartReminder.isLongTask(memo));
        memo = task(4, 14);
        memo.createdAt = 0;
        check("qualification: unknown creation", !StartReminder.isLongTask(memo));
        check("qualification: null memo", !StartReminder.isDue((Memo) null, CREATED));
    }

    private static void studyAndExit() {
        Memo memo = task(10, 14);
        memo.text = "买菜";
        check("study: unrelated task excluded", !StartReminder.isLongTask(memo));
        memo.tag = "学习";
        check("study: learning tag included", StartReminder.isLongTask(memo));
        memo.tag = null;
        for (String word : new String[]{"作业", "报告", "论文", "复习", "考试"}) {
            memo.text = "准备" + word;
            check("study: keyword " + word, StartReminder.isLongTask(memo));
        }
        memo.text = null;
        check("study: null text and tag", !StartReminder.isLongTask(memo));
        memo = task(11, 14);
        memo.note = "已开始，已完成，学习偏好：喜欢复习";
        Context context = new Context();
        long now = CREATED + DAY;
        check("state: note is not started", StartReminder.isDue(context, memo, now));
        memo.muted = true;
        check("muted: pure exit", !StartReminder.isDue(memo, now));
        check("muted: prefs exit", !StartReminder.isDue(context, memo, now));
        memo.muted = false;
        memo.doneAt = now;
        check("done: pure exit", !StartReminder.isDue(memo, now));
        check("done: prefs exit", !StartReminder.isDue(context, memo, now));
        memo.doneAt = 0;
        check("done: undo returns candidate", StartReminder.isDue(context, memo, now));
    }

    private static void startedAndCooldown() {
        Context context = new Context();
        Memo memo = task(20, 14);
        Memo other = task(21, 14);
        long shown = CREATED + DAY;
        check("state: fresh unstarted", !StartReminder.isStarted(context, memo.id));
        check("state: fresh candidate", StartReminder.isDue(context, memo, shown));
        check("state: query does not write seen", StartReminder.lastSeen(context, memo.id) == 0);
        StartReminder.markSeen(context, memo.id, shown);
        check("72h: same instant blocked", !StartReminder.isDue(context, memo, shown));
        check("72h: tomorrow blocked", !StartReminder.isDue(context, memo, shown + DAY));
        check("72h: just before boundary blocked", !StartReminder.isDue(context, memo, shown + 3 * DAY - 1));
        check("72h: exact boundary allowed", StartReminder.isDue(context, memo, shown + 3 * DAY));
        check("72h: clock rollback blocked", !StartReminder.isDue(context, memo, shown - 1));
        check("72h: other id unaffected", StartReminder.isDue(context, other, shown));
        StartReminder.markSeen(context, memo.id, shown - 1);
        check("72h: old callback cannot roll back seen", StartReminder.lastSeen(context, memo.id) == shown);
        check("seen: not started", !StartReminder.isStarted(context, memo.id));
        check("seen: not completed", !memo.isDone());
        StartReminder.markStarted(context, memo.id);
        check("start: two-argument overload", StartReminder.isStarted(context, memo.id));
        check("start: excludes candidate", !StartReminder.isDue(context, memo, shown + 10 * DAY));
        check("start: independent of pure rule", StartReminder.isDue(memo, shown + 10 * DAY));
        check("start: other id unaffected", !StartReminder.isStarted(context, other.id));
        StartReminder.markStarted(context, memo.id, false);
        check("reset: clears started", !StartReminder.isStarted(context, memo.id));
        check("reset: retains seen", StartReminder.lastSeen(context, memo.id) == shown);
        check("reset: cannot bypass cooldown", !StartReminder.isDue(context, memo, shown + DAY));
        check("reset: returns after cooldown", StartReminder.isDue(context, memo, shown + 3 * DAY));
        StartReminder.markStarted(context, memo.id, true);
        StartReminder.markStarted(context, memo.id, true);
        check("start: boolean overload idempotent", StartReminder.isStarted(context, memo.id));
        check("start: does not complete memo", !memo.isDone());
        check("start: popmemo prefs untouched", !context.getSharedPreferences("popmemo", 0)
                .getBoolean("started_" + memo.id, false));
        StartReminder.markStarted(context, memo.id, false);
        StartReminder.markSeen(context, memo.id, shown + 3 * DAY);
        check("72h: second display restarts interval", !StartReminder.isDue(context, memo, shown + 4 * DAY));
        check("72h: next interval boundary allowed", StartReminder.isDue(context, memo, shown + 6 * DAY));
    }

    public static void main(String[] args) {
        System.setOut(new java.io.PrintStream(System.out, true, java.nio.charset.StandardCharsets.UTF_8));
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));
        ageAndQualification();
        studyAndExit();
        startedAndCooldown();
        System.out.println("PASS: " + checks + " checks; real Memo + StartReminder; JSON not exercised");
    }
}
''',
}


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    OUT.mkdir(parents=True, exist_ok=True)
    java_home = Path(os.environ.get("JAVA_HOME", r"C:\Program Files\Java\jdk-17"))
    javac = shutil.which("javac") or str(java_home / "bin" / "javac.exe")
    java = str(Path(javac).with_name("java.exe" if os.name == "nt" else "java"))
    sources = []
    for name, source in STUBS.items():
        path = OUT / "src" / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(source, encoding="utf-8")
        sources.append(str(path))
    for name in ("Memo.java", "StartReminder.java"):
        sources.append(str(ROOT / "src" / "main" / "java" / "com" / "popmemo" / name))
    commands = [
        [javac, "-J-Dfile.encoding=UTF-8", "-encoding", "UTF-8", "-proc:none", "-d", str(OUT / "classes"), *sources],
        [java, "-Dfile.encoding=UTF-8", "-cp", str(OUT / "classes"), "com.popmemo.StartReminderJvmTest"],
    ]
    with (OUT / "result.log").open("w", encoding="utf-8") as log:
        for command in commands:
            log.write("COMMAND: " + subprocess.list2cmdline(command) + "\n")
            result = subprocess.run(command, cwd=ROOT, capture_output=True, encoding="utf-8", errors="replace")
            log.write(result.stdout + result.stderr)
            log.write(f"EXIT: {result.returncode}\n")
            log.flush()
            print(result.stdout + result.stderr, end="")
            if result.returncode:
                return result.returncode
    print(f"Log: {OUT / 'result.log'}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
