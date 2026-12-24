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
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 分享截图给 PopMemo：用 deepseek-flash 看图，把截图里要办的事提成待办。 */
final class ScreenshotAi {

    interface Callback {
        void done(Result result);
    }

    static class Result {
        String summary = "";
        String error;
        final List<AiAssistant.Item> items = new ArrayList<>();
    }

    private ScreenshotAi() {
    }

    static void analyze(Context context, String imageDataUrl, Callback callback) {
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
            Result result = tryRequest(app, key, imageDataUrl);
            main.post(() -> callback.done(result));
        }).start();
    }

    private static Result tryRequest(Context context, String key, String imageDataUrl) {
        Result result = new Result();
        HttpURLConnection conn = null;
        try {
            JSONArray content = new JSONArray();
            content.put(new JSONObject().put("type", "text").put("text", buildUser()));
            content.put(new JSONObject().put("type", "image_url")
                    .put("image_url", new JSONObject().put("url", imageDataUrl)));
            JSONArray messages = new JSONArray();
            messages.put(new JSONObject().put("role", "system").put("content", buildSystem(context)));
            messages.put(new JSONObject().put("role", "user").put("content", content));

            JSONObject body = new JSONObject();
            body.put("model", "deepseek-flash");
            body.put("messages", messages);
            body.put("temperature", 0.2);
            body.put("max_tokens", 800);
            body.put("thinking", new JSONObject().put("type", "disabled"));
            body.put("response_format", new JSONObject().put("type", "json_object"));

            conn = (HttpURLConnection) new URL("https://api.deepseek.com/chat/completions")
                    .openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + key);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(45000);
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

            String text = new JSONObject(raw.toString())
                    .getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim();
            if (text.startsWith("```")) {
                int first = text.indexOf('\n');
                int last = text.lastIndexOf("```");
                if (first > 0 && last > first) {
                    text = text.substring(first + 1, last).trim();
                }
            }

            JSONObject root = new JSONObject(text);
            result.summary = root.optString("summary", "").trim();
            JSONArray items = root.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length() && result.items.size() < 5; i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) {
                        continue;
                    }
                    String itemText = o.optString("text", "").trim();
                    if (itemText.isEmpty()) {
                        continue;
                    }
                    if (itemText.length() > 120) {
                        itemText = itemText.substring(0, 120);
                    }
                    AiAssistant.Item item = new AiAssistant.Item();
                    item.text = itemText;
                    item.date = AiAssistant.validDate(o.optString("date", ""));
                    item.time = AiAssistant.validTime(o.optString("time", ""));
                    item.repeat = AiAssistant.validRepeat(o.optString("repeat", "none"));
                    item.tag = AiAssistant.validTag(o.optString("tag", ""));
                    item.note = AiAssistant.validNote(o.optString("note", ""));
                    result.items.add(item);
                }
            }
            if (result.summary.isEmpty() && result.items.isEmpty()) {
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

    private static String buildSystem(Context context) {
        StringBuilder sb = new StringBuilder();
        sb.append("你是 PopMemo（一个安卓待办+课表小工具）的截图助理。")
                .append("用户会分享一张截图过来（可能是考试通知、作业安排、群公告、聊天记录等），")
                .append("你把截图里需要记的事提成待办。只根据截图内容提取，不编造；")
                .append("没有明确要做的事就把 items 留空，在 summary 里说一句截图是什么。")
                .append("items 最多 5 条；text 用中文、不超过 40 字，写清做什么（考试带上科目或地点）。")
                .append("截图里关于这件事的具体信息（考试范围、地点、要带的东西、提交要求、注意事项等）写进 note，")
                .append("只用截图里有的内容，不超过 200 字，可换行；没有就给空串。")
                .append("date 用 YYYY-MM-DD，截图里没写日期就 null；")
                .append("time 用 HH:mm 24 小时制，只有截图明确写了钟点才填，只写了日期没写钟点就 null")
                .append("（只写日期的截止任务，系统会默认当天 08:00 提醒，并在前一天 23:00 提前提醒一次）。")
                .append("repeat 取 none/daily/weekly/monthly；tag 取 学习/生活/娱乐/工作 或空串。")
                .append("已经被截图文字明确否定或取消的事不要记。");
        String memory = AiMemory.promptSection(context);
        if (!memory.isEmpty()) {
            sb.append("\n\n").append(memory);
        }
        sb.append("严格输出 JSON（json_object）：")
                .append("{\"summary\":\"...\",\"items\":[{\"text\":\"...\",\"date\":\"YYYY-MM-DD 或 null\",")
                .append("\"time\":\"HH:mm 或 null\",\"repeat\":\"none\",\"tag\":\"...\",\"note\":\"...\"}]}");
        return sb.toString();
    }

    private static String buildUser() {
        long now = System.currentTimeMillis();
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(now);
        String[] week = {"日", "一", "二", "三", "四", "五", "六"};
        return "现在是 " + new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA).format(new Date(now))
                + " 周" + week[cal.get(Calendar.DAY_OF_WEEK) - 1]
                + " " + new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(now))
                + "。这是用户刚分享来的截图，请按系统要求输出 json。";
    }
}
