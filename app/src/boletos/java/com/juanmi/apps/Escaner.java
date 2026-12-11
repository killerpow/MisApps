package com.juanmi.apps;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.net.Uri;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner;
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning;
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;

/** Mis Boletos: escanea un cupón de la ONCE y devuelve las líneas de texto que lee el móvil (sin internet). */
public class Escaner {
    static final int REQ = 91;
    private final Activity act;
    private final WebView web;

    public Escaner(Activity a, WebView w) { act = a; web = w; }

    @JavascriptInterface
    public boolean disponible() { return true; }

    @JavascriptInterface
    public void escanearTicket() {
        act.runOnUiThread(new Runnable() {
            @Override public void run() {
                try {
                    GmsDocumentScannerOptions o = new GmsDocumentScannerOptions.Builder()
                            .setGalleryImportAllowed(true)
                            .setPageLimit(1)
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
            }
        });
    }

    /** Lo llama MainActivity desde onActivityResult; devuelve true si era nuestro. */
    public boolean resultado(int req, int code, android.content.Intent data) {
        if (req != REQ) return false;
        if (code != Activity.RESULT_OK || data == null) { js("window.__ticket&&window.__ticket(null)"); return true; }
        js("window.__ticketLeyendo&&window.__ticketLeyendo()");
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    GmsDocumentScanningResult r = GmsDocumentScanningResult.fromActivityResultIntent(data);
                    if (r == null || r.getPages() == null || r.getPages().isEmpty()) { js("window.__ticket&&window.__ticket(null)"); return; }
                    leer(cargar(r.getPages().get(0).getImageUri(), 2000));
                } catch (Throwable t) { error(t.toString()); }
            }
        }).start();
        return true;
    }

    /** Miniatura JPEG del último boleto escaneado, para guardarla junto al número */
    private static String ultimaFoto = "";

    @JavascriptInterface
    public String foto() { return ultimaFoto; }

    private static void guardarMiniatura(Bitmap bm) {
        try {
            float k = 480f / Math.max(bm.getWidth(), bm.getHeight());
            Bitmap m = k < 1f ? Bitmap.createScaledBitmap(bm, Math.round(bm.getWidth() * k), Math.round(bm.getHeight() * k), true) : bm;
            java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
            m.compress(Bitmap.CompressFormat.JPEG, 70, o);
            ultimaFoto = "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
        } catch (Throwable ignored) { ultimaFoto = ""; }
    }

    private void leer(Bitmap bm) {
        guardarMiniatura(bm);
        InputImage img = InputImage.fromBitmap(bm, 0);
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img)
                .addOnSuccessListener(t -> {
                    try {
                        JSONArray lineas = new JSONArray();
                        for (Text.TextBlock b : t.getTextBlocks())
                            for (Text.Line l : b.getLines()) {
                                Rect bx = l.getBoundingBox();
                                JSONObject o = new JSONObject().put("t", l.getText());
                                if (bx != null) o.put("x0", bx.left).put("y0", bx.top).put("x1", bx.right).put("y1", bx.bottom);
                                lineas.put(o);
                            }
                        JSONObject res = new JSONObject().put("lineas", lineas).put("w", bm.getWidth()).put("h", bm.getHeight());
                        js("window.__ticket&&window.__ticket(" + res.toString() + ")");
                    } catch (Throwable e) { error(e.toString()); }
                })
                .addOnFailureListener(e -> error(String.valueOf(e.getMessage())));
    }

    private Bitmap cargar(Uri u, int max) throws Exception {
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, b); }
        int lado = Math.max(b.outWidth, b.outHeight), s = 1;
        while (lado / (s * 2) >= max) s *= 2;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = s;
        Bitmap bm;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { bm = BitmapFactory.decodeStream(in, null, o); }
        return bm;
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
    private void error(String m) { js("window.__ticketError&&window.__ticketError(" + JSONObject.quote(m) + ")"); }
}
