package com.juanmi.apps;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mi CD: habla con un lector de CD por USB (OTG) con comandos SCSI/MMC por «bulk-only»,
 * lee la tabla de pistas, busca el disco en MusicBrainz y pasa las pistas a FLAC o MP3.
 * No necesita root.
 */
public class Cd {
    private static final String PERMISO = "com.juanmi.apps.CD_USB_PERMISO";
    private static final int SECTOR = 2352;
    private static final String UA = "MiCD/1.0 (app personal; https://github.com/killerpow/MisApps)";

    private final Activity act;
    private final WebView web;
    private final UsbManager usb;
    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private UsbDevice dev;
    private UsbDeviceConnection con;
    private UsbInterface itf;
    private UsbEndpoint epIn, epOut;
    private int etiqueta = 1;
    private volatile boolean cancelar = false;
    private String unidad = "";
    private PowerManager.WakeLock wl;

    public Cd(Activity a, WebView w) {
        act = a; web = w;
        usb = (UsbManager) a.getSystemService(Context.USB_SERVICE);
    }

    /* ======================= JavaScript ======================= */

    /** {"hay":true,"nombre":"…","permiso":true,"conectado":false} */
    @JavascriptInterface
    public String dispositivo() {
        JSONObject o = new JSONObject();
        try {
            UsbDevice d = buscarLector();
            o.put("hay", d != null);
            if (d != null) {
                o.put("nombre", nombreDe(d));
                o.put("permiso", usb.hasPermission(d));
            }
            o.put("conectado", con != null);
            o.put("unidad", unidad);
        } catch (Throwable ignored) { }
        return o.toString();
    }

    @JavascriptInterface
    public void conectar() {
        UsbDevice d = buscarLector();
        if (d == null) { evento("error", "No veo ningún lector de CD. Conéctalo con el cable OTG (y, si hace falta, un hub con corriente)."); return; }
        if (usb.hasPermission(d)) { hilo.execute(() -> abrir(d)); return; }
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                try { act.unregisterReceiver(this); } catch (Throwable ignored) { }
                boolean ok = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) || usb.hasPermission(d);
                if (ok) hilo.execute(() -> abrir(d));
                else evento("error", "Sin permiso para usar el lector. Vuelve a pulsar «Conectar» y acepta.");
            }
        };
        IntentFilter f = new IntentFilter(PERMISO);
        if (Build.VERSION.SDK_INT >= 33) act.registerReceiver(r, f, Context.RECEIVER_EXPORTED);
        else act.registerReceiver(r, f);
        int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
        PendingIntent pi = PendingIntent.getBroadcast(act, 0, new Intent(PERMISO).setPackage(act.getPackageName()), flags);
        usb.requestPermission(d, pi);
    }

    @JavascriptInterface
    public void leerDisco() { hilo.execute(this::leerToc); }

    @JavascriptInterface
    public void buscar(String discid, String toc) {
        new Thread(() -> {
            try {
                String r = http("https://musicbrainz.org/ws/2/discid/" + discid + "?inc=artist-credits+recordings&fmt=json");
                if (r == null || !r.contains("\"releases\"") || r.contains("\"releases\":[]"))
                    r = http("https://musicbrainz.org/ws/2/discid/-?toc=" + toc + "&inc=artist-credits+recordings&cdstubs=no&fmt=json");
                JSONObject o = new JSONObject();
                o.put("tipo", "info");
                o.put("datos", r == null ? JSONObject.NULL : new JSONObject(r));
                js("window.cdEvento&&cdEvento(" + o + ")");
            } catch (Throwable t) { evento("info", ""); }
        }).start();
    }

    /** cfg: {formato:'flac'|'mp3', kbps, calidad, album, artista, anio, portada (url), seguro, pistas:[{n,titulo,artista}]} */
    @JavascriptInterface
    public void extraer(String cfg) { cancelar = false; hilo.execute(() -> extraerTodo(cfg)); }

    @JavascriptInterface
    public void cancelar() { cancelar = true; }

    @JavascriptInterface
    public void expulsar() {
        hilo.execute(() -> {
            try { if (con == null) throw new IOException("El lector no está conectado"); scsi(new byte[]{0x1B, 0, 0, 0, 0x02, 0}, 0, true, 15000); evento("expulsado", ""); }
            catch (Throwable t) { evento("error", "No se ha podido expulsar: " + t.getMessage()); }
        });
    }

    @JavascriptInterface
    public void abrir(String uri) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), "audio/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            act.startActivity(i);
        } catch (Throwable t) { evento("error", "No hay ninguna app para reproducir esto"); }
    }

    /* ======================= USB ======================= */

    private UsbDevice buscarLector() {
        try {
            for (UsbDevice d : usb.getDeviceList().values())
                for (int i = 0; i < d.getInterfaceCount(); i++) {
                    UsbInterface f = d.getInterface(i);
                    if (f.getInterfaceClass() == UsbConstants.USB_CLASS_MASS_STORAGE && f.getInterfaceProtocol() == 0x50) return d;
                }
        } catch (Throwable ignored) { }
        return null;
    }

    private static String nombreDe(UsbDevice d) {
        String n = null;
        try { if (Build.VERSION.SDK_INT >= 21) n = ((d.getManufacturerName() == null ? "" : d.getManufacturerName() + " ") + (d.getProductName() == null ? "" : d.getProductName())).trim(); } catch (Throwable ignored) { }
        return n == null || n.isEmpty() ? "Lector USB" : n;
    }

    private void abrir(UsbDevice d) {
        try {
            cerrarUsb();
            dev = d;
            for (int i = 0; i < d.getInterfaceCount() && itf == null; i++) {
                UsbInterface f = d.getInterface(i);
                if (f.getInterfaceClass() == UsbConstants.USB_CLASS_MASS_STORAGE && f.getInterfaceProtocol() == 0x50) itf = f;
            }
            if (itf == null) throw new IOException("No es un lector compatible");
            for (int i = 0; i < itf.getEndpointCount(); i++) {
                UsbEndpoint e = itf.getEndpoint(i);
                if (e.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (e.getDirection() == UsbConstants.USB_DIR_IN) epIn = e; else epOut = e;
            }
            if (epIn == null || epOut == null) throw new IOException("El lector no tiene los canales esperados");
            con = usb.openDevice(d);
            if (con == null) throw new IOException("Android no deja abrir el lector");
            if (!con.claimInterface(itf, true)) throw new IOException("Otra app está usando el lector");
            // ¿qué lector es?
            unidad = nombreDe(d);
            try {
                byte[] q = scsi(new byte[]{0x12, 0, 0, 0, 36, 0}, 36, true, 5000);
                if (q != null && q.length >= 32) {
                    String v = new String(q, 8, 8, "US-ASCII").trim(), m = new String(q, 16, 16, "US-ASCII").trim();
                    int tipo = q[0] & 0x1F;
                    if (!m.isEmpty()) unidad = (v + " " + m).trim();
                    if (tipo != 5) { evento("error", "Lo conectado no parece un lector de CD/DVD (" + unidad + ")."); }
                }
            } catch (Throwable ignored) { }
            evento("conectado", unidad);
        } catch (Throwable t) {
            cerrarUsb();
            evento("error", "No se ha podido conectar: " + t.getMessage());
        }
    }

    private void cerrarUsb() {
        try { if (con != null) { if (itf != null) con.releaseInterface(itf); con.close(); } } catch (Throwable ignored) { }
        con = null; itf = null; epIn = epOut = null;
    }

    /** Envía un comando SCSI (CDB) y devuelve los datos recibidos (o null si no hay datos). Lanza ScsiError si el lector responde con error. */
    private synchronized byte[] scsi(byte[] cdb, int largo, boolean entrada, int espera) throws IOException {
        if (con == null) throw new IOException("El lector no está conectado");
        int tag = etiqueta++;
        ByteBuffer cbw = ByteBuffer.allocate(31).order(ByteOrder.LITTLE_ENDIAN);
        cbw.putInt(0x43425355).putInt(tag).putInt(largo).put((byte) (entrada ? 0x80 : 0)).put((byte) 0).put((byte) cdb.length);
        byte[] c16 = Arrays.copyOf(cdb, 16);
        cbw.put(c16);
        if (con.bulkTransfer(epOut, cbw.array(), 31, 5000) != 31) { reiniciar(); throw new IOException("El lector no responde"); }
        byte[] datos = null;
        if (largo > 0) {
            datos = new byte[largo];
            int hecho = 0;
            while (hecho < largo) {
                int n = con.bulkTransfer(epIn, datos, hecho, Math.min(16384, largo - hecho), espera);
                if (n < 0) { limpiarAtasco(epIn); break; }
                hecho += n;
                if (n == 0 || (n % epIn.getMaxPacketSize()) != 0) break;
            }
            if (hecho < largo) datos = Arrays.copyOf(datos, hecho);
        }
        byte[] csw = new byte[13];
        int n = con.bulkTransfer(epIn, csw, 13, espera);
        if (n != 13) { limpiarAtasco(epIn); n = con.bulkTransfer(epIn, csw, 13, espera); }
        if (n != 13) { reiniciar(); throw new IOException("Respuesta incompleta del lector"); }
        ByteBuffer b = ByteBuffer.wrap(csw).order(ByteOrder.LITTLE_ENDIAN);
        if (b.getInt(0) != 0x53425355) { reiniciar(); throw new IOException("Respuesta extraña del lector"); }
        int estado = csw[12] & 0xff;
        if (estado == 2) { reiniciar(); throw new IOException("Error de fase en el lector"); }
        if (estado == 1) throw new ScsiError(sentido());
        return datos;
    }

    static class ScsiError extends IOException {
        final int clave, asc, ascq;
        ScsiError(int[] s) { super(String.format("código %X/%02X/%02X", s[0], s[1], s[2])); clave = s[0]; asc = s[1]; ascq = s[2]; }
    }

    private int[] sentido() {
        try {
            byte[] s = scsi(new byte[]{0x03, 0, 0, 0, 18, 0}, 18, true, 5000);
            if (s != null && s.length >= 14) return new int[]{s[2] & 0x0F, s[12] & 0xff, s[13] & 0xff};
        } catch (Throwable ignored) { }
        return new int[]{0, 0, 0};
    }

    private void limpiarAtasco(UsbEndpoint e) {
        try { con.controlTransfer(0x02, 0x01, 0, e.getAddress(), null, 0, 2000); } catch (Throwable ignored) { }
    }

    private void reiniciar() {
        try {
            con.controlTransfer(0x21, 0xFF, 0, itf.getId(), null, 0, 3000);
            limpiarAtasco(epIn); limpiarAtasco(epOut);
        } catch (Throwable ignored) { }
    }

    /** Espera a que el disco esté listo (girando) */
    private void esperarListo() throws IOException {
        long fin = System.currentTimeMillis() + 40000;
        while (true) {
            try { scsi(new byte[]{0x00, 0, 0, 0, 0, 0}, 0, true, 5000); return; }
            catch (ScsiError e) {
                if (e.clave == 2 && e.asc == 0x3A) throw new IOException("No hay ningún disco en el lector");
                if (System.currentTimeMillis() > fin) throw new IOException("El disco no termina de arrancar (" + e.getMessage() + ")");
                if (e.clave == 6) continue; // aviso de cambio de disco: repetir
                try { Thread.sleep(700); } catch (InterruptedException ignored) { }
            }
        }
    }

    /* ======================= tabla de pistas ======================= */

    private int[] inicios = new int[0];
    private boolean[] esAudio = new boolean[0];
    private int primera = 1, salida = 0;

    private void leerToc() {
        try {
            if (con == null) throw new IOException("Conecta primero el lector");
            esperarListo();
            byte[] t = scsi(new byte[]{0x43, 0, 0, 0, 0, 0, 1, 0x03, 0x24, 0}, 804, true, 15000);
            if (t == null || t.length < 4) throw new IOException("No se ha podido leer el disco");
            int largo = ((t[0] & 0xff) << 8 | (t[1] & 0xff)) + 2;
            primera = t[2] & 0xff;
            int n = (Math.min(largo, t.length) - 4) / 8;
            List<int[]> L = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                int o = 4 + i * 8;
                int ctrl = t[o + 1] & 0x0F, num = t[o + 2] & 0xff;
                int lba = ByteBuffer.wrap(t, o + 4, 4).order(ByteOrder.BIG_ENDIAN).getInt();
                L.add(new int[]{num, lba, ctrl});
            }
            int[] fin = null; List<int[]> pistas = new ArrayList<>();
            for (int[] x : L) { if (x[0] == 0xAA) fin = x; else pistas.add(x); }
            if (fin == null || pistas.isEmpty()) throw new IOException("El disco no tiene pistas");
            salida = fin[1];
            inicios = new int[pistas.size()]; esAudio = new boolean[pistas.size()];
            JSONArray arr = new JSONArray();
            int ultimaAudio = -1;
            for (int i = 0; i < pistas.size(); i++) {
                inicios[i] = pistas.get(i)[1];
                esAudio[i] = (pistas.get(i)[2] & 0x04) == 0;
                if (esAudio[i]) ultimaAudio = i;
            }
            if (ultimaAudio < 0) throw new IOException("Es un disco de datos, no de música");
            // fin del audio: si detrás hay una pista de datos (CD Extra), el audio acaba 11400 sectores antes
            int finAudio = ultimaAudio < pistas.size() - 1 ? inicios[ultimaAudio + 1] - 11400 : salida;
            for (int i = 0; i < pistas.size(); i++) {
                int fi = i + 1 < pistas.size() ? inicios[i + 1] : salida;
                if (i == ultimaAudio) fi = finAudio;
                JSONObject p = new JSONObject();
                p.put("n", pistas.get(i)[0]).put("inicio", inicios[i]).put("sectores", fi - inicios[i]).put("audio", esAudio[i]);
                arr.put(p);
            }
            // identificador de MusicBrainz
            int ultimo = pistas.get(ultimaAudio)[0];
            StringBuilder s = new StringBuilder();
            s.append(String.format("%02X", primera)).append(String.format("%02X", ultimo)).append(String.format("%08X", finAudio + 150));
            StringBuilder toc = new StringBuilder(primera + "+" + ultimo + "+" + (finAudio + 150));
            for (int k = 1; k <= 99; k++) {
                int idx = k - primera;
                boolean hay = idx >= 0 && idx <= ultimaAudio;
                s.append(String.format("%08X", hay ? inicios[idx] + 150 : 0));
                if (hay) toc.append('+').append(inicios[idx] + 150);
            }
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.toString().getBytes("US-ASCII"));
            String id = Base64.encodeToString(h, Base64.NO_WRAP).replace('+', '.').replace('/', '_').replace('=', '-');
            JSONObject o = new JSONObject();
            o.put("tipo", "disco").put("pistas", arr).put("discid", id).put("toc", toc.toString()).put("unidad", unidad);
            try { scsi(new byte[]{(byte) 0xBB, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0, 0, 0}, 0, true, 5000); } catch (Throwable ignored) { }
            js("window.cdEvento&&cdEvento(" + o + ")");
        } catch (Throwable t) {
            evento("error", t.getMessage() == null ? "No se ha podido leer el disco" : t.getMessage());
        }
    }

    /* ======================= extraer ======================= */

    private byte[] leerSectores(int lba, int n) throws IOException {
        byte[] cdb = new byte[]{(byte) 0xBE, 0x04, (byte) (lba >> 24), (byte) (lba >> 16), (byte) (lba >> 8), (byte) lba,
                (byte) (n >> 16), (byte) (n >> 8), (byte) n, 0x10, 0, 0};
        IOException ultimo = null;
        for (int intento = 0; intento < 6 && !cancelar; intento++) {
            try {
                byte[] d = scsi(cdb, n * SECTOR, true, 30000);
                if (d != null && d.length == n * SECTOR) return d;
                ultimo = new IOException("lectura incompleta");
            } catch (ScsiError e) {
                ultimo = e;
                if (e.clave == 2 && e.asc == 0x3A) throw new IOException("Han sacado el disco");
            } catch (IOException e) { ultimo = e; }
            try { Thread.sleep(300L * (intento + 1)); } catch (InterruptedException ignored) { }
        }
        throw ultimo != null ? ultimo : new IOException("cancelado");
    }

    private static final int TROZO = 26; // sectores por lectura (≈ 60 KB)

    private void extraerTodo(String cfgTxt) {
        File tmp = null;
        try {
            JSONObject cfg = new JSONObject(cfgTxt);
            if (con == null) throw new IOException("Conecta primero el lector");
            if (inicios.length == 0) throw new IOException("Lee primero el disco");
            mantenerDespierto(true);
            String formato = cfg.optString("formato", "flac");
            boolean mp3 = "mp3".equals(formato);
            int kbps = cfg.optInt("kbps", 320), calidad = cfg.optInt("calidad", 3);
            boolean seguro = cfg.optBoolean("seguro", false);
            String album = cfg.optString("album", "CD"), artistaAlbum = cfg.optString("artista", ""), anio = cfg.optString("anio", "");
            JSONArray pistas = cfg.getJSONArray("pistas");
            int totalPistas = cfg.optInt("totalPistas", pistas.length());
            // portada
            byte[] portada = null; String tipoPortada = "image/jpeg";
            String urlPortada = cfg.optString("portada", "");
            if (!urlPortada.isEmpty()) {
                try { portada = descargar(urlPortada); if (portada != null && portada.length > 8 && portada[0] == (byte) 0x89) tipoPortada = "image/png"; } catch (Throwable ignored) { }
            }
            // sectores totales para el progreso global
            long totalSect = 0, hechoSect = 0;
            for (int i = 0; i < pistas.length(); i++) { int idx = pistas.getJSONObject(i).getInt("n") - primera; totalSect += largoPista(idx); }
            esperarListo();
            int dudas = 0, fallos = 0;
            long t0 = System.currentTimeMillis();
            JSONArray hechas = new JSONArray();
            for (int i = 0; i < pistas.length() && !cancelar; i++) {
                JSONObject p = pistas.getJSONObject(i);
                int num = p.getInt("n"), idx = num - primera;
                int ini = inicios[idx], largo = largoPista(idx);
                String titulo = p.optString("titulo", "Pista " + num), artista = p.optString("artista", artistaAlbum);
                String nombre = String.format("%02d - %s.%s", num, limpio(titulo), mp3 ? "mp3" : "flac");
                tmp = new File(act.getCacheDir(), "pista." + (mp3 ? "mp3" : "flac"));
                Flac fl = null; Mp3 m3 = null;
                if (mp3) {
                    List<String> et = new ArrayList<>(Arrays.asList("TIT2=" + titulo, "TPE1=" + artista, "TALB=" + album, "TPE2=" + artistaAlbum, "TRCK=" + num + "/" + totalPistas, "TYER=" + anio));
                    m3 = new Mp3(tmp.getPath(), kbps, calidad, et, portada, tipoPortada);
                } else {
                    List<String> et = new ArrayList<>(Arrays.asList("TITLE=" + titulo, "ARTIST=" + artista, "ALBUM=" + album, "ALBUMARTIST=" + artistaAlbum,
                            "TRACKNUMBER=" + num, "TRACKTOTAL=" + totalPistas, "DATE=" + anio));
                    if (!cfg.optString("mbid", "").isEmpty()) et.add("MUSICBRAINZ_ALBUMID=" + cfg.optString("mbid"));
                    fl = new Flac(tmp.getPath(), 44100, et, portada, tipoPortada);
                }
                long ultimoAviso = 0;
                for (int s = 0; s < largo && !cancelar; s += TROZO) {
                    int n = Math.min(TROZO, largo - s);
                    byte[] d;
                    try {
                        d = leerSectores(ini + s, n);
                        if (seguro) {
                            byte[] d2 = leerSectores(ini + s, n);
                            int k = 0;
                            while (!Arrays.equals(d, d2) && k++ < 6 && !cancelar) { d = d2; d2 = leerSectores(ini + s, n); }
                            if (!Arrays.equals(d, d2)) dudas++;
                        }
                    } catch (IOException e) {
                        if (cancelar) break;
                        if ("Han sacado el disco".equals(e.getMessage())) throw e;
                        fallos++; d = new byte[n * SECTOR]; // trozo ilegible: silencio
                    }
                    if (mp3) m3.escribir(d, 0, d.length); else fl.escribir(d, 0, d.length);
                    hechoSect += n;
                    long ahora = System.currentTimeMillis();
                    if (ahora - ultimoAviso > 400) {
                        ultimoAviso = ahora;
                        double seg = (ahora - t0) / 1000.0, vel = seg > 0 ? (hechoSect / 75.0) / seg : 0;
                        JSONObject o = new JSONObject();
                        o.put("tipo", "progreso").put("pista", num).put("pct", 100.0 * (s + n) / largo).put("total", 100.0 * hechoSect / totalSect)
                                .put("vel", Math.round(vel * 10) / 10.0).put("queda", vel > 0 ? Math.round((totalSect - hechoSect) / 75.0 / vel) : -1)
                                .put("dudas", dudas).put("fallos", fallos);
                        js("window.cdEvento&&cdEvento(" + o + ")");
                    }
                }
                if (cancelar) { if (fl != null) fl.abortar(); if (m3 != null) m3.abortar(); break; }
                if (mp3) m3.cerrar(); else fl.cerrar();
                String uri = guardar(tmp, artistaAlbum.isEmpty() ? "Desconocido" : artistaAlbum, album, nombre, mp3);
                tmp.delete();
                JSONObject o = new JSONObject();
                o.put("tipo", "pistaHecha").put("pista", num).put("uri", uri).put("nombre", nombre);
                hechas.put(o);
                js("window.cdEvento&&cdEvento(" + o + ")");
            }
            JSONObject o = new JSONObject();
            o.put("tipo", cancelar ? "cancelado" : "fin").put("pistas", hechas).put("dudas", dudas).put("fallos", fallos)
                    .put("segundos", (System.currentTimeMillis() - t0) / 1000).put("carpeta", "Música/Mi CD/" + limpio(artistaAlbum.isEmpty() ? "Desconocido" : artistaAlbum) + "/" + limpio(album));
            js("window.cdEvento&&cdEvento(" + o + ")");
        } catch (Throwable t) {
            evento("error", "Se ha parado la extracción: " + (t.getMessage() == null ? t.toString() : t.getMessage()));
        } finally {
            if (tmp != null) tmp.delete();
            mantenerDespierto(false);
        }
    }

    private int largoPista(int idx) {
        int ultimaAudio = -1;
        for (int i = 0; i < esAudio.length; i++) if (esAudio[i]) ultimaAudio = i;
        int fin = idx + 1 < inicios.length ? inicios[idx + 1] : salida;
        if (idx == ultimaAudio && ultimaAudio < inicios.length - 1) fin = inicios[ultimaAudio + 1] - 11400;
        return Math.max(0, fin - inicios[idx]);
    }

    private static String limpio(String s) {
        String r = s.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        while (r.endsWith(".")) r = r.substring(0, r.length() - 1);
        if (r.length() > 80) r = r.substring(0, 80).trim();
        return r.isEmpty() ? "_" : r;
    }

    /** Copia el archivo a Música/Mi CD/Artista/Álbum y devuelve su dirección */
    private String guardar(File f, String artista, String album, String nombre, boolean mp3) throws IOException {
        String sub = "Mi CD/" + limpio(artista) + "/" + limpio(album);
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver cr = act.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.Audio.Media.DISPLAY_NAME, nombre);
            v.put(MediaStore.Audio.Media.MIME_TYPE, mp3 ? "audio/mpeg" : "audio/flac");
            v.put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/" + sub);
            v.put(MediaStore.Audio.Media.IS_PENDING, 1);
            Uri u = cr.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v);
            if (u == null) throw new IOException("No se ha podido crear el archivo en Música");
            try (OutputStream o = cr.openOutputStream(u); InputStream in = new FileInputStream(f)) { copiar(in, o); }
            v.clear(); v.put(MediaStore.Audio.Media.IS_PENDING, 0);
            cr.update(u, v, null, null);
            return u.toString();
        } else {
            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC), sub);
            if (!dir.exists() && !dir.mkdirs()) throw new IOException("No se ha podido crear la carpeta en Música");
            File dest = new File(dir, nombre);
            try (InputStream in = new FileInputStream(f); OutputStream o = new java.io.FileOutputStream(dest)) { copiar(in, o); }
            act.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, Uri.fromFile(dest)));
            return Uri.fromFile(dest).toString();
        }
    }

    private static void copiar(InputStream in, OutputStream o) throws IOException {
        byte[] b = new byte[1 << 16]; int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
    }

    /* ======================= red ======================= */

    private static String http(String u) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept", "application/json");
            c.setConnectTimeout(12000); c.setReadTimeout(20000);
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) { ByteArrayOutputStream o = new ByteArrayOutputStream(); copiar(in, o); return o.toString("UTF-8"); }
        } catch (Throwable t) { return null; }
    }

    private static byte[] descargar(String u) throws IOException {
        for (int salto = 0; salto < 5; salto++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setRequestProperty("User-Agent", UA);
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(12000); c.setReadTimeout(30000);
            int r = c.getResponseCode();
            if (r >= 300 && r < 400 && c.getHeaderField("Location") != null) { u = new URL(new URL(u), c.getHeaderField("Location")).toString(); continue; }
            if (r != 200) return null;
            try (InputStream in = c.getInputStream()) { ByteArrayOutputStream o = new ByteArrayOutputStream(); copiar(in, o); return o.toByteArray(); }
        }
        return null;
    }

    /* ======================= utilidades ======================= */

    private void mantenerDespierto(boolean si) {
        act.runOnUiThread(() -> {
            if (si) act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
        try {
            if (si) {
                if (wl == null) wl = ((PowerManager) act.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MiCD:extraer");
                if (!wl.isHeld()) wl.acquire(3 * 60 * 60 * 1000L);
            } else if (wl != null && wl.isHeld()) wl.release();
        } catch (Throwable ignored) { }
    }

    private void evento(String tipo, String texto) {
        try {
            JSONObject o = new JSONObject();
            o.put("tipo", tipo).put("texto", texto == null ? "" : texto);
            js("window.cdEvento&&cdEvento(" + o + ")");
        } catch (Throwable ignored) { }
    }

    private void js(String s) { act.runOnUiThread(() -> web.evaluateJavascript(s, null)); }
}
