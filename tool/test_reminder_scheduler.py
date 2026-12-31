"""Offline JVM regression for real ReminderScheduler, Memo and ReminderReceiver.

Run with the local Python interpreter; only JDK 17 is required. Minimal Android,
store, notification and ring-service fixtures are generated under _tmp/. JSON
methods deliberately fail if invoked: this suite tests scheduling, not JSON or
Android audio/foreground-service behavior. No production source is rewritten.
"""

import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile


ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "_tmp" / "reminder-scheduler-jvm"
JDK = Path(os.environ.get("POPMEMO_TEST_JDK", r"C:\Program Files\Java\jdk-17"))
PRODUCTION = [ROOT / "src/main/java/com/popmemo" / (name + ".java")
              for name in ("ReminderScheduler", "Memo", "ReminderReceiver")]

FIXTURES = {
    "android/os/Build.java": r'''
package android.os;
public class Build { public static class VERSION { public static int SDK_INT = 35; } }
''',
    "android/content/Intent.java": r'''
package android.content;
import java.util.HashMap;
import java.util.Map;
public class Intent {
    public final Class<?> target;
    private String action;
    private final Map<String, Object> extras = new HashMap<>();
    public Intent(Context context, Class<?> target) { this.target = target; }
    public Intent(Intent other) {
        target = other.target; action = other.action; extras.putAll(other.extras);
    }
    public Intent setAction(String value) { action = value; return this; }
    public String getAction() { return action; }
    public Intent putExtra(String key, long value) { extras.put(key, value); return this; }
    public Intent putExtra(String key, boolean value) { extras.put(key, value); return this; }
    public long getLongExtra(String key, long fallback) {
        return extras.containsKey(key) ? (Long) extras.get(key) : fallback;
    }
    public boolean getBooleanExtra(String key, boolean fallback) {
        return extras.containsKey(key) ? (Boolean) extras.get(key) : fallback;
    }
}
''',
    "android/content/BroadcastReceiver.java": r'''
package android.content;
public abstract class BroadcastReceiver {
    public abstract void onReceive(Context context, Intent intent);
}
''',
    "android/content/Context.java": r'''
package android.content;
import android.app.AlarmManager;
import android.app.PendingIntent;
import com.popmemo.Memo;
import java.util.*;
public class Context {
    public static final String ALARM_SERVICE = "alarm";
    public final List<String> events = new ArrayList<>();
    public final List<Memo> rows = new ArrayList<>();
    public final Map<String, PendingIntent> intents = new HashMap<>();
    public final AlarmManager alarms = new AlarmManager(this);
    public Object getSystemService(String name) {
        if (!ALARM_SERVICE.equals(name)) throw new AssertionError("Unexpected service: " + name);
        return alarms;
    }
    public <T> T getSystemService(Class<T> type) {
        if (type != AlarmManager.class) throw new AssertionError("Unexpected service type");
        return type.cast(alarms);
    }
}
''',
    "android/app/PendingIntent.java": r'''
package android.app;
import android.content.*;
public class PendingIntent {
    public static final int FLAG_UPDATE_CURRENT = 0x08000000;
    public static final int FLAG_IMMUTABLE = 0x04000000;
    public Intent intent;
    private PendingIntent(Intent intent) { this.intent = new Intent(intent); }
    public static PendingIntent getBroadcast(Context context, int request, Intent intent, int flags) {
        // Extras do not participate in PendingIntent identity.
        String key = request + ":" + intent.target.getName() + ":" + intent.getAction();
        PendingIntent pi = context.intents.get(key);
        if (pi == null) {
            pi = new PendingIntent(intent); context.intents.put(key, pi);
        } else if ((flags & FLAG_UPDATE_CURRENT) != 0) {
            pi.intent = new Intent(intent);
        }
        return pi;
    }
    public void send(Context context) {
        try {
            BroadcastReceiver receiver = (BroadcastReceiver) intent.target.getDeclaredConstructor().newInstance();
            receiver.onReceive(context, new Intent(intent));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }
}
''',
    "android/app/AlarmManager.java": r'''
package android.app;
import android.content.Context;
import java.util.*;
public class AlarmManager {
    public static final int RTC_WAKEUP = 0;
    public static class Alarm {
        public final long at;
        public final PendingIntent pi;
        public final boolean exact;
        Alarm(long at, PendingIntent pi, boolean exact) { this.at = at; this.pi = pi; this.exact = exact; }
    }
    private final Context context;
    public final Map<PendingIntent, Alarm> pending = new LinkedHashMap<>();
    public boolean exactAllowed = true;
    public boolean rejectExact;
    public AlarmManager(Context context) { this.context = context; }
    public boolean canScheduleExactAlarms() { return exactAllowed; }
    private void set(int type, long at, PendingIntent pi, boolean exact) {
        if (type != RTC_WAKEUP) throw new AssertionError("Wrong alarm clock type");
        pending.put(pi, new Alarm(at, pi, exact));
        context.events.add("set:" + pi.intent.getAction());
    }
    public void setExactAndAllowWhileIdle(int type, long at, PendingIntent pi) {
        if (rejectExact) throw new SecurityException("Exact permission revoked");
        set(type, at, pi, true);
    }
    public void setAndAllowWhileIdle(int type, long at, PendingIntent pi) { set(type, at, pi, false); }
    public void cancel(PendingIntent pi) {
        pending.remove(pi); context.events.add("cancel:" + pi.intent.getAction());
    }
}
''',
    "org/json/JSONException.java": r'''
package org.json;
public class JSONException extends Exception {}
''',
    "org/json/JSONObject.java": r'''
package org.json;
public class JSONObject {
    private RuntimeException unused() { return new UnsupportedOperationException("JSON not exercised"); }
    public Object opt(String key) { throw unused(); }
    public JSONObject put(String key, Object value) throws JSONException { throw unused(); }
    public long optLong(String key) { throw unused(); }
    public long optLong(String key, long fallback) { throw unused(); }
    public int optInt(String key, int fallback) { throw unused(); }
    public String optString(String key) { throw unused(); }
    public String optString(String key, String fallback) { throw unused(); }
    public boolean optBoolean(String key) { throw unused(); }
    public boolean optBoolean(String key, boolean fallback) { throw unused(); }
}
''',
    "com/popmemo/MemoStore.java": r'''
package com.popmemo;
import android.content.Context;
import java.util.*;
public class MemoStore {
    private final Context context;
    public MemoStore(Context context) { this.context = context; }
    private static Memo copy(Memo m) {
        Memo n = new Memo(m.id, m.text, m.muted, m.createdAt, m.lastSeenAt, m.doneAt,
                m.dueAt, m.tag, m.dueTime, m.repeat, m.notifiedAt);
        n.ring = m.ring; n.early = m.early; n.note = m.note;
        return n;
    }
    public List<Memo> load() {
        List<Memo> all = new ArrayList<>();
        for (Memo memo : context.rows) all.add(copy(memo));
        return all;
    }
    public void save(List<Memo> all) {
        List<Memo> detached = new ArrayList<>();
        for (Memo memo : all) detached.add(copy(memo));
        context.rows.clear(); context.rows.addAll(detached); context.events.add("save");
    }
    public static void notifyChanged() {}
}
''',
    "com/popmemo/Notifications.java": r'''
package com.popmemo;
import android.content.Context;
final class Notifications {
    static void showReminder(Context context, Memo memo) { context.events.add("notify:" + memo.id); }
    static void cancel(Context context, long id) { context.events.add("notification-cancel:" + id); }
}
''',
    "com/popmemo/AlarmRingService.java": r'''
package com.popmemo;
import android.content.Context;
final class AlarmRingService {
    static Context context;
    static long active;
    static void reset(Context value) { context = value; active = 0; }
    static void start(Context value, long id) {
        if (value != context) throw new AssertionError("Wrong ring context");
        // Count every attempt: do not hide duplicate scheduling with service-side deduplication.
        context.events.add("start:" + id); active = id;
    }
    static void stop(long id) {
        context.events.add("stop:" + id);
        if (active == id) active = 0;
    }
}
''',
    "com/popmemo/FloatingBall.java": r'''
package com.popmemo;
import android.content.Context;
final class FloatingBall {
    static void refreshCount(Context context) { context.events.add("refresh"); }
}
''',
    "com/popmemo/ReminderSchedulerJvmTest.java": r'''
package com.popmemo;
import android.app.*;
import android.content.*;
import java.util.*;

public class ReminderSchedulerJvmTest {
    private static int cases;
    private static int checks;
    private static final long MINUTE = 60000L;

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }
    private static void test(String name, Runnable body) {
        body.run(); cases++; System.out.println("PASS " + name);
    }
    private static Context setup(Memo memo) {
        Context c = new Context(); AlarmRingService.reset(c);
        new MemoStore(c).save(Collections.singletonList(memo)); c.events.clear(); return c;
    }
    private static Memo task(boolean ring) {
        long now = System.currentTimeMillis();
        long day = Memo.startOfDay(now);
        int minute = (int) ((now - day) / MINUTE);
        Memo memo = new Memo(101, "regression", false, now - 86400000L, 0, 0,
                day, "", minute, 0, 0);
        memo.ring = ring; return memo;
    }
    private static Memo stored(Context c) { return new MemoStore(c).load().get(0); }
    private static long count(Context c, String event) {
        return c.events.stream().filter(event::equals).count();
    }
    private static void broadcast(Context c, String action, long id) {
        new ReminderReceiver().onReceive(c, new Intent(c, ReminderReceiver.class)
                .setAction(action).putExtra(ReminderScheduler.EXTRA_ID, id));
    }
    private static AlarmManager.Alarm alarm(Context c, String action) {
        for (AlarmManager.Alarm item : c.alarms.pending.values()) {
            if (action.equals(item.pi.intent.getAction())) return item;
        }
        return null;
    }
    private static void deliver(Context c, AlarmManager.Alarm item) {
        check(item != null, "Missing pending alarm");
        c.alarms.pending.remove(item.pi); item.pi.send(c);
    }

    private static void formalAndLegacy() {
        test("formal_ring_and_duplicate_broadcast_idempotence", () -> {
            Memo m = task(true); Context c = setup(m);
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            long notified = stored(c).notifiedAt;
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            check(count(c, "start:101") == 1, "Formal duplicate started ring twice");
            check(count(c, "notify:101") == 1, "Formal duplicate notified twice");
            check(notified >= m.remindAt() && stored(c).notifiedAt == notified, "Dedup not persisted");
            check(AlarmRingService.active == m.id, "Expired schedule stopped newly started ring");
        });
        test("legacy_default_false_is_notification_only", () -> {
            Memo m = task(false); Context c = setup(m);
            check(!new Memo(1, "old", false, 1, 0, 0, 0).ring, "Constructor default changed");
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            check(count(c, "notify:101") == 1 && count(c, "start:101") == 0, "Legacy task rang");
        });
        for (boolean catchUp : new boolean[]{false, true}) {
            test("early_never_rings_" + (catchUp ? "catchup" : "broadcast"), () -> {
                Memo m = task(true); m.early = true; m.dueTime += 60;
                Context c = setup(m);
                check(m.earlyRemindAt() < System.currentTimeMillis()
                        && m.remindAt() > System.currentTimeMillis(), "Invalid early test time");
                if (catchUp) ReminderScheduler.catchUp(c);
                else broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
                check(count(c, "notify:101") == 1, "Early reminder missing");
                check(count(c, "start:101") == 0, "Early reminder rang");
                AlarmManager.Alarm next = alarm(c, ReminderScheduler.ACTION_FIRE);
                check(next != null && next.at == m.remindAt(), "Formal reminder not scheduled after early");
            });
        }
    }

    private static void competition() {
        for (boolean catchUpFirst : new boolean[]{true, false}) {
            test("catchup_competition_" + (catchUpFirst ? "catchup_first" : "broadcast_first"), () -> {
                Memo m = task(true); Context c = setup(m);
                if (catchUpFirst) ReminderScheduler.catchUp(c);
                broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
                ReminderScheduler.catchUp(c);
                broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
                check(count(c, "start:101") == 1, "Competition swallowed or duplicated ringing");
                check(count(c, "notify:101") == 1, "Competition duplicated notifications");
                check(stored(c).notifiedAt >= m.remindAt(), "Competition dedup not saved");
                check(AlarmRingService.active == m.id, "Competition stopped ringing");
            });
        }
        test("old_catchup_notification_only", () -> {
            Memo m = task(true); m.dueTime -= 5; Context c = setup(m);
            ReminderScheduler.catchUp(c);
            check(count(c, "notify:101") == 1 && count(c, "start:101") == 0,
                    "Old missed event should remain notification-only");
        });
    }

    private static void snooze() {
        test("schedule_all_preserves_single_task_snooze_and_ring_extra", () -> {
            Memo m = task(true); Context c = setup(m);
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            long before = System.currentTimeMillis();
            broadcast(c, ReminderReceiver.ACTION_RING_SNOOZE, m.id);
            AlarmManager.Alarm pending = alarm(c, ReminderScheduler.ACTION_SNOOZE_FIRE);
            check(pending != null && pending.at >= before + 10 * MINUTE
                    && pending.at <= System.currentTimeMillis() + 10 * MINUTE, "Wrong snooze time");
            check(AlarmRingService.active == 0, "Snooze did not stop current audio");
            ReminderScheduler.scheduleAll(c); ReminderScheduler.scheduleAll(c);
            check(alarm(c, ReminderScheduler.ACTION_SNOOZE_FIRE) == pending, "Rescheduling lost snooze");
            check(pending.pi.intent.getBooleanExtra(ReminderScheduler.EXTRA_RING, false), "Ring extra lost");
            deliver(c, pending); // Simulated alarm delivery, without sleeping ten minutes.
            check(count(c, "start:101") == 2 && AlarmRingService.active == m.id, "Snooze failed to ring");
        });
        test("ordinary_snooze_stays_notification_only", () -> {
            Memo m = task(true); Context c = setup(m);
            broadcast(c, ReminderReceiver.ACTION_SNOOZE, m.id);
            deliver(c, alarm(c, ReminderScheduler.ACTION_SNOOZE_FIRE));
            check(count(c, "notify:101") == 1 && count(c, "start:101") == 0, "Ordinary snooze rang");
        });
    }

    private static void completion() {
        for (int repeat : new int[]{1, 2, 3}) {
            test("repeat_" + repeat + "_done_cancels_snooze_stops_and_rearms_saved_memo", () -> {
                Memo m = task(true); m.repeat = repeat; Context c = setup(m);
                broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
                ReminderScheduler.snooze(c, m.id, true);
                check(alarm(c, ReminderScheduler.ACTION_SNOOZE_FIRE) != null, "Snooze setup failed");
                check(AlarmRingService.active == m.id, "Ring setup failed");
                long expectedNext = m.nextOccurrenceAfter(System.currentTimeMillis());
                c.events.clear();
                // Direct scheduler call verifies it stops audio without receiver-side assistance.
                ReminderScheduler.handleDone(c, m.id);
                Memo saved = stored(c);
                check(!saved.isDone() && saved.remindAt() == expectedNext && saved.notifiedAt == 0,
                        "Repeat not advanced and persisted correctly");
                check(alarm(c, ReminderScheduler.ACTION_SNOOZE_FIRE) == null, "Old snooze survived completion");
                check(AlarmRingService.active == 0 && count(c, "stop:101") >= 1, "Repeat audio not stopped");
                AlarmManager.Alarm next = alarm(c, ReminderScheduler.ACTION_FIRE);
                check(next != null && next.at == saved.remindAt(), "Rearmed wrong occurrence");
                check(c.events.indexOf("save") < c.events.indexOf("set:" + ReminderScheduler.ACTION_FIRE),
                        "Rearmed before saving rolled memo");
                check(c.events.indexOf("stop:101") < c.events.indexOf("set:" + ReminderScheduler.ACTION_FIRE),
                        "Stopped after rearming instead of before");
            });
        }
        test("one_off_done_cleans_all_alarms_and_audio", () -> {
            Memo m = task(true); Context c = setup(m);
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            ReminderScheduler.snooze(c, m.id, true);
            ReminderScheduler.handleDone(c, m.id);
            check(stored(c).isDone() && c.alarms.pending.isEmpty() && AlarmRingService.active == 0,
                    "One-off completion left work active");
            int events = c.events.size(); ReminderScheduler.handleDone(c, m.id);
            check(c.events.size() == events, "Repeated one-off done was not a no-op");
        });
        test("deleted_done_and_untimed_tasks_do_not_fire", () -> {
            Memo m = task(true); Context c = setup(m);
            broadcast(c, ReminderScheduler.ACTION_FIRE, 999);
            m.doneAt = System.currentTimeMillis(); new MemoStore(c).save(Collections.singletonList(m));
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            m.doneAt = 0; m.dueTime = -1; new MemoStore(c).save(Collections.singletonList(m));
            broadcast(c, ReminderScheduler.ACTION_FIRE, m.id);
            check(count(c, "start:101") == 0 && count(c, "notify:101") == 0, "Invalid task fired");
        });
    }

    private static void permissions() {
        for (boolean revoked : new boolean[]{false, true}) {
            test("exact_alarm_fallback_" + (revoked ? "security_exception" : "permission_denied"), () -> {
                Memo m = task(true); m.dueTime += 60; Context c = setup(m);
                c.alarms.exactAllowed = revoked; c.alarms.rejectExact = revoked;
                ReminderScheduler.scheduleNext(c, m);
                AlarmManager.Alarm pending = alarm(c, ReminderScheduler.ACTION_FIRE);
                check(pending != null && pending.at == m.remindAt() && !pending.exact,
                        "Exact permission fallback failed");
            });
        }
    }

    public static void main(String[] args) {
        // Keep local wall time near 08:00 so early reminders are inside the 12h
        // catch-up window and formal test events are far from midnight. The
        // real System.currentTimeMillis() and production source stay untouched.
        long now = System.currentTimeMillis();
        int utcMinutes = (int) ((now % 86400000L) / MINUTE);
        TimeZone.setDefault(new SimpleTimeZone((8 * 60 - utcMinutes) * 60000, "test-08h"));
        formalAndLegacy(); competition(); snooze(); completion(); permissions();
        System.out.println("ALL_CASES_PASSED cases=" + cases + " checks=" + checks);
    }
}
''',
}


def hashes():
    return {str(p.relative_to(ROOT)): hashlib.sha256(p.read_bytes()).hexdigest()
            for p in PRODUCTION}


def main():
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    OUT.mkdir(parents=True, exist_ok=True)
    report = {"sourceHashesBefore": hashes(), "cases": [], "commands": [],
              "limitations": "Fixtures do not test Android audio, FGS, OS delivery, JSON, or real concurrency."}
    status = 1
    # Fresh isolated sources/classes prevent old compiled fixture files masking failures.
    with tempfile.TemporaryDirectory(prefix="run-", dir=OUT) as temp:
        work = Path(temp)
        sources = []
        for name, source in FIXTURES.items():
            path = work / "src" / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(source, encoding="utf-8")
            sources.append(path)
        classes = work / "classes"
        classes.mkdir()
        with (OUT / "result.log").open("w", encoding="utf-8") as log:
            def emit(value):
                print(value, flush=True)
                log.write(value + "\n")
                log.flush()

            try:
                suffix = ".exe" if os.name == "nt" else ""
                commands = [
                    [JDK / "bin" / ("javac" + suffix), "-J-Dfile.encoding=UTF-8", "--release", "17",
                     "-encoding", "UTF-8", "-proc:none", "-sourcepath", work / "src", "-d", classes,
                     *sources, *PRODUCTION],
                    [JDK / "bin" / ("java" + suffix), "-Dfile.encoding=UTF-8", "-ea", "-cp", classes,
                     "com.popmemo.ReminderSchedulerJvmTest"],
                ]
                for command in commands:
                    command = [str(part) for part in command]
                    report["commands"].append(command)
                    emit("COMMAND " + subprocess.list2cmdline(command))
                    result = subprocess.run(command, cwd=ROOT, capture_output=True,
                                            encoding="utf-8", errors="replace", timeout=60)
                    emit(result.stdout.rstrip())
                    if result.stderr:
                        emit(result.stderr.rstrip())
                    emit("EXIT " + str(result.returncode))
                    report["cases"].extend(line for line in result.stdout.splitlines()
                                           if line.startswith("PASS "))
                    if result.returncode:
                        raise RuntimeError("JVM compile/regression command failed")
                if "ALL_CASES_PASSED" not in result.stdout:
                    raise AssertionError("Missing completion marker")
                status = 0
            except Exception as exc:
                report["error"] = repr(exc)
                emit("FAIL " + repr(exc))
            finally:
                report["sourceHashesAfter"] = hashes()
                report["productionUnchanged"] = report["sourceHashesBefore"] == report["sourceHashesAfter"]
                if not report["productionUnchanged"]:
                    status = 1
                    emit("FAIL production sources changed during regression")
                report["exitCode"] = status
                (OUT / "result.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
                emit("PRODUCTION_UNCHANGED " + str(report["productionUnchanged"]))
    print("Log: " + str(OUT / "result.log"))
    return status


if __name__ == "__main__":
    sys.exit(main())
