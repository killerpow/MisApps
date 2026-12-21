package com.juanmi.apps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Servicio en primer plano que reproduce la emisora de la alarma.
 * Se mantiene activo con pantalla apagada, con una notificación con botón "Parar".
 */
public class RadioServicio extends Service {

    private static final String CANAL = "radio_alarma";
    private static final String ACCION_PARAR = "com.juanmi.apps.RADIO_PARAR";
    private static final long MAXIMO_MS = 60L * 60 * 1000; // se apaga solo tras 60 minutos

    private MediaPlayer mp;
    private PowerManager.WakeLock wakeLock;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable apagarTarde = this::parar;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACCION_PARAR.equals(intent.getAction())) {
            parar();
            return START_NOT_STICKY;
        }
        String url = intent == null ? null : intent.getStringExtra("url");
        String nombre = intent == null ? null : intent.getStringExtra("nombre");
        if (nombre == null || nombre.isEmpty()) nombre = "Radio";

        crearCanal();
        Intent abrir = new Intent(this, MainActivity.class);
        PendingIntent pAbrir = PendingIntent.getActivity(this, 0, abrir,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
        Intent stop = new Intent(this, RadioServicio.class).setAction(ACCION_PARAR);
        PendingIntent pParar = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        b.setContentTitle("Alarma: " + nombre)
                .setContentText("Reproduciendo la emisora")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentIntent(pAbrir)
                .setOngoing(true)
                .addAction(0, "Parar", pParar);
        startForeground(1, b.build());

        if (url != null && !url.isEmpty()) reproducir(url);
        else parar();
        return START_NOT_STICKY;
    }

    private void reproducir(String url) {
        liberarReproductor();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "miapp:radioalarma");
            wakeLock.acquire(MAXIMO_MS + 60000);
        }
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(MediaPlayer::start);
            mp.setOnErrorListener((m, what, extra) -> { parar(); return true; });
            mp.setDataSource(url);
            mp.prepareAsync();
        } catch (Exception e) {
            parar();
            return;
        }
        handler.removeCallbacks(apagarTarde);
        handler.postDelayed(apagarTarde, MAXIMO_MS);
    }

    private void liberarReproductor() {
        if (mp != null) {
            try { mp.reset(); } catch (Exception ignored) { }
            try { mp.release(); } catch (Exception ignored) { }
            mp = null;
        }
    }

    private void parar() {
        handler.removeCallbacks(apagarTarde);
        liberarReproductor();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        stopForeground(true);
        stopSelf();
    }

    private void crearCanal() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.createNotificationChannel(
                new NotificationChannel(CANAL, "Alarma de radio", NotificationManager.IMPORTANCE_HIGH));
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(apagarTarde);
        liberarReproductor();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
