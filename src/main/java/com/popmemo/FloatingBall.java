package com.popmemo;

import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 贴在屏幕边上的小圆球：一直在，数字是今天还剩几件事。
 * 点开是个小面板，下方三个模式按钮切换：今天到期/过期的事、一周以外的长期计划、不设时间的暂存。
 * 暂存分「私密 / 灵感」两栏，只有灵感会让 AI 起标题、进问 AI 的上下文。
 * 模式条 / 问 AI / 底部操作默认收起，点右下角 < 展开，点问 AI 行最右边的 > 收起。
 * 面板底下多了一行 AI：可以问课表，也可以一句话让它记提醒。
 */
public class FloatingBall {

    private static final String PREF_ENABLED = "ball_enabled";
    private static final String PREF_RIGHT = "ball_right";
    private static final String PREF_Y = "ball_y";
    private static final String PREF_HINT_SHOWN = "ball_hint_shown";
    private static final String PREF_STASH_KIND = "stash_kind";

    private static final int BALL_BG = 0xCC24242A;
    private static final int PANEL_TOP = 0xFFF7F6FB;
    private static final int PANEL_BOTTOM = 0xFFE9E7F2;
    private static final int TEXT_MAIN = 0xFF1C1C1E;
    private static final int TEXT_DIM = 0xFF8E8E93;
    private static final int URGENT = 0xFFFF453A;
    private static final int ACCENT = 0xFF0A84FF;

    private static final int HAPTIC_TAP = HapticFeedbackConstants.KEYBOARD_TAP;
    private static final int HAPTIC_OK = Build.VERSION.SDK_INT >= 30
            ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.KEYBOARD_TAP;
    private static final int HAPTIC_FAIL = HapticFeedbackConstants.LONG_PRESS;

    private static FloatingBall instance;

    private final Context context;
    private final WindowManager wm;
    private final SharedPreferences prefs;

    private TextView ball;
    private View panel;
    private LinearLayout boxView;
    private TextView title;
    private FrameLayout pageHolder;
    private FrameLayout aiHolder;
    private FrameLayout bottomHolder;
    private LinearLayout modesView;
    private TextView modeToday;
    private TextView modeLater;
    private TextView modeStash;
    /** 下方模式条 / 问 AI / 底部操作是否展开；默认收起，只留右下角 < 按钮。 */
    private boolean controlsOpen;
    private int currentPage = -1;
    /** 已滑走、还在等「撤销」到期的那条：先别画出来 */
    private long pendingDeleteId = -1;
    /** 浮窗里正展开详情的条目；-1 表示全部收起 */
    private long expandedId = -1;
    private Memo pendingDeleteMemo;
    private List<StashStore.Item> pendingStashDelete;
    private long pendingStashDeleteId = -1;
    private StashStore.Item pendingStashDeleteItem;
    private final int screenWidth;
    private final int screenHeight;
    /** 暂存当前在看哪一栏：私密（默认）或灵感。 */
    private String stashKind;
    /** 主界面是否在前台（自己家不摆球） */
    private static boolean appVisible;

    /** 删掉的条目先在内存里留 5 秒，期间能撤销，超时才真正写盘 */
    private List<Memo> pendingDelete;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private BroadcastReceiver screenReceiver;

    private boolean inputMode;
    private boolean answerMode;
    private int askSeq;
    private int normalTopMargin;
    private List<Memo> lastCreated = new ArrayList<>();
    /** 上一次 AI 操作前的完整快照，用来一键撤销。 */
    private List<Memo> lastBeforeMemos;
    private List<StashStore.Item> lastBeforeStash;
    private int lastOpsChanged;
    private String lastOpsNote = "";
    private TextView createdView;
    private TextView undoView;

    private FloatingBall(Context context) {
        this.context = context;
        this.wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        this.prefs = context.getSharedPreferences("popmemo", Context.MODE_PRIVATE);
        this.stashKind = prefs.getString(PREF_STASH_KIND, StashStore.KIND_PRIVATE);
        if (!StashStore.KIND_IDEA.equals(stashKind)) {
            this.stashKind = StashStore.KIND_PRIVATE;
        }
        this.screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        this.screenHeight = context.getResources().getDisplayMetrics().heightPixels;
    }

    /** 开关变了、服务起了都叫一声：该摆摆，该收收。 */
    public static synchronized void sync(Context context) {
        // 自己家页面开着的时候不摆球；静态标记之外再用进程重要级兜一层
        if (appVisible || selfInForeground(context)) {
            hide();
            return;
        }
        boolean enabled = context.getSharedPreferences("popmemo", Context.MODE_PRIVATE)
                .getBoolean(PREF_ENABLED, true);
        if (!enabled || !Settings.canDrawOverlays(context)) {
            hide();
            return;
        }
        if (instance == null) {
            instance = new FloatingBall(context.getApplicationContext());
        }
        instance.showBall();
    }

    /** 主界面在前台时置 true，服务那边就不再把球摆出来。 */
    public static synchronized void setAppVisible(boolean visible) {
        appVisible = visible;
        if (visible) {
            hide();
        }
    }

    /** 进程自己的 Activity 是否在前台；服务被窗口事件叫醒时也能判断。 */
    private static boolean selfInForeground(Context c) {
        android.app.ActivityManager am =
                (android.app.ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        if (am == null) {
            return false;
        }
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> list =
                am.getRunningAppProcesses();
        if (list == null) {
            return false;
        }
        for (android.app.ActivityManager.RunningAppProcessInfo p : list) {
            if (p.processName.equals(c.getPackageName())) {
                return p.importance ==
                        android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            }
        }
        return false;
    }

    public static synchronized void hide() {
        if (instance != null) {
            instance.removePanel();
            instance.removeBall();
        }
    }

    /** 事项有变化时刷新球上的数字；球不在就拉倒。 */
    public static void refreshCount(Context context) {
        if (instance != null && instance.ball != null) {
            instance.updateCount();
        }
    }

    /** 回到桌面时轻闪一下：常驻的东西看久了会被眼睛当装饰，得偶尔动一下。 */
    public static void flash() {
        FloatingBall fb = instance;
        if (fb == null || fb.ball == null) {
            return;
        }
        fb.ball.animate().alpha(0.2f).setDuration(110)
                .withEndAction(() -> {
                    if (fb.ball != null) {
                        fb.updateCount(); // 回到正常透明度（有事项全亮，没有半透明）
                    }
                })
                .start();
    }

    private void showBall() {
        if (ball != null) {
            updateCount();
            return;
        }
        ball = new TextView(context);
        ball.setTextColor(Color.WHITE);
        ball.setTextSize(15);
        ball.setTypeface(Typeface.DEFAULT_BOLD);
        ball.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(BALL_BG);
        ball.setBackground(bg);
        ball.setElevation(dp(4));
        ball.setOnTouchListener(new BallDrag());

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                dp(46), dp(46),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        boolean right = prefs.getBoolean(PREF_RIGHT, true);
        params.x = right ? screenWidth - dp(46) : 0;
        params.y = clamp(prefs.getInt(PREF_Y, screenHeight / 3), 0, screenHeight - dp(46));
        try {
            wm.addView(ball, params);
        } catch (Exception e) {
            ball = null;
            return;
        }
        watchScreen();
        updateCount();
    }

    /** 熄屏就把球收起来（省电模式下常驻悬浮很吃电），亮屏再放回来。 */
    private void watchScreen() {
        if (screenReceiver != null) {
            return;
        }
        screenReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                if (ball == null) {
                    return;
                }
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                    removePanel();
                    ball.setVisibility(View.GONE);
                } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                    ball.setVisibility(View.VISIBLE);
                    updateCount();
                }
            }
        };
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        try {
            context.registerReceiver(screenReceiver, filter);
        } catch (Exception e) {
            screenReceiver = null;
        }
    }

    private void unwatchScreen() {
        if (screenReceiver == null) {
            return;
        }
        try {
            context.unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {
        }
        screenReceiver = null;
    }

    private void removeBall() {
        unwatchScreen();
        if (ball != null) {
            try {
                wm.removeView(ball);
            } catch (Exception ignored) {
            }
            ball = null;
        }
    }

    private void updateCount() {
        if (ball == null) {
            return;
        }
        int n = today().size();
        ball.setText(n > 0 ? String.valueOf(n) : "✓");
        ball.setAlpha(n > 0 ? 1f : 0.55f);
    }

    /** 今天的主角：设了截止日、已经到期或今天到期的待办。 */
    private List<Memo> today() {
        List<Memo> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Memo memo : DueShower.pendingOf(new MemoStore(context).load())) {
            if (memo.id == pendingDeleteId) {
                continue;
            }
            if (memo.dueAt > 0 && memo.daysLeft(now) <= 0) {
                out.add(memo);
            }
        }
        out.sort((a, b) -> Long.compare(a.dueAt, b.dueAt));
        return out;
    }

    // ---- 面板 ----

    private void togglePanel() {
        if (panel != null) {
            removePanel();
            return;
        }

        FrameLayout backdrop = new FrameLayout(context);
        backdrop.setBackgroundColor(0x1A000000);
        backdrop.setOnClickListener(v -> removePanel());

        LinearLayout box = new LinearLayout(context);
        boxView = box;
        box.setOrientation(LinearLayout.VERTICAL);
        controlsOpen = false;
        int pad = dp(14);
        box.setPadding(pad, pad, pad, pad);
        GradientDrawable boxBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{PANEL_TOP, PANEL_BOTTOM});
        boxBg.setCornerRadius(dp(20));
        boxBg.setStroke(dp(1), 0x12000000);
        box.setBackground(boxBg);
        box.setElevation(dp(6));
        // 点面板自己不关，只点外面才关。
        box.setOnClickListener(v -> {
        });

        TextView titleView = new TextView(context);
        titleView.setTextColor(TEXT_DIM);
        titleView.setTextSize(13);
        title = titleView;
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        titleParams.bottomMargin = dp(6);
        box.addView(titleView, titleParams);

        // 列表只负责上下滚；换模式靠下面的三个按钮（默认收起，点右下角 < 展开）。
        pageHolder = new FrameLayout(context);
        box.addView(pageHolder, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(280)));

        // 三个模式：今天 / 以后 / 暂存。当前模式是白底蓝字的小胶囊，点一下切换。
        LinearLayout modes = new LinearLayout(context);
        modesView = modes;
        modes.setVisibility(View.GONE);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        modes.setPadding(dp(3), dp(3), dp(3), dp(3));
        GradientDrawable modeBg = new GradientDrawable();
        modeBg.setColor(0x0F000000);
        modeBg.setCornerRadius(dp(12));
        modes.setBackground(modeBg);
        LinearLayout.LayoutParams modesParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        modesParams.topMargin = dp(6);
        box.addView(modes, modesParams);
        modeToday = modeTab("今天");
        modeLater = modeTab("以后");
        modeStash = modeTab("暂存");
        modeToday.setOnClickListener(v -> switchMode(0));
        modeLater.setOnClickListener(v -> switchMode(1));
        modeStash.setOnClickListener(v -> switchMode(2));
        modes.addView(modeToday, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        modes.addView(modeLater, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        modes.addView(modeStash, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // AI 条：平时一行，点开才变输入框；不挤掉原来的模式和底部入口。
        aiHolder = new FrameLayout(context);
        LinearLayout.LayoutParams aiParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        aiParams.topMargin = dp(6);
        box.addView(aiHolder, aiParams);
        showAiRow();

        currentPage = -1;
        showPage(0);

        // 底部：默认「全部 / 记一条」；点记一条原地换成输入框，不跳主界面。
        bottomHolder = new FrameLayout(context);
        LinearLayout.LayoutParams bottomParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bottomParams.topMargin = dp(4);
        box.addView(bottomHolder, bottomParams);
        showActionsRow();

        // 第一次展开才在底部留一行手势提示，看过一次就不再出现。
        boolean showHint = !prefs.getBoolean(PREF_HINT_SHOWN, false);
        if (showHint) {
            TextView hint = new TextView(context);
            hint.setText("右滑办完 · 左滑删除 · 右下角 < 展开");
            hint.setTextColor(TEXT_DIM);
            hint.setTextSize(12);
            hint.setGravity(Gravity.CENTER);
            hint.setSingleLine(true);
            LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            hintParams.topMargin = dp(2);
            box.addView(hint, hintParams);
        }

        FrameLayout.LayoutParams boxParams = new FrameLayout.LayoutParams(
                Math.round(screenWidth * 0.8f), FrameLayout.LayoutParams.WRAP_CONTENT);
        boolean right = prefs.getBoolean(PREF_RIGHT, true);
        boxParams.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
        // 贴着球的高度出来，但别顶到天花板也别掉出屏幕。
        normalTopMargin = clamp(prefs.getInt(PREF_Y, screenHeight / 3) - dp(30),
                dp(24), Math.min(screenHeight / 2, Math.max(dp(24), screenHeight - dp(470))));
        boxParams.topMargin = normalTopMargin;
        int sideMargin = dp(56);
        if (right) {
            boxParams.rightMargin = sideMargin;
        } else {
            boxParams.leftMargin = sideMargin;
        }
        backdrop.addView(box, boxParams);

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        panel = backdrop;
        try {
            wm.addView(backdrop, params);
        } catch (Exception e) {
            panel = null;
        }
        if (panel != null && showHint) {
            prefs.edit().putBoolean(PREF_HINT_SHOWN, true).apply();
        }
    }

    private void removePanel() {
        askSeq++;
        answerMode = false;
        inputMode = false;
        expandedId = -1;
        lastCreated.clear();
        lastBeforeMemos = null;
        lastBeforeStash = null;
        lastOpsChanged = 0;
        lastOpsNote = "";
        createdView = null;
        undoView = null;
        if (panel != null) {
            // 输入框还开着的话，键盘一起收。
            InputMethodManager imm =
                    (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.hideSoftInputFromWindow(panel.getWindowToken(), 0);
            }
            try {
                wm.removeView(panel);
            } catch (Exception ignored) {
            }
            panel = null;
        }
        pageHolder = null;
        aiHolder = null;
        bottomHolder = null;
        boxView = null;
        title = null;
        modesView = null;
        controlsOpen = false;
        modeToday = null;
        modeLater = null;
        modeStash = null;
        // 删除的 5 秒后悔时间不因为关面板而提前结束，让 commitUndo 自己收尾。
    }

    private TextView modeTab(String label) {
        TextView tab = new TextView(context);
        tab.setText(label);
        tab.setTextSize(13);
        tab.setGravity(Gravity.CENTER);
        tab.setPadding(0, dp(7), 0, dp(7));
        return tab;
    }

    private void switchMode(int page) {
        if (inputMode) {
            return;
        }
        haptic(modeToday, HAPTIC_TAP);
        boolean changed = answerMode || page != currentPage;
        if (answerMode) {
            clearAnswer();
        }
        showPage(page);
        if (changed && controlsOpen) {
            setControlsOpen(false);
        }
    }

    /** 展开或收起下方三块（模式条 / 问 AI / 底部操作）；收起时只留右下角 < 按钮。 */
    private void setControlsOpen(boolean open) {
        controlsOpen = open;
        if (modesView != null) {
            modesView.setVisibility(open ? View.VISIBLE : View.GONE);
        }
        if (open) {
            showAiRow();
        } else if (aiHolder != null) {
            aiHolder.setVisibility(View.GONE);
        }
        if (!inputMode) {
            showActionsRow();
        }
    }

    private void styleMode(TextView tab, boolean active) {
        stylePill(tab, active, dp(7));
    }

    private void stylePill(TextView tab, boolean active, int padV) {
        if (tab == null) {
            return;
        }
        tab.setTextColor(active ? ACCENT : TEXT_DIM);
        tab.setTypeface(active ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        if (active) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFFFFFFF);
            bg.setCornerRadius(dp(9));
            tab.setBackground(bg);
        } else {
            tab.setBackground(null);
        }
        tab.setPadding(0, padV, 0, padV);
    }

    private TextView stashTab(String label) {
        TextView tab = new TextView(context);
        tab.setText(label);
        tab.setTextSize(12);
        tab.setGravity(Gravity.CENTER);
        return tab;
    }

    private void switchStashKind(String kind) {
        if (inputMode) {
            return;
        }
        String next = StashStore.KIND_IDEA.equals(kind) ? StashStore.KIND_IDEA : StashStore.KIND_PRIVATE;
        if (next.equals(stashKind)) {
            return;
        }
        stashKind = next;
        prefs.edit().putString(PREF_STASH_KIND, stashKind).apply();
        haptic(bottomHolder, HAPTIC_TAP);
        refreshPage();
    }

    private String stashKindLabel() {
        return StashStore.KIND_IDEA.equals(stashKind) ? "灵感" : "私密";
    }

    /** 以后：今天以外的所有待办（明天起的、没设日子的都算），按日子近的排前面。 */
    private List<Memo> later() {
        List<Memo> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Memo memo : DueShower.pendingOf(new MemoStore(context).load())) {
            if (memo.id == pendingDeleteId) {
                continue;
            }
            if (memo.dueAt <= 0 || memo.daysLeft(now) > 0) {
                out.add(memo);
            }
        }
        out.sort((a, b) -> Long.compare(a.dueAt, b.dueAt));
        return out;
    }

    /** 暂存：当前栏（私密或灵感）里的条目，新的排前面。 */
    private List<StashStore.Item> stash() {
        List<StashStore.Item> out = new ArrayList<>();
        for (StashStore.Item item : new StashStore(context).load()) {
            if (item.id == pendingStashDeleteId) {
                continue;
            }
            if (!stashKind.equals(item.kind)) {
                continue;
            }
            out.add(item);
        }
        return out;
    }

    /** 切到指定模式：滑入滑出；下方三个模式和标题跟着换。 */
    private void showPage(int page) {
        if (pageHolder == null || page == currentPage || page < 0 || page > 2) {
            return;
        }
        int oldPage = currentPage;
        int dir = oldPage < 0 ? 0 : (page > oldPage ? -1 : 1); // 去下一页从上面下来，回上一页从下面上来
        currentPage = page;
        if (oldPage >= 0) {
            // 切到别的模式时把展开的详情收起来，浮窗恢复原来的高度
            expandedId = -1;
        }

        String date = new SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(new Date());
        int count;
        if (page == 0) {
            count = today().size();
            title.setText("今天 · " + date);
        } else if (page == 1) {
            count = later().size();
            title.setText("以后 · " + count + " 件");
        } else {
            count = stash().size();
            title.setText("暂存 · " + stashKindLabel() + " · " + count + " 条");
        }
        styleMode(modeToday, page == 0);
        styleMode(modeLater, page == 1);
        styleMode(modeStash, page == 2);

        // 面板跟着内容长高：事少就小，顶天 dp(280) 再自己滚；展开详情时临时长高，收起恢复。
        int unit = page == 2 ? dp(40) : dp(34);
        int subBar = page == 2 ? dp(34) : 0;
        int baseHeight = count <= 0 ? dp(88) + subBar : Math.min(dp(280), unit * count + dp(12) + subBar);
        Memo expanded = expandedMemoFor(page);
        if (expanded != null) {
            int lines = 0;
            for (String part : expanded.note.split("\n", -1)) {
                lines += Math.max(1, (int) Math.ceil(part.length() / 17.0));
            }
            lines = Math.max(1, Math.min(lines, 12));
            int drawerHeight = lines * dp(19) + dp(16);
            setPageHeight(Math.max(baseHeight, Math.min(dp(360), baseHeight + drawerHeight)));
            setPanelTopMargin(dp(24));
        } else {
            setPageHeight(baseHeight);
            setPanelTopMargin(normalTopMargin);
        }

        final View next;
        if (page == 0) {
            next = buildTodayPage();
        } else if (page == 1) {
            next = buildLaterPage();
        } else {
            next = buildStashPage();
        }
        View old = pageHolder.getChildCount() > 0 ? pageHolder.getChildAt(0) : null;
        if (old == null || dir == 0) {
            pageHolder.removeAllViews();
            pageHolder.addView(next);
        } else {
            float dist = dp(64);
            next.setTranslationY(dir * dist);
            next.setAlpha(0f);
            pageHolder.addView(next);
            next.animate().translationY(0f).alpha(1f).setDuration(160).start();
            final View oldRef = old;
            old.animate().translationY(-dir * dist).alpha(0f).setDuration(160)
                    .withEndAction(() -> pageHolder.removeView(oldRef))
                    .start();
        }
        if (!inputMode && !answerMode) {
            showActionsRow();
        }
    }

    /** 当前页里正在展开详情的那条；找不到或已经没详情就顺手收起来。 */
    private Memo expandedMemoFor(int page) {
        if (expandedId < 0 || page > 1) {
            return null;
        }
        List<Memo> list = page == 0 ? today() : later();
        for (Memo memo : list) {
            if (memo.id == expandedId) {
                if (memo.hasNote()) {
                    return memo;
                }
                expandedId = -1;
                return null;
            }
        }
        expandedId = -1;
        return null;
    }

    private void toggleExpand(Memo memo) {
        if (!memo.hasNote() || pageHolder == null || inputMode || answerMode) {
            return;
        }
        expandedId = expandedId == memo.id ? -1 : memo.id;
        haptic(pageHolder, HAPTIC_TAP);
        refreshPage();
    }

    private View buildTodayPage() {
        List<Memo> today = today();
        if (today.isEmpty()) {
            return emptyHint("今天没安排事");
        }
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        long now = System.currentTimeMillis();
        for (Memo memo : today) {
            rows.addView(memoRow(memo, todayLine(memo, now),
                    memo.daysLeft(now) < 0 ? URGENT : TEXT_MAIN));
        }
        return inScroll(rows);
    }

    private View buildLaterPage() {
        List<Memo> later = later();
        if (later.isEmpty()) {
            return emptyHint("没有长期计划");
        }
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        long now = System.currentTimeMillis();
        for (Memo memo : later) {
            rows.addView(memoRow(memo, laterLine(memo, now), TEXT_MAIN));
        }
        return inScroll(rows);
    }

    private View buildStashPage() {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);

        LinearLayout sub = new LinearLayout(context);
        sub.setOrientation(LinearLayout.HORIZONTAL);
        sub.setPadding(dp(2), dp(2), dp(2), dp(2));
        GradientDrawable subBg = new GradientDrawable();
        subBg.setColor(0x0F000000);
        subBg.setCornerRadius(dp(10));
        sub.setBackground(subBg);
        TextView privateTab = stashTab("私密");
        TextView ideaTab = stashTab("灵感");
        stylePill(privateTab, StashStore.KIND_PRIVATE.equals(stashKind), dp(5));
        stylePill(ideaTab, StashStore.KIND_IDEA.equals(stashKind), dp(5));
        privateTab.setOnClickListener(v -> switchStashKind(StashStore.KIND_PRIVATE));
        ideaTab.setOnClickListener(v -> switchStashKind(StashStore.KIND_IDEA));
        sub.addView(privateTab, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        sub.addView(ideaTab, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout subWrap = new LinearLayout(context);
        subWrap.setOrientation(LinearLayout.HORIZONTAL);
        subWrap.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        subLp.bottomMargin = dp(4);
        subWrap.addView(sub, subLp);
        TextView manage = new TextView(context);
        manage.setText("管理");
        manage.setTextSize(13);
        manage.setTextColor(ACCENT);
        manage.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        manage.setPadding(dp(10), dp(8), dp(2), dp(8));
        manage.setOnClickListener(v -> {
            haptic(v, HAPTIC_TAP);
            removePanel();
            Intent intent = new Intent(context, StashManageActivity.class);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        });
        subWrap.addView(manage, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        wrapLp.bottomMargin = dp(4);
        page.addView(subWrap, wrapLp);

        List<StashStore.Item> items = stash();
        if (items.isEmpty()) {
            View empty = emptyHint(StashStore.KIND_IDEA.equals(stashKind)
                    ? "灵感里还没有，底下记一条或粘贴"
                    : "私密里还没有，底下记一条或粘贴");
            page.addView(empty, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
            return page;
        }
        LinearLayout rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (StashStore.Item item : items) {
            TextView row = row(item.text, TEXT_MAIN);
            row.setText(stashRowText(item));
            row.setOnTouchListener(new StashSwipe(row, item));
            rows.addView(row);
        }
        ScrollView scroll = new ScrollView(context);
        scroll.addView(rows);
        page.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return page;
    }

    /** 暂存行：有 AI 标题就标题加粗，下面跟一行灰色原文预览；没标题就显示原文。 */
    private CharSequence stashRowText(StashStore.Item item) {
        String title = item.title == null ? "" : item.title.trim();
        if (title.isEmpty()) {
            return item.text;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        sb.append(title);
        sb.setSpan(new StyleSpan(Typeface.BOLD), 0, title.length(),
                Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        String preview = item.text.replace("\n", " ").trim();
        if (preview.length() > 60) {
            preview = preview.substring(0, 60) + "…";
        }
        if (!preview.isEmpty()) {
            sb.append("\n");
            int start = sb.length();
            sb.append(preview);
            sb.setSpan(new RelativeSizeSpan(0.82f), start, sb.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
            sb.setSpan(new ForegroundColorSpan(TEXT_DIM), start, sb.length(),
                    Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return sb;
    }

    /** 原文里已经写了时间就不再重复补一个；过期只补「过期几天」。 */
    private String todayLine(Memo memo, long now) {
        String text = memo.text;
        if (memo.timed() && !hasClock(text, memo.dueTime)) {
            text = text + " · " + Timetable.hm(memo.dueTime);
        }
        int days = memo.daysLeft(now);
        return days < 0 ? "过期 " + (-days) + " 天 · " + text : text;
    }

    private String laterLine(Memo memo, long now) {
        if (memo.dueAt <= 0) {
            return memo.text;
        }
        int days = memo.daysLeft(now);
        String date;
        if (days == 1) {
            date = "明天";
        } else if (days <= 7) {
            date = days + "天后";
        } else {
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(memo.dueAt);
            date = (c.get(Calendar.MONTH) + 1) + "月" + c.get(Calendar.DAY_OF_MONTH) + "日";
        }
        String text = memo.text;
        if (memo.timed()) {
            String hm = Timetable.hm(memo.dueTime);
            if (!hasClock(text, memo.dueTime)) {
                date = date + " " + hm;
            }
        }
        return date + " · " + text;
    }

    private boolean hasClock(String text, int minutes) {
        return text.contains(Timetable.hm(minutes))
                || text.contains(String.format(Locale.CHINA, "%d:%02d",
                minutes / 60, minutes % 60));
    }

    /** 能滑走的条目：右滑 = 办结，左滑 = 删除；有详情时点一下展开/收起，没详情时点一下改标题。 */
    private View memoRow(Memo memo, String text, int color) {
        boolean hasNote = memo.hasNote();
        boolean expanded = hasNote && memo.id == expandedId;
        LinearLayout item = new LinearLayout(context);
        item.setOrientation(LinearLayout.VERTICAL);

        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        TextView label = row(text, color);
        header.addView(label, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (memo.ring) {
            TextView bell = actionText("响铃", TEXT_DIM);
            header.addView(bell);
        }
        if (StartReminder.isLongTask(memo)) {
            TextView start = actionText(StartReminder.isStarted(context, memo.id) ? "已开始" : "开始做", ACCENT);
            start.setPadding(dp(8), dp(6), dp(4), dp(6));
            start.setOnClickListener(v -> {
                StartReminder.markStarted(context, memo.id, !StartReminder.isStarted(context, memo.id));
                refreshPage();
            });
            header.addView(start);
        }
        if (hasNote) {
            TextView arrow = new TextView(context);
            arrow.setText(expanded ? "▴" : "▾");
            arrow.setTextColor(TEXT_DIM);
            arrow.setTextSize(11);
            arrow.setPadding(dp(8), 0, dp(2), 0);
            header.addView(arrow);
        }
        item.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        if (expanded) {
            TextView drawer = new TextView(context);
            drawer.setText(memo.note.trim());
            drawer.setTextColor(0xFF55565C);
            drawer.setTextSize(13);
            drawer.setLineSpacing(dp(2), 1f);
            drawer.setPadding(dp(2), 0, dp(6), dp(10));
            item.addView(drawer, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        item.setTag("memo_row");
        item.setOnTouchListener(new RowSwipe(item, memo));
        return item;
    }

    private void onMemoTap(Memo memo) {
        if (memo.hasNote()) {
            toggleExpand(memo);
        } else {
            editMemo(memo);
        }
    }

    private TextView row(String text, int color) {
        TextView row = new TextView(context);
        row.setText(text);
        row.setTextColor(color);
        row.setTextSize(15);
        row.setMaxLines(2);
        row.setEllipsize(TextUtils.TruncateAt.END);
        row.setPadding(0, dp(6), 0, dp(6));
        return row;
    }

    private View emptyHint(String text) {
        FrameLayout wrap = new FrameLayout(context);
        TextView empty = new TextView(context);
        empty.setText(text);
        empty.setTextColor(TEXT_DIM);
        empty.setTextSize(14);
        empty.setGravity(Gravity.CENTER);
        wrap.addView(empty, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        return wrap;
    }

    private View inScroll(View content) {
        ScrollView scroll = new ScrollView(context);
        scroll.addView(content);
        return scroll;
    }

    /** 数据变了原地重画当前页（不走翻页动画），标题和球上的数字一起更新。 */
    private void refreshPage() {
        if (pageHolder == null || currentPage < 0 || answerMode) {
            return;
        }
        int page = currentPage;
        currentPage = -1;
        showPage(page);
    }

    // ---- AI 条 ----

    /** 平时那行「问 AI」；收起时整行不显示，展开但关了 AI 时只留一个 > 收起按钮。 */
    private void showAiRow() {
        if (aiHolder == null) {
            return;
        }
        if (!controlsOpen) {
            aiHolder.setVisibility(View.GONE);
            return;
        }
        aiHolder.setVisibility(View.VISIBLE);
        aiHolder.removeAllViews();
        boolean enabled = prefs.getBoolean("ai_enabled", true);
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        if (!enabled) {
            row.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            row.addView(collapseToggle(), new LinearLayout.LayoutParams(dp(36), dp(36)));
            aiHolder.addView(row);
            return;
        }
        GradientDrawable aiBg = new GradientDrawable();
        aiBg.setColor(0xCCFFFFFF);
        aiBg.setCornerRadius(dp(12));
        aiBg.setStroke(dp(1), 0x14000000);
        row.setBackground(aiBg);
        row.setPadding(dp(12), dp(1), dp(2), dp(1));
        TextView label = actionText("问 AI：课表、安排，或让我记一条…", ACCENT);
        label.setTypeface(Typeface.DEFAULT);
        label.setTextSize(13);
        label.setSingleLine();
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(0, dp(9), 0, dp(9));
        label.setOnClickListener(v -> {
            haptic(v, HAPTIC_TAP);
            showAskInput();
        });
        row.addView(label, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(collapseToggle(), new LinearLayout.LayoutParams(dp(36), dp(36)));
        aiHolder.addView(row);
    }

    /** 展开时问 AI 行最右边的 >：点一下把下方三块收起来。 */
    private TextView collapseToggle() {
        TextView toggle = new TextView(context);
        toggle.setText(">");
        toggle.setTextColor(ACCENT);
        toggle.setTextSize(17);
        toggle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toggle.setGravity(Gravity.CENTER);
        toggle.setContentDescription("收起底部操作");
        toggle.setOnClickListener(v -> {
            haptic(v, HAPTIC_TAP);
            setControlsOpen(false);
        });
        return toggle;
    }

    /** 收起时面板右下角的小圆按钮 <：点一下展开模式条、问 AI 和底部操作。 */
    private TextView expandToggle() {
        TextView toggle = new TextView(context);
        toggle.setText("<");
        toggle.setTextColor(ACCENT);
        toggle.setTextSize(17);
        toggle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        toggle.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0xFFFFFFFF);
        bg.setStroke(dp(1), 0x14000000);
        toggle.setBackground(bg);
        toggle.setElevation(dp(2));
        toggle.setContentDescription("展开底部操作");
        toggle.setOnClickListener(v -> {
            haptic(v, HAPTIC_TAP);
            setControlsOpen(true);
        });
        return toggle;
    }

    /** 点开 AI：面板上移、内容区收小，键盘不盖输入框。 */
    private void showAskInput() {
        if (aiHolder == null || bottomHolder == null) {
            return;
        }
        askSeq++;
        flushPendingDelete();
        expandedId = -1;
        inputMode = true;
        bottomHolder.setVisibility(View.GONE);
        setPanelTopMargin(dp(24));
        setPageHeight(dp(96));
        aiHolder.removeAllViews();

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final EditText input = new EditText(context);
        input.setHint("问课表、安排，或让我记一条");
        input.setTextSize(15);
        input.setSingleLine();
        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean done = actionId == EditorInfo.IME_ACTION_DONE;
            boolean enter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (done || enter) {
                sendAsk(input);
                return true;
            }
            return false;
        });
        row.addView(input, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView send = actionText("问", ACCENT);
        send.setGravity(Gravity.END);
        send.setOnClickListener(v -> sendAsk(input));
        row.addView(send);

        TextView cancel = actionText("×", TEXT_DIM);
        cancel.setPadding(dp(10), dp(8), 0, dp(8));
        cancel.setOnClickListener(v -> {
            leaveInputMode();
            if (answerMode) {
                exitAnswer();
            } else {
                refreshPage();
            }
        });
        row.addView(cancel);

        aiHolder.addView(row);
        setPanelFocusable(true);
        input.requestFocus();
        showIme(input);
    }

    private void sendAsk(EditText input) {
        String question = input.getText().toString().trim();
        if (question.isEmpty()) {
            return;
        }
        final int seq = ++askSeq;
        haptic(input, HAPTIC_TAP);
        leaveInputMode();
        showAnswer("正在问 AI…", null, null, 0);
        showThinkingRow();

        AiAssistant.ask(context, question, result -> {
            if (seq != askSeq || panel == null) {
                return;
            }
            if (result.error != null) {
                showAnswer(errorText(result.error), null, result.error, 0);
                haptic(aiHolder, HAPTIC_FAIL);
                return;
            }
            List<Memo> beforeMemos = new MemoStore(context).load();
            List<StashStore.Item> beforeStash = new StashStore(context).load();
            AiAssistant.Created created = AiAssistant.createMemos(context, result.items);
            AiAssistant.OpsApplied applied = AiAssistant.applyOps(context, result.ops);
            int memoriesChanged = AiMemory.applyUpdates(context, result.memoryUpdates, question);
            String text = result.answer;
            if (text.isEmpty()) {
                if (applied.changed > 0) {
                    text = "改好了。";
                } else {
                    text = created.memos.isEmpty() ? "没听明白，换个说法再试。" : "记好了。";
                }
            }
            if (created.skipped > 0) {
                text += "\n有 " + created.skipped + " 条时间没说清，没记。";
            }
            if (created.merged > 0) text += "\n" + created.merged + " 条已有记录已合并，没有重复添加。";
            if (applied.progressChanged > 0) text += "\n已更新 " + applied.progressChanged + " 条开始状态，可点任务旁的开始按钮切换。";
            int ringing = 0;
            for (Memo memo : created.memos) if (memo.ring) ringing++;
            if (ringing > 0) {
                text += "\n已安排 " + ringing + " 条 POP 到点响铃（不在系统时钟里）。";
                android.app.AlarmManager am = context.getSystemService(android.app.AlarmManager.class);
                if (android.os.Build.VERSION.SDK_INT >= 31 && am != null && !am.canScheduleExactAlarms())
                    text += "\n尚未允许精确闹钟，可能延迟；请在系统设置允许。";
                if (!Notifications.canPost(context)) text += "\n通知权限未开启，请先在系统设置允许通知。";
            }
            if (memoriesChanged > 0) text += "\n已更新 " + memoriesChanged + " 条记忆，可在 AI 记忆库查看或删除。";
            if (applied.changed > 0) {
                lastOpsNote = "已改 " + applied.changed + " 条数据。";
                text += "\n" + lastOpsNote;
            }
            if (applied.skipped > 0) {
                text += "\n有 " + applied.skipped + " 个操作没做（对不上 id 或格式不对）。";
            }
            lastCreated = created.memos;
            lastBeforeMemos = beforeMemos;
            lastBeforeStash = beforeStash;
            lastOpsChanged = applied.changed;
            boolean problem = created.skipped > 0 || applied.skipped > 0;
            showAnswer(text, created.memos, null, created.skipped);
            new AiChatStore(context).add(question, text);
            updateCount();
            haptic(aiHolder, problem ? HAPTIC_FAIL : HAPTIC_OK);
        });
    }

    private void showThinkingRow() {
        if (aiHolder == null) {
            return;
        }
        aiHolder.setVisibility(View.VISIBLE);
        aiHolder.removeAllViews();
        TextView row = actionText("AI 正在想…", TEXT_DIM);
        row.setTypeface(Typeface.DEFAULT);
        row.setTextSize(13);
        row.setPadding(dp(2), dp(8), dp(2), dp(8));
        aiHolder.addView(row);
    }

    /** 回答卡：替换条目区，模式按钮留着；点模式或「回列表」回原页。 */
    private void showAnswer(String text, List<Memo> created, String error, int skipped) {
        if (pageHolder == null || bottomHolder == null) {
            return;
        }
        answerMode = true;
        currentPage = -1;
        if (created == null) {
            lastCreated.clear();
            lastBeforeMemos = null;
            lastBeforeStash = null;
            lastOpsChanged = 0;
            lastOpsNote = "";
        }
        title.setText("问 AI");
        styleMode(modeToday, false);
        styleMode(modeLater, false);
        styleMode(modeStash, false);
        setPageHeight(dp(230));
        pageHolder.removeAllViews();

        ScrollView scroll = new ScrollView(context);
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(2);
        column.setPadding(pad, 0, pad, dp(4));

        LinearLayout answerHead = new LinearLayout(context);
        answerHead.setOrientation(LinearLayout.HORIZONTAL);
        answerHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = actionText("‹ 回列表", TEXT_DIM);
        back.setTypeface(Typeface.DEFAULT);
        back.setTextSize(13);
        back.setPadding(0, 0, 0, dp(8));
        back.setOnClickListener(v -> {
            haptic(v, HAPTIC_TAP);
            exitAnswer();
        });
        answerHead.addView(back, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView fresh = actionText("新对话", ACCENT);
        fresh.setTypeface(Typeface.DEFAULT);
        fresh.setTextSize(13);
        fresh.setPadding(dp(8), 0, dp(2), dp(8));
        fresh.setOnClickListener(v -> {
            haptic(v, HAPTIC_TAP);
            new AiChatStore(context).clear();
            Toast.makeText(context, "开始新对话了", Toast.LENGTH_SHORT).show();
        });
        answerHead.addView(fresh);
        column.addView(answerHead);

        TextView answer = new TextView(context);
        answer.setText(text);
        answer.setTextColor(TEXT_MAIN);
        answer.setTextSize(15);
        answer.setLineSpacing(dp(3), 1f);
        answer.setTextIsSelectable(true);
        column.addView(answer);

        createdView = null;
        undoView = null;
        boolean hasCreated = created != null && !created.isEmpty();
        boolean hasOps = lastOpsChanged > 0;
        if (hasCreated || hasOps) {
            createdView = new TextView(context);
            createdView.setTextColor(TEXT_DIM);
            createdView.setTextSize(13);
            createdView.setLineSpacing(dp(2), 1f);
            StringBuilder sb = new StringBuilder();
            if (hasCreated) {
                sb.append("已记：");
                long now = System.currentTimeMillis();
                for (Memo memo : created) {
                    String label = memo.dueLabel(now);
                    sb.append("\n· ").append(memo.text);
                    if (label != null) {
                        sb.append("  ").append(label);
                    }
                }
            }
            if (hasOps) {
                if (sb.length() > 0) {
                    sb.append("\n");
                }
                sb.append(lastOpsNote);
            }
            createdView.setText(sb.toString());
            createdView.setPadding(0, dp(10), 0, dp(2));
            column.addView(createdView);

            undoView = actionText("撤销刚才的操作", ACCENT);
            undoView.setTypeface(Typeface.DEFAULT);
            undoView.setTextSize(13);
            undoView.setOnClickListener(v -> undoCreated());
            column.addView(undoView);
        }

        if ("no_key".equals(error)) {
            TextView settings = actionText("去设置填 key", ACCENT);
            settings.setTypeface(Typeface.DEFAULT);
            settings.setTextSize(13);
            settings.setOnClickListener(v -> openSettings());
            column.addView(settings);
        }

        scroll.addView(column);
        pageHolder.addView(scroll);
        showAiRow();
        if (bottomHolder.getVisibility() != View.VISIBLE) {
            bottomHolder.setVisibility(View.VISIBLE);
            showActionsRow();
        }
    }

    private void clearAnswer() {
        if (!answerMode) {
            return;
        }
        answerMode = false;
        lastCreated.clear();
        lastBeforeMemos = null;
        lastBeforeStash = null;
        lastOpsChanged = 0;
        lastOpsNote = "";
        createdView = null;
        undoView = null;
        if (pageHolder != null) {
            pageHolder.removeAllViews();
        }
        currentPage = -1;
        showAiRow();
        showActionsRow();
    }

    private void exitAnswer() {
        if (!answerMode) {
            return;
        }
        clearAnswer();
        showPage(0);
    }

    private void undoCreated() {
        if (lastBeforeMemos == null && lastCreated.isEmpty()) {
            return;
        }
        MemoStore store = new MemoStore(context);
        if (lastBeforeMemos != null) {
            // 有完整快照（AI 改/删/办完过数据）：整库回到操作前，最稳妥。
            for (Memo memo : store.load()) {
                ReminderScheduler.cancel(context, memo);
            }
            store.save(new ArrayList<>(lastBeforeMemos));
            if (lastBeforeStash != null) {
                new StashStore(context).save(new ArrayList<>(lastBeforeStash));
            }
            ReminderScheduler.scheduleAll(context);
            lastBeforeMemos = null;
            lastBeforeStash = null;
            lastOpsChanged = 0;
            lastOpsNote = "";
            MemoStore.notifyChanged();
            lastCreated.clear();
            updateCount();
            if (createdView != null) {
                createdView.setText("已撤销");
            }
            if (undoView != null) {
                undoView.setVisibility(View.GONE);
            }
            haptic(aiHolder, HAPTIC_OK);
            return;
        }
        List<Memo> all = new ArrayList<>(store.load());
        for (Memo created : lastCreated) {
            for (int i = all.size() - 1; i >= 0; i--) {
                if (all.get(i).id == created.id) {
                    all.remove(i);
                    break;
                }
            }
            ReminderScheduler.cancel(context, created);
        }
        store.save(all);
        MemoStore.notifyChanged();
        lastCreated.clear();
        updateCount();
        if (createdView != null) {
            createdView.setText("已撤销");
        }
        if (undoView != null) {
            undoView.setVisibility(View.GONE);
        }
        haptic(aiHolder, HAPTIC_OK);
    }

    private String errorText(String error) {
        if ("no_key".equals(error)) {
            return "还没填 DeepSeek key。\n去设置 → AI 助理里填上就能用。";
        }
        if ("network".equals(error)) {
            return "网络没通，AI 没回话。\n再问一次试试。";
        }
        return "AI 回的话没读懂。\n换个说法再试。";
    }

    private void openSettings() {
        removePanel();
        Intent intent = new Intent(context, SettingsActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    /** 浮窗里直接拍照识别：复用「截图记一条」页的相机/识别/勾选确认流程。 */
    private void openCamera() {
        flushPendingDelete();
        removePanel();
        Intent intent = new Intent(context, ShareActivity.class);
        intent.setAction(ShareActivity.ACTION_CAMERA);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            context.startActivity(intent);
        } catch (Exception e) {
            Ui.warn(context, "打不开拍照页，去主界面点「选图」试试");
        }
    }

    // ---- 底部：全部 / 记一条 ⇄ 输入框 ----

    private void showActionsRow() {
        if (bottomHolder == null) {
            return;
        }
        if (pendingDelete != null && pendingDeleteMemo != null) {
            showUndoBar(pendingDeleteMemo.text, false);
            return;
        }
        if (pendingStashDelete != null && pendingStashDeleteItem != null) {
            showUndoBar(pendingStashDeleteItem.text, true);
            return;
        }
        bottomHolder.setVisibility(View.VISIBLE);
        bottomHolder.removeAllViews();
        if (!controlsOpen) {
            LinearLayout openRow = new LinearLayout(context);
            openRow.setOrientation(LinearLayout.HORIZONTAL);
            openRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            openRow.setPadding(0, dp(2), dp(2), dp(2));
            openRow.addView(expandToggle(), new LinearLayout.LayoutParams(dp(40), dp(40)));
            bottomHolder.addView(openRow);
            return;
        }
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);

        TextView all = actionText("全部 →", TEXT_DIM);
        all.setOnClickListener(v -> {
            removePanel();
            openMain(false);
        });
        actions.addView(all, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (currentPage == 2) {
            TextView paste = actionText("粘贴", ACCENT);
            paste.setPadding(0, dp(8), dp(14), dp(2));
            paste.setOnClickListener(v -> pasteStash());
            actions.addView(paste);
        }

        TextView pick = actionText("拍照", ACCENT);
        pick.setPadding(0, dp(8), dp(14), dp(2));
        pick.setOnClickListener(v -> openCamera());
        actions.addView(pick);

        TextView add = actionText("＋ 记一条", ACCENT);
        add.setGravity(Gravity.END);
        add.setOnClickListener(v -> showAddRow());
        actions.addView(add, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        bottomHolder.addView(actions);
    }

    /** 直接在面板里写一条：面板得先拿到焦点，键盘才起得来。 */
    private void showAddRow() {
        if (bottomHolder == null) {
            return;
        }
        askSeq++;
        flushPendingDelete();
        if (answerMode) {
            answerMode = false;
            lastCreated.clear();
            lastBeforeMemos = null;
            lastBeforeStash = null;
            lastOpsChanged = 0;
            lastOpsNote = "";
            createdView = null;
            undoView = null;
            if (pageHolder != null) {
                pageHolder.removeAllViews();
            }
            currentPage = -1;
        }
        bottomHolder.setVisibility(View.VISIBLE);
        bottomHolder.removeAllViews();
        if (aiHolder != null) {
            aiHolder.setVisibility(View.GONE);
        }
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final EditText input = new EditText(context);
        // 哪页记的归哪页：今天页默认今天到期，以后页和暂存页默认不设时间；写了日期以日期为准。
        if (currentPage == 2) {
            input.setHint(StashStore.KIND_IDEA.equals(stashKind)
                    ? "写一句灵感，AI 会起标题"
                    : "写一句私密暂存，不发给 AI");
        } else if (currentPage == 1) {
            input.setHint("写一句，回车就存（不设时间）");
        } else {
            input.setHint("写一句，回车就存（默认今天）");
        }
        input.setTextSize(15);
        input.setSingleLine();
        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean done = actionId == EditorInfo.IME_ACTION_DONE;
            boolean enter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (done || enter) {
                commitAdd(input);
                return true;
            }
            return false;
        });
        row.addView(input, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView save = actionText("存", ACCENT);
        save.setGravity(Gravity.END);
        save.setOnClickListener(v -> commitAdd(input));
        row.addView(save);

        bottomHolder.addView(row);
        enterInputMode(input);
    }

    private void commitAdd(EditText input) {
        flushPendingDelete();
        String text = input.getText().toString().trim();
        int page = currentPage;
        if (!text.isEmpty()) {
            if (page == 2) {
                addStash(text);
            } else {
                long now = System.currentTimeMillis();
                long dueAt = page == 0 ? Memo.dayOffset(0) : 0L;
                Memo memo = new Memo(now, text, false, now, 0L, 0L, dueAt);
                LocalParser.apply(memo, text, now);
                memo.ring = memo.timed() && !memo.early && (text.contains("提醒") || text.contains("闹钟") || text.contains("叫醒"));
                if (memo.dueAt <= 0 && page == 0) {
                    memo.dueAt = Memo.dayOffset(0);
                }
                MemoStore store = new MemoStore(context);
                List<Memo> all = new ArrayList<>(store.load());
                Memo existing = MemoDedup.find(all, memo);
                if (existing != null) {
                    MemoDedup.merge(existing, memo);
                    memo = existing;
                    Toast.makeText(context, "这件事已记着，已合并", Toast.LENGTH_SHORT).show();
                } else {
                    all.add(0, memo);
                }
                store.save(all);
                if (memo.timed()) {
                    ReminderScheduler.scheduleNext(context, memo);
                }
                MemoStore.notifyChanged();
            }
        }
        leaveInputMode();
        setControlsOpen(false);
        refreshPage();
        updateCount();
        haptic(bottomHolder, HAPTIC_OK);
    }

    private void addStash(String text) {
        long now = System.currentTimeMillis();
        StashStore store = new StashStore(context);
        List<StashStore.Item> items = new ArrayList<>(store.load());
        long id = now;
        for (StashStore.Item item : items) {
            if (item.id == id) {
                id++;
            }
        }
        StashStore.Item added = new StashStore.Item(id, text, now, stashKind, "");
        items.add(0, added);
        store.save(items);
        // 只有灵感才让 AI 起标题；私密绝不发给 AI。
        if (StashStore.KIND_IDEA.equals(stashKind)) {
            summarizeStashTitle(added);
        }
    }

    private void summarizeStashTitle(StashStore.Item item) {
        if (prefs.getString("deepseek_key", "").trim().isEmpty()) {
            return;
        }
        AiAssistant.summarizeTitle(context, item.text, title -> {
            if (title == null || title.trim().isEmpty()) {
                return;
            }
            StashStore store = new StashStore(context);
            List<StashStore.Item> all = store.load();
            boolean found = false;
            for (StashStore.Item it : all) {
                if (it.id == item.id && StashStore.KIND_IDEA.equals(it.kind)) {
                    it.title = title.trim();
                    found = true;
                    break;
                }
            }
            if (!found) {
                return;
            }
            store.save(all);
            if (panel != null && currentPage == 2 && StashStore.KIND_IDEA.equals(stashKind)) {
                refreshPage();
            }
        });
    }

    /** 暂存里的字点一下就复制；剪贴板读不到就打开输入框让用户长按粘贴。 */
    private void pasteStash() {
        if (currentPage != 2) {
            return;
        }
        flushPendingDelete();
        // 悬浮窗拿到焦点后系统才允许读剪贴板
        setPanelFocusable(true);
        if (bottomHolder != null) {
            bottomHolder.postDelayed(this::pasteFromClipboard, 120);
        }
    }

    private void pasteFromClipboard() {
        if (panel == null) {
            return;
        }
        if (currentPage != 2) {
            setPanelFocusable(false);
            return;
        }
        String text = readClipboard();
        if (text != null) {
            text = text.trim();
        }
        if (text != null && !text.isEmpty()) {
            setPanelFocusable(false);
            addStash(text);
            haptic(bottomHolder, HAPTIC_OK);
            Toast.makeText(context, "粘好了", Toast.LENGTH_SHORT).show();
            setControlsOpen(false);
            refreshPage();
        } else {
            setPanelFocusable(false);
            haptic(bottomHolder, HAPTIC_FAIL);
            Toast.makeText(context, "没读到剪贴板，长按输入框粘贴", Toast.LENGTH_SHORT).show();
            showAddRow();
        }
    }

    private String readClipboard() {
        try {
            ClipboardManager cm =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                return null;
            }
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) {
                return null;
            }
            ClipData.Item item = clip.getItemAt(0);
            CharSequence cs = item.getText();
            if (cs == null) {
                cs = item.coerceToText(context);
            }
            return cs == null ? null : cs.toString();
        } catch (Exception e) {
            return null;
        }
    }

    private void copyStash(StashStore.Item item) {
        try {
            ClipboardManager cm =
                    (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                return;
            }
            cm.setPrimaryClip(ClipData.newPlainText("暂存", item.text));
            haptic(ball, HAPTIC_OK);
            Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(context, "复制失败", Toast.LENGTH_SHORT).show();
        }
    }

    /** 点条目原地改：写错了不用删掉重写一条。 */
    private void editMemo(Memo memo) {
        if (bottomHolder == null) {
            return;
        }
        askSeq++;
        flushPendingDelete();
        if (answerMode) {
            answerMode = false;
            lastCreated.clear();
            createdView = null;
            undoView = null;
            if (pageHolder != null) {
                pageHolder.removeAllViews();
            }
            currentPage = -1;
        }
        bottomHolder.setVisibility(View.VISIBLE);
        bottomHolder.removeAllViews();
        if (aiHolder != null) {
            aiHolder.setVisibility(View.GONE);
        }
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        final EditText input = new EditText(context);
        input.setText(memo.text);
        input.setSelection(input.getText().length());
        input.setTextSize(15);
        input.setSingleLine();
        input.setOnEditorActionListener((v, actionId, event) -> {
            boolean done = actionId == EditorInfo.IME_ACTION_DONE;
            boolean enter = event != null
                    && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN;
            if (done || enter) {
                commitEdit(memo, input);
                return true;
            }
            return false;
        });
        row.addView(input, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView save = actionText("存", ACCENT);
        save.setGravity(Gravity.END);
        save.setOnClickListener(v -> commitEdit(memo, input));
        row.addView(save);

        bottomHolder.addView(row);
        enterInputMode(input);
    }

    private void commitEdit(Memo memo, EditText input) {
        String text = input.getText().toString().trim();
        if (!text.isEmpty() && !text.equals(memo.text)) {
            MemoStore store = new MemoStore(context);
            List<Memo> all = new ArrayList<>(store.load());
            for (Memo m : all) {
                if (m.id == memo.id) {
                    m.text = text;
                    break;
                }
            }
            store.save(all);
            MemoStore.notifyChanged();
        }
        leaveInputMode();
        showActionsRow();
        refreshPage();
        updateCount();
    }

    private void enterInputMode(EditText input) {
        expandedId = -1;
        inputMode = true;
        setPanelTopMargin(dp(24));
        setPageHeight(dp(96));
        setPanelFocusable(true);
        input.requestFocus();
        showIme(input);
    }

    /** 悬浮窗刚拿到焦点时系统还没准备好接键盘，稍等一下再叫。 */
    private void showIme(EditText input) {
        input.postDelayed(() -> {
            if (panel == null || !input.isAttachedToWindow()) {
                return;
            }
            input.requestFocus();
            InputMethodManager imm =
                    (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null) {
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            }
        }, 250);
    }

    private void leaveInputMode() {
        if (!inputMode) {
            return;
        }
        inputMode = false;
        if (bottomHolder != null) {
            bottomHolder.setVisibility(View.VISIBLE);
        }
        setPanelTopMargin(normalTopMargin);
        setPanelFocusable(false);
        if (panel != null) {
            InputMethodManager imm =
                    (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
            View focus = panel.findFocus();
            if (imm != null && focus != null) {
                imm.hideSoftInputFromWindow(focus.getWindowToken(), 0);
            }
        }
        showAiRow();
    }

    private void setPageHeight(int height) {
        if (pageHolder == null) {
            return;
        }
        ViewGroup.LayoutParams params = pageHolder.getLayoutParams();
        params.height = height;
        pageHolder.setLayoutParams(params);
    }

    private void setPanelTopMargin(int top) {
        if (boxView == null) {
            return;
        }
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) boxView.getLayoutParams();
        if (params != null) {
            params.topMargin = top;
            boxView.setLayoutParams(params);
        }
    }

    /** 面板平时不吃焦点（免得挡后面的 App），要打字时临时放开。 */
    private void setPanelFocusable(boolean focusable) {
        if (panel == null) {
            return;
        }
        WindowManager.LayoutParams params = (WindowManager.LayoutParams) panel.getLayoutParams();
        params.flags = focusable
                ? WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        params.softInputMode = focusable
                ? WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
                : WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN;
        try {
            wm.updateViewLayout(panel, params);
        } catch (Exception ignored) {
        }
    }

    // ---- 条目滑走：右滑办结，左滑删除 ----

    private void applyRowAction(Memo memo, boolean done) {
        flushPendingDelete();
        if (memo.id == expandedId) {
            expandedId = -1;
        }
        MemoStore store = new MemoStore(context);
        List<Memo> all = new ArrayList<>(store.load());
        boolean found = false;
        if (done) {
            for (Memo m : all) {
                if (m.id == memo.id) {
                    long now = System.currentTimeMillis();
                    boolean kept = m.rollRepeatForward(Math.max(now, m.remindAt()));
                    if (!kept) {
                        m.doneAt = now;
                    }
                    found = true;
                    break;
                }
            }
        } else {
            for (int i = 0; i < all.size(); i++) {
                if (all.get(i).id == memo.id) {
                    all.remove(i);
                    found = true;
                    break;
                }
            }
        }
        if (found && done) {
            store.save(all);
            ReminderScheduler.cancel(context, memo);
            for (Memo saved : all) {
                if (saved.id == memo.id && !saved.isDone()) {
                    ReminderScheduler.scheduleNext(context, saved);
                    break;
                }
            }
            MemoStore.notifyChanged();
            haptic(ball, HAPTIC_OK);
            Toast.makeText(context, "办完了：" + memo.text, Toast.LENGTH_SHORT).show();
        } else if (found) {
            // 删除先不落盘：底部给 5 秒后悔时间，点「撤销」就当没删过
            ReminderScheduler.cancel(context, memo);
            pendingDelete = all;
            pendingDeleteId = memo.id;
            pendingDeleteMemo = memo;
            haptic(ball, HAPTIC_TAP);
            showUndoBar(memo.text, false);
        }
        updateCount();
        refreshPage();
    }

    private void applyStashDelete(StashStore.Item item) {
        flushPendingDelete();
        StashStore store = new StashStore(context);
        List<StashStore.Item> all = new ArrayList<>(store.load());
        boolean found = false;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).id == item.id) {
                all.remove(i);
                found = true;
                break;
            }
        }
        if (!found) {
            return;
        }
        pendingStashDelete = all;
        pendingStashDeleteId = item.id;
        pendingStashDeleteItem = item;
        haptic(ball, HAPTIC_TAP);
        showUndoBar(item.text, true);
        refreshPage();
    }

    /** 删除后的后悔条，5 秒内点「撤销」即可，超时才真正写进存储。 */
    private void showUndoBar(String text, boolean stash) {
        // 面板可能刚好被关掉；删除仍要按时落盘，不能因为没地方画就不收尾。
        ui.removeCallbacks(commitUndo);
        ui.postDelayed(commitUndo, 5000);
        if (bottomHolder == null) {
            return;
        }
        bottomHolder.setVisibility(View.VISIBLE);
        bottomHolder.removeAllViews();
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView tip = actionText("删掉了：" + text, TEXT_DIM);
        tip.setSingleLine();
        tip.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(tip, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView undo = actionText("撤销", ACCENT);
        undo.setPadding(dp(12), dp(6), 0, dp(6));
        undo.setOnClickListener(v -> {
            if (stash) {
                undoStashDelete();
            } else {
                undoDelete();
            }
        });
        row.addView(undo);

        TextView add = actionText("＋ 记一条", ACCENT);
        add.setPadding(dp(12), dp(6), 0, dp(6));
        add.setOnClickListener(v -> showAddRow());
        row.addView(add);

        bottomHolder.addView(row);
        ui.removeCallbacks(commitUndo);
        ui.postDelayed(commitUndo, 5000);
    }

    private final Runnable commitUndo = new Runnable() {
        @Override
        public void run() {
            commitPendingDelete();
            if (panel != null) {
                refreshPage();
                updateCount();
                showActionsRow();
            }
        }
    };

    private void undoDelete() {
        ui.removeCallbacks(commitUndo);
        Memo memo = pendingDeleteMemo;
        pendingDelete = null; // 存储里本来就没删，丢掉内存里的删除结果就行
        pendingDeleteId = -1;
        pendingDeleteMemo = null;
        if (memo != null && memo.timed()) {
            ReminderScheduler.scheduleNext(context, memo);
        }
        if (bottomHolder != null) {
            showActionsRow();
        }
        refreshPage();
        updateCount();
        haptic(ball, HAPTIC_OK);
        Toast.makeText(context, "已恢复", Toast.LENGTH_SHORT).show();
    }

    private void undoStashDelete() {
        ui.removeCallbacks(commitUndo);
        pendingStashDelete = null;
        pendingStashDeleteId = -1;
        pendingStashDeleteItem = null;
        if (bottomHolder != null) {
            showActionsRow();
        }
        refreshPage();
        haptic(ball, HAPTIC_OK);
        Toast.makeText(context, "已恢复", Toast.LENGTH_SHORT).show();
    }

    private void commitPendingDelete() {
        if (pendingDelete != null) {
            new MemoStore(context).save(pendingDelete);
            MemoStore.notifyChanged();
            pendingDelete = null;
            pendingDeleteId = -1;
            pendingDeleteMemo = null;
        }
        if (pendingStashDelete != null) {
            new StashStore(context).save(pendingStashDelete);
            pendingStashDelete = null;
            pendingStashDeleteId = -1;
            pendingStashDeleteItem = null;
        }
    }

    /** 要写别的数据前先把删除落盘，免得两次保存互相覆盖。 */
    private void flushPendingDelete() {
        if (pendingDelete != null || pendingStashDelete != null) {
            ui.removeCallbacks(commitUndo);
            commitPendingDelete();
        }
    }

    /**
     * 条目的横滑手势：跟着手指走，松手过阈值就飞出去办结/删除，不过就弹回来。
     * 手指一开始是竖着动的，本次就彻底放弃横滑，交给列表滚或翻页，避免误删。
     */
    private class RowSwipe implements View.OnTouchListener {

        private final View row;
        private final Memo memo;
        private float startX;
        private float startY;
        private boolean swiping;
        /** 判定成竖滑了，这次不再接管 */
        private boolean vertical;

        RowSwipe(View row, Memo memo) {
            this.row = row;
            this.memo = memo;
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getRawX();
                    startY = event.getRawY();
                    swiping = false;
                    vertical = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - startX;
                    float dy = event.getRawY() - startY;
                    if (!swiping) {
                        if (vertical) {
                            return true;
                        }
                        // 先竖着动了：这算滚动，不是删
                        if (Math.abs(dy) > dp(10) && Math.abs(dy) >= Math.abs(dx)) {
                            vertical = true;
                            return true;
                        }
                        if (Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            swiping = true;
                            row.getParent().requestDisallowInterceptTouchEvent(true);
                        } else {
                            return true;
                        }
                    }
                    row.setTranslationX(dx);
                    row.setAlpha(Math.max(0.35f, 1f - Math.abs(dx) / dp(200)));
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (vertical) {
                        return true;
                    }
                    if (!swiping) {
                        // 没滑动就是一次点击：有详情展开看，没详情改内容
                        onMemoTap(memo);
                        return true;
                    }
                    final float dx = event.getRawX() - startX;
                    // 方向卡严之后，确认距离可以短一些，甩一下就删
                    if (Math.abs(dx) > dp(72)) {
                        final boolean done = dx > 0;
                        haptic(row, HAPTIC_TAP);
                        row.animate()
                                .translationX(dx > 0 ? screenWidth * 0.5f : -screenWidth * 0.5f)
                                .alpha(0f)
                                .setDuration(140)
                                .withEndAction(() -> applyRowAction(memo, done))
                                .start();
                    } else {
                        row.animate().translationX(0f).alpha(1f).setDuration(120).start();
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    // 列表抢去竖滚了，把条目摆回原位。
                    row.animate().translationX(0f).alpha(1f).setDuration(120).start();
                    return true;
                default:
                    return true;
            }
        }
    }

    /**
     * 暂存条目的手势：点一下复制；左滑删除（右滑只弹回去）。
     * 先竖着动就当滚动，不抢。
     */
    private class StashSwipe implements View.OnTouchListener {

        private final View row;
        private final StashStore.Item item;
        private float startX;
        private float startY;
        private boolean swiping;
        private boolean vertical;

        StashSwipe(View row, StashStore.Item item) {
            this.row = row;
            this.item = item;
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = event.getRawX();
                    startY = event.getRawY();
                    swiping = false;
                    vertical = false;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - startX;
                    float dy = event.getRawY() - startY;
                    if (!swiping) {
                        if (vertical) {
                            return true;
                        }
                        if (Math.abs(dy) > dp(10) && Math.abs(dy) >= Math.abs(dx)) {
                            vertical = true;
                            return true;
                        }
                        if (Math.abs(dx) > dp(16) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                            swiping = true;
                            row.getParent().requestDisallowInterceptTouchEvent(true);
                        } else {
                            return true;
                        }
                    }
                    row.setTranslationX(dx);
                    row.setAlpha(Math.max(0.35f, 1f - Math.abs(dx) / dp(200)));
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    if (vertical) {
                        return true;
                    }
                    if (!swiping) {
                        copyStash(item);
                        return true;
                    }
                    float dx = event.getRawX() - startX;
                    if (dx < -dp(72)) {
                        haptic(row, HAPTIC_TAP);
                        row.animate()
                                .translationX(-screenWidth * 0.5f)
                                .alpha(0f)
                                .setDuration(140)
                                .withEndAction(() -> applyStashDelete(item))
                                .start();
                    } else {
                        row.animate().translationX(0f).alpha(1f).setDuration(120).start();
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    row.animate().translationX(0f).alpha(1f).setDuration(120).start();
                    return true;
                default:
                    return true;
            }
        }
    }

    private TextView actionText(String text, int color) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextColor(color);
        view.setTextSize(14);
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setPadding(0, dp(8), 0, dp(2));
        return view;
    }

    private void openMain(boolean focusInput) {
        Intent intent = new Intent(context, MainActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (focusInput) {
            intent.putExtra(MainActivity.EXTRA_FOCUS_INPUT, true);
        }
        context.startActivity(intent);
    }

    private void haptic(View view, int feedback) {
        if (view != null) {
            view.performHapticFeedback(feedback);
        }
    }

    // ---- 拖动 ----

    /** 点一下 = 开/关面板；拖 = 换位置，松手自动吸到最近的边。 */
    private class BallDrag implements View.OnTouchListener {

        private float startRawX;
        private float startRawY;
        private int startX;
        private int startY;
        private boolean moved;
        private float distance;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            WindowManager.LayoutParams params =
                    (WindowManager.LayoutParams) ball.getLayoutParams();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startRawX = event.getRawX();
                    startRawY = event.getRawY();
                    startX = params.x;
                    startY = params.y;
                    moved = false;
                    distance = 0f;
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = event.getRawX() - startRawX;
                    float dy = event.getRawY() - startRawY;
                    distance = (float) Math.hypot(dx, dy);
                    // 12dp 以内算手抖，先不动；超过才当拖动。
                    if (!moved && distance < dp(12)) {
                        return true;
                    }
                    moved = true;
                    params.x = startX + Math.round(dx);
                    params.y = clamp(startY + Math.round(dy), 0, screenHeight - ball.getHeight());
                    try {
                        wm.updateViewLayout(ball, params);
                    } catch (Exception ignored) {
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    long held = event.getEventTime() - event.getDownTime();
                    if (!moved || (distance < dp(12) && held < 400)) {
                        haptic(ball, HAPTIC_TAP);
                        togglePanel();
                        return true;
                    }
                    boolean right = params.x + ball.getWidth() / 2 >= screenWidth / 2;
                    snapToEdge(params, right);
                    prefs.edit()
                            .putBoolean(PREF_RIGHT, right)
                            .putInt(PREF_Y, params.y)
                            .apply();
                    return true;
                }
                default:
                    return false;
            }
        }

        private void snapToEdge(WindowManager.LayoutParams params, boolean right) {
            int from = params.x;
            int to = right ? screenWidth - ball.getWidth() : 0;
            ValueAnimator anim = ValueAnimator.ofInt(from, to);
            anim.setDuration(140);
            anim.addUpdateListener(a -> {
                params.x = (Integer) a.getAnimatedValue();
                try {
                    wm.updateViewLayout(ball, params);
                } catch (Exception ignored) {
                }
            });
            anim.start();
        }
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
