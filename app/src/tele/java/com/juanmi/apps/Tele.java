package com.juanmi.apps;

import android.app.Activity;
import android.content.Intent;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONObject;

/** Mi Tele: abre el reproductor nativo (Media3) y avisa a la página al cerrarlo. */
public class Tele {
    static String pendiente;              // lista y canal a reproducir (no cabe en un Intent si son miles)
    private static WebView webRef;
    private static Activity actRef;
    private final Activity act;

    public Tele(Activity a, WebView w) { act = a; webRef = w; actRef = a; }

    @JavascriptInterface
    public boolean disponible() { return true; }

    /** json: {tipo:'live'|'vod', i, pos, lista:[{id,n,u,logo,sub}]} */
    @JavascriptInterface
    public void reproducir(String json) {
        Intent ve = null;
        try {
            org.json.JSONObject o = new org.json.JSONObject(json);
            String ext = o.optString("ext", "");
            org.json.JSONArray l = o.getJSONArray("lista");
            int k = Math.max(0, Math.min(o.optInt("i", 0), l.length() - 1));
            String url = l.getJSONObject(k).optString("u", "");
            if (!ext.isEmpty() && !url.isEmpty())
                ve = new Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(url), "video/*")
                        .setPackage(ext).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        } catch (Throwable ignored) { ve = null; }
        final Intent externo = ve;
        pendiente = json;
        act.runOnUiThread(() -> {
            if (externo != null) {
                try { act.startActivity(externo); return; } catch (Throwable ignored) { /* no está instalada: se ve dentro */ }
            }
            Intent i = new Intent(act, ReproductorActivity.class);
            act.startActivity(i);
        });
    }

    /** Apps instaladas que saben reproducir vídeo (para elegir reproductor en Ajustes) */
    @JavascriptInterface
    public String reproductores() {
        try {
            Intent v = new Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse("http://localhost/video.mp4"), "video/*");
            org.json.JSONArray a = new org.json.JSONArray();
            java.util.Set<String> vistos = new java.util.HashSet<>();
            for (android.content.pm.ResolveInfo ri : act.getPackageManager().queryIntentActivities(v, 0)) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(act.getPackageName()) || !vistos.add(pkg)) continue;
                a.put(new org.json.JSONObject().put("pkg", pkg).put("nombre", String.valueOf(ri.loadLabel(act.getPackageManager()))));
            }
            return a.toString();
        } catch (Throwable t) { return "[]"; }
    }

    /** ¿Hay una VPN conectada ahora mismo (AdGuard u otra)? */
    @JavascriptInterface
    public boolean vpnActiva() {
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) act.getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (android.os.Build.VERSION.SDK_INT >= 23) {
                android.net.Network n = cm.getActiveNetwork();
                android.net.NetworkCapabilities c = n == null ? null : cm.getNetworkCapabilities(n);
                if (c != null && c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
            for (android.net.Network n : cm.getAllNetworks()) {
                android.net.NetworkCapabilities c = cm.getNetworkCapabilities(n);
                if (c != null && c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_VPN)) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** ¿Está instalada esa app? */
    @JavascriptInterface
    public boolean instalada(String pkg) {
        try { act.getPackageManager().getPackageInfo(pkg, 0); return true; } catch (Throwable t) { return false; }
    }

    /** Abre otra app (p. ej. AdGuard VPN) para activarla y volver. */
    @JavascriptInterface
    public boolean abrirApp(String pkg) {
        try {
            Intent i = act.getPackageManager().getLaunchIntentForPackage(pkg);
            if (i == null) i = act.getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
            return true;
        } catch (Throwable t) { return false; }
    }

    /** Abre los ajustes de VPN de Android (para poner «VPN siempre activada»). */
    @JavascriptInterface
    public void ajustesVpn() {
        try { act.startActivity(new Intent(android.provider.Settings.ACTION_VPN_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Throwable ignored) {}
    }

    /** Lo llama el reproductor al cerrarse: {id, pos, dur, i} */
    static void fin(JSONObject r) {
        final WebView w = webRef;
        if (w == null || actRef == null) return;
        actRef.runOnUiThread(() -> w.evaluateJavascript("window.__teleFin&&window.__teleFin(" + r + ")", null));
    }

    public boolean resultado(int req, int code, Intent data) { return false; }
}
