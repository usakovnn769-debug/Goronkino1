
package ru.doronkino.helper;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognizerIntent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    TextView log;
    static final int SPEECH = 10;
    static final int MIC = 11;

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

        Button speech = new Button(this);
        speech.setText("Проверить распознавание речи");

        Button rf = new Button(this);
        rf.setText("Обновить журнал");

        log = new TextView(this);
        log.setTextSize(15);

        ScrollView sv = new ScrollView(this);
        sv.addView(log);

        l.addView(on);
        l.addView(off);
        l.addView(speech);
        l.addView(rf);
        l.addView(sv);
        setContentView(l);

        on.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1
                );
            }
            startForegroundService(new Intent(this, ButtonService.class));
            show();
        });

        off.setOnClickListener(v ->
            stopService(new Intent(this, ButtonService.class))
        );

        speech.setOnClickListener(v -> startSpeech());

        rf.setOnClickListener(v -> show());
    }

    void startSpeech() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                new String[]{Manifest.permission.RECORD_AUDIO}, MIC
            );
            return;
        }

        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            );
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите");

            startActivityForResult(i, SPEECH);
        } catch (Exception e) {
            addLog("Ошибка запуска распознавания: " + e.getMessage());
        }
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);

        if (requestCode == MIC && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {
            startSpeech();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == SPEECH && resultCode == RESULT_OK && data != null) {
            ArrayList<String> results =
                data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);

            if (results != null && !results.isEmpty()) {
                addLog("Распознано: " + results.get(0));
            }
        }
    }

    void addLog(String message) {
        String old = getSharedPreferences("dp", 0).getString("log", "");
        String time = new SimpleDateFormat(
            "HH:mm:ss", Locale.getDefault()
        ).format(new Date());

        getSharedPreferences("dp", 0).edit()
            .putString("log", time + "  " + message + "\n" + old)
            .apply();
        show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        show();
    }

    void show() {
        if (log != null) {
            log.setText(
                getSharedPreferences("dp", 0)
                    .getString("log", "Пока пусто.")
            );
        }
    }
}
