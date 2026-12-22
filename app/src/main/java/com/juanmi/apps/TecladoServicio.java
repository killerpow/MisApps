package com.juanmi.apps;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.inputmethodservice.InputMethodService;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;

import org.json.JSONObject;

/**
 * Teclado propio (Mi Teclado). Los colores, el tamaño y la vibración se leen de
 * los ajustes guardados desde la pantalla de la app (SharedPreferences "teclado").
 */
public class TecladoServicio extends InputMethodService {

    private static final String[][] LETRAS = {
            {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"},
            {"a", "s", "d", "f", "g", "h", "j", "k", "l", "ñ"},
            {"z", "x", "c", "v", "b", "n", "m"}
    };
    private static final String[][] SIMBOLOS = {
            {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"},
            {"@", "#", "€", "%", "&", "-", "+", "(", ")", "/"},
            {".", ",", "?", "!", "'", ":", ";"}
    };
    private static final String[] NUMEROS = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"};

    private LinearLayout raiz;
    private boolean mayus = false;
    private boolean simbolos = false;

    /** Guarda los ajustes (JSON) para que el teclado los lea. */
    public static void guardarAjustes(Context c, String json) {
        c.getSharedPreferences("teclado", Context.MODE_PRIVATE).edit().putString("json", json).apply();
    }

    /** Devuelve los ajustes guardados como JSON. */
    public static String leerAjustes(Context c) {
        return c.getSharedPreferences("teclado", Context.MODE_PRIVATE).getString("json", "{}");
    }

    private JSONObject ajustes() {
        try {
            SharedPreferences p = getSharedPreferences("teclado", Context.MODE_PRIVATE);
            return new JSONObject(p.getString("json", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    @Override
    public View onCreateInputView() {
        raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        pintar();
        return raiz;
    }

    @Override
    public void onStartInputView(android.view.inputmethod.EditorInfo info, boolean reiniciar) {
        super.onStartInputView(info, reiniciar);
        if (raiz != null) pintar(); // recoge los cambios de ajustes
    }

    private void pintar() {
        JSONObject a = ajustes();
        raiz.removeAllViews();
        int fondo1 = color(a, "fondo", "#1f2937");
        int fondo2 = a.optBoolean("degradado", false) ? color(a, "fondo2", "#000000") : fondo1;
        GradientDrawable fondo = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{fondo1, fondo2});
        raiz.setBackground(fondo);
        raiz.setPadding(dp(3), dp(6), dp(3), dp(6));

        if (a.optBoolean("numeros", false) && !simbolos) fila(a, NUMEROS, null);
        String[][] filas = simbolos ? SIMBOLOS : LETRAS;
        for (int f = 0; f < 2; f++) fila(a, filas[f], null);

        // tercera fila: Mayús (o ABC) + letras/símbolos + borrar
        LinearLayout fila3 = nuevaFila(a);
        if (!simbolos) fila3.addView(tecla(a, mayus ? "⇧" : "⇧", 1.5f, () -> { mayus = !mayus; pintar(); }));
        else fila3.addView(tecla(a, "=\\<", 1.5f, () -> { }));
        for (String t : filas[2]) fila3.addView(tecla(a, t, 1f, () -> escribir(t)));
        fila3.addView(tecla(a, "⌫", 1.5f, this::borrar));
        raiz.addView(fila3);

        // cuarta fila: ?123 / ABC, coma, espacio, punto, intro
        LinearLayout fila4 = nuevaFila(a);
        fila4.addView(tecla(a, simbolos ? "ABC" : "?123", 1.5f, () -> { simbolos = !simbolos; pintar(); }));
        fila4.addView(tecla(a, ",", 1f, () -> escribir(",")));
        fila4.addView(tecla(a, " ", 4f, () -> escribir(" ")));
        fila4.addView(tecla(a, ".", 1f, () -> escribir(".")));
        fila4.addView(tecla(a, "↵", 2.5f, this::intro));
        raiz.addView(fila4);
    }

    private void fila(JSONObject a, String[] teclas, Runnable extra) {
        LinearLayout f = nuevaFila(a);
        for (String t : teclas) {
            String texto = (!simbolos && mayus) ? t.toUpperCase() : t;
            f.addView(tecla(a, texto, 1f, () -> escribir(texto)));
        }
        raiz.addView(f);
    }

    private LinearLayout nuevaFila(JSONObject a) {
        LinearLayout f = new LinearLayout(this);
        f.setOrientation(LinearLayout.HORIZONTAL);
        f.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(a.optInt("altura", 48))));
        return f;
    }

    private Button tecla(JSONObject a, String texto, float peso, Runnable accion) {
        Button b = new Button(this);
        b.setText(texto);
        b.setAllCaps(false);
        b.setTextColor(color(a, "texto", "#ffffff"));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, a.optInt("tamano", 18));
        b.setPadding(0, 0, 0, 0);
        b.setMinWidth(0);
        b.setMinHeight(0);
        GradientDrawable g = new GradientDrawable();
        g.setColor(color(a, "tecla", "#374151"));
        g.setCornerRadius(dp(a.optInt("radio", 8)));
        int grosor = a.optInt("grosor", 0);
        if (grosor > 0) g.setStroke(dp(grosor), color(a, "borde", "#ffffff"));
        b.setBackground(g);
        int brillo = a.optInt("brillo", 0);
        if (brillo > 0) b.setShadowLayer(dp(brillo), 0, 0, color(a, "texto", "#ffffff"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, peso);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            vibrar(a);
            accion.run();
        });
        return b;
    }

    private void escribir(String t) {
        if (getCurrentInputConnection() != null) getCurrentInputConnection().commitText(t, 1);
        if (mayus && !simbolos) { mayus = false; pintar(); }
    }

    private void borrar() {
        if (getCurrentInputConnection() != null) getCurrentInputConnection().deleteSurroundingText(1, 0);
    }

    private void intro() {
        sendDefaultEditorAction(true);
    }

    private void vibrar(JSONObject a) {
        if (!a.optBoolean("vibra", true)) return;
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        int ms = a.optInt("intensidad", 20);
        if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        else v.vibrate(ms);
    }

    private int color(JSONObject a, String clave, String defecto) {
        try {
            return Color.parseColor(a.optString(clave, defecto));
        } catch (IllegalArgumentException e) {
            return Color.parseColor(defecto);
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
