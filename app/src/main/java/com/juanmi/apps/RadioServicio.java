package com.juanmi.apps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.os.Build;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.ExoPlayer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.DataInputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reproduce emisoras en segundo plano: servicio en primer plano con notificación
 * de control multimedia (pantalla de bloqueo y persiana de notificaciones).
 * Lo usan la alarma de radio y el reproductor de la app.
 * Si se corta la conexión, reintenta sola; y muestra el título de la canción
 * cuando la emisora lo envía (metadatos ICY).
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
    private static final int MAX_REINTENTOS = 60;                 // ~4 minutos sin cobertura antes de rendirse
    private static final long ESPERA_REINTENTO_MS = 4000;
    private static final long CADA_TITULO_MS = 20000;             // cada cuánto se pide el título de la canción
    private static final Pattern TITULO_ICY = Pattern.compile("StreamTitle='(.*?)';");

    /** Estado accesible desde la web (mismo proceso). */
    private static volatile boolean sonando = false;
    private static volatile String urlActual = "";
    private static volatile String nombreActual = "";

    public static boolean estaSonando() { return sonando; }
    public static String urlSonando() { return urlActual; }

    private MediaPlayer mp;
    private ExoPlayer ex;
    private boolean preparado = false;
    private PowerManager.WakeLock wakeLock;
    private MediaSession sesion;
    private boolean esAlarma = false;
    private boolean quiereSonar = false;

    // Si se desconecta un dispositivo Bluetooth (coche, auriculares) mientras suena la radio, se para
    private BroadcastReceiver receptorBt;

    private void registrarBt() {
        if (receptorBt != null) return;
        receptorBt = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                if (BluetoothDevice.ACTION_ACL_DISCONNECTED.equals(intent.getAction()) && quiereSonar) pausar();
            }
        };
        IntentFilter filtro = new IntentFilter(BluetoothDevice.ACTION_ACL_DISCONNECTED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receptorBt, filtro, Context.RECEIVER_EXPORTED);
        else registerReceiver(receptorBt, filtro);
    }
    private int reintentos = 0;
    private volatile String titulo = "";
    private volatile boolean icyActivo = false;
    private Thread hiloIcy;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable apagarAlarma = this::parar;
    private final Runnable reintentar = () -> {
        if (quiereSonar && !urlActual.isEmpty()) abrirStream(urlActual);
    };

    /** Envía una orden al servicio sin pedirle que sea primer plano (pausa, seguir, parar). */
    public static void enviar(Context c, String accion) {
        c.startService(new Intent(c, RadioServicio.class).setAction(accion));
    }

    /** Guarda la lista de emisoras (JSON [{url,nombre}]) para cambiar con los botones del coche. */
    public static void guardarLista(Context c, String json) {
        c.getSharedPreferences("radiolista", Context.MODE_PRIVATE).edit().putString("lista", json).apply();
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
        registrarBt();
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
        quiereSonar = true;
        reintentos = 0;
        crearCanal();
        crearSesion();
        startForeground(1, construirNotificacion());
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null && wakeLock == null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "miradio:emisora");
            wakeLock.setReferenceCounted(false);
        }
        if (wakeLock != null && !wakeLock.isHeld()) wakeLock.acquire();
        abrirStream(url);
        handler.removeCallbacks(apagarAlarma);
        if (esAlarma) handler.postDelayed(apagarAlarma, MAXIMO_ALARMA_MS);
    }

    /** Abre la emisora (o la reabre si se ha cortado la conexión). */
    /** Motor elegido en Ajustes de la app: "nativo" (MediaPlayer, por defecto) o "exoplayer" (con buffer). */
    private boolean usarExo() {
        return "exoplayer".equals(getSharedPreferences("radioajustes", Context.MODE_PRIVATE).getString("motor", "nativo"));
    }

    private boolean hayReproductor() { return mp != null || ex != null; }

    private void abrirExo(String url) {
        DefaultLoadControl control = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                        20000,  // mínimo que se guarda por delante mientras suena
                        60000,  // máximo que se guarda por delante
                        2500,   // cuánto hace falta para empezar a sonar
                        5000)   // cuánto hace falta para seguir tras un corte
                .build();
        ex = new ExoPlayer.Builder(this).setLoadControl(control).build();
        ex.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(esAlarma ? C.USAGE_ALARM : C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(), true);
        ex.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int estado) {
                if (estado == Player.STATE_READY) {
                    preparado = true;
                    reintentos = 0;
                    if (!quiereSonar) { ex.setPlayWhenReady(false); return; }
                    if (!sonando) { sonando = true; iniciarIcy(urlActual); }
                    actualizar();
                } else if (estado == Player.STATE_ENDED) {
                    handler.post(() -> fallo()); // en directo, si el stream termina, se reintenta
                }
            }
            @Override public void onPlayerError(PlaybackException error) {
                handler.post(() -> fallo());
            }
        });
        ex.setMediaItem(MediaItem.fromUri(url));
        ex.setPlayWhenReady(quiereSonar);
        ex.prepare();
    }

    private void abrirStream(String url) {
        handler.removeCallbacks(reintentar);
        pararIcy();
        liberarReproductor();
        try {
            if (usarExo()) { abrirExo(url); return; }
            mp = new MediaPlayer();
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(esAlarma ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build());
            mp.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            mp.setOnPreparedListener(m -> {
                preparado = true;
                reintentos = 0;
                if (!quiereSonar) return; // se ha pausado mientras cargaba
                m.start();
                sonando = true;
                iniciarIcy(urlActual);
                actualizar();
            });
            mp.setOnErrorListener((m, what, extra) -> { fallo(); return true; });
            mp.setOnCompletionListener(m -> fallo()); // en directo, si el stream termina, se reintenta
            mp.setDataSource(url);
            mp.prepareAsync();
        } catch (Exception e) {
            fallo();
        }
    }

    /** Se ha cortado la emisora (p. ej. sin cobertura): reintenta en vez de cerrar el reproductor. */
    private void fallo() {
        sonando = false;
        pararIcy();
        liberarReproductor();
        if (quiereSonar && !urlActual.isEmpty() && reintentos < MAX_REINTENTOS) {
            reintentos++;
            handler.postDelayed(reintentar, ESPERA_REINTENTO_MS);
            actualizar();
        } else {
            parar();
        }
    }

    private void pausar() {
        quiereSonar = false;
        handler.removeCallbacks(reintentar);
        pararIcy();
        if (mp != null && preparado && mp.isPlaying()) mp.pause();
        if (ex != null && preparado) ex.setPlayWhenReady(false);
        sonando = false;
        actualizar();
    }

    private void seguir() {
        quiereSonar = true;
        reintentos = 0;
        if (ex != null && preparado) {
            ex.setPlayWhenReady(true);
            sonando = true;
            iniciarIcy(urlActual);
            actualizar();
        } else if (mp != null && preparado) {
            if (!mp.isPlaying()) mp.start();
            sonando = true;
            iniciarIcy(urlActual);
            actualizar();
        } else if (!hayReproductor() && !urlActual.isEmpty()) {
            abrirStream(urlActual);
        }
        // si mp existe pero aún no está preparado, el listener de preparación lo arrancará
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
        handler.removeCallbacks(reintentar);
        quiereSonar = false;
        reintentos = 0;
        pararIcy();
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
        preparado = false;
        if (mp != null) {
            try { mp.reset(); } catch (Exception ignored) { }
            try { mp.release(); } catch (Exception ignored) { }
            mp = null;
        }
        if (ex != null) {
            try { ex.release(); } catch (Exception ignored) { }
            ex = null;
        }
    }

    // ---- Título de la canción (metadatos ICY) ----

    private void iniciarIcy(String url) {
        pararIcy();
        icyActivo = true;
        hiloIcy = new Thread(() -> {
            while (icyActivo) {
                leerTitulo(url);
                try { Thread.sleep(CADA_TITULO_MS); } catch (InterruptedException e) { return; }
            }
        });
        hiloIcy.setDaemon(true);
        hiloIcy.start();
    }

    private void pararIcy() {
        icyActivo = false;
        if (hiloIcy != null) hiloIcy.interrupt();
        hiloIcy = null;
        titulo = "";
    }

    /** Pide un trozo del stream con Icy-MetaData y lee el título que envía la emisora. */
    private void leerTitulo(String url) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestProperty("Icy-MetaData", "1");
            c.setConnectTimeout(8000);
            c.setReadTimeout(8000);
            c.connect();
            String m = c.getHeaderField("icy-metaint");
            if (m == null) return; // la emisora no envía título
            int metaint = Integer.parseInt(m.trim());
            if (metaint <= 0) return;
            DataInputStream in = new DataInputStream(c.getInputStream());
            in.readFully(new byte[metaint]);
            int len = in.read() * 16;
            if (len <= 0) return;
            byte[] buf = new byte[len];
            in.readFully(buf);
            Matcher mt = TITULO_ICY.matcher(new String(buf, "UTF-8").replace("\0", ""));
            if (mt.find()) {
                String t = mt.group(1).trim();
                if (icyActivo && !t.equals(titulo)) {
                    titulo = t;
                    handler.post(() -> { if (sonando) actualizar(); });
                }
            }
        } catch (Exception ignored) {
            // sin título: se queda el nombre de la emisora
        } finally {
            if (c != null) c.disconnect();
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
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                            titulo.isEmpty() ? "Juanmi Radio · en directo" : titulo)
                    .build());
            sesion.setPlaybackState(new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_STOP
                            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                    .setState(sonando ? PlaybackState.STATE_PLAYING
                                    : (quiereSonar ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PAUSED),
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

        String texto = sonando
                ? (titulo.isEmpty() ? "Reproduciendo" : titulo)
                : (quiereSonar ? "Sin conexión, reintentando…" : "En pausa");

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CANAL) : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle(nombreActual.isEmpty() ? "Juanmi Radio" : nombreActual)
                .setContentText(texto)
                .setContentIntent(pAbrir)
                .setOngoing(sonando || quiereSonar)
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
        if (receptorBt != null) {
            try { unregisterReceiver(receptorBt); } catch (Exception ignored) { }
            receptorBt = null;
        }
        handler.removeCallbacks(apagarAlarma);
        handler.removeCallbacks(reintentar);
        quiereSonar = false;
        pararIcy();
        liberarReproductor();
        sonando = false;
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (sesion != null) { sesion.setActive(false); sesion.release(); sesion = null; }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
