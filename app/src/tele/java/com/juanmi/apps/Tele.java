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
        pendiente = json;
        act.runOnUiThread(() -> {
            Intent i = new Intent(act, ReproductorActivity.class);
            act.startActivity(i);
        });
    }

    /** Lo llama el reproductor al cerrarse: {id, pos, dur, i} */
    static void fin(JSONObject r) {
        final WebView w = webRef;
        if (w == null || actRef == null) return;
        actRef.runOnUiThread(() -> w.evaluateJavascript("window.__teleFin&&window.__teleFin(" + r + ")", null));
    }

    public boolean resultado(int req, int code, Intent data) { return false; }
}
