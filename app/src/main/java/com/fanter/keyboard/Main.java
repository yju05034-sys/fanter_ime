package com.fanter.keyboard;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import android.graphics.Color;
import android.view.Gravity;

public class Main extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView tv = new TextView(this);
        tv.setText("FANTER Keyboard\n\nبرو تنظیمات > زبان و ورودی > FANTER را فعال کن");
        tv.setTextColor(Color.parseColor("#ff2222"));
        tv.setTextSize(16);
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundColor(Color.parseColor("#0a0005"));
        setContentView(tv);
    }
}
