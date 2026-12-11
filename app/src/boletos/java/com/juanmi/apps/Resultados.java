package com.juanmi.apps;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Descarga la página de resultados de la ONCE y se la devuelve a la web (window.bolEvento) */
public class Resultados {
    private final Activity act;
    private final WebView web;

    public Resultados(Activity a, WebView w) { act = a; web = w; }

    /** Avisa a las 21:30 de cada día con sorteo pendiente (json: lista de fechas «aaaa-mm-dd») */
    @JavascriptInterface
    public void programar(final String json) {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    if (Build.VERSION.SDK_INT >= 33 && act.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        act.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4321);
                    }
                    AlarmManager am = (AlarmManager) act.getSystemService(Context.ALARM_SERVICE);
                    JSONArray fechas = new JSONArray(json);
                    for (int i = 0; i < fechas.length(); i++) {
                        String[] p = fechas.getString(i).split("-");
                        Calendar c = Calendar.getInstance();
                        c.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]), 21, 30, 0);
                        c.set(Calendar.MILLISECOND, 0);
                        if (c.getTimeInMillis() < System.currentTimeMillis()) continue;
                        Intent it = new Intent(act, AvisoSorteo.class);
                        PendingIntent pi = PendingIntent.getBroadcast(act, fechas.getString(i).hashCode() & 0x7fffffff, it,
                                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, c.getTimeInMillis(), pi);
                    }
                } catch (Throwable ignored) { }
            }
        });
    }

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
