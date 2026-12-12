package com.josias.jarvis;

import android.app.Activity;
import android.app.KeyguardManager;
import android.os.Bundle;
import android.util.Log;

/** Tela transparente que acende a tela por cima do bloqueio e pede ao Android o teclado do PIN
 *  (requestDismissKeyguard). Quem digita o PIN é a acessibilidade, a pedido do JarvisService. */
public class DesbloqueioActivity extends Activity {
    static volatile boolean aberta = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (android.os.Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
        aberta = true;
        KeyguardManager km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        if (km == null || !km.isKeyguardLocked()) { finish(); return; }
        km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
            @Override public void onDismissSucceeded() { Log.i("JarvisDesb", "bloqueio aberto"); finish(); }
            @Override public void onDismissCancelled() { Log.i("JarvisDesb", "teclado do bloqueio cancelado"); finish(); }
            @Override public void onDismissError() { Log.i("JarvisDesb", "teclado do bloqueio: erro"); finish(); }
        });
        getWindow().getDecorView().postDelayed(this::finish, 15000);  // nunca fica presa por cima do bloqueio
    }

    @Override protected void onDestroy() { aberta = false; super.onDestroy(); }
}
