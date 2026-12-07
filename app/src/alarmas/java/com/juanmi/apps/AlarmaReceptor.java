package com.juanmi.apps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Build;

import org.json.JSONObject;

/** Suena una alarma (o el móvil se reinicia y hay que volver a programarlas). */
public class AlarmaReceptor extends BroadcastReceiver {
    static final String CANAL = "despertador2";
    static final int NOTIF = 4242;

    @Override
    public void onReceive(Context c, Intent in) {
        String act = in.getAction();
        if (!"com.juanmi.apps.ALARMA".equals(act)) { Programador.reprogramar(c); return; }
        String id = in.getStringExtra("id");
        if (id == null) return;
        JSONObject a = Programador.buscar(Programador.leer(c), id);
        if (a == null || !a.optBoolean("activa", true)) return;
        Programador.alSonar(c, id);
        sonar(c, a.toString());
    }

    /** Muestra la pantalla de alarma: a pantalla completa si está bloqueado, o como aviso fijo si se está usando el móvil. */
    static void sonar(Context c, String json) {
        Intent ver = new Intent(c, AlarmaActividad.class).putExtra("alarma", json)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(c, 4243, ver, f);
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        String nombre = "Alarma";
        try { JSONObject a = new JSONObject(json); nombre = a.optString("nombre", "").isEmpty() ? "Alarma" : a.optString("nombre"); } catch (Exception ignored) { }
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CANAL, "Alarmas sonando", NotificationManager.IMPORTANCE_HIGH);
            ch.setSound(null, new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build());
            ch.setBypassDnd(true);
            ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
            nm.createNotificationChannel(ch);
        }
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CANAL) : new Notification.Builder(c);
        b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("⏰ " + nombre)
                .setContentText("Toca para apagar o posponer")
                .setCategory(Notification.CATEGORY_ALARM)
                .setPriority(Notification.PRIORITY_MAX)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(true)
                .setContentIntent(pi)
                .setFullScreenIntent(pi, true);
        try { nm.notify(NOTIF, b.build()); } catch (SecurityException ignored) { }
        // Si se puede, se abre directamente (pantalla apagada o la propia app delante)
        try { c.startActivity(ver); } catch (Throwable ignored) { }
    }
}
