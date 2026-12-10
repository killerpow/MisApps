package com.juanmi.apps;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * Codificador FLAC sencillo y sin pérdida (estéreo, 16 bits, 44,1 kHz como un CD).
 * Predictores fijos de orden 0-4, estéreo izquierda/lado, lado/derecha o medio/lado (el que ocupe menos)
 * y residuos con código Rice por particiones. Escribe etiquetas (Vorbis comment) y carátula.
 */
public class Flac {
    public static final int BLOQUE = 4096;
    private final RandomAccessFile f;
    private final int tasa;
    private long muestras = 0;
    private int marco = 0;
    private final MessageDigest md5;
    private long posInfo;
    private final short[] bufI = new short[BLOQUE], bufD = new short[BLOQUE];
    private int enBuf = 0;
    private final Bits b = new Bits(BLOQUE * 2 * 4 + 1024);

    /** etiquetas: pares "CLAVE=valor"; portada: JPEG o PNG (o null) */
    public Flac(String ruta, int tasa, List<String> etiquetas, byte[] portada, String tipoPortada) throws IOException {
        this.tasa = tasa;
        try { md5 = MessageDigest.getInstance("MD5"); } catch (Exception e) { throw new IOException(e); }
        f = new RandomAccessFile(ruta, "rw");
        f.setLength(0);
        f.write(new byte[]{'f', 'L', 'a', 'C'});
        // STREAMINFO (se completa al final con el total de muestras y el MD5)
        boolean hayMas = true;
        f.write(new byte[]{(byte) (hayMas ? 0 : 0x80), 0, 0, 34});
        posInfo = f.getFilePointer();
        f.write(new byte[34]);
        // VORBIS_COMMENT
        byte[] vendor = "Mi CD".getBytes(StandardCharsets.UTF_8);
        java.io.ByteArrayOutputStream vc = new java.io.ByteArrayOutputStream();
        le32(vc, vendor.length); vc.write(vendor, 0, vendor.length);
        le32(vc, etiquetas.size());
        for (String t : etiquetas) { byte[] x = t.getBytes(StandardCharsets.UTF_8); le32(vc, x.length); vc.write(x, 0, x.length); }
        boolean hayPortada = portada != null && portada.length > 0;
        cabeceraBloque(4, vc.size(), !hayPortada);
        f.write(vc.toByteArray());
        if (hayPortada) {
            byte[] mime = (tipoPortada == null ? "image/jpeg" : tipoPortada).getBytes(StandardCharsets.US_ASCII);
            int largo = 4 + 4 + mime.length + 4 + 4 * 4 + 4 + portada.length;
            cabeceraBloque(6, largo, true);
            java.io.ByteArrayOutputStream p = new java.io.ByteArrayOutputStream();
            be32(p, 3); be32(p, mime.length); p.write(mime, 0, mime.length); be32(p, 0);
            be32(p, 0); be32(p, 0); be32(p, 0); be32(p, 0);
            be32(p, portada.length); p.write(portada, 0, portada.length);
            f.write(p.toByteArray());
        }
    }

    private void cabeceraBloque(int tipo, int largo, boolean ultimo) throws IOException {
        f.write(new byte[]{(byte) ((ultimo ? 0x80 : 0) | tipo), (byte) (largo >> 16), (byte) (largo >> 8), (byte) largo});
    }
    private static void le32(java.io.ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); o.write(v >> 16); o.write(v >> 24); }
    private static void be32(java.io.ByteArrayOutputStream o, int v) { o.write(v >> 24); o.write(v >> 16); o.write(v >> 8); o.write(v); }

    /** pcm: bytes de CD (16 bits little-endian, intercalado I,D) */
    public void escribir(byte[] pcm, int desde, int largo) throws IOException {
        md5.update(pcm, desde, largo);
        for (int i = desde; i + 3 < desde + largo; i += 4) {
            bufI[enBuf] = (short) ((pcm[i] & 0xff) | (pcm[i + 1] << 8));
            bufD[enBuf] = (short) ((pcm[i + 2] & 0xff) | (pcm[i + 3] << 8));
            if (++enBuf == BLOQUE) { codificarMarco(BLOQUE); enBuf = 0; }
        }
    }

    public void cerrar() throws IOException {
        if (enBuf > 0) codificarMarco(enBuf);
        enBuf = 0;
        // STREAMINFO
        Bits s = new Bits(64);
        s.pon(BLOQUE, 16); s.pon(BLOQUE, 16); s.pon(0, 24); s.pon(0, 24);
        s.pon(tasa, 20); s.pon(1, 3); s.pon(15, 5);
        s.pon((int) (muestras >>> 32) & 0xF, 4); s.pon((int) muestras, 32);
        s.alinear();
        f.seek(posInfo);
        f.write(s.buf, 0, s.bytes());
        f.write(md5.digest());
        f.close();
    }

    public void abortar() { try { f.close(); } catch (IOException ignored) { } }

    /* ---------------- un marco ---------------- */
    private final int[] I = new int[BLOQUE], D = new int[BLOQUE], M = new int[BLOQUE], S = new int[BLOQUE];
    private final int[] res = new int[BLOQUE];

    private void codificarMarco(int n) throws IOException {
        for (int i = 0; i < n; i++) {
            int l = bufI[i], r = bufD[i];
            I[i] = l; D[i] = r; S[i] = l - r; M[i] = (l + r) >> 1;
        }
        // elegir el modo estéreo que menos ocupa (estimación con el mejor predictor)
        long eI = estima(I, n), eD = estima(D, n), eS = estima(S, n), eM = estima(M, n);
        long[] costes = {eI + eD, eI + eS, eS + eD, eM + eS};
        int modo = 0;
        for (int k = 1; k < 4; k++) if (costes[k] < costes[modo]) modo = k;
        b.reset();
        // cabecera del marco
        b.pon(0xFFF8, 16);
        int codBloque = n == BLOQUE ? 12 : 7;
        b.pon(codBloque, 4);
        b.pon(tasa == 44100 ? 9 : tasa == 48000 ? 10 : 0, 4);
        b.pon(modo == 0 ? 1 : 7 + modo, 4); // 1 = independientes, 8 = izq/lado, 9 = lado/der, 10 = medio/lado
        b.pon(4, 3); // 16 bits
        b.pon(0, 1);
        utf8(marco++);
        if (codBloque == 7) b.pon(n - 1, 16);
        if (tasa != 44100 && tasa != 48000) { /* tasa en STREAMINFO */ }
        b.pon(crc8(b.buf, b.bytes()) , 8);
        switch (modo) {
            case 0: subtrama(I, n, 16); subtrama(D, n, 16); break;
            case 1: subtrama(I, n, 16); subtrama(S, n, 17); break;
            case 2: subtrama(S, n, 17); subtrama(D, n, 16); break;
            default: subtrama(M, n, 16); subtrama(S, n, 17); break;
        }
        b.alinear();
        int c = crc16(b.buf, b.bytes());
        b.pon(c, 16);
        f.write(b.buf, 0, b.bytes());
        muestras += n;
    }

    private void utf8(int v) {
        if (v < 0x80) { b.pon(v, 8); return; }
        int bytes = v < 0x800 ? 2 : v < 0x10000 ? 3 : v < 0x200000 ? 4 : v < 0x4000000 ? 5 : 6;
        int prim = (0xFF00 >> bytes) & 0xFF;
        b.pon(prim | (v >> (6 * (bytes - 1))), 8);
        for (int k = bytes - 2; k >= 0; k--) b.pon(0x80 | ((v >> (6 * k)) & 0x3F), 8);
    }

    /** suma de residuos absolutos con el mejor predictor fijo (para comparar modos) */
    private static long estima(int[] x, int n) {
        long best = Long.MAX_VALUE;
        for (int o = 0; o <= 4; o++) best = Math.min(best, sumaAbs(x, n, o));
        return best;
    }

    private static long sumaAbs(int[] x, int n, int o) {
        long s = 0;
        for (int i = o; i < n; i++) s += Math.abs(resid(x, i, o));
        return s;
    }

    private static int resid(int[] x, int i, int o) {
        switch (o) {
            case 0: return x[i];
            case 1: return x[i] - x[i - 1];
            case 2: return x[i] - 2 * x[i - 1] + x[i - 2];
            case 3: return x[i] - 3 * x[i - 1] + 3 * x[i - 2] - x[i - 3];
            default: return x[i] - 4 * x[i - 1] + 6 * x[i - 2] - 4 * x[i - 3] + x[i - 4];
        }
    }

    private void subtrama(int[] x, int n, int bps) {
        // ¿constante? (silencio)
        boolean cte = true;
        for (int i = 1; i < n && cte; i++) cte = x[i] == x[0];
        if (cte) { b.pon(0, 1); b.pon(0, 6); b.pon(0, 1); b.ponS(x[0], bps); return; }
        int orden = 0; long mejor = Long.MAX_VALUE;
        int maxO = Math.min(4, n - 1);
        for (int o = 0; o <= maxO; o++) { long s = sumaAbs(x, n, o); if (s < mejor) { mejor = s; orden = o; } }
        for (int i = orden; i < n; i++) res[i] = resid(x, i, orden);
        // calcular el coste en bits con particiones; si sale peor que guardar tal cual, VERBATIM
        int[] mejorPart = new int[1]; int[] params = new int[256];
        long bitsRes = elegirParticion(n, orden, mejorPart, params);
        long bitsFijo = 8 + (long) orden * bps + bitsRes;
        long bitsVerb = 8 + (long) n * bps;
        if (bitsVerb <= bitsFijo) {
            b.pon(0, 1); b.pon(1, 6); b.pon(0, 1);
            for (int i = 0; i < n; i++) b.ponS(x[i], bps);
            return;
        }
        b.pon(0, 1); b.pon(8 | orden, 6); b.pon(0, 1);
        for (int i = 0; i < orden; i++) b.ponS(x[i], bps);
        int po = mejorPart[0];
        b.pon(0, 2); // Rice con parámetro de 4 bits
        b.pon(po, 4);
        int partes = 1 << po, tam = n >> po;
        int i = orden;
        for (int p = 0; p < partes; p++) {
            int fin = (p + 1) * tam;
            int k = params[p];
            if (k < 0) { // escape: bits sin comprimir
                int nb = -k; b.pon(15, 4); b.pon(nb, 5);
                for (; i < fin; i++) b.ponS(res[i], nb);
            } else {
                b.pon(k, 4);
                for (; i < fin; i++) b.rice(res[i], k);
            }
        }
    }

    private long elegirParticion(int n, int orden, int[] mejorPart, int[] mejoresParams) {
        long mejor = Long.MAX_VALUE;
        int[] params = new int[256];
        for (int po = 0; po <= 8; po++) {
            if ((n & ((1 << po) - 1)) != 0) break;
            int partes = 1 << po, tam = n >> po;
            if (tam <= orden) break;
            long total = 6;
            int i = orden;
            for (int p = 0; p < partes; p++) {
                int fin = (p + 1) * tam;
                long suma = 0; int cuenta = fin - i;
                for (int j = i; j < fin; j++) { int r = res[j]; suma += (r << 1) ^ (r >> 31); }
                int kBest = 0; long bitsBest = Long.MAX_VALUE;
                int k0 = 0; if (cuenta > 0) { long m = suma / cuenta; while ((1L << (k0 + 1)) <= m && k0 < 14) k0++; }
                for (int k = Math.max(0, k0 - 1); k <= Math.min(14, k0 + 1); k++) {
                    long bits = 0;
                    for (int j = i; j < fin; j++) { int r = res[j]; long u = ((long) r << 1) ^ (r >> 31); bits += (u >>> k) + 1 + k; }
                    if (bits < bitsBest) { bitsBest = bits; kBest = k; }
                }
                // escape si conviene (o si algún cociente sería enorme)
                int maxAbs = 0; for (int j = i; j < fin; j++) maxAbs = Math.max(maxAbs, Math.abs(res[j]));
                int nb = 1; while (nb < 31 && ((1 << (nb - 1)) <= maxAbs)) nb++;
                long bitsEsc = 5 + (long) nb * cuenta;
                if (bitsEsc < bitsBest) { params[p] = -nb; total += 4 + bitsEsc; }
                else { params[p] = kBest; total += 4 + bitsBest; }
                i = fin;
            }
            if (total < mejor) { mejor = total; mejorPart[0] = po; System.arraycopy(params, 0, mejoresParams, 0, partes); }
        }
        return mejor;
    }

    /* ---------------- bits y CRC ---------------- */
    static final class Bits {
        byte[] buf; int pos = 0; long acc = 0; int n = 0;
        Bits(int cap) { buf = new byte[cap]; }
        void reset() { pos = 0; acc = 0; n = 0; }
        /** escribe los «bits» bits bajos de v (bits ≤ 32) */
        void pon(int v, int bits) {
            if (bits == 0) return;
            acc = (acc << bits) | (v & ((1L << bits) - 1)); n += bits;
            while (n >= 8) { n -= 8; sale((int) (acc >>> n)); }
            acc &= (1L << n) - 1;
        }
        void ponS(int v, int bits) { pon(v, bits); }
        void rice(int r, int k) {
            long u = ((long) r << 1) ^ (r >> 31);
            long q = u >>> k;
            while (q >= 24) { pon(0, 24); q -= 24; }
            pon(1, (int) q + 1);
            if (k > 0) pon((int) (u & ((1L << k) - 1)), k);
        }
        private void sale(int v) {
            if (pos >= buf.length) buf = java.util.Arrays.copyOf(buf, buf.length * 2);
            buf[pos++] = (byte) v;
        }
        void alinear() { if (n > 0) pon(0, 8 - n); }
        int bytes() { return pos; }
    }

    private static int crc8(byte[] d, int len) {
        int c = 0;
        for (int i = 0; i < len; i++) {
            c ^= d[i] & 0xff;
            for (int k = 0; k < 8; k++) c = (c & 0x80) != 0 ? ((c << 1) ^ 0x07) & 0xff : (c << 1) & 0xff;
        }
        return c;
    }

    private static int crc16(byte[] d, int len) {
        int c = 0;
        for (int i = 0; i < len; i++) {
            c ^= (d[i] & 0xff) << 8;
            for (int k = 0; k < 8; k++) c = (c & 0x8000) != 0 ? ((c << 1) ^ 0x8005) & 0xffff : (c << 1) & 0xffff;
        }
        return c;
    }
}
