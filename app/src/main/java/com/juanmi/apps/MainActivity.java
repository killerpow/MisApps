package com.juanmi.apps;

import android.Manifest;
import android.app.Activity;
import android.app.UiModeManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.database.Cursor;
import android.graphics.drawable.Icon;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.GeolocationPermissions;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * Contenedor nativo: muestra la app web que va dentro del APK (assets/index.html),
 * guarda los datos en el propio móvil y conecta con Android (archivos, compartir,
 * WhatsApp, ubicación, imprimir, pantalla completa).
 */
public class MainActivity extends Activity {
    private Object extra;
    private Object escaner;
    private Object despertador;
    private Object estadoVid;
    private Object lector;
    private PermissionRequest camRequest;
    private static final int REQ_CAM = 31;


    private static final int REQ_FILE = 10, REQ_LOC = 11, REQ_RESTORE = 12, REQ_STORAGE = 13;
    private static final String ACT_RESTORE = "com.juanmi.apps.RESTAURAR", ACT_BACKUP = "com.juanmi.apps.COPIA";
    public static final String ACT_NOCHE = "com.juanmi.apps.NOCHE";
    /** true cuando la alarma de las 22:00 ha abierto la app: hace la copia y se cierra */
    private boolean porNoche = false;
    private static final int KEEP_DAYS = 7;
    /** Lee todo lo que la app tiene guardado (localStorage) como JSON. */
    private static final String DUMP_JS = "(function(){var o={};try{for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);o[k]=localStorage.getItem(k);}}catch(e){}return JSON.stringify(o);})()";
    private SharedPreferences prefs;

    private WebView web;
    private FrameLayout root;
    private ValueCallback<Uri[]> fileCallback;
    private static final int REQ_FOTO = 14, REQ_FOTO_PERM = 15;
    private Uri fotoUri;   // foto que está haciendo la cámara para un <input capture>
    private WebChromeClient.FileChooserParams fotoParams;
    private GeolocationPermissions.Callback geoCallback;
    private String geoOrigin;
    private View customView;
    private WebChromeClient.CustomViewCallback customCallback;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        root = new FrameLayout(this);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setTextZoom(100);
        s.setGeolocationEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);

        web.addJavascriptInterface(new Bridge(), "AndroidApp");
        // Extras propios de una app (por ejemplo, Salud en Juanmi Booster), si existen en su variante
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Salud");
            extra = k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web);
            web.addJavascriptInterface(extra, "Salud");
        } catch (Throwable ignored) { extra = null; }
        // Archivos que te mandan con «Compartir» / «Abrir con» (cada app decide si los acepta en su manifiesto)
        web.addJavascriptInterface(new Compartido(), "Compartido");
        // Escáner de documentos (solo en las apps que lo traen, como Mis Décimos)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Escaner");
            escaner = k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web);
            web.addJavascriptInterface(escaner, "Escaner");
        } catch (Throwable ignored) { escaner = null; }
        // Despertador (solo en Mi Despertador)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Despertador");
            despertador = k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web);
            web.addJavascriptInterface(despertador, "Despertador");
        } catch (Throwable ignored) { despertador = null; }
        // Lanzador de apps (Restaurantes)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Lanzador");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Lanzador");
        } catch (Throwable ignored) {}
        // Reproductor de Mi Tele
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Tele");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Tele");
        } catch (Throwable ignored) {}
        // Temporizador de Mi Música
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Musica");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Musica");
        } catch (Throwable ignored) {}
        // Resultados de la ONCE para comprobar los boletos (solo en Mis Boletos)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Resultados");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Resultados");
        } catch (Throwable ignored) { }
        // Vídeos para el estado de WhatsApp (solo en Mi Estado)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Estado");
            estadoVid = k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web);
            web.addJavascriptInterface(estadoVid, "Estado");
        } catch (Throwable ignored) { estadoVid = null; }
        // Explorador de archivos (solo en Mis Archivos)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Explorador");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Explorador");
        } catch (Throwable ignored) {}
        // Huella para la hucha secreta (solo en Mi Dinero)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Huella");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Huella");
        } catch (Throwable ignored) {}
        // Lector de CD por USB (solo en Mi CD)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Cd");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Cd");
        } catch (Throwable ignored) {}
        // Avisos de voz, pitidos y pantalla encendida (solo en Mi Entreno)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Voz");
            web.addJavascriptInterface(k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web), "Voz");
        } catch (Throwable ignored) {}
        // Lectura en voz alta y libros guardados (solo en Escuchalibros)
        try {
            Class<?> k = Class.forName("com.juanmi.apps.Lector");
            lector = k.getConstructor(android.app.Activity.class, WebView.class).newInstance(this, web);
            web.addJavascriptInterface(lector, "Lector");
        } catch (Throwable ignored) { lector = null; }
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener((url, ua, cd, mime, len) -> {
            if (url.startsWith("data:")) saveDataUrl(guessName(cd, mime), url);
            else if (url.startsWith("blob:")) web.evaluateJavascript(
                    "window.__androidSave&&window.__androidSave('archivo'," + jsString(url) + ")", null);
            else openExternal(url);
        });

        prefs = getSharedPreferences("misapps", MODE_PRIVATE);
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl("file:///android_asset/" + startPage());

        setupShortcuts();
        CopiaNocturna.programar(this);
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermissionCompat()) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE);
        }
        if (!handleAction(getIntent()) && !prefs.getBoolean("preguntado", false)) {
            prefs.edit().putBoolean("preguntado", true).apply();
            web.postDelayed(this::askFirstRestore, 900);
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleAction(intent);
    }

    /* ---------- Batería «Sin restricciones»: lo pide la propia app (una ventana y «Permitir») ----------
       Solo en las apps que mandan avisos, una vez por sesión y como mucho cada 3 días; se puede decir «No volver a preguntar». */
    private boolean bateriaVista = false, bateriaPendiente = false;
    private boolean bateriaLibre() {
        if (Build.VERSION.SDK_INT < 23) return true;
        android.os.PowerManager pm = (android.os.PowerManager) getSystemService(POWER_SERVICE);
        return pm == null || pm.isIgnoringBatteryOptimizations(getPackageName());
    }
    private void pedirBateriaSiHaceFalta() {
        if (bateriaVista || bateriaLibre() || isFinishing()) return;
        SharedPreferences p = getSharedPreferences("bateria", MODE_PRIVATE);
        if (p.getBoolean("nunca", false) || (!CopiaNocturna.activa(this) && System.currentTimeMillis() - p.getLong("ultima", 0) < 3L * 24 * 3600 * 1000)) return;
        if (!hasWindowFocus()) { bateriaPendiente = true; return; }   // hay otra ventana delante (p. ej. el permiso de notificaciones)
        bateriaVista = true; bateriaPendiente = false;
        p.edit().putLong("ultima", System.currentTimeMillis()).apply();
        new AlertDialog.Builder(this)
                .setTitle("🔋 Para que los avisos lleguen a su hora")
                .setMessage("Deja que esta app funcione sin restricciones de batería. Si no, el móvil puede retrasar o quitar los avisos cuando la pantalla está apagada.\n\nPulsa «Permitir» y en la siguiente ventana también «Permitir».")
                .setPositiveButton("Permitir", (d, w) -> {
                    try {
                        startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                    } catch (Exception e) {
                        try { startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception ignored) {}
                    }
                })
                .setNegativeButton("Ahora no", null)
                .setNeutralButton("No volver a preguntar", (d, w) -> p.edit().putBoolean("nunca", true).apply())
                .show();
    }

    private boolean pedidoNotif = false;
    private void pedirPermisoNotificaciones() {
        if (Build.VERSION.SDK_INT < 33 || pedidoNotif) return;
        pedidoNotif = true;
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
            runOnUiThread(() -> requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 14));
    }

    private boolean checkSelfPermissionCompat() {
        return Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED;
    }

    // ---------- Copia de seguridad automática ----------

    private String backupFolder() {
        return Environment.DIRECTORY_DOWNLOADS + "/MisApps/" + getString(R.string.app_name);
    }

    private boolean paginaLista = false;
    private String accionWidget = null;

    /** Ejecuta en la página la acción pedida desde el widget (p. ej. "anotar"), cuando ya está cargada. */
    private void lanzarAccionWidget() {
        if (!paginaLista || accionWidget == null) return;
        final String a = accionWidget;
        accionWidget = null;
        web.postDelayed(() -> web.evaluateJavascript(
                "(function(a){var n=0;(function t(){if(window.widgetAccion){try{window.widgetAccion(a)}catch(e){}}else if(n++<20)setTimeout(t,250)})()})(" + JSONObject.quote(a) + ")", null), 300);
    }

    private boolean handleAction(Intent i) {
        if (i == null || i.getAction() == null) return false;
        if (Widget.ACCION.equals(i.getAction())) {
            String a = i.getStringExtra("accion");
            if (a != null && !a.isEmpty()) { accionWidget = a; lanzarAccionWidget(); }
            return true;
        }
        // Enlaces midinero://… que manda otra app (p. ej. Mis Trabajos → ingreso en Mi Dinero)
        if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null && java.util.Arrays.asList("midinero", "micompra", "mimusica", "mistrabajos", "migestion").contains(i.getData().getScheme())) {
            accionWidget = "enlace:" + i.getData().toString(); lanzarAccionWidget();
            return true;
        }
        // Archivos compartidos con la app («Compartir», «Enviar a», «Abrir con»)
        String ac = i.getAction();
        boolean ver = Intent.ACTION_VIEW.equals(ac) && i.getData() != null && ("content".equals(i.getData().getScheme()) || "file".equals(i.getData().getScheme()));
        if (Intent.ACTION_SEND.equals(ac) || Intent.ACTION_SEND_MULTIPLE.equals(ac) || ver) {
            java.util.ArrayList<Uri> us = new java.util.ArrayList<>();
            try {
                if (ver) us.add(i.getData());
                else if (Intent.ACTION_SEND.equals(ac)) { Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM); if (u != null) us.add(u); }
                else { java.util.ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (l != null) us.addAll(l); }
            } catch (Throwable ignored) { }
            if (us.isEmpty()) return false;
            synchronized (compartidos) { compartidos.clear(); compartidos.addAll(us); }
            accionWidget = "compartido"; lanzarAccionWidget();
            return true;
        }
        if (ACT_NOCHE.equals(i.getAction())) { porNoche = true; CopiaNocturna.programar(this); web.postDelayed(this::copiaNocturna, 4000); return true; }
        if (ACT_RESTORE.equals(i.getAction())) { web.postDelayed(this::pickBackup, 600); return true; }
        if (ACT_BACKUP.equals(i.getAction())) { web.postDelayed(() -> doBackup(true), 1200); return true; }
        return false;
    }

    /** Archivos recibidos con «Compartir» que la página todavía no ha recogido. */
    public static final java.util.ArrayList<Uri> compartidos = new java.util.ArrayList<>();

    /** La página lee los archivos compartidos a trozos (base64), para montar un File en JavaScript. */
    class Compartido {
        private java.io.InputStream abierto = null;
        private int abiertoK = -1;
        private long abiertoPos = 0;

        private Uri uri(int k) { synchronized (compartidos) { return k >= 0 && k < compartidos.size() ? compartidos.get(k) : null; } }

        @JavascriptInterface
        public int cuantos() { synchronized (compartidos) { return compartidos.size(); } }

        @JavascriptInterface
        public String info(int k) {
            Uri u = uri(k);
            JSONObject o = new JSONObject();
            if (u == null) return o.toString();
            try {
                String nom = null; long tam = -1;
                try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
                    if (c != null && c.moveToFirst()) {
                        int a = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME), b = c.getColumnIndex(android.provider.OpenableColumns.SIZE);
                        if (a >= 0) nom = c.getString(a);
                        if (b >= 0 && !c.isNull(b)) tam = c.getLong(b);
                    }
                } catch (Throwable ignored) { }
                if (nom == null) nom = u.getLastPathSegment();
                if (nom == null) nom = "archivo";
                String tipo = getContentResolver().getType(u);
                if (tipo != null && !nom.contains(".")) {
                    String ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(tipo);
                    if (ext != null) nom += "." + ext;
                }
                o.put("nombre", nom).put("tipo", tipo == null ? "" : tipo).put("tam", tam);
            } catch (Throwable ignored) { }
            return o.toString();
        }

        @JavascriptInterface
        public String trozo(int k, double desdeD, int largo) {
            long desde = (long) desdeD;
            Uri u = uri(k);
            if (u == null) return "";
            try {
                if (abierto == null || abiertoK != k || abiertoPos != desde) {
                    cerrar();
                    abierto = getContentResolver().openInputStream(u);
                    abiertoK = k; abiertoPos = 0;
                    while (abiertoPos < desde) { long s = abierto.skip(desde - abiertoPos); if (s <= 0) break; abiertoPos += s; }
                }
                byte[] buf = new byte[largo];
                int n = 0;
                while (n < largo) { int r = abierto.read(buf, n, largo - n); if (r < 0) break; n += r; }
                abiertoPos += n;
                if (n < largo) cerrar();
                return n == 0 ? "" : Base64.encodeToString(buf, 0, n, Base64.NO_WRAP);
            } catch (Throwable t) { cerrar(); return ""; }
        }

        private void cerrar() { try { if (abierto != null) abierto.close(); } catch (Throwable ignored) { } abierto = null; abiertoK = -1; abiertoPos = 0; }

        @JavascriptInterface
        public void limpiar() { cerrar(); synchronized (compartidos) { compartidos.clear(); } }
    }

    /** Accesos directos al mantener pulsado el icono: guardar copia / restaurar copia. */
    private void setupShortcuts() {
        if (Build.VERSION.SDK_INT < 25) return;
        try {
            ShortcutManager sm = getSystemService(ShortcutManager.class);
            if (sm == null) return;
            ShortcutInfo a = new ShortcutInfo.Builder(this, "copia")
                    .setShortLabel("Guardar copia")
                    .setIcon(Icon.createWithResource(this, android.R.drawable.ic_menu_save))
                    .setIntent(new Intent(ACT_BACKUP).setClass(this, MainActivity.class)).build();
            ShortcutInfo b = new ShortcutInfo.Builder(this, "restaurar")
                    .setShortLabel("Restaurar copia")
                    .setIcon(Icon.createWithResource(this, android.R.drawable.ic_menu_revert))
                    .setIntent(new Intent(ACT_RESTORE).setClass(this, MainActivity.class)).build();
            sm.setDynamicShortcuts(Arrays.asList(a, b));
        } catch (Exception ignored) { }
    }

    private void askFirstRestore() {
        if (isFinishing()) return;
        new AlertDialog.Builder(this)
                .setTitle("¿Recuperar tus datos?")
                .setMessage("Si ya usabas esta app y tienes una copia de seguridad (en Descargas/MisApps), puedes recuperarla ahora.\n\n"
                        + "Desde ahora la app guardará sola una copia cada día en Descargas/MisApps/" + getString(R.string.app_name) + ".")
                .setPositiveButton("Elegir copia", (d, w) -> pickBackup())
                .setNegativeButton("Empezar de cero", null)
                .show();
    }

    /** Guarda una copia si algo ha cambiado desde la última (o siempre, si force). */
    private void doBackup(boolean force) {
        web.evaluateJavascript(DUMP_JS, res -> {
            try {
                if (res == null || res.equals("null")) return;
                String json = (String) new JSONTokener(res).nextValue();
                JSONObject datos = new JSONObject(json);
                if (datos.length() == 0) { if (force) toast("Todavía no hay datos que guardar"); return; }
                int hash = json.hashCode();
                if (!force && hash == prefs.getInt("hash", 0)) return;
                JSONObject w = new JSONObject();
                w.put("copiaMisApps", 1);
                w.put("app", getString(R.string.app_name));
                w.put("paquete", getPackageName());
                w.put("fecha", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date()));
                w.put("datos", datos);
                String name = "copia-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date()) + ".json";
                byte[] bytes = w.toString().getBytes(StandardCharsets.UTF_8);
                new Thread(() -> {
                    boolean ok = writeBackup(name, bytes);
                    if (ok) {
                        prefs.edit().putInt("hash", hash).apply();
                        cleanOldBackups();
                    }
                    if (force) toast(ok ? "Copia guardada en Descargas/MisApps/" + getString(R.string.app_name)
                            : "No se pudo guardar la copia");
                }).start();
            } catch (Exception e) {
                if (force) toast("No se pudo guardar la copia");
            }
        });
    }

    /** Copia fija de la noche: copia-noche.json se sobrescribe cada día (sin fecha en el nombre). */
    private void copiaNocturna() {
        web.evaluateJavascript(DUMP_JS, res -> {
            try {
                if (res != null && !res.equals("null")) {
                    String json = (String) new JSONTokener(res).nextValue();
                    JSONObject datos = new JSONObject(json);
                    if (datos.length() > 0) {
                        JSONObject w = new JSONObject();
                        w.put("copiaMisApps", 1);
                        w.put("app", getString(R.string.app_name));
                        w.put("paquete", getPackageName());
                        w.put("fecha", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date()));
                        w.put("datos", datos);
                        byte[] bytes = w.toString().getBytes(StandardCharsets.UTF_8);
                        new Thread(() -> {
                            writeBackup("copia-noche.json", bytes);
                            runOnUiThread(() -> { if (porNoche) finish(); });
                        }).start();
                        return;
                    }
                }
            } catch (Exception ignored) { }
            if (porNoche) finish();
        });
    }

    private boolean writeBackup(String name, byte[] bytes) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                String rel = backupFolder() + "/";
                Uri found = null;
                try (Cursor c = getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.MediaColumns._ID},
                        MediaStore.MediaColumns.DISPLAY_NAME + "=? AND " + MediaStore.MediaColumns.RELATIVE_PATH + "=?",
                        new String[]{name, rel}, null)) {
                    if (c != null && c.moveToFirst())
                        found = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(c.getLong(0)));
                }
                if (found == null) {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                    v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                    v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
                    found = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                }
                if (found == null) return false;
                try (OutputStream out = getContentResolver().openOutputStream(found, "wt")) {
                    if (out == null) return false;
                    out.write(bytes);
                }
                return true;
            } else {
                File dir = checkSelfPermissionCompat()
                        ? new File(getExternalFilesDir(null), "MisApps")
                        : new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "MisApps/" + getString(R.string.app_name));
                dir.mkdirs();
                try (FileOutputStream out = new FileOutputStream(new File(dir, name))) { out.write(bytes); }
                return true;
            }
        } catch (Exception e) {
            return false;
        }
    }

    /** Deja solo las copias de los últimos días. */
    private void cleanOldBackups() {
        try {
            String limit = "copia-" + new SimpleDateFormat("yyyy-MM-dd", Locale.US)
                    .format(new Date(System.currentTimeMillis() - KEEP_DAYS * 86400000L)) + ".json";
            if (Build.VERSION.SDK_INT >= 29) {
                List<Long> old = new ArrayList<>();
                try (Cursor c = getContentResolver().query(MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        new String[]{MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME},
                        MediaStore.MediaColumns.RELATIVE_PATH + "=?", new String[]{backupFolder() + "/"}, null)) {
                    while (c != null && c.moveToNext()) {
                        String n = c.getString(1);
                        if (n != null && n.startsWith("copia-") && n.compareTo(limit) < 0) old.add(c.getLong(0));
                    }
                }
                for (long id : old)
                    getContentResolver().delete(Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, String.valueOf(id)), null, null);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                        "MisApps/" + getString(R.string.app_name));
                File[] fs = dir.listFiles();
                if (fs != null) for (File f : fs)
                    if (f.getName().startsWith("copia-") && f.getName().compareTo(limit) < 0) f.delete();
            }
        } catch (Exception ignored) { }
    }

    private void pickBackup() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try {
            startActivityForResult(i, REQ_RESTORE);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("*/*"), REQ_RESTORE);
            } catch (Exception e2) { toast("No hay explorador de archivos"); }
        }
    }

    private void restoreFrom(Uri uri) {
        try {
            StringBuilder sb = new StringBuilder();
            try (InputStream in = getContentResolver().openInputStream(uri);
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            String text = sb.toString();
            JSONObject w = null;
            try { w = new JSONObject(text.substring(Math.max(0, text.indexOf('{')))); } catch (Exception ignored) { }
            if (w == null || !w.has("copiaMisApps") || !w.has("datos")) {
                // Copia hecha con la propia app (o con la versión antigua): se la pasamos a la app
                final String txt = text;
                web.evaluateJavascript("typeof window.restaurarCopiaApp==='function'", has -> {
                    if ("true".equals(has)) web.evaluateJavascript("window.restaurarCopiaApp(" + JSONObject.quote(txt) + ")", null);
                    else toast("Esta app no reconoce ese archivo de copia");
                });
                return;
            }
            JSONObject datos = w.getJSONObject("datos");
            String origen = w.optString("app", "");
            String msg = "Copia del " + w.optString("fecha", "?")
                    + (origen.isEmpty() || origen.equals(getString(R.string.app_name)) ? "" : "\n⚠️ Es de la app «" + origen + "».")
                    + "\n\nSe sustituirán los datos actuales por los de la copia.";
            new AlertDialog.Builder(this)
                    .setTitle("¿Restaurar esta copia?")
                    .setMessage(msg)
                    .setPositiveButton("Restaurar", (d, x) -> {
                        prefs.edit().putInt("hash", 0).apply();
                        web.evaluateJavascript("(function(d){try{localStorage.clear();for(var k in d)localStorage.setItem(k,d[k]);}catch(e){}location.reload();})("
                                + datos.toString() + ")", null);
                        toast("Copia restaurada");
                    })
                    .setNegativeButton("Cancelar", null)
                    .show();
        } catch (Exception e) {
            toast("No se pudo leer la copia");
        }
    }

    /** En el televisor usa la versión para TV si la app la trae. */
    private String startPage() {
        UiModeManager ui = (UiModeManager) getSystemService(Context.UI_MODE_SERVICE);
        boolean tv = ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;
        if (tv) {
            try {
                getAssets().open("tv.html").close();
                return "tv.html";
            } catch (Exception ignored) { }
        }
        return "index.html";
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        web.saveState(out);
    }

    @Override
    public void onBackPressed() {
        if (customView != null) { hideCustom(); return; }
        // Primero se le pregunta a la página (cerrar ventanas, volver a la pestaña de inicio…)
        web.evaluateJavascript("(function(){try{if(window.atrasApp&&window.atrasApp())return true;return !!((window.__atrasGenerico&&window.__atrasGenerico())||(window.__atrasPestana&&window.__atrasPestana()));}catch(e){return false;}})()", v -> {
            if ("true".equals(v)) return;
            if (web.canGoBack()) { web.goBack(); return; }
            finish();
        });
    }

    @Override
    protected void onDestroy() {
        if (lector != null) {
            try { lector.getClass().getMethod("cerrar").invoke(lector); } catch (Throwable ignored) { }
        }
        super.onDestroy();
    }

    @Override
    protected void onPause() {
        super.onPause();
        doBackup(false);
        web.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        goFullscreen();
        if (!porNoche && CopiaNocturna.activa(this)) web.postDelayed(this::pedirBateriaSiHaceFalta, 1500);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goFullscreen();
        if (hasFocus && bateriaPendiente) web.postDelayed(this::pedirBateriaSiHaceFalta, 600);
    }

    /** Pantalla completa: oculta la barra de estado y los botones; se ven deslizando desde el borde. */
    @SuppressWarnings("deprecation")
    private void goFullscreen() {
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    // ---------- Navegación ----------

    private class Client extends WebViewClient {
        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            paginaLista = true;
            lanzarAccionWidget();
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            return handleUrl(req.getUrl().toString(), req.isForMainFrame());
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return handleUrl(url, true);
        }
    }

    private boolean handleUrl(String url, boolean mainFrame) {
        if (url.startsWith("file:") || url.startsWith("about:") || url.startsWith("javascript:")) return false;
        if (url.startsWith("blob:") || url.startsWith("data:")) return false;
        if (!mainFrame) return false;
        openExternal(url);
        return true;
    }


    /** Abre un chat de WhatsApp (normal o Business) con el texto. q = "phone=..&text=..". */
    private boolean abrirWhatsApp(String q) {
        String query = q == null ? "" : q;
        String[] pkgs = {null, "com.whatsapp", "com.whatsapp.w4b"};
        for (String pkg : pkgs) {
            try {
                Intent w = new Intent(Intent.ACTION_VIEW, Uri.parse("whatsapp://send?" + query));
                if (pkg != null) w.setPackage(pkg);
                w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(w);
                return true;
            } catch (Exception ignored) { }
        }
        // Último intento: el enlace web, que lo abren las dos versiones de WhatsApp
        try {
            Intent w = new Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?" + query));
            w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(w);
            return true;
        } catch (Exception ignored) { }
        return false;
    }

    private void openExternal(String url) {
        try {
            Intent i;
            if (url.startsWith("intent:") && url.contains("scheme=whatsapp")) {
                // WhatsApp: vale tanto el normal como WhatsApp Business
                Intent w = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                Uri d = w.getData();
                String q = d == null ? null : d.getEncodedQuery();
                if (abrirWhatsApp(q)) return;
                toast("No encuentro WhatsApp en este móvil");
                return;
            }
            if (url.startsWith("intent:")) {
                i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                i.setSelector(null);
                i.setComponent(null);
                i.addCategory(Intent.CATEGORY_BROWSABLE);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                // Se intenta abrir directamente (en Android 11+ no se puede preguntar antes si la app está instalada)
                try { startActivity(i); return; }
                catch (android.content.ActivityNotFoundException nf) {
                    String fb = i.getStringExtra("browser_fallback_url");
                    if (fb != null) { i = new Intent(Intent.ACTION_VIEW, Uri.parse(fb)); }
                    else { if (i.getPackage() == null) toast("No hay ninguna app para abrir esto"); return; }
                }
            } else {
                i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (android.content.ActivityNotFoundException e) {
            // enlaces entre mis apps: decir cuál falta
            String sc = url.contains("://") ? url.substring(0, url.indexOf("://")) : "";
            java.util.Map<String, String> n = new java.util.HashMap<>();
            n.put("midinero", "Mi Dinero"); n.put("micompra", "Mi Compra"); n.put("mimusica", "Mi Música");
            n.put("mistrabajos", "Mis Trabajos"); n.put("migestion", "Gestión Fontanería");
            if (n.containsKey(sc)) toast("Instala o actualiza " + n.get(sc) + " (versión nueva) para poder pasarle los datos");
            else toast("No hay ninguna app para abrir esto");
        } catch (Exception e) {
            toast("No se pudo abrir (" + e.getClass().getSimpleName() + ")");
        }
    }

    // ---------- Archivos, ubicación, pantalla completa ----------

    private boolean camaraDeclarada() {
        try {
            String[] p = getPackageManager().getPackageInfo(getPackageName(), PackageManager.GET_PERMISSIONS).requestedPermissions;
            if (p != null) for (String x : p) if (Manifest.permission.CAMERA.equals(x)) return true;
        } catch (Exception ignored) {}
        return false;
    }

    /** Abre la app de cámara; la foto se guarda en Imágenes/MisApps y se pasa a la página. */
    private boolean abrirCamara() {
        try {
            Intent cam = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            if (cam.resolveActivity(getPackageManager()) == null && Build.VERSION.SDK_INT < 30) return false;
            borrarFotoAnterior();
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Images.Media.DISPLAY_NAME, "foto_" + System.currentTimeMillis() + ".jpg");
            cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (Build.VERSION.SDK_INT >= 29) cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/MisApps");
            else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) return false;
            fotoUri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
            if (fotoUri == null) return false;
            cam.putExtra(MediaStore.EXTRA_OUTPUT, fotoUri);
            cam.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(cam, REQ_FOTO);
            getSharedPreferences("fotos", MODE_PRIVATE).edit().putString("ultima", fotoUri.toString()).apply();
            return true;
        } catch (Exception e) {
            if (fotoUri != null) try { getContentResolver().delete(fotoUri, null, null); } catch (Exception ignored) {}
            fotoUri = null;
            return false;
        }
    }

    /** La foto anterior ya la ha guardado la página: se borra de la galería para no llenarla. */
    private void borrarFotoAnterior() {
        SharedPreferences sp = getSharedPreferences("fotos", MODE_PRIVATE);
        String u = sp.getString("ultima", null);
        if (u == null) return;
        try { getContentResolver().delete(Uri.parse(u), null, null); } catch (Exception ignored) {}
        sp.edit().remove("ultima").apply();
    }

    private boolean abrirSelector(WebChromeClient.FileChooserParams params) {
        {
            Intent i;
            try {
                i = params.createIntent();
                if (params.getMode() == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE)
                    i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            } catch (Exception e) {
                i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            }
            String[] types = params.getAcceptTypes();
            boolean onlyExt = true;
            for (String t : types) if (t != null && t.contains("/")) onlyExt = false;
            if (onlyExt) i.setType("*/*"); // ".json" no es un tipo válido para Android: mostrar todo
            try {
                startActivityForResult(Intent.createChooser(i, "Elegir archivo"), REQ_FILE);
            } catch (Exception e) {
                fileCallback = null;
                toast("No hay explorador de archivos");
                return false;
            }
            return true;
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            fileCallback = cb;
            // <input type="file" accept="image/*" capture>: abrir la cámara directamente, no los archivos
            if (params.isCaptureEnabled() && aceptaImagen(params.getAcceptTypes())) {
                if (Build.VERSION.SDK_INT >= 23 && camaraDeclarada() && !permiso(Manifest.permission.CAMERA)) {
                    fotoParams = params;
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_FOTO_PERM);
                    return true;
                }
                if (abrirCamara()) return true;
            }
            return abrirSelector(params);
        }

        private boolean aceptaImagen(String[] tipos) {
            if (tipos == null || tipos.length == 0) return true;
            for (String t : tipos) if (t == null || t.isEmpty() || t.startsWith("image") || t.equals("*/*")) return true;
            return false;
        }


        @Override
        public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
            if (Build.VERSION.SDK_INT >= 23
                    && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                geoOrigin = origin;
                geoCallback = cb;
                requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
            } else {
                cb.invoke(origin, true, false);
            }
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            runOnUiThread(() -> {
                boolean video = false, audio = false;
                for (String r : request.getResources()) {
                    if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) video = true;
                    if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) audio = true;
                }
                if (!video && !audio) { request.deny(); return; }
                java.util.List<String> falta = new java.util.ArrayList<>();
                if (video && !permiso(Manifest.permission.CAMERA)) falta.add(Manifest.permission.CAMERA);
                if (audio && !permiso(Manifest.permission.RECORD_AUDIO)) falta.add(Manifest.permission.RECORD_AUDIO);
                if (falta.isEmpty()) { concederMedios(request); return; }
                camRequest = request;
                requestPermissions(falta.toArray(new String[0]), REQ_CAM);
            });
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (customView != null) { callback.onCustomViewHidden(); return; }
            customView = view;
            customCallback = callback;
            root.addView(view, new FrameLayout.LayoutParams(-1, -1));
            web.setVisibility(View.GONE);
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            view.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }

        @Override
        public void onHideCustomView() { hideCustom(); }
    }

    private void hideCustom() {
        if (customView == null) return;
        root.removeView(customView);
        customView = null;
        web.setVisibility(View.VISIBLE);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        goFullscreen();
        if (customCallback != null) customCallback.onCustomViewHidden();
        customCallback = null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == 7301) { // Dictado por voz
            String dicho = "";
            if (resultCode == RESULT_OK && data != null) {
                java.util.ArrayList<String> r = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
                if (r != null && !r.isEmpty()) dicho = r.get(0);
            }
            web.evaluateJavascript("window.__vozFin && window.__vozFin(" + org.json.JSONObject.quote(dicho) + ")", null);
            return;
        }
        if (despertador != null) {
            try {
                Object ok = despertador.getClass().getMethod("resultado", int.class, int.class, Intent.class).invoke(despertador, requestCode, resultCode, data);
                if (Boolean.TRUE.equals(ok)) return;
            } catch (Throwable ignored) {}
        }
        if (estadoVid != null) {
            try {
                Object ok = estadoVid.getClass().getMethod("resultado", int.class, int.class, Intent.class).invoke(estadoVid, requestCode, resultCode, data);
                if (Boolean.TRUE.equals(ok)) return;
            } catch (Throwable ignored) {}
        }
        if (escaner != null) {
            try {
                Object ok = escaner.getClass().getMethod("resultado", int.class, int.class, Intent.class).invoke(escaner, requestCode, resultCode, data);
                if (Boolean.TRUE.equals(ok)) return;
            } catch (Throwable ignored) {}
        }
        if (requestCode == REQ_RESTORE) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) restoreFrom(data.getData());
            return;
        }
        if (requestCode == REQ_FOTO) {
            Uri u = fotoUri;
            fotoUri = null;
            if (fileCallback == null) return;
            if (resultCode == RESULT_OK && u != null) fileCallback.onReceiveValue(new Uri[]{u});
            else {
                if (u != null) try { getContentResolver().delete(u, null, null); } catch (Exception ignored) {}
                fileCallback.onReceiveValue(null);
            }
            fileCallback = null;
            return;
        }
        if (requestCode != REQ_FILE || fileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                ClipData cd = data.getClipData();
                result = new Uri[cd.getItemCount()];
                for (int i = 0; i < cd.getItemCount(); i++) result[i] = cd.getItemAt(i).getUri();
            } else if (data.getData() != null) {
                result = new Uri[]{data.getData()};
            }
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (extra != null) {
            try { extra.getClass().getMethod("permisosResultado", int.class).invoke(extra, code); } catch (Throwable ignored) {}
        }
        if (code == REQ_FOTO_PERM && fotoParams != null) {
            WebChromeClient.FileChooserParams fp = fotoParams;
            fotoParams = null;
            if (!(permiso(Manifest.permission.CAMERA) && abrirCamara()) && !abrirSelector(fp) && fileCallback != null) {
                fileCallback.onReceiveValue(null);
                fileCallback = null;
            }
        }
        if (code == REQ_CAM && camRequest != null) {
            concederMedios(camRequest);
            camRequest = null;
        }
        if (code == REQ_LOC && geoCallback != null) {
            boolean ok = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
            geoCallback.invoke(geoOrigin, ok, false);
            geoCallback = null;
        }
    }

    private boolean permiso(String p) {
        return Build.VERSION.SDK_INT < 23 || checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** Da a la página la cámara y/o el micrófono que ha pedido, si Android los ha permitido. */
    private void concederMedios(PermissionRequest request) {
        java.util.List<String> dar = new java.util.ArrayList<>();
        for (String r : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && permiso(Manifest.permission.CAMERA)) dar.add(r);
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && permiso(Manifest.permission.RECORD_AUDIO)) dar.add(r);
        }
        if (dar.isEmpty()) request.deny(); else request.grant(dar.toArray(new String[0]));
    }

    // ---------- Desbloqueo con huella (o con el PIN/patrón del móvil) ----------

    private void huellaFin(String id, String r) {
        runOnUiThread(() -> web.evaluateJavascript("window.__huellaFin&&window.__huellaFin(" + JSONObject.quote(id) + "," + JSONObject.quote(r) + ")", null));
    }

    void pedirHuella(String id, String titulo) {
        runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT < 28) { huellaFin(id, "no"); return; }
            try {
                android.hardware.biometrics.BiometricPrompt.Builder b = new android.hardware.biometrics.BiometricPrompt.Builder(this)
                        .setTitle(titulo == null || titulo.isEmpty() ? "Desbloquear" : titulo);
                if (Build.VERSION.SDK_INT >= 30) {
                    b.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                } else {
                    b.setNegativeButton("Usar PIN", getMainExecutor(), (d, w) -> huellaFin(id, "cancel"));
                }
                b.build().authenticate(new android.os.CancellationSignal(), getMainExecutor(),
                        new android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                            @Override public void onAuthenticationSucceeded(android.hardware.biometrics.BiometricPrompt.AuthenticationResult r) { huellaFin(id, "ok"); }
                            @Override public void onAuthenticationError(int c, CharSequence m) { huellaFin(id, "cancel"); }
                        });
            } catch (Throwable t) { huellaFin(id, "no"); }
        });
    }

    // ---------- Guardar archivos en Descargas ----------

    private void saveDataUrl(String name, String dataUrl) {
        try {
            int comma = dataUrl.indexOf(',');
            String meta = dataUrl.substring(5, comma);
            String payload = dataUrl.substring(comma + 1);
            String mime = meta.split(";")[0];
            if (mime.isEmpty()) mime = "application/octet-stream";
            byte[] bytes = meta.contains(";base64")
                    ? Base64.decode(payload, Base64.DEFAULT)
                    : URLDecoder.decode(payload, "UTF-8").getBytes(StandardCharsets.UTF_8);
            saveBytes(name, bytes, mime);
        } catch (Exception e) {
            toast("No se pudo guardar el archivo");
        }
    }

    private void saveBytes(String name, byte[] bytes, String mime) {
        String folder = getString(R.string.app_name);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + folder);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new Exception("sin uri");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) throw new Exception("sin salida");
                    out.write(bytes);
                }
                toast("Guardado en Descargas/" + folder + ": " + name);
            } else {
                File dir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                if (dir == null) dir = getFilesDir();
                File f = new File(dir, name);
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
                toast("Guardado en: " + f.getAbsolutePath());
            }
        } catch (Exception e) {
            toast("No se pudo guardar el archivo");
        }
    }

    private static String guessName(String contentDisposition, String mime) {
        if (contentDisposition != null) {
            int i = contentDisposition.indexOf("filename=");
            if (i >= 0) return contentDisposition.substring(i + 9).replace("\"", "").trim();
        }
        if (mime != null && mime.contains("json")) return "archivo.json";
        if (mime != null && mime.contains("pdf")) return "archivo.pdf";
        if (mime != null && mime.contains("csv")) return "archivo.csv";
        return "archivo";
    }

    private static String jsString(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    private void toast(String msg) {
        runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
    }

    // ---------- Puente JavaScript ----------

    private class Bridge {
        /** Petición HTTP hecha por Android (sin las limitaciones del navegador). Responde con window.__httpFin(id, estado, texto). */
        @JavascriptInterface
        public void http(String id, String method, String url, String headers, String body) {
            new Thread(() -> {
                int code = 0; String txt;
                java.net.HttpURLConnection c = null;
                try {
                    c = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    c.setConnectTimeout(20000); c.setReadTimeout(60000);
                    c.setRequestMethod(method == null || method.isEmpty() ? "GET" : method);
                    if (headers != null && !headers.isEmpty()) {
                        JSONObject h = new JSONObject(headers);
                        java.util.Iterator<String> it = h.keys();
                        while (it.hasNext()) { String k = it.next(); c.setRequestProperty(k, h.optString(k)); }
                    }
                    if (body != null && !body.isEmpty() && !"GET".equalsIgnoreCase(method)) {
                        c.setDoOutput(true);
                        try (java.io.OutputStream o = c.getOutputStream()) { o.write(body.getBytes(StandardCharsets.UTF_8)); }
                    } else if ("PUT".equalsIgnoreCase(method) || "POST".equalsIgnoreCase(method)) {
                        // sin cuerpo: se manda «Content-Length: 0» (algunas APIs, como la de Spotify, lo exigen)
                        c.setDoOutput(true);
                        c.setFixedLengthStreamingMode(0);
                        try (java.io.OutputStream o = c.getOutputStream()) { o.flush(); }
                    }
                    code = c.getResponseCode();
                    java.io.InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
                    java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                    if (in != null) { byte[] buf = new byte[16384]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); in.close(); }
                    txt = new String(bo.toByteArray(), StandardCharsets.UTF_8);
                } catch (Throwable t) {
                    code = 0; txt = String.valueOf(t.getMessage());
                } finally { if (c != null) c.disconnect(); }
                final String js = "window.__httpFin&&window.__httpFin(" + JSONObject.quote(id) + "," + code + "," + JSONObject.quote(txt) + ")";
                runOnUiThread(() -> web.evaluateJavascript(js, null));
            }).start();
        }

        @JavascriptInterface
        public void saveText(String name, String text, String mime) {
            saveBytes(name, text.getBytes(StandardCharsets.UTF_8),
                    mime == null || mime.isEmpty() ? "text/plain" : mime);
        }

        /* Archivos privados de la app (carpeta propia, no visible en Descargas): fotos y PDF de Mi Garaje */
        @JavascriptInterface
        public String guardarPrivado(String nombre, String dataUrl) {
            try {
                if (nombre == null || dataUrl == null || !nombre.matches("[A-Za-z0-9._-]{1,80}")) return "nombre";
                int coma = dataUrl.indexOf(',');
                if (coma < 0) return "datos";
                byte[] bytes = Base64.decode(dataUrl.substring(coma + 1), Base64.DEFAULT);
                java.io.File dir = new java.io.File(MainActivity.this.getFilesDir(), "adjuntos");
                if (!dir.exists() && !dir.mkdirs()) return "carpeta";
                try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(dir, nombre))) {
                    o.write(bytes);
                }
                return "ok";
            } catch (Exception e) {
                return "error";
            }
        }

        @JavascriptInterface
        public String leerPrivado(String nombre) {
            try {
                if (nombre == null || !nombre.matches("[A-Za-z0-9._-]{1,80}")) return "";
                java.io.File f = new java.io.File(new java.io.File(MainActivity.this.getFilesDir(), "adjuntos"), nombre);
                if (!f.exists()) return "";
                java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
                try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                }
                String mime = nombre.endsWith(".pdf") ? "application/pdf" : "image/jpeg";
                return "data:" + mime + ";base64," + Base64.encodeToString(bo.toByteArray(), Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            }
        }

        @JavascriptInterface
        public void saveDataUrl(String name, String dataUrl) {
            MainActivity.this.saveDataUrl(name, dataUrl);
        }

        @JavascriptInterface
        public void copy(String text) {
            runOnUiThread(() -> {
                ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("texto", text));
            });
        }

        @JavascriptInterface
        public String paste() {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                    || cm.getPrimaryClip().getItemCount() == 0) return "";
            CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(MainActivity.this);
            return t == null ? "" : t.toString();
        }

        @JavascriptInterface
        public void share(String title, String text) {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain");
            if (title != null && !title.isEmpty()) i.putExtra(Intent.EXTRA_SUBJECT, title);
            i.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(i, "Compartir").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }

        @JavascriptInterface
        public void shareFile(String name, String dataUrl, String text) {
            try {
                int comma = dataUrl.indexOf(',');
                String mime = dataUrl.substring(5, comma).split(";")[0];
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                File dir = new File(getCacheDir(), "compartir");
                dir.mkdirs();
                File f = new File(dir, name);
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
                Uri uri = Uri.parse("content://" + getPackageName() + ".archivos/" + Uri.encode(name));
                Intent i = new Intent(Intent.ACTION_SEND).setType(mime.isEmpty() ? "*/*" : mime);
                i.putExtra(Intent.EXTRA_STREAM, uri);
                if (text != null && !text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, "Compartir").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                toast("No se pudo compartir");
            }
        }

        /** Envía un archivo directamente a WhatsApp (normal o Business): el usuario elige el chat. */
        @JavascriptInterface
        public void shareTextWhatsApp(String text, String phone) {
            // texto largo por WhatsApp sin el límite de los enlaces (no se corta)
            String tel = phone == null ? "" : phone.replaceAll("[^0-9]", "");
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                try {
                    Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
                    if (!tel.isEmpty()) i.putExtra("jid", tel + "@s.whatsapp.net");
                    i.setPackage(pkg);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return;
                } catch (android.content.ActivityNotFoundException ignored) { }
            }
            share("Enviar", text);
        }

        @JavascriptInterface
        public void shareWhatsApp(String name, String dataUrl, String text) {
            shareWhatsAppTo(name, dataUrl, text, "");
        }

        /** Igual que shareWhatsApp, pero abre directamente el chat de ese número (ej. 34600111222). */
        @JavascriptInterface
        public void shareWhatsAppTo(String name, String dataUrl, String text, String phone) {
            try {
                int comma = dataUrl.indexOf(',');
                String mime = dataUrl.substring(5, comma).split(";")[0];
                byte[] bytes = Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
                File dir = new File(getCacheDir(), "compartir");
                dir.mkdirs();
                File f = new File(dir, name);
                try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
                Uri uri = Uri.parse("content://" + getPackageName() + ".archivos/" + Uri.encode(name));
                for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                    try {
                        Intent i = new Intent(Intent.ACTION_SEND).setType(mime.isEmpty() ? "*/*" : mime);
                        i.putExtra(Intent.EXTRA_STREAM, uri);
                        if (text != null && !text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
                        String tel = phone == null ? "" : phone.replaceAll("[^0-9]", "");
                        if (!tel.isEmpty()) i.putExtra("jid", tel + "@s.whatsapp.net");
                        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                        i.setPackage(pkg);
                        startActivity(i);
                        return;
                    } catch (android.content.ActivityNotFoundException ignored) { }
                }
                toast("No encuentro WhatsApp: elige otra app");
                shareFile(name, dataUrl, text);
            } catch (Exception e) {
                toast("No se pudo enviar por WhatsApp");
            }
        }

        @JavascriptInterface
        public void print() {
            runOnUiThread(() -> {
                PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                if (pm == null) return;
                String job = getString(R.string.app_name);
                pm.print(job, web.createPrintDocumentAdapter(job), new PrintAttributes.Builder().build());
            });
        }

        @JavascriptInterface
        public void openExternal(String url) {
            runOnUiThread(() -> MainActivity.this.openExternal(url));
        }

        @JavascriptInterface
        public void programarAviso(String id, double when, String title, String text) {
            pedirPermisoNotificaciones();
            Avisos.programar(MainActivity.this, id, (long) when, title, text);
            runOnUiThread(() -> web.postDelayed(MainActivity.this::pedirBateriaSiHaceFalta, 1500));
        }

        @JavascriptInterface
        public void cancelarAviso(String id) {
            Avisos.cancelar(MainActivity.this, id);
        }

        /** Alarma de radio: a la hora indicada suena la emisora, aunque la pantalla esté apagada */
        @JavascriptInterface
        public void programarRadio(String id, double cuando, String url, String nombre) {
            pedirPermisoNotificaciones();
            RadioAlarma.programar(MainActivity.this, id, (long) cuando, url, nombre);
            runOnUiThread(() -> web.postDelayed(MainActivity.this::pedirBateriaSiHaceFalta, 1500));
        }

        @JavascriptInterface
        public void cancelarRadio(String id) {
            RadioAlarma.cancelar(MainActivity.this, id);
        }

        /** Reproduce una emisora en segundo plano (pantalla bloqueada y persiana de notificaciones) */
        @JavascriptInterface
        public void reproducirRadio(String url, String nombre) {
            pedirPermisoNotificaciones();
            RadioServicio.reproducir(MainActivity.this, url, nombre, false);
        }

        /** Lista de emisoras (JSON [{url,nombre}]) para los botones siguiente/anterior del coche */
        @JavascriptInterface
        public void guardarListaRadio(String json) { RadioServicio.guardarLista(MainActivity.this, json); }

        @JavascriptInterface
        public void pausarRadio() { RadioServicio.enviar(MainActivity.this, RadioServicio.ACC_PAUSA); }

        @JavascriptInterface
        public void seguirRadio() { RadioServicio.enviar(MainActivity.this, RadioServicio.ACC_SIGUE); }

        @JavascriptInterface
        public void pararRadio() { RadioServicio.enviar(MainActivity.this, RadioServicio.ACC_PARAR); }

        /** Estado de la emisora para sincronizar la web al volver a la app */
        @JavascriptInterface
        public String estadoRadio() {
            JSONObject o = new JSONObject();
            try {
                o.put("sonando", RadioServicio.estaSonando());
                o.put("url", RadioServicio.urlSonando());
            } catch (Exception ignored) { }
            return o.toString();
        }

        /** ¿Se puede desbloquear con huella en este móvil? */
        @JavascriptInterface
        public boolean huellaDisponible() {
            return Build.VERSION.SDK_INT >= 28;
        }

        /** Pide la huella; responde con window.__huellaFin(id, "ok" | "cancel" | "no"). */
        @JavascriptInterface
        public void huella(String id, String titulo) {
            pedirHuella(id, titulo);
        }

        /** Resumen para el widget de la pantalla de inicio. */
        @JavascriptInterface
        public void widget(String json) {
            Widget.guardar(MainActivity.this, json);
        }

        @JavascriptInterface
        public void toast(String msg) {
            MainActivity.this.toast(msg);
        }

        /** Abre el dictado del móvil; el texto llega a window.__vozFin(texto). */
        @JavascriptInterface
        public void escuchar() {
            runOnUiThread(() -> {
                try {
                    Intent i = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "es-ES");
                    i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Dime qué quieres");
                    startActivityForResult(i, 7301);
                } catch (Exception e) {
                    MainActivity.this.toast("Este móvil no tiene dictado por voz");
                }
            });
        }

        // Motor de radio elegido en Ajustes: "nativo" o "exoplayer"
        @JavascriptInterface
        public void guardarMotorRadio(String motor) {
            MainActivity.this.getSharedPreferences("radioajustes", android.content.Context.MODE_PRIVATE).edit()
                    .putString("motor", "exoplayer".equals(motor) ? "exoplayer" : "nativo").apply();
        }

        @JavascriptInterface
        public String motorRadio() {
            return MainActivity.this.getSharedPreferences("radioajustes", android.content.Context.MODE_PRIVATE)
                    .getString("motor", "nativo");
        }

        // Lista de apps del móvil que se pueden abrir: [{pkg, nombre}, ...]
        @JavascriptInterface
        public String listarApps() {
            try {
                PackageManager pm = MainActivity.this.getPackageManager();
                Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
                List<ResolveInfo> lista = pm.queryIntentActivities(i, 0);
                JSONArray arr = new JSONArray();
                Set<String> vistos = new HashSet<>();
                for (ResolveInfo ri : lista) {
                    String pkg = ri.activityInfo.packageName;
                    if (pkg.equals(MainActivity.this.getPackageName()) || !vistos.add(pkg)) continue;
                    JSONObject o = new JSONObject();
                    o.put("pkg", pkg);
                    o.put("nombre", ri.loadLabel(pm).toString());
                    // Icono en PNG pequeño (base64); si falla, la web pinta la inicial
                    try {
                        android.graphics.drawable.Drawable d = ri.loadIcon(pm);
                        android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(96, 96, android.graphics.Bitmap.Config.ARGB_8888);
                        d.setBounds(0, 0, 96, 96);
                        d.draw(new android.graphics.Canvas(bmp));
                        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                        bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out);
                        o.put("icono", android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP));
                        bmp.recycle();
                    } catch (Throwable ignored) { }
                    arr.put(o);
                }
                return arr.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public boolean abrirApp(String pkg) {
            try {
                Intent i = MainActivity.this.getPackageManager().getLaunchIntentForPackage(pkg);
                if (i == null) return false;
                MainActivity.this.startActivity(i);
                return true;
            } catch (Exception e) {
                return false;
            }
        }
    }
}
