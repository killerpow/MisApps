package com.juanmi.apps;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Mis Archivos: explorador de archivos del móvil.
 * Lee y cambia archivos con java.io.File (necesita «Acceso a todos los archivos»).
 * Las tareas largas avisan a la página con window.arEvento({...}).
 */
public class Explorador {
    private final Activity act;
    private final WebView web;
    private final ExecutorService tareas = Executors.newSingleThreadExecutor();
    private final ExecutorService escaneo = Executors.newSingleThreadExecutor(); // búsquedas, grandes, repetidos, categorías
    private final ExecutorService minis = Executors.newFixedThreadPool(3);
    private volatile boolean cancelar = false;

    public Explorador(Activity a, WebView w) { act = a; web = w; }

    private static File raiz() { return Environment.getExternalStorageDirectory(); }
    private File papelera() { File p = new File(raiz(), ".Papelera"); if (!p.exists()) p.mkdirs(); return p; }

    /* ======================= permiso ======================= */

    @JavascriptInterface
    public boolean permiso() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return act.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    @JavascriptInterface
    public void pedirPermiso() {
        act.runOnUiThread(() -> {
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    try { act.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + act.getPackageName()))); }
                    catch (Throwable t) { act.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                } else if (Build.VERSION.SDK_INT >= 23) {
                    act.requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE, android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 7301);
                }
            } catch (Throwable ignored) { }
        });
    }

    /* ======================= almacenamiento ======================= */

    @JavascriptInterface
    public String raices() {
        JSONArray a = new JSONArray();
        try {
            a.put(vol("Memoria interna", raiz(), "interna"));
            if (Build.VERSION.SDK_INT >= 30) {
                StorageManager sm = (StorageManager) act.getSystemService(android.content.Context.STORAGE_SERVICE);
                for (StorageVolume v : sm.getStorageVolumes()) {
                    File d = v.getDirectory();
                    if (d == null || v.isPrimary()) continue;
                    a.put(vol(v.getDescription(act), d, v.isRemovable() ? "sd" : "otro"));
                }
            } else {
                File[] ext = act.getExternalFilesDirs(null);
                for (int i = 1; ext != null && i < ext.length; i++) {
                    if (ext[i] == null) continue;
                    String p = ext[i].getPath(); int k = p.indexOf("/Android/");
                    if (k > 0) a.put(vol("Tarjeta SD", new File(p.substring(0, k)), "sd"));
                }
            }
        } catch (Throwable ignored) { }
        return a.toString();
    }

    private JSONObject vol(String nom, File d, String tipo) throws Exception {
        StatFs s = new StatFs(d.getPath());
        return new JSONObject().put("nom", nom).put("ruta", d.getAbsolutePath()).put("tipo", tipo)
                .put("total", s.getTotalBytes()).put("libre", s.getAvailableBytes());
    }

    /* ======================= listar ======================= */

    @JavascriptInterface
    public String listar(String ruta, boolean ocultos) {
        JSONObject r = new JSONObject();
        try {
            File d = new File(ruta);
            File[] fs = d.listFiles();
            if (fs == null) return r.put("error", d.exists() ? "Android no deja ver esta carpeta" : "La carpeta no existe").toString();
            JSONArray a = new JSONArray();
            for (File f : fs) {
                if (!ocultos && f.getName().startsWith(".")) continue;
                a.put(info(f, true));
            }
            r.put("ruta", d.getAbsolutePath()).put("items", a);
        } catch (Throwable t) { try { r.put("error", "" + t.getMessage()); } catch (Throwable ignored) { } }
        return r.toString();
    }

    private static JSONObject info(File f, boolean contar) throws Exception {
        JSONObject o = new JSONObject();
        boolean dir = f.isDirectory();
        o.put("n", f.getName()).put("r", f.getAbsolutePath()).put("d", dir).put("m", f.lastModified());
        if (dir) { if (contar) { String[] h = f.list(); o.put("c", h == null ? -1 : h.length); } }
        else o.put("t", f.length());
        return o;
    }

    @JavascriptInterface
    public boolean existe(String ruta) { return new File(ruta).exists(); }

    /* ======================= miniaturas ======================= */

    /** Miniatura de foto, vídeo, música (carátula) o APK (icono). Responde con window.arMini(id, dataUrl) */
    @JavascriptInterface
    public void miniatura(String ruta, String id, int tam) {
        minis.execute(() -> {
            String url = "";
            try {
                Bitmap b = hacerMini(new File(ruta), tam <= 0 ? 160 : tam);
                if (b != null) {
                    ByteArrayOutputStream o = new ByteArrayOutputStream();
                    b.compress(Bitmap.CompressFormat.JPEG, 78, o);
                    url = "data:image/jpeg;base64," + Base64.encodeToString(o.toByteArray(), Base64.NO_WRAP);
                }
            } catch (Throwable ignored) { }
            js("window.arMini&&arMini(" + JSONObject.quote(id) + "," + JSONObject.quote(url) + ")");
        });
    }

    private Bitmap hacerMini(File f, int tam) {
        String e = ext(f.getName());
        try {
            if (Arrays.asList("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "heif").contains(e)) {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true; BitmapFactory.decodeFile(f.getPath(), o);
                int s = 1; while (o.outWidth / (s * 2) >= tam && o.outHeight / (s * 2) >= tam) s *= 2;
                o.inJustDecodeBounds = false; o.inSampleSize = s;
                Bitmap b = BitmapFactory.decodeFile(f.getPath(), o);
                return recortar(b, tam);
            }
            if (Arrays.asList("mp4", "mkv", "3gp", "webm", "mov", "avi").contains(e)) {
                MediaMetadataRetriever m = new MediaMetadataRetriever();
                try { m.setDataSource(f.getPath()); return recortar(m.getFrameAtTime(1000000), tam); } finally { try { m.release(); } catch (Throwable ignored) { } }
            }
            if (Arrays.asList("mp3", "m4a", "flac", "ogg", "opus", "wav", "aac").contains(e)) {
                MediaMetadataRetriever m = new MediaMetadataRetriever();
                try { m.setDataSource(f.getPath()); byte[] p = m.getEmbeddedPicture(); if (p != null) return recortar(BitmapFactory.decodeByteArray(p, 0, p.length), tam); } finally { try { m.release(); } catch (Throwable ignored) { } }
            }
            if (e.equals("apk")) {
                PackageManager pm = act.getPackageManager();
                PackageInfo pi = pm.getPackageArchiveInfo(f.getPath(), 0);
                if (pi != null) {
                    ApplicationInfo ai = pi.applicationInfo; ai.sourceDir = f.getPath(); ai.publicSourceDir = f.getPath();
                    return dibujar(ai.loadIcon(pm), tam);
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    private static Bitmap recortar(Bitmap b, int tam) {
        if (b == null) return null;
        int w = b.getWidth(), h = b.getHeight(), k = Math.min(w, h);
        Bitmap c = Bitmap.createBitmap(b, (w - k) / 2, (h - k) / 2, k, k);
        return Bitmap.createScaledBitmap(c, tam, tam, true);
    }

    private static Bitmap dibujar(Drawable d, int tam) {
        Bitmap b = Bitmap.createBitmap(tam, tam, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b); c.drawColor(0xFFFFFFFF);
        d.setBounds(0, 0, tam, tam); d.draw(c); return b;
    }

    /* ======================= operaciones ======================= */

    @JavascriptInterface
    public String renombrar(String ruta, String nuevo) {
        try {
            if (nuevo == null || nuevo.trim().isEmpty() || nuevo.contains("/")) return "Nombre no válido";
            File f = new File(ruta), d = new File(f.getParentFile(), nuevo.trim());
            if (d.exists()) return "Ya hay algo con ese nombre";
            return f.renameTo(d) ? "" : "No se ha podido renombrar";
        } catch (Throwable t) { return "" + t.getMessage(); }
    }

    @JavascriptInterface
    public String crearCarpeta(String dentro, String nombre) {
        try {
            if (nombre == null || nombre.trim().isEmpty() || nombre.contains("/")) return "Nombre no válido";
            File d = new File(dentro, nombre.trim());
            if (d.exists()) return "Ya existe";
            return d.mkdirs() ? "" : "No se ha podido crear";
        } catch (Throwable t) { return "" + t.getMessage(); }
    }

    @JavascriptInterface
    public void cancelar() { cancelar = true; }

    /** Copiar o mover varios a una carpeta, con progreso */
    @JavascriptInterface
    public void copiar(String rutasJson, String destino, boolean mover) {
        cancelar = false;
        tareas.execute(() -> {
            try {
                List<File> L = lista(rutasJson);
                File dest = new File(destino);
                long total = 0; for (File f : L) total += tam(f);
                long[] hecho = {0, System.currentTimeMillis()};
                int n = 0;
                for (File f : L) {
                    if (cancelar) break;
                    if (mover && dest.getCanonicalPath().startsWith(f.getCanonicalPath())) throw new IOException("No se puede mover una carpeta dentro de sí misma");
                    File d = libre(new File(dest, f.getName()));
                    if (mover && f.renameTo(d)) { hecho[0] += tam(d); n++; olvidar(f); avisarNuevos(d); progreso("Moviendo", hecho[0], total, f.getName()); continue; }
                    copiarRec(f, d, hecho, total, mover ? "Moviendo" : "Copiando");
                    if (mover && !cancelar) { borrarRec(f); olvidar(f); }
                    if (!cancelar) avisarNuevos(d);
                    n++;
                }
                fin(cancelar ? "cancelado" : "hecho", (mover ? "Movido" : "Copiado") + (n == 1 ? " 1 elemento" : " " + n + " elementos"));
            } catch (Throwable t) { fin("error", t.getMessage()); }
        });
    }

    private void copiarRec(File f, File d, long[] hecho, long total, String que) throws IOException {
        if (cancelar) return;
        if (f.isDirectory()) {
            if (!d.exists() && !d.mkdirs()) throw new IOException("No se puede crear " + d.getName());
            File[] h = f.listFiles(); if (h == null) return;
            for (File x : h) copiarRec(x, new File(d, x.getName()), hecho, total, que);
            return;
        }
        try (InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 16); OutputStream o = new BufferedOutputStream(new FileOutputStream(d), 1 << 16)) {
            byte[] b = new byte[1 << 16]; int k;
            while ((k = in.read(b)) > 0) {
                if (cancelar) break;
                o.write(b, 0, k); hecho[0] += k;
                if (System.currentTimeMillis() - hecho[1] > 300) { hecho[1] = System.currentTimeMillis(); progreso(que, hecho[0], total, f.getName()); }
            }
        }
        if (cancelar) { d.delete(); return; }
        d.setLastModified(f.lastModified());
    }

    /** Borrar: a la papelera (se puede recuperar) o del todo. Dice cuáles no se han podido borrar y por qué. */
    @JavascriptInterface
    public void borrar(String rutasJson, boolean aPapelera) {
        cancelar = false;
        tareas.execute(() -> {
            int n = 0, k = 0;
            List<String> fallos = new ArrayList<>();
            String motivo = "";
            try {
                List<File> L = lista(rutasJson);
                File pap = aPapelera ? papelera() : null;
                if (aPapelera && (pap == null || !pap.isDirectory())) throw new IOException("No se puede crear la papelera (¿falta el permiso de «todos los archivos»?)");
                for (File f : L) {
                    if (cancelar) break;
                    k++;
                    try {
                        if (!f.exists()) { n++; continue; }
                        if (aPapelera && !f.getAbsolutePath().startsWith(pap.getAbsolutePath())) {
                            String id = System.currentTimeMillis() + "_" + k;
                            File d = new File(pap, id + "__" + f.getName());
                            if (!f.renameTo(d)) {
                                copiarRec(f, d, new long[]{0, 0}, 1, "Borrando");
                                if (cancelar) break;
                                borrarRec(f);
                            }
                            try (FileOutputStream o = new FileOutputStream(new File(pap, id + ".origen"))) { o.write(f.getAbsolutePath().getBytes("UTF-8")); }
                        } else {
                            borrarRec(f);
                            if (f.exists()) borrarMediaStore(f);
                        }
                        if (f.exists()) { fallos.add(f.getName()); if (motivo.isEmpty()) motivo = f.canWrite() ? "Android no lo deja borrar" : "esa carpeta es de solo lectura"; }
                        else { n++; olvidar(f); }
                    } catch (Throwable t) { fallos.add(f.getName()); if (motivo.isEmpty()) motivo = "" + t.getMessage(); }
                    progreso("Borrando", k, L.size(), f.getName());
                }
                String txt = (aPapelera ? "A la papelera: " : "Borrado: ") + n + (n == 1 ? " elemento" : " elementos");
                if (!fallos.isEmpty()) txt += " · no se pudo con " + fallos.size() + " (" + android.text.TextUtils.join(", ", fallos.subList(0, Math.min(3, fallos.size()))) + (fallos.size() > 3 ? "…" : "") + "): " + motivo;
                fin(fallos.isEmpty() ? "hecho" : "error", txt);
            } catch (Throwable t) { fin("error", "No se ha podido borrar: " + t.getMessage()); }
        });
    }

    /** que la galería de Android deje de enseñar lo que ya no está (si no, las fotos borradas siguen saliendo) */
    private void olvidar(File f) {
        try {
            String r = f.getAbsolutePath();
            act.getContentResolver().delete(MediaStore.Files.getContentUri("external"),
                    MediaStore.Files.FileColumns.DATA + "=? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ?", new String[]{r, r + "/%"});
        } catch (Throwable ignored) { }
        try { android.media.MediaScannerConnection.scanFile(act, new String[]{f.getAbsolutePath()}, null, null); } catch (Throwable ignored) { }
    }

    /** avisar a la galería de archivos nuevos (copiados, movidos, recuperados, descomprimidos) */
    private void avisarNuevos(File f) {
        List<String> L = new ArrayList<>();
        juntar(f, L);
        if (L.isEmpty()) return;
        try { android.media.MediaScannerConnection.scanFile(act, L.toArray(new String[0]), null, null); } catch (Throwable ignored) { }
    }

    private static void juntar(File f, List<String> L) {
        if (L.size() > 3000) return;
        if (f.isDirectory()) { File[] h = f.listFiles(); if (h != null) for (File x : h) juntar(x, L); }
        else L.add(f.getAbsolutePath());
    }

    /** último intento con archivos de fotos, música o vídeo: pedírselo a la galería de Android */
    private void borrarMediaStore(File f) {
        try {
            act.getContentResolver().delete(MediaStore.Files.getContentUri("external"), MediaStore.Files.FileColumns.DATA + "=?", new String[]{f.getAbsolutePath()});
        } catch (Throwable ignored) { }
    }

    @JavascriptInterface
    public String papeleraLista() {
        JSONArray a = new JSONArray();
        try {
            File[] fs = papelera().listFiles();
            if (fs != null) for (File f : fs) {
                String n = f.getName(); int k = n.indexOf("__");
                if (k < 0 || n.endsWith(".origen")) continue;
                String id = n.substring(0, k);
                File o = new File(papelera(), id + ".origen");
                String origen = "";
                if (o.exists()) try (FileInputStream in = new FileInputStream(o)) { byte[] b = new byte[(int) o.length()]; int r = in.read(b); origen = new String(b, 0, Math.max(0, r), "UTF-8"); }
                JSONObject j = info(f, false);
                j.put("n", n.substring(k + 2)).put("origen", origen).put("borrado", parseLong(id.split("_")[0]));
                if (f.isDirectory()) j.put("t", tam(f));
                a.put(j);
            }
        } catch (Throwable ignored) { }
        return a.toString();
    }

    @JavascriptInterface
    public void papeleraRestaurar(String rutasJson) {
        tareas.execute(() -> {
            int n = 0;
            try {
                for (File f : lista(rutasJson)) {
                    String nm = f.getName(); int k = nm.indexOf("__"); if (k < 0) continue;
                    String id = nm.substring(0, k);
                    File o = new File(papelera(), id + ".origen");
                    String origen = null;
                    if (o.exists()) try (FileInputStream in = new FileInputStream(o)) { byte[] b = new byte[(int) o.length()]; int r = in.read(b); origen = new String(b, 0, Math.max(0, r), "UTF-8"); }
                    File d = libre(origen != null && !origen.isEmpty() ? new File(origen) : new File(new File(raiz(), "Download"), nm.substring(k + 2)));
                    if (d.getParentFile() != null) d.getParentFile().mkdirs();
                    if (f.renameTo(d)) { o.delete(); n++; avisarNuevos(d); }
                }
                fin("hecho", "Recuperado: " + n + (n == 1 ? " elemento" : " elementos"));
            } catch (Throwable t) { fin("error", t.getMessage()); }
        });
    }

    @JavascriptInterface
    public void papeleraVaciar() {
        tareas.execute(() -> {
            try { File[] fs = papelera().listFiles(); if (fs != null) for (File f : fs) borrarRec(f); fin("hecho", "Papelera vaciada"); }
            catch (Throwable t) { fin("error", t.getMessage()); }
        });
    }

    private static long parseLong(String s) { try { return Long.parseLong(s); } catch (Throwable t) { return 0; } }

    private void borrarRec(File f) {
        if (f.isDirectory()) { File[] h = f.listFiles(); if (h != null) for (File x : h) borrarRec(x); }
        f.delete();
    }

    /* ======================= ZIP ======================= */

    @JavascriptInterface
    public void comprimir(String rutasJson, String zipRuta) {
        cancelar = false;
        tareas.execute(() -> {
            File z = libre(new File(zipRuta));
            try {
                List<File> L = lista(rutasJson);
                long total = 0; for (File f : L) total += tam(f);
                long[] hecho = {0, System.currentTimeMillis()};
                try (ZipOutputStream zo = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(z), 1 << 16))) {
                    for (File f : L) zipRec(zo, f, f.getName(), hecho, total);
                }
                if (cancelar) { z.delete(); fin("cancelado", "Cancelado"); } else fin("hecho", "Creado " + z.getName());
            } catch (Throwable t) { z.delete(); fin("error", t.getMessage()); }
        });
    }

    private void zipRec(ZipOutputStream zo, File f, String nombre, long[] hecho, long total) throws IOException {
        if (cancelar) return;
        if (f.isDirectory()) {
            zo.putNextEntry(new ZipEntry(nombre + "/")); zo.closeEntry();
            File[] h = f.listFiles(); if (h != null) for (File x : h) zipRec(zo, x, nombre + "/" + x.getName(), hecho, total);
            return;
        }
        ZipEntry e = new ZipEntry(nombre); e.setTime(f.lastModified()); zo.putNextEntry(e);
        try (InputStream in = new BufferedInputStream(new FileInputStream(f), 1 << 16)) {
            byte[] b = new byte[1 << 16]; int k;
            while ((k = in.read(b)) > 0 && !cancelar) {
                zo.write(b, 0, k); hecho[0] += k;
                if (System.currentTimeMillis() - hecho[1] > 300) { hecho[1] = System.currentTimeMillis(); progreso("Comprimiendo", hecho[0], total, f.getName()); }
            }
        }
        zo.closeEntry();
    }

    @JavascriptInterface
    public void descomprimir(String zipRuta, String destino) {
        cancelar = false;
        tareas.execute(() -> {
            try {
                File z = new File(zipRuta);
                File dest = libre(new File(destino));
                dest.mkdirs();
                String base = dest.getCanonicalPath() + File.separator;
                long total = z.length(), leido = 0, t0 = System.currentTimeMillis();
                int n = 0;
                try (ZipInputStream zi = new ZipInputStream(new BufferedInputStream(new FileInputStream(z), 1 << 16))) {
                    ZipEntry e; byte[] b = new byte[1 << 16];
                    while ((e = zi.getNextEntry()) != null && !cancelar) {
                        File f = new File(dest, e.getName());
                        if (!f.getCanonicalPath().startsWith(base)) continue; // nombres peligrosos («../»)
                        if (e.isDirectory()) { f.mkdirs(); continue; }
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(f), 1 << 16)) {
                            int k; while ((k = zi.read(b)) > 0) { o.write(b, 0, k); leido += k; }
                        }
                        if (e.getTime() > 0) f.setLastModified(e.getTime());
                        n++;
                        if (System.currentTimeMillis() - t0 > 300) { t0 = System.currentTimeMillis(); progreso("Descomprimiendo", Math.min(leido, total), Math.max(total, leido), f.getName()); }
                    }
                }
                if (!cancelar) avisarNuevos(dest);
                fin(cancelar ? "cancelado" : "hecho", "Descomprimidos " + n + " archivos en " + dest.getName());
            } catch (Throwable t) { fin("error", "No se ha podido descomprimir: " + t.getMessage()); }
        });
    }

    /* ======================= abrir / compartir ======================= */

    private static String mime(String nombre) {
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext(nombre));
        return m == null ? "*/*" : m;
    }

    @JavascriptInterface
    public String abrir(String ruta) {
        try {
            File f = new File(ruta);
            Uri u = ExploradorProvider.uriDe(act, f);
            String m = mime(f.getName());
            if (ext(f.getName()).equals("apk")) m = "application/vnd.android.package-archive";
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(u, m).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(Intent.createChooser(i, "Abrir con").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "";
        } catch (Throwable t) { return "No hay ninguna app para abrir esto"; }
    }

    @JavascriptInterface
    public String compartir(String rutasJson) {
        try {
            List<File> L = lista(rutasJson);
            ArrayList<Uri> us = new ArrayList<>();
            String tipo = null;
            for (File f : L) {
                if (f.isDirectory()) continue;
                us.add(ExploradorProvider.uriDe(act, f));
                String m = mime(f.getName());
                tipo = tipo == null ? m : (tipo.equals(m) ? tipo : (tipo.split("/")[0].equals(m.split("/")[0]) ? m.split("/")[0] + "/*" : "*/*"));
            }
            if (us.isEmpty()) return "Las carpetas no se pueden compartir: comprímelas primero";
            Intent i;
            if (us.size() == 1) i = new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, us.get(0));
            else i = new Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, us);
            i.setType(tipo == null ? "*/*" : tipo).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            act.startActivity(Intent.createChooser(i, "Compartir").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            return "";
        } catch (Throwable t) { return "No se ha podido compartir"; }
    }

    /* ======================= categorías (MediaStore) ======================= */

    /** tipo: fotos, videos, musica, documentos, apks, recientes, descargas, whatsapp */
    @JavascriptInterface
    public void categoria(String tipo, String id) {
        escaneo.execute(() -> {
            JSONArray a = new JSONArray();
            try {
                if ("descargas".equals(tipo)) { listarPlano(new File(raiz(), "Download"), a, 3000); }
                else if ("whatsapp".equals(tipo)) {
                    File w = new File(raiz(), "Android/media/com.whatsapp/WhatsApp/Media");
                    if (!w.exists()) w = new File(raiz(), "WhatsApp/Media");
                    recorrer(w, a, 4000, null);
                } else {
                    Uri u = MediaStore.Files.getContentUri("external");
                    String sel; String[] args = null;
                    switch (tipo) {
                        case "fotos": sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE; break;
                        case "videos": sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO; break;
                        case "musica": sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO; break;
                        case "apks": sel = MediaStore.Files.FileColumns.DATA + " LIKE ?"; args = new String[]{"%.apk"}; break;
                        case "documentos":
                            sel = "(" + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR "
                                    + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR "
                                    + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR "
                                    + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ?)";
                            args = new String[]{"%.pdf", "%.doc", "%.docx", "%.xls", "%.xlsx", "%.ppt", "%.pptx", "%.txt", "%.odt", "%.epub", "%.csv"}; break;
                        case "comprimidos": sel = "(" + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ? OR " + MediaStore.Files.FileColumns.DATA + " LIKE ?)"; args = new String[]{"%.zip", "%.rar", "%.7z"}; break;
                        default: sel = MediaStore.Files.FileColumns.MEDIA_TYPE + "!=" + MediaStore.Files.FileColumns.MEDIA_TYPE_NONE + " OR " + MediaStore.Files.FileColumns.DATA + " LIKE ?"; args = new String[]{"%.pdf"};
                    }
                    ContentResolver cr = act.getContentResolver();
                    String[] col = {MediaStore.Files.FileColumns.DATA, MediaStore.Files.FileColumns.SIZE, MediaStore.Files.FileColumns.DATE_MODIFIED};
                    int max = "recientes".equals(tipo) ? 300 : 5000;
                    try (Cursor c = cr.query(u, col, sel, args, MediaStore.Files.FileColumns.DATE_MODIFIED + " DESC")) {
                        while (c != null && c.moveToNext() && a.length() < max) {
                            String p = c.getString(0); if (p == null) continue;
                            File f = new File(p); if (!f.exists() || f.isDirectory() || p.contains("/.Papelera/")) continue;
                            a.put(new JSONObject().put("n", f.getName()).put("r", p).put("d", false).put("t", c.getLong(1)).put("m", c.getLong(2) * 1000));
                        }
                    }
                }
            } catch (Throwable ignored) { }
            JSONObject o = new JSONObject();
            try { o.put("tipo", "categoria").put("id", id).put("items", a); } catch (Throwable ignored) { }
            js("window.arEvento&&arEvento(" + o + ")");
        });
    }

    /** Cuántos archivos y cuánto ocupan por tipo (para la portada) */
    @JavascriptInterface
    public void resumen() {
        escaneo.execute(() -> {
            JSONObject o = new JSONObject();
            try {
                ContentResolver cr = act.getContentResolver();
                Uri u = MediaStore.Files.getContentUri("external");
                String[] col = {"COUNT(*)", "SUM(" + MediaStore.Files.FileColumns.SIZE + ")"};
                Map<String, String> sel = new HashMap<>();
                sel.put("fotos", MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE);
                sel.put("videos", MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO);
                sel.put("musica", MediaStore.Files.FileColumns.MEDIA_TYPE + "=" + MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO);
                for (Map.Entry<String, String> e : sel.entrySet()) {
                    long n = 0, t = 0;
                    try (Cursor c = cr.query(u, new String[]{MediaStore.Files.FileColumns.SIZE}, e.getValue(), null, null)) {
                        while (c != null && c.moveToNext()) { n++; t += c.getLong(0); }
                    } catch (Throwable ignored) { }
                    o.put(e.getKey(), new JSONObject().put("n", n).put("t", t));
                }
            } catch (Throwable ignored) { }
            try { o.put("tipo", "resumen"); } catch (Throwable ignored) { }
            js("window.arEvento&&arEvento(" + o + ")");
        });
    }

    private static void listarPlano(File d, JSONArray a, int max) throws Exception {
        File[] fs = d.listFiles(); if (fs == null) return;
        for (File f : fs) { if (a.length() >= max) return; if (!f.getName().startsWith(".")) a.put(info(f, true)); }
    }

    private void recorrer(File d, JSONArray a, int max, long[] minimo) throws Exception {
        File[] fs = d.listFiles(); if (fs == null) return;
        for (File f : fs) {
            if (cancelar || a.length() >= max) return;
            if (f.getName().equals(".Papelera")) continue;
            if (f.isDirectory()) { if (!f.getAbsolutePath().endsWith("/Android/data") && !f.getAbsolutePath().endsWith("/Android/obb")) recorrer(f, a, max, minimo); }
            else if (minimo == null || f.length() >= minimo[0]) a.put(info(f, false));
        }
    }

    /* ======================= buscar, grandes, duplicados ======================= */

    @JavascriptInterface
    public void buscar(String dentro, String texto, String id) {
        cancelar = false;
        escaneo.execute(() -> {
            JSONArray a = new JSONArray();
            String q = quitarTildes(texto.toLowerCase().trim());
            try { if (!q.isEmpty()) buscarRec(new File(dentro), q, a, 0); } catch (Throwable ignored) { }
            JSONObject o = new JSONObject();
            try { o.put("tipo", "busqueda").put("id", id).put("items", a); } catch (Throwable ignored) { }
            js("window.arEvento&&arEvento(" + o + ")");
        });
    }

    private void buscarRec(File d, String q, JSONArray a, int nivel) throws Exception {
        File[] fs = d.listFiles(); if (fs == null || nivel > 30) return;
        for (File f : fs) {
            if (cancelar || a.length() >= 500) return;
            if (f.getName().equals(".Papelera")) continue;
            if (quitarTildes(f.getName().toLowerCase()).contains(q)) a.put(info(f, f.isDirectory()));
            if (f.isDirectory()) buscarRec(f, q, a, nivel + 1);
        }
    }

    private static String quitarTildes(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    /** Archivos de más de X MB, de mayor a menor */
    @JavascriptInterface
    public void grandes(int mb) {
        cancelar = false;
        escaneo.execute(() -> {
            JSONArray a = new JSONArray();
            try { recorrer(raiz(), a, 20000, new long[]{Math.max(1, mb) * 1024L * 1024L}); } catch (Throwable ignored) { }
            List<JSONObject> L = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) L.add(a.optJSONObject(i));
            java.util.Collections.sort(L, (x, y) -> Long.compare(y.optLong("t"), x.optLong("t")));
            JSONArray b = new JSONArray(); for (int i = 0; i < Math.min(300, L.size()); i++) b.put(L.get(i));
            JSONObject o = new JSONObject();
            try { o.put("tipo", "grandes").put("items", b); } catch (Throwable ignored) { }
            js("window.arEvento&&arEvento(" + o + ")");
        });
    }

    /** Archivos repetidos (mismo tamaño y mismo contenido), de más de 100 KB */
    @JavascriptInterface
    public void duplicados() {
        cancelar = false;
        escaneo.execute(() -> {
            JSONArray grupos = new JSONArray();
            try {
                JSONArray a = new JSONArray();
                recorrer(raiz(), a, 60000, new long[]{100 * 1024L});
                Map<Long, List<String>> porTam = new HashMap<>();
                for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); { List<String> g = porTam.get(o.optLong("t")); if (g == null) { g = new ArrayList<>(); porTam.put(o.optLong("t"), g); } g.add(o.optString("r")); } }
                int hechos = 0, total = porTam.size();
                for (Map.Entry<Long, List<String>> e : porTam.entrySet()) {
                    if (cancelar) break;
                    hechos++;
                    if (e.getValue().size() < 2) continue;
                    Map<String, List<String>> porHuella = new HashMap<>();
                    for (String r : e.getValue()) { String h = huella(new File(r)); if (h != null) { List<String> g = porHuella.get(h); if (g == null) { g = new ArrayList<>(); porHuella.put(h, g); } g.add(r); } }
                    for (List<String> g : porHuella.values()) if (g.size() > 1) {
                        JSONArray ga = new JSONArray(); for (String r : g) ga.put(info(new File(r), false));
                        grupos.put(new JSONObject().put("t", e.getKey()).put("items", ga));
                    }
                    if (hechos % 50 == 0) progreso("Buscando repetidos", hechos, total, "");
                }
            } catch (Throwable ignored) { }
            JSONObject o = new JSONObject();
            try { o.put("tipo", "duplicados").put("grupos", grupos); } catch (Throwable ignored) { }
            js("window.arEvento&&arEvento(" + o + ")");
        });
    }

    /** huella rápida: tamaño + primeros y últimos 64 KB */
    private static String huella(File f) {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "r")) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] b = new byte[65536]; int k = r.read(b); if (k > 0) md.update(b, 0, k);
            if (f.length() > 131072) { r.seek(f.length() - 65536); k = r.read(b); if (k > 0) md.update(b, 0, k); }
            StringBuilder s = new StringBuilder(); for (byte x : md.digest()) s.append(String.format("%02x", x));
            return s.toString();
        } catch (Throwable t) { return null; }
    }

    /** Tamaño de una carpeta (en segundo plano) */
    @JavascriptInterface
    public void tamCarpeta(String ruta, String id) {
        new Thread(() -> {
            long[] t = {0, 0, 0};
            contar(new File(ruta), t);
            js("window.arTam&&arTam(" + JSONObject.quote(id) + "," + t[0] + "," + t[1] + "," + t[2] + ")");
        }).start();
    }

    private static void contar(File f, long[] t) {
        if (f.isDirectory()) { t[2]++; File[] h = f.listFiles(); if (h != null) for (File x : h) contar(x, t); }
        else { t[0] += f.length(); t[1]++; }
    }

    /* ======================= utilidades ======================= */

    private static long tam(File f) {
        if (!f.isDirectory()) return f.length();
        long s = 0; File[] h = f.listFiles(); if (h != null) for (File x : h) s += tam(x); return s;
    }

    private static List<File> lista(String json) throws Exception {
        JSONArray a = new JSONArray(json); List<File> L = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) L.add(new File(a.getString(i)));
        return L;
    }

    /** Si ya existe, «nombre (1).ext», «nombre (2).ext»… */
    private static File libre(File f) {
        if (!f.exists()) return f;
        String n = f.getName(), base = n, ex = "";
        int k = n.lastIndexOf('.');
        if (k > 0 && !f.isDirectory()) { base = n.substring(0, k); ex = n.substring(k); }
        for (int i = 1; i < 1000; i++) { File g = new File(f.getParentFile(), base + " (" + i + ")" + ex); if (!g.exists()) return g; }
        return new File(f.getParentFile(), base + " " + System.currentTimeMillis() + ex);
    }

    private static String ext(String n) { int k = n.lastIndexOf('.'); return k < 0 ? "" : n.substring(k + 1).toLowerCase(); }

    private void progreso(String que, long hecho, long total, String nombre) {
        try {
            JSONObject o = new JSONObject().put("tipo", "progreso").put("que", que).put("hecho", hecho).put("total", total).put("nombre", nombre);
            js("window.arEvento&&arEvento(" + o + ")");
        } catch (Throwable ignored) { }
    }

    private void fin(String estado, String texto) {
        try {
            JSONObject o = new JSONObject().put("tipo", "fin").put("estado", estado).put("texto", texto == null ? "" : texto);
            js("window.arEvento&&arEvento(" + o + ")");
        } catch (Throwable ignored) { }
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
}
