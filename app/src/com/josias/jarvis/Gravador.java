package com.josias.jarvis;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/** Grava uma fala curta (16 kHz, mono) do microfone, só em memória: começa a valer quando a voz passa do ruído
 *  e para depois de um silêncio. Usado para o código do desbloqueio e para o cadastro da voz. */
final class Gravador {
    static final int TAXA = 16000, PEDACO = 320;  // 20 ms

    private Gravador() { }

    /** Devolve o trecho com fala (com 200 ms de folga nas pontas), ou null se ninguém falou. */
    static short[] gravarFala(int maxMs, int silencioFimMs, int falaMinMs) {
        AudioRecord r = null;
        try {
            int min = AudioRecord.getMinBufferSize(TAXA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, TAXA, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, TAXA));
            if (r.getState() != AudioRecord.STATE_INITIALIZED) return null;
            r.startRecording();
            if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { Log.w("JarvisGravador", "microfone ocupado: não começou a gravar"); return null; }
            int total = maxMs / 20, fimSil = silencioFimMs / 20;
            short[] tudo = new short[total * PEDACO];
            short[] b = new short[PEDACO];
            double piso = 0; int nPiso = 0;
            int primeiro = -1, ultimo = -1, falaPedacos = 0, silencio = 0;
            for (int i = 0; i < total; i++) {
                int lidos = 0;
                while (lidos < PEDACO) { int n = r.read(b, lidos, PEDACO - lidos); if (n <= 0) return null; lidos += n; }
                System.arraycopy(b, 0, tudo, i * PEDACO, PEDACO);
                double rms = rms(b);
                if (i < 8) { piso += rms; nPiso++; continue; }  // 160 ms iniciais: ruído do ambiente
                double limite = Math.max(350, 2.5 * piso / Math.max(1, nPiso));
                if (rms > limite) { if (primeiro < 0) primeiro = i; ultimo = i; falaPedacos++; silencio = 0; }
                else if (primeiro >= 0 && ++silencio >= fimSil) { total = i + 1; break; }
                else if (primeiro < 0 && i > 4000 / 20) break;  // 4 s sem ninguém falar
            }
            if (primeiro < 0 || falaPedacos * 20 < falaMinMs) return null;
            int ini = Math.max(0, primeiro - 10) * PEDACO, fim = Math.min(total, ultimo + 11) * PEDACO;
            return Arrays.copyOfRange(tudo, ini, Math.min(fim, tudo.length));
        } catch (RuntimeException e) {  // permissão, estado, argumento ou qualquer outro erro do AudioRecord: nunca derruba o app
            Log.w("JarvisGravador", "gravar: " + e);
            return null;
        } finally {
            if (r != null) { try { r.stop(); } catch (Exception e) { } r.release(); }
        }
    }

    static double rms(short[] b) {
        double s = 0;
        for (short x : b) s += (double) x * x;
        return Math.sqrt(s / b.length);
    }

    /** WAV PCM 16 bits mono (para a transcrição de reserva pela API). */
    static void escreverWav(short[] pcm, java.io.File f) throws IOException {
        ByteBuffer h = ByteBuffer.allocate(44 + pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes()).putInt(36 + pcm.length * 2).put("WAVE".getBytes()).put("fmt ".getBytes())
                .putInt(16).putShort((short) 1).putShort((short) 1).putInt(TAXA).putInt(TAXA * 2).putShort((short) 2).putShort((short) 16)
                .put("data".getBytes()).putInt(pcm.length * 2);
        for (short s : pcm) h.putShort(s);
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(h.array()); }
    }
}
