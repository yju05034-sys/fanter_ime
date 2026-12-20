package com.fanter.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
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
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayDeque;

public class IME extends InputMethodService {

    private static final String PREF = "fp";
    private static final String KEY = "t";

    // کادر «پیام قبیله» (نوار بسته) و دکمه تیک ✓ (نوار باز)
    private static final float FIELD_FX = 0.0958f;
    private static final float FIELD_FY = 0.9463f;
    private static final float OK_FX = 0.0563f;
    private static final float OK_FY = 0.9519f;

    private static final long TICK_MS = 10L;
    private static final long SEND_FALLBACK_MS = 12L;
    private static final long RETRY_MS = 300L;
    private static final int MAX_TRIES = 3;
    // پروفایل‌های سرعت (از داخل برنامه انتخاب میشه). ستون‌ها:
    // اولین ضربه ▶، فاصله ضربه‌های ▶، تعداد ▶، فاصله باز کردن، تعداد باز کردن،
    // فاصله ضربه‌های ⚡، تعداد ⚡، مدت هر ضربه، فاصله چک متن (میلی‌ثانیه)
    private static final int[][] PROFILES = {
            {150, 50, 8, 60, 5, 50, 6, 12, 14},   // نرم
            {130, 30, 10, 40, 6, 30, 8, 8, 10},   // سرعتی
            {110, 20, 10, 25, 8, 20, 9, 6, 8},    // لیزری
            {90, 15, 10, 15, 10, 15, 10, 5, 5}    // خیلی تند
    };

    private static final int MODE_SEMI = 0;   // ▶ تیک رو خودت میزنی
    private static final int MODE_TAP = 1;    // ⚡ تیک رو هم خودش میزنه
    private static final int MODE_ENTER = 2;  // ⏎ ارسال با کلید Enter (آزمایشی)

    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private WindowManager wm;
    private LinearLayout panel;
    private TextView ghost;
    private View watcher;
    private TextView btnToggle;
    private TextView btnAuto;
    private TextView btnEnter;
    private TextView rateView;
    private WindowManager.LayoutParams panelLp;
    private boolean overlayAdded = false;

    private boolean running = false;
    private int sendMode = MODE_SEMI;
    private boolean inputActive = false;
    private boolean committed = false;
    private boolean sawText = false;
    private long commitTime = 0;
    private long holdUntil = 0;
    private int sessionGen = 0;
    private int reopenGen = -1;
    private int reopenTries = 0;
    private int sentGen = -1;
    private int wdGen = -1;
    private int preGen = -1;
    private int clearCount = 0;
    private int enterWdClear = 0;
    private boolean coordsReady = false;
    private float fieldX, fieldY, okX, okY;
    private final ArrayDeque<Long> stamps = new ArrayDeque<Long>();
    // اندازه‌گیری مدتی که نوار بسته می‌مونه (بین بسته شدن و باز شدن دوباره)
    private long finishTime = 0;
    private float gapEma = -1f;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (inputActive) {
                if (committed && !sawText && SystemClock.uptimeMillis() - commitTime > 400) {
                    committed = false;
                }
                insertIfEmpty();
            }
            h.postDelayed(this, prof()[8]);
        }
    };

    private final Runnable reopenRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running || sessionGen != reopenGen || reopenTries >= MAX_TRIES) return;
            reopenTries++;
            fieldBurst();
            h.postDelayed(this, RETRY_MS);
        }
    };

    private final Runnable sendRunnable = new Runnable() {
        @Override
        public void run() {
            maybeSend();
        }
    };

    // حالت ⚡: اگه بعد از ارسال نوار باز موند و متن هنوز هست، دوباره بفرست
    private final Runnable watchdog = new Runnable() {
        @Override
        public void run() {
            if (!running || sendMode != MODE_TAP || sessionGen != wdGen) return;
            if (inputActive) {
                if (committed) {
                    sentGen = -1;
                    maybeSend();
                } else {
                    insertIfEmpty();
                }
            } else {
                reopenGen = -1;
                startReopen();
            }
        }
    };

    // حالت ⏎: اگه Enter هیچ اثری نداشت، خبر بده و متوقف شو
    private final Runnable enterWatchdog = new Runnable() {
        @Override
        public void run() {
            if (!running || sendMode != MODE_ENTER) return;
            if (clearCount == enterWdClear && inputActive && committed) {
                Toast.makeText(IME.this, "ارسال با Enter کار نکرد؛ از ⚡ یا ▶ استفاده کن", Toast.LENGTH_LONG).show();
                stopAll();
            }
        }
    };

    // حالت ▶: اگه بعد از ضربه‌های از پیش زمان‌بندی‌شده نوار بسته و باز نشده، حلقه تلاش دوباره
    private final Runnable preWatchdog = new Runnable() {
        @Override
        public void run() {
            if (!running || sendMode != MODE_SEMI || sessionGen != preGen) return;
            reopenGen = -1;
            if (inputActive) {
                preGen = -1;
            } else {
                startReopen();
            }
        }
    };

    private final Runnable rateRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            long now = SystemClock.uptimeMillis();
            while (!stamps.isEmpty() && now - stamps.peekFirst() > 5000L) stamps.pollFirst();
            if (rateView != null) {
                String g = gapEma < 0f ? "--" : (Math.round(gapEma) + "ms");
                rateView.setText((stamps.size() * 12) + "/min\n" + g);
            }
            h.postDelayed(this, 500L);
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

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        coordsReady = false;
    }

    // کیبورد «نمایش داده نمیشه» تا بازی نوار ورودی رو پایین صفحه نگه داره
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
        if (finishTime > 0) {
            long gap = SystemClock.uptimeMillis() - finishTime;
            if (gap >= 0 && gap < 2000) gapEma = gapEma < 0f ? gap : gapEma * 0.7f + gap * 0.3f;
            finishTime = 0;
        }
        sessionGen++;
        inputActive = true;
        committed = false;
        sawText = false;
        holdUntil = 0;
        h.removeCallbacks(reopenRunnable);
        ensureOverlay();
        if (running) insertIfEmpty();
    }

    @Override
    public void onFinishInput() {
        super.onFinishInput();
        finishTime = SystemClock.uptimeMillis();
        inputActive = false;
        committed = false;
        sawText = false;
        if (running && sendMode != MODE_TAP) startReopen();
    }

    @Override
    public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart,
                                  int newSelEnd, int candStart, int candEnd) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candStart, candEnd);
        if (!running || !inputActive) return;
        if (newSelStart > 0 || newSelEnd > 0) {
            if (committed) {
                sawText = true;
                if (sendMode != MODE_SEMI) maybeSend();
            }
            return;
        }
        // مکان‌نما صفره؛ فقط اگه کادر واقعاً خالیه یعنی پیام ارسال شده
        if (committed && sawText) {
            InputConnection ic = getCurrentInputConnection();
            CharSequence after = ic == null ? null : ic.getTextAfterCursor(1, 0);
            if (after != null && after.length() == 0) {
                committed = false;
                sawText = false;
                sentGen = -1;
                clearCount++;
                holdUntil = SystemClock.uptimeMillis() + (sendMode == MODE_ENTER ? 25L : 120L);
                if (sendMode == MODE_SEMI) {
                    countSend();
                    startReopen();
                }
            }
        }
    }

    // اولین لحظه لمس تیک توسط خودت (ACTION_OUTSIDE) -> ضربه‌های «پیام قبیله» از پیش زمان‌بندی میشن
    private void onOutsideTouch() {
        if (!running || sendMode != MODE_SEMI || !inputActive || !committed || preGen == sessionGen) return;
        TapService s = TapService.instance;
        if (s == null) return;
        preGen = sessionGen;
        reopenGen = sessionGen;
        ensureCoords();
        int[] p = prof();
        int[] st = schedule(p[0], p[1], p[2]);
        int n = st.length;
        float[] xs = new float[n];
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = fieldX;
            ys[i] = fieldY;
        }
        s.burst(xs, ys, st, p[7]);
        h.removeCallbacks(preWatchdog);
        h.postDelayed(preWatchdog, st[n - 1] + 60L);
    }

    private void insertIfEmpty() {
        if (!inputActive || committed) return;
        if (SystemClock.uptimeMillis() < holdUntil) return;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        String t = prefs.getString(KEY, "");
        if (t.isEmpty()) return;
        CharSequence before = ic.getTextBeforeCursor(1, 0);
        CharSequence after = ic.getTextAfterCursor(1, 0);
        if (before == null || after == null) return;
        if (before.length() == 0 && after.length() == 0) {
            ic.commitText(t, 1);
            committed = true;
            commitTime = SystemClock.uptimeMillis();
            if (sendMode != MODE_SEMI) h.postDelayed(sendRunnable, SEND_FALLBACK_MS);
        } else {
            committed = true;
            sawText = true;
            if (sendMode != MODE_SEMI) maybeSend();
        }
    }

    private void maybeSend() {
        if (!running || sendMode == MODE_SEMI || !inputActive || sentGen == sessionGen) return;
        sentGen = sessionGen;
        countSend();
        if (sendMode == MODE_ENTER) {
            pressEnter();
            enterWdClear = clearCount;
            h.removeCallbacks(enterWatchdog);
            h.postDelayed(enterWatchdog, 600L);
            return;
        }
        TapService s = TapService.instance;
        if (s == null) return;
        ensureCoords();
        int[] p = prof();
        int n = p[6];
        float[] xs = new float[n];
        float[] ys = new float[n];
        int[] st = new int[n];
        xs[0] = okX;
        ys[0] = okY;
        st[0] = 0;
        for (int i = 1; i < n; i++) {
            xs[i] = fieldX;
            ys[i] = fieldY;
            st[i] = p[5] * i;
        }
        s.burst(xs, ys, st, p[7]);
        wdGen = sessionGen;
        h.removeCallbacks(watchdog);
        h.postDelayed(watchdog, (long) p[5] * n + 80L);
    }

    // همون کاری که کلید Enter یک کیبورد معمولی میکنه
    private void pressEnter() {
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return;
        EditorInfo ei = getCurrentInputEditorInfo();
        int action = ei == null ? EditorInfo.IME_ACTION_NONE : (ei.imeOptions & EditorInfo.IME_MASK_ACTION);
        if (action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action);
        } else {
            long t = SystemClock.uptimeMillis();
            ic.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER, 0));
            ic.sendKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER, 0));
        }
    }

    private int[] prof() {
        int i = prefs.getInt("prof", 1);
        if (i < 0 || i >= PROFILES.length) i = 1;
        return PROFILES[i];
    }

    private int[] schedule(int first, int stride, int n) {
        int[] a = new int[n];
        for (int i = 0; i < n; i++) a[i] = first + stride * i;
        return a;
    }

    private void countSend() {
        stamps.addLast(SystemClock.uptimeMillis());
    }

    private void startReopen() {
        if (!running || reopenGen == sessionGen) return;
        reopenGen = sessionGen;
        reopenTries = 0;
        h.removeCallbacks(reopenRunnable);
        reopenRunnable.run();
    }

    private void fieldBurst() {
        TapService s = TapService.instance;
        if (s == null) return;
        ensureCoords();
        int[] p = prof();
        int[] st = schedule(0, p[3], p[4]);
        int n = st.length;
        float[] xs = new float[n];
        float[] ys = new float[n];
        for (int i = 0; i < n; i++) {
            xs[i] = fieldX;
            ys[i] = fieldY;
        }
        s.burst(xs, ys, st, p[7]);
    }

    private void ensureCoords() {
        if (coordsReady) return;
        DisplayMetrics dm = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(dm);
        fieldX = FIELD_FX * dm.widthPixels;
        fieldY = FIELD_FY * dm.heightPixels;
        okX = OK_FX * dm.widthPixels;
        okY = OK_FY * dm.heightPixels;
        coordsReady = true;
    }

    private void toggle(int mode) {
        if (running) {
            stopAll();
            return;
        }
        String t = prefs.getString(KEY, "");
        if (t.isEmpty()) {
            Toast.makeText(this, "اول داخل برنامه FANTER متن رو ذخیره کن", Toast.LENGTH_LONG).show();
            return;
        }
        running = true;
        sendMode = mode;
        reopenGen = -1;
        sentGen = -1;
        preGen = -1;
        stamps.clear();
        gapEma = -1f;
        finishTime = 0;
        setRunUi();
        if (mode != MODE_ENTER && TapService.instance == null) {
            Toast.makeText(this, "سرویس کلیک خودکار روشن نیست (مرحله ۴ داخل برنامه)", Toast.LENGTH_LONG).show();
        }
        if (inputActive) insertIfEmpty();
        else startReopen();
        h.postDelayed(tick, prof()[8]);
        h.post(rateRunnable);
    }

    private void stopAll() {
        running = false;
        sendMode = MODE_SEMI;
        h.removeCallbacks(tick);
        h.removeCallbacks(reopenRunnable);
        h.removeCallbacks(sendRunnable);
        h.removeCallbacks(watchdog);
        h.removeCallbacks(enterWatchdog);
        h.removeCallbacks(preWatchdog);
        h.removeCallbacks(rateRunnable);
        setRunUi();
        if (rateView != null) rateView.setText("0/min");
    }

    private void setRunUi() {
        if (btnToggle != null) styleBtn(btnToggle, running && sendMode == MODE_SEMI, "■", "▶");
        if (btnAuto != null) styleBtn(btnAuto, running && sendMode == MODE_TAP, "■", "⚡");
        if (btnEnter != null) styleBtn(btnEnter, running && sendMode == MODE_ENTER, "■", "⏎");
    }

    private void styleBtn(TextView b, boolean on, String onText, String offText) {
        b.setText(on ? onText : offText);
        b.setTextColor(on ? 0xFFFF5555 : 0xFFFF2222);
        b.setBackground(round(on ? 0xFF5A0000 : 0xFF330010, on ? 0xFFFF0000 : 0xFFCC0000, 8));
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
        btnToggle.setLayoutParams(lpBtn(48));
        btnToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle(MODE_SEMI);
            }
        });
        panel.addView(btnToggle);

        btnAuto = label("⚡", 18);
        btnAuto.setLayoutParams(lpBtn(48));
        btnAuto.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle(MODE_TAP);
            }
        });
        panel.addView(btnAuto);

        btnEnter = label("⏎", 18);
        btnEnter.setLayoutParams(lpBtn(48));
        btnEnter.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggle(MODE_ENTER);
            }
        });
        panel.addView(btnEnter);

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

        rateView = new TextView(this);
        rateView.setText("0/min");
        rateView.setTextSize(11);
        rateView.setTypeface(null, Typeface.BOLD);
        rateView.setGravity(Gravity.CENTER);
        rateView.setTextColor(0xFFFFAAAA);
        rateView.setLayoutParams(new LinearLayout.LayoutParams(px(58), px(44)));
        panel.addView(rateView);

        setRunUi();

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

        // پنجره ۱×۱ نامرئی که فقط لحظه لمس بیرون از خودش رو میفهمه
        watcher = new View(this);
        watcher.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_OUTSIDE) onOutsideTouch();
                return false;
            }
        });
        WindowManager.LayoutParams watcherLp = new WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        watcherLp.gravity = Gravity.TOP | Gravity.START;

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
            wm.addView(watcher, watcherLp);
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
        try {
            if (watcher != null) wm.removeView(watcher);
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
