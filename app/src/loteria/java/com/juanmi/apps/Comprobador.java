package com.juanmi.apps;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.NumberFormat;
import java.util.Iterator;
import java.util.Locale;

/**
 * Comprueba los décimos aunque la app esté cerrada.
 * La página le pasa los sorteos con sus números (guardar); a la hora de cada sorteo
 * Android lanza este trabajo, que mira los resultados y avisa con una notificación,
 * haya tocado o no. Si los resultados aún no están, vuelve a mirar cada 30 minutos.
 */
public class Comprobador extends JobService {
    static final int JOB = 7301;
    static final String PREFS = "comprobador";
    static final String CANAL = "premios";
    static final long REINTENTO = 30 * 60 * 1000L;
    static final int MAX_INTENTOS = 96;   // 96 × 30 min = 48 horas, por si los resultados tardan en publicarse
    static final String[] MODELOS = {"gemini-flash-latest", "gemini-2.5-flash", "gemini-flash-lite-latest", "gemini-2.5-flash-lite", "gemini-2.0-flash"};

    // ---------- Lo que llama la página ----------
    static void guardar(Context c, String json) {
        prefs(c).edit().putString("datos", json).apply();
        programar(c);
    }

    static String resultados(Context c) { return prefs(c).getString("resultados", "{}"); }

    /** Programa el siguiente aviso: el sorteo más próximo que falte por comprobar. */
    static void programar(Context c) {
        JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        long ahora = System.currentTimeMillis(), proximo = Long.MAX_VALUE;
        try {
            JSONObject d = new JSONObject(prefs(c).getString("datos", "{}"));
            JSONObject res = new JSONObject(resultados(c));
            JSONArray ss = d.optJSONArray("sorteos");
            for (int i = 0; ss != null && i < ss.length(); i++) {
                JSONObject s = ss.getJSONObject(i);
                JSONObject r = res.optJSONObject(s.getString("id"));
                if (r != null && r.optBoolean("final")) continue;
                if (r != null && r.optInt("intentos") >= MAX_INTENTOS) continue;
                long t = s.getLong("cuando");
                if (r != null && r.optLong("siguiente") > t) t = r.optLong("siguiente");
                proximo = Math.min(proximo, Math.max(t, ahora + 15000));
            }
        } catch (Exception ignored) { }
        if (proximo == Long.MAX_VALUE) { js.cancel(JOB); AlarmaPremios.programar(c, 0); return; }
        // Despertador exacto (funciona con la pantalla apagada) y, de respaldo, un trabajo con red
        AlarmaPremios.programar(c, proximo);
        long espera = Math.max(0, proximo - ahora);
        JobInfo.Builder b = new JobInfo.Builder(JOB, new ComponentName(c, Comprobador.class))
                .setMinimumLatency(espera)
                .setOverrideDeadline(espera + 20 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true);
        try { js.schedule(b.build()); } catch (Exception ignored) { }
    }

    // ---------- El trabajo ----------
    @Override
    public boolean onStartJob(JobParameters p) {
        new Thread(() -> {
            try { comprobarTodo(this); } catch (Throwable ignored) { }
            jobFinished(p, false);
            programar(this);
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) { return true; }

    static void comprobarTodo(Context c) throws Exception { comprobarTodo(c, false); }

    static synchronized void comprobarTodo(Context c, boolean forzar) throws Exception {
        JSONObject d = new JSONObject(prefs(c).getString("datos", "{}"));
        JSONObject res = new JSONObject(resultados(c));
        JSONArray ss = d.optJSONArray("sorteos");
        long ahora = System.currentTimeMillis();
        String gem = d.optString("gem", ""), modelo = d.optString("modelo", "");
        for (int i = 0; ss != null && i < ss.length(); i++) {
            JSONObject s = ss.getJSONObject(i);
            String id = s.getString("id");
            JSONObject r = res.optJSONObject(id);
            if (r == null) r = new JSONObject();
            if (r.optBoolean("final") && !forzar) continue;
            if (s.getLong("cuando") > ahora || (!forzar && r.optLong("siguiente") > ahora)) continue;
            r.put("ultimo", ahora);
            String error = "";
            JSONArray nums = s.getJSONArray("nums");
            JSONObject premios = null;
            String estado = "";
            boolean fin = false;
            // 1) Navidad y Niño: servicio público de resultados por número
            String api = s.optString("api", "");
            if (!api.isEmpty()) {
                try {
                    JSONObject pr = new JSONObject();
                    int st = -1;
                    String cuerpo = "";
                    for (int k = 0; k < nums.length(); k++) {
                        String n = nums.getJSONObject(k).getString("num");
                        String t = get("https://api.elpais.com/ws/" + api + "?n=" + Integer.parseInt(n));
                        cuerpo = t.replaceAll("\\s+", " ").trim();
                        JSONObject j = new JSONObject(t.substring(t.indexOf('{'), t.lastIndexOf('}') + 1));
                        st = j.optInt("status", -1);
                        pr.put(n, j.optDouble("premio", 0));
                    }
                    if (st >= 2) { premios = pr; fin = st >= 4; estado = st >= 4 ? "Lista oficial" : "Sorteo terminado (lista provisional)"; }
                    else error = "El servicio de Lotería aún no tiene el resultado (estado " + st + "). Respuesta: " + (cuerpo.length() > 160 ? cuerpo.substring(0, 160) + "…" : cuerpo);
                } catch (Exception e) { error = "No responde el servicio de resultados (" + e.getClass().getSimpleName() + ")"; }
            }
            // 2) Jueves, sábado y extraordinarios: el canal RSS oficial dice si ya hay resultados y el 1er premio
            String primero = null;
            boolean rssFallo = false;
            if (premios == null && api.isEmpty()) {
                try { primero = primeroRss(s.getString("fecha")); }
                catch (Exception e) { rssFallo = true; }
                if (primero != null) r.put("primero", primero);
                else if (!rssFallo) error = "Loterías aún no ha publicado este sorteo";
            }
            // Con servicio de resultados (Navidad, Niño) solo cuenta como publicado si ya ha dado el premio
            boolean publicado = premios != null || primero != null || (api.isEmpty() && rssFallo);
            // 3) Con el sorteo publicado: la tabla completa de premios que publican las administraciones (sin Gemini)
            if (premios == null && api.isEmpty() && publicado) {
                TablaPremios tb = TablaPremios.buscar(s.getString("fecha"));
                if (tb != null) {
                    double precio = 0;
                    for (int k = 0; k < nums.length(); k++) precio = Math.max(precio, nums.getJSONObject(k).optDouble("imp", 20));
                    if (precio <= 0) precio = 20;
                    JSONObject pr = new JSONObject();
                    for (int k = 0; k < nums.length(); k++) {
                        String n = nums.getJSONObject(k).getString("num");
                        pr.put(n, tb.premio(n) * 20 / precio);   // como décimo de 20 € (igual que en la página)
                    }
                    premios = pr; fin = true; estado = "Comprobado con la tabla completa de premios";
                    error = "";
                } else if (primero != null) error = "La tabla completa de premios aún no está publicada";
            }
            // 4) Si no hay tabla: Gemini, como mucho una vez por hora y 4 veces por sorteo (para no gastar cupo)
            // Solo sorteos de la última semana: los antiguos no gastan el cupo de Gemini
            boolean reciente = ahora - s.getLong("cuando") < 7L * 24 * 3600 * 1000L;
            boolean tocaGemini = (forzar || (r.optInt("intentosGemini") < 4 && ahora - r.optLong("ultimoGemini") > 55 * 60 * 1000L)) && reciente;
            if (premios == null && !gem.isEmpty() && conCupo(c) && publicado && tocaGemini) {
                r.put("intentosGemini", r.optInt("intentosGemini") + 1);
                r.put("ultimoGemini", ahora);
                try {
                    double precio = 0;
                    StringBuilder lista = new StringBuilder();
                    for (int k = 0; k < nums.length(); k++) {
                        JSONObject n = nums.getJSONObject(k);
                        precio = Math.max(precio, n.optDouble("imp", 20));
                        if (k > 0) lista.append(", ");
                        lista.append(n.getString("num"));
                    }
                    String prompt = "Busca los resultados oficiales del sorteo de Lotería Nacional de España \"" + s.optString("nombre") + "\" celebrado el " + s.getString("fecha")
                            + (s.optString("sorteoNum").isEmpty() ? "" : " (sorteo " + s.optString("sorteoNum") + ")")
                            + (primero != null ? ". El primer premio oficial ha sido el " + primero : "")
                            + ". El décimo de ese sorteo cuesta " + fmt(precio) + " €. Para cada uno de estos números di el premio total en euros que cobra UN décimo, sumando todas las categorías (primer y segundo premio, aproximaciones, centenas, terminaciones o extracciones de cifras, reintegro): "
                            + lista + ". Responde SOLO con JSON {\"terminado\":true|false,\"resultados\":[{\"numero\":\"12345\",\"premio\":0}]}. Si el sorteo aún no se ha celebrado o no encuentras los resultados, terminado=false.";
                    JSONObject j = gemini(gem, modelo, prompt);
                    if (j.optBoolean("terminado")) {
                        JSONObject pr = new JSONObject();
                        JSONArray rs = j.optJSONArray("resultados");
                        for (int k = 0; rs != null && k < rs.length(); k++) {
                            JSONObject x = rs.getJSONObject(k);
                            String n = String.format(Locale.ROOT, "%05d", Integer.parseInt(x.optString("numero").replaceAll("\\D", "0")));
                            // Se guarda como premio de un décimo de 20 € (igual que en la página)
                            pr.put(n, precio > 0 ? x.optDouble("premio", 0) * 20 / precio : x.optDouble("premio", 0));
                        }
                        premios = pr; fin = true; estado = "Consultado con Gemini: confírmalo en la web oficial";
                    } else error = "Gemini aún no encuentra los resultados publicados";
                } catch (Exception e) {
                    String m = String.valueOf(e.getMessage());
                    if (m.contains("429")) {
                        java.util.Calendar cal = java.util.Calendar.getInstance();
                        cal.set(java.util.Calendar.HOUR_OF_DAY, 9); cal.set(java.util.Calendar.MINUTE, 5);
                        if (cal.getTimeInMillis() <= System.currentTimeMillis()) cal.add(java.util.Calendar.DAY_OF_MONTH, 1);
                        prefs(c).edit().putLong("sinCupoHasta", cal.getTimeInMillis()).apply();
                    }
                    error = m.contains("429") ? "Cupo gratis de Gemini gastado por hoy (se renueva hacia las 9:00)"
                          : m.contains("404") ? "Ningún modelo de Gemini disponible"
                          : m.matches(".*\\b(400|401|403)\\b.*") ? "Gemini no acepta la clave"
                          : "Gemini: " + m;
                }
            } else if (premios == null && publicado && gem.isEmpty() && api.isEmpty()) error = "Hay resultados, pero falta la clave de Gemini para comprobarlos todos";
            else if (premios == null && publicado && !reciente && api.isEmpty()) error = "Sorteo antiguo: confírmalo en la web oficial o pon el premio a mano";
            else if (premios == null && publicado && !gem.isEmpty() && !conCupo(c)) error = "Hay resultados, pero el cupo de Gemini está gastado hasta mañana a las 9:00";
            // Sin comprobación completa pero con el 1er premio oficial: avisar una vez con lo que se sabe
            if (premios == null && primero != null && !r.optBoolean("avisadoPrimero")) {
                StringBuilder pista = new StringBuilder();
                for (int k = 0; k < nums.length(); k++) {
                    String n = nums.getJSONObject(k).getString("num"), rel = relacion(n, primero);
                    if (rel != null) pista.append(n).append(": ").append(rel).append("\n");
                }
                String nombre = s.optString("nombre", "el sorteo");
                if (pista.length() > 0) notificar(c, id, "🎉 Puede que te haya tocado algo", nombre + " · 1er premio " + primero + "\n" + pista.toString().trim());
                else notificar(c, id, "Resultados del " + nombre, "1er premio: " + primero + ". Ninguno de tus números coincide con él. "
                        + (error.isEmpty() ? "Falta comprobar el 2º, las terminaciones y los reintegros." : error + "; mira el resto en la web oficial."));
                r.put("avisadoPrimero", true);
            }
            r.put("error", premios == null ? error : "");
            if (premios == null) {
                r.put("intentos", r.optInt("intentos") + 1);
                r.put("siguiente", ahora + REINTENTO);
                res.put(id, r);
                continue;
            }
            // Total ganado (cada décimo cobra en proporción a su precio)
            double total = 0;
            int decimos = 0;
            StringBuilder ganadores = new StringBuilder();
            for (int k = 0; k < nums.length(); k++) {
                JSONObject n = nums.getJSONObject(k);
                double p20 = premios.optDouble(n.getString("num"), 0), imp = n.optDouble("imp", 20);
                int cant = n.optInt("cant", 1);
                decimos += cant;
                double g = p20 * imp / 20 * cant;
                total += g;
                if (g > 0) ganadores.append(n.getString("num")).append(": ").append(fmt(g)).append(" €\n");
            }
            String clave = premios.toString();
            boolean cambio = !clave.equals(r.optString("premiosTxt"));
            r.put("premios", premios); r.put("premiosTxt", clave); r.put("estado", estado);
            r.put("final", fin); r.put("cuando", ahora);
            r.put("siguiente", fin ? 0 : ahora + REINTENTO);
            res.put(id, r);
            if (cambio || forzar) {
                String nombre = s.optString("nombre", "el sorteo");
                if (total > 0) notificar(c, id, "🎉 ¡Te ha tocado " + fmt(total) + " €!", nombre + "\n" + ganadores.toString().trim());
                else notificar(c, id, "Sin premio esta vez", nombre + ": " + decimos + (decimos == 1 ? " décimo comprobado" : " décimos comprobados") + ", no ha tocado nada.");
            }
        }
        prefs(c).edit().putString("resultados", res.toString()).apply();
    }

    // ---------- Utilidades ----------
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    static String fmt(double v) {
        NumberFormat f = NumberFormat.getNumberInstance(new Locale("es", "ES"));
        f.setMaximumFractionDigits(2);
        return f.format(v);
    }

    static String leer(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) o.write(b, 0, n);
        return o.toString("UTF-8");
    }

    static String get(String url) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MisDecimos");
        try (InputStream in = h.getInputStream()) { return leer(in); } finally { h.disconnect(); }
    }

    static JSONObject gemini(String clave, String propio, String prompt) throws Exception {
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray().put(new JSONObject().put("text", prompt)))))
                .put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())))
                .put("generationConfig", new JSONObject().put("temperature", 0));
        byte[] datos = body.toString().getBytes(StandardCharsets.UTF_8);
        String[] lista = propio.isEmpty() ? MODELOS : concat(propio, MODELOS);
        Exception ultimo = new Exception("sin modelo");
        for (String m : lista) {
            HttpURLConnection h = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + URLEncoder.encode(m, "UTF-8") + ":generateContent?key=" + URLEncoder.encode(clave, "UTF-8")).openConnection();
            h.setConnectTimeout(20000); h.setReadTimeout(90000);
            h.setRequestMethod("POST"); h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json");
            try (OutputStream o = h.getOutputStream()) { o.write(datos); }
            int code = h.getResponseCode();
            // 404: no existe; 429: cupo de ese modelo gastado (cada modelo tiene el suyo); 5xx: saturado
            if (code == 404 || code == 429 || code >= 500) {
                int prev = 0;
                try { prev = Integer.parseInt(ultimo.getMessage().replaceAll("\\D", "")); } catch (Exception ignored) { }
                if (prev == 0 || peso(code) >= peso(prev)) ultimo = new Exception("Gemini " + code);
                h.disconnect(); continue;
            }
            if (code != 200) { h.disconnect(); throw new Exception("Gemini " + code); }
            String t;
            try (InputStream in = h.getInputStream()) { t = leer(in); } finally { h.disconnect(); }
            JSONArray parts = new JSONObject(t).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) sb.append(parts.getJSONObject(i).optString("text"));
            return jsonCon(sb.toString(), "terminado");
        }
        throw ultimo;
    }

    /** El objeto JSON que contiene la clave pedida, aunque Gemini añada texto o citas alrededor. */
    static JSONObject jsonCon(String t, String clave) throws Exception {
        int i = t.indexOf("\"" + clave + "\"");
        int a = i < 0 ? t.indexOf('{') : t.lastIndexOf('{', i);
        if (a < 0) throw new Exception("respuesta sin datos: " + t.substring(0, Math.min(80, t.length())));
        int n = 0;
        boolean enStr = false;
        for (int k = a; k < t.length(); k++) {
            char ch = t.charAt(k);
            if (enStr) { if (ch == '\\') k++; else if (ch == '"') enStr = false; continue; }
            if (ch == '"') enStr = true;
            else if (ch == '{') n++;
            else if (ch == '}') { n--; if (n == 0) return new JSONObject(t.substring(a, k + 1)); }
        }
        throw new Exception("respuesta incompleta");
    }

    // ---------- Canal RSS oficial de Loterías (público, solo trae el 1er premio) ----------
    static final String[] MESES = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre", "noviembre", "diciembre"};

    /** El 1er premio del sorteo de ese día, o null si aún no está publicado. */
    static String primeroRss(String fecha) throws Exception {
        HttpURLConnection h = (HttpURLConnection) new URL("https://www.loteriasyapuestas.es/es/loteria-nacional/.formatoRSS").openConnection();
        h.setConnectTimeout(15000); h.setReadTimeout(20000);
        h.setRequestProperty("User-Agent", "MisDecimos/1.0 (lector RSS personal; Android)");
        h.setRequestProperty("Accept", "application/rss+xml, application/xml, text/xml");
        if (h.getResponseCode() != 200) { h.disconnect(); throw new Exception("RSS " + h.getResponseCode()); }
        String t;
        try (InputStream in = h.getInputStream()) { t = leer(in); } finally { h.disconnect(); }
        String[] f = fecha.split("-");
        String clave = "del " + f[2] + " de " + MESES[Integer.parseInt(f[1]) - 1] + " de " + f[0];
        for (String item : t.split("<item>")) {
            int ti = item.indexOf("<title>");
            if (ti < 0) continue;
            String titulo = item.substring(ti, item.indexOf("</title>", ti));
            if (!titulo.contains(clave)) continue;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("<strong>\\s*(\\d{1,5})\\s*</strong>").matcher(item);
            if (m.find()) return String.format(Locale.ROOT, "%05d", Integer.parseInt(m.group(1)));
        }
        return null;
    }

    /** Qué tiene que ver un número con el 1er premio (o null si nada). */
    static String relacion(String n, String p) {
        if (n.equals(p)) return "¡es el 1er premio!";
        int a = Integer.parseInt(n), b = Integer.parseInt(p);
        if ((a + 1) % 100000 == b || (b + 1) % 100000 == a) return "es el anterior o el posterior al 1er premio";
        if (n.substring(0, 3).equals(p.substring(0, 3))) return "está en la centena del 1er premio";
        if (n.endsWith(p.substring(1))) return "termina en las 4 últimas cifras del 1er premio";
        if (n.endsWith(p.substring(2))) return "termina en las 3 últimas cifras del 1er premio";
        if (n.endsWith(p.substring(3))) return "termina en las 2 últimas cifras del 1er premio";
        if (n.endsWith(p.substring(4))) return "termina igual que el 1er premio: tiene al menos el reintegro";
        return null;
    }

    static boolean conCupo(Context c) { return System.currentTimeMillis() > prefs(c).getLong("sinCupoHasta", 0); }

    static int peso(int c) { return c == 429 ? 3 : c >= 500 ? 2 : 1; }

    static String[] concat(String a, String[] b) {
        String[] r = new String[b.length + 1];
        r[0] = a;
        System.arraycopy(b, 0, r, 1, b.length);
        return r;
    }

    static void notificar(Context c, String id, String titulo, String texto) {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CANAL, "Resultados de los sorteos", NotificationManager.IMPORTANCE_HIGH));
            b = new Notification.Builder(c, CANAL);
        } else {
            b = new Notification.Builder(c).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
        }
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 23 ? PendingIntent.FLAG_IMMUTABLE : 0);
        b.setSmallIcon(android.R.drawable.star_on)
                .setContentTitle(titulo).setContentText(texto)
                .setStyle(new Notification.BigTextStyle().bigText(texto))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c, 1, open, flags));
        nm.notify(("premio-" + id).hashCode(), b.build());
    }

    /** Para que la página pueda leer cada resultado guardado. */
    static JSONObject todos(Context c) {
        try { return new JSONObject(resultados(c)); } catch (Exception e) { return new JSONObject(); }
    }

    @SuppressWarnings("unused")
    static Iterator<String> ids(Context c) { return todos(c).keys(); }
}
