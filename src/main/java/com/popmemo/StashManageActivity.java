package com.popmemo;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 暂存管理：勾选要导出的条目（私密 / 灵感可分别导出），顺手在两栏之间搬移。
 * 私密只在本地，AI 不读取；移入灵感是用户明确动作。
 */
public class StashManageActivity extends Activity {

    private static final int REQ_EXPORT = 71;
    private static final int ACCENT = 0xFF2F6BFF;
    private static final int ACCENT_SOFT = 0xFFEAF0FF;
    private static final int INK = 0xFF1A1D21;
    private static final int DIM = 0xFF8A9099;

    private StashStore store;
    private final Set<Long> selected = new HashSet<>();
    private LinearLayout listBox;
    private TextView selectAllView;
    private TextView exportView;
    private boolean exportJson;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        store = new StashStore(this);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 24));
        scroll.addView(root);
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
        setContentView(scroll);
        Ui.lightBars(this, true);

        TextView back = new TextView(this);
        back.setText("‹ 返回");
        back.setTextSize(14f);
        back.setTextColor(DIM);
        back.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        back.setOnClickListener(v -> finish());
        root.addView(back);

        TextView title = new TextView(this);
        title.setText("暂存管理");
        title.setTextSize(22f);
        title.setTextColor(INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 4));
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText("勾选要导出的条目；私密不会被 AI 读取。");
        hint.setTextSize(13f);
        hint.setTextColor(DIM);
        hint.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 12));
        root.addView(hint);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setPadding(0, 0, 0, Ui.dp(this, 10));
        selectAllView = pillText("全选");
        selectAllView.setOnClickListener(v -> toggleSelectAll());
        actions.addView(selectAllView);
        exportView = pillText("导出所选");
        exportView.setOnClickListener(v -> chooseFormat());
        LinearLayout.LayoutParams expLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        expLp.leftMargin = Ui.dp(this, 10);
        actions.addView(exportView, expLp);
        root.addView(actions);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(listBox);

        refresh();
    }

    private TextView pillText(String label) {
        TextView v = new TextView(this);
        v.setText(label);
        v.setTextSize(14f);
        v.setTextColor(ACCENT);
        v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(ACCENT_SOFT);
        bg.setCornerRadius(Ui.dp(this, 99));
        v.setBackground(bg);
        return v;
    }

    private void toggleSelectAll() {
        List<StashStore.Item> items = store.load();
        boolean all = !selected.isEmpty();
        for (StashStore.Item item : items) {
            if (all && !selected.contains(item.id)) {
                all = false;
                break;
            }
        }
        selected.clear();
        if (!all) {
            for (StashStore.Item item : items) {
                selected.add(item.id);
            }
        }
        refresh();
    }

    private void refresh() {
        List<StashStore.Item> items = store.load();
        // 清掉已经不存在的勾选
        Set<Long> alive = new HashSet<>();
        for (StashStore.Item item : items) {
            alive.add(item.id);
        }
        selected.retainAll(alive);

        listBox.removeAllViews();
        List<StashStore.Item> idea = new ArrayList<>();
        List<StashStore.Item> priv = new ArrayList<>();
        for (StashStore.Item item : items) {
            if (StashStore.KIND_IDEA.equals(item.kind)) {
                idea.add(item);
            } else {
                priv.add(item);
            }
        }

        boolean allSelected = !items.isEmpty() && selected.size() == items.size();
        selectAllView.setText(allSelected ? "取消全选" : "全选");
        exportView.setText(selected.isEmpty() ? "导出所选" : "导出所选（" + selected.size() + "）");

        addSection("灵感", idea, StashStore.KIND_IDEA);
        addSection("私密", priv, StashStore.KIND_PRIVATE);
    }

    private void addSection(String label, List<StashStore.Item> items, String kind) {
        TextView header = new TextView(this);
        header.setText(label + " · " + items.size() + " 条");
        header.setTextSize(13f);
        header.setTextColor(DIM);
        header.setPadding(Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 4), Ui.dp(this, 6));
        listBox.addView(header);

        if (items.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("（暂无）");
            empty.setTextSize(14f);
            empty.setTextColor(DIM);
            empty.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xFFFFFFFF);
            bg.setCornerRadius(Ui.dp(this, 14));
            empty.setBackground(bg);
            listBox.addView(empty);
            return;
        }

        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        for (StashStore.Item item : items) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 8), Ui.dp(this, 10));
            GradientDrawable rowBg = new GradientDrawable();
            rowBg.setColor(0xFFFFFFFF);
            rowBg.setCornerRadius(Ui.dp(this, 14));
            row.setBackground(rowBg);

            CheckBox box = new CheckBox(this);
            box.setChecked(selected.contains(item.id));
            if (Build.VERSION.SDK_INT >= 21) {
                int[][] states = {{android.R.attr.state_checked}, {}};
                box.setButtonTintList(new ColorStateList(states,
                        new int[]{ACCENT, 0xFFB6BCC4}));
            }
            box.setOnCheckedChangeListener((b, checked) -> {
                if (checked) {
                    selected.add(item.id);
                } else {
                    selected.remove(item.id);
                }
                refreshLabels();
            });
            row.addView(box, new LinearLayout.LayoutParams(
                    Ui.dp(this, 40), Ui.dp(this, 40)));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 6), 0);
            String title = item.title == null ? "" : item.title.trim();
            TextView main = new TextView(this);
            if (!title.isEmpty()) {
                main.setText(title);
                main.setTypeface(Typeface.DEFAULT_BOLD);
                main.setSingleLine();
                main.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(main);
                TextView preview = new TextView(this);
                String flat = item.text.replace("\r", " ").replace("\n", " ").trim();
                if (flat.length() > 80) {
                    flat = flat.substring(0, 80) + "…";
                }
                preview.setText(flat);
                preview.setTextSize(13f);
                preview.setTextColor(DIM);
                preview.setMaxLines(2);
                preview.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(preview);
            } else {
                String flat = item.text.replace("\r", " ").replace("\n", " ").trim();
                if (flat.length() > 120) {
                    flat = flat.substring(0, 120) + "…";
                }
                main.setText(flat);
                main.setTextColor(INK);
                main.setTextSize(14f);
                main.setMaxLines(2);
                main.setEllipsize(TextUtils.TruncateAt.END);
                col.addView(main);
            }
            TextView time = new TextView(this);
            time.setText(fmt.format(new Date(item.createdAt)));
            time.setTextSize(12f);
            time.setTextColor(0xFFB6BCC4);
            time.setPadding(0, Ui.dp(this, 2), 0, 0);
            col.addView(time);
            row.addView(col, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView move = new TextView(this);
            move.setText(StashStore.KIND_IDEA.equals(kind) ? "移入私密" : "移入灵感");
            move.setTextSize(13f);
            move.setTextColor(ACCENT);
            move.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 4), Ui.dp(this, 8));
            move.setOnClickListener(v -> moveItem(item, kind));
            row.addView(move);

            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = Ui.dp(this, 8);
            listBox.addView(row, rowLp);
        }
    }

    private void refreshLabels() {
        List<StashStore.Item> items = store.load();
        boolean allSelected = !items.isEmpty() && selected.size() == items.size();
        selectAllView.setText(allSelected ? "取消全选" : "全选");
        exportView.setText(selected.isEmpty() ? "导出所选" : "导出所选（" + selected.size() + "）");
    }

    /** 在私密 / 灵感之间搬移；只有用户点这里才会改变哪一栏给 AI 看。 */
    private void moveItem(StashStore.Item item, String fromKind) {
        List<StashStore.Item> items = store.load();
        StashStore.Item target = null;
        for (StashStore.Item it : items) {
            if (it.id == item.id) {
                target = it;
                break;
            }
        }
        if (target == null) {
            Toast.makeText(this, "这条已经不在了", Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        boolean toIdea = StashStore.KIND_PRIVATE.equals(fromKind);
        target.kind = toIdea ? StashStore.KIND_IDEA : StashStore.KIND_PRIVATE;
        store.save(items);
        Toast.makeText(this, toIdea ? "已移到灵感，AI 可以读取" : "已移到私密，AI 不再读取",
                Toast.LENGTH_SHORT).show();
        refresh();
    }

    private void chooseFormat() {
        if (selected.isEmpty()) {
            Toast.makeText(this, "先勾选要导出的条目", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] formats = {
                "Markdown（.md，方便直接看）",
                "JSON（.json，带板块和字段）"
        };
        new AlertDialog.Builder(this)
                .setTitle("导出所选（" + selected.size() + " 条）")
                .setItems(formats, (d, which) -> startExport(which == 1))
                .setNegativeButton("算了", null)
                .show();
    }

    private void startExport(boolean json) {
        exportJson = json;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(json ? "application/json" : "text/markdown");
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.CHINA).format(new Date());
        intent.putExtra(Intent.EXTRA_TITLE,
                "popmemo-stash-" + stamp + (json ? ".json" : ".md"));
        try {
            startActivityForResult(intent, REQ_EXPORT);
        } catch (Exception e) {
            Toast.makeText(this, "打不开文件选择器", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_EXPORT || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        List<StashStore.Item> chosen = new ArrayList<>();
        for (StashStore.Item item : store.load()) {
            if (selected.contains(item.id)) {
                chosen.add(item);
            }
        }
        if (chosen.isEmpty()) {
            Toast.makeText(this, "勾选的条目已经不在了", Toast.LENGTH_SHORT).show();
            refresh();
            return;
        }
        long now = System.currentTimeMillis();
        String content = exportJson
                ? StashExport.toJson(chosen, now)
                : StashExport.toMarkdown(chosen, now);
        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
            if (out == null) {
                throw new Exception();
            }
            out.write(content.getBytes(StandardCharsets.UTF_8));
            Toast.makeText(this, "导出好了（" + chosen.size() + " 条）", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "写入失败，换个位置试试", Toast.LENGTH_SHORT).show();
        }
    }
}
