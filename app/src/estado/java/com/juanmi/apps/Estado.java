package com.juanmi.apps;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMetadataRetriever;
import android.media.MediaMuxer;
import android.media.MediaPlayer;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Mi Estado: hace un vídeo MP4 vertical (H.264 + AAC) con tus fotos y un trozo de una canción,
 * listo para subir al estado de WhatsApp. Todo se hace en el móvil, sin internet.
 */
public class Estado {
    private static final int REQ_FOTOS = 7401, REQ_MUSICA = 7402;
    private static final int W = 720, H = 1280, FPS = 30;

    private final Activity act;
    private final WebView web;
    private final List<Uri> fotos = new ArrayList<>();
    private Uri musica;
    private MediaPlayer reproductor;
    private volatile boolean cancelar = false;
    private String ultimo;      // dirección (content://) del último vídeo hecho

    public Estado(Activity a, WebView w) { act = a; web = w; }

    /* ======================= elegir fotos y música ======================= */

    /** desde: "galeria" (fotos del móvil por álbumes) o "archivos" (carpetas) */
    @JavascriptInterface
    public void elegirFotos(String desde) {
        act.runOnUiThread(() -> {
            if (!"archivos".equals(desde)) {
                // 1) el selector de fotos de Android (como la galería, con álbumes)
                try {
                    boolean hay = Build.VERSION.SDK_INT >= 33 || (Build.VERSION.SDK_INT >= 30 && android.os.ext.SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2);
                    if (hay) {
                        int max = 30; try { max = Math.min(30, MediaStore.getPickImagesMaxLimit()); } catch (Throwable ignored) { }
                        act.startActivityForResult(new Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, max), REQ_FOTOS);
                        return;
                    }
                } catch (Throwable ignored) { }
                // 2) la app de galería del móvil
                try {
                    act.startActivityForResult(Intent.createChooser(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), "Elige las fotos"), REQ_FOTOS);
                    return;
                } catch (Throwable ignored) { }
            }
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try { act.startActivityForResult(i, REQ_FOTOS); } catch (Throwable t) { evento("error", "No se ha podido abrir la galería"); }
        });
    }

    @JavascriptInterface
    public void elegirMusica() {
        act.runOnUiThread(() -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("audio/*");
            try { act.startActivityForResult(i, REQ_MUSICA); } catch (Throwable t) { evento("error", "No se ha podido abrir la música"); }
        });
    }

    /** Lo llama MainActivity */
    public boolean resultado(int req, int res, Intent data) {
        if (req == REQ_BORRAR) { evento(res == Activity.RESULT_OK ? "borrado" : "noborrado", ""); return true; }
        if (req != REQ_FOTOS && req != REQ_MUSICA) return false;
        if (res != Activity.RESULT_OK || data == null) return true;
        if (req == REQ_FOTOS) {
            List<Uri> nuevas = new ArrayList<>();
            if (data.getClipData() != null) for (int k = 0; k < data.getClipData().getItemCount(); k++) nuevas.add(data.getClipData().getItemAt(k).getUri());
            else if (data.getData() != null) nuevas.add(data.getData());
            new Thread(() -> {
                JSONArray a = new JSONArray();
                for (Uri u : nuevas) {
                    if (fotos.size() >= 30) break;
                    fotos.add(u);
                    try { a.put(new JSONObject().put("i", fotos.size() - 1).put("mini", mini(u))); } catch (Throwable ignored) { }
                }
                try { js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", "fotos").put("nuevas", a).put("total", fotos.size()) + ")"); } catch (Throwable ignored) { }
            }).start();
        } else {
            musica = data.getData();
            new Thread(() -> {
                try {
                    MediaMetadataRetriever m = new MediaMetadataRetriever();
                    m.setDataSource(act, musica);
                    long dur = 0; try { dur = Long.parseLong(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)); } catch (Throwable ignored) { }
                    String tit = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE), art = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                    String car = "";
                    byte[] pic = m.getEmbeddedPicture();
                    if (pic != null) { Bitmap b = BitmapFactory.decodeByteArray(pic, 0, pic.length); if (b != null) car = dataUrl(Bitmap.createScaledBitmap(b, 160, 160, true)); }
                    m.release();
                    if (tit == null || tit.isEmpty()) tit = nombre(musica);
                    js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", "musica").put("titulo", tit).put("artista", art == null ? "" : art).put("dur", dur).put("caratula", car) + ")");
                } catch (Throwable t) { evento("error", "No se ha podido leer esa canción"); }
            }).start();
        }
        return true;
    }

    @JavascriptInterface
    public void quitarFoto(int i) { if (i >= 0 && i < fotos.size()) fotos.remove(i); }

    @JavascriptInterface
    public void moverFoto(int i, int j) {
        if (i < 0 || j < 0 || i >= fotos.size() || j >= fotos.size()) return;
        Uri u = fotos.remove(i); fotos.add(j, u);
    }

    @JavascriptInterface
    public void vaciar() { fotos.clear(); }

    /* ======================= escuchar el trozo ======================= */

    @JavascriptInterface
    public void escuchar(int desdeMs, int durMs) {
        act.runOnUiThread(() -> {
            parar();
            if (musica == null) return;
            try {
                reproductor = MediaPlayer.create(act, musica);
                if (reproductor == null) return;
                reproductor.seekTo(desdeMs);
                reproductor.start();
                final MediaPlayer mp = reproductor;
                web.postDelayed(() -> { if (reproductor == mp) parar(); }, durMs);
            } catch (Throwable ignored) { }
        });
    }

    @JavascriptInterface
    public int posicion() { try { return reproductor != null && reproductor.isPlaying() ? reproductor.getCurrentPosition() : -1; } catch (Throwable t) { return -1; } }

    @JavascriptInterface
    public void parar() {
        act.runOnUiThread(() -> {
            try { if (reproductor != null) { reproductor.stop(); reproductor.release(); } } catch (Throwable ignored) { }
            reproductor = null;
        });
    }

    /* ======================= hacer el vídeo ======================= */

    /** cfg: {desde (ms), dur (ms), transicion: fundido|deslizar|zoom|nada, modo: relleno|entera, texto, colorTexto} */
    @JavascriptInterface
    public void crear(String cfgTxt) {
        cancelar = false;
        parar();
        new Thread(() -> {
            File tmp = new File(act.getCacheDir(), "estado.mp4");
            act.runOnUiThread(() -> act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            try {
                JSONObject cfg = new JSONObject(cfgTxt);
                if (fotos.isEmpty()) throw new Exception("Elige al menos una foto");
                long desdeUs = cfg.optLong("desde", 0) * 1000L, durUs = Math.max(3000, Math.min(90000, cfg.optLong("dur", 30000))) * 1000L;
                hacerVideo(tmp, cfg, desdeUs, durUs);
                if (cancelar) { tmp.delete(); evento("cancelado", ""); return; }
                ultimo = guardar(tmp);
                tmp.delete();
                js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", "hecho").put("uri", ultimo) + ")");
            } catch (Throwable t) {
                tmp.delete();
                evento("error", "No se ha podido hacer el vídeo: " + (t.getMessage() == null ? t.toString() : t.getMessage()));
            } finally {
                act.runOnUiThread(() -> act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON));
            }
        }).start();
    }

    @JavascriptInterface
    public void cancelar() { cancelar = true; }

    /** Vista previa: cada foto ya colocada (pequeña) para que la página la anime igual que el vídeo */
    @JavascriptInterface
    public void vistaPrevia(String modo) {
        new Thread(() -> {
            JSONArray a = new JSONArray();
            for (Uri u : new ArrayList<>(fotos)) {
                try { Bitmap[] b = preparar(u, modo, 360, 640); a.put(dataUrl(b[0])); b[0].recycle(); } catch (Throwable t) { a.put(""); }
            }
            try { js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", "previa").put("fotos", a) + ")"); } catch (Throwable ignored) { }
        }).start();
    }

    /* ======================= mis vídeos (los hechos con la app) ======================= */

    @JavascriptInterface
    public void misVideos() {
        new Thread(() -> {
            JSONArray a = new JSONArray();
            try {
                Uri col = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                String[] cs = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION};
                String sel = Build.VERSION.SDK_INT >= 29 ? MediaStore.Video.Media.RELATIVE_PATH + " LIKE ?" : MediaStore.Video.Media.DATA + " LIKE ?";
                String arg = Build.VERSION.SDK_INT >= 29 ? "%Mi Estado%" : "%/Mi Estado/%";
                try (Cursor c = act.getContentResolver().query(col, cs, sel, new String[]{arg}, MediaStore.Video.Media.DATE_ADDED + " DESC")) {
                    while (c != null && c.moveToNext()) {
                        long id = c.getLong(0);
                        Uri u = android.content.ContentUris.withAppendedId(col, id);
                        String mini = "";
                        try {
                            Bitmap b = Build.VERSION.SDK_INT >= 29 ? act.getContentResolver().loadThumbnail(u, new android.util.Size(180, 320), null)
                                    : MediaStore.Video.Thumbnails.getThumbnail(act.getContentResolver(), id, MediaStore.Video.Thumbnails.MINI_KIND, null);
                            if (b != null) mini = dataUrl(b);
                        } catch (Throwable ignored) { }
                        a.put(new JSONObject().put("uri", u.toString()).put("nombre", c.getString(1)).put("tam", c.getLong(2)).put("fecha", c.getLong(3) * 1000).put("dur", c.getLong(4)).put("mini", mini));
                    }
                }
            } catch (Throwable ignored) { }
            try { js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", "videos").put("lista", a) + ")"); } catch (Throwable ignored) { }
        }).start();
    }

    @JavascriptInterface
    public void verVideo(String uri) {
        try { act.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Throwable t) { evento("error", "No hay ninguna app para ver vídeos"); }
    }

    @JavascriptInterface
    public void elegirVideo(String uri) { ultimo = uri; }

    private static final int REQ_BORRAR = 7403;

    /** Borra un vídeo hecho con la app (si Android pide confirmación, sale su ventana) */
    @JavascriptInterface
    public void borrarVideo(String uri) {
        act.runOnUiThread(() -> {
            Uri u = Uri.parse(uri);
            try {
                int n = act.getContentResolver().delete(u, null, null);
                evento(n > 0 ? "borrado" : "error", n > 0 ? "" : "No se ha podido borrar");
            } catch (SecurityException e) {
                try {
                    if (Build.VERSION.SDK_INT >= 30) {
                        android.app.PendingIntent pi = MediaStore.createDeleteRequest(act.getContentResolver(), java.util.Collections.singletonList(u));
                        act.startIntentSenderForResult(pi.getIntentSender(), REQ_BORRAR, null, 0, 0, 0);
                    } else if (Build.VERSION.SDK_INT == 29 && e instanceof android.app.RecoverableSecurityException) {
                        act.startIntentSenderForResult(((android.app.RecoverableSecurityException) e).getUserAction().getActionIntent().getIntentSender(), REQ_BORRAR, null, 0, 0, 0);
                    } else evento("error", "Bórralo desde la galería");
                } catch (Throwable t) { evento("error", "Bórralo desde la galería"); }
            } catch (Throwable t) { evento("error", "No se ha podido borrar"); }
        });
    }

    private void hacerVideo(File salida, JSONObject cfg, long desdeUs, long durUs) throws Exception {
        MediaMuxer mux = new MediaMuxer(salida.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        // 1) audio: se codifica entero primero (cabe en memoria: 60 s de AAC son ~1 MB)
        List<byte[]> audDatos = new ArrayList<>(); List<MediaCodec.BufferInfo> audInfo = new ArrayList<>();
        MediaFormat audFmt = null;
        if (musica != null) {
            progreso("Preparando la música", 0);
            audFmt = codificarAudio(desdeUs, durUs, audDatos, audInfo);
        }
        if (cancelar) { mux.release(); return; }
        // 2) fotos preparadas a tamaño de pantalla
        String modo = cfg.optString("modo", "relleno"), trans = cfg.optString("transicion", "fundido");
        List<Bitmap[]> imgs = new ArrayList<>();
        for (int k = 0; k < fotos.size(); k++) {
            progreso("Preparando las fotos", 100.0 * k / fotos.size());
            imgs.add(preparar(fotos.get(k), modo, W, H));
            if (cancelar) { mux.release(); return; }
        }
        // 3) vídeo: cada fotograma se dibuja y se entrega al codificador con su tiempo exacto
        //    (así no se pierde ninguno y el vídeo dura lo mismo que la música)
        MediaFormat vf = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, W, H);
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
        vf.setInteger(MediaFormat.KEY_BIT_RATE, 5_000_000);
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        MediaCodec enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC);
        enc.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
        enc.start();
        int pistaV = -1, pistaA = -1; boolean empezado = false;
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo();
        int total = (int) (durUs * FPS / 1_000_000L);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        String texto = cfg.optString("texto", "").trim();
        int colorTexto = Color.WHITE; try { colorTexto = Color.parseColor(cfg.optString("colorTexto", "#ffffff")); } catch (Throwable ignored) { }
        Bitmap cuadro = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cc = new Canvas(cuadro);
        int[] px = new int[W * H];
        byte[] yRow = new byte[W];
        int f = 0; boolean finPedido = false, finSalida = false;
        try {
            while (!finSalida && !cancelar) {
                // a) meter el siguiente fotograma (o el final)
                if (!finPedido) {
                    int k = enc.dequeueInputBuffer(10000);
                    if (k >= 0) {
                        long pts = (long) f * 1_000_000L / FPS;
                        if (f >= total) { enc.queueInputBuffer(k, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM); finPedido = true; }
                        else {
                            dibujar(cc, p, imgs, f / (double) FPS, durUs / 1e6, trans, texto, colorTexto);
                            cuadro.getPixels(px, 0, W, 0, 0, W, H);
                            android.media.Image img = enc.getInputImage(k);
                            int tam = aYuv(px, img, yRow);
                            enc.queueInputBuffer(k, 0, tam, pts, 0);
                            f++;
                            if (f % 15 == 0) progreso("Haciendo el vídeo", 100.0 * f / total);
                        }
                    }
                }
                // b) sacar lo ya codificado
                while (true) {
                    int k = enc.dequeueOutputBuffer(bi, finPedido ? 10000 : 0);
                    if (k == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                    if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        pistaV = mux.addTrack(enc.getOutputFormat());
                        if (audFmt != null) pistaA = mux.addTrack(audFmt);
                        mux.start(); empezado = true;
                        if (pistaA >= 0) {
                            for (int i = 0; i < audDatos.size(); i++) { byte[] d = audDatos.get(i); mux.writeSampleData(pistaA, ByteBuffer.wrap(d), audInfo.get(i)); }
                        }
                        continue;
                    }
                    if (k < 0) continue;
                    ByteBuffer ob = enc.getOutputBuffer(k);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bi.size = 0;
                    if (bi.size > 0 && empezado && ob != null) {
                        ob.position(bi.offset); ob.limit(bi.offset + bi.size);
                        mux.writeSampleData(pistaV, ob, bi);
                    }
                    enc.releaseOutputBuffer(k, false);
                    if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { finSalida = true; break; }
                }
            }
        } finally {
            try { enc.stop(); } catch (Throwable ignored) { }
            enc.release();
            try { if (empezado) mux.stop(); } catch (Throwable ignored) { }
            mux.release();
            cuadro.recycle();
            for (Bitmap[] b : imgs) for (Bitmap x : b) if (x != null) x.recycle();
        }
    }

    /** Pasa los colores (ARGB) al formato que entiende el codificador (YUV 4:2:0), respetando cómo lo organiza cada móvil */
    private static int aYuv(int[] px, android.media.Image img, byte[] yRow) {
        android.media.Image.Plane[] pl = img.getPlanes();
        ByteBuffer yb = pl[0].getBuffer(), ub = pl[1].getBuffer(), vb = pl[2].getBuffer();
        int yRs = pl[0].getRowStride(), yPs = pl[0].getPixelStride();
        int uRs = pl[1].getRowStride(), uPs = pl[1].getPixelStride(), vRs = pl[2].getRowStride(), vPs = pl[2].getPixelStride();
        int w = img.getWidth(), h = img.getHeight();
        for (int y = 0; y < h; y++) {
            int o = y * W;
            if (yPs == 1) {
                for (int x = 0; x < w; x++) { int c = px[o + x]; int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff; yRow[x] = (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16); }
                yb.position(y * yRs); yb.put(yRow, 0, w);
            } else {
                for (int x = 0; x < w; x++) { int c = px[o + x]; int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff; yb.put(y * yRs + x * yPs, (byte) (((66 * r + 129 * g + 25 * b + 128) >> 8) + 16)); }
            }
            if ((y & 1) == 0) {
                int fy = y >> 1;
                for (int x = 0; x < w; x += 2) {
                    int c = px[o + x]; int r = (c >> 16) & 0xff, g = (c >> 8) & 0xff, b = c & 0xff;
                    int fx = x >> 1;
                    ub.put(fy * uRs + fx * uPs, (byte) (((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128));
                    vb.put(fy * vRs + fx * vPs, (byte) (((112 * r - 94 * g - 18 * b + 128) >> 8) + 128));
                }
            }
        }
        return w * h * 3 / 2;
    }

    /* --------- dibujo de cada fotograma --------- */
    /** Estilos que usa «mezcla»: cada paso entre fotos sale con uno distinto, en orden */
    private static final String[] MEZCLA = {"fundido", "deslizar", "zoom", "nada"};

    private void dibujar(Canvas c, Paint p, List<Bitmap[]> imgs, double t, double dur, String trans, String texto, int colorTexto) {
        int n = imgs.size();
        double slot = dur / n, tr = Math.min(0.9, slot * 0.35);
        int i = Math.min(n - 1, (int) (t / slot));
        double enSlot = t - i * slot;
        c.drawColor(Color.BLACK);
        boolean mezcla = "mezcla".equals(trans);
        boolean impar = (i % 2) == 1; // alterna sentido en «deslizar» y «zoom» dentro de «mezcla»
        String estilo = mezcla ? MEZCLA[i % MEZCLA.length] : trans;
        boolean enTransicion = i < n - 1 && enSlot > slot - tr && !"nada".equals(estilo);
        double a = enTransicion ? (enSlot - (slot - tr)) / tr : 0; // 0→1 durante la transición
        a = a * a * (3 - 2 * a); // suave
        if (enTransicion && "deslizar".equals(estilo)) {
            float s = (mezcla && impar) ? -1f : 1f;
            pintarFoto(c, p, imgs.get(i), enSlot / slot, 255, (float) (-s * a * W));
            pintarFoto(c, p, imgs.get(i + 1), 0, 255, (float) (s * (1 - a) * W));
        } else {
            pintarFoto(c, p, imgs.get(i), enSlot / slot, 255, 0);
            if (enTransicion && "zoom".equals(estilo)) {
                double z = (mezcla && impar) ? 0.7 + 0.3 * a : 1.35 - 0.35 * a; // dentro o fuera
                pintarFotoZ(c, p, imgs.get(i + 1), z, (int) (255 * a), 0);
            }
            else if (enTransicion) pintarFoto(c, p, imgs.get(i + 1), 0, (int) (255 * a), 0);
        }
        // fundido a negro al final y desde negro al principio
        double finN = Math.min(1, Math.min(t / 0.5, (dur - t) / 0.8));
        if (finN < 1) { p.setColor(Color.BLACK); p.setAlpha((int) (255 * (1 - Math.max(0, finN)))); c.drawRect(0, 0, W, H, p); p.setAlpha(255); }
        if (!texto.isEmpty()) {
            TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
            tp.setColor(colorTexto); tp.setTextSize(58); tp.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            tp.setShadowLayer(10, 0, 3, 0xCC000000);
            StaticLayout sl = new StaticLayout(texto, tp, W - 100, Layout.Alignment.ALIGN_CENTER, 1.05f, 0, false);
            c.save(); c.translate(50, H - 220 - sl.getHeight()); sl.draw(c); c.restore();
        }
    }

    /** b[0] = foto ya a 720x1280; progreso 0..1 dentro de su tiempo (para el zoom lento) */
    private void pintarFoto(Canvas c, Paint p, Bitmap[] b, double prog, int alfa, float dx) {
        pintarFotoZ(c, p, b, 1.0 + 0.08 * Math.max(0, Math.min(1, prog)), alfa, dx); // zoom muy suave (efecto «Ken Burns»)
    }

    private void pintarFotoZ(Canvas c, Paint p, Bitmap[] b, double z, int alfa, float dx) {
        Matrix m = new Matrix();
        m.postScale((float) z, (float) z, W / 2f, H / 2f);
        m.postTranslate(dx, 0);
        p.setAlpha(alfa);
        c.drawBitmap(b[0], m, p);
        p.setAlpha(255);
    }

    /** Foto lista para el vídeo: «relleno» la recorta para llenar la pantalla; «entera» la pone completa con un fondo difuminado */
    private Bitmap[] preparar(Uri u, String modo, int W, int H) throws Exception {
        Bitmap org = cargar(u, Math.max(W, H) + 300);
        if (org == null) throw new Exception("No se ha podido abrir una de las fotos");
        Bitmap out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        float ew = org.getWidth(), eh = org.getHeight();
        float cubre = Math.max(W / ew, H / eh), cabe = Math.min(W / ew, H / eh);
        if ("entera".equals(modo)) {
            // fondo: la misma foto muy pequeña y agrandada = difuminada, y un poco oscurecida
            Bitmap peq = Bitmap.createScaledBitmap(org, Math.max(1, (int) (ew / 24)), Math.max(1, (int) (eh / 24)), true);
            float fw = ew * cubre, fh = eh * cubre;
            c.drawBitmap(peq, null, new RectF((W - fw) / 2, (H - fh) / 2, (W + fw) / 2, (H + fh) / 2), p);
            c.drawColor(0x66000000);
            peq.recycle();
            float w = ew * cabe, h = eh * cabe;
            c.drawBitmap(org, null, new RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2), p);
        } else {
            float w = ew * cubre, h = eh * cubre;
            c.drawBitmap(org, null, new RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2), p);
        }
        org.recycle();
        return new Bitmap[]{out};
    }

    private Bitmap cargar(Uri u, int max) throws Exception {
        BitmapFactory.Options o = new BitmapFactory.Options(); o.inJustDecodeBounds = true;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { BitmapFactory.decodeStream(in, null, o); }
        int s = 1; while (o.outWidth / (s * 2) >= max || o.outHeight / (s * 2) >= max) s *= 2;
        o = new BitmapFactory.Options(); o.inSampleSize = s;
        Bitmap b;
        try (InputStream in = act.getContentResolver().openInputStream(u)) { b = BitmapFactory.decodeStream(in, null, o); }
        if (b == null) return null;
        // girar según la foto (EXIF)
        int giro = 0;
        try (InputStream in = act.getContentResolver().openInputStream(u)) {
            if (Build.VERSION.SDK_INT >= 24 && in != null) {
                int or = new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
                giro = or == ExifInterface.ORIENTATION_ROTATE_90 ? 90 : or == ExifInterface.ORIENTATION_ROTATE_180 ? 180 : or == ExifInterface.ORIENTATION_ROTATE_270 ? 270 : 0;
            }
        } catch (Throwable ignored) { }
        if (giro != 0) { Matrix m = new Matrix(); m.postRotate(giro); Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true); b.recycle(); b = r; }
        return b;
    }

    /* --------- audio: decodificar el trozo y pasarlo a AAC --------- */
    private MediaFormat codificarAudio(long desdeUs, long durUs, List<byte[]> datos, List<MediaCodec.BufferInfo> infos) throws Exception {
        MediaExtractor ex = new MediaExtractor();
        ex.setDataSource(act, musica, null);
        int pista = -1; MediaFormat fin = null;
        for (int k = 0; k < ex.getTrackCount(); k++) { MediaFormat f = ex.getTrackFormat(k); String m = f.getString(MediaFormat.KEY_MIME); if (m != null && m.startsWith("audio/")) { pista = k; fin = f; break; } }
        if (pista < 0) { ex.release(); throw new Exception("Ese archivo no tiene audio"); }
        ex.selectTrack(pista);
        ex.seekTo(desdeUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        MediaCodec dec = MediaCodec.createDecoderByType(fin.getString(MediaFormat.KEY_MIME));
        dec.configure(fin, null, null, 0);
        dec.start();
        int tasa = fin.getInteger(MediaFormat.KEY_SAMPLE_RATE), canales = fin.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
        MediaCodec enc = null;
        MediaFormat salida = null;
        long escritas = 0; // muestras por canal ya mandadas al codificador AAC
        long totalMuestras = -1;
        int canalesSal = 0;
        MediaCodec.BufferInfo bi = new MediaCodec.BufferInfo(), eo = new MediaCodec.BufferInfo();
        boolean finEntrada = false, finDec = false, finEnc = false, encFinPedido = false;
        long finUs = desdeUs + durUs;
        java.util.ArrayDeque<short[]> cola = new java.util.ArrayDeque<>();
        try {
            while (!finEnc && !cancelar) {
                // 1) dar datos al decodificador
                if (!finEntrada) {
                    int k = dec.dequeueInputBuffer(5000);
                    if (k >= 0) {
                        ByteBuffer b = dec.getInputBuffer(k);
                        int n = ex.readSampleData(b, 0);
                        if (n < 0 || ex.getSampleTime() > finUs + 500_000) { dec.queueInputBuffer(k, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); finEntrada = true; }
                        else { dec.queueInputBuffer(k, 0, n, ex.getSampleTime(), 0); ex.advance(); }
                    }
                }
                // 2) sacar PCM del decodificador
                if (!finDec) {
                    int k = dec.dequeueOutputBuffer(bi, 5000);
                    if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        MediaFormat of = dec.getOutputFormat();
                        tasa = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); canales = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    } else if (k >= 0) {
                        if (enc == null) {
                            canalesSal = Math.min(2, canales);
                            MediaFormat af = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, tasa, canalesSal);
                            af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                            af.setInteger(MediaFormat.KEY_BIT_RATE, 192_000);
                            af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 << 16);
                            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                            enc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                            enc.start();
                            totalMuestras = durUs * tasa / 1_000_000L;
                        }
                        ByteBuffer ob = dec.getOutputBuffer(k);
                        if (bi.size > 0 && ob != null) {
                            ob.position(bi.offset); ob.limit(bi.offset + bi.size);
                            short[] s = new short[bi.size / 2];
                            ob.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s);
                            // recortar lo que va antes del principio elegido
                            long ini = bi.presentationTimeUs;
                            int frames = s.length / canales;
                            int saltar = 0;
                            if (ini < desdeUs) saltar = (int) Math.min(frames, (desdeUs - ini) * tasa / 1_000_000L);
                            if (saltar < frames) {
                                short[] r = new short[(frames - saltar) * canalesSal];
                                for (int fr = saltar, o = 0; fr < frames; fr++) {
                                    if (canalesSal == 1) r[o++] = s[fr * canales];
                                    else { r[o++] = s[fr * canales]; r[o++] = s[fr * canales + (canales > 1 ? 1 : 0)]; }
                                }
                                cola.add(r);
                            }
                        }
                        dec.releaseOutputBuffer(k, false);
                        if ((bi.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) finDec = true;
                    }
                }
                if (enc == null) { if (finDec) throw new Exception("No se ha podido leer el audio"); continue; }
                // 3) dar PCM al codificador AAC (con subida y bajada de volumen)
                while (!cola.isEmpty() && !encFinPedido) {
                    int k = enc.dequeueInputBuffer(0);
                    if (k < 0) break;
                    ByteBuffer ib = enc.getInputBuffer(k);
                    ib.clear(); ib.order(ByteOrder.LITTLE_ENDIAN);
                    int capFrames = ib.remaining() / (2 * canalesSal);
                    long pts = escritas * 1_000_000L / tasa;
                    int puestos = 0;
                    while (!cola.isEmpty() && puestos < capFrames && escritas < totalMuestras) {
                        short[] r = cola.peek();
                        int disp = r.length / canalesSal;
                        int toma = (int) Math.min(Math.min(disp, capFrames - puestos), totalMuestras - escritas);
                        for (int fr = 0; fr < toma; fr++) {
                            double tt = (escritas + fr) / (double) tasa, dd = totalMuestras / (double) tasa;
                            double g = Math.min(1, Math.min(tt / 0.6, (dd - tt) / 1.8)); // entra suave y se va apagando
                            for (int ch = 0; ch < canalesSal; ch++) ib.putShort((short) (r[fr * canalesSal + ch] * Math.max(0, g)));
                        }
                        puestos += toma; escritas += toma;
                        cola.poll(); if (toma < disp) cola.addFirst(java.util.Arrays.copyOfRange(r, toma * canalesSal, r.length));
                    }
                    boolean acabado = escritas >= totalMuestras || (finDec && cola.isEmpty());
                    enc.queueInputBuffer(k, 0, puestos * 2 * canalesSal, pts, acabado ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    if (acabado) { encFinPedido = true; break; }
                }
                if (finDec && cola.isEmpty() && !encFinPedido) {
                    int k = enc.dequeueInputBuffer(5000);
                    if (k >= 0) { enc.queueInputBuffer(k, 0, 0, escritas * 1_000_000L / tasa, MediaCodec.BUFFER_FLAG_END_OF_STREAM); encFinPedido = true; }
                }
                // 4) recoger AAC
                while (true) {
                    int k = enc.dequeueOutputBuffer(eo, 0);
                    if (k == MediaCodec.INFO_TRY_AGAIN_LATER) break;
                    if (k == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { salida = enc.getOutputFormat(); continue; }
                    if (k < 0) continue;
                    ByteBuffer ob = enc.getOutputBuffer(k);
                    if ((eo.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && eo.size > 0 && ob != null) {
                        byte[] d = new byte[eo.size]; ob.position(eo.offset); ob.get(d);
                        MediaCodec.BufferInfo c = new MediaCodec.BufferInfo(); c.set(0, eo.size, eo.presentationTimeUs, eo.flags & ~MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        datos.add(d); infos.add(c);
                    }
                    enc.releaseOutputBuffer(k, false);
                    if ((eo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) { finEnc = true; break; }
                }
                if (totalMuestras > 0 && escritas % 44100 < 2048) progreso("Preparando la música", 100.0 * escritas / totalMuestras);
            }
        } finally {
            try { dec.stop(); } catch (Throwable ignored) { }
            dec.release(); ex.release();
            if (enc != null) { try { enc.stop(); } catch (Throwable ignored) { } enc.release(); }
        }
        return salida;
    }

    /* ======================= guardar, ver, compartir ======================= */

    private String guardar(File f) throws Exception {
        String nombre = "estado_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, nombre);
            v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            v.put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Mi Estado");
            v.put(MediaStore.Video.Media.IS_PENDING, 1);
            Uri u = act.getContentResolver().insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (u == null) throw new Exception("No se ha podido guardar en la galería");
            try (OutputStream o = act.getContentResolver().openOutputStream(u); InputStream in = new FileInputStream(f)) { copiar(in, o); }
            v.clear(); v.put(MediaStore.Video.Media.IS_PENDING, 0);
            act.getContentResolver().update(u, v, null, null);
            return u.toString();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "Mi Estado");
            dir.mkdirs();
            File d = new File(dir, nombre);
            try (InputStream in = new FileInputStream(f); OutputStream o = new java.io.FileOutputStream(d)) { copiar(in, o); }
            act.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(d)));
            return Uri.fromFile(d).toString();
        }
    }

    private static void copiar(InputStream in, OutputStream o) throws java.io.IOException { byte[] b = new byte[1 << 16]; int n; while ((n = in.read(b)) > 0) o.write(b, 0, n); }

    @JavascriptInterface
    public void ver() {
        if (ultimo == null) return;
        try { act.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(ultimo), "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK)); }
        catch (Throwable t) { evento("error", "No hay ninguna app para ver vídeos"); }
    }

    /** Mandar a WhatsApp (sale «Mi estado» arriba del todo en la lista de WhatsApp) */
    @JavascriptInterface
    public void whatsapp() {
        if (ultimo == null) return;
        Intent i = new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(ultimo)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        for (String pkg : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
            try { act.startActivity(new Intent(i).setPackage(pkg)); return; } catch (Throwable ignored) { }
        }
        compartir();
    }

    @JavascriptInterface
    public void compartir() {
        if (ultimo == null) return;
        Intent i = new Intent(Intent.ACTION_SEND).setType("video/mp4").putExtra(Intent.EXTRA_STREAM, Uri.parse(ultimo)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        act.startActivity(Intent.createChooser(i, "Compartir vídeo").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /* ======================= utilidades ======================= */

    private String mini(Uri u) {
        try { Bitmap b = cargar(u, 300); if (b == null) return ""; int k = Math.min(b.getWidth(), b.getHeight());
            Bitmap c = Bitmap.createScaledBitmap(Bitmap.createBitmap(b, (b.getWidth() - k) / 2, (b.getHeight() - k) / 2, k, k), 200, 200, true); b.recycle(); return dataUrl(c); }
        catch (Throwable t) { return ""; }
    }

    private static String dataUrl(Bitmap b) {
        ByteArrayOutputStream o = new ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.JPEG, 80, o);
        return "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
    }

    private String nombre(Uri u) {
        try (Cursor c = act.getContentResolver().query(u, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) { String n = c.getString(0); int k = n.lastIndexOf('.'); return k > 0 ? n.substring(0, k) : n; }
        } catch (Throwable ignored) { }
        return "Canción";
    }

    private void progreso(String que, double pct) {
        try { js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", "progreso").put("que", que).put("pct", Math.round(pct)) + ")"); } catch (Throwable ignored) { }
    }

    private void evento(String tipo, String texto) {
        try { js("window.esEvento&&esEvento(" + new JSONObject().put("tipo", tipo).put("texto", texto) + ")"); } catch (Throwable ignored) { }
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
}
