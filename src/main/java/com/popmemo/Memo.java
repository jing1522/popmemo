package com.popmemo;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.Locale;

/** 一条备忘录。字段刻意保持少，方便存成 JSON。 */
public class Memo {

    /** 只定了日子的截止任务：默认当天 08:00 到期。 */
    public static final int DEADLINE_TIME = 8 * 60;
    /** 详情/备注最多留这么多字。 */
    public static final int NOTE_MAX = 2000;
    /** 提前提醒放在前一天 23:00，距当天零点 1 小时。 */
    private static final long EARLY_BEFORE_MS = 60 * 60 * 1000L;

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
    /** 可选详情（考试范围、地点、想法等纯文本）；空串表示没有。 */
    public String note = "";
    /** 截止任务（只定了日子）的默认：到期前一天 23:00 先提前提醒一次。 */
    public boolean early;
    /** 正式到点时播放系统闹铃；旧数据缺省为 false。 */
    public boolean ring = false;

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

    public boolean hasNote() {
        return note != null && !note.trim().isEmpty();
    }

    /** 去掉首尾空白、统一换行并限长，界面和 AI 写入前都走这里。 */
    public static String sanitizeNote(String raw) {
        return sanitizeNote(raw, NOTE_MAX);
    }

    public static String sanitizeNote(String raw, int max) {
        if (raw == null) {
            return "";
        }
        String value = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        if (value.length() > max) {
            value = value.substring(0, max).trim();
        }
        return value;
    }

    /** 详情压成一行（换行当空格），给列表预览/通知/AI 上下文用。 */
    public String noteFlat() {
        if (note == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        boolean lastSpace = false;
        for (int i = 0; i < note.length(); i++) {
            char ch = note.charAt(i);
            boolean space = Character.isWhitespace(ch);
            if (space) {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                    lastSpace = true;
                }
            } else {
                sb.append(ch);
                lastSpace = false;
            }
        }
        return sb.toString().trim();
    }

    public String notePreview(int max) {
        String flat = noteFlat();
        if (flat.length() <= max) {
            return flat;
        }
        return flat.substring(0, max) + "…";
    }

    /** 只设了日子的截止任务：默认当天 08:00 到期，前一天 23:00 先提前提醒。 */
    public void applyDeadlineDefaults(long now) {
        if (dueAt <= 0 || dueTime >= 0 || repeat > 0) {
            return;
        }
        if (dueAt + DEADLINE_TIME * 60000L <= now) {
            return;
        }
        dueTime = DEADLINE_TIME;
        early = true;
    }

    /** 提前提醒只对不重复的定时任务生效。 */
    public boolean earlyActive() {
        return early && repeat == 0 && timed();
    }

    /** 提前提醒的时刻（到期前一天 23:00）；没有就是 0。 */
    public long earlyRemindAt() {
        return earlyActive() ? dueAt - EARLY_BEFORE_MS : 0L;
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

    /** 不晚于 time 的最近一次提醒时刻（含提前提醒），用来触发和补发漏掉的提醒。 */
    public long latestReminderAtOrBefore(long time) {
        long latest = latestOccurrenceAtOrBefore(time);
        if (earlyActive()) {
            long earlyAt = earlyRemindAt();
            if (earlyAt <= time && earlyAt > latest) {
                latest = earlyAt;
            }
        }
        return latest;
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
            o.put("early", early);
            o.put("ring", ring);
            o.put("note", note == null ? "" : note);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Memo fromJson(JSONObject o) {
        Memo memo = new Memo(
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
        memo.early = o.optBoolean("early", false);
        memo.ring = Boolean.TRUE.equals(o.opt("ring"));
        memo.note = o.optString("note", "");
        return memo;
    }
}
