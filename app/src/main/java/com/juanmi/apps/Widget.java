package com.juanmi.apps;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;

/**
 * Widget de la pantalla de inicio, común a todas las apps.
 * Cada app web prepara un resumen (window.widgetDatos) y lo manda con AndroidApp.widget(json):
 *   { t: título, g: texto grande, gs: texto pequeño, l: [{t: texto, d: "AAAA-MM-DD", c: color}], b: botón, ba: acción }
 * Si una línea trae fecha (d), aquí se calcula cada día "en 3 días", "hoy", "venció hace 2 días"...
 */
public class Widget extends AppWidgetProvider {

    public static final String ACCION = "com.juanmi.apps.WIDGET";
    private static final int[] LINEAS = {R.id.w_l1, R.id.w_l2, R.id.w_l3, R.id.w_l4};

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) m.updateAppWidget(id, vista(c));
    }

    /** Guarda el resumen que manda la app y repinta todos sus widgets. */
    public static void guardar(Context c, String json) {
        c.getSharedPreferences("widget", Context.MODE_PRIVATE).edit().putString("datos", json).apply();
        actualizar(c);
    }

    public static void actualizar(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, Widget.class));
            for (int id : ids) m.updateAppWidget(id, vista(c));
        } catch (Throwable ignored) { }
    }

    private static int color(String c, int dias) {
        if ("auto".equals(c)) c = dias == Integer.MIN_VALUE ? "" : dias < 0 ? "bad" : dias <= 7 ? "warn" : "ok";
        switch (c == null ? "" : c) {
            case "bad": case "out": return 0xFFB91C1C;
            case "warn": return 0xFFB45309;
            case "ok": case "in": return 0xFF15803D;
            case "mut": return 0xFF6B7280;
            default: return 0xFF1F2937;
        }
    }

    private static int diasHasta(String iso) {
        try {
            String[] p = iso.split("-");
            Calendar d = Calendar.getInstance();
            d.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2].substring(0, 2)), 12, 0, 0);
            Calendar h = Calendar.getInstance();
            h.set(Calendar.HOUR_OF_DAY, 12); h.set(Calendar.MINUTE, 0); h.set(Calendar.SECOND, 0);
            return Math.round((d.getTimeInMillis() - h.getTimeInMillis()) / 86400000f);
        } catch (Throwable t) { return Integer.MIN_VALUE; }
    }

    private static String cuando(int n) {
        if (n == Integer.MIN_VALUE) return "";
        if (n < -1) return "venció hace " + (-n) + " días";
        if (n == -1) return "ayer";
        if (n == 0) return "hoy";
        if (n == 1) return "mañana";
        return "en " + n + " días";
    }

    private static PendingIntent abrir(Context c, int req, String accion) {
        Intent i = new Intent(c, MainActivity.class)
                .setAction(accion.isEmpty() ? Intent.ACTION_MAIN : ACCION)
                .putExtra("accion", accion)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        return PendingIntent.getActivity(c, req, i, f);
    }

    static RemoteViews vista(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        JSONObject o;
        try { o = new JSONObject(c.getSharedPreferences("widget", Context.MODE_PRIVATE).getString("datos", "{}")); }
        catch (Throwable t) { o = new JSONObject(); }

        v.setTextViewText(R.id.w_titulo, o.optString("t", c.getString(R.string.app_name)));
        String g = o.optString("g", ""), gs = o.optString("gs", "");
        JSONArray l = o.optJSONArray("l");
        if (g.isEmpty() && gs.isEmpty() && (l == null || l.length() == 0)) gs = "Abre la app para ver tu resumen aquí";
        v.setTextViewText(R.id.w_g, g);
        v.setViewVisibility(R.id.w_g, g.isEmpty() ? View.GONE : View.VISIBLE);
        v.setTextViewText(R.id.w_gs, gs);
        v.setViewVisibility(R.id.w_gs, gs.isEmpty() ? View.GONE : View.VISIBLE);

        for (int i = 0; i < LINEAS.length; i++) {
            JSONObject x = l != null && i < l.length() ? l.optJSONObject(i) : null;
            if (x == null) { v.setViewVisibility(LINEAS[i], View.GONE); continue; }
            String txt = x.optString("t", "");
            String d = x.optString("d", "");
            int n = d.isEmpty() ? Integer.MIN_VALUE : diasHasta(d);
            if (n != Integer.MIN_VALUE) txt += " · " + cuando(n);
            v.setTextViewText(LINEAS[i], txt);
            v.setTextColor(LINEAS[i], color(x.optString("c", ""), n));
            v.setViewVisibility(LINEAS[i], View.VISIBLE);
        }

        String b = o.optString("b", "");
        if (b.isEmpty()) v.setViewVisibility(R.id.w_boton, View.GONE);
        else {
            v.setViewVisibility(R.id.w_boton, View.VISIBLE);
            v.setTextViewText(R.id.w_boton, b);
            v.setOnClickPendingIntent(R.id.w_boton, abrir(c, 1, o.optString("ba", "boton")));
        }
        v.setOnClickPendingIntent(R.id.w_raiz, abrir(c, 0, ""));
        return v;
    }
}
