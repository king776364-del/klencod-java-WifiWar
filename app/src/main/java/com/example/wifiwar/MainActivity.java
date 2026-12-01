package com.example.wifiwar;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Random;

public class MainActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        final float d = getResources().getDisplayMetrics().density;
        final SharedPreferences sp = getSharedPreferences("ww", MODE_PRIVATE);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(0xFF14202B);
        int pad = (int) (24 * d);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("حرب الواي فاي");
        title.setTextColor(Color.WHITE);
        title.setTextSize(30);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView info = new TextView(this);
        info.setText("اتصل كل اللاعبين بنفس شبكة الواي فاي أو هوتسبوت أحدهم (بدون إنترنت)، ثم اكتب اسمك وابدأ.");
        info.setTextColor(0xFFB0BEC5);
        info.setTextSize(14);
        info.setGravity(Gravity.CENTER);
        info.setPadding(0, (int) (8 * d), 0, (int) (16 * d));
        root.addView(info);

        final EditText name = new EditText(this);
        name.setHint("اسمك");
        name.setHintTextColor(0xFF78909C);
        name.setTextColor(Color.WHITE);
        name.setSingleLine(true);
        name.setGravity(Gravity.CENTER);
        String saved = sp.getString("name", "Player" + (100 + new Random().nextInt(900)));
        name.setText(saved);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (260 * d),
                LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(name, lp);

        Button start = new Button(this);
        start.setText("ابدأ اللعب");
        start.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String n = name.getText().toString().trim();
                if (n.length() == 0) n = "Player";
                n = n.replace("|", "").replace(",", "");
                if (n.length() > 12) n = n.substring(0, 12);
                sp.edit().putString("name", n).apply();
                Intent i = new Intent(MainActivity.this, GameActivity.class);
                i.putExtra("name", n);
                startActivity(i);
            }
        });
        root.addView(start, new LinearLayout.LayoutParams((int) (260 * d),
                LinearLayout.LayoutParams.WRAP_CONTENT));

        setContentView(root);
    }
}