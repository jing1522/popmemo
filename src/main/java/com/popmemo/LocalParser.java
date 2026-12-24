package com.popmemo;

import java.util.Calendar;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 本地认日子：能认出来的就不麻烦 AI。
 * 只认常见说法（今天/明天/周三/3月5日/下午3点半/每天/每周三/每月5号/30分钟后），
 * 认不出就保持调用方给的日子，不猜。
 */
final class LocalParser {

    private static final Pattern MINUTES = Pattern.compile("(\\d{1,3})\\s*(?:分钟|分)后");
    private static final Pattern HOUR_MIN = Pattern.compile("(\\d{1,2})\\s*个?\\s*小时\\s*(\\d{1,2})\\s*(?:分钟|分)?\\s*后");
    private static final Pattern HOURS = Pattern.compile("(\\d{1,2})\\s*个?\\s*(半)?\\s*小时(半)?后");
    private static final Pattern REPEAT_MONTH = Pattern.compile("每\\s*个?\\s*月\\s*(\\d{1,2})\\s*[日号]");
    private static final Pattern REPEAT_WEEK = Pattern.compile("每\\s*(?:周|星期|礼拜)\\s*([一二三四五六日天])");
    private static final Pattern WEEK = Pattern.compile("(下+)?\\s*(?:周|星期|礼拜)\\s*([一二三四五六日天])");
    private static final Pattern MONTH_DAY = Pattern.compile("(\\d{1,2})\\s*月\\s*(\\d{1,2})\\s*[日号]");
    private static final Pattern DAY_ONLY = Pattern.compile("(\\d{1,2})\\s*号");
    private static final Pattern TIME_COLON = Pattern.compile("(\\d{1,2})\\s*[:：]\\s*(\\d{1,2})");
    private static final Pattern TIME_DIAN = Pattern.compile("(\\d{1,2})\\s*点\\s*(半|(\\d{1,2})\\s*分?)?");

    private LocalParser() {
    }

    static void apply(Memo memo, String raw, long now) {
        if (raw == null || raw.isEmpty()) {
            return;
        }
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);

        // 相对时间最明确，先认。
        Matcher hmin = HOUR_MIN.matcher(raw);
        if (hmin.find()) {
            int mins = safeInt(hmin.group(1), 0) * 60 + safeInt(hmin.group(2), 0);
            setAbsolute(memo, now + mins * 60000L);
            return;
        }
        Matcher mm = MINUTES.matcher(raw);
        if (mm.find()) {
            long at = now + safeInt(mm.group(1), 0) * 60000L;
            setAbsolute(memo, at);
            return;
        }
        Matcher hh = HOURS.matcher(raw);
        if (hh.find()) {
            boolean half = hh.group(2) != null || hh.group(3) != null;
            int mins = safeInt(hh.group(1), 0) * 60 + (half ? 30 : 0);
            setAbsolute(memo, now + mins * 60000L);
            return;
        }

        // 重复先说，免得「每周三」又被当成一个普通周三。
        int repeat = 0;
        int targetDow = -1;
        int targetDay = 0;
        if (raw.contains("每天") || raw.contains("每日")) {
            repeat = 1;
        }
        Matcher rm = REPEAT_MONTH.matcher(raw);
        if (rm.find()) {
            repeat = 3;
            targetDay = safeInt(rm.group(1), 0);
        }
        Matcher rw = REPEAT_WEEK.matcher(raw);
        if (rw.find()) {
            repeat = 2;
            targetDow = weekDay(rw.group(1).charAt(0));
        }

        // 时间：下午 3 点、15:30、晚上八点（中文数字不认，交给 AI）。
        int hour = -1;
        int minute = 0;
        boolean hasTime = false;
        Matcher tc = TIME_COLON.matcher(raw);
        if (tc.find()) {
            hour = safeInt(tc.group(1), -1);
            minute = safeInt(tc.group(2), -1);
            hasTime = hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
        } else {
            Matcher td = TIME_DIAN.matcher(raw);
            if (td.find()) {
                hour = safeInt(td.group(1), -1);
                if ("半".equals(td.group(2))) {
                    minute = 30;
                } else if (td.group(3) != null) {
                    minute = safeInt(td.group(3), 0);
                } else {
                    minute = 0;
                }
                hasTime = hour >= 0 && hour <= 23 && minute >= 0 && minute <= 59;
            }
        }
        if (hasTime) {
            hour = adjustHour(raw, hour);
        } else if (raw.contains("今晚") || raw.contains("明晚")) {
            hour = 20;
            minute = 0;
            hasTime = true;
        } else if (raw.contains("今早") || raw.contains("明早")) {
            hour = 8;
            minute = 0;
            hasTime = true;
        } else if (raw.contains("中午")) {
            hour = 12;
            minute = 0;
            hasTime = true;
        }

        boolean hasDate = false;
        if (repeat == 0) {
            int addDays = -1;
            if (raw.contains("大后天")) {
                addDays = 3;
            } else if (raw.contains("后天")) {
                addDays = 2;
            } else if (raw.contains("明天") || raw.contains("明日")
                    || raw.contains("明早") || raw.contains("明晚")) {
                addDays = 1;
            } else if (raw.contains("今天") || raw.contains("今日")
                    || raw.contains("今早") || raw.contains("今晚")) {
                addDays = 0;
            }
            if (addDays >= 0) {
                cal.add(Calendar.DAY_OF_MONTH, addDays);
                hasDate = true;
            }

            Matcher wm = WEEK.matcher(raw);
            if (wm.find()) {
                int target = weekDay(wm.group(2).charAt(0));
                int delta = (target - cal.get(Calendar.DAY_OF_WEEK) + 7) % 7;
                boolean nextWeek = wm.group(1) != null && !wm.group(1).isEmpty();
                if (nextWeek) {
                    delta += 7;
                } else if (delta == 0 && hasTime && atMinute(now, hour, minute) <= now) {
                    delta = 7;
                }
                cal.add(Calendar.DAY_OF_MONTH, delta);
                hasDate = true;
            }

            if (!hasDate) {
                Matcher md = MONTH_DAY.matcher(raw);
                if (md.find()) {
                    int month = safeInt(md.group(1), 0);
                    int day = safeInt(md.group(2), 0);
                    long at = nextMonthDay(now, month, day);
                    if (at > 0) {
                        cal.setTimeInMillis(at);
                        hasDate = true;
                    }
                }
                if (!hasDate) {
                    Matcher dd = DAY_ONLY.matcher(raw);
                    if (dd.find()) {
                        int day = safeInt(dd.group(1), 0);
                        long at = nextDayOfMonth(now, day);
                        if (at > 0) {
                            cal.setTimeInMillis(at);
                            hasDate = true;
                        }
                    }
                }
            }
        }

        // 用重复规则直接算下一次的日子，避免「每周三」落到今天已过的时间。
        if (repeat == 2 && targetDow > 0) {
            int delta = (targetDow - nowCalDay(now) + 7) % 7;
            if (delta == 0 && hasTime && atMinute(now, hour, minute) <= now) {
                delta = 7;
            }
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(now);
            c.add(Calendar.DAY_OF_MONTH, delta);
            cal = c;
            hasDate = true;
        } else if (repeat == 3 && targetDay > 0) {
            long at = nextMonthlyDay(now, targetDay);
            if (at > 0) {
                Calendar c = Calendar.getInstance();
                c.setTimeInMillis(at);
                cal = c;
                hasDate = true;
            }
        } else if (repeat == 1) {
            hasDate = true;
        }

        if (hasDate) {
            memo.dueAt = Memo.startOfDay(cal.getTimeInMillis());
        } else if (hasTime) {
            long today = Memo.startOfDay(now);
            if (today + (hour * 60 + minute) * 60000L <= now) {
                memo.dueAt = today + 86400000L;
            } else {
                memo.dueAt = today;
            }
        }
        if (hasTime) {
            memo.dueTime = hour * 60 + minute;
        }
        memo.repeat = repeat;
        // 只认出了日子没认时间：按截止任务默认，当天 08:00 到期并提前一晚提醒。
        if (hasDate && !hasTime) {
            memo.applyDeadlineDefaults(now);
        }
        // 重复任务如果今天这个点已经过了，直接把日子落到下一次，别一建出来就是红卡。
        if (repeat > 0 && memo.timed() && memo.remindAt() <= now) {
            long next = memo.nextOccurrenceAfter(now);
            if (next > 0) {
                memo.dueAt = Memo.startOfDay(next);
            }
        }
    }

    private static void setAbsolute(Memo memo, long at) {
        memo.dueAt = Memo.startOfDay(at);
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        memo.dueTime = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        memo.repeat = 0;
    }

    /** 下一个「某月某日」的零点；今年已过就顺延，2 月 30 日这种不存在的日子返回 0。 */
    private static long nextMonthDay(long now, int month, int day) {
        if (month < 1 || month > 12 || day < 1 || day > 31) {
            return 0;
        }
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        int year = c.get(Calendar.YEAR);
        long today = Memo.startOfDay(now);
        for (int i = 0; i < 8; i++) {
            Calendar picked = fixedDate(year + i, month, day);
            if (picked == null) {
                continue; // 2 月 29 日要等下一个闰年
            }
            if (picked.getTimeInMillis() >= today) {
                return picked.getTimeInMillis();
            }
        }
        return 0;
    }

    /** 下一个「N 号」的零点：这个月没有这一天或已经过了，就往后找有这一天的月份。 */
    private static long nextDayOfMonth(long now, int day) {
        if (day < 1 || day > 31) {
            return 0;
        }
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        int year = c.get(Calendar.YEAR);
        int month = c.get(Calendar.MONTH) + 1;
        long today = Memo.startOfDay(now);
        for (int i = 0; i <= 12; i++) {
            int m = month - 1 + i;
            int y = year + m / 12;
            m = m % 12 + 1;
            Calendar picked = fixedDate(y, m, day);
            if (picked != null && picked.getTimeInMillis() >= today) {
                return picked.getTimeInMillis();
            }
        }
        return 0;
    }

    /** 「每月 N 号」的下一次：本月已过就下个月；哪个月没有这一天就落到那个月最后一天。 */
    private static long nextMonthlyDay(long now, int day) {
        if (day < 1 || day > 31) {
            return 0;
        }
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        int year = c.get(Calendar.YEAR);
        int month = c.get(Calendar.MONTH) + 1;
        long today = Memo.startOfDay(now);
        for (int i = 0; i <= 12; i++) {
            int m = month - 1 + i;
            int y = year + m / 12;
            m = m % 12 + 1;
            Calendar first = Calendar.getInstance();
            first.clear();
            first.set(y, m - 1, 1, 0, 0, 0);
            int d = Math.min(day, first.getActualMaximum(Calendar.DAY_OF_MONTH));
            Calendar picked = fixedDate(y, m, d);
            if (picked.getTimeInMillis() >= today) {
                return picked.getTimeInMillis();
            }
        }
        return 0;
    }

    /** 构造某年某月某日零点；那天不存在返回 null，不靠 Calendar 的宽松进位。 */
    private static Calendar fixedDate(int year, int month, int day) {
        if (month < 1 || month > 12 || day < 1) {
            return null;
        }
        Calendar c = Calendar.getInstance();
        c.clear();
        c.set(year, month - 1, 1, 0, 0, 0);
        if (day > c.getActualMaximum(Calendar.DAY_OF_MONTH)) {
            return null;
        }
        c.set(Calendar.DAY_OF_MONTH, day);
        return c;
    }

    private static int adjustHour(String raw, int hour) {
        boolean pm = raw.contains("下午") || raw.contains("晚上") || raw.contains("傍晚");
        if (pm && hour < 12) {
            return hour + 12;
        }
        if (raw.contains("中午") && hour < 11) {
            return hour + 12;
        }
        if (raw.contains("凌晨") && hour == 12) {
            return 0;
        }
        if ((raw.contains("早上") || raw.contains("上午")) && hour == 12) {
            return 0;
        }
        return hour;
    }

    private static int weekDay(char c) {
        switch (c) {
            case '一':
                return Calendar.MONDAY;
            case '二':
                return Calendar.TUESDAY;
            case '三':
                return Calendar.WEDNESDAY;
            case '四':
                return Calendar.THURSDAY;
            case '五':
                return Calendar.FRIDAY;
            case '六':
                return Calendar.SATURDAY;
            case '日':
            case '天':
                return Calendar.SUNDAY;
            default:
                return -1;
        }
    }

    private static int nowCalDay(long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        return c.get(Calendar.DAY_OF_WEEK);
    }

    private static long atMinute(long day, int hour, int minute) {
        if (hour < 0) {
            return 0;
        }
        return Memo.startOfDay(day) + (hour * 60 + minute) * 60000L;
    }

    private static int safeInt(String s, int fallback) {
        try {
            return Integer.parseInt(s);
        } catch (Exception e) {
            return fallback;
        }
    }
}
