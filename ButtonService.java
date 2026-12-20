
package ru.doronkino.helper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.media.ToneGenerator;
import android.os.Build;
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

    AudioManager audioManager;
    AudioFocusRequest focusRequest;
    AudioTrack silentTrack;
    ToneGenerator tone;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    void log(String message) {
        SharedPreferences sp = getSharedPreferences("dp", 0);
        String old = sp.getString("log", "");
        String time = new SimpleDateFormat(
                "HH:mm:ss", Locale.getDefault()
        ).format(new Date());

        StringBuilder sb = new StringBuilder(
                time + "  " + message
        );

        String[] lines = old.split("\n");
        for (int i = 0; i < lines.length && i < 49; i++) {
            if (!lines[i].isEmpty()) {
                sb.append("\n").append(lines[i]);
            }
        }

        sp.edit().putString("log", sb.toString()).apply();
    }

    @Override
    public void onCreate() {
        super.onCreate();

        NotificationChannel ch = new NotificationChannel(
                "dp",
                "Помощник",
                NotificationManager.IMPORTANCE_LOW
        );

        getSystemService(NotificationManager.class)
                .createNotificationChannel(ch);

        Notification n = new Notification.Builder(this, "dp")
                .setContentTitle("Помощник слушает наушники")
                .setContentText("Нажмите на наушник")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build();

        startForeground(
                1,
                n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        );

        log("Служба запущена");

        audioManager = (AudioManager) getSystemService(
                Context.AUDIO_SERVICE
        );

        try {
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();

            focusRequest = new AudioFocusRequest.Builder(
                    AudioManager.AUDIOFOCUS_GAIN
            )
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(change -> {})
                    .build();

            audioManager.requestAudioFocus(focusRequest);

            int sampleRate = 8000;
            byte[] silence = new byte[sampleRate * 2];

            silentTrack = new AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(new AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build())
                    .setBufferSizeInBytes(silence.length)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build();

            silentTrack.write(
                    silence, 0, silence.length
            );

            silentTrack.setLoopPoints(
                    0, sampleRate, -1
            );

            silentTrack.play();

        } catch (Exception e) {
            log("Ошибка аудио: " + e.getMessage());
        }

        try {
            tone = new ToneGenerator(
                    AudioManager.STREAM_MUSIC, 50
            );
        } catch (Exception e) {
            log("Ошибка сигнала");
        }

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int result = tts.setLanguage(
                        new Locale("ru", "RU")
                );
                ttsOk = result != TextToSpeech.LANG_MISSING_DATA
                        && result != TextToSpeech.LANG_NOT_SUPPORTED;
            }
        });

        ms = new MediaSession(this, "dp");

        ms.setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        );

                ms.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent i) {
                return false;
            }

            @Override
            public void onPause() {
                handle(KeyEvent.KEYCODE_MEDIA_PAUSE);
                mms.setPlaybackState(new PlaybackState.Builder()
                        .setActions(
                                PlaybackState.ACTION_PLAY
                                | PlaybackState.ACTION_PAUSE
                                | PlaybackState.ACTION_PLAY_PAUSE
                        )
                        .setState(PlaybackState.STATE_PAUSED, 0, 0f)
                        .build());
            }

            @Override
            public void onPlay() {
                handle(KeyEvent.KEYCODE_MEDIA_PLAY);
                s.setPlaybackState(new PlaybackState.Builder()
                        .setActions(
                                PlaybackState.ACTION_PLAY
                                | PlaybackState.ACTION_PAUSE
                                | PlaybackState.ACTION_PLAY_PAUSE
                        )
                        .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                        .build());
            }
        });

        ms.setPlaybackState(new PlaybackState.Builder()
                .setActions(
                        PlaybackState.ACTION_PLAY
                        | PlaybackState.ACTION_PAUSE
                        | PlaybackState.ACTION_PLAY_PAUSE
                )
                .setState(
                        PlaybackState.STATE_PLAYING, 0, 1f
                )
                .build());

        ms.setActive(true);
    }

    void handle(int code) {
        long t = System.currentTimeMillis();

        if (t - lastT < 700) return;
        lastT = t;

        log("Кнопка: " + KeyEvent.keyCodeToString(code));

        try {
            ((Vibrator) getSystemService(VIBRATOR_SERVICE))
                    .vibrate(
                            VibrationEffect.createOneShot(
                                    200,
                                    VibrationEffect.DEFAULT_AMPLITUDE
                            )
                    );
        } catch (Exception ignored) {}

        if (tone != null) {
            tone.startTone(
                    ToneGenerator.TONE_PROP_BEEP, 120
            );
        }

        if (ttsOk && tts != null) {
            tts.speak(
                    "Слушаю",
                    TextToSpeech.QUEUE_FLUSH,
                    null,
                    "x"
            );
        }
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (ms != null) {
            ms.release();
        }

        if (tts != null) {
            tts.shutdown();
        }

        if (tone != null) {
            tone.release();
        }

        if (silentTrack != null) {
            silentTrack.stop();
            silentTrack.release();
        }

        if (audioManager != null && focusRequest != null) {
            audioManager.abandonAudioFocusRequest(focusRequest);
        }

        super.onDestroy();
    }
}
