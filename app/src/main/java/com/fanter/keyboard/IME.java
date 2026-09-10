package com.fanter.keyboard;

import android.inputmethodservice.InputMethodService;
import android.view.View;
import android.widget.TextView;
import android.graphics.Color;

public class IME extends InputMethodService {
    @Override
    public View onCreateInputView() {
        TextView tv = new TextView(this);
        tv.setText("FANTER");
        tv.setTextColor(Color.RED);
        tv.setTextSize(20);
        tv.setPadding(20, 20, 20, 20);
        return tv;
    }
}
