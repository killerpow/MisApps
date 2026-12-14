package com.juanmi.apps;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/**
 * Widget de Guía TV España. Cada widget muestra la pestaña que se eligió al añadirlo.
 * La app web guarda la programación de cada pestaña en las preferencias "widget" (clave "datos"),
 * con esta forma: { pestanas: [{k, n}], tabs: { clave: [{t, e}] } }, donde e es la hora de fin.
 */
public class GuiaWidget extends AppWidgetProvider {

    static final String PREFS_TAB = "guia_widget";
    static final int[] LINEAS = {
            R.id.g_l1, R.id.g_l2, R.id.g_l3, R.id.g_l4, R.id.g_l5, R.id.g_l6
    };

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) m.updateAppWidget(id, vista(c, id));
    }

    @Override
    public void onDeleted(Context c, int[] ids) {
        SharedPreferences.Editor e = c.getSharedPreferences(PREFS_TAB, Context.MODE_PRIVATE).edit();
        for (int id : ids) e.remove("tab_" + id);
        e.apply();
    }

    public static JSONObject datos(Context c) {
        try {
            return new JSONObject(c.getSharedPreferences("widget", Context.MODE_PRIVATE).getString("datos", "{}"));
        } catch (Throwable t) {
            return new JSONObject();
        }
    }

    static String tabDe(Context c, int id) {
        return c.getSharedPreferences(PREFS_TAB, Context.MODE_PRIVATE).getString("tab_" + id, "__fav__");
    }

    static String etiqueta(JSONObject o, String clave) {
        JSONArray ps = o.optJSONArray("pestanas");
        if (ps != null) {
            for (int i = 0; i < ps.length(); i++) {
                JSONObject x = ps.optJSONObject(i);
                if (x != null && clave.equals(x.optString("k"))) return x.optString("n", clave);
            }
        }
        return clave;
    }

    public static RemoteViews vista(Context c, int id) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.guia_widget);
        JSONObject o = datos(c);
        String clave = tabDe(c, id);
        v.setTextViewText(R.id.g_titulo, etiqueta(o, clave));

        // Solo se muestran los programas que todavía no han acabado
        ArrayList<String> textos = new ArrayList<>();
        JSONObject tabs = o.optJSONObject("tabs");
        JSONArray l = tabs == null ? null : tabs.optJSONArray(clave);
        long ahora = System.currentTimeMillis();
        if (l != null) {
            for (int i = 0; i < l.length() && textos.size() < LINEAS.length; i++) {
                JSONObject x = l.optJSONObject(i);
                if (x == null) continue;
                long fin = x.optLong("e", 0);
                if (fin != 0 && fin <= ahora) continue;
                textos.add(x.optString("t", ""));
            }
        }

        for (int i = 0; i < LINEAS.length; i++) {
            if (i < textos.size()) {
                v.setTextViewText(LINEAS[i], textos.get(i));
                v.setViewVisibility(LINEAS[i], View.VISIBLE);
            } else {
                v.setViewVisibility(LINEAS[i], View.GONE);
            }
        }
        v.setTextViewText(R.id.g_vacio, "Sin programas ahora. Abre Guía TV para actualizar.");
        v.setViewVisibility(R.id.g_vacio, textos.isEmpty() ? View.VISIBLE : View.GONE);

        Intent abrir = new Intent(c, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        v.setOnClickPendingIntent(R.id.g_raiz, PendingIntent.getActivity(c, id, abrir, f));
        return v;
    }
}
