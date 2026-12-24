package com.popmemo;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 浮窗里那个「问 AI」：答课表/安排，或把一句话拆成带日期的提醒。
 * 课表时间由本地先算好，AI 只负责组织答案，防止它把 8:00 说成 9:00。
 */
final class AiAssistant {

    interface Callback {
        void done(Result result);
    }

    interface TitleCallback {
        void done(String title);
    }

    static class Item {
        String text;
        String date;
        String time;
        String repeat;
        String tag;
        String note;
    }

    static class Alarm {
        int hour;
        int minute;
        String label = "";
    }

    static class Result {
        String answer = "";
        String error;
        final List<Item> items = new ArrayList<>();
        final List<Alarm> alarms = new ArrayList<>();
    }

    static class Created {
        final List<Memo> memos = new ArrayList<>();
        int skipped;
    }

    private static final String[] TAGS = {"学习", "生活", "娱乐", "工作"};

    private AiAssistant() {
    }

    static void ask(Context context, String question, Callback callback) {
        request(context, question, true, callback);
    }

    static void digest(Context context, String question, Callback callback) {
        request(context, question, false, callback);
    }

    /** 只给「灵感」暂存用：用 AI 起一个短标题，失败或无 key 返回 null。 */
    static void summarizeTitle(Context context, String text, TitleCallback callback) {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        SharedPreferences prefs = app.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        final String key = prefs.getString("deepseek_key", "").trim();
        final String body = text == null ? "" : text.trim();
        if (key.isEmpty() || body.isEmpty()) {
            main.post(() -> callback.done(null));
            return;
        }
        new Thread(() -> {
            String title = trySummarizeTitle(key, body);
            main.post(() -> callback.done(title));
        }).start();
    }

    private static String trySummarizeTitle(String key, String text) {
        HttpURLConnection conn = null;
        try {
            String snippet = text;
            if (snippet.length() > 1200) {
                snippet = snippet.substring(0, 1200);
            }
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "system").put("content",
                    "你是 PopMemo 的标题助手。给下面这段随手记起一个简短的中文标题，"
                            + "不超过 12 个字，不加引号、序号或解释，只输出标题本身。"));
            messages.put(new JSONObject().put("role", "user").put("content", snippet));
            JSONObject body = new JSONObject();
            body.put("model", "deepseek-flash");
            body.put("messages", messages);
            body.put("temperature", 0.3);
            body.put("max_tokens", 30);
            body.put("thinking", new JSONObject().put("type", "disabled"));

            conn = (HttpURLConnection) new URL("https://api.deepseek.com/chat/completions")
                    .openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            InputStream stream = code == 200 ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder raw = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        raw.append(line);
                    }
                }
            }
            if (code != 200) {
                return null;
            }
            String title = new JSONObject(raw.toString())
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim();
            title = title.replaceAll("^[\"'“”‘’《》【】\\s]+|[\"'“”‘’《》【】\\s]+$", "");
            title = title.replaceAll("\\s+", " ").trim();
            if (title.isEmpty()) {
                return null;
            }
            if (title.length() > 16) {
                title = title.substring(0, 16);
            }
            return title;
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static void request(Context context, String question, boolean allowCreate, Callback callback) {
        final Context app = context.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        SharedPreferences prefs = app.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        final String key = prefs.getString("deepseek_key", "").trim();
        if (key.isEmpty()) {
            Result result = new Result();
            result.error = "no_key";
            main.post(() -> callback.done(result));
            return;
        }
        new Thread(() -> {
            Result result = tryRequest(app, key, question, allowCreate);
            main.post(() -> callback.done(result));
        }).start();
    }

    private static Result tryRequest(Context context, String key, String question, boolean allowCreate) {
        Result result = new Result();
        HttpURLConnection conn = null;
        try {
            String system = buildSystem(context, allowCreate);
            String user = buildContext(context) + "\n用户说：" + question;

            JSONObject body = new JSONObject();
            body.put("model", "deepseek-flash");
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "system").put("content", system));
            messages.put(new JSONObject().put("role", "user").put("content", user));
            body.put("messages", messages);
            body.put("temperature", 0.2);
            body.put("max_tokens", 700);
            body.put("thinking", new JSONObject().put("type", "disabled"));
            body.put("response_format", new JSONObject().put("type", "json_object"));

            conn = (HttpURLConnection) new URL("https://api.deepseek.com/chat/completions")
                    .openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }

            int code = conn.getResponseCode();
            InputStream stream = code == 200 ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder raw = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        raw.append(line);
                    }
                }
            }
            if (code != 200) {
                result.error = "network";
                return result;
            }

            String content = new JSONObject(raw.toString())
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim();
            if (content.startsWith("```")) {
                int first = content.indexOf('\n');
                int last = content.lastIndexOf("```");
                if (first > 0 && last > first) {
                    content = content.substring(first + 1, last).trim();
                }
            }

            JSONObject root = new JSONObject(content);
            result.answer = root.optString("answer", "").trim();
            if (allowCreate) {
                JSONArray items = root.optJSONArray("items");
                if (items != null) {
                    for (int i = 0; i < items.length() && result.items.size() < 5; i++) {
                        JSONObject o = items.optJSONObject(i);
                        if (o == null) {
                            continue;
                        }
                        String text = o.optString("text", "").trim();
                        if (text.isEmpty()) {
                            continue;
                        }
                        if (text.length() > 120) {
                            text = text.substring(0, 120);
                        }
                        Item item = new Item();
                        item.text = text;
                        item.date = validDate(o.optString("date", ""));
                        item.time = validTime(o.optString("time", ""));
                        item.repeat = validRepeat(o.optString("repeat", "none"));
                        item.tag = validTag(o.optString("tag", ""));
                        item.note = validNote(o.optString("note", ""));
                        result.items.add(item);
                    }
                }
                JSONArray alarms = root.optJSONArray("alarms");
                if (alarms != null) {
                    for (int i = 0; i < alarms.length() && result.alarms.size() < 3; i++) {
                        JSONObject o = alarms.optJSONObject(i);
                        if (o == null) {
                            continue;
                        }
                        int hour = o.optInt("hour", -1);
                        int minute = o.optInt("minute", -1);
                        if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                            continue;
                        }
                        String label = o.optString("label", "").trim();
                        if (label.length() > 20) {
                            label = label.substring(0, 20);
                        }
                        Alarm alarm = new Alarm();
                        alarm.hour = hour;
                        alarm.minute = minute;
                        alarm.label = label;
                        result.alarms.add(alarm);
                    }
                }
            }
            if (result.answer.isEmpty() && result.items.isEmpty() && result.alarms.isEmpty()) {
                result.error = "parse";
            }
        } catch (Exception e) {
            result.error = "network";
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        return result;
    }

    private static String buildSystem(Context context, boolean allowCreate) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是 PopMemo（一个安卓待办+课表小工具）的助理。")
                .append("只根据下面给你的数据回答，不知道就说不知道，不要编。")
                .append("课表只有有课/没课的时间段，没有课名，不许编课名。")
                .append("answer 用中文，直接给结论，不超过 60 字。");
        if (allowCreate) {
            sb.append("用户提到将来要做的事，就替他建提醒，一件一条，最多 5 条。")
                    .append("date 用 YYYY-MM-DD；没提日期就 null（null 表示今天）。")
                    .append("time 用 HH:mm 24 小时制；没提时间就 null（只定了日子的截止任务会默认当天 08:00 提醒，并在前一天 23:00 提前提醒一次）。")
                    .append("repeat 取 none/daily/weekly/monthly；tag 取 学习/生活/娱乐/工作 或空串。")
                    .append("用户说了事项的细节（考试范围、地点、要带的东西、提交要求、自己的想法等），把细节原样写进 note（纯文本，不超过 200 字，可换行；没有就空串），text 只写做什么。")
                    .append("用户明确要定闹钟、叫你起床或叫醒时，在 alarms 里给出闹钟：hour 0-23 的整数、minute 0-59 的整数、label 简短（比如起床、吃药），最多 3 个；")
                    .append("这件事不要写进 items。")
                    .append("时间已经过去或说不清，就不要建，在 answer 里反问。");
        } else {
            sb.append("不要创建任何事项，只输出总结。");
        }
        String memory = AiMemory.promptSection(context);
        if (!memory.isEmpty()) {
            sb.append("\n\n").append(memory);
        }
        sb.append("严格输出 JSON（json_object）：{\"answer\":\"...\",\"items\":[{\"text\":\"...\",\"date\":\"...\",\"time\":\"...\",\"repeat\":\"none\",\"tag\":\"...\",\"note\":\"...\"}],\"alarms\":[{\"hour\":7,\"minute\":0,\"label\":\"起床\"}]}。");
        if (!allowCreate) {
            sb.append("items 和 alarms 必须是空数组。");
        }
        return sb.toString();
    }

    private static String buildContext(Context context) {
        StringBuilder sb = new StringBuilder();
        long now = System.currentTimeMillis();
        Calendar cal = Calendar.getInstance();
        sb.append("现在：")
                .append(new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(now)))
                .append(" ")
                .append(week(cal.get(Calendar.DAY_OF_WEEK)))
                .append(" ")
                .append(new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(now)))
                .append("\n未来 7 天课表：\n");

        Timetable tt = new Timetable(context);
        Calendar cursor = Calendar.getInstance();
        cursor.setTimeInMillis(now);
        for (int i = 0; i < 7; i++) {
            int day = cursor.get(Calendar.DAY_OF_WEEK);
            List<int[]> blocks = tt.blocks(day);
            sb.append(new SimpleDateFormat("MM-dd", Locale.CHINA)
                    .format(cursor.getTime()));
            sb.append(" ").append(week(day));
            if (i == 0) {
                sb.append("（今天）");
            }
            sb.append("：");
            if (blocks.isEmpty()) {
                sb.append("无课");
            } else {
                for (int j = 0; j < blocks.size(); j++) {
                    if (j > 0) {
                        sb.append("、");
                    }
                    sb.append(Timetable.hm(blocks.get(j)[0]))
                            .append("-")
                            .append(Timetable.hm(blocks.get(j)[1]));
                }
            }
            sb.append("\n");
            cursor.add(Calendar.DAY_OF_MONTH, 1);
        }

        List<Memo> all = new MemoStore(context).load();
        List<Memo> pending = DueShower.pendingOf(all);
        sb.append("未办事项：\n");
        if (pending.isEmpty()) {
            sb.append("（没有）\n");
        } else {
            for (int i = 0; i < pending.size() && i < 40; i++) {
                Memo memo = pending.get(i);
                sb.append("- ").append(memo.text).append(" | ");
                if (memo.dueAt > 0) {
                    sb.append(new SimpleDateFormat("MM-dd", Locale.CHINA)
                            .format(new Date(memo.dueAt)));
                    if (memo.dueTime >= 0) {
                        sb.append(" ").append(Timetable.hm(memo.dueTime));
                    }
                } else {
                    sb.append("无日期");
                }
                if (memo.repeat > 0) {
                    sb.append(" | ").append(memo.repeatLabel());
                }
                if (!memo.tag.isEmpty()) {
                    sb.append(" | ").append(memo.tag);
                }
                if (memo.hasNote()) {
                    sb.append(" | 详情：").append(memo.notePreview(160));
                }
                sb.append("\n");
            }
        }

        long weekStartAt = Memo.weekStart(now);
        sb.append("本周已办：\n");
        boolean anyDone = false;
        for (Memo memo : all) {
            if (memo.doneAt >= weekStartAt) {
                sb.append("- ").append(memo.text).append("\n");
                anyDone = true;
            }
        }
        if (!anyDone) {
            sb.append("（没有）\n");
        }

        // 只有「灵感」暂存可以给 AI 看；「私密」暂存绝不放进上下文。
        List<StashStore.Item> ideas = new ArrayList<>();
        for (StashStore.Item item : new StashStore(context).load()) {
            if (StashStore.KIND_IDEA.equals(item.kind)) {
                ideas.add(item);
            }
        }
        if (!ideas.isEmpty()) {
            sb.append("灵感暂存（用户随手记下的灵感，可参考）：\n");
            for (int i = 0; i < ideas.size() && i < 10; i++) {
                StashStore.Item item = ideas.get(i);
                sb.append("- ");
                if (!item.title.isEmpty()) {
                    sb.append(item.title).append("：");
                }
                String text = item.text.replace("\n", " ");
                if (text.length() > 160) {
                    text = text.substring(0, 160) + "…";
                }
                sb.append(text).append("\n");
            }
        }
        return sb.toString();
    }

    private static String week(int dayOfWeek) {
        String chars = "日一二三四五六";
        int index = Math.max(0, Math.min(6, dayOfWeek - 1));
        return "周" + chars.charAt(index);
    }

    static Created createMemos(Context context, List<Item> items) {
        Created created = new Created();
        if (items.isEmpty()) {
            return created;
        }
        MemoStore store = new MemoStore(context);
        List<Memo> all = new ArrayList<>(store.load());
        long now = System.currentTimeMillis();
        long today = Memo.startOfDay(now);
        long maxId = now;
        for (Memo memo : all) {
            maxId = Math.max(maxId, memo.id);
        }
        ZoneId zone = ZoneId.systemDefault();

        for (Item item : items) {
            LocalDate date = null;
            if (item.date != null && !item.date.isEmpty()) {
                try {
                    date = LocalDate.parse(item.date);
                } catch (Exception e) {
                    created.skipped++;
                    continue;
                }
            }
            LocalTime time = null;
            if (item.time != null && !item.time.isEmpty()) {
                try {
                    time = LocalTime.parse(item.time);
                } catch (Exception e) {
                    created.skipped++;
                    continue;
                }
            }
            int repeat = repeatOf(item.repeat);
            long dueAt = date == null ? today
                    : date.atStartOfDay(zone).toInstant().toEpochMilli();
            int dueTime = time == null ? -1 : time.getHour() * 60 + time.getMinute();

            if (date == null && time != null && dueAt + dueTime * 60000L <= now) {
                dueAt = today + 86400000L;
            }
            if (date != null && time == null && dueAt < today) {
                created.skipped++;
                continue;
            }
            if (date != null && time != null && repeat == 0
                    && dueAt + dueTime * 60000L <= now) {
                created.skipped++;
                continue;
            }

            maxId++;
            Memo memo = new Memo(maxId, item.text, false, now, 0L, 0L, dueAt,
                    validTag(item.tag), dueTime, repeat, 0L);
            memo.note = Memo.sanitizeNote(item.note, 300);
            if (date != null && time == null) {
                memo.applyDeadlineDefaults(now);
            }
            if (repeat > 0 && dueTime >= 0 && memo.remindAt() <= now) {
                long next = memo.nextOccurrenceAfter(now);
                if (next > 0) {
                    memo.dueAt = Memo.startOfDay(next);
                }
            }
            all.add(0, memo);
            created.memos.add(memo);
        }

        if (!created.memos.isEmpty()) {
            store.save(all);
            for (Memo memo : created.memos) {
                ReminderScheduler.scheduleNext(context, memo);
            }
            MemoStore.notifyChanged();
        }
        return created;
    }

    private static int repeatOf(String raw) {
        if (raw == null) {
            return 0;
        }
        String value = raw.trim().toLowerCase(Locale.ROOT);
        if ("daily".equals(value)) {
            return 1;
        }
        if ("weekly".equals(value)) {
            return 2;
        }
        if ("monthly".equals(value)) {
            return 3;
        }
        return 0;
    }

    static String validDate(String raw) {
        if (raw == null || raw.trim().isEmpty() || "null".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        String value = raw.trim();
        try {
            LocalDate.parse(value);
            return value;
        } catch (Exception e) {
            return null;
        }
    }

    static String validTime(String raw) {
        if (raw == null || raw.trim().isEmpty() || "null".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        String value = raw.trim();
        // 模型偶尔会写 9:00，补成 09:00 再用 java.time 校验。
        if (value.matches("\\d{1,2}:\\d{2}")) {
            String[] parts = value.split(":");
            value = String.format(Locale.ROOT, "%02d:%02d",
                    Integer.parseInt(parts[0]), Integer.parseInt(parts[1]));
        }
        try {
            LocalTime.parse(value);
            return value;
        } catch (Exception e) {
            return null;
        }
    }

    static String validRepeat(String raw) {
        int value = repeatOf(raw);
        if (value == 1) {
            return "daily";
        }
        if (value == 2) {
            return "weekly";
        }
        if (value == 3) {
            return "monthly";
        }
        return "none";
    }

    static String validTag(String raw) {
        if (raw == null) {
            return "";
        }
        String value = raw.trim();
        for (String tag : TAGS) {
            if (tag.equals(value)) {
                return tag;
            }
        }
        return "";
    }

    static String validNote(String raw) {
        return Memo.sanitizeNote(raw, 300);
    }
}
