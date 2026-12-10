package com.juanmi.apps;

import android.app.Activity;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import java.util.Locale;

/**
 * Mi Entreno: avisos de voz con la voz del móvil (baja un poco la música mientras habla),
 * pitidos, vibración y pantalla siempre encendida mientras entrenas.
 */
public class Voz {
    private final Activity act;
    private TextToSpeech tts;
    private boolean listo = false;
    private ToneGenerator tono;
    private final AudioManager am;
    private AudioFocusRequest foco;
    private final AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();

    public Voz(Activity a, WebView w) {
        act = a;
        am = (AudioManager) a.getSystemService(Context.AUDIO_SERVICE);
        tts = new TextToSpeech(a.getApplicationContext(), estado -> {
            if (estado != TextToSpeech.SUCCESS) return;
            try {
                int r = tts.setLanguage(new Locale("es", "ES"));
                if (r < 0) tts.setLanguage(new Locale("es"));
                tts.setAudioAttributes(attrs);
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) { }
                    @Override public void onDone(String id) { if (!tts.isSpeaking()) soltarFoco(); }
                    @Override public void onError(String id) { soltarFoco(); }
                });
                listo = true;
            } catch (Throwable ignored) { }
        });
    }

    private void pedirFoco() {
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                if (foco == null) foco = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build();
                am.requestAudioFocus(foco);
            } else am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK);
        } catch (Throwable ignored) { }
    }

    private void soltarFoco() {
        try {
            if (Build.VERSION.SDK_INT >= 26) { if (foco != null) am.abandonAudioFocusRequest(foco); }
            else am.abandonAudioFocus(null);
        } catch (Throwable ignored) { }
    }

    @JavascriptInterface
    public boolean listo() { return listo; }

    /** Dice el texto; si cortar es true, interrumpe lo que estuviera diciendo. */
    @JavascriptInterface
    public boolean hablar(String texto, boolean cortar, float velocidad) {
        if (!listo || texto == null) return false;
        try {
            pedirFoco();
            tts.setSpeechRate(velocidad > 0 ? velocidad : 1f);
            Bundle b = new Bundle();
            b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1f);
            tts.speak(texto, cortar ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, b, "v" + System.nanoTime());
            return true;
        } catch (Throwable t) { return false; }
    }

    @JavascriptInterface
    public void callar() { try { tts.stop(); } catch (Throwable ignored) { } soltarFoco(); }

    /** Pitido: 0 = corto (cuenta atrás), 1 = largo (empieza), 2 = triple (fin) */
    @JavascriptInterface
    public void pitido(int tipo) {
        try {
            if (tono == null) tono = new ToneGenerator(AudioManager.STREAM_MUSIC, 100);
            if (tipo == 0) tono.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            else if (tipo == 1) tono.startTone(ToneGenerator.TONE_CDMA_HIGH_L, 450);
            else tono.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 900);
        } catch (Throwable ignored) { }
    }

    @JavascriptInterface
    public void vibrar(int ms) {
        try {
            Vibrator v = (Vibrator) act.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            if (Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(ms);
        } catch (Throwable ignored) { }
    }

    /** Mantener la pantalla encendida mientras dura el entreno */
    @JavascriptInterface
    public void pantalla(boolean encendida) {
        act.runOnUiThread(() -> {
            if (encendida) act.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            else act.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        });
    }
}
