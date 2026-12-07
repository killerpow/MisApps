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

    /** Pone en marcha la alarma: el sonido lo lleva un servicio en primer plano (funciona aunque Android no deje abrir la pantalla). */
    static void sonar(Context c, String json) {
        try { AlarmaServicio.enviar(c, AlarmaServicio.ACC_SONAR, json); }
        catch (Throwable t) {
            // último recurso: aviso con pantalla completa
            Intent ver = new Intent(c, AlarmaActividad.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
            PendingIntent pi = PendingIntent.getActivity(c, 4243, ver, f);
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(new NotificationChannel(CANAL, "Alarmas sonando", NotificationManager.IMPORTANCE_HIGH));
            Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, CANAL) : new Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm).setContentTitle("⏰ Alarma").setContentText("Toca para abrir")
                    .setCategory(Notification.CATEGORY_ALARM).setPriority(Notification.PRIORITY_MAX).setContentIntent(pi).setFullScreenIntent(pi, true);
            try { nm.notify(NOTIF, b.build()); } catch (Throwable ignored) { }
        }
    }
}
