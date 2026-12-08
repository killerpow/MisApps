package com.juanmi.apps;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

/** Mi Música: temporizador para apagar la música aunque la pantalla esté apagada. */
public class Musica {
    static final String PREFS = "mimusica";
    private final Activity act;

    public Musica(Activity a, WebView w) { act = a; }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static PendingIntent pending(Context c) {
        Intent i = new Intent(c, ApagadoReceptor.class).setAction("com.juanmi.apps.APAGAR_MUSICA");
        return PendingIntent.getBroadcast(c, 7301, i, PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
    }

    /** La sesión de Spotify, para que el temporizador pueda pausar aunque la app esté cerrada. */
    @JavascriptInterface
    public void guardarSesion(String cid, String access, String refresh, double exp) {
        prefs(act).edit().putString("cid", cid).putString("a", access).putString("r", refresh).putLong("exp", (long) exp).apply();
    }

    /** Devuelve la sesión guardada (por si el temporizador la renovó mientras la app estaba cerrada). */
    @JavascriptInterface
    public String sesion() {
        SharedPreferences p = prefs(act);
        try {
            return new JSONObject().put("a", p.getString("a", "")).put("r", p.getString("r", "")).put("exp", p.getLong("exp", 0)).toString();
        } catch (Exception e) { return "{}"; }
    }

    @JavascriptInterface
    public void programarApagado(double cuando) {
        long t = (long) cuando;
        prefs(act).edit().putLong("apagar", t).apply();
        AlarmManager am = (AlarmManager) act.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = pending(act);
        boolean exacta = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (Build.VERSION.SDK_INT >= 23 && exacta) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
        else if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
        else am.setExact(AlarmManager.RTC_WAKEUP, t, pi);
    }

    @JavascriptInterface
    public void cancelarApagado() {
        prefs(act).edit().remove("apagar").apply();
        ((AlarmManager) act.getSystemService(Context.ALARM_SERVICE)).cancel(pending(act));
    }

    /** Hora a la que se apagará (0 = no hay temporizador). */
    @JavascriptInterface
    public double apagadoA() {
        long t = prefs(act).getLong("apagar", 0);
        return t > System.currentTimeMillis() ? t : 0;
    }

    @JavascriptInterface
    public void fundido(boolean si) { prefs(act).edit().putBoolean("fundido", si).apply(); }

    /** Resultado del último apagado: «hora|texto». */
    @JavascriptInterface
    public String ultimo() { return prefs(act).getString("ult", ""); }

    /** ¿Puede funcionar sin restricciones de batería? (lo que Samsung llama «Sin restricciones») */
    @JavascriptInterface
    public boolean bateriaLibre() {
        if (Build.VERSION.SDK_INT < 23) return true;
        android.os.PowerManager pm = (android.os.PowerManager) act.getSystemService(Context.POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(act.getPackageName());
    }

    /** Muestra la ventana del sistema para quitar las restricciones con un solo «Permitir»; si no se puede, abre el ajuste. */
    @JavascriptInterface
    public void pedirBateria() {
        act.runOnUiThread(() -> {
            if (Build.VERSION.SDK_INT < 23) return;
            try {
                act.startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + act.getPackageName())));
                return;
            } catch (Throwable ignored) {}
            try {
                act.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:" + act.getPackageName())));
            } catch (Throwable ignored) {}
        });
    }

    public boolean resultado(int req, int code, Intent data) { return false; }
}
