package ru.doronkino.helper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.IBinder;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class ButtonService extends Service {
    MediaSession ms;
    TextToSpeech tts;
    boolean ttsOk;
    long lastT;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel("dp", "Помощник", NotificationManager.IMPORTANCE_LOW);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        Notification n = new Notification.Builder(this, "dp")
                .setContentTitle("Помощник слушает наушники")
                .setContentText("Нажмите на наушник")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        tts = new TextToSpeech(this, s -> {
            if (s == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("ru", "RU"));
                ttsOk = true;
            }
        });
        ms = new MediaSession(this, "dp");
        ms.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        ms.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent i) {
                KeyEvent e = (KeyEvent) i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e != null && e.getAction() == KeyEvent.ACTION_DOWN) {
                    handle(e.getKeyCode());
                }
                return true;
            }
        });
        ms.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build());
        ms.setActive(true);
    }

    void handle(int code) {
        long t = System.currentTimeMillis();
        if (t - lastT < 700) return;
        lastT = t;
        String line = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date())
                + "  кнопка " + KeyEvent.keyCodeToString(code);
        SharedPreferences sp = getSharedPreferences("dp", 0);
        String[] a = sp.getString("log", "").split("\n");
        StringBuilder sb = new StringBuilder(line);
        for (int i = 0; i < a.length && i < 49; i++) {
            if (!a[i].isEmpty()) sb.append("\n").append(a[i]);
        }
        sp.edit().putString("log", sb.toString()).apply();
        ((Vibrator) getSystemService(VIBRATOR_SERVICE))
                .vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE));
        if (ttsOk) tts.speak("Слушаю", TextToSpeech.QUEUE_FLUSH, null, "x");
    }

    @Override
    public int onStartCommand(Intent i, int f, int id) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (ms != null) ms.release();
        if (tts != null) tts.shutdown();
        super.onDestroy();
    }
}
