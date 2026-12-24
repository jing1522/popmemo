package com.popmemo;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * AI 记忆库：写给 AI 的档案（习惯 / 情况 / 长期要求）。
 * 浮窗问 AI、每日摘要、分享截图记待办都会带上；只在调用 AI 时随请求发出。
 */
public class MemoryActivity extends Activity {

    private EditText habitInput;
    private EditText levelInput;
    private EditText customInput;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(8), dp(16), dp(24));
        scroll.addView(content);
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

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(4), dp(8), dp(4), dp(14));

        TextView back = new TextView(this);
        back.setText("‹");
        back.setTextSize(24f);
        back.setTextColor(Ui.INK);
        back.setTypeface(Typeface.DEFAULT_BOLD);
        back.setGravity(Gravity.CENTER);
        back.setPadding(0, 0, dp(8), 0);
        back.setOnClickListener(v -> saveAndFinish(false));
        top.addView(back, new LinearLayout.LayoutParams(dp(36), dp(40)));

        TextView title = new TextView(this);
        title.setText("AI 记忆库");
        title.setTextSize(22f);
        title.setTextColor(Ui.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView save = new TextView(this);
        save.setText("保存");
        save.setTextSize(16f);
        save.setTextColor(Ui.ACCENT);
        save.setTypeface(Typeface.DEFAULT_BOLD);
        save.setPadding(dp(12), dp(8), dp(4), dp(8));
        save.setOnClickListener(v -> saveAndFinish(true));
        top.addView(save);
        content.addView(top);

        TextView tip = new TextView(this);
        tip.setText("这里写的内容会附加到 AI 的提示词里：浮窗问 AI、每日摘要、分享截图记待办都会照顾你的习惯和要求。"
                + "不需要很正式，写清楚就行；留空就是不用。");
        tip.setTextSize(13f);
        tip.setTextColor(Ui.DIM);
        tip.setLineSpacing(dp(2), 1f);
        tip.setBackground(Ui.round(this, Ui.CARD, 14, 0));
        tip.setPadding(dp(14), dp(12), dp(14), dp(12));
        content.addView(tip);

        AiMemory.Data data = AiMemory.load(this);
        habitInput = field(content, "我的习惯",
                "比如：作业喜欢提前一天记；晚上 11 点后不看手机；考试前一周开始复习。", data.habit);
        levelInput = field(content, "我的情况",
                "比如：大二，这学期课比较多；周末常回家；考试一般安排在上午。", data.level);
        customInput = field(content, "长期要求",
                "比如：回答先说结论、不超过 60 字；建提醒时文字尽量短；别把日期说错。", data.custom);
    }

    private EditText field(LinearLayout content, String label, String hint, String value) {
        TextView title = new TextView(this);
        title.setText(label);
        title.setTextSize(14f);
        title.setTextColor(Ui.INK);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setPadding(dp(4), dp(18), dp(4), dp(6));
        content.addView(title);

        EditText input = new EditText(this);
        input.setHint(hint);
        input.setTextSize(15f);
        input.setTextColor(Ui.INK);
        input.setHintTextColor(Ui.DIM);
        input.setBackground(Ui.round(this, Ui.CARD, 14, 0));
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        input.setGravity(Gravity.TOP);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(3);
        input.setText(value);
        content.addView(input);
        return input;
    }

    private void saveAndFinish(boolean toast) {
        AiMemory.save(this,
                habitInput.getText().toString(),
                levelInput.getText().toString(),
                customInput.getText().toString());
        if (toast) {
            Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
        }
        finish();
    }

    @Override
    public void onBackPressed() {
        saveAndFinish(false);
        super.onBackPressed();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
