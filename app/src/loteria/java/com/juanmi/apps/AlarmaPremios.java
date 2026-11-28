package com.juanmi.apps;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/**
 * Despertador exacto, como los avisos de la Agenda: suena a la hora del sorteo aunque
 * el móvil esté con la pantalla apagada, comprueba los décimos y vuelve a programarse.
 * También se reprograma al encender el móvil o al actualizar la app.
 */
public class AlarmaPremios extends BroadcastReceiver {
    static final String ACCION = "com.juanmi.apps.COMPROBAR_PREMIOS";

    static void programar(Context c, long cuando) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pending(c);
        if (cuando <= 0) { am.cancel(pi); return; }
        boolean exacta = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        if (Build.VERSION.SDK_INT >= 23 && exacta) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cuando, pi);
        else if (Build.VERSION.SDK_INT >= 23) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, cuando, pi);
        else am.set(AlarmManager.RTC_WAKEUP, cuando, pi);
    }

    static PendingIntent pending(Context c) {
        Intent i = new Intent(c, AlarmaPremios.class).setAction(ACCION);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getBroadcast(c, 7302, i, flags);
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        String a = intent.getAction();
        if (!ACCION.equals(a)) { Comprobador.programar(c); return; }   // encendido / actualización
        final PendingResult pr = goAsync();
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try { Comprobador.comprobarTodo(app); } catch (Throwable ignored) { }
            Comprobador.programar(app);
            pr.finish();
        }).start();
    }
}
