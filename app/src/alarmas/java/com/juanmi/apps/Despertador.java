package com.juanmi.apps;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Puente JS ↔ Android de Mi Despertador (window.Despertador). */
public class Despertador {
    static final int REQ_TONO = 91;
    private final Activity act;
    private final WebView web;

    public Despertador(Activity a, WebView w) { act = a; web = w; }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }

    @JavascriptInterface public boolean disponible() { return true; }

    /** Guarda todas las alarmas (JSON array) y las programa. */
    @JavascriptInterface
    public void guardar(String json) {
        try {
            JSONArray nuevas = new JSONArray(json), viejas = Programador.leer(act);
            // conserva el estado interno (pospuesta, sonada) que solo conoce Android
            for (int i = 0; i < nuevas.length(); i++) {
                JSONObject n = nuevas.getJSONObject(i), v = Programador.buscar(viejas, n.optString("id"));
                if (v != null && n.optBoolean("activa", true) && !n.has("editada")) {
                    if (v.has("pospuesta")) n.put("pospuesta", v.optLong("pospuesta"));
                    if (v.has("sonada")) n.put("sonada", v.optBoolean("sonada"));
                }
                n.remove("editada");
            }
            Programador.escribir(act, nuevas);
            Programador.reprogramar(act);
        } catch (Exception ignored) { }
    }

    /** Alarmas como las tiene Android (para ver las que se han desactivado o pospuesto). */
    @JavascriptInterface public String leer() { return Programador.leer(act).toString(); }

    /** Próxima vez que sonará cada alarma: {id: ms}. */
    @JavascriptInterface
    public String proximas() {
        JSONObject o = new JSONObject();
        JSONArray a = Programador.leer(act);
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            JSONObject x = a.optJSONObject(i);
            try { if (x != null) o.put(x.optString("id"), Programador.siguiente(x, now)); } catch (Exception ignored) { }
        }
        return o.toString();
    }

    @JavascriptInterface
    public void probar(String json) { act.runOnUiThread(() -> AlarmaReceptor.sonar(act, json)); }

    /** Apps instaladas que se pueden abrir: [{pkg, nom}] */
    @JavascriptInterface
    public String apps() {
        PackageManager pm = act.getPackageManager();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> l = pm.queryIntentActivities(i, 0);
        List<String[]> r = new ArrayList<>();
        for (ResolveInfo ri : l) {
            String p = ri.activityInfo.packageName;
            if (p.equals(act.getPackageName())) continue;
            r.add(new String[]{String.valueOf(ri.loadLabel(pm)), p});
        }
        Collections.sort(r, (x, y) -> x[0].compareToIgnoreCase(y[0]));
        JSONArray a = new JSONArray();
        for (String[] x : r) {
            try { a.put(new JSONObject().put("nom", x[0]).put("pkg", x[1])); } catch (Exception ignored) { }
        }
        return a.toString();
    }

    @JavascriptInterface
    public boolean instalada(String pkg) {
        try { act.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Exception e) { return false; }
    }

    /** Estado de los permisos que hacen falta para que suene seguro. */
    @JavascriptInterface
    public String permisos() {
        JSONObject o = new JSONObject();
        try {
            AlarmManager am = (AlarmManager) act.getSystemService(Context.ALARM_SERVICE);
            o.put("exactas", Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms());
            NotificationManager nm = (NotificationManager) act.getSystemService(Context.NOTIFICATION_SERVICE);
            o.put("pantalla", Build.VERSION.SDK_INT < 34 || nm.canUseFullScreenIntent());
            o.put("avisos", Build.VERSION.SDK_INT < 33 || act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == PackageManager.PERMISSION_GRANTED);
            PowerManager pw = (PowerManager) act.getSystemService(Context.POWER_SERVICE);
            o.put("bateria", Build.VERSION.SDK_INT < 23 || pw.isIgnoringBatteryOptimizations(act.getPackageName()));
            o.put("encima", Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(act));
            o.put("spotify", instalada("com.spotify.music"));
        } catch (Exception ignored) { }
        return o.toString();
    }

    @JavascriptInterface
    public void arreglar(String cual) {
        act.runOnUiThread(() -> {
            try {
                Uri pkg = Uri.parse("package:" + act.getPackageName());
                Intent i;
                if ("avisos".equals(cual) && Build.VERSION.SDK_INT >= 33) { act.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 92); return; }
                else if ("exactas".equals(cual) && Build.VERSION.SDK_INT >= 31) i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, pkg);
                else if ("pantalla".equals(cual) && Build.VERSION.SDK_INT >= 34) i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg);
                else if ("encima".equals(cual) && Build.VERSION.SDK_INT >= 23) i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg);
                else if ("bateria".equals(cual) && Build.VERSION.SDK_INT >= 23) i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg);
                else i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg);
                act.startActivity(i);
            } catch (Throwable t) {
                try { act.startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.getPackageName()))); } catch (Throwable ignored) { }
            }
        });
    }

    /** Selector de tonos del sistema; responde con window.__tono(uri, nombre). */
    @JavascriptInterface
    public void elegirTono(String actual) {
        act.runOnUiThread(() -> {
            Intent i = new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, "Tono de la alarma")
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                    .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true);
            if (actual != null && !actual.isEmpty()) i.putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(actual));
            try { act.startActivityForResult(i, REQ_TONO); } catch (Throwable ignored) { }
        });
    }

    public boolean resultado(int req, int code, Intent data) {
        if (req != REQ_TONO) return false;
        if (code == Activity.RESULT_OK && data != null) {
            Uri u = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI);
            String nom = "";
            if (u != null) try { Ringtone r = RingtoneManager.getRingtone(act, u); if (r != null) nom = r.getTitle(act); } catch (Throwable ignored) { }
            js("window.__tono&&window.__tono(" + JSONObject.quote(u == null ? "" : u.toString()) + "," + JSONObject.quote(nom) + ")");
        }
        return true;
    }

    @JavascriptInterface
    public String nombreTono(String uri) {
        try {
            Uri u = uri == null || uri.isEmpty() ? RingtoneManager.getActualDefaultRingtoneUri(act, RingtoneManager.TYPE_ALARM) : Uri.parse(uri);
            Ringtone r = RingtoneManager.getRingtone(act, u);
            return r == null ? "" : r.getTitle(act);
        } catch (Throwable e) { return ""; }
    }

    static boolean esSistema(ApplicationInfo i) { return (i.flags & ApplicationInfo.FLAG_SYSTEM) != 0; }
}
