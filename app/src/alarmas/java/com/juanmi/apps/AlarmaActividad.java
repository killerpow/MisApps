package com.juanmi.apps;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Pantalla de la alarma: suena (tono, radio) o abre Spotify / otra app, con Posponer y Apagar. */
public class AlarmaActividad extends Activity {
    private JSONObject a;
    private MediaPlayer mp;
    private Vibrator vib;
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView estado, reloj;
    private boolean terminado = false, tonoPuesto = false;
    private float volActual = 0.15f;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && !esExterna()) { /* el desbloqueo no hace falta para apagar */ }
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        try { a = new JSONObject(getIntent().getStringExtra("alarma")); } catch (Exception e) { a = new JSONObject(); }
        construir();
        empezar();
        // se apaga sola pasados unos minutos
        int dura = Math.max(1, a.optInt("dura", 10));
        h.postDelayed(() -> { if (!terminado) apagar(false); }, dura * 60000L);
        h.post(tic);
    }

    private boolean esExterna() { String t = a.optString("tipo", "tono"); return "spotify".equals(t) || "app".equals(t); }

    private final Runnable tic = new Runnable() {
        @Override public void run() {
            if (reloj != null) reloj.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
            if (!terminado) h.postDelayed(this, 10000);
        }
    };

    private Button boton(String txt, int fondo, int color) {
        Button bt = new Button(this);
        bt.setText(txt);
        bt.setTextSize(22);
        bt.setAllCaps(false);
        bt.setTextColor(color);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fondo);
        g.setCornerRadius(48);
        bt.setBackground(g);
        bt.setPadding(30, 34, 30, 34);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 24, 0, 0);
        bt.setLayoutParams(lp);
        return bt;
    }

    private void construir() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(60, 60, 60, 60);
        l.setBackgroundColor(Color.rgb(15, 23, 42));
        TextView ic = new TextView(this);
        ic.setText("⏰");
        ic.setTextSize(64);
        ic.setGravity(Gravity.CENTER);
        l.addView(ic);
        reloj = new TextView(this);
        reloj.setTextSize(84);
        reloj.setTypeface(Typeface.DEFAULT_BOLD);
        reloj.setTextColor(Color.WHITE);
        reloj.setGravity(Gravity.CENTER);
        l.addView(reloj);
        TextView n = new TextView(this);
        n.setText(a.optString("nombre", "").isEmpty() ? "Alarma" : a.optString("nombre"));
        n.setTextSize(26);
        n.setTextColor(Color.rgb(226, 232, 240));
        n.setGravity(Gravity.CENTER);
        l.addView(n);
        estado = new TextView(this);
        estado.setTextSize(16);
        estado.setTextColor(Color.rgb(148, 163, 184));
        estado.setGravity(Gravity.CENTER);
        estado.setPadding(0, 16, 0, 30);
        l.addView(estado);
        int pos = Math.max(1, a.optInt("pos", 10));
        Button bp = boton("😴 Posponer " + pos + " min", Color.rgb(51, 65, 85), Color.WHITE);
        bp.setOnClickListener(v -> posponer(pos));
        l.addView(bp);
        Button ba = boton("Apagar", Color.rgb(251, 191, 36), Color.rgb(15, 23, 42));
        ba.setTypeface(Typeface.DEFAULT_BOLD);
        ba.setOnClickListener(v -> apagar(true));
        l.addView(ba);
        setContentView(l);
    }

    private void volumen(int stream, int pct) {
        try {
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            int max = am.getStreamMaxVolume(stream);
            am.setStreamVolume(stream, Math.max(1, Math.round(max * pct / 100f)), 0);
        } catch (Throwable ignored) { }
    }

    private void empezar() {
        String t = a.optString("tipo", "tono");
        int vol = a.optInt("vol", 80);
        if (a.optBoolean("vibrar", true)) vibrar();
        if ("radio".equals(t)) {
            volumen(AudioManager.STREAM_ALARM, vol);
            estado.setText("📻 Conectando con " + a.optString("radioNom", "la radio") + "…");
            reproducir(Uri.parse(a.optString("url")), true);
            h.postDelayed(() -> { if (!terminado && (mp == null || !mp.isPlaying())) { estado.setText("La radio no responde: suena el tono"); tono(); } }, 20000);
        } else if ("spotify".equals(t) || "app".equals(t)) {
            volumen(AudioManager.STREAM_MUSIC, vol);
            abrirExterna(t);
        } else {
            volumen(AudioManager.STREAM_ALARM, vol);
            tono();
        }
    }

    private void tono() {
        if (tonoPuesto) return;
        tonoPuesto = true;
        Uri u = null;
        String s = a.optString("tono", "");
        if (!s.isEmpty()) u = Uri.parse(s);
        if (u == null) u = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM);
        if (u == null) u = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (estado.getText().length() == 0) estado.setText("");
        reproducir(u, false);
    }

    private void reproducir(Uri u, boolean radio) {
        parar();
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(radio ? AudioAttributes.CONTENT_TYPE_MUSIC : AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            mp.setDataSource(this, u);
            mp.setLooping(!radio);
            boolean suave = a.optBoolean("suave", true);
            volActual = suave ? 0.12f : 1f;
            mp.setVolume(volActual, volActual);
            mp.setOnPreparedListener(p -> {
                p.start();
                if (radio) estado.setText("📻 " + a.optString("radioNom", "Radio"));
                if (suave) subir();
            });
            mp.setOnErrorListener((p, w, e) -> { if (radio && !terminado) { estado.setText("La radio no funciona: suena el tono"); h.post(this::tono); } return true; });
            mp.prepareAsync();
        } catch (Throwable e) {
            if (radio) tono();
        }
    }

    /** Sube el volumen poco a poco durante ~40 segundos. */
    private void subir() {
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (terminado || mp == null) return;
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
            if (Build.VERSION.SDK_INT >= 26) vib.vibrate(VibrationEffect.createWaveform(pat, 0));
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

    private void abrirExterna(String t) {
        Intent i = null;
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
            i = getPackageManager().getLaunchIntentForPackage(a.optString("pkg", ""));
        }
        if (i == null) { estado.setText("No se encuentra " + nom + ": suena el tono"); tono(); return; }
        estado.setText("▶️ Abriendo " + nom + "…");
        try { startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable e) { estado.setText("No se pudo abrir " + nom + ": suena el tono"); tono(); return; }
        boolean play = "spotify".equals(t) || a.optBoolean("play", true);
        if (play) {
            h.postDelayed(() -> tecla(KeyEvent.KEYCODE_MEDIA_PLAY), 4000);
            h.postDelayed(() -> { AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE); if (!am.isMusicActive()) tecla(KeyEvent.KEYCODE_MEDIA_PLAY); }, 9000);
        }
        // Si a los 25 s no suena nada, salta el tono para que despierte igual
        h.postDelayed(() -> {
            if (terminado) return;
            AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.isMusicActive()) { terminado = true; quitarAviso(); Programador.apagada(this, a.optString("id")); if (vib != null) vib.cancel(); finish(); }
            else { estado.setText(nom + " no suena: suena el tono"); volumen(AudioManager.STREAM_ALARM, a.optInt("vol", 80)); tono(); }
        }, 25000);
    }

    private void parar() {
        if (mp != null) { try { mp.stop(); } catch (Throwable ignored) { } try { mp.release(); } catch (Throwable ignored) { } mp = null; }
    }

    private void quitarAviso() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(AlarmaReceptor.NOTIF);
    }

    private void terminar() {
        terminado = true;
        h.removeCallbacksAndMessages(null);
        parar();
        if (vib != null) try { vib.cancel(); } catch (Throwable ignored) { }
        quitarAviso();
        finish();
    }

    private void posponer(int min) {
        Programador.posponer(this, a.optString("id"), min);
        terminar();
    }

    private void apagar(boolean manual) {
        Programador.apagada(this, a.optString("id"));
        terminar();
    }

    @Override public void onBackPressed() { /* no se quita con atrás: Apagar o Posponer */ }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        // los botones de volumen posponen, como en muchos despertadores
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (!esExterna() && a.optBoolean("volPospone", true)) { posponer(Math.max(1, a.optInt("pos", 10))); return true; }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onDestroy() { super.onDestroy(); if (!terminado) { parar(); if (vib != null) vib.cancel(); } }
}
