package com.juanmi.apps;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

/**
 * Mi Dinero: pide la huella (o el PIN / patrón del móvil) para abrir la hucha secreta.
 * Responde a la página con window.huellaResultado(true|false, "mensaje").
 */
public class Huella {
    private final Activity act;
    private final WebView web;

    public Huella(Activity a, WebView w) { act = a; web = w; }

    /** "si" si el móvil puede pedir huella o bloqueo de pantalla; "no" si no */
    @JavascriptInterface
    public String disponible() {
        try {
            if (Build.VERSION.SDK_INT < 28) return "no";
            KeyguardManager km = (KeyguardManager) act.getSystemService(Context.KEYGUARD_SERVICE);
            if (km != null && km.isDeviceSecure()) return "si";
            if (Build.VERSION.SDK_INT >= 29) {
                BiometricManager bm = (BiometricManager) act.getSystemService(Context.BIOMETRIC_SERVICE);
                if (bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS) return "si";
            }
        } catch (Throwable ignored) { }
        return "no";
    }

    @JavascriptInterface
    public void pedir(String titulo) {
        act.runOnUiThread(() -> {
            try {
                if (Build.VERSION.SDK_INT < 28) { responder(false, "Tu móvil no permite huella aquí"); return; }
                BiometricPrompt.Builder b = new BiometricPrompt.Builder(act)
                        .setTitle(titulo == null || titulo.isEmpty() ? "Hucha secreta" : titulo)
                        .setSubtitle("Pon tu huella o el bloqueo del móvil");
                if (Build.VERSION.SDK_INT >= 30) {
                    b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
                } else if (Build.VERSION.SDK_INT == 29) {
                    b.setDeviceCredentialAllowed(true);
                } else {
                    b.setNegativeButton("Cancelar", act.getMainExecutor(), (d, w) -> responder(false, "cancelado"));
                }
                b.build().authenticate(new CancellationSignal(), act.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { responder(true, ""); }
                    @Override public void onAuthenticationError(int codigo, CharSequence txt) { responder(false, txt == null ? "cancelado" : txt.toString()); }
                });
            } catch (Throwable t) { responder(false, "No se ha podido pedir la huella"); }
        });
    }

    private void responder(boolean ok, String msg) {
        String m = msg == null ? "" : msg.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
        act.runOnUiThread(() -> web.evaluateJavascript("window.huellaResultado&&huellaResultado(" + ok + ",'" + m + "')", null));
    }
}
