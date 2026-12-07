package com.juanmi.apps;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Mi Despertador: guarda las alarmas (JSON) y las programa con AlarmManager.setAlarmClock,
 * que suena exacta aunque el móvil esté en reposo y sobrevive al reinicio (ver AlarmaReceptor).
 * Alarma: {id, h, m, dias:[1..7] (1 = lunes; vacío = una vez), activa, pospuesta (ms), ...}
 */
public final class Programador {
    static final String PREFS = "despertador", CLAVE = "alarmas";

    private Programador() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static JSONArray leer(Context c) {
        try { return new JSONArray(prefs(c).getString(CLAVE, "[]")); } catch (Exception e) { return new JSONArray(); }
    }

    static void escribir(Context c, JSONArray a) { prefs(c).edit().putString(CLAVE, a.toString()).apply(); }

    static JSONObject buscar(JSONArray a, String id) {
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }

    /** Próxima vez que debe sonar (ms) o 0 si no está activa. */
    static long siguiente(JSONObject a, long desde) {
        if (a == null || !a.optBoolean("activa", true)) return 0;
        long pos = a.optLong("pospuesta", 0);
        long base = 0;
        int h = a.optInt("h", 7), m = a.optInt("m", 0);
        JSONArray dias = a.optJSONArray("dias");
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(desde);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        c.set(Calendar.HOUR_OF_DAY, h);
        c.set(Calendar.MINUTE, m);
        boolean unaVez = dias == null || dias.length() == 0;
        for (int i = 0; i < 8 && !(unaVez && a.optBoolean("sonada")); i++) {
            if (c.getTimeInMillis() > desde) {
                if (dias == null || dias.length() == 0) { base = c.getTimeInMillis(); break; }
                int dow = c.get(Calendar.DAY_OF_WEEK); // 1 = domingo
                int lun1 = dow == Calendar.SUNDAY ? 7 : dow - 1;
                boolean ok = false;
                for (int k = 0; k < dias.length(); k++) if (dias.optInt(k) == lun1) ok = true;
                if (ok) { base = c.getTimeInMillis(); break; }
            }
            c.add(Calendar.DAY_OF_YEAR, 1);
        }
        if (pos > desde && (base == 0 || pos < base)) return pos;
        return base;
    }

    static int codigo(String id) { return 7000 + (id.hashCode() & 0x3fffff); }

    static PendingIntent pi(Context c, String id, boolean crear) {
        Intent i = new Intent(c, AlarmaReceptor.class).setAction("com.juanmi.apps.ALARMA").putExtra("id", id);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        if (!crear) f = PendingIntent.FLAG_NO_CREATE | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(c, codigo(id), i, f);
    }

    /** Cancela las alarmas que ya no existen y programa todas las activas. */
    static void reprogramar(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        JSONArray a = leer(c);
        SharedPreferences p = prefs(c);
        String antes = p.getString("programadas", "");
        StringBuilder ahora = new StringBuilder();
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            String id = o.optString("id");
            long t = siguiente(o, now);
            if (t <= 0) { PendingIntent x = pi(c, id, false); if (x != null) am.cancel(x); continue; }
            ahora.append(id).append(',');
            PendingIntent pi = pi(c, id, true);
            Intent ver = c.getPackageManager().getLaunchIntentForPackage(c.getPackageName());
            PendingIntent show = PendingIntent.getActivity(c, 6999, ver == null ? new Intent() : ver,
                    PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0));
            try {
                if (Build.VERSION.SDK_INT >= 21) am.setAlarmClock(new AlarmManager.AlarmClockInfo(t, show), pi);
                else am.set(AlarmManager.RTC_WAKEUP, t, pi);
            } catch (SecurityException e) {
                // sin permiso de alarmas exactas: lo más preciso posible
                if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi);
                else am.set(AlarmManager.RTC_WAKEUP, t, pi);
            }
        }
        for (String id : antes.split(",")) {
            if (id.isEmpty() || ahora.indexOf(id + ",") >= 0) continue;
            PendingIntent x = pi(c, id, false);
            if (x != null) am.cancel(x);
        }
        p.edit().putString("programadas", ahora.toString()).apply();
    }

    /** Al sonar: se quita el posponer y las de una vez quedan como «ya sonada». */
    static void alSonar(Context c, String id) {
        JSONArray a = leer(c);
        JSONObject o = buscar(a, id);
        if (o == null) return;
        try {
            o.remove("pospuesta");
            JSONArray d = o.optJSONArray("dias");
            if (d == null || d.length() == 0) o.put("sonada", true);
        } catch (Exception ignored) { }
        escribir(c, a);
        reprogramar(c);
    }

    /** Al apagarla: las de una vez se desactivan. */
    static void apagada(Context c, String id) {
        JSONArray a = leer(c);
        JSONObject o = buscar(a, id);
        if (o == null) return;
        try {
            o.remove("pospuesta");
            JSONArray d = o.optJSONArray("dias");
            if (d == null || d.length() == 0) { o.put("activa", false); o.remove("sonada"); }
        } catch (Exception ignored) { }
        escribir(c, a);
        reprogramar(c);
    }

    static void posponer(Context c, String id, int minutos) {
        JSONArray a = leer(c);
        JSONObject o = buscar(a, id);
        if (o == null) return;
        try {
            o.put("pospuesta", System.currentTimeMillis() + minutos * 60000L);
            o.put("activa", true);
        } catch (Exception ignored) { }
        escribir(c, a);
        reprogramar(c);
    }
}
