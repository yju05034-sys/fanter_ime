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
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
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
    private static final long FALLBACK_MS = 25L;

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private WindowManager wm;
    private LinearLayout panel;
    private TextView ghost;
    private TextView btnToggle;
    private WindowManager.LayoutParams panelLp;
    private boolean overlayAdded = false;
    private boolean running = false;
    private long lastCommit = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            insertIfEmpty();
            h.postDelayed(this, FALLBACK_MS);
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
        removeOverlay();
        super.onDestroy();
    }

    // کیبورد بدون سایز: فقط یک خط ۱ پیکسلی، پس چت‌باکس خود بازی همیشه دیده میشه
    @Override
    public View onCreateInputView() {
        View v = new View(this);
        v.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return v;
    }

    @Override
    public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override
    public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        ensureOverlay();
        if (running) insertIfEmpty();
    }

    // به محض خالی شدن چت‌باکس (بعد از زدن تیک ارسال) متن دوباره میاد
    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart,
                                  int newSelEnd, int candStart, int candEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candStart, candEnd);
        if (running && newSelStart == 0 && newSelEnd == 0) {
            h.post(new Runnable() {
                @Override
                public void run() {
                    insertIfEmpty();
                }
            });
        }
    }

    private void insertIfEmpty() {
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

    private void toggle() {
        if (running) {
            running = false;
            h.removeCallbacks(tick);
            setToggleUi(false);
        } else {
            String t = prefs.getString(KEY, "");
            if (t.isEmpty()) {
                Toast.makeText(this, "اول داخل برنامه FANTER متن رو ذخیره کن", Toast.LENGTH_LONG).show();
                return;
            }
            running = true;
            setToggleUi(true);
            insertIfEmpty();
            h.postDelayed(tick, FALLBACK_MS);
        }
    }

    private void setToggleUi(boolean on) {
        if (btnToggle == null) return;
        btnToggle.setText(on ? "■" : "▶");
        btnToggle.setTextColor(on ? 0xFFFF5555 : 0xFFFF2222);
        btnToggle.setBackground(round(on ? 0xFF5A0000 : 0xFF330010, on ? 0xFFFF0000 : 0xFFCC0000, 8));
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
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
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
