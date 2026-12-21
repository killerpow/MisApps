package com.juanmi.apps;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONObject;

/**
 * Alarma de radio: el sistema la dispara aunque la pantalla esté apagada y
 * arranca RadioServicio, que reproduce la emisora programada.
 */
public class RadioAlarma extends BroadcastReceiver {

    private static final String PREFS = "radioalarma";
    private static final String ACCION = "com.juanmi.apps.RADIO_ALARMA";
    private static final long DIA = 24L * 60 * 60 * 1000;

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static PendingIntent pending(Context c, String id, String url, String nombre) {
        Intent i = new Intent(c, RadioAlarma.class).setAction(ACCION)
                .putExtra("id", id).putExtra("url", url).putExtra("nombre", nombre);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(c, id.hashCode(), i, flags);
    }

    /** Programa una alarma de radio para la hora indicada (milisegundos). */
    public static void programar(Context c, String id, long cuando, String url, String nombre) {
        try {
            cancelar(c, id);
            if (cuando <= System.currentTimeMillis() || url == null || url.isEmpty()) return;
            JSONObject o = new JSONObject();
            o.put("when", cuando);
            o.put("url", url);
            o.put("nombre", nombre == null ? "" : nombre);
            prefs(c).edit().putString(id, o.toString()).apply();

            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pending(c, id, url, nombre == null ? "" : nombre);
            boolean exacta = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
            if (Build.VERSION.SDK_INT >= 23 && exacta) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cuando, pi);
            else if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cuando, pi);
            else am.set(AlarmManager.RTC_WAKEUP, cuando, pi);
        } catch (Exception ignored) { }
    }

    public static void cancelar(Context c, String id) {
        try {
            String s = prefs(c).getString(id, null);
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null && s != null) {
                JSONObject o = new JSONObject(s);
                am.cancel(pending(c, id, o.optString("url"), o.optString("nombre")));
            }
            prefs(c).edit().remove(id).apply();
        } catch (Exception ignored) { }
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        String id = intent.getStringExtra("id");
        String url = intent.getStringExtra("url");
        String nombre = intent.getStringExtra("nombre");
        if (id == null || url == null || url.isEmpty()) return;

        // Se repite cada día a la misma hora mientras la alarma siga activada en la app
        try {
            String s = prefs(c).getString(id, null);
            if (s != null) {
                long cuando = new JSONObject(s).optLong("when");
                prefs(c).edit().remove(id).apply();
                programar(c, id, cuando + DIA, url, nombre);
            }
        } catch (Exception ignored) { }

        Intent servicio = new Intent(c, RadioServicio.class)
                .putExtra("url", url)
                .putExtra("nombre", nombre == null || nombre.isEmpty() ? "Radio" : nombre);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(servicio);
        else c.startService(servicio);
    }
}
