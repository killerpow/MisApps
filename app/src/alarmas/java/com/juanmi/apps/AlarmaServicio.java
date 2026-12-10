package com.juanmi.apps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.Settings;
import android.view.KeyEvent;

import org.json.JSONObject;

/**
 * Hace sonar la alarma en primer plano (tono, radio, Spotify u otra app) aunque no se pueda abrir
 * la pantalla de alarma. La notificación lleva Posponer y Apagar.
 */
public class AlarmaServicio extends Service {
    static final String ACC_SONAR = "sonar", ACC_POSPONER = "posponer", ACC_APAGAR = "apagar";
    static volatile AlarmaServicio vivo;
    static volatile String estado = "";

    JSONObject a = new JSONObject();
    private MediaPlayer mp;
    private Vibrator vib;
    private PowerManager.WakeLock wl;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean tonoPuesto = false, parado = false;
    private float volActual = 0.15f;

    @Override public IBinder onBind(Intent i) { return null; }

    static void enviar(Context c, String acc, String json) {
        Intent i = new Intent(c, AlarmaServicio.class).setAction(acc);
        if (json != null) i.putExtra("alarma", json);
        if (Build.VERSION.SDK_INT >= 26 && ACC_SONAR.equals(acc)) c.startForegroundService(i);
        else c.startService(i);
    }

    @Override
    public int onStartCommand(Intent in, int flags, int startId) {
        String acc = in == null ? null : in.getAction();
        if (ACC_POSPONER.equals(acc)) { if (esExterna()) tecla(KeyEvent.KEYCODE_MEDIA_PAUSE); Programador.posponer(this, a.optString("id"), Math.max(1, a.optInt("pos", 10))); terminar(); return START_NOT_STICKY; }
        if (ACC_APAGAR.equals(acc)) { Programador.apagada(this, a.optString("id")); terminar(); return START_NOT_STICKY; }
        if (!ACC_SONAR.equals(acc)) { stopSelf(); return START_NOT_STICKY; }
        parar();
        h.removeCallbacksAndMessages(null);
        tonoPuesto = false; parado = false;
        try { a = new JSONObject(in.getStringExtra("alarma")); } catch (Exception e) { a = new JSONObject(); }
        vivo = this;
        estado = "";
        primerPlano();
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "midespertador:alarma");
            wl.acquire(Math.max(1, a.optInt("dura", 10)) * 60000L + 60000L);
        } catch (Throwable ignored) { }
        abrirPantalla();
        empezar();
        h.postDelayed(() -> { if (!parado) { Programador.apagada(this, a.optString("id")); terminar(); } }, Math.max(1, a.optInt("dura", 10)) * 60000L);
        return START_NOT_STICKY;
    }

    private PendingIntent piServ(String acc, int code) {
        Intent i = new Intent(this, AlarmaServicio.class).setAction(acc);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, code, i, f);
    }

    private PendingIntent piPantalla() {
        Intent v = new Intent(this, AlarmaActividad.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getActivity(this, 4243, v, f);
    }

    private Notification aviso() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(AlarmaReceptor.CANAL, "Alarmas sonando", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(null, null);
            ch.setBypassDnd(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        String nombre = a.optString("nombre", "").isEmpty() ? "Alarma" : a.optString("nombre");
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, AlarmaReceptor.CANAL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("⏰ " + nombre)
                .setContentText(estado.isEmpty() ? "Sonando" : estado)
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(piPantalla())
                .setFullScreenIntent(piPantalla(), true)
                // solo Posponer: para apagar hay que abrir la pantalla de la alarma y mantener pulsado (así no se apaga sin querer)
                .addAction(new Notification.Action.Builder(null, "😴 Posponer " + Math.max(1, a.optInt("pos", 10)) + " min", piServ(ACC_POSPONER, 4244)).build());
        return b.build();
    }

    private void primerPlano() {
        Notification n = aviso();
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(AlarmaReceptor.NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            else startForeground(AlarmaReceptor.NOTIF, n);
        } catch (Throwable t) {
            try { ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(AlarmaReceptor.NOTIF, n); } catch (Throwable ignored) { }
        }
    }

    void ponerEstado(String s) {
        estado = s;
        try { ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).notify(AlarmaReceptor.NOTIF, aviso()); } catch (Throwable ignored) { }
        AlarmaActividad act = AlarmaActividad.viva;
        if (act != null) act.refrescar();
    }

    private void abrirPantalla() {
        try { startActivity(new Intent(this, AlarmaActividad.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION)); } catch (Throwable ignored) { }
    }

    private boolean esExterna() { String t = a.optString("tipo", "tono"); return "spotify".equals(t) || "app".equals(t); }

    private int rampa = 0;
    /** Pone el volumen del canal; con «subir poco a poco» empieza bajito y sube hasta el elegido en ~1 minuto. */
    private void volumen(int stream, int pct) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(stream), meta = Math.max(1, Math.round(max * pct / 100f));
            if (!a.optBoolean("suave", true) || meta <= 1) { am.setStreamVolume(stream, meta, 0); return; }
            final int mi = ++rampa;
            am.setStreamVolume(stream, 1, 0);
            long paso = Math.max(1500, 60000L / meta);
            h.postDelayed(new Runnable() {
                @Override public void run() {
                    if (parado || mi != rampa) return;
                    int v = am.getStreamVolume(stream);
                    if (v < meta) { am.setStreamVolume(stream, v + 1, 0); h.postDelayed(this, paso); }
                }
            }, paso);
        } catch (Throwable ignored) { }
    }

    private void empezar() {
        String t = a.optString("tipo", "tono");
        int vol = a.optInt("vol", 80);
        if (a.optBoolean("vibrar", true)) vibrar();
        if ("radio".equals(t)) {
            volumen(AudioManager.STREAM_ALARM, vol);
            ponerEstado("📻 Conectando con " + a.optString("radioNom", "la radio") + "…");
            reproducir(Uri.parse(a.optString("url")), true);
            h.postDelayed(() -> { if (!parado && (mp == null || !mp.isPlaying())) { ponerEstado("La radio no responde: suena el tono"); tono(); } }, 20000);
        } else if (esExterna()) {
            volumen(AudioManager.STREAM_MUSIC, vol);
            abrirExterna(t);
        } else {
            volumen(AudioManager.STREAM_ALARM, vol);
            ponerEstado("🔔 Sonando");
            tono();
        }
    }

    void tono() {
        if (tonoPuesto || parado) return;
        tonoPuesto = true;
        if (!"tono".equals(a.optString("tipo", "tono")) && !"radio".equals(a.optString("tipo"))) volumen(AudioManager.STREAM_ALARM, a.optInt("vol", 80));
        Uri u = null;
        String s = a.optString("tono", "");
        if (!s.isEmpty()) u = Uri.parse(s);
        if (u == null) u = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
        if (u == null) u = Settings.System.DEFAULT_ALARM_ALERT_URI;
        if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        reproducir(u, false);
    }

    private void reproducir(Uri u, boolean radio) {
        parar();
        try {
            mp = new MediaPlayer();
            mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(radio ? AudioAttributes.CONTENT_TYPE_MUSIC : AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            mp.setDataSource(this, u);
            mp.setLooping(!radio);
            volActual = 1f;
            mp.setVolume(1f, 1f);
            mp.setOnPreparedListener(p -> {
                if (parado) return;
                p.start();
                if (radio) ponerEstado("📻 " + a.optString("radioNom", "Radio"));
            });
            mp.setOnErrorListener((p, w, e) -> {
                if (!parado) {
                    if (radio) { ponerEstado("La radio no funciona: suena el tono"); h.post(this::tono); }
                    else if (!u.equals(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))) { tonoPuesto = false; a.remove("tono"); h.post(this::tono); }
                }
                return true;
            });
            mp.prepareAsync();
        } catch (Throwable e) {
            if (radio) h.post(this::tono);
        }
    }

    private void subir() {
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (parado || mp == null) return;
                volActual = Math.min(1f, volActual + 0.04f);
                try { mp.setVolume(volActual, volActual); } catch (Throwable ignored) { }
                if (volActual < 1f) h.postDelayed(this, 1700);
            }
        }, 1700);
    }

    private void vibrar() {
        try {
            vib = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            long[] pat = {0, 800, 600};
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(pat, 0),
                    new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            else vib.vibrate(pat, 0);
        } catch (Throwable ignored) { }
    }

    private void tecla(int code) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            long t = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0));
        } catch (Throwable ignored) { }
    }

    /** Envía la tecla de reproducir directamente a una app concreta. */
    private void teclaA(String pkg, int code) {
        if (pkg == null || pkg.isEmpty()) return;
        long t = SystemClock.uptimeMillis();
        for (int accion : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP}) {
            try {
                Intent i = new Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg)
                        .putExtra(Intent.EXTRA_KEY_EVENT, new KeyEvent(t, t, accion, code, 0));
                sendBroadcast(i);
            } catch (Throwable ignored) { }
        }
    }

    private void abrirExterna(String t) {
        Intent i;
        String nom;
        if ("spotify".equals(t)) {
            nom = "Spotify";
            String uri = a.optString("spotify", "");
            if (!uri.isEmpty()) {
                i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage("com.spotify.music");
                if (getPackageManager().resolveActivity(i, 0) == null) i = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
            } else i = getPackageManager().getLaunchIntentForPackage("com.spotify.music");
        } else {
            nom = a.optString("appNom", "la app");
            String pk = a.optString("pkg", "");
            i = pk.isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(pk);
            if (i != null) i.addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        }
        if (i == null) { ponerEstado("No encuentro " + nom + ": suena el tono"); tono(); return; }
        ponerEstado("▶️ Abriendo " + nom + "…");
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) { }
        // Aunque Android no deje mostrar la app, la tecla «play» pone en marcha la última música
        boolean play = "spotify".equals(t) || a.optBoolean("play", false);
        if (play && !"spotify".equals(t)) {
            // otra app: el «play» se le manda SOLO a esa app (no al último reproductor, que suele ser Spotify)
            String pk = a.optString("pkg", "");
            h.postDelayed(() -> { if (!musica()) teclaA(pk, KeyEvent.KEYCODE_MEDIA_PLAY); }, 5000);
            h.postDelayed(() -> { if (!musica()) teclaA(pk, KeyEvent.KEYCODE_MEDIA_PLAY); }, 10000);
        } else if (play) {
            h.postDelayed(() -> tecla(KeyEvent.KEYCODE_MEDIA_PLAY), 3500);
            h.postDelayed(() -> { if (!musica()) tecla(KeyEvent.KEYCODE_MEDIA_PLAY); }, 8000);
            h.postDelayed(() -> { if (!musica()) tecla(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); }, 13000);
        }
        h.postDelayed(() -> {
            if (parado) return;
            if (musica()) { ponerEstado("🎵 Sonando " + nom); }
            else { ponerEstado(nom + " no suena: suena el tono"); tono(); }
        }, 22000);
    }

    private boolean musica() {
        try { return ((AudioManager) getSystemService(Context.AUDIO_SERVICE)).isMusicActive(); } catch (Throwable e) { return false; }
    }

    private void parar() {
        if (mp != null) { try { mp.stop(); } catch (Throwable ignored) { } try { mp.release(); } catch (Throwable ignored) { } mp = null; }
    }

    void terminar() {
        parado = true;
        h.removeCallbacksAndMessages(null);
        parar();
        if (vib != null) try { vib.cancel(); } catch (Throwable ignored) { }
        if (wl != null && wl.isHeld()) try { wl.release(); } catch (Throwable ignored) { }
        AlarmaActividad act = AlarmaActividad.viva;
        if (act != null) act.finish();
        vivo = null;
        try { stopForeground(true); } catch (Throwable ignored) { }
        try { ((NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE)).cancel(AlarmaReceptor.NOTIF); } catch (Throwable ignored) { }
        stopSelf();
    }

    @Override public void onDestroy() { super.onDestroy(); if (!parado) { parado = true; parar(); if (vib != null) vib.cancel(); } vivo = null; }
}
