package com.juanmi.apps;

import android.app.Activity;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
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

    /** Lo llama MainActivity al cerrar la app. */
    public void cerrar() {
        try { if (tts != null) { tts.stop(); tts.shutdown(); } } catch (Exception ignored) { }
    }
}
