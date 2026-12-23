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

    /** Só o trecho com fala de uma gravação (com folga de 200 ms), ou null se não tem fala. */
    static short[] recortarFala(short[] pcm) {
        if (pcm == null || pcm.length < PEDACO * 12) return null;
        int n = pcm.length / PEDACO;
        double piso = Double.MAX_VALUE;
        double[] e = new double[n];
        for (int i = 0; i < n; i++) { e[i] = rms(Arrays.copyOfRange(pcm, i * PEDACO, (i + 1) * PEDACO)); piso = Math.min(piso, e[i]); }
        double limite = Math.max(350, 2.5 * piso);
        int primeiro = -1, ultimo = -1, fala = 0;
        for (int i = 0; i < n; i++) if (e[i] > limite) { if (primeiro < 0) primeiro = i; ultimo = i; fala++; }
        if (primeiro < 0 || fala < 15) return null;  // menos de 0,3 s de fala
        return Arrays.copyOfRange(pcm, Math.max(0, primeiro - 10) * PEDACO, Math.min(n, ultimo + 11) * PEDACO);
    }

    /** O Android deu silêncio digital (zeros) em vez do microfone: outro app ficou com o áudio. */
    static boolean silenciada(short[] pcm) {
        if (pcm == null || pcm.length == 0) return true;
        int pico = 0;
        for (short x : pcm) pico = Math.max(pico, Math.abs((int) x));
        return pico < 30;
    }

    /** Grava sem parar (até {@code maxMs}) enquanto o reconhecedor do Google ouve o mesmo pedido: assim a voz é medida
     *  no mesmo áudio que vira texto. Em alguns celulares o Android só entrega o microfone a um dos dois; aí esta
     *  gravação vem em silêncio (ver {@link #silenciada}). */
    static final class Continuo {
        private final AudioRecord r;
        private final short[] buf;
        private volatile int n = 0;
        private volatile boolean rodando = true;
        private final Thread t;

        private Continuo(AudioRecord r, int maxMs) {
            this.r = r;
            this.buf = new short[TAXA / 1000 * maxMs];
            this.t = new Thread(() -> {
                short[] b = new short[PEDACO];
                while (rodando && n < buf.length) {
                    int lidos = r.read(b, 0, Math.min(PEDACO, buf.length - n));
                    if (lidos <= 0) break;
                    System.arraycopy(b, 0, buf, n, lidos);
                    n += lidos;
                }
                try { r.stop(); } catch (Exception e) { }  // cheio ou parado: solta o microfone na hora
            }, "gravador-junto");
        }

        static Continuo iniciar(int maxMs) {
            AudioRecord r = null;
            try {
                int min = AudioRecord.getMinBufferSize(TAXA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                r = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, TAXA, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min, TAXA));
                if (r.getState() != AudioRecord.STATE_INITIALIZED) { r.release(); return null; }
                r.startRecording();
                Continuo c = new Continuo(r, maxMs);
                c.t.start();
                return c;
            } catch (SecurityException | IllegalStateException | IllegalArgumentException e) {
                Log.w("JarvisGravador", "gravar junto: " + e);
                if (r != null) r.release();
                return null;
            }
        }

        short[] parar() {
            rodando = false;
            try { r.stop(); } catch (Exception e) { }
            try { t.join(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            r.release();
            return Arrays.copyOf(buf, n);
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
