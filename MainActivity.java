package ru.doronkino.helper;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    TextView log;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(32, 96, 32, 32);
        Button on = new Button(this);
        on.setText("Запустить службу");
        Button off = new Button(this);
        off.setText("Остановить службу");
        Button rf = new Button(this);
        rf.setText("Обновить журнал");
        log = new TextView(this);
        log.setTextSize(15);
        ScrollView sv = new ScrollView(this);
        sv.addView(log);
        l.addView(on);
        l.addView(off);
        l.addView(rf);
        l.addView(sv);
        setContentView(l);
        on.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
            }
            startForegroundService(new Intent(this, ButtonService.class));
            show();
        });
        off.setOnClickListener(v -> stopService(new Intent(this, ButtonService.class)));
        rf.setOnClickListener(v -> show());
    }

    @Override
    protected void onResume() {
        super.onResume();
        show();
    }

    void show() {
        log.setText(getSharedPreferences("dp", 0).getString("log", "Пока пусто. Нажмите на наушник."));
    }
}
