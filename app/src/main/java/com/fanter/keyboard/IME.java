package com.fanter.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class IME extends InputMethodService {

    private static final String PREF = "fp";
    private static final String KEY = "t";
    private static final String KEY_FX = "fx";
    private static final String KEY_FY = "fy";
    // نقطه پیش‌فرض «پیام قبیله» (پایین سمت چپ، حالت افقی)
    private static final float DEF_FX = 0.0958f;
    private static final float DEF_FY = 0.9463f;

    private static final long FALLBACK_MS = 25L;
    private static final long TAP_DELAY_MS = 15L;
    private static final long TAP_RETRY_MS = 350L;

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private WindowManager wm;
    private LinearLayout panel;
    private TextView ghost;
    private TextView btnToggle;
    private TextView target;
    private WindowManager.LayoutParams panelLp;
    private WindowManager.LayoutParams targetLp;
    private boolean overlayAdded = false;
    private boolean calibrating = false;
    private boolean running = false;
    private boolean inputActive = false;
    private int tapAttempts = 0;
    private long lastCommit = 0;
    private long lastTap = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            insertIfEmpty();
            h.postDelayed(this, FALLBACK_MS);
        }
    };

    private final Runnable insertNow = new Runnable() {
        @Override
        public void run() {
            insertIfEmpty();
        }
    };

    private final Runnable tapRunnable = new Runnable() {
        @Override
        public void run() {
            doTap();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREF, Context.MODE_PRIVATE);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ensureOverlay();
    }

    @Override
    public void onDestroy() {
        running = false;
        h.removeCallbacksAndMessages(null);
        removeTarget();
        removeOverlay();
        super.onDestroy();
    }

    // کیبورد «نمایش داده نمیشه» (مثل وقتی کیبورد فیزیکی وصله)،
    // پس بازی نوار ورودی رو پایین صفحه نگه میداره، نه بالا
    @Override
    public boolean onEvaluateInputViewShown() {
        return false;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInput(EditorInfo attribute, boolean restarting) {
        super.onStartInput(attribute, restarting);
        inputActive = true;
        tapAttempts = 0;
        h.removeCallbacks(tapRunnable);
        ensureOverlay();
        if (running) h.post(insertNow);
    }

    // نوار ورودی بسته شد (تیک ارسال زده شد) -> خودکار روی «پیام قبیله» کلیک کن
    @Override
    public void onFinishInput() {
        super.onFinishInput();
        inputActive = false;
        if (running) {
            h.removeCallbacks(tapRunnable);
            h.postDelayed(tapRunnable, TAP_DELAY_MS);
        }
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart,
                                  int newSelEnd, int candStart, int candEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candStart, candEnd);
        if (running && newSelStart == 0 && newSelEnd == 0) h.post(insertNow);
    }

    private void insertIfEmpty() {
        if (!inputActive) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastCommit < 6) return;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        if (before == null || after == null) return;
        if (before.length() == 0 && after.length() == 0) {
            String t = prefs.getString(KEY, "");
            if (!t.isEmpty()) {
                ic.commitText(t, 1);
                lastCommit = now;
            }
        }
    }

    private void doTap() {
        if (!running || inputActive || calibrating) return;
        TapService s = TapService.instance;
        if (s == null) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastTap < 40) return;
        lastTap = now;
        DisplayMetrics dm = realMetrics();
        float x = prefs.getFloat(KEY_FX, DEF_FX) * dm.widthPixels;
        float y = prefs.getFloat(KEY_FY, DEF_FY) * dm.heightPixels;
        s.tap(x, y);
        tapAttempts++;
        // اگه کادر باز نشد، حداکثر دو بار دیگه تلاش کن
        if (tapAttempts < 3) h.postDelayed(tapRunnable, TAP_RETRY_MS);
    }

    private void toggle() {
        if (running) {
            running = false;
            h.removeCallbacks(tick);
            h.removeCallbacks(tapRunnable);
            setToggleUi(false);
        } else {
            String t = prefs.getString(KEY, "");
            if (t.isEmpty()) {
                Toast.makeText(this, "اول داخل برنامه FANTER متن رو ذخیره کن", Toast.LENGTH_LONG).show();
                return;
            }
            running = true;
            tapAttempts = 0;
            setToggleUi(true);
            if (TapService.instance == null) {
                Toast.makeText(this, "سرویس کلیک خودکار روشن نیست (مرحله ۴ داخل برنامه)", Toast.LENGTH_LONG).show();
            }
            if (inputActive) insertIfEmpty();
            else doTap();
            h.postDelayed(tick, FALLBACK_MS);
        }
    }

    private void setToggleUi(boolean on) {
        if (btnToggle == null) return;
        btnToggle.setText(on ? "■" : "▶");
        btnToggle.setTextColor(on ? 0xFFFF5555 : 0xFFFF2222);
        btnToggle.setBackground(round(on ? 0xFF5A0000 : 0xFF330010, on ? 0xFFFF0000 : 0xFFCC0000, 8));
    }

    // ---------------- تنظیم نقطه کلیک ----------------
    private void toggleCalibrate() {
        if (!calibrating) {
            DisplayMetrics dm = realMetrics();
            target = new TextView(this);
            target.setText("⊕");
            target.setTextSize(28);
            target.setGravity(Gravity.CENTER);
            target.setTextColor(0xFF00FF66);
            target.setBackground(round(0x99000000, 0xFF00FF66, 28));

            targetLp = overlayParams();
            targetLp.width = px(56);
            targetLp.height = px(56);
            targetLp.gravity = Gravity.TOP | Gravity.START;
            targetLp.x = (int) (prefs.getFloat(KEY_FX, DEF_FX) * dm.widthPixels) - px(28);
            targetLp.y = (int) (prefs.getFloat(KEY_FY, DEF_FY) * dm.heightPixels) - px(28);

            target.setOnTouchListener(new View.OnTouchListener() {
                private int sx, sy, ox, oy;

                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            sx = (int) e.getRawX();
                            sy = (int) e.getRawY();
                            ox = targetLp.x;
                            oy = targetLp.y;
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            targetLp.x = ox + ((int) e.getRawX() - sx);
                            targetLp.y = oy + ((int) e.getRawY() - sy);
                            try {
                                wm.updateViewLayout(target, targetLp);
                            } catch (Exception ignored) {
                            }
                            return true;
                        default:
                            return false;
                    }
                }
            });

            try {
                wm.addView(target, targetLp);
                calibrating = true;
                Toast.makeText(this, "دایره سبز رو ببر روی «پیام قبیله» و دوباره 🎯 بزن", Toast.LENGTH_LONG).show();
            } catch (Exception ignored) {
            }
        } else {
            int[] loc = new int[2];
            target.getLocationOnScreen(loc);
            DisplayMetrics dm = realMetrics();
            float fx = (loc[0] + target.getWidth() / 2f) / dm.widthPixels;
            float fy = (loc[1] + target.getHeight() / 2f) / dm.heightPixels;
            prefs.edit().putFloat(KEY_FX, fx).putFloat(KEY_FY, fy).apply();
            removeTarget();
            Toast.makeText(this, "نقطه کلیک ذخیره شد ✓", Toast.LENGTH_SHORT).show();
        }
    }

    private void removeTarget() {
        try {
            if (target != null) wm.removeView(target);
        } catch (Exception ignored) {
        }
        target = null;
        calibrating = false;
    }

    // ---------------- دکمه‌های شناور ----------------
    private void ensureOverlay() {
        if (overlayAdded) return;
        if (!Settings.canDrawOverlays(this)) return;

        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.HORIZONTAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        panel.setPadding(px(4), px(4), px(4), px(4));
        panel.setBackground(round(0xE61A000A, 0xFFCC0000, 14));

        TextView handle = label("≡", 18);
        handle.setLayoutParams(new LinearLayout.LayoutParams(px(30), px(44)));
        panel.addView(handle);

        btnToggle = label("▶", 18);
        btnToggle.setLayoutParams(lpBtn(54));
        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle();
            }
        });
        panel.addView(btnToggle);
        setToggleUi(false);

        TextView sw = label("⇄", 18);
        sw.setLayoutParams(lpBtn(44));
        sw.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.showInputMethodPicker();
            }
        });
        panel.addView(sw);

        TextView cal = label("🎯", 18);
        cal.setLayoutParams(lpBtn(44));
        cal.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleCalibrate();
            }
        });
        panel.addView(cal);

        TextView eye = label("👁", 18);
        eye.setLayoutParams(lpBtn(44));
        eye.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                panel.setVisibility(View.GONE);
                ghost.setVisibility(View.VISIBLE);
            }
        });
        panel.addView(eye);

        ghost = new TextView(this);
        ghost.setText("👁");
        ghost.setTextSize(20);
        ghost.setGravity(Gravity.CENTER);
        ghost.setAlpha(0.18f);
        ghost.setPadding(px(8), px(8), px(8), px(8));
        ghost.setVisibility(View.GONE);
        ghost.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ghost.setVisibility(View.GONE);
                panel.setVisibility(View.VISIBLE);
            }
        });

        panelLp = overlayParams();
        panelLp.gravity = Gravity.TOP | Gravity.END;
        panelLp.x = px(8);
        panelLp.y = px(90);

        WindowManager.LayoutParams ghostLp = overlayParams();
        ghostLp.gravity = Gravity.TOP | Gravity.END;
        ghostLp.x = px(2);
        ghostLp.y = px(2);

        handle.setOnTouchListener(new View.OnTouchListener() {
            private int sx, sy, ox, oy;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = (int) e.getRawX();
                        sy = (int) e.getRawY();
                        ox = panelLp.x;
                        oy = panelLp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        panelLp.x = ox - ((int) e.getRawX() - sx);
                        panelLp.y = oy + ((int) e.getRawY() - sy);
                        try {
                            wm.updateViewLayout(panel, panelLp);
                        } catch (Exception ignored) {
                        }
                        return true;
                    default:
                        return false;
                }
            }
        });

        try {
            wm.addView(panel, panelLp);
            wm.addView(ghost, ghostLp);
            overlayAdded = true;
        } catch (Exception ignored) {
        }
    }

    private void removeOverlay() {
        try {
            if (panel != null) wm.removeView(panel);
        } catch (Exception ignored) {
        }
        try {
            if (ghost != null) wm.removeView(ghost);
        } catch (Exception ignored) {
        }
        overlayAdded = false;
    }

    private WindowManager.LayoutParams overlayParams() {
        return new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
    }

    private DisplayMetrics realMetrics() {
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        return dm;
    }

    private LinearLayout.LayoutParams lpBtn(int wDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(px(wDp), px(44));
        p.setMargins(px(3), 0, px(3), 0);
        return p;
    }

    private TextView label(String text, int sizeSp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(0xFFFF2222);
        tv.setBackground(round(0xFF330010, 0xFFCC0000, 8));
        return tv;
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
