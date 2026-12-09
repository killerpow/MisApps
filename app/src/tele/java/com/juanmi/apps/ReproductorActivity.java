package com.juanmi.apps;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Reproductor a pantalla completa. En directo: arriba/abajo (o CH+/CH−) cambia de canal. En películas: izquierda/derecha avanza o retrocede. */
public class ReproductorActivity extends Activity {
    private ExoPlayer player;
    private PlayerView vista;
    private TextView info, aviso;
    private LinearLayout caja;
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean directo;
    private final List<String> ids = new ArrayList<>(), nombres = new ArrayList<>(), subs = new ArrayList<>();
    private int reintentos = 0;
    private String numeroTecleado = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        pantallaCompleta();

        FrameLayout raiz = new FrameLayout(this);
        raiz.setBackgroundColor(Color.BLACK);
        vista = new PlayerView(this);
        vista.setKeepScreenOn(true);
        raiz.addView(vista, new FrameLayout.LayoutParams(-1, -1));

        caja = new LinearLayout(this);
        caja.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable fondo = new GradientDrawable();
        fondo.setColor(0xCC0B0B12);
        fondo.setCornerRadius(dp(16));
        caja.setBackground(fondo);
        caja.setPadding(dp(18), dp(12), dp(18), dp(12));
        info = new TextView(this);
        info.setTextColor(Color.WHITE);
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        info.setTypeface(Typeface.DEFAULT_BOLD);
        caja.addView(info);
        aviso = new TextView(this);
        aviso.setTextColor(0xFFB8B8C8);
        aviso.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        caja.addView(aviso);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMargins(dp(24), dp(24), dp(24), dp(24));
        raiz.addView(caja, lp);
        caja.setVisibility(View.GONE);
        setContentView(raiz);

        String json = Tele.pendiente;
        if (json == null) { finish(); return; }
        try {
            JSONObject o = new JSONObject(json);
            directo = "live".equals(o.optString("tipo"));
            JSONArray l = o.getJSONArray("lista");
            int ini = Math.max(0, Math.min(o.optInt("i", 0), l.length() - 1));
            long pos = o.optLong("pos", 0);
            String ua = o.optString("ua", "VLC/3.0.20 LibVLC/3.0.20");

            DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
                    .setUserAgent(ua).setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(15000).setReadTimeoutMs(20000);
            player = new ExoPlayer.Builder(this).setMediaSourceFactory(new DefaultMediaSourceFactory(this).setDataSourceFactory(http)).build();
            vista.setPlayer(player);
            vista.setShowNextButton(directo);
            vista.setShowPreviousButton(directo);
            vista.setShowFastForwardButton(!directo);
            vista.setShowRewindButton(!directo);
            vista.setControllerShowTimeoutMs(3500);

            List<MediaItem> items = new ArrayList<>();
            for (int k = 0; k < l.length(); k++) {
                JSONObject c = l.getJSONObject(k);
                ids.add(c.optString("id"));
                nombres.add(c.optString("n"));
                subs.add(c.optString("sub"));
                items.add(new MediaItem.Builder().setUri(Uri.parse(c.optString("u"))).setMediaId(c.optString("id"))
                        .setMediaMetadata(new MediaMetadata.Builder().setTitle(c.optString("n")).build()).build());
            }
            player.setMediaItems(items, ini, directo ? 0 : pos);
            player.addListener(new Player.Listener() {
                @Override public void onMediaItemTransition(MediaItem m, int reason) { reintentos = 0; mostrarInfo(); }
                @Override public void onPlayerError(PlaybackException e) {
                    if (reintentos < 2) {           // los directos se cortan a veces: se vuelve a intentar
                        reintentos++;
                        aviso("Reconectando…");
                        h.postDelayed(() -> { if (player != null) { player.prepare(); player.play(); } }, 1500);
                    } else aviso("No se puede reproducir" + (directo ? " este canal. Prueba otro (↑ ↓)." : ". Prueba más tarde."));
                }
                @Override public void onPlaybackStateChanged(int st) {
                    if (st == Player.STATE_READY) { reintentos = 0; if (!directo) ocultarLuego(); }
                    if (st == Player.STATE_ENDED && !directo) terminar();
                }
            });
            player.prepare();
            player.play();
            mostrarInfo();
        } catch (Exception e) {
            aviso("No se pudo abrir: " + e.getMessage());
        }
    }

    private void mostrarInfo() {
        if (player == null) return;
        int i = player.getCurrentMediaItemIndex();
        if (i < 0 || i >= nombres.size()) return;
        info.setText((directo ? (i + 1) + "  " : "") + nombres.get(i));
        String s = subs.get(i);
        aviso.setText(s == null ? "" : s);
        aviso.setVisibility(s == null || s.isEmpty() ? View.GONE : View.VISIBLE);
        caja.setVisibility(View.VISIBLE);
        ocultarLuego();
    }

    private void aviso(String t) {
        aviso.setText(t);
        aviso.setVisibility(View.VISIBLE);
        caja.setVisibility(View.VISIBLE);
        h.removeCallbacksAndMessages("ocultar");
    }

    private void ocultarLuego() {
        h.removeCallbacksAndMessages("ocultar");
        h.postAtTime(() -> caja.setVisibility(View.GONE), "ocultar", android.os.SystemClock.uptimeMillis() + 4000);
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getAction() != KeyEvent.ACTION_DOWN || player == null) return super.dispatchKeyEvent(e);
        int k = e.getKeyCode();
        if (directo && !vista.isControllerFullyVisible()) {
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_PAGE_UP) { cambiar(-1); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_CHANNEL_DOWN || k == KeyEvent.KEYCODE_PAGE_DOWN) { cambiar(1); return true; }
            if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9) {     // teclear el número del canal
                numeroTecleado += (char) ('0' + (k - KeyEvent.KEYCODE_0));
                aviso("Canal " + numeroTecleado);
                h.removeCallbacksAndMessages("num");
                h.postAtTime(() -> {
                    try { int n = Integer.parseInt(numeroTecleado) - 1; if (n >= 0 && n < player.getMediaItemCount()) player.seekTo(n, 0); } catch (Exception ignored) {}
                    numeroTecleado = "";
                }, "num", android.os.SystemClock.uptimeMillis() + 1300);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_INFO) { mostrarInfo(); vista.showController(); return true; }
        }
        if (!directo && !vista.isControllerFullyVisible()) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) { player.seekTo(Math.max(0, player.getCurrentPosition() - 10000)); vista.showController(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) { player.seekTo(player.getCurrentPosition() + 30000); vista.showController(); return true; }
        }
        if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            if (player.isPlaying()) player.pause(); else player.play();
            vista.showController();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void cambiar(int d) {
        int n = player.getMediaItemCount();
        if (n == 0) return;
        int i = (player.getCurrentMediaItemIndex() + d + n) % n;
        player.seekTo(i, 0);
        player.play();
    }

    @Override
    public void onBackPressed() {
        if (vista.isControllerFullyVisible()) { vista.hideController(); return; }
        terminar();
    }

    private boolean terminado = false;
    private void terminar() {
        if (terminado) return;
        terminado = true;
        try {
            JSONObject r = new JSONObject();
            if (player != null) {
                int i = player.getCurrentMediaItemIndex();
                r.put("i", i).put("id", i >= 0 && i < ids.size() ? ids.get(i) : "")
                 .put("pos", player.getCurrentPosition()).put("dur", Math.max(0, player.getDuration()))
                 .put("fin", player.getPlaybackState() == Player.STATE_ENDED).put("tipo", directo ? "live" : "vod");
            }
            Tele.fin(r);
        } catch (Exception ignored) {}
        finish();
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (player != null && !isFinishing()) player.pause();
    }

    @Override
    protected void onDestroy() {
        if (!terminado) terminar();
        h.removeCallbacksAndMessages(null);
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean f) {
        super.onWindowFocusChanged(f);
        if (f) pantallaCompleta();
    }

    @SuppressWarnings("deprecation")
    private void pantallaCompleta() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
