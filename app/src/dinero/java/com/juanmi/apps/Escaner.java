package com.juanmi.apps;

import android.app.Activity;
import android.content.Intent;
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

import java.io.ByteArrayOutputStream;
import java.io.InputStream;

/** Mi Dinero: escanea un ticket con el escáner de Google y lee su texto en el móvil (sin internet). */
public class Escaner {
    static final int REQ = 89, REQ_PDF = 90;
    private final Activity act;
    private final WebView web;

    public Escaner(Activity a, WebView w) { act = a; web = w; }

    @JavascriptInterface
    public boolean disponible() { return true; }

    @JavascriptInterface
    public void escanearTicket() {
        act.runOnUiThread(() -> {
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
        });
    }

    /** Elegir un ticket descargado en PDF. */
    @JavascriptInterface
    public void leerPdf() {
        act.runOnUiThread(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf");
                act.startActivityForResult(i, REQ_PDF);
            } catch (Throwable t) {
                try {
                    Intent i = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf");
                    act.startActivityForResult(Intent.createChooser(i, "Elegir ticket en PDF"), REQ_PDF);
                } catch (Throwable t2) { error("no hay explorador de archivos"); }
            }
        });
    }

    /** Dibuja las páginas del PDF (hasta 3, una debajo de otra) en una imagen blanca para leerla. */
    private Bitmap pdfAImagen(Uri u) throws Exception {
        try (android.os.ParcelFileDescriptor fd = act.getContentResolver().openFileDescriptor(u, "r");
             android.graphics.pdf.PdfRenderer r = new android.graphics.pdf.PdfRenderer(fd)) {
            int n = Math.min(3, r.getPageCount()), ancho = 1240;
            if (n == 0) throw new Exception("el PDF está vacío");
            Bitmap[] ps = new Bitmap[n];
            int alto = 0;
            for (int i = 0; i < n; i++) {
                android.graphics.pdf.PdfRenderer.Page pg = r.openPage(i);
                float k = (float) ancho / pg.getWidth();
                int h = Math.min(Math.round(pg.getHeight() * k), 7000);
                Bitmap b = Bitmap.createBitmap(ancho, h, Bitmap.Config.ARGB_8888);
                b.eraseColor(android.graphics.Color.WHITE);
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.setScale(k, k);
                pg.render(b, null, m, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                pg.close();
                ps[i] = b;
                alto += h;
                if (alto > 9000) { n = i + 1; break; }
            }
            Bitmap todo = Bitmap.createBitmap(ancho, alto, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(todo);
            c.drawColor(android.graphics.Color.WHITE);
            int y = 0;
            for (int i = 0; i < n; i++) { c.drawBitmap(ps[i], 0, y, null); y += ps[i].getHeight(); ps[i].recycle(); }
            return todo;
        }
    }

    /** Ticket (foto o PDF) que te han mandado con «Compartir» → se lee igual que uno escaneado */
    @JavascriptInterface
    public boolean leerCompartido() {
        Uri u;
        synchronized (MainActivity.compartidos) {
            if (MainActivity.compartidos.isEmpty()) return false;
            u = MainActivity.compartidos.get(0);
            MainActivity.compartidos.clear();
        }
        String tipo = act.getContentResolver().getType(u);
        boolean pdf = (tipo != null && tipo.contains("pdf")) || String.valueOf(u.getLastPathSegment()).toLowerCase().endsWith(".pdf");
        js("window.__ticketLeyendo&&window.__ticketLeyendo()");
        new Thread(() -> {
            try { leer(pdf ? pdfAImagen(u) : cargar(u, 2000)); }
            catch (SecurityException e) { error("ese archivo está protegido"); }
            catch (Throwable t) { error("no se pudo abrir el archivo (" + t.getMessage() + ")"); }
        }).start();
        return true;
    }

    /** Lo llama MainActivity desde onActivityResult; devuelve true si era nuestro. */
    public boolean resultado(int req, int code, Intent data) {
        if (req == REQ_PDF) {
            if (code != Activity.RESULT_OK || data == null || data.getData() == null) { js("window.__ticket&&window.__ticket(null)"); return true; }
            js("window.__ticketLeyendo&&window.__ticketLeyendo()");
            Uri u = data.getData();
            new Thread(() -> {
                try { leer(pdfAImagen(u)); }
                catch (SecurityException e) { error("ese PDF está protegido"); }
                catch (Throwable t) { error("no se pudo abrir el PDF (" + t.getMessage() + ")"); }
            }).start();
            return true;
        }
        if (req != REQ) return false;
        if (code != Activity.RESULT_OK || data == null) { js("window.__ticket&&window.__ticket(null)"); return true; }
        js("window.__ticketLeyendo&&window.__ticketLeyendo()");
        new Thread(() -> {
            try {
                GmsDocumentScanningResult r = GmsDocumentScanningResult.fromActivityResultIntent(data);
                if (r == null || r.getPages() == null || r.getPages().isEmpty()) { js("window.__ticket&&window.__ticket(null)"); return; }
                leer(cargar(r.getPages().get(0).getImageUri(), 2000));
            } catch (Throwable t) { error(t.toString()); }
        }).start();
        return true;
    }

    private void leer(Bitmap bm) throws Exception {
        InputImage img = InputImage.fromBitmap(bm, 0);
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).process(img)
                .addOnSuccessListener(t -> new Thread(() -> {
                    try {
                        JSONArray lineas = new JSONArray();
                        for (Text.TextBlock b : t.getTextBlocks())
                            for (Text.Line l : b.getLines()) {
                                Rect bx = l.getBoundingBox();
                                JSONObject o = new JSONObject().put("t", l.getText());
                                if (bx != null) o.put("x0", bx.left).put("y0", bx.top).put("x1", bx.right).put("y1", bx.bottom);
                                lineas.put(o);
                            }
                        Bitmap peq = bm.getHeight() > bm.getWidth() * 2
                                ? escalar(bm, Math.max(1100, Math.round(1100f * bm.getHeight() / bm.getWidth() / 2)))
                                : escalar(bm, 1100);
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        peq.compress(Bitmap.CompressFormat.JPEG, 62, out);
                        JSONObject res = new JSONObject()
                                .put("img", "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                                .put("lineas", lineas).put("w", bm.getWidth()).put("h", bm.getHeight());
                        js("window.__ticket&&window.__ticket(" + res.toString() + ")");
                    } catch (Throwable e) { error(e.toString()); }
                }).start())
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
        return escalar(bm, max);
    }

    private static Bitmap escalar(Bitmap bm, int max) {
        float k = Math.min(1f, (float) max / Math.max(bm.getWidth(), bm.getHeight()));
        return k < 1f ? Bitmap.createScaledBitmap(bm, Math.round(bm.getWidth() * k), Math.round(bm.getHeight() * k), true) : bm;
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
    private void error(String m) { js("window.__ticketError&&window.__ticketError(" + JSONObject.quote(m) + ")"); }
}
