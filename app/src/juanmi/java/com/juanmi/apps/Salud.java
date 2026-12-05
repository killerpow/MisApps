package com.juanmi.apps;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.health.connect.AggregateRecordsRequest;
import android.health.connect.AggregateRecordsResponse;
import android.health.connect.HealthConnectException;
import android.health.connect.HealthConnectManager;
import android.health.connect.InsertRecordsResponse;
import android.health.connect.LocalTimeRangeFilter;
import android.health.connect.ReadRecordsRequestUsingFilters;
import android.health.connect.ReadRecordsResponse;
import android.health.connect.datatypes.WeightRecord;
import android.health.connect.datatypes.BodyFatRecord;
import android.health.connect.datatypes.LeanBodyMassRecord;
import android.health.connect.datatypes.BoneMassRecord;
import android.health.connect.datatypes.BodyWaterMassRecord;
import android.health.connect.datatypes.BasalMetabolicRateRecord;
import android.health.connect.datatypes.HeightRecord;
import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.ActiveCaloriesBurnedRecord;
import android.health.connect.datatypes.DistanceRecord;
import android.health.connect.datatypes.units.Length;
import android.health.connect.datatypes.ExerciseSessionRecord;
import android.health.connect.datatypes.ExerciseSessionType;
import android.health.connect.datatypes.Metadata;
import android.health.connect.datatypes.Record;
import android.health.connect.datatypes.StepsRecord;
import android.health.connect.datatypes.units.Energy;
import android.os.Build;
import android.os.OutcomeReceiver;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/** Puente con Health Connect (Android 14+): leer pasos y guardar entrenamientos. */
public class Salud {
    static final int REQ = 77;
    static final String[] PERMISOS = {
            "android.permission.health.READ_STEPS",
            "android.permission.health.READ_DISTANCE",
            "android.permission.health.WRITE_EXERCISE",
            "android.permission.health.WRITE_ACTIVE_CALORIES_BURNED"
    };
    /** Peso (básculas): aparte, para no desconectar los pasos a quien aún no lo ha permitido. */
    static final String PESO = "android.permission.health.READ_WEIGHT";
    /** Composición corporal (básculas con bioimpedancia) y altura para el IMC. */
    static final String[] CUERPO = {
            "android.permission.health.READ_BODY_FAT",
            "android.permission.health.READ_LEAN_BODY_MASS",
            "android.permission.health.READ_BONE_MASS",
            "android.permission.health.READ_BODY_WATER_MASS",
            "android.permission.health.READ_BASAL_METABOLIC_RATE",
            "android.permission.health.READ_HEIGHT"
    };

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
        for (String p : PERMISOS)
            if (act.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return "sinpermiso";
        return "ok";
    }

    @JavascriptInterface
    public void pedirPermisos() {
        if (hc() == null) { js("window.saludPermisos&&window.saludPermisos('no')"); return; }
        List<String> l = new ArrayList<>(java.util.Arrays.asList(PERMISOS));
        l.add(PESO);
        l.addAll(java.util.Arrays.asList(CUERPO));
        String[] todos = l.toArray(new String[0]);
        act.runOnUiThread(() -> act.requestPermissions(todos, REQ));
    }

    /** Llamado desde MainActivity.onRequestPermissionsResult. */
    public void permisosResultado(int code) {
        if (code != REQ) return;
        js("window.saludPermisos&&window.saludPermisos(" + JSONObject.quote(estado()) + ")");
    }

    /** Pasos totales de un día (yyyy-mm-dd). Responde con window.saludPasos(dia, pasos). */
    @JavascriptInterface
    public void leerPasos(String dia) {
        HealthConnectManager m = hc();
        if (m == null) return;
        try {
            // El día entero en hora local, igual que lo cuenta la pantalla de Health Connect
            LocalDate d = LocalDate.parse(dia);
            LocalTimeRangeFilter f = new LocalTimeRangeFilter.Builder()
                    .setStartTime(d.atStartOfDay()).setEndTime(d.plusDays(1).atStartOfDay()).build();
            AggregateRecordsRequest<Long> req = new AggregateRecordsRequest.Builder<Long>(f)
                    .addAggregationType(StepsRecord.STEPS_COUNT_TOTAL).build();
            m.aggregate(req, act.getMainExecutor(), new OutcomeReceiver<AggregateRecordsResponse<Long>, HealthConnectException>() {
                @Override public void onResult(AggregateRecordsResponse<Long> r) {
                    Long n = r.get(StepsRecord.STEPS_COUNT_TOTAL);
                    js("window.saludPasos&&window.saludPasos(" + JSONObject.quote(dia) + "," + (n == null ? 0 : n) + ")");
                }
                @Override public void onError(HealthConnectException e) {
                    js("window.saludError&&window.saludError(" + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        } catch (Throwable t) {
            js("window.saludError&&window.saludError(" + JSONObject.quote(String.valueOf(t.getMessage())) + ")");
        }
    }

    /** Distancia total de un día en metros. Responde con window.saludKm(dia, metros). */
    @JavascriptInterface
    public void leerDistancia(String dia) {
        HealthConnectManager m = hc();
        if (m == null) return;
        if (act.checkSelfPermission("android.permission.health.READ_DISTANCE") != PackageManager.PERMISSION_GRANTED) return;
        try {
            LocalDate d = LocalDate.parse(dia);
            LocalTimeRangeFilter f = new LocalTimeRangeFilter.Builder()
                    .setStartTime(d.atStartOfDay()).setEndTime(d.plusDays(1).atStartOfDay()).build();
            AggregateRecordsRequest<Length> req = new AggregateRecordsRequest.Builder<Length>(f)
                    .addAggregationType(DistanceRecord.DISTANCE_TOTAL).build();
            m.aggregate(req, act.getMainExecutor(), new OutcomeReceiver<AggregateRecordsResponse<Length>, HealthConnectException>() {
                @Override public void onResult(AggregateRecordsResponse<Length> r) {
                    Length l = r.get(DistanceRecord.DISTANCE_TOTAL);
                    js("window.saludKm&&window.saludKm(" + JSONObject.quote(dia) + "," + (l == null ? 0 : l.getInMeters()) + ")");
                }
                @Override public void onError(HealthConnectException e) { }
            });
        } catch (Throwable ignored) { }
    }

    private static int tipo(String t) {
        switch (t == null ? "" : t) {
            case "fuerza": return ExerciseSessionType.EXERCISE_SESSION_TYPE_STRENGTH_TRAINING;
            case "spin": return ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING_STATIONARY;
            case "futbol": case "futbol7": return ExerciseSessionType.EXERCISE_SESSION_TYPE_SOCCER;
            case "tenis": return ExerciseSessionType.EXERCISE_SESSION_TYPE_TENNIS;
            case "correr": return ExerciseSessionType.EXERCISE_SESSION_TYPE_RUNNING;
            case "caminar": return ExerciseSessionType.EXERCISE_SESSION_TYPE_WALKING;
            case "bici": return ExerciseSessionType.EXERCISE_SESSION_TYPE_BIKING;
            case "natacion": return ExerciseSessionType.EXERCISE_SESSION_TYPE_SWIMMING_POOL;
            case "baloncesto": return ExerciseSessionType.EXERCISE_SESSION_TYPE_BASKETBALL;
            case "senderismo": return ExerciseSessionType.EXERCISE_SESSION_TYPE_HIKING;
            case "baile": return ExerciseSessionType.EXERCISE_SESSION_TYPE_DANCING;
            case "boxeo": return ExerciseSessionType.EXERCISE_SESSION_TYPE_BOXING;
            default: return ExerciseSessionType.EXERCISE_SESSION_TYPE_OTHER_WORKOUT;
        }
    }

    /**
     * Guarda un entrenamiento. JSON: {id, fin (ms), min, kcal, titulo, tipo}.
     * Responde con window.saludGuardado(id, ok).
     */
    @JavascriptInterface
    public void guardarEjercicio(String json) {
        HealthConnectManager m = hc();
        if (m == null) return;
        String id = "";
        try {
            JSONObject o = new JSONObject(json);
            id = o.optString("id");
            final String fid = id;
            Instant fin = Instant.ofEpochMilli(o.getLong("fin"));
            Instant ini = fin.minusSeconds(Math.max(1, o.optInt("min", 1)) * 60L);
            List<Record> rs = new ArrayList<>();
            rs.add(new ExerciseSessionRecord.Builder(
                    new Metadata.Builder().setClientRecordId("jb-s-" + id).build(), ini, fin, tipo(o.optString("tipo")))
                    .setTitle(o.optString("titulo", "Entrenamiento"))
                    .build());
            double kcal = o.optDouble("kcal", 0);
            if (kcal > 0) rs.add(new ActiveCaloriesBurnedRecord.Builder(
                    new Metadata.Builder().setClientRecordId("jb-c-" + id).build(), ini, fin, Energy.fromCalories(kcal * 1000)).build());
            m.insertRecords(rs, act.getMainExecutor(), new OutcomeReceiver<InsertRecordsResponse, HealthConnectException>() {
                @Override public void onResult(InsertRecordsResponse r) {
                    js("window.saludGuardado&&window.saludGuardado(" + JSONObject.quote(fid) + ",true)");
                }
                @Override public void onError(HealthConnectException e) {
                    js("window.saludGuardado&&window.saludGuardado(" + JSONObject.quote(fid) + ",false," + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        } catch (Throwable t) {
            js("window.saludGuardado&&window.saludGuardado(" + JSONObject.quote(id) + ",false," + JSONObject.quote(String.valueOf(t.getMessage())) + ")");
        }
    }

    @JavascriptInterface
    public boolean pesoPermitido() {
        return hc() != null && act.checkSelfPermission(PESO) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Pesos guardados en Health Connect desde 'desde' (ms) hasta ahora, de cualquier app (báscula, Samsung Health...).
     * Responde con window.saludPesos([{t: ms, d: 'yyyy-mm-dd', kg, app}]).
     */
    @JavascriptInterface
    public void leerPesos(double desde) {
        HealthConnectManager m = hc();
        if (m == null || !pesoPermitido()) return;
        try {
            ReadRecordsRequestUsingFilters<WeightRecord> req = new ReadRecordsRequestUsingFilters.Builder<>(WeightRecord.class)
                    .setTimeRangeFilter(new TimeInstantRangeFilter.Builder()
                            .setStartTime(Instant.ofEpochMilli((long) desde)).setEndTime(Instant.now().plusSeconds(60)).build())
                    .setPageSize(1000).build();
            m.readRecords(req, act.getMainExecutor(), new OutcomeReceiver<ReadRecordsResponse<WeightRecord>, HealthConnectException>() {
                @Override public void onResult(ReadRecordsResponse<WeightRecord> r) {
                    try {
                        JSONArray a = new JSONArray();
                        for (WeightRecord w : r.getRecords()) {
                            Instant t = w.getTime();
                            a.put(new JSONObject().put("t", t.toEpochMilli())
                                    .put("d", t.atZone(ZoneId.systemDefault()).toLocalDate().toString())
                                    .put("kg", w.getWeight().getInGrams() / 1000.0)
                                    .put("app", w.getMetadata().getDataOrigin().getPackageName()));
                        }
                        js("window.saludPesos&&window.saludPesos(" + a + ")");
                    } catch (Throwable ignored) { }
                }
                @Override public void onError(HealthConnectException e) {
                    js("window.saludPesosError&&window.saludPesosError(" + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        } catch (Throwable t) {
            js("window.saludPesosError&&window.saludPesosError(" + JSONObject.quote(String.valueOf(t.getMessage())) + ")");
        }
    }

    private interface Valor<T> { double de(T r); Instant hora(T r); }

    private <T extends Record> void leerTipo(HealthConnectManager m, Class<T> c, String permiso, String nombre, long desde, Valor<T> v) {
        if (act.checkSelfPermission(permiso) != PackageManager.PERMISSION_GRANTED) {
            js("window.saludCuerpo&&window.saludCuerpo(" + JSONObject.quote(nombre) + ",null)");
            return;
        }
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
                        js("window.saludCuerpo&&window.saludCuerpo(" + JSONObject.quote(nombre) + "," + a + ")");
                    } catch (Throwable ignored) { }
                }
                @Override public void onError(HealthConnectException e) {
                    js("window.saludCuerpo&&window.saludCuerpo(" + JSONObject.quote(nombre) + ",null," + JSONObject.quote(String.valueOf(e.getMessage())) + ")");
                }
            });
        } catch (Throwable t) {
            js("window.saludCuerpo&&window.saludCuerpo(" + JSONObject.quote(nombre) + ",null," + JSONObject.quote(String.valueOf(t.getMessage())) + ")");
        }
    }

    /** Composición corporal desde 'desde' (ms). Responde con window.saludCuerpo(tipo, [{t, d, v}]) por cada tipo. */
    @JavascriptInterface
    public void leerCuerpo(double desde) {
        HealthConnectManager m = hc();
        if (m == null) return;
        long d = (long) desde;
        leerTipo(m, BodyFatRecord.class, CUERPO[0], "grasa", d, new Valor<BodyFatRecord>() {
            public double de(BodyFatRecord r) { return r.getPercentage().getValue(); }
            public Instant hora(BodyFatRecord r) { return r.getTime(); } });
        leerTipo(m, LeanBodyMassRecord.class, CUERPO[1], "magra", d, new Valor<LeanBodyMassRecord>() {
            public double de(LeanBodyMassRecord r) { return r.getMass().getInGrams() / 1000.0; }
            public Instant hora(LeanBodyMassRecord r) { return r.getTime(); } });
        leerTipo(m, BoneMassRecord.class, CUERPO[2], "hueso", d, new Valor<BoneMassRecord>() {
            public double de(BoneMassRecord r) { return r.getMass().getInGrams() / 1000.0; }
            public Instant hora(BoneMassRecord r) { return r.getTime(); } });
        leerTipo(m, BodyWaterMassRecord.class, CUERPO[3], "agua", d, new Valor<BodyWaterMassRecord>() {
            public double de(BodyWaterMassRecord r) { return r.getBodyWaterMass().getInGrams() / 1000.0; }
            public Instant hora(BodyWaterMassRecord r) { return r.getTime(); } });
        leerTipo(m, BasalMetabolicRateRecord.class, CUERPO[4], "basal", d, new Valor<BasalMetabolicRateRecord>() {
            public double de(BasalMetabolicRateRecord r) { return r.getBasalMetabolicRate().getInWatts() * 20.6362; }
            public Instant hora(BasalMetabolicRateRecord r) { return r.getTime(); } });
        // La altura casi nunca cambia: se busca en los últimos 10 años
        leerTipo(m, HeightRecord.class, CUERPO[5], "altura", System.currentTimeMillis() - 3650L * 86400000L, new Valor<HeightRecord>() {
            public double de(HeightRecord r) { return r.getHeight().getInMeters(); }
            public Instant hora(HeightRecord r) { return r.getTime(); } });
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
