package com.popmemo;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 主界面 ⋯ 打开的设置页：分组列表，不再把功能全堆在一条平铺菜单里。
 * 在这里改了背景 / 悬浮球 / 频率，回到主界面就生效（主界面 onResume 会重读）。
 */
public class SettingsActivity extends Activity {

    private static final int REQ_PICK_BG = 7;
    private static final int REQ_PICK_AVATAR = 8;
    private static final int REQ_EXPORT = 9;
    private static final int REQ_IMPORT = 10;
    private static final int REQ_NOTIF = 11;
    private static final int REQ_EXPORT_STASH = 12;
    private static final String BG_FILE = "bg.jpg";
    private static final String AVATAR_FILE = "character.jpg";
    private static final String[] CHAR_STYLES = {"傲娇", "温柔", "严厉", "中二"};

    private static final int TEXT_MAIN = 0xFF1C1C1E;
    private static final int TEXT_DIM = 0xFF8E8E93;

    private LinearLayout content;
    private SharedPreferences prefs;
    /** 角色对话框开着的时候指向里面的头像状态，好换完图马上刷新。 */
    private TextView avatarStateView;
    /** 真在导暂存时用的格式：false = Markdown，true = JSON。 */
    private boolean stashExportJson;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("popmemo", MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFFF2F2F7);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(content);
        setContentView(scroll);

        // Android 15 强制全面屏，不自己让位就会被状态栏压住。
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
    }

    @Override
    protected void onPause() {
        FloatingBall.setAppVisible(false);
        FloatingBall.sync(this);
        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();
        // onPause 时进程还算前台，真正退到后台再补一次，球才会回来。
        FloatingBall.sync(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        FloatingBall.setAppVisible(true);
        // 状态类条目（背景、频率、悬浮球）可能刚变过，回来重画一遍。
        buildContent();
    }

    private void buildContent() {
        content.removeAllViews();
        content.setPadding(dp(16), dp(8), dp(16), dp(24));

        TextView back = new TextView(this);
        back.setText("‹ 设置");
        back.setTextSize(22f);
        back.setTextColor(TEXT_MAIN);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setPadding(dp(4), dp(8), dp(4), dp(14));
        back.setOnClickListener(v -> finish());
        content.addView(back);

        boolean hasBg = new File(getFilesDir(), BG_FILE).exists();
        LinearLayout look = section("外观");
        row(look, "背景：换张图…", hasBg ? "现在是自己的图" : "现在是默认渐变",
                this::pickBackgroundImage);
        row(look, "背景：恢复默认", null, this::resetBackground);

        String name = prefs.getString("character_name", "");
        boolean popupOn = prefs.getBoolean("popup_enabled", true);
        boolean ballOn = prefs.getBoolean("ball_enabled", true);
        boolean aiOn = prefs.getBoolean("ai_enabled", true);
        boolean digestOn = prefs.getBoolean("digest_enabled", true);
        boolean reviewOn = prefs.getBoolean("review_enabled", true);
        boolean keyFilled = !prefs.getString("deepseek_key", "").trim().isEmpty();
        int memoryChars = AiMemory.totalChars(this);
        boolean canNotify = Notifications.canPost(this);
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        boolean exact = Build.VERSION.SDK_INT < 31
                || (am != null && am.canScheduleExactAlarms());

        LinearLayout ai = section("AI 助理");
        row(ai, "DeepSeek Key…", keyFilled ? "已填" : "没填，AI 用不了", this::showAiDialog);
        row(ai, "AI 记忆库…", memoryChars == 0 ? "没写" : "已写 " + memoryChars + " 字",
                () -> startActivity(new Intent(this, MemoryActivity.class)));
        row(ai, "浮窗里的 AI 条", aiOn ? "开" : "关", this::toggleAi);
        row(ai, "每日摘要", digestOn ? "开 · 每天" : "关", this::toggleDigest);
        row(ai, "周日回顾", reviewOn ? "开 · 周日" : "关", this::toggleReview);

        LinearLayout remind = section("提醒");
        row(remind, "角色提醒…", name.isEmpty() ? "没用角色" : name, this::showCharacterDialog);
        row(remind, "解锁弹窗", popupOn ? "开 · 每天 12:30" : "关", this::togglePopup);
        row(remind, "悬浮球", ballOn ? "开" : "关", this::toggleBall);
        row(remind, "通知权限", canNotify ? "开" : "没开 · 点我去开", this::openNotificationSettings);
        row(remind, "精确闹钟", exact ? "准时" : "可能延迟 · 点我去开", this::openExactAlarmSettings);
        row(remind, "上课时间…", "标出有课的时段", () ->
                startActivity(new Intent(this, TimetableActivity.class)));

        LinearLayout system = section("系统");
        row(system, "后台保活…", "解锁监听 / 电池优化 / 自启动", this::showKeepAlive);

        int stashPrivate = 0;
        int stashIdea = 0;
        for (StashStore.Item item : new StashStore(this).load()) {
            if (StashStore.KIND_IDEA.equals(item.kind)) {
                stashIdea++;
            } else {
                stashPrivate++;
            }
        }
        LinearLayout data = section("数据");
        row(data, "导出备份…", "待办 + 课表 + 设置", this::exportBackup);
        row(data, "从备份恢复…", "会覆盖现在的数据", this::importBackup);
        row(data, "导出暂存…", stashPrivate + stashIdea == 0
                ? "还没有暂存" : "私密 " + stashPrivate + " · 灵感 " + stashIdea,
                this::chooseStashExportFormat);
        row(data, "清空已经办完的", null, () -> confirmClear(true));
        row(data, "清空全部记录", null, () -> confirmClear(false));

        LinearLayout about = section("关于");
        row(about, "关于 PopMemo", version(), this::showAbout);
    }

    // ---- 分组列表的拼装 ----

    private LinearLayout section(String title) {
        TextView header = new TextView(this);
        header.setText(title);
        header.setTextSize(13f);
        header.setTextColor(TEXT_DIM);
        header.setPadding(dp(8), dp(14), dp(8), dp(6));
        content.addView(header);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(14));
        card.setBackground(bg);
        content.addView(card);
        return card;
    }

    private void row(LinearLayout card, String label, String state, Runnable action) {
        if (card.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(0x14000000);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 1);
            params.leftMargin = dp(16);
            card.addView(divider, params);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(14), dp(16), dp(14));
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, tv, true);
        row.setBackgroundResource(tv.resourceId);

        TextView labelView = new TextView(this);
        labelView.setText(label);
        labelView.setTextSize(16f);
        labelView.setTextColor(TEXT_MAIN);
        row.addView(labelView, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (state != null) {
            TextView stateView = new TextView(this);
            stateView.setText(state);
            stateView.setTextSize(14f);
            stateView.setTextColor(TEXT_DIM);
            row.addView(stateView);
        }

        row.setOnClickListener(v -> action.run());
        card.addView(row);
    }

    // ---- 提醒 ----

    /** 屏幕边上的小球：点开看今天的事。 */
    private void toggleBall() {
        boolean now = !prefs.getBoolean("ball_enabled", true);
        prefs.edit().putBoolean("ball_enabled", now).apply();
        Toast.makeText(this, now ? "小球摆出来了" : "小球收起来了", Toast.LENGTH_SHORT).show();
        buildContent();
    }

    /** 解锁弹窗总开关：关了也不删功能，想开随时开回来。 */
    private void togglePopup() {
        boolean now = !prefs.getBoolean("popup_enabled", true);
        prefs.edit().putBoolean("popup_enabled", now).apply();
        Toast.makeText(this, now ? "解锁弹窗开了" : "解锁弹窗关了，靠小球提醒", Toast.LENGTH_SHORT)
                .show();
        buildContent();
    }

    private void toggleAi() {
        boolean now = !prefs.getBoolean("ai_enabled", true);
        prefs.edit().putBoolean("ai_enabled", now).apply();
        if (now && prefs.getString("deepseek_key", "").trim().isEmpty()) {
            Toast.makeText(this, "AI 条开了，但还差一个 key", Toast.LENGTH_SHORT).show();
            showAiDialog();
            return;
        }
        buildContent();
    }

    private void toggleDigest() {
        boolean now = !prefs.getBoolean("digest_enabled", true);
        prefs.edit().putBoolean("digest_enabled", now).apply();
        buildContent();
    }

    private void toggleReview() {
        boolean now = !prefs.getBoolean("review_enabled", true);
        prefs.edit().putBoolean("review_enabled", now).apply();
        buildContent();
    }

    /** 通知权限：没开就当场申请，系统不给弹了就去通知设置。 */
    private void openNotificationSettings() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        }
    }

    /** Android 12 起精确闹钟是单独开关，不打开就只能「大概那个点」响。 */
    private void openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (Exception ignored) {
            }
        }
        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
    }

    /** DeepSeek key 单独一栏，不再塞在角色头像对话框里。 */
    private void showAiDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);

        TextView note = new TextView(this);
        note.setText("只存在这台手机上。你主动问 AI、开摘要、把截图分享过来，或在灵感里记一条时，"
                + "当前待办、课表时间、AI 记忆库、灵感暂存（以及你分享的那张图）会发给 DeepSeek；"
                + "私密暂存和角色头像不会发。");
        note.setTextSize(13f);
        note.setTextColor(TEXT_DIM);
        note.setLineSpacing(dp(2), 1f);
        box.addView(note);

        final EditText keyInput = new EditText(this);
        keyInput.setHint("sk-...");
        keyInput.setText(prefs.getString("deepseek_key", ""));
        keyInput.setSingleLine();
        keyInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        box.addView(keyInput);

        new AlertDialog.Builder(this)
                .setTitle("AI 助理")
                .setView(box)
                .setNegativeButton("算了", null)
                .setPositiveButton("保存", (d, w) -> {
                    prefs.edit()
                            .putString("deepseek_key", keyInput.getText().toString().trim())
                            .apply();
                    buildContent();
                })
                .show();
    }

    // ---- 背景 ----

    private void pickBackgroundImage() {
        Intent intent = new Intent(Intent.ACTION_PICK,
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        try {
            startActivityForResult(intent, REQ_PICK_BG);
        } catch (Exception e) {
            Toast.makeText(this, "打不开相册", Toast.LENGTH_SHORT).show();
        }
    }

    private void resetBackground() {
        //noinspection ResultOfMethodCallIgnored
        new File(getFilesDir(), BG_FILE).delete();
        Toast.makeText(this, "恢复成默认渐变了", Toast.LENGTH_SHORT).show();
        buildContent();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_EXPORT) {
            handleExport(uri);
            return;
        }
        if (requestCode == REQ_IMPORT) {
            handleImport(uri);
            return;
        }
        if (requestCode == REQ_EXPORT_STASH) {
            handleStashExport(uri);
            return;
        }
        if (requestCode == REQ_PICK_BG) {
            if (savePickedImage(data.getData(), BG_FILE)) {
                buildContent();
            } else {
                Toast.makeText(this, "这张图读不出来", Toast.LENGTH_SHORT).show();
            }
        } else if (requestCode == REQ_PICK_AVATAR) {
            if (savePickedImage(data.getData(), AVATAR_FILE)) {
                updateAvatarState();
            } else {
                Toast.makeText(this, "这张图读不出来", Toast.LENGTH_SHORT).show();
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_NOTIF) {
            buildContent();
        }
    }

    /** 选中的图复制进私有目录，之后不依赖相册权限也能用。 */
    private boolean savePickedImage(Uri uri, String fileName) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(new File(getFilesDir(), fileName))) {
            if (in == null) {
                return false;
            }
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // ---- 角色提醒 ----

    /** 让喜欢的角色来催：名字 + 口吻 + 头像，都塞进解锁弹窗。名字留空 = 不用角色。 */
    private void showCharacterDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(4), dp(20), 0);

        final EditText nameInput = new EditText(this);
        nameInput.setHint("角色名（留空 = 不用角色）");
        nameInput.setText(prefs.getString("character_name", ""));
        nameInput.setSingleLine();
        box.addView(nameInput);

        final int[] style = {prefs.getInt("character_style", 0)};
        final TextView styleValue = new TextView(this);
        styleValue.setTextSize(15f);
        styleValue.setPadding(0, dp(16), 0, 0);
        styleValue.setText("口吻风格：" + CHAR_STYLES[style[0]] + "（点我换）");
        styleValue.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("口吻风格")
                .setItems(CHAR_STYLES, (d, which) -> {
                    style[0] = which;
                    styleValue.setText("口吻风格：" + CHAR_STYLES[which] + "（点我换）");
                })
                .show());
        box.addView(styleValue);

        final EditText linesInput = new EditText(this);
        linesInput.setHint("自己写台词，一行一句，{事项} 会换成内容。\n写了就不用内置风格。");
        linesInput.setText(prefs.getString("character_lines", ""));
        linesInput.setMinLines(3);
        linesInput.setGravity(Gravity.TOP);
        box.addView(linesInput);

        LinearLayout avatarRow = new LinearLayout(this);
        avatarRow.setOrientation(LinearLayout.HORIZONTAL);
        avatarRow.setGravity(Gravity.CENTER_VERTICAL);
        avatarRow.setPadding(0, dp(8), 0, 0);
        Button pickAvatar = new Button(this);
        pickAvatar.setText("换头像");
        pickAvatar.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_PICK,
                    android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
            try {
                startActivityForResult(intent, REQ_PICK_AVATAR);
            } catch (Exception e) {
                Toast.makeText(this, "打不开相册", Toast.LENGTH_SHORT).show();
            }
        });
        avatarRow.addView(pickAvatar);
        Button clearAvatar = new Button(this);
        clearAvatar.setText("去掉");
        clearAvatar.setOnClickListener(v -> {
            //noinspection ResultOfMethodCallIgnored
            new File(getFilesDir(), AVATAR_FILE).delete();
            updateAvatarState();
        });
        avatarRow.addView(clearAvatar);
        avatarStateView = new TextView(this);
        avatarStateView.setPadding(dp(12), 0, 0, 0);
        avatarStateView.setTextSize(13f);
        avatarStateView.setTextColor(0xFF9AA0A6);
        avatarRow.addView(avatarStateView);
        box.addView(avatarRow);
        updateAvatarState();

        new AlertDialog.Builder(this)
                .setTitle("角色提醒")
                .setView(box)
                .setNegativeButton("算了", null)
                .setPositiveButton("保存", (d, w) -> {
                    prefs.edit()
                            .putString("character_name", nameInput.getText().toString().trim())
                            .putInt("character_style", style[0])
                            .putString("character_lines", linesInput.getText().toString())
                            .apply();
                    buildContent();
                })
                .show();
    }

    private void updateAvatarState() {
        if (avatarStateView != null) {
            avatarStateView.setText(
                    new File(getFilesDir(), AVATAR_FILE).exists() ? "已有头像" : "还没头像");
        }
    }

    // ---- 系统 ----

    /** 后台保活三件事：解锁监听走哪条路、电池优化关没关、自启动开没开。 */
    private void showKeepAlive() {
        boolean a11y = UnlockAccessibilityService.isEnabled(this);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        boolean batteryFree = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());

        String[] items = {
                a11y ? "解锁监听：无障碍保活中（省电，推荐）"
                        : "解锁监听：前台服务中 · 点我开无障碍",
                batteryFree ? "电池优化：已关闭（不怕被杀）"
                        : "电池优化：还开着 · 点我申请关闭",
                "自启动：点我去系统设置里确认已允许",
        };
        new AlertDialog.Builder(this)
                .setTitle("后台保活")
                .setItems(items, (dialog, which) -> {
                    if (which == 0) {
                        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                    } else if (which == 1) {
                        try {
                            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Exception e) {
                            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                        }
                    } else {
                        startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:" + getPackageName())));
                    }
                })
                .setPositiveButton("知道了", null)
                .show();
    }

    // ---- 数据 ----

    private void confirmClear(boolean onlyDone) {
        String what = onlyDone ? "所有办完的记录" : "全部备忘录";
        new AlertDialog.Builder(this)
                .setTitle("清掉" + what + "？")
                .setMessage("这一步没有撤销。")
                .setNegativeButton("算了", null)
                .setPositiveButton("清掉", (dialog, which) -> {
                    MemoStore store = new MemoStore(this);
                    List<Memo> all = new ArrayList<>(store.load());
                    for (Memo memo : all) {
                        ReminderScheduler.cancel(this, memo);
                    }
                    if (onlyDone) {
                        for (int i = all.size() - 1; i >= 0; i--) {
                            if (all.get(i).isDone()) {
                                all.remove(i);
                            }
                        }
                    } else {
                        all.clear();
                    }
                    store.save(all);
                    MemoStore.notifyChanged();
                    FloatingBall.refreshCount(this);
                    Toast.makeText(this, "清掉了", Toast.LENGTH_SHORT).show();
                })
                .show();
    }

    // ---- 备份 ----

    private void exportBackup() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/json");
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA)
                .format(new Date());
        intent.putExtra(Intent.EXTRA_TITLE, "popmemo-" + stamp + ".json");
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (Exception e) {
            Toast.makeText(this, "打不开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void importBackup() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, REQ_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, "打不开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void handleExport(Uri uri) {
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) {
                throw new Exception();
            }
            out.write(BackupHelper.export(this).getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "备份好了", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "写入失败，换个位置试试", Toast.LENGTH_SHORT).show();
        }
    }

    /** 导出暂存：先选格式，再让系统文件选择器挑存哪。 */
    private void chooseStashExportFormat() {
        if (new StashStore(this).load().isEmpty()) {
            Toast.makeText(this, "还没有暂存", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] formats = {
                "Markdown（.md，方便直接看）",
                "JSON（.json，带板块和字段）"
        };
        new AlertDialog.Builder(this)
                .setTitle("导出暂存")
                .setItems(formats, (d, which) -> startStashExport(which == 1))
                .setNegativeButton("算了", null)
                .show();
    }

    private void startStashExport(boolean json) {
        stashExportJson = json;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(json ? "application/json" : "text/markdown");
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA)
                .format(new Date());
        intent.putExtra(Intent.EXTRA_TITLE,
                "popmemo-stash-" + stamp + (json ? ".json" : ".md"));
        try {
            startActivityForResult(intent, REQ_EXPORT_STASH);
        } catch (Exception e) {
            Toast.makeText(this, "打不开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    private void handleStashExport(Uri uri) {
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) {
                throw new Exception();
            }
            List<StashStore.Item> items = new StashStore(this).load();
            long now = System.currentTimeMillis();
            String content = stashExportJson
                    ? StashExport.toJson(items, now)
                    : StashExport.toMarkdown(items, now);
            out.write(content.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "暂存导出好了", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "写入失败，换个位置试试", Toast.LENGTH_SHORT).show();
        }
    }

    private void handleImport(Uri uri) {
        final String json;
        try {
            json = readText(uri);
        } catch (Exception e) {
            Toast.makeText(this, "这个文件读不出来", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("恢复这份备份？")
                .setMessage("会覆盖现在的待办、课表和设置。DeepSeek key 会保留。")
                .setNegativeButton("算了", null)
                .setPositiveButton("恢复", (d, w) -> {
                    try {
                        for (Memo memo : new MemoStore(this).load()) {
                            ReminderScheduler.cancel(this, memo);
                        }
                        BackupHelper.restore(this, json);
                        ReminderScheduler.scheduleAll(this);
                        MemoStore.notifyChanged();
                        FloatingBall.refreshCount(this);
                        buildContent();
                        Toast.makeText(this, "恢复好了", Toast.LENGTH_SHORT).show();
                    } catch (Exception e) {
                        Toast.makeText(this, "这份备份读不了", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private String readText(Uri uri) throws Exception {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) {
                throw new Exception();
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) {
                out.write(buffer, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    // ---- 关于 ----

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void showAbout() {
        new AlertDialog.Builder(this)
                .setTitle("PopMemo " + version())
                .setMessage("解锁就摆出没办完的事，一划处理掉；写一句就记下，"
                        + "认得出「明天」「周三下午三点」这种话。\n\n"
                        + "数据默认只在这台手机上。只有你主动问 AI、开摘要、把截图分享过来，"
                        + "或在灵感里记一条时，当前待办、课表时间、AI 记忆库、灵感暂存"
                        + "（以及你分享的那张图）才会发给 DeepSeek；私密暂存不会发。")
                .setPositiveButton("知道了", null)
                .show();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
