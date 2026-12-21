package ru.doronkino.helper;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.ToneGenerator;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.KeyEvent;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ButtonService extends Service {

    MediaSession ms;
    TextToSpeech tts;
    boolean ttsOk;
    long lastT;
    AudioManager audioManager;
    AudioFocusRequest focusRequest;
    AudioTrack silentTrack;
    ToneGenerator tone;
    Handler h = new Handler(Looper.getMainLooper());
    SpeechRecognizer sr;
    boolean listening;
    boolean wxBusy;
    long lastWx;
    ConnectivityManager cm;
    ConnectivityManager.NetworkCallback netCb;

    Runnable wxTick = new Runnable() {
        @Override
        public void run() {
            fetchWx();
            h.postDelayed(this, 30L * 60 * 1000);
        }
    };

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
                .setContentText("Нажмите на наушник и говорите")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true)
                .build();
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        try {
            startForeground(1, n, type);
        } catch (Exception e) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            Store.log(this, "Служба без микрофона: " + e.getClass().getSimpleName());
        }
        Store.log(this, "Служба запущена");

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        try {
            AudioAttributes attributes = new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build();
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attributes)
                    .setOnAudioFocusChangeListener(change -> { })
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
            silentTrack.write(silence, 0, silence.length);
            silentTrack.setLoopPoints(0, sampleRate, -1);
            silentTrack.play();
        } catch (Exception e) {
            Store.log(this, "Ошибка аудио: " + e.getMessage());
        }
        try {
            tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 60);
        } catch (Exception e) {
            Store.log(this, "Ошибка сигнала");
        }
        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(new Locale("ru", "RU"));
                ttsOk = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                if (!ttsOk) Store.log(this, "Нет русского голоса озвучки");
            }
        });

        ms = new MediaSession(this, "dp");
        ms.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        ms.setCallback(new MediaSession.Callback() {
            @Override
            public boolean onMediaButtonEvent(Intent i) {
                return false;
            }

            @Override
            public void onPause() {
                handle(KeyEvent.KEYCODE_MEDIA_PAUSE);
                setState(PlaybackState.STATE_PAUSED, 0f);
            }

            @Override
            public void onPlay() {
                handle(KeyEvent.KEYCODE_MEDIA_PLAY);
                setState(PlaybackState.STATE_PLAYING, 1f);
            }
        });
        setState(PlaybackState.STATE_PLAYING, 1f);
        ms.setActive(true);

        try {
            cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            netCb = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    if (System.currentTimeMillis() - lastWx > 10L * 60 * 1000) {
                        h.post(() -> fetchWx());
                    }
                }
            };
            cm.registerDefaultNetworkCallback(netCb);
        } catch (Exception e) {
            netCb = null;
        }
        h.post(wxTick);
    }

    void setState(int state, float speed) {
        ms.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE)
                .setState(state, 0, speed)
                .build());
    }

    void handle(int code) {
        long t = System.currentTimeMillis();
        if (t - lastT < 700) return;
        lastT = t;
        if (listening) return;
        Store.log(this, "Кнопка: " + KeyEvent.keyCodeToString(code));
        try {
            ((Vibrator) getSystemService(VIBRATOR_SERVICE))
                    .vibrate(VibrationEffect.createOneShot(200, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) { }
        if (tone != null) tone.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
        h.postDelayed(() -> listen(), 500);
    }

    void listen() {
        if (listening) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Store.log(this, "Нет разрешения на микрофон");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Store.log(this, "Распознавание речи недоступно");
            speak("Распознавание речи недоступно");
            return;
        }
        listening = true;
        try {
            sr = SpeechRecognizer.createSpeechRecognizer(this);
            sr.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle b) { }

                @Override
                public void onBeginningOfSpeech() { }

                @Override
                public void onRmsChanged(float v) { }

                @Override
                public void onBufferReceived(byte[] bytes) { }

                @Override
                public void onEndOfSpeech() { }

                @Override
                public void onPartialResults(Bundle b) { }

                @Override
                public void onEvent(int i, Bundle b) { }

                @Override
                public void onError(int e) {
                    Store.log(ButtonService.this, "Ошибка распознавания: " + e);
                    finishListen();
                    speak("Не расслышал");
                }

                @Override
                public void onResults(Bundle b) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    finishListen();
                    String text = (r == null || r.isEmpty()) ? "" : r.get(0);
                    Store.log(ButtonService.this, "Услышал: " + text);
                    String a = Brain.handle(ButtonService.this, text);
                    Store.log(ButtonService.this, "Ответ: " + a);
                    speak(a);
                }
            });
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU");
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
            i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            sr.startListening(i);
            h.postDelayed(() -> {
                if (listening) {
                    Store.log(ButtonService.this, "Время ожидания речи вышло");
                    finishListen();
                }
            }, 15000);
        } catch (Exception e) {
            Store.log(this, "Сбой запуска распознавания: " + e.getMessage());
            finishListen();
        }
    }

    void finishListen() {
        listening = false;
        try {
            if (sr != null) {
                sr.destroy();
            }
        } catch (Exception ignored) { }
        sr = null;
    }

    void speak(String text) {
        if (ttsOk && tts != null) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "r");
        }
    }

    void fetchWx() {
        if (wxBusy) return;
        wxBusy = true;
        lastWx = System.currentTimeMillis();
        new Thread(() -> {
            HttpURLConnection c = null;
            try {
                URL u = new URL("https://api.open-meteo.com/v1/forecast?latitude=59.22&longitude=39.89"
                        + "&daily=temperature_2m_max,temperature_2m_min,precipitation_sum"
                        + "&timezone=Europe%2FMoscow&forecast_days=7");
                c = (HttpURLConnection) u.openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(15000);
                BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String l;
                while ((l = br.readLine()) != null) sb.append(l);
                JSONObject d = new JSONObject(sb.toString()).getJSONObject("daily");
                JSONArray tm = d.getJSONArray("time");
                JSONArray mx = d.getJSONArray("temperature_2m_max");
                JSONArray mn = d.getJSONArray("temperature_2m_min");
                JSONArray pr = d.getJSONArray("precipitation_sum");
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < tm.length(); i++) {
                    if (i > 0) out.append("\n");
                    out.append(Brain.fmtDay(tm.getString(i))).append(": ")
                            .append(Math.round(mn.getDouble(i))).append("…")
                            .append(Math.round(mx.getDouble(i))).append("°C, осадки ")
                            .append(pr.getDouble(i)).append(" мм");
                }
                Store.put(this, "wx", out.toString());
                Store.put(this, "wxts", String.valueOf(System.currentTimeMillis()));
                Store.put(this, "wxerr", "");
            } catch (Exception e) {
                Store.put(this, "wxerr", "Не удалось обновить погоду: " + e.getClass().getSimpleName());
            } finally {
                if (c != null) c.disconnect();
                wxBusy = false;
            }
        }).start();
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        h.removeCallbacksAndMessages(null);
        finishListen();
        try {
            if (cm != null && netCb != null) cm.unregisterNetworkCallback(netCb);
        } catch (Exception ignored) { }
        if (ms != null) ms.release();
        if (tts != null) tts.shutdown();
        if (tone != null) tone.release();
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

class Store {
    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("dp", 0);
    }

    static String get(Context c, String k, String d) {
        return sp(c).getString(k, d);
    }

    static void put(Context c, String k, String v) {
        sp(c).edit().putString(k, v).apply();
    }

    static void log(Context c, String m) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        StringBuilder sb = new StringBuilder(time + "  " + m);
        String[] a = get(c, "log", "").split("\n");
        for (int i = 0; i < a.length && i < 59; i++) {
            if (!a[i].isEmpty()) sb.append("\n").append(a[i]);
        }
        put(c, "log", sb.toString());
    }

    static JSONArray recs(Context c) {
        try {
            return new JSONArray(get(c, "rec", "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    static void addRec(Context c, String a, String o, double q, String u, String raw) {
        try {
            JSONArray r = recs(c);
            JSONObject j = new JSONObject();
            j.put("t", System.currentTimeMillis());
            j.put("a", a);
            j.put("o", o);
            j.put("q", q);
            j.put("u", u);
            j.put("raw", raw);
            r.put(j);
            put(c, "rec", r.toString());
        } catch (Exception ignored) { }
    }
}

class Brain {
    static final String[][] PL = {
            {"чеснок", "чесн"}, {"помидоры", "помид|томат"}, {"огурцы", "огур"}, {"кабачки", "кабач"},
            {"картофель", "картоф|картош"}, {"морковь", "морков"}, {"свёкла", "свёкл|свекл"},
            {"лук", "лук"}, {"капуста", "капуст"}, {"яблони", "яблон|яблок"},
            {"клубника", "клубник"}, {"смородина", "смородин"}, {"малина", "малин"}
    };
    static final String[][] RULES = {
            {"чеснок", "0", "10"}, {"помидоры", "3", "10"}, {"огурцы", "2", "10"},
            {"кабачки", "3", "14"}, {"картофель", "0", "14"}
    };
    static final Pattern QTY = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(кг|килограмм\\w*|шт\\w*|ведр\\w*|литр\\w*)");
    static final long DAY = 86400000L;

    static boolean has(String t, String re) {
        return Pattern.compile(re).matcher(t).find();
    }

    static String actionOf(String t) {
        if (has(t, "пропол|полол")) return "прополка";
        if (has(t, "пол(ил|ив|ей|ью)")) return "полив";
        if (has(t, "собр|урожа|накопал|нарвал|срезал")) return "сбор";
        if (has(t, "подкорм|удобр|подсып")) return "подкормка";
        if (has(t, "опрыск|обработ")) return "обработка";
        return null;
    }

    static String plantOf(String t) {
        for (String[] p : PL) {
            if (has(t, p[1])) return p[0];
        }
        return null;
    }

    static String unit(String s) {
        if (s.startsWith("кг") || s.startsWith("килограмм")) return "кг";
        if (s.startsWith("шт")) return "шт";
        if (s.startsWith("ведр")) return "ведер";
        return "л";
    }

    static String num(double q) {
        return q == Math.rint(q) ? String.valueOf((long) q) : String.valueOf(q);
    }

    static String fmtDay(String s) {
        try {
            Date d = new SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(s);
            return new SimpleDateFormat("EEE d MMM", new Locale("ru")).format(d);
        } catch (Exception e) {
            return s;
        }
    }

    static long sod(long t) {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(t);
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    static String when(long t) {
        return new SimpleDateFormat("d MMMM", new Locale("ru")).format(new Date(t));
    }

    static String fmtRec(JSONObject j) {
        String s = new SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(new Date(j.optLong("t")))
                + "  " + j.optString("a");
        if (!j.optString("o").isEmpty()) s += " — " + j.optString("o");
        if (j.optDouble("q", 0) > 0) s += ", " + num(j.optDouble("q")) + " " + j.optString("u");
        return s;
    }

    static long lastOf(JSONArray r, String a, String o) {
        long best = 0;
        for (int i = 0; i < r.length(); i++) {
            JSONObject j = r.optJSONObject(i);
            if (j == null) continue;
            if (a != null && !a.equals(j.optString("a"))) continue;
            if (o != null && !o.equals(j.optString("o"))) continue;
            best = Math.max(best, j.optLong("t"));
        }
        return best;
    }

    static String handle(Context c, String raw) {
        String t = raw.toLowerCase(new Locale("ru")).trim();
        if (t.isEmpty()) return "Не расслышал";
        try {
            Matcher m0 = Pattern.compile("запомни\\W+(.+?)\\s+(в|на|у|за|под|около|возле)\\s+(.+)").matcher(t);
            if (t.startsWith("запомни") && m0.find()) {
                JSONObject it = new JSONObject(Store.get(c, "items", "{}"));
                it.put(m0.group(1), m0.group(2) + " " + m0.group(3));
                Store.put(c, "items", it.toString());
                return "Запомнил: " + m0.group(1) + " — " + m0.group(2) + " " + m0.group(3);
            }
            boolean q = has(t, "^(когда|где|сколько|что|какая|какой|какие|будет|чем|как|покажи)") || raw.trim().endsWith("?");
            String a = actionOf(t), p = plantOf(t);
            if (!q && a != null) {
                double qv = 0;
                String u = "";
                Matcher mq = QTY.matcher(t);
                if (mq.find()) {
                    qv = Double.parseDouble(mq.group(1).replace(',', '.'));
                    u = unit(mq.group(2));
                }
                Store.addRec(c, a, p == null ? "" : p, qv, u, raw);
                return "Записал: " + a + (p != null ? " — " + p : "") + (qv > 0 ? ", " + num(qv) + " " + u : "");
            }
            if (has(t, "погод|дожд|прогноз|заморозк")) return weatherShort(c);
            if (has(t, "^когда")) {
                long l = lastOf(Store.recs(c), a, p);
                if (l == 0) return "Записей о такой работе нет";
                long d = (sod(System.currentTimeMillis()) - sod(l)) / DAY;
                return (a == null ? "Работа" : a) + (p != null ? " — " + p : "") + ": "
                        + (d == 0 ? "сегодня" : d + " дн. назад") + ", " + when(l);
            }
            if (has(t, "сколько") && has(t, "собр|урожа")) {
                Map<String, Double> sum = new LinkedHashMap<>();
                JSONArray r = Store.recs(c);
                for (int i = 0; i < r.length(); i++) {
                    JSONObject j = r.optJSONObject(i);
                    if (j == null || !"сбор".equals(j.optString("a")) || j.optDouble("q", 0) <= 0) continue;
                    if (p != null && !p.equals(j.optString("o"))) continue;
                    String k = j.optString("o") + " " + j.optString("u");
                    Double old = sum.get(k);
                    sum.put(k, (old == null ? 0 : old) + j.optDouble("q"));
                }
                if (sum.isEmpty()) return "Записей о сборе урожая нет";
                StringBuilder sb = new StringBuilder("Собрано: ");
                for (Map.Entry<String, Double> e : sum.entrySet()) {
                    sb.append(e.getKey().trim()).append(" ").append(num(e.getValue())).append("; ");
                }
                return sb.toString();
            }
            if (has(t, "^где|где ")) {
                JSONObject it = new JSONObject(Store.get(c, "items", "{}"));
                StringBuilder sb = new StringBuilder();
                Iterator<String> ks = it.keys();
                while (ks.hasNext()) {
                    String k = ks.next();
                    String st = k.length() >= 5 ? k.substring(0, k.length() - 2) : k;
                    if (t.contains(st)) sb.append(k).append(" — ").append(it.getString(k)).append(". ");
                }
                return sb.length() > 0 ? sb.toString() : "Не знаю. Скажите: запомни грабли в сарае";
            }
            if (has(t, "что.*(делать|сегодня|нужно сделать)|план")) return plan(c);
        } catch (Exception e) {
            return "Сбой разбора: " + e.getClass().getSimpleName();
        }
        return "Не понял. Скажите, например: прополол чеснок";
    }

    static String weatherShort(Context c) {
        String wx = Store.get(c, "wx", "");
        if (wx.isEmpty()) return "Прогноза пока нет, он загрузится при появлении интернета";
        String[] l = wx.split("\n");
        long age = (System.currentTimeMillis() - Long.parseLong(Store.get(c, "wxts", "0"))) / 3600000L;
        return l[0] + ". " + (l.length > 1 ? l[1] + "." : "") + (age >= 12 ? " Прогноз устарел." : "");
    }

    static String plan(Context c) {
        JSONArray r = Store.recs(c);
        long today = sod(System.currentTimeMillis());
        StringBuilder sb = new StringBuilder();
        for (String[] ru : RULES) {
            String[] acts = {"полив", "прополка"};
            for (int k = 0; k < 2; k++) {
                int iv = Integer.parseInt(ru[k + 1]);
                if (iv == 0) continue;
                long l = lastOf(r, acts[k], ru[0]);
                long d = l == 0 ? -1 : (today - sod(l)) / DAY;
                if (l == 0 || d >= iv) {
                    sb.append(acts[k]).append(" — ").append(ru[0])
                            .append(l == 0 ? " (записей нет)" : " (" + d + " дн. назад)").append("; ");
                }
            }
        }
        return sb.length() == 0 ? "Срочных работ по записям нет" : "Сегодня: " + sb;
    }

    static String journal(Context c) {
        StringBuilder sb = new StringBuilder("Записи работ:\n");
        JSONArray r = Store.recs(c);
        if (r.length() == 0) sb.append("пока нет\n");
        for (int i = r.length() - 1; i >= 0 && i >= r.length() - 25; i--) {
            JSONObject j = r.optJSONObject(i);
            if (j != null) sb.append(fmtRec(j)).append("\n");
        }
        sb.append("\nПредметы:\n");
        try {
            JSONObject it = new JSONObject(Store.get(c, "items", "{}"));
            if (it.length() == 0) sb.append("пока нет (скажите: запомни грабли в сарае)\n");
            Iterator<String> ks = it.keys();
            while (ks.hasNext()) {
                String k = ks.next();
                sb.append(k).append(" — ").append(it.getString(k)).append("\n");
            }
        } catch (Exception ignored) { }
        sb.append("\nСобытия:\n").append(Store.get(c, "log", "пока пусто"));
        return sb.toString();
    }

    static String weather(Context c) {
        String wx = Store.get(c, "wx", "");
        StringBuilder sb = new StringBuilder();
        if (wx.isEmpty()) {
            sb.append("Прогноза пока нет. Он загрузится сам, когда появится интернет.");
        } else {
            long ts = Long.parseLong(Store.get(c, "wxts", "0"));
            long hrs = (System.currentTimeMillis() - ts) / 3600000L;
            sb.append("Обновлено: ").append(new SimpleDateFormat("d MMM HH:mm", new Locale("ru")).format(new Date(ts)));
            if (hrs >= 12) sb.append("  (УСТАРЕЛО: ").append(hrs).append(" ч)");
            sb.append("\nМесто: Вологда (координаты по умолчанию)\n\n").append(wx);
        }
        String err = Store.get(c, "wxerr", "");
        if (!err.isEmpty()) sb.append("\n\n").append(err);
        return sb.toString();
    }

    static String stats(Context c) {
        JSONArray r = Store.recs(c);
        long now = System.currentTimeMillis(), today = sod(now);
        Map<String, Integer> cnt = new LinkedHashMap<>();
        Map<String, Double> har = new LinkedHashMap<>();
        for (int i = 0; i < r.length(); i++) {
            JSONObject j = r.optJSONObject(i);
            if (j == null) continue;
            if (now - j.optLong("t") <= 30 * DAY) {
                String a = j.optString("a");
                Integer o = cnt.get(a);
                cnt.put(a, o == null ? 1 : o + 1);
            }
            if ("сбор".equals(j.optString("a")) && j.optDouble("q", 0) > 0) {
                String k = j.optString("o") + " " + j.optString("u");
                Double o = har.get(k);
                har.put(k, (o == null ? 0 : o) + j.optDouble("q"));
            }
        }
        StringBuilder sb = new StringBuilder("Работ за 30 дней:\n");
        if (cnt.isEmpty()) sb.append("пока нет данных\n");
        for (Map.Entry<String, Integer> e : cnt.entrySet()) sb.append(e.getKey()).append(": ").append(e.getValue()).append("\n");
        sb.append("\nУрожай за всё время:\n");
        if (har.isEmpty()) sb.append("пока нет\n");
        for (Map.Entry<String, Double> e : har.entrySet()) sb.append(e.getKey().trim()).append(": ").append(num(e.getValue())).append("\n");
        sb.append("\nДней с последней работы:\n");
        for (String[] ru : RULES) {
            long w = lastOf(r, "полив", ru[0]), p = lastOf(r, "прополка", ru[0]);
            sb.append(ru[0]).append(": полив ").append(w == 0 ? "—" : (today - sod(w)) / DAY + " дн.")
                    .append(", прополка ").append(p == 0 ? "—" : (today - sod(p)) / DAY + " дн.").append("\n");
        }
        sb.append("\n").append(summary(c, today)).append("\n").append(summary(c, today - DAY));
        sb.append("\n\n").append(plan(c));
        return sb.toString();
    }

    static String summary(Context c, long dayStart) {
        JSONArray r = Store.recs(c);
        StringBuilder sb = new StringBuilder("Сводка за " + when(dayStart) + ":\n");
        int n = 0;
        for (int i = 0; i < r.length(); i++) {
            JSONObject j = r.optJSONObject(i);
            if (j == null) continue;
            long t = j.optLong("t");
            if (t >= dayStart && t < dayStart + DAY) {
                sb.append("• ").append(fmtRec(j).substring(6)).append("\n");
                n++;
            }
        }
        if (n == 0) sb.append("• записей нет\n");
        return sb.toString();
    }
}
