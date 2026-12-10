package com.juanmi.apps;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Pantalla de la alarma (solo los botones: el sonido lo lleva AlarmaServicio). */
public class AlarmaActividad extends Activity {
    static volatile AlarmaActividad viva;
    private TextView reloj, nombre, estado;
    private Button bp;
    private final Handler h = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (AlarmaServicio.vivo == null) { finish(); return; }
        viva = this;
        construir();
        refrescar();
        h.post(tic);
    }

    private final Runnable tic = new Runnable() {
        @Override public void run() {
            if (reloj != null) reloj.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date()));
            if (AlarmaServicio.vivo == null) { finish(); return; }
            h.postDelayed(this, 5000);
        }
    };

    private Button boton(String txt, int fondo, int color) {
        Button bt = new Button(this);
        bt.setText(txt);
        bt.setTextSize(22);
        bt.setAllCaps(false);
        bt.setTextColor(color);
        GradientDrawable g = new GradientDrawable();
        g.setColor(fondo);
        g.setCornerRadius(48);
        bt.setBackground(g);
        bt.setPadding(30, 34, 30, 34);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 24, 0, 0);
        bt.setLayoutParams(lp);
        return bt;
    }

    private TextView texto(float sp, int color) {
        TextView t = new TextView(this);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private void construir() {
        // Apagar ARRIBA (y hay que mantenerlo pulsado), Posponer ABAJO y grande: así no se apaga sin querer medio dormido
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(48, 70, 48, 70);
        l.setBackgroundColor(Color.rgb(11, 18, 32));

        Button ba = boton("⏹ Mantén pulsado para apagar", Color.rgb(251, 191, 36), Color.rgb(31, 21, 0));
        ba.setTextSize(18);
        ba.setTypeface(Typeface.DEFAULT_BOLD);
        { int alto = getResources().getDisplayMetrics().heightPixels; float dp = getResources().getDisplayMetrics().density;
          ((LinearLayout.LayoutParams) ba.getLayoutParams()).setMargins(0, Math.max((int) (140 * dp), alto / 8), 0, 0); }
        ba.setOnClickListener(v -> { ba.setText("👆 Déjalo pulsado un momento"); h.postDelayed(() -> ba.setText("⏹ Mantén pulsado para apagar"), 2500); });
        ba.setOnLongClickListener(v -> { AlarmaServicio.enviar(this, AlarmaServicio.ACC_APAGAR, null); return true; });
        l.addView(ba);

        LinearLayout centro = new LinearLayout(this);
        centro.setOrientation(LinearLayout.VERTICAL);
        centro.setGravity(Gravity.CENTER);
        centro.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        TextView ic = texto(64, Color.WHITE);
        ic.setText("⏰");
        centro.addView(ic);
        reloj = texto(84, Color.WHITE);
        reloj.setTypeface(Typeface.DEFAULT_BOLD);
        centro.addView(reloj);
        nombre = texto(26, Color.rgb(226, 232, 240));
        centro.addView(nombre);
        estado = texto(16, Color.rgb(148, 163, 184));
        estado.setPadding(0, 16, 0, 0);
        centro.addView(estado);
        l.addView(centro);

        bp = boton("😴 Posponer", Color.rgb(59, 130, 246), Color.WHITE);
        bp.setTextSize(28);
        bp.setTypeface(Typeface.DEFAULT_BOLD);
        bp.setPadding(30, 90, 30, 90);
        ((LinearLayout.LayoutParams) bp.getLayoutParams()).setMargins(0, 0, 0, 0);
        bp.setOnClickListener(v -> AlarmaServicio.enviar(this, AlarmaServicio.ACC_POSPONER, null));
        l.addView(bp);
        setContentView(l);
    }

    void refrescar() {
        runOnUiThread(() -> {
            AlarmaServicio s = AlarmaServicio.vivo;
            if (s == null) { finish(); return; }
            JSONObject a = s.a;
            nombre.setText(a.optString("nombre", "").isEmpty() ? "Alarma" : a.optString("nombre"));
            estado.setText(AlarmaServicio.estado);
            bp.setText("😴 Posponer " + Math.max(1, a.optInt("pos", 10)) + " min");
        });
    }

    @Override public void onBackPressed() { /* se quita con Apagar o Posponer */ }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) && AlarmaServicio.vivo != null) {
            String t = AlarmaServicio.vivo.a.optString("tipo", "tono");
            if (!"spotify".equals(t) && !"app".equals(t)) { AlarmaServicio.enviar(this, AlarmaServicio.ACC_POSPONER, null); return true; }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onDestroy() { super.onDestroy(); h.removeCallbacksAndMessages(null); if (viva == this) viva = null; }
}
