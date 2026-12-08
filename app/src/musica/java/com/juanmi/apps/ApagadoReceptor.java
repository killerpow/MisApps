package com.juanmi.apps;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.KeyEvent;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Llega la hora del temporizador: baja el volumen poco a poco y pausa Spotify (en el móvil o donde esté sonando). */
public class ApagadoReceptor extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        final PendingResult pr = goAsync();
        Musica.prefs(c).edit().remove("apagar").apply();
        new Thread(() -> {
            boolean ok = false;
            try { ok = pausarSpotify(c); } catch (Throwable ignored) {}
            if (!ok) teclaPausa(c);          // sin internet: pausa lo que suene en el móvil
            avisar(c);
            pr.finish();
        }).start();
    }

    private static boolean pausarSpotify(Context c) throws Exception {
        SharedPreferences p = Musica.prefs(c);
        String a = p.getString("a", ""), r = p.getString("r", ""), cid = p.getString("cid", "");
        if (System.currentTimeMillis() > p.getLong("exp", 0) - 60000) {
            if (r.isEmpty() || cid.isEmpty()) return false;
            String body = "grant_type=refresh_token&refresh_token=" + URLEncoder.encode(r, "UTF-8") + "&client_id=" + URLEncoder.encode(cid, "UTF-8");
            String[] res = pedir("POST", "https://accounts.spotify.com/api/token", null, "application/x-www-form-urlencoded", body);
            if (!"200".equals(res[0])) return false;
            JSONObject j = new JSONObject(res[1]);
            a = j.getString("access_token");
            String nr = j.optString("refresh_token", r);
            p.edit().putString("a", a).putString("r", nr).putLong("exp", System.currentTimeMillis() + (j.optLong("expires_in", 3600) - 60) * 1000).apply();
        }
        // bajar el volumen poco a poco (si el aparato lo permite) y pausar
        int vol = -1;
        try {
            String[] st = pedir("GET", "https://api.spotify.com/v1/me/player", a, null, null);
            if ("200".equals(st[0])) {
                JSONObject d = new JSONObject(st[1]).optJSONObject("device");
                if (d != null && d.optBoolean("supports_volume", true) && d.has("volume_percent") && !d.isNull("volume_percent")) vol = d.getInt("volume_percent");
            } else if ("204".equals(st[0])) return true;   // no suena nada
        } catch (Throwable ignored) {}
        if (vol > 0) {
            for (int k = 1; k <= 6; k++) {
                pedir("PUT", "https://api.spotify.com/v1/me/player/volume?volume_percent=" + Math.max(0, vol - vol * k / 6), a, null, null);
                SystemClock.sleep(1500);
            }
        }
        String[] res = pedir("PUT", "https://api.spotify.com/v1/me/player/pause", a, null, null);
        boolean ok = res[0].startsWith("2") || "403".equals(res[0]);   // 403 = ya estaba en pausa
        if (vol > 0) { SystemClock.sleep(800); pedir("PUT", "https://api.spotify.com/v1/me/player/volume?volume_percent=" + vol, a, null, null); }
        return ok;
    }

    private static String[] pedir(String met, String url, String token, String tipo, String body) {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000); c.setReadTimeout(20000);
            c.setRequestMethod(met);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (tipo != null) c.setRequestProperty("Content-Type", tipo);
            if (!"GET".equals(met)) {
                byte[] b = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true); c.setFixedLengthStreamingMode(b.length);
                try (OutputStream o = c.getOutputStream()) { o.write(b); }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            if (in != null) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) bo.write(buf, 0, n); in.close(); }
            return new String[]{String.valueOf(code), bo.toString("UTF-8")};
        } catch (Throwable t) {
            return new String[]{"0", ""};
        } finally { if (c != null) c.disconnect(); }
    }

    private static void teclaPausa(Context c) {
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            long t = SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PAUSE, 0));
        } catch (Throwable ignored) {}
    }

    private static void avisar(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel("temporizador", "Temporizador de la música", NotificationManager.IMPORTANCE_LOW));
            Intent abrir = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            PendingIntent pi = abrir == null ? null : PendingIntent.getActivity(c, 7302, abrir, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            android.app.Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new android.app.Notification.Builder(c, "temporizador") : new android.app.Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("🌙 Música apagada").setContentText("El temporizador ha parado la música. Buenas noches.").setAutoCancel(true);
            if (pi != null) b.setContentIntent(pi);
            nm.notify(7303, b.build());
        } catch (Throwable ignored) {}
    }
}
