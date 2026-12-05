package com.juanmi.apps;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tabla completa de premios del último sorteo de Lotería Nacional, tal como la publican
 * en su página algunas administraciones de lotería (categoría · décimos premiados · premio al décimo).
 * No depende de Android, para poder probarla aparte.
 */
public class TablaPremios {
    static final String[] PAGINAS = {
            "https://www.elpollitodeoro.com/comprobar-loteria-nacional",
            "https://www.loteriaelcachirulo.es/resultados-loteria-nacional"
    };

    /** Una fila de la tabla. */
    static class Fila {
        final String categoria, decimos;
        final double euros;
        Fila(String c, String d, double e) { categoria = c; decimos = d; euros = e; }
        @Override public String toString() { return categoria + " | " + decimos + " | " + euros; }
    }

    final String fecha;          // AAAA-MM-DD del sorteo que enseña la página
    final List<Fila> filas;

    TablaPremios(String fecha, List<Fila> filas) { this.fecha = fecha; this.filas = filas; }

    // ---------- Descarga ----------
    static String descargar(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(25000);
        h.setRequestProperty("User-Agent", "MisDecimos/1.0 (app personal de décimos; Android)");
        if (h.getResponseCode() != 200) { int c = h.getResponseCode(); h.disconnect(); throw new Exception("HTTP " + c); }
        byte[] b;
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
            b = o.toByteArray();
        } finally { h.disconnect(); }
        // UTF-8 si es válido; si no, Windows-1252 (muchas de estas páginas van así)
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, Charset.forName("windows-1252"));
        }
    }

    /** Busca la tabla del sorteo de esa fecha en las páginas conocidas; null si ninguna la tiene aún. */
    static TablaPremios buscar(String fecha) {
        for (String u : PAGINAS) {
            try {
                TablaPremios t = desdeTexto(limpiar(descargar(u)));
                if (t != null && t.fecha.equals(fecha) && t.filas.size() >= 3) return t;
            } catch (Exception ignored) { }
        }
        return null;
    }

    // ---------- Lectura ----------
    static String limpiar(String t) {
        t = t.replaceAll("(?is)<(script|style|noscript|svg)\\b[^>]*>.*?</\\1>", " ");
        t = t.replaceAll("(?i)</t[dh]>", " | ");
        t = t.replaceAll("(?i)</tr>|<br\\s*/?>|</(p|div|li|h\\d|option)>", "\n");
        t = t.replaceAll("<[^>]+>", " ");
        t = t.replace("&nbsp;", " ").replace("&euro;", "€").replace("&amp;", "&").replace("&ordm;", "º")
                .replaceAll("&[a-zA-Z]+;", "").replaceAll("&#x?[0-9a-fA-F]+;", "");
        t = t.replaceAll("[ \\t]+", " ").replaceAll("\\n\\s*\\n+", "\n");
        return t;
    }

    /** Del texto limpio: la tabla de Lotería Nacional ("Jugar (dd/mm/aa) Premios Repartidos Categoría | Décimo/s premiado/s | Premio al décimo"). */
    static TablaPremios desdeTexto(String t) {
        Matcher m = Pattern.compile("Jugar \\((\\d{2})/(\\d{2})/(\\d{2})\\)\\s*Premios Repartidos\\s*Categor\\S{1,3}a \\| D\\S{1,3}cimo").matcher(t);
        if (!m.find()) return null;
        String fecha = "20" + m.group(3) + "-" + m.group(2) + "-" + m.group(1);
        int ini = m.end(), fin = t.indexOf("ltimos resultados", ini);
        if (fin < 0) fin = Math.min(t.length(), ini + 5000);
        List<String> c = new ArrayList<>();
        for (String x : t.substring(ini, fin).split("\\|")) { x = x.replaceAll("\\s+", " ").trim(); if (!x.isEmpty()) c.add(x); }
        int k = 0;
        while (k < c.size() && !c.get(k).toLowerCase(Locale.ROOT).startsWith("1er")) k++;
        List<Fila> filas = new ArrayList<>();
        for (; k + 2 < c.size(); k += 3) {
            double e = euros(c.get(k + 2));
            if (e < 0) break;
            filas.add(new Fila(c.get(k), c.get(k + 1), e));
        }
        return new TablaPremios(fecha, filas);
    }

    static double euros(String s) {
        Matcher m = Pattern.compile("([\\d.]+(?:,\\d+)?)\\s*€").matcher(s);
        if (!m.find()) return -1;
        return Double.parseDouble(m.group(1).replace(".", "").replace(",", "."));
    }

    static List<String> cifras(String s) {
        List<String> l = new ArrayList<>();
        Matcher m = Pattern.compile("\\d+").matcher(s);
        while (m.find()) l.add(m.group());
        return l;
    }

    // ---------- Cálculo ----------
    /** Euros que cobra un décimo de ese número (con el precio del décimo de ese sorteo). */
    double premio(String num) {
        // Si el número es un premio tal cual (1º o 2º), cobra ese premio
        double exacto = 0;
        Set<String> exactos = new HashSet<>();
        for (Fila f : filas) {
            String c = f.categoria.toLowerCase(Locale.ROOT);
            boolean principal = c.startsWith("1er") || (c.startsWith("2") && c.contains("premio") && !c.contains("p "));
            if (!principal) continue;
            for (String d : cifras(f.decimos)) if (d.length() == 5) { exactos.add(d); if (d.equals(num)) exacto = Math.max(exacto, f.euros); }
        }
        if (exacto > 0) return exacto;
        int n = Integer.parseInt(num);
        double total = 0;
        for (Fila f : filas) {
            String c = f.categoria.toLowerCase(Locale.ROOT);
            if (c.startsWith("1er") || (c.startsWith("2") && c.contains("premio") && !c.contains("p "))) continue;
            List<String> ds = cifras(f.decimos);
            boolean toca = false;
            if (c.contains("ant") && c.contains("post")) {
                for (String d : ds) if (d.equals(num)) toca = true;                      // anterior y posterior
            } else if (c.contains("centena")) {
                if (ds.size() >= 2) {                                                      // 53600 - 53699
                    int a = Integer.parseInt(ds.get(0)), b = Integer.parseInt(ds.get(1));
                    toca = n >= a && n <= b && !exactos.contains(num);
                }
            } else {
                // "4 últimas cifras", "Terminac. 3 cifras 1er P (**683)", "Terminación 1er P (****3)", "Reint. (****5, ****6)"
                for (String d : ds) {
                    if (c.matches("^\\d .*") && d.length() != Integer.parseInt(c.substring(0, 1))) continue;
                    if (num.endsWith(d)) { toca = true; break; }
                }
            }
            if (toca) total += f.euros;
        }
        return total;
    }
}
