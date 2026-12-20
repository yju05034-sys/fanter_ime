package com.fanter.keyboard;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class Main extends Activity {

    private static final String PREF = "fp";
    private static final String KEY = "t";

    // عنوان FANTER با قطره‌های خون متحرک
    static class BloodTitle extends View {
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint drop = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float[] dx = {0.12f, 0.27f, 0.43f, 0.58f, 0.72f, 0.88f};
        private final float[] dy = {0f, 0.5f, 0.2f, 0.8f, 0.35f, 0.65f};
        private final float[] ds = {0.9f, 1.3f, 0.7f, 1.1f, 1.5f, 0.8f};
        private long last = 0;

        BloodTitle(Context c) {
            super(c);
            text.setTextAlign(Paint.Align.CENTER);
            text.setFakeBoldText(true);
            drop.setColor(0xFFCC0000);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            text.setShader(new LinearGradient(0, 0, 0, h * 0.6f,
                    0xFFFF3030, 0xFF8B0000, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth();
            int h = getHeight();
            long now = System.nanoTime();
            float dt = last == 0 ? 0.016f : (now - last) / 1e9f;
            last = now;
            text.setTextSize(h * 0.55f);
            float base = h * 0.55f;
            c.drawText("FANTER", w / 2f, base, text);
            for (int i = 0; i < dx.length; i++) {
                dy[i] += dt * 0.45f * ds[i];
                if (dy[i] > 1f) dy[i] = 0f;
                float x = w * dx[i];
                float y = base + (h - base) * dy[i];
                float r = h * 0.035f * (1f - dy[i] * 0.4f);
                c.drawRect(x - r * 0.5f, base - h * 0.05f, x + r * 0.5f, y, drop);
                c.drawCircle(x, y, r, drop);
            }
            postInvalidateOnAnimation();
        }
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        final SharedPreferences prefs = getSharedPreferences(PREF, Context.MODE_PRIVATE);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0a0005"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setPadding(px(20), px(36), px(20), px(24));
        scroll.addView(root);

        BloodTitle title = new BloodTitle(this);
        title.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(90)));
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Nulls Clash Keyboard");
        sub.setTextColor(Color.parseColor("#880022"));
        sub.setTextSize(13);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, 0, 0, px(20));
        root.addView(sub);

        TextView lbl = new TextView(this);
        lbl.setText("متن ارسال خودکار:");
        lbl.setTextColor(Color.parseColor("#ffcccc"));
        lbl.setTextSize(14);
        lbl.setGravity(Gravity.RIGHT);
        root.addView(lbl, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText et = new EditText(this);
        et.setText(prefs.getString(KEY, ""));
        et.setTextColor(Color.parseColor("#ffcccc"));
        et.setHint("متنت رو اینجا بنویس...");
        et.setHintTextColor(Color.parseColor("#661133"));
        et.setGravity(Gravity.TOP | Gravity.RIGHT);
        et.setMinHeight(px(100));
        et.setPadding(px(12), px(10), px(12), px(10));
        et.setBackground(round(0xFF1a000a, 0xFFcc0000, 10));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.setMargins(0, px(6), 0, px(10));
        root.addView(et, etLp);

        addBtn(root, "💾  ذخیره متن", 0xFF660010, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs.edit().putString(KEY, et.getText().toString()).apply();
                Toast.makeText(Main.this, "ذخیره شد ✓", Toast.LENGTH_SHORT).show();
            }
        });

        TextView steps = new TextView(this);
        steps.setText("راه‌اندازی (فقط یک بار)");
        steps.setTextColor(Color.parseColor("#cc0000"));
        steps.setTextSize(15);
        steps.setTypeface(null, Typeface.BOLD);
        steps.setGravity(Gravity.CENTER);
        steps.setPadding(0, px(26), 0, px(8));
        root.addView(steps);

        addBtn(root, "۱. روشن کردن کیبورد FANTER", 0xFF1a000a, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS));
            }
        });
        addBtn(root, "۲. مجوز نمایش دکمه‌های شناور", 0xFF1a000a, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            }
        });
        addBtn(root, "۳. انتخاب FANTER به‌عنوان کیبورد", 0xFF1a000a, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
            }
        });

        addBtn(root, "۴. روشن کردن سرویس کلیک خودکار", 0xFF1a000a, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });

        TextView note = new TextView(this);
        note.setText("توی بازی یکی از سه دکمه رو بزن:\n▶ تیک رو خودت می‌زنی و بقیه خودکاره\n⚡ تیک رو هم خودش می‌زنه\n⏎ آزمایشی: به‌جای تیک با کلید Enter می‌فرسته (شاید نوار نبنده)\nعدد کنار دکمه‌ها سرعت واقعی رو (پیام در دقیقه) نشون میده.\n\nاگه گزینه ۴ خاکستری بود: تنظیمات ← برنامه‌ها ← FANTER ← سه‌نقطه ← Allow restricted settings");
        note.setTextColor(Color.parseColor("#771133"));
        note.setTextSize(12);
        note.setGravity(Gravity.CENTER);
        note.setPadding(0, px(20), 0, 0);
        root.addView(note);

        setContentView(scroll);
    }

    private void addBtn(LinearLayout parent, String text, int fill, View.OnClickListener cl) {
        Button btn = new Button(this);
        btn.setText(text);
        btn.setAllCaps(false);
        btn.setTextColor(Color.parseColor("#ffcccc"));
        btn.setTextSize(14);
        btn.setBackground(round(fill, 0xFFcc0000, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, px(50));
        lp.setMargins(0, px(5), 0, px(5));
        btn.setLayoutParams(lp);
        btn.setOnClickListener(cl);
        parent.addView(btn);
    }

    private GradientDrawable round(int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(px(radiusDp));
        d.setStroke(px(1), stroke);
        return d;
    }

    private int px(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
