package com.juanmi.apps;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Descarga la página de resultados de la ONCE y se la devuelve a la web (window.bolEvento) */
public class Resultados {
    private final Activity act;
    private final WebView web;

    public Resultados(Activity a, WebView w) { act = a; web = w; }

    @JavascriptInterface
    public void bajar(final String url) {
        new Thread(new Runnable() {
            @Override public void run() {
                JSONObject r = new JSONObject();
                try {
                    if (!url.startsWith("https://www.juegosonce.es/")) throw new Exception("Dirección no permitida");
                    HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(20000);
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MisBoletos");
                    int code = c.getResponseCode();
                    if (code != 200) throw new Exception("HTTP " + code);
                    InputStream in = c.getInputStream();
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) { bo.write(buf, 0, n); if (bo.size() > 3000000) break; }
                    in.close();
                    c.disconnect();
                    r.put("ok", true);
                    r.put("html", new String(bo.toByteArray(), "UTF-8"));
                } catch (Throwable e) {
                    try { r.put("ok", false); r.put("error", String.valueOf(e.getMessage())); } catch (Exception ignored) { }
                }
                try { r.put("url", url); } catch (Exception ignored) { }
                final String js = "window.bolEvento && window.bolEvento(" + r.toString() + ")";
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() { web.evaluateJavascript(js, null); }
                });
            }
        }).start();
    }
}
