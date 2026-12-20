package com.fanter.keyboard;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.view.accessibility.AccessibilityEvent;

public class TapService extends AccessibilityService {

    public static volatile TapService instance;

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public boolean onUnbind(Intent intent) {
        instance = null;
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        instance = null;
        super.onDestroy();
    }

    // چند ضربه با زمان‌بندی دقیق در یک ژست (تاخیر ارسال فقط یک بار پرداخت میشه)
    public boolean burst(float[] xs, float[] ys, int[] startMs, int durMs) {
        int n = Math.min(xs.length, GestureDescription.getMaxStrokeCount());
        GestureDescription.Builder b = new GestureDescription.Builder();
        for (int i = 0; i < n; i++) {
            Path p = new Path();
            p.moveTo(xs[i], ys[i]);
            b.addStroke(new GestureDescription.StrokeDescription(p, startMs[i], Math.max(1, durMs)));
        }
        return dispatchGesture(b.build(), null, null);
    }
}
