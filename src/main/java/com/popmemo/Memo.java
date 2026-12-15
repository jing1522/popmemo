package com.popmemo;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;

/** 一条备忘录。字段刻意保持少，方便存成 JSON。 */
public class Memo {

    public final long id;
    public String text;
    /** 顺手记的琐事：标了就只在列表里躺着，不弹。默认 false = 会弹。 */
    public boolean muted;
    public long createdAt;
    /** 上次出现在弹窗里的时间。越久没露面，下次越靠前。 */
    public long lastSeenAt;
    /** 办完的时间。0 表示还没办。 */
    public long doneAt;
    /** 截止日（那一天的零点）。0 表示没设。越近，露面优先级越高。 */
    public long dueAt;
    /** 小分类标签，比如「学习」。空串表示没分类。 */
    public String tag;
    /** 具体时间：从 0:00 起的分钟数。-1 表示只到日、不到点。 */
    public int dueTime;
    /** 0 = 不重复，1 = 每天，2 = 每周，3 = 每月。 */
    public int repeat;
    /** 上一次到点提醒真正发出去的时间，用来防重复和补漏。 */
    public long notifiedAt;

    public Memo(long id, String text, boolean muted, long createdAt, long lastSeenAt, long doneAt, long dueAt) {
        this(id, text, muted, createdAt, lastSeenAt, doneAt, dueAt, "");
    }

    public Memo(long id, String text, boolean muted, long createdAt, long lastSeenAt, long doneAt,
                long dueAt, String tag) {
        this(id, text, muted, createdAt, lastSeenAt, doneAt, dueAt, tag, -1, 0, 0L);
    }

    public Memo(long id, String text, boolean muted, long createdAt, long lastSeenAt, long doneAt,
                long dueAt, String tag, int dueTime, int repeat, long notifiedAt) {
        this.id = id;
        this.text = text;
        this.muted = muted;
        this.createdAt = createdAt;
        this.lastSeenAt = lastSeenAt;
        this.doneAt = doneAt;
        this.dueAt = dueAt;
        this.tag = tag == null ? "" : tag;
        this.dueTime = dueTime;
        this.repeat = repeat;
        this.notifiedAt = notifiedAt;
    }

    public boolean isDone() {
        return doneAt > 0;
    }

    public boolean timed() {
        return dueAt > 0 && dueTime >= 0;
    }

    public boolean repeating() {
        return repeat > 0;
    }

    /** 这一次的提醒时刻（毫秒）。没设具体时间返回 0。 */
    public long remindAt() {
        return timed() ? dueAt + dueTime * 60000L : 0L;
    }

    public static long startOfDay(long time) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(time);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    /** 本周一的零点。按周一算一周开头，不依赖系统 locale 的「一周从周几开始」。 */
    public static long weekStart(long time) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(startOfDay(time));
        int dow = c.get(Calendar.DAY_OF_WEEK); // 周日=1 … 周六=7
        c.add(Calendar.DAY_OF_MONTH, -((dow + 5) % 7));
        return c.getTimeInMillis();
    }

    /** 今天往后第几天（0 = 今天）的零点，用来快速设截止日。 */
    public static long dayOffset(int days) {
        return startOfDay(System.currentTimeMillis()) + days * 86400000L;
    }

    /** 还剩几天：0 = 今天到期，负数 = 已经过了。 */
    public int daysLeft(long now) {
        if (dueAt <= 0) {
            return Integer.MIN_VALUE;
        }
        return (int) Math.round((startOfDay(dueAt) - startOfDay(now)) / 86400000.0);
    }

    /** 列表和卡片上显示的那行小字。没设截止日返回 null。 */
    public String dueLabel(long now) {
        if (dueAt <= 0) {
            return null;
        }
        int days = daysLeft(now);
        String time = dueTime >= 0
                ? String.format(Locale.CHINA, " %02d:%02d", dueTime / 60, dueTime % 60) : "";
        if (days < 0) {
            return "过期 " + (-days) + " 天" + time;
        }
        if (days == 0) {
            return dueTime >= 0 ? "今天" + time : "今天到期";
        }
        if (days == 1) {
            return dueTime >= 0 ? "明天" + time : "明天到期";
        }
        if (days <= 7) {
            return dueTime >= 0 ? days + "天后" + time : days + "天后到期";
        }
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dueAt);
        return (c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日" + time;
    }

    public String repeatLabel() {
        if (repeat == 1) {
            return "每天";
        }
        if (repeat == 2) {
            return "每周";
        }
        if (repeat == 3) {
            return "每月";
        }
        return "";
    }

    /** 严格晚于 after 的下一次提醒时刻；不重复且已过返回 0。 */
    public long nextOccurrenceAfter(long after) {
        if (!timed()) {
            return 0;
        }
        long at = dueAt + dueTime * 60000L;
        if (repeat == 0) {
            return at > after ? at : 0;
        }
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(dueAt);
        int n = 0;
        while (at <= after && n < 600) {
            n++;
            base.setTimeInMillis(dueAt);
            if (repeat == 1) {
                base.add(Calendar.DAY_OF_MONTH, n);
            } else if (repeat == 2) {
                base.add(Calendar.DAY_OF_MONTH, 7 * n);
            } else {
                base.add(Calendar.MONTH, n);
            }
            at = base.getTimeInMillis() + dueTime * 60000L;
        }
        return at;
    }

    /** 不晚于 time 的最近一次提醒时刻，用来补发漏掉的提醒。 */
    public long latestOccurrenceAtOrBefore(long time) {
        if (!timed()) {
            return 0;
        }
        long at = dueAt + dueTime * 60000L;
        if (repeat == 0) {
            return at <= time ? at : 0;
        }
        Calendar base = Calendar.getInstance();
        base.setTimeInMillis(dueAt);
        long last = 0;
        int n = 0;
        while (at <= time && n < 600) {
            last = at;
            n++;
            base.setTimeInMillis(dueAt);
            if (repeat == 1) {
                base.add(Calendar.DAY_OF_MONTH, n);
            } else if (repeat == 2) {
                base.add(Calendar.DAY_OF_MONTH, 7 * n);
            } else {
                base.add(Calendar.MONTH, n);
            }
            at = base.getTimeInMillis() + dueTime * 60000L;
        }
        return last;
    }

    /** 重复的事办完后滚到下一次；没有下一次返回 false。after 传这次该完成的时刻。 */
    public boolean rollRepeatForward(long after) {
        if (repeat <= 0) {
            return false;
        }
        if (timed()) {
            long next = nextOccurrenceAfter(after);
            if (next <= 0) {
                return false;
            }
            dueAt = startOfDay(next);
            notifiedAt = 0;
            doneAt = 0;
            return true;
        }
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(dueAt > 0 ? dueAt : startOfDay(after));
        long floor = startOfDay(after);
        int n = 0;
        do {
            if (repeat == 1) {
                c.add(Calendar.DAY_OF_MONTH, 1);
            } else if (repeat == 2) {
                c.add(Calendar.DAY_OF_MONTH, 7);
            } else {
                c.add(Calendar.MONTH, 1);
            }
            dueAt = startOfDay(c.getTimeInMillis());
            n++;
        } while (dueAt < floor && n < 600);
        notifiedAt = 0;
        doneAt = 0;
        return true;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("text", text);
            o.put("muted", muted);
            o.put("createdAt", createdAt);
            o.put("lastSeenAt", lastSeenAt);
            o.put("doneAt", doneAt);
            o.put("dueAt", dueAt);
            o.put("tag", tag);
            o.put("dueTime", dueTime);
            o.put("repeat", repeat);
            o.put("notifiedAt", notifiedAt);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Memo fromJson(JSONObject o) {
        return new Memo(
                o.optLong("id"),
                o.optString("text"),
                o.optBoolean("muted"),
                o.optLong("createdAt"),
                o.optLong("lastSeenAt"),
                o.optLong("doneAt"),
                o.optLong("dueAt"),
                o.optString("tag"),
                o.optInt("dueTime", -1),
                o.optInt("repeat", 0),
                o.optLong("notifiedAt", 0L));
    }
}
