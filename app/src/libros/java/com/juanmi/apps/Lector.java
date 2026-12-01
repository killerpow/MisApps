package com.juanmi.apps;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.Settings;
import android.widget.Toast;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;

/**
 * Escuchalibros: lee los libros en voz alta con la voz del móvil (TextToSpeech)
 * y guarda los libros dentro de la app. Desde la página se usa como window.Lector.
 * Los avisos de lectura llegan a la página con window.__voz(evento, id).
 */
public class Lector {
    private final Activity act;
    private final WebView web;
    private final File dir;
    private TextToSpeech tts;
    private volatile boolean listo = false;

    public Lector(Activity act, WebView web) {
        this.act = act;
        this.web = web;
        dir = new File(act.getFilesDir(), "libros");
        dir.mkdirs();
        iniciar();
    }

    private void iniciar() {
        tts = new TextToSpeech(act.getApplicationContext(), estado -> {
            if (estado != TextToSpeech.SUCCESS) { avisar("fail", ""); return; }
            try {
                int r = tts.setLanguage(new Locale("es", "ES"));
                if (r < 0) tts.setLanguage(new Locale("es"));
            } catch (Exception ignored) { }
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) { avisar("start", id); }
                @Override public void onDone(String id) { avisar("done", id); }
                @Override @Deprecated public void onError(String id) { avisar("error", id); }
                @Override public void onError(String id, int code) { avisar("error", id); }
                @Override public void onStop(String id, boolean interrupted) { }
            });
            listo = true;
            avisar("ready", "");
        });
    }

    private void avisar(String evento, String id) {
        final String code = "window.__voz&&window.__voz(" + JSONObject.quote(evento) + "," + JSONObject.quote(id == null ? "" : id) + ")";
        act.runOnUiThread(() -> { try { web.evaluateJavascript(code, null); } catch (Exception ignored) { } });
    }

    // ---------- Voz ----------

    @JavascriptInterface
    public boolean listo() { return listo; }

    @JavascriptInterface
    public String voces() {
        JSONArray a = new JSONArray();
        if (!listo) return a.toString();
        try {
            Set<Voice> vs = tts.getVoices();
            if (vs != null) for (Voice v : vs) {
                Set<String> f = v.getFeatures();
                if (f != null && f.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)) continue;
                JSONObject o = new JSONObject();
                o.put("name", v.getName());
                o.put("lang", v.getLocale().toLanguageTag());
                o.put("red", v.isNetworkConnectionRequired());
                o.put("q", v.getQuality());
                a.put(o);
            }
        } catch (Exception ignored) { }
        return a.toString();
    }

    /** lineas = [{id, text}]. vaciar = cortar lo que se esté leyendo y empezar con esto. */
    @JavascriptInterface
    public boolean hablar(String lineas, boolean vaciar, float velocidad, String voz) {
        if (!listo) return false;
        try {
            JSONArray a = new JSONArray(lineas);
            tts.setSpeechRate(velocidad);
            boolean puesta = false;
            if (voz != null && !voz.isEmpty()) {
                Set<Voice> vs = tts.getVoices();
                if (vs != null) for (Voice v : vs) {
                    if (v.getName().equals(voz)) { tts.setVoice(v); puesta = true; break; }
                }
            }
            if (!puesta && vaciar) {
                int r = tts.setLanguage(new Locale("es", "ES"));
                if (r < 0) tts.setLanguage(new Locale("es"));
            }
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                int modo = (vaciar && i == 0) ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
                tts.speak(o.getString("text"), modo, new Bundle(), o.getString("id"));
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public void parar() {
        try { if (tts != null) tts.stop(); } catch (Exception ignored) { }
    }

    // ---------- Libros guardados en el móvil ----------

    private File archivo(String nombre) {
        return new File(dir, nombre.replaceAll("[^A-Za-z0-9._-]", "_"));
    }

    @JavascriptInterface
    public boolean guardar(String nombre, String texto) {
        try (OutputStream o = new FileOutputStream(archivo(nombre))) {
            o.write(texto.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    @JavascriptInterface
    public String leer(String nombre) {
        File f = archivo(nombre);
        if (!f.exists()) return null;
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
            return new String(bo.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return null;
        }
    }

    @JavascriptInterface
    public void borrar(String nombre) {
        try { archivo(nombre).delete(); } catch (Exception ignored) { }
    }

    @JavascriptInterface
    public String lista(String prefijo) {
        JSONArray a = new JSONArray();
        String[] ns = dir.list();
        if (ns != null) for (String n : ns) if (n.startsWith(prefijo)) a.put(n);
        return a.toString();
    }

    // ---------- Ajustes de voz del móvil ----------

    private boolean abrir(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Abre "Salida de texto a voz" en los ajustes del móvil (motor, idioma, velocidad, tono). */
    @JavascriptInterface
    public void ajustesVoz() {
        act.runOnUiThread(() -> {
            if (abrir(new Intent("com.android.settings.TTS_SETTINGS"))) return;
            if (abrir(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))) return;
            abrir(new Intent(Settings.ACTION_SETTINGS));
        });
    }

    /** Abre la pantalla del motor de voz para descargar voces nuevas o de más calidad. */
    @JavascriptInterface
    public void instalarVoces() {
        act.runOnUiThread(() -> {
            Intent i = new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA);
            try {
                String motor = tts != null ? tts.getDefaultEngine() : null;
                if (motor != null && !motor.isEmpty()) i.setPackage(motor);
            } catch (Exception ignored) { }
            if (abrir(i)) return;
            if (abrir(new Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA))) return;
            ajustesVoz();
        });
    }

    /** Abre la ficha de "Servicios de voz de Google" en Play Store. */
    @JavascriptInterface
    public void motorGoogle() {
        act.runOnUiThread(() -> {
            if (abrir(new Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts")))) return;
            abrir(new Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts")));
        });
    }

    @JavascriptInterface
    public String motor() {
        try { return tts != null ? tts.getDefaultEngine() : ""; } catch (Exception e) { return ""; }
    }

    /** Vuelve a cargar el motor de voz (por ejemplo, después de instalar voces nuevas). */
    @JavascriptInterface
    public void reiniciarVoz() {
        act.runOnUiThread(() -> {
            try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Exception ignored) { }
            listo = false;
            iniciar();
        });
    }

    // ---------- Copia de seguridad ----------

    private void aviso(String m) {
        act.runOnUiThread(() -> Toast.makeText(act, m, Toast.LENGTH_LONG).show());
    }

    private static String limpio(String n) {
        String s = n == null ? "" : n.replaceAll("[\\\\/:*?\"<>|\\n\\r]", " ").replaceAll("\\s+", " ").trim();
        if (s.isEmpty()) s = "Escuchalibros";
        if (s.length() > 80) s = s.substring(0, 80).trim();
        return s.endsWith(".json") ? s : s + ".json";
    }

    /**
     * Crea un archivo con los libros (texto, portada y por dónde vas) y lo manda.
     * ids = ["b123", ...] (vacío = todos). destino = "whatsapp", "compartir" o "guardar".
     */
    @JavascriptInterface
    public void copia(String ids, String nombre, String destino) {
        new Thread(() -> {
            try {
                JSONArray lista = new JSONArray(ids == null || ids.isEmpty() ? "[]" : ids);
                if (lista.length() == 0) {
                    String[] ns = dir.list();
                    if (ns != null) for (String n : ns) if (n.startsWith("m_")) lista.put(n.substring(2));
                }
                File carpeta = new File(act.getCacheDir(), "compartir");
                carpeta.mkdirs();
                String nom = limpio(nombre);
                File out = new File(carpeta, nom);
                int n = 0;
                try (Writer w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8))) {
                    String fecha = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(new Date());
                    w.write("{\"escuchalibros\":1,\"fecha\":" + JSONObject.quote(fecha) + ",\"libros\":[");
                    for (int i = 0; i < lista.length(); i++) {
                        String meta = leer("m_" + lista.getString(i));
                        if (meta == null) continue;
                        JSONObject m = new JSONObject(meta);
                        String texto = m.isNull("textRef") ? null : leer(m.optString("textRef"));
                        if (texto == null) continue;
                        String portada = m.isNull("coverRef") ? null : leer(m.optString("coverRef"));
                        if (n++ > 0) w.write(",");
                        w.write("{\"meta\":" + meta + ",\"texto\":" + texto + ",\"portada\":"
                                + (portada == null ? "null" : JSONObject.quote(portada)) + "}");
                    }
                    w.write("]}");
                }
                if (n == 0) { aviso("No hay libros que copiar"); return; }
                if ("guardar".equals(destino)) { guardarEnDescargas(out, nom); return; }
                Uri uri = Uri.parse("content://" + act.getPackageName() + ".archivos/" + Uri.encode(nom));
                String texto = n == 1 ? "Libro de Escuchalibros (ábrelo con «Restaurar copia» en la app)"
                        : "Copia de Escuchalibros: " + n + " libros (ábrela con «Restaurar copia» en la app)";
                act.runOnUiThread(() -> compartir(uri, texto, "whatsapp".equals(destino)));
            } catch (Throwable e) {
                aviso("No se pudo crear la copia");
            }
        }).start();
    }

    private void compartir(Uri uri, String texto, boolean whatsapp) {
        if (whatsapp) {
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                Intent i = new Intent(Intent.ACTION_SEND).setType("application/json");
                i.putExtra(Intent.EXTRA_STREAM, uri);
                i.putExtra(Intent.EXTRA_TEXT, texto);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                i.setPackage(pkg);
                if (abrir(i)) return;
            }
            aviso("No encuentro WhatsApp; elige otra app");
        }
        Intent i = new Intent(Intent.ACTION_SEND).setType("application/json");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.putExtra(Intent.EXTRA_TEXT, texto);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Intent c = Intent.createChooser(i, "Enviar copia");
        c.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!abrir(c)) aviso("No hay ninguna app para enviar la copia");
    }

    private void guardarEnDescargas(File origen, String nombre) {
        String carpeta = Environment.DIRECTORY_DOWNLOADS + "/MisApps/Escuchalibros";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, nombre);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "application/json");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, carpeta + "/");
                Uri u = act.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (u == null) throw new Exception("sin uri");
                try (OutputStream o = act.getContentResolver().openOutputStream(u, "wt"); InputStream in = new FileInputStream(origen)) {
                    copiar(in, o);
                }
            } else {
                File d = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "MisApps/Escuchalibros");
                d.mkdirs();
                try (OutputStream o = new FileOutputStream(new File(d, nombre)); InputStream in = new FileInputStream(origen)) {
                    copiar(in, o);
                }
            }
            aviso("Copia guardada en Descargas/MisApps/Escuchalibros");
        } catch (Exception e) {
            aviso("No se pudo guardar en Descargas");
        }
    }

    private static void copiar(InputStream in, OutputStream o) throws Exception {
        if (o == null) throw new Exception("sin salida");
        byte[] buf = new byte[65536];
        int r;
        while ((r = in.read(buf)) > 0) o.write(buf, 0, r);
    }

    /** Lo llama MainActivity al cerrar la app. */
    public void cerrar() {
        try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Exception ignored) { }
    }
}
