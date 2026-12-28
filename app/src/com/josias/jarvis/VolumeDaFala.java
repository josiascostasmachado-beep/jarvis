package com.josias.jarvis;

import android.content.Context;
import android.media.AudioManager;
import android.media.audiofx.Visualizer;
import android.util.Log;

/**
 * Mede o volume da voz da Safira enquanto o TTS fala, para a boca do rosto abrir pelo som de verdade (e não alternando
 * seco por letra). O TTS fala numa sessão de áudio só dele ({@link #sessao}), e o {@link Visualizer} ouve só essa
 * sessão: nada do microfone nem dos outros apps. Se o aparelho não deixar, fica a boca pelas letras de sempre.
 */
final class VolumeDaFala {
    interface Ouvinte { void nivel(float n); }

    private final int sessao;
    private Visualizer vis;
    private float pico = 0.08f;

    VolumeDaFala(Context c, Ouvinte ouvinte) {
        int s = 0;
        try {
            AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
            s = am.generateAudioSessionId();
            Visualizer v = new Visualizer(s);
            int[] faixa = Visualizer.getCaptureSizeRange();
            v.setCaptureSize(Math.max(faixa[0], Math.min(faixa[1], 256)));
            v.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer x, byte[] w, int taxa) {
                    if (w == null || w.length == 0) return;
                    double soma = 0;
                    for (byte b : w) { int a = (b & 0xFF) - 128; soma += a * a; }
                    float rms = (float) Math.sqrt(soma / w.length) / 128f;
                    pico = Math.max(0.08f, Math.max(rms, pico * 0.985f));  // ganho automático: a voz baixa também abre a boca
                    ouvinte.nivel(Math.min(1f, rms / pico));
                }
                @Override public void onFftDataCapture(Visualizer x, byte[] f, int taxa) { }
            }, Visualizer.getMaxCaptureRate(), true, false);
            vis = v;
            Log.i("Jarvis", "rosto: boca pelo volume da fala (sessão " + s + ", " + Visualizer.getMaxCaptureRate() / 1000 + " Hz)");
        } catch (Throwable e) {
            Log.w("Jarvis", "rosto: sem medir o volume da fala (" + e + "), boca pelas letras");
            vis = null;
        }
        sessao = vis != null ? s : 0;
    }

    /** A sessão de áudio para o TTS falar (0: sem medição, o TTS usa a dele). */
    int sessao() { return sessao; }

    void ligar(boolean sim) {
        Visualizer v = vis;
        if (v == null) return;
        try { if (v.getEnabled() != sim) v.setEnabled(sim); } catch (RuntimeException e) { /* aparelho recusou: boca pelas letras */ }
    }

    void liberar() {
        Visualizer v = vis;
        vis = null;
        if (v != null) try { v.setEnabled(false); v.release(); } catch (RuntimeException e) { }
    }
}
