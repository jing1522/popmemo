package com.popmemo;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcelable;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Gravity;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 从别的 App 把截图分享到 PopMemo：AI 看图提待办，确认后记进待办并排好提醒。
 * 只读分享进来的那张图，不落盘；没填 key 或识别失败都不会写待办。
 */
public class ShareActivity extends Activity {

    /** 从 PopMemo 主界面「选图」进来时用这个 action，先打开系统相册选图。 */
    public static final String ACTION_PICK = "com.popmemo.action.PICK_IMAGE";
    /** 从浮窗「拍照」进来时用这个 action，直接打开系统相机拍一张。 */
    public static final String ACTION_CAMERA = "com.popmemo.action.TAKE_PHOTO";

    private static final int MAX_RAW_BYTES = 25 * 1024 * 1024;
    private static final int MAX_SIDE = 1600;
    private static final int REQUEST_PICK = 41;
    private static final int REQUEST_CAMERA = 43;

    private LinearLayout body;
    private Uri streamUri;
    private Uri cameraUri;
    private final List<AiAssistant.Item> shown = new ArrayList<>();
    private final List<CheckBox> checks = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(24));
        scroll.addView(root);
        setContentView(scroll);

        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            int top;
            if (Build.VERSION.SDK_INT >= 30) {
                top = insets.getInsets(WindowInsets.Type.systemBars()).top;
            } else {
                top = insets.getSystemWindowInsetTop();
            }
            v.setPadding(0, top, 0, 0);
            return insets;
        });
        Ui.lightBars(this, true);

        final String action = getIntent().getAction();
        TextView title = new TextView(this);
        title.setText(ACTION_CAMERA.equals(action) ? "拍照记一条" : "截图记一条");
        title.setTextSize(22f);
        title.setTextColor(Ui.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(4), dp(8), dp(4), dp(14));
        root.addView(title);

        body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        root.addView(body);

        if (ACTION_CAMERA.equals(action)) {
            if (getSharedPreferences("popmemo", MODE_PRIVATE)
                    .getString("deepseek_key", "").trim().isEmpty()) {
                showNoKey();
                return;
            }
            takePhoto();
            return;
        }
        if (ACTION_PICK.equals(action)) {
            if (getSharedPreferences("popmemo", MODE_PRIVATE)
                    .getString("deepseek_key", "").trim().isEmpty()) {
                showNoKey();
                return;
            }
            pickImage();
            return;
        }
        streamUri = streamFromIntent(getIntent());
        if (streamUri == null) {
            showError("没收到图片，换个方式分享试试。");
            return;
        }
        startAnalyze();
    }

    private void pickImage() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("image/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(pick, "选一张截图"), REQUEST_PICK);
        } catch (Exception e) {
            showError("没找到能选图的地方，换个方式分享试试。");
        }
    }

    /** 拍一张交给 AI：先写进本 App 的缓存，再用 ContentProvider 临时授权给相机写入。 */
    private void takePhoto() {
        try {
            String name = "photo_" + System.currentTimeMillis() + ".jpg";
            cameraUri = new Uri.Builder()
                    .scheme("content")
                    .authority(PhotoProvider.AUTHORITY)
                    .appendPath(name)
                    .build();
            Intent take = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            take.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            take.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(take, REQUEST_CAMERA);
        } catch (Exception e) {
            cameraUri = null;
            showError("没找到相机，去相册选图或从别的 App 分享试试。");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_CAMERA) {
            if (resultCode != RESULT_OK || cameraUri == null) {
                finish();
                return;
            }
            streamUri = cameraUri;
            startAnalyze();
            return;
        }
        if (requestCode != REQUEST_PICK) {
            return;
        }
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            finish();
            return;
        }
        streamUri = data.getData();
        startAnalyze();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (cameraUri != null) {
            String name = cameraUri.getLastPathSegment();
            if (name != null) {
                new File(getCacheDir(), name).delete();
            }
            cameraUri = null;
        }
    }

    private Uri streamFromIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) {
            return null;
        }
        Uri uri = null;
        if (Build.VERSION.SDK_INT >= 33) {
            uri = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class);
        } else {
            Parcelable extra = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (extra instanceof Uri) {
                uri = (Uri) extra;
            }
        }
        if (uri == null) {
            // 极少数来源把 URI 当字符串塞进来，顺手认一下。
            try {
                String raw = intent.getStringExtra(Intent.EXTRA_STREAM);
                if (raw != null && !raw.trim().isEmpty()) {
                    uri = Uri.parse(raw.trim());
                }
            } catch (Exception ignored) {
            }
        }
        if (uri == null && intent.getClipData() != null
                && intent.getClipData().getItemCount() > 0) {
            uri = intent.getClipData().getItemAt(0).getUri();
        }
        return uri;
    }

    private void startAnalyze() {
        SharedPreferences prefs = getSharedPreferences("popmemo", MODE_PRIVATE);
        if (prefs.getString("deepseek_key", "").trim().isEmpty()) {
            showNoKey();
            return;
        }
        showLoading();
        final Uri uri = streamUri;
        new Thread(() -> {
            final String dataUrl;
            try {
                dataUrl = loadImageDataUrl(uri);
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (!isFinishing()) {
                        showError("这张图读不出来，换一张试试。");
                    }
                });
                return;
            }
            ScreenshotAi.analyze(this, dataUrl, result -> {
                if (!isFinishing()) {
                    showResult(result);
                }
            });
        }).start();
    }

    // ---- 界面状态 ----

    private void clearBody() {
        body.removeAllViews();
        shown.clear();
        checks.clear();
    }

    private TextView text(String value, float size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        view.setLineSpacing(dp(2), 1f);
        return view;
    }

    private LinearLayout.LayoutParams lpTop(int marginTop) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = marginTop;
        return lp;
    }

    private TextView action(String label, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(16f);
        view.setTextColor(color);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT_BOLD);
        }
        view.setPadding(dp(8), dp(12), dp(8), dp(12));
        return view;
    }

    private void buttons(String secondary, Runnable secondaryAction,
                         String primary, Runnable primaryAction) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView left = action(secondary, Ui.DIM, false);
        left.setGravity(Gravity.START);
        left.setOnClickListener(v -> secondaryAction.run());
        row.addView(left, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView right = action(primary, Ui.ACCENT, true);
        right.setGravity(Gravity.END);
        right.setOnClickListener(v -> primaryAction.run());
        row.addView(right, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        body.addView(row, lpTop(dp(18)));
    }

    private void showLoading() {
        clearBody();
        body.addView(text("正在看截图…", 16f, Ui.INK, true), lpTop(dp(18)));
        body.addView(text("把截图里的安排提成待办，要点时间。", 13f, Ui.DIM, false), lpTop(dp(6)));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancel = action("取消", Ui.DIM, false);
        cancel.setOnClickListener(v -> finish());
        row.addView(cancel);
        body.addView(row, lpTop(dp(18)));
    }

    private void showNoKey() {
        clearBody();
        body.addView(text("还没填 DeepSeek key", 16f, Ui.INK, true), lpTop(dp(18)));
        body.addView(text("AI 看截图要用自己的 DeepSeek key，先去 设置 → AI 助理 填上。",
                13f, Ui.DIM, false), lpTop(dp(6)));
        buttons("关闭", this::finish, "去设置", () -> {
            startActivity(new Intent(this, SettingsActivity.class));
            finish();
        });
    }

    private void showError(String message) {
        clearBody();
        body.addView(text(message, 15f, Ui.INK, false), lpTop(dp(18)));
        buttons("关闭", this::finish, "重试", this::retry);
    }

    /** 重试：还没拿到图就重开相机/相册；已拿到图就重问 AI。 */
    private void retry() {
        if (streamUri == null) {
            String action = getIntent().getAction();
            if (ACTION_CAMERA.equals(action)) {
                takePhoto();
                return;
            }
            if (ACTION_PICK.equals(action)) {
                pickImage();
                return;
            }
        }
        startAnalyze();
    }

    private void showResult(ScreenshotAi.Result result) {
        if ("no_key".equals(result.error)) {
            showNoKey();
            return;
        }
        if (result.error != null) {
            showError("network".equals(result.error)
                    ? "网络没通，或者 AI 没回话。检查网络后重试。"
                    : "AI 的回答没看懂，再试一次。");
            return;
        }
        clearBody();
        if (!result.summary.isEmpty()) {
            body.addView(text(result.summary, 15f, Ui.INK, false), lpTop(dp(14)));
        }
        if (result.items.isEmpty()) {
            body.addView(text("没看出要记的事。", 14f, Ui.DIM, false), lpTop(dp(12)));
            buttons("关闭", this::finish, "重试", this::startAnalyze);
            return;
        }
        body.addView(text("要记的（不要的点掉勾）", 13f, Ui.DIM, false), lpTop(dp(14)));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(Ui.round(this, Ui.CARD, 14, 0));
        card.setPadding(dp(10), dp(4), dp(14), dp(4));
        for (int i = 0; i < result.items.size(); i++) {
            AiAssistant.Item item = result.items.get(i);
            if (i > 0) {
                android.view.View divider = new android.view.View(this);
                divider.setBackgroundColor(0x14000000);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, 1);
                dlp.leftMargin = dp(36);
                card.addView(divider, dlp);
            }
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));

            CheckBox box = new CheckBox(this);
            box.setText(item.text);
            box.setTextSize(15f);
            box.setTextColor(Ui.INK);
            box.setChecked(true);
            box.setPadding(0, 0, 0, 0);
            row.addView(box);

            TextView sub = new TextView(this);
            String desc = describeItem(item);
            if (item.note != null && !item.note.trim().isEmpty()) {
                desc = desc + "\n详情：" + item.note.trim();
            }
            sub.setText(desc);
            sub.setTextSize(12f);
            sub.setTextColor(Ui.DIM);
            sub.setPadding(dp(34), dp(2), 0, 0);
            row.addView(sub);

            card.addView(row);
            shown.add(item);
            checks.add(box);
        }
        body.addView(card, lpTop(dp(8)));
        buttons("算了", this::finish, "记到待办", this::confirmCreate);
    }

    private void confirmCreate() {
        List<AiAssistant.Item> chosen = new ArrayList<>();
        for (int i = 0; i < shown.size() && i < checks.size(); i++) {
            if (checks.get(i).isChecked()) {
                chosen.add(shown.get(i));
            }
        }
        if (chosen.isEmpty()) {
            Toast.makeText(this, "一条都没选", Toast.LENGTH_SHORT).show();
            return;
        }
        AiAssistant.Created created = AiAssistant.createMemos(this, chosen);
        int added = created.memos.size();
        if (added == 0) {
            Toast.makeText(this, "没记成：日期已经过了或说不清", Toast.LENGTH_LONG).show();
            return;
        }
        FloatingBall.refreshCount(this);
        String message = "记好了 " + added + " 条";
        if (created.skipped > 0) {
            message += "，另有 " + created.skipped + " 条没记（时间不对或已经过了）";
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
        finish();
    }

    /** 跟待办列表同一套口径，让用户确认前就知道会怎么提醒。 */
    private String describeItem(AiAssistant.Item item) {
        ZoneId zone = ZoneId.systemDefault();
        long now = System.currentTimeMillis();
        LocalDate today = LocalDate.now(zone);
        LocalDate date = null;
        if (item.date != null && !item.date.isEmpty()) {
            try {
                date = LocalDate.parse(item.date);
            } catch (Exception ignored) {
            }
        }
        LocalTime time = null;
        if (item.time != null && !item.time.isEmpty()) {
            try {
                time = LocalTime.parse(item.time);
            } catch (Exception ignored) {
            }
        }
        long todayStart = today.atStartOfDay(zone).toInstant().toEpochMilli();
        long dueAt = date == null ? todayStart
                : date.atStartOfDay(zone).toInstant().toEpochMilli();
        int dueTime = time == null ? -1 : time.getHour() * 60 + time.getMinute();
        if (date == null && time != null && dueAt + dueTime * 60000L <= now) {
            dueAt = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            date = today.plusDays(1);
        }
        boolean repeating = item.repeat != null && !"none".equals(item.repeat);
        String repeat = repeatText(item.repeat);
        if (date == null && time == null) {
            return repeating ? "今天起 · " + repeat + "（不设钟点）" : "今天到期，不设提醒";
        }
        String day = dayText(dueAt, today, zone);
        if (time != null) {
            String clock = String.format(Locale.CHINA, "%02d:%02d", time.getHour(), time.getMinute());
            return repeating ? day + " " + clock + " 提醒 · " + repeat : day + " " + clock + " 提醒";
        }
        boolean defaulted = !repeating && dueAt + Memo.DEADLINE_TIME * 60000L > now;
        if (defaulted) {
            return day + " 默认 08:00 提醒，前一晚 23:00 提前提醒";
        }
        return repeating ? day + " · " + repeat : day + " 到期";
    }

    private String dayText(long dueAt, LocalDate today, ZoneId zone) {
        LocalDate date = Instant.ofEpochMilli(dueAt).atZone(zone).toLocalDate();
        long diff = ChronoUnit.DAYS.between(today, date);
        if (diff == 0) {
            return "今天";
        }
        if (diff == 1) {
            return "明天";
        }
        if (diff == 2) {
            return "后天";
        }
        return date.getMonthValue() + "月" + date.getDayOfMonth() + "日";
    }

    private String repeatText(String repeat) {
        if ("daily".equals(repeat)) {
            return "每天";
        }
        if ("weekly".equals(repeat)) {
            return "每周";
        }
        if ("monthly".equals(repeat)) {
            return "每月";
        }
        return "";
    }

    // ---- 图片处理 ----

    private String loadImageDataUrl(Uri uri) throws Exception {
        byte[] raw = readBytes(uri);
        if (raw.length == 0) {
            throw new Exception("empty");
        }
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
            int sample = 1;
            while (bounds.outWidth / (sample * 2) > MAX_SIDE
                    || bounds.outHeight / (sample * 2) > MAX_SIDE) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bitmap = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (bitmap != null) {
                try {
                    int max = Math.max(bitmap.getWidth(), bitmap.getHeight());
                    if (max > MAX_SIDE) {
                        float scale = (float) MAX_SIDE / max;
                        Bitmap scaled = Bitmap.createScaledBitmap(bitmap,
                                Math.max(1, Math.round(bitmap.getWidth() * scale)),
                                Math.max(1, Math.round(bitmap.getHeight() * scale)), true);
                        if (scaled != null && scaled != bitmap) {
                            bitmap.recycle();
                            bitmap = scaled;
                        }
                    }
                    ByteArrayOutputStream jpg = new ByteArrayOutputStream();
                    if (bitmap.compress(Bitmap.CompressFormat.JPEG, 85, jpg)) {
                        byte[] data = jpg.toByteArray();
                        if (data.length > 0 && data.length <= 12 * 1024 * 1024) {
                            return "data:image/jpeg;base64,"
                                    + Base64.encodeToString(data, Base64.NO_WRAP);
                        }
                    }
                } finally {
                    bitmap.recycle();
                }
            }
        }
        // 解不成位图的少见格式：原样发，格式让服务端按内容判断。
        String mime = detectMime(raw);
        if (mime == null) {
            throw new Exception("unsupported");
        }
        return "data:" + mime + ";base64," + Base64.encodeToString(raw, Base64.NO_WRAP);
    }

    private byte[] readBytes(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new Exception("no_stream");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (out.size() + n > MAX_RAW_BYTES) {
                    throw new Exception("too_large");
                }
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    private static String detectMime(byte[] data) {
        if (data.length >= 3 && (data[0] & 0xFF) == 0xFF && (data[1] & 0xFF) == 0xD8) {
            return "image/jpeg";
        }
        if (data.length >= 4 && (data[0] & 0xFF) == 0x89 && data[1] == 'P'
                && data[2] == 'N' && data[3] == 'G') {
            return "image/png";
        }
        if (data.length >= 4 && data[0] == 'G' && data[1] == 'I' && data[2] == 'F') {
            return "image/gif";
        }
        if (data.length >= 12 && data[0] == 'R' && data[1] == 'I' && data[2] == 'F'
                && data[3] == 'F' && data[8] == 'W' && data[9] == 'E' && data[10] == 'B'
                && data[11] == 'P') {
            return "image/webp";
        }
        return null;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
