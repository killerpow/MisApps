package com.juanmi.apps;

import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;

/** Ruta comercial: hacer fotos para los pedidos y mandarlas a WhatsApp junto con el pedido escrito. */
public class Escaner {
    static final int REQ = 89;
    private final Activity act;
    private final WebView web;
    private Uri fotoUri;

    public Escaner(Activity a, WebView w) { act = a; web = w; }

    @JavascriptInterface
    public boolean fotoDisponible() { return Build.VERSION.SDK_INT >= 29; }

    @JavascriptInterface
    public boolean whatsappDisponible() { return true; }

    /** Abre la cámara. La foto llega a window.__fotoHecha(dataUrl) (o null si se cancela). */
    @JavascriptInterface
    public void foto() {
        act.runOnUiThread(() -> {
            try {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, "pedido-" + System.currentTimeMillis() + ".jpg");
                v.put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Ruta comercial");
                fotoUri = act.getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
                if (fotoUri == null) throw new Exception("sin uri");
                Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                i.putExtra(MediaStore.EXTRA_OUTPUT, fotoUri);
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                act.startActivityForResult(i, REQ);
            } catch (Throwable t) {
                borrar();
                toast("No se pudo abrir la cámara");
                js("window.__fotoHecha&&window.__fotoHecha(null)");
            }
        });
    }

    /** Lo llama MainActivity desde onActivityResult; devuelve true si era nuestro. */
    public boolean resultado(int req, int code, Intent data) {
        if (req != REQ) return false;
        final Uri u = fotoUri;
        if (code != Activity.RESULT_OK || u == null) {
            borrar();
            js("window.__fotoHecha&&window.__fotoHecha(null)");
            return true;
        }
        new Thread(() -> {
            String d = null;
            try { d = aDataUrl(u); } catch (Throwable ignored) { }
            borrar();
            js("window.__fotoHecha&&window.__fotoHecha(" + (d == null ? "null" : JSONObject.quote(d)) + ")");
        }).start();
        return true;
    }

    /** La foto ya queda guardada dentro del pedido: no se deja otra copia en la galería. */
    private void borrar() {
        Uri u = fotoUri;
        fotoUri = null;
        if (u != null) try { act.getContentResolver().delete(u, null, null); } catch (Throwable ignored) { }
    }

    /**
     * Manda a WhatsApp (normal o Business) las fotos con el pedido escrito.
     * json = {"phone":"34600...","text":"...","files":[{"name":"a.jpg","data":"data:image/jpeg;base64,..."}]}
     * Con "phone" se abre directamente ese chat.
     */
    @JavascriptInterface
    public void enviarWhatsApp(String json) {
        try {
            JSONObject o = new JSONObject(json);
            String phone = o.optString("phone", "").replaceAll("[^0-9]", "");
            String text = o.optString("text", "");
            JSONArray fs = o.optJSONArray("files");
            File dir = new File(act.getCacheDir(), "compartir");
            dir.mkdirs();
            ArrayList<Uri> uris = new ArrayList<>();
            for (int k = 0; fs != null && k < fs.length(); k++) {
                JSONObject f = fs.getJSONObject(k);
                String name = f.optString("name", "foto-" + (k + 1) + ".jpg").replaceAll("[/\\\\]", "-");
                String d = f.optString("data", "");
                int comma = d.indexOf(',');
                if (comma < 0) continue;
                byte[] bytes = Base64.decode(d.substring(comma + 1), Base64.DEFAULT);
                try (FileOutputStream out = new FileOutputStream(new File(dir, name))) { out.write(bytes); }
                uris.add(Uri.parse("content://" + act.getPackageName() + ".archivos/" + Uri.encode(name)));
            }
            for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                try {
                    Intent i;
                    if (uris.size() > 1) {
                        i = new Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*");
                        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                    } else if (uris.size() == 1) {
                        i = new Intent(Intent.ACTION_SEND).setType("image/*");
                        i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                    } else {
                        i = new Intent(Intent.ACTION_SEND).setType("text/plain");
                    }
                    if (!uris.isEmpty()) {
                        ClipData cd = ClipData.newRawUri("fotos", uris.get(0));
                        for (int k = 1; k < uris.size(); k++) cd.addItem(new ClipData.Item(uris.get(k)));
                        i.setClipData(cd);
                    }
                    if (!text.isEmpty()) i.putExtra(Intent.EXTRA_TEXT, text);
                    if (!phone.isEmpty()) i.putExtra("jid", phone + "@s.whatsapp.net");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                    i.setPackage(pkg);
                    act.startActivity(i);
                    return;
                } catch (android.content.ActivityNotFoundException ignored) { }
            }
            toast("No encuentro WhatsApp en este móvil");
        } catch (Throwable t) {
            toast("No se pudo enviar por WhatsApp");
        }
    }

    /** Foto reducida a 1600 px, girada según la cámara, como data:image/jpeg;base64 */
    private String aDataUrl(Uri u) throws Exception {
        BitmapFactory.Options b = new BitmapFactory.Options();
        b.inJustDecodeBounds = true;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, b); }
        int lado = Math.max(b.outWidth, b.outHeight), s = 1;
        if (lado <= 0) return null;
        while (lado / (s * 2) >= 1600) s *= 2;
        BitmapFactory.Options op = new BitmapFactory.Options();
        op.inSampleSize = s;
        Bitmap bm;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { bm = BitmapFactory.decodeStream(in, null, op); }
        if (bm == null) return null;
        int giro = 0;
        try (InputStream in = act.getContentResolver().openInputStream(u)) {
            int or = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            giro = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
        } catch (Throwable ignored) { }
        float k = Math.min(1f, 1600f / Math.max(bm.getWidth(), bm.getHeight()));
        if (k < 1f || giro != 0) {
            Matrix m = new Matrix();
            m.postScale(k, k);
            if (giro != 0) m.postRotate(giro);
            bm = Bitmap.createBitmap(bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bm.compress(Bitmap.CompressFormat.JPEG, 82, out);
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }

    private void toast(String m) { act.runOnUiThread(() -> Toast.makeText(act, m, Toast.LENGTH_LONG).show()); }
    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
}
