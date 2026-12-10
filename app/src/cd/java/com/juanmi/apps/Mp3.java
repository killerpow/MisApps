package com.juanmi.apps;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.BufferedOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import de.sciss.jump3r.mp3.BitStream;
import de.sciss.jump3r.mp3.GainAnalysis;
import de.sciss.jump3r.mp3.GetAudio;
import de.sciss.jump3r.mp3.ID3Tag;
import de.sciss.jump3r.mp3.Lame;
import de.sciss.jump3r.mp3.LameGlobalFlags;
import de.sciss.jump3r.mp3.MPEGMode;
import de.sciss.jump3r.mp3.Parse;
import de.sciss.jump3r.mp3.Presets;
import de.sciss.jump3r.mp3.Quantize;
import de.sciss.jump3r.mp3.QuantizePVT;
import de.sciss.jump3r.mp3.Reservoir;
import de.sciss.jump3r.mp3.Takehiro;
import de.sciss.jump3r.mp3.VBRTag;
import de.sciss.jump3r.mp3.VbrMode;
import de.sciss.jump3r.mp3.Version;
import de.sciss.jump3r.mpg.Common;
import de.sciss.jump3r.mpg.Interface;
import de.sciss.jump3r.mpg.MPGLib;

/**
 * MP3 con LAME (versión Java «jump3r»), sin las partes de javax.sound que Android no tiene.
 * Escribe las etiquetas ID3v2.3 (título, artista, álbum, pista, año y carátula) por su cuenta.
 */
public class Mp3 {
    private final OutputStream out;
    private final Lame lame;
    private final LameGlobalFlags gfp;
    private int[] L = new int[0], R = new int[0];
    private byte[] mp3buf = new byte[0];

    /** etiquetas: "TIT2=…", "TPE1=…", "TALB=…", "TPE2=…", "TRCK=…", "TYER=…" */
    public Mp3(String ruta, int kbps, int calidad, List<String> etiquetas, byte[] portada, String tipoPortada) throws IOException {
        out = new BufferedOutputStream(new FileOutputStream(ruta), 1 << 16);
        escribirId3(etiquetas, portada, tipoPortada);

        lame = new Lame();
        GetAudio gaud = new GetAudio();
        GainAnalysis ga = new GainAnalysis();
        BitStream bs = new BitStream();
        Presets p = new Presets();
        QuantizePVT qupvt = new QuantizePVT();
        Quantize qu = new Quantize();
        VBRTag vbr = new VBRTag();
        Version ver = new Version();
        ID3Tag id3 = new ID3Tag();
        Reservoir rv = new Reservoir();
        Takehiro tak = new Takehiro();
        Parse parse = new Parse();
        MPGLib mpg = new MPGLib();
        Interface intf = new Interface();
        Common common = new Common();
        lame.setModules(ga, bs, p, qupvt, qu, vbr, ver, id3, mpg);
        bs.setModules(ga, mpg, ver, vbr);
        id3.setModules(bs, ver);
        p.setModules(lame);
        qu.setModules(bs, rv, qupvt, tak);
        qupvt.setModules(tak, rv, lame.enc.psy);
        rv.setModules(bs);
        tak.setModules(qupvt);
        vbr.setModules(lame, bs, ver);
        gaud.setModules(parse, mpg);
        parse.setModules(ver, id3, p);
        mpg.setModules(intf, common);
        intf.setModules(vbr, common);

        gfp = lame.lame_init();
        gfp.num_channels = 2;
        gfp.in_samplerate = 44100;
        gfp.out_samplerate = 44100;
        gfp.mode = MPEGMode.JOINT_STEREO;
        gfp.VBR = VbrMode.vbr_off;
        gfp.brate = kbps;
        gfp.quality = calidad;
        id3.id3tag_init(gfp);
        gfp.write_id3tag_automatic = false;
        gfp.findReplayGain = false;
        gfp.bWriteVbrTag = false;
        if (lame.lame_init_params(gfp) < 0) throw new IOException("No se pudo preparar el codificador MP3");
    }

    /** pcm de CD: 16 bits little-endian, intercalado I,D */
    public void escribir(byte[] pcm, int desde, int largo) throws IOException {
        int n = largo / 4;
        if (L.length < n) { L = new int[n]; R = new int[n]; mp3buf = new byte[(int) (1.25 * n) + 7200]; }
        for (int i = 0, o = desde; i < n; i++, o += 4) {
            L[i] = ((pcm[o] & 0xff) | (pcm[o + 1] << 8)) << 16;
            R[i] = ((pcm[o + 2] & 0xff) | (pcm[o + 3] << 8)) << 16;
        }
        int k = lame.lame_encode_buffer_int(gfp, L, R, n, mp3buf, 0, mp3buf.length);
        if (k < 0) throw new IOException("Error al codificar MP3 (" + k + ")");
        out.write(mp3buf, 0, k);
    }

    public void cerrar() throws IOException {
        byte[] b = new byte[7200 * 2];
        int k = lame.lame_encode_flush(gfp, b, 0, b.length);
        if (k > 0) out.write(b, 0, k);
        lame.lame_close(gfp);
        out.close();
    }

    public void abortar() { try { out.close(); } catch (IOException ignored) { } }

    /* ---------- ID3v2.3 ---------- */
    private void escribirId3(List<String> etiquetas, byte[] portada, String tipo) throws IOException {
        java.io.ByteArrayOutputStream fr = new java.io.ByteArrayOutputStream();
        for (String t : etiquetas) {
            int i = t.indexOf('=');
            if (i != 4) continue;
            String id = t.substring(0, 4), v = t.substring(5);
            if (v.isEmpty()) continue;
            byte[] txt = v.getBytes(StandardCharsets.UTF_16LE);
            byte[] cuerpo = new byte[1 + 2 + txt.length];
            cuerpo[0] = 1; cuerpo[1] = (byte) 0xFF; cuerpo[2] = (byte) 0xFE;
            System.arraycopy(txt, 0, cuerpo, 3, txt.length);
            marco(fr, id, cuerpo);
        }
        if (portada != null && portada.length > 0) {
            byte[] mime = (tipo == null ? "image/jpeg" : tipo).getBytes(StandardCharsets.US_ASCII);
            byte[] cuerpo = new byte[1 + mime.length + 1 + 1 + 1 + portada.length];
            int o = 0;
            cuerpo[o++] = 0;
            System.arraycopy(mime, 0, cuerpo, o, mime.length); o += mime.length;
            cuerpo[o++] = 0; cuerpo[o++] = 3; cuerpo[o++] = 0;
            System.arraycopy(portada, 0, cuerpo, o, portada.length);
            marco(fr, "APIC", cuerpo);
        }
        int pad = 1024, tam = fr.size() + pad;
        out.write(new byte[]{'I', 'D', '3', 3, 0, 0,
                (byte) ((tam >> 21) & 0x7F), (byte) ((tam >> 14) & 0x7F), (byte) ((tam >> 7) & 0x7F), (byte) (tam & 0x7F)});
        fr.writeTo(out);
        out.write(new byte[pad]);
    }

    private static void marco(java.io.ByteArrayOutputStream o, String id, byte[] cuerpo) {
        byte[] i = id.getBytes(StandardCharsets.US_ASCII);
        o.write(i, 0, 4);
        int n = cuerpo.length;
        o.write(n >> 24); o.write(n >> 16); o.write(n >> 8); o.write(n);
        o.write(0); o.write(0);
        o.write(cuerpo, 0, n);
    }
}
