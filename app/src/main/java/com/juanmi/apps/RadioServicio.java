package com.juanmi.apps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Reproduce emisoras en segundo plano: servicio en primer plano con notificación
 * de control multimedia (pantalla de bloqueo y persiana de notificaciones).
 * Lo usan la alarma de radio y el reproductor de la app.
 */
public class RadioServicio extends Service {

    public static final String ACC_PLAY = "com.juanmi.apps.RADIO_PLAY";
    public static final String ACC_PAUSA = "com.juanmi.apps.RADIO_PAUSA";
    public static final String ACC_SIGUE = "com.juanmi.apps.RADIO_SIGUE";
    public static final String ACC_PARAR = "com.juanmi.apps.RADIO_PARAR";
    public static final String ACC_SIGUIENTE = "com.juanmi.apps.RADIO_SIGUIENTE";
    public static final String ACC_ANTERIOR = "com.juanmi.apps.RADIO_ANTERIOR";

    private static final String CANAL = "radio_media";
    private static final long MAXIMO_ALARMA_MS = 60L * 60 * 1000; // la alarma se apaga sola a los 60 min

    /** Estado accesible desde la web (mismo proceso). */
    private static volatile boolean sonando = false;
    private static volatile String urlActual = "";
    private static volatile String nombreActual = "";

    public static boolean estaSonando() { return sonando; }
    public static String urlSonando() { return urlActual; }

    private MediaPlayer mp;
    private PowerManager.WakeLock wakeLock;
    private MediaSession sesion;
    private boolean esAlarma = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable apagarAlarma = this::parar;

    /** Guarda la lista de emisoras (JSON [{url,nombre}]) para cambiar con los botones del coche. */
    public static void guardarLista(Context c, String json) {
        c.getSharedPreferences("radiolista", Context.MODE_PRIVATE).edit().putString("lista", json).apply();
    }

    /** Envía una orden al servicio sin pedirle que sea primer plano (pausa, seguir, parar). */
    public static void enviar(Context c, String accion) {
        c.startService(new Intent(c, RadioServicio.class).setAction(accion));
    }

    /** Arranca la reproducción de una emisora. */
    public static void reproducir(Context c, String url, String nombre, boolean alarma) {
        Intent i = new Intent(c, RadioServicio.class).setAction(ACC_PLAY)
                .putExtra("url", url).putExtra("nombre", nombre).putExtra("alarma", alarma);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
        else c.startService(i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String accion = intent == null ? null : intent.getAction();
        if (ACC_PARAR.equals(accion)) { parar(); return START_NOT_STICKY; }
        if (ACC_PAUSA.equals(accion)) { pausar(); return START_NOT_STICKY; }
        if (ACC_SIGUE.equals(accion)) { seguir(); return START_NOT_STICKY; }
        if (ACC_SIGUIENTE.equals(accion)) { cambiar(1); return START_NOT_STICKY; }
        if (ACC_ANTERIOR.equals(accion)) { cambiar(-1); return START_NOT_STICKY; }

        String url = intent == null ? null : intent.getStringExtra("url");
        if (url == null || url.isEmpty()) { parar(); return START_NOT_STICKY; }
        String nombre = intent.getStringExtra("nombre");
        if (nombre == null || nombre.isEmpty()) nombre = "Radio";
        esAlarma = intent.getBooleanExtra("alarma", false);
        empezar(url, nombre);
        return START_NOT_STICKY;
    }

    private void empezar(String url, String nombre) {
        urlActual = url;
        nombreActual = nombre;
        crearCanal();
        crearSesion();
        startForeground(1, construirNotificacion());
        liberarReproductor();
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "miradio:emisora");
            wakeLock.setReferenceCounted(false);
        }
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        try {
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(esAlarma ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(m -> { m.start(); sonando = true; actualizar(); });
            mp.setOnErrorListener((m, what, extra) -> { parar(); return true; });
            mp.setDataSource(url);
            mp.prepareAsync();
        } catch (Exception e) {
            parar();
            return;
        }
        handler.removeCallbacks(apagarAlarma);
        if (esAlarma) handler.postDelayed(apagarAlarma, MAXIMO_ALARMA_MS);
    }

    private void pausar() {
        if (mp != null && mp.isPlaying()) mp.pause();
        sonando = false;
        actualizar();
    }

    private void seguir() {
        if (mp != null) {
            if (!mp.isPlaying()) mp.start();
            sonando = true;
            actualizar();
        } else if (!urlActual.isEmpty()) {
            empezar(urlActual, nombreActual);
        }
    }

    /** Pasa a la emisora siguiente (+1) o anterior (-1) de la lista guardada. */
    private void cambiar(int paso) {
        try {
            String json = getSharedPreferences("radiolista", Context.MODE_PRIVATE).getString("lista", "[]");
            JSONArray l = new JSONArray(json);
            int n = l.length();
            if (n == 0) return;
            int idx = -1;
            for (int i = 0; i < n; i++) {
                if (urlActual.equals(l.getJSONObject(i).optString("url"))) { idx = i; break; }
            }
            int nuevo = ((idx < 0 ? 0 : idx + paso) % n + n) % n;
            JSONObject e = l.getJSONObject(nuevo);
            esAlarma = false;
            empezar(e.getString("url"), e.optString("nombre", "Radio"));
        } catch (Exception e) {
            // lista no válida: se ignora el botón
        }
    }

    private void parar() {
        handler.removeCallbacks(apagarAlarma);
        liberarReproductor();
        sonando = false;
        urlActual = "";
        nombreActual = "";
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        wakeLock = null;
        if (sesion != null) {
            sesion.setActive(false);
            sesion.release();
            sesion = null;
        }
        stopForeground(true);
        stopSelf();
    }

    private void liberarReproductor() {
        if (mp != null) {
            try { mp.reset(); } catch (Exception ignored) { }
            try { mp.release(); } catch (Exception ignored) { }
            mp = null;
        }
    }

    private void crearSesion() {
        if (sesion != null) return;
        sesion = new MediaSession(this, "miradio");
        sesion.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { seguir(); }
            @Override public void onPause() { pausar(); }
            @Override public void onStop() { parar(); }
            @Override public void onSkipToNext() { cambiar(1); }
            @Override public void onSkipToPrevious() { cambiar(-1); }
        });
        sesion.setActive(true);
    }

    /** Actualiza los datos de la sesión (pantalla de bloqueo) y la notificación. */
    private void actualizar() {
        if (sesion != null) {
            sesion.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, nombreActual)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, "Juanmi Radio · en directo")
                    .build());
            sesion.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                    .setState(sonando ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                            PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f)
                    .build());
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(1, construirNotificacion());
    }

    private PendingIntent accion(String accion, int codigo) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getService(this, codigo, new Intent(this, RadioServicio.class).setAction(accion), flags);
    }

    private Notification construirNotificacion() {
        Intent abrir = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pAbrir = PendingIntent.getActivity(this, 0, abrir, flags);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(nombreActual.isEmpty() ? "Juanmi Radio" : nombreActual)
                .setContentText(sonando ? "Reproduciendo" : "En pausa")
                .setContentIntent(pAbrir)
                .setOngoing(sonando)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        if (sonando) b.addAction(android.R.drawable.ic_media_pause, "Pausa", accion(ACC_PAUSA, 2));
        else b.addAction(android.R.drawable.ic_media_play, "Seguir", accion(ACC_SIGUE, 3));
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Parar", accion(ACC_PARAR, 4));
        if (sesion != null) {
            b.setStyle(new Notification.MediaStyle()
                    .setMediaSession(sesion.getSessionToken())
                    .setShowActionsInCompactView(0, 1));
        }
        return b.build();
    }

    private void crearCanal() {
        if (Build.VERSION.SDK_INT < 26) return;
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.createNotificationChannel(
                new NotificationChannel(CANAL, "Reproducción de radio", NotificationManager.IMPORTANCE_LOW));
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(apagarAlarma);
        liberarReproductor();
        sonando = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (sesion != null) { sesion.setActive(false); sesion.release(); sesion = null; }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
