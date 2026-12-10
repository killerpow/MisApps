package com.juanmi.apps;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.List;

/** Restaurantes, Streaming y Mi Tele: lista las apps instaladas, da su icono y las abre. */
public class Lanzador {
    private final Activity act;

    public Lanzador(Activity a, WebView w) { act = a; }

    /** Todas las apps que se pueden abrir: [{p, n}] */
    @JavascriptInterface
    public String apps() {
        JSONArray out = new JSONArray();
        try {
            PackageManager pm = act.getPackageManager();
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> L = new java.util.ArrayList<>(pm.queryIntentActivities(i, 0));
            // en Android TV muchas apps solo salen en el menú de la tele
            try { L.addAll(pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.LEANBACK_LAUNCHER"), 0)); } catch (Throwable ignored) {}
            java.util.HashSet<String> vistos = new java.util.HashSet<>();
            for (ResolveInfo r : L) {
                String p = r.activityInfo.packageName;
                if (p.equals(act.getPackageName()) || !vistos.add(p)) continue;
                out.put(new JSONObject().put("p", p).put("n", String.valueOf(r.loadLabel(pm))));
            }
        } catch (Throwable ignored) {}
        return out.toString();
    }

    /** Icono de la app como imagen PNG (data URL) */
    @JavascriptInterface
    public String icono(String pkg) {
        try {
            Drawable d = act.getPackageManager().getApplicationIcon(pkg);
            int s = 144;
            Bitmap b = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            d.setBounds(0, 0, s, s);
            d.draw(c);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, o);
            return "data:image/png;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable t) { return ""; }
    }

    @JavascriptInterface
    public boolean abrir(String pkg) {
        try {
            Intent i = act.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) i = act.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Abrir la ficha de la tienda para instalar una app que no tienes */
    @JavascriptInterface
    public void tienda(String pkg) {
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://details?id=" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            try { act.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/apps/details?id=" + pkg)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
        }
    }

    /** Buscar una app en la tienda por su nombre */
    @JavascriptInterface
    public void buscarTienda(String q) {
        String e = android.net.Uri.encode(q);
        try {
            act.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("market://search?q=" + e + "&c=apps")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            try { act.startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://play.google.com/store/search?c=apps&q=" + e)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
        }
    }

    /** Guardado fijo en el móvil (lo que quitas o añades no se pierde nunca) */
    @JavascriptInterface
    public void guardar(String k, String v) {
        try { act.getSharedPreferences("lanzador", 0).edit().putString(k, v).commit(); } catch (Throwable ignored) {}
    }

    @JavascriptInterface
    public String leer(String k) {
        try { return act.getSharedPreferences("lanzador", 0).getString(k, ""); } catch (Throwable t) { return ""; }
    }

    public boolean resultado(int req, int code, Intent data) { return false; }
}
