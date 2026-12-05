package com.juanmi.apps;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.google.mlkit.vision.documentscanner.GmsDocumentScanner;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Escáner de documentos de Google (el mismo tipo que trae la cámara): décimos planos, rectos y limpios. */
public class Escaner {
    static final int REQ = 88;
    private final Activity act;
    private final WebView web;

    public Escaner(Activity a, WebView w) { act = a; web = w; }

    @JavascriptInterface
    public boolean disponible() { return true; }

    @JavascriptInterface
    public void escanear(int maxPaginas) {
        act.runOnUiThread(() -> {
            try {
                GmsDocumentScannerOptions o = new GmsDocumentScannerOptions.Builder()
                        .setGalleryImportAllowed(true)
                        .setPageLimit(Math.max(1, Math.min(maxPaginas, 30)))
                        .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                        .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                        .build();
                GmsDocumentScanner sc = GmsDocumentScanning.getClient(o);
                sc.getStartScanIntent(act)
                        .addOnSuccessListener(is -> {
                            try { act.startIntentSenderForResult(is, REQ, null, 0, 0, 0); }
                            catch (Exception e) { error(String.valueOf(e.getMessage())); }
                        })
                        .addOnFailureListener(e -> error(String.valueOf(e.getMessage())));
            } catch (Throwable t) { error(t.toString()); }
        });
    }

    /** La página le pasa los sorteos con sus números para comprobarlos aunque la app esté cerrada. */
    @JavascriptInterface
    public void guardarComprobacion(String json) { Comprobador.guardar(act, json); }

    @JavascriptInterface
    public String resultadosComprobacion() { return Comprobador.resultados(act); }

    /** ¿Deja Android que la app muestre avisos? */
    @JavascriptInterface
    public boolean avisosActivos() {
        android.app.NotificationManager nm = (android.app.NotificationManager) act.getSystemService(android.content.Context.NOTIFICATION_SERVICE);
        if (nm != null && android.os.Build.VERSION.SDK_INT >= 24 && !nm.areNotificationsEnabled()) return false;
        return android.os.Build.VERSION.SDK_INT < 33 || act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    @JavascriptInterface
    public void pedirAvisos() {
        act.runOnUiThread(() -> {
            if (android.os.Build.VERSION.SDK_INT >= 33 && act.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED)
                act.requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 15);
            else {
                Intent i = new Intent("android.settings.APP_NOTIFICATION_SETTINGS").putExtra("android.provider.extra.APP_PACKAGE", act.getPackageName());
                try { act.startActivity(i); } catch (Exception ignored) { }
            }
        });
    }

    /** Comprobación al abrir la app: respeta las esperas para no gastar cupo de Gemini. */
    @JavascriptInterface
    public void comprobarSuave() {
        new Thread(() -> {
            try { Comprobador.comprobarTodo(act, false); } catch (Throwable ignored) { }
            Comprobador.programar(act);
            js("window.__comprobado&&window.__comprobado(true)");
        }).start();
    }

    @JavascriptInterface
    public void comprobarYa() {
        new Thread(() -> {
            try { Comprobador.comprobarTodo(act, true); } catch (Throwable ignored) { }
            Comprobador.programar(act);
            js("window.__comprobado&&window.__comprobado()");
        }).start();
    }

    /** Lee el canal RSS oficial de resultados de Lotería Nacional (público, para lectores de noticias). */
    @JavascriptInterface
    public void leerRss() { leerRssUrl(""); }

    /** Solo las páginas del propio canal RSS de Loterías (terminan en .formatoRSS). */
    @JavascriptInterface
    public void leerRssUrl(String url) {
        final String u = url == null || url.isEmpty() ? "https://www.loteriasyapuestas.es/es/loteria-nacional/.formatoRSS" : url;
        if (!u.startsWith("https://www.loteriasyapuestas.es/") || !u.endsWith(".formatoRSS")) { js("window.__rss&&window.__rss('Enlace no permitido')"); return; }
        new Thread(() -> {
            String res;
            try {
                java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                h.setConnectTimeout(15000); h.setReadTimeout(20000);
                h.setRequestProperty("User-Agent", "MisDecimos/1.0 (lector RSS personal; Android)");
                h.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml");
                int code = h.getResponseCode();
                java.io.InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
                String t = in == null ? "" : Comprobador.leer(in);
                h.disconnect();
                res = "HTTP " + code + "\n" + t;
            } catch (Throwable e) { res = "ERROR " + e; }
            js("window.__rss&&window.__rss(" + JSONObject.quote(res) + ")");
        }).start();
    }

    /** Lee la página pública de resultados de una administración de lotería (solo las permitidas). */
    @JavascriptInterface
    public void leerWeb(String url) {
        final String u = url == null ? "" : url;
        if (!u.startsWith("https://www.elpollitodeoro.com/") && !u.startsWith("https://www.loteriaelcachirulo.es/")) { js("window.__web&&window.__web('Página no permitida')"); return; }
        new Thread(() -> {
            String res;
            try {
                java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(u).openConnection();
                h.setConnectTimeout(15000); h.setReadTimeout(20000);
                h.setRequestProperty("User-Agent", "MisDecimos/1.0 (app personal de décimos; Android)");
                int code = h.getResponseCode();
                java.io.InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
                String t = in == null ? "" : Comprobador.leer(in);
                h.disconnect();
                res = "HTTP " + code + "\n" + t;
            } catch (Throwable e) { res = "ERROR " + e; }
            js("window.__web&&window.__web(" + JSONObject.quote(res) + ")");
        }).start();
    }

    /** Lo llama MainActivity desde onActivityResult; devuelve true si era nuestro. */
    public boolean resultado(int req, int code, Intent data) {
        if (req != REQ) return false;
        if (code != Activity.RESULT_OK || data == null) { js("window.__escaneado&&window.__escaneado([])"); return true; }
        new Thread(() -> {
            try {
                GmsDocumentScanningResult r = GmsDocumentScanningResult.fromActivityResultIntent(data);
                JSONArray arr = new JSONArray();
                if (r != null && r.getPages() != null)
                    for (GmsDocumentScanningResult.Page p : r.getPages()) arr.put(aDataUrl(p.getImageUri()));
                js("window.__escaneado&&window.__escaneado(" + arr.toString() + ")");
            } catch (Throwable t) { error(t.toString()); }
        }).start();
        return true;
    }

    /** Imagen reducida a 1800 px como data:image/jpeg;base64 */
    private String aDataUrl(Uri u) throws Exception {
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, b); }
        int lado = Math.max(b.outWidth, b.outHeight), s = 1;
        while (lado / (s * 2) >= 1800) s *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = s;
        Bitmap bm;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { bm = BitmapFactory.decodeStream(in, null, o); }
        float k = Math.min(1f, 1800f / Math.max(bm.getWidth(), bm.getHeight()));
        if (k < 1f) bm = Bitmap.createScaledBitmap(bm, Math.round(bm.getWidth() * k), Math.round(bm.getHeight() * k), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.JPEG, 88, out);
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
    private void error(String m) { js("window.__escaneadoError&&window.__escaneadoError(" + JSONObject.quote(m) + ")"); }
}
