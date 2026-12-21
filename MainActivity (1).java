package ru.doronkino.helper;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    TextView body;
    EditText note;
    int tab = 0;
    Handler h = new Handler(Looper.getMainLooper());
    Runnable tick = new Runnable() {
        @Override
        public void run() {
            refresh();
            h.postDelayed(this, 5000);
        }
    };

    Button btn(String text, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return b;
    }

    LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        return r;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        int p = (int) (10 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(p, p * 5, p, p);

        LinearLayout r1 = row();
        r1.addView(btn("Журнал", v -> setTab(0)));
        r1.addView(btn("Погода", v -> setTab(1)));
        r1.addView(btn("Статистика", v -> setTab(2)));
        r1.addView(btn("Блокнот", v -> setTab(3)));
        root.addView(r1);

        LinearLayout r2 = row();
        r2.addView(btn("Запустить службу", v -> startSvc()));
        r2.addView(btn("Остановить", v -> stopService(new Intent(this, ButtonService.class))));
        root.addView(r2);

        body = new TextView(this);
        body.setTextSize(15);
        body.setTextIsSelectable(true);
        note = new EditText(this);
        note.setMinLines(12);
        note.setGravity(android.view.Gravity.TOP);
        note.setHint("Блокнот: пишите что угодно, сохраняется само");
        note.setText(Store.get(this, "note", ""));
        note.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b2, int c) { }

            @Override
            public void onTextChanged(CharSequence s, int a, int b2, int c) { }

            @Override
            public void afterTextChanged(Editable e) {
                Store.put(MainActivity.this, "note", e.toString());
            }
        });
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(body);
        col.addView(note);
        ScrollView sv = new ScrollView(this);
        sv.addView(col);
        root.addView(sv);
        setContentView(root);
        setTab(0);
    }

    void startSvc() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO,
                    Manifest.permission.POST_NOTIFICATIONS}, 1);
        } else {
            doStart();
        }
    }

    void doStart() {
        stopService(new Intent(this, ButtonService.class));
        startForegroundService(new Intent(this, ButtonService.class));
        refresh();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        doStart();
    }

    void setTab(int t) {
        tab = t;
        note.setVisibility(t == 3 ? View.VISIBLE : View.GONE);
        body.setVisibility(t == 3 ? View.GONE : View.VISIBLE);
        refresh();
    }

    void refresh() {
        if (tab == 0) body.setText(Brain.journal(this));
        else if (tab == 1) body.setText(Brain.weather(this));
        else if (tab == 2) body.setText(Brain.stats(this));
    }

    @Override
    protected void onResume() {
        super.onResume();
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        h.removeCallbacks(tick);
    }
}
