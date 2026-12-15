package com.josias.jarvis;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Base64;
import android.util.Log;

import com.josias.jarvis.adb.ConexaoAdb;
import com.josias.jarvis.adb.DepuracaoSemFio;
import com.josias.jarvis.cerebro.AgenteTela;

import java.io.ByteArrayOutputStream;

/** Os "olhos" do agente de tela para telas sem árvore de acessibilidade (jogos, canvas): tira a foto da tela
 *  pelo shell da depuração sem fio (ou do Shizuku, se for a reserva), encolhe e devolve em JPEG base64. */
public final class CapturaTela implements AgenteTela.Olhos {
    static final String TAG = "CapturaTela";
    static final int LADO_MAX = 1280;
    private final Context ctx;

    public CapturaTela(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    @Override public String capturar() {
        try {
            if (!DepuracaoSemFio.temShell(ctx) && !DepuracaoSemFio.conectar(ctx, 4000)) return null;
            ConexaoAdb.Resultado r = DepuracaoSemFio.shell(ctx, "screencap -p | base64", 25000);
            if (r == null || !r.ok() || r.saida.trim().isEmpty()) { Log.w(TAG, "screencap falhou: " + r); return null; }
            byte[] png = Base64.decode(r.saida.trim(), Base64.DEFAULT);
            Bitmap b = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (b == null) return null;
            int maior = Math.max(b.getWidth(), b.getHeight());
            if (maior > LADO_MAX) {
                float f = LADO_MAX / (float) maior;
                Bitmap menor = Bitmap.createScaledBitmap(b, Math.round(b.getWidth() * f), Math.round(b.getHeight() * f), true);
                b.recycle();
                b = menor;
            }
            ByteArrayOutputStream jpg = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.JPEG, 70, jpg);
            b.recycle();
            return Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP);
        } catch (Exception | OutOfMemoryError e) {
            Log.w(TAG, "captura: " + e);
            return null;
        }
    }
}
