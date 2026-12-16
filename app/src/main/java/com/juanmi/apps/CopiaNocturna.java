package com.juanmi.apps;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.Calendar;

/** Copia fija (copia-noche.json) que se sobrescribe cada noche a las 22:30. Solo en las apps que lo activan (bool copia_nocturna). */
public class CopiaNocturna extends BroadcastReceiver {

    public static boolean activa(Context c) {
        return c.getResources().getBoolean(R.bool.copia_nocturna);
    }

    /** Deja programada la próxima alarma de las 22:00 (hoy si aún no ha pasado, si no mañana). */
    public static void programar(Context c) {
        if (!activa(c)) return;
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Calendar cal = Calendar.getInstance();
        cal.set(Calendar.HOUR_OF_DAY, 22);
        cal.set(Calendar.MINUTE, 30);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(Calendar.DAY_OF_MONTH, 1);
        Intent i = new Intent(c, MainActivity.class)
                .setAction(MainActivity.ACT_NOCHE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent pi = PendingIntent.getActivity(c, 22, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        am.setAlarmClock(new AlarmManager.AlarmClockInfo(cal.getTimeInMillis(), pi), pi);
    }

    /** Tras reiniciar el móvil o actualizar la app, vuelve a programar la alarma. */
    @Override
    public void onReceive(Context c, Intent intent) {
        programar(c);
    }
}
