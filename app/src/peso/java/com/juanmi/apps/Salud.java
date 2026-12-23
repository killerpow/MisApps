package com.juanmi.apps;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.ReadRecordsRequestUsingFilters;
import android.health.connect.ReadRecordsResponse;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.BodyFatRecord;
import android.health.connect.datatypes.Record;
import android.health.connect.datatypes.WeightRecord;
import android.os.Build;
import android.os.OutcomeReceiver;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.ZoneId;

/** Puente con Health Connect (Android 14+) para Mi Peso: lee peso y grasa corporal de la báscula. */
public class Salud {
    static final int REQ = 78;
    static final String PESO = "android.permission.health.READ_WEIGHT";
    static final String GRASA = "android.permission.health.READ_BODY_FAT";

    private final Activity act;
    private final WebView web;

    public Salud(Activity act, WebView web) {
        this.act = act;
        this.web = web;
    }

    private HealthConnectManager hc() {
        if (Build.VERSION.SDK_INT < 34) return null;
        try { return act.getSystemService(HealthConnectManager.class); } catch (Throwable t) { return null; }
    }

    private void js(String code) {
        act.runOnUiThread(() -> web.evaluateJavascript(code, null));
    }

    /** "ok", "sinpermiso" o "no" (móvil sin Health Connect integrado). */
    @JavascriptInterface
    public String estado() {
        if (hc() == null) return "no";
        return pesoPermitido() ? "ok" : "sinpermiso";
    }

    @JavascriptInterface
    public boolean pesoPermitido() {
        return hc() != null && act.checkSelfPermission(PESO) == PackageManager.PERMISSION_GRANTED;
    }

    @JavascriptInterface
    public void pedirPermisos() {
        if (hc() == null) { js("window.saludPermisos&&window.saludPermisos('no')"); return; }
        String[] todos = {PESO, GRASA};
        act.runOnUiThread(() -> act.requestPermissions(todos, REQ));
    }

    /** Llamado desde MainActivity.onRequestPermissionsResult. */
    public void permisosResultado(int code) {
        if (code != REQ) return;
        js("window.saludPermisos&&window.saludPermisos(" + JSONObject.quote(estado()) + ")");
    }

    /** Pesos de Health Connect desde 'desde' (ms), de cualquier app. Responde con window.saludPesos([{t, d, kg}]). */
    @JavascriptInterface
    public void leerPesos(double desde) {
        HealthConnectManager m = hc();
        if (m == null || !pesoPermitido()) return;
        leer(m, WeightRecord.class, "saludPesos", (long) desde, new Valor<WeightRecord>() {
            public double de(WeightRecord r) { return r.getWeight().getInGrams() / 1000.0; }
            public Instant hora(WeightRecord r) { return r.getTime(); } });
    }

    /** Grasa corporal (%) desde 'desde' (ms). Responde con window.saludGrasa([{t, d, v}]). */
    @JavascriptInterface
    public void leerGrasa(double desde) {
        HealthConnectManager m = hc();
        if (m == null || act.checkSelfPermission(GRASA) != PackageManager.PERMISSION_GRANTED) return;
        leer(m, BodyFatRecord.class, "saludGrasa", (long) desde, new Valor<BodyFatRecord>() {
            public double de(BodyFatRecord r) { return r.getPercentage().getValue(); }
            public Instant hora(BodyFatRecord r) { return r.getTime(); } });
    }

    /** Valor y hora de un registro de Health Connect. */
    private interface Valor<T> { double de(T r); Instant hora(T r); }

    private <T extends Record> void leer(HealthConnectManager m, Class<T> c, String callback, long desde, Valor<T> v) {
        try {
            ReadRecordsRequestUsingFilters<T> req = new ReadRecordsRequestUsingFilters.Builder<>(c)
                    .setTimeRangeFilter(new TimeInstantRangeFilter.Builder()
                            .setStartTime(Instant.ofEpochMilli(desde)).setEndTime(Instant.now().plusSeconds(60)).build())
                    .setPageSize(1000).build();
            m.readRecords(req, act.getMainExecutor(), new OutcomeReceiver<ReadRecordsResponse<T>, HealthConnectException>() {
                @Override public void onResult(ReadRecordsResponse<T> r) {
                    try {
                        JSONArray a = new JSONArray();
                        for (T x : r.getRecords()) {
                            Instant t = v.hora(x);
                            a.put(new JSONObject().put("t", t.toEpochMilli())
                                    .put("d", t.atZone(ZoneId.systemDefault()).toLocalDate().toString())
                                    .put("v", v.de(x)));
                        }
                        js("window." + callback + "&&window." + callback + "(" + a + ")");
                    } catch (Throwable ignored) { }
                }
                @Override public void onError(HealthConnectException e) {
                    js("window.saludError&&window.saludError(" + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        } catch (Throwable t) {
            js("window.saludError&&window.saludError(" + JSONObject.quote(String.valueOf(t.getMessage())) + ")");
        }
    }

    /** Abre los ajustes de Health Connect. */
    @JavascriptInterface
    public void abrirAjustes() {
        act.runOnUiThread(() -> {
            try {
                act.startActivity(new android.content.Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
                        .putExtra(android.content.Intent.EXTRA_PACKAGE_NAME, act.getPackageName()));
            } catch (Throwable t) {
                try { act.startActivity(new android.content.Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")); } catch (Throwable ignored) {}
            }
        });
    }
}
