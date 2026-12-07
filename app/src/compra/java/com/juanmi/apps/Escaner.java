package com.juanmi.apps;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Rect;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import org.json.JSONArray;
import org.json.JSONObject;

/** Mi Compra: escanear el código de barras de un producto y leer el texto de su foto (todo en el móvil). */
public class Escaner {
    private final Activity act;
    private final WebView web;

    public Escaner(Activity a, WebView w) { act = a; web = w; }

    @JavascriptInterface
    public boolean disponible() { return true; }

    /** Escáner de códigos de Google: no necesita permiso de cámara. Devuelve window.__codigo(texto|null, error). */
    @JavascriptInterface
    public void escanearCodigo() {
        act.runOnUiThread(() -> {
            try {
                GmsBarcodeScannerOptions o = new GmsBarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E, Barcode.FORMAT_CODE_128)
                        .enableAutoZoom()
                        .build();
                GmsBarcodeScanner sc = GmsBarcodeScanning.getClient(act, o);
                sc.startScan()
                        .addOnSuccessListener(b -> js("window.__codigo&&window.__codigo(" + JSONObject.quote(b.getRawValue()) + ")"))
                        .addOnCanceledListener(() -> js("window.__codigo&&window.__codigo(null)"))
                        .addOnFailureListener(e -> js("window.__codigo&&window.__codigo(null," + JSONObject.quote(String.valueOf(e.getMessage())) + ")"));
            } catch (Throwable t) {
                js("window.__codigo&&window.__codigo(null," + JSONObject.quote(t.toString()) + ")");
            }
        });
    }

    /** Lee una foto (dataURL): busca un código de barras y el texto. Devuelve window.__fotoLeida({codigo, lineas}). */
    @JavascriptInterface
    public void leerFoto(String dataUrl) {
        new Thread(() -> {
            try {
                String b64 = dataUrl.substring(dataUrl.indexOf(',') + 1);
                byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
                Bitmap bm = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                if (bm == null) { fin(null, new JSONArray()); return; }
                InputImage img = InputImage.fromBitmap(bm, 0);
                BarcodeScanner bs = BarcodeScanning.getClient(new BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E).build());
                bs.process(img).addOnCompleteListener(tb -> {
                    String codigo = null;
                    try { if (tb.isSuccessful() && tb.getResult() != null && !tb.getResult().isEmpty()) codigo = tb.getResult().get(0).getRawValue(); } catch (Throwable ignored) {}
                    final String cod = codigo;
                    TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img).addOnCompleteListener(tt -> {
                        JSONArray lineas = new JSONArray();
                        try {
                            if (tt.isSuccessful() && tt.getResult() != null)
                                for (Text.TextBlock b : tt.getResult().getTextBlocks())
                                    for (Text.Line l : b.getLines()) {
                                        Rect bx = l.getBoundingBox();
                                        JSONObject o = new JSONObject().put("t", l.getText());
                                        if (bx != null) o.put("x0", bx.left).put("y0", bx.top).put("x1", bx.right).put("y1", bx.bottom);
                                        lineas.put(o);
                                    }
                        } catch (Throwable ignored) {}
                        fin(cod, lineas);
                    });
                });
            } catch (Throwable t) {
                fin(null, new JSONArray());
            }
        }).start();
    }

    public boolean resultado(int req, int code, Intent data) { return false; }

    private void fin(String codigo, JSONArray lineas) {
        try {
            JSONObject r = new JSONObject().put("lineas", lineas);
            if (codigo != null) r.put("codigo", codigo);
            js("window.__fotoLeida&&window.__fotoLeida(" + r + ")");
        } catch (Throwable ignored) {}
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
}
