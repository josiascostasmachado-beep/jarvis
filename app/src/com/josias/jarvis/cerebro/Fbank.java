package com.josias.jarvis.cerebro;

/**
 * Banco de filtros mel de 80 bandas no padrão do Kaldi (o mesmo do sherpa-onnx/kaldi-native-fbank),
 * que é a entrada do modelo de verificação de voz. Quadros de 25 ms a cada 10 ms, janela povey,
 * pré-ênfase 0,97, sem "snip edges" (bordas espelhadas), bandas de 20 Hz a 7600 Hz, log da energia.
 * Conferido contra o sherpa-onnx: mesmo embedding (cosseno 0,99999999) num áudio de teste.
 */
public final class Fbank {
    public static final int TAXA = 16000, BANDAS = 80;
    static final int JANELA = 400, PASSO = 160, FFT = 512;
    static final float LOW = 20f, HIGH = 8000f - 400f;
    private static final double[] POVEY = new double[JANELA];
    private static final double[][] PESOS = new double[BANDAS][FFT / 2];
    private static final int[] INI = new int[BANDAS], FIM = new int[BANDAS];
    private static final double EPS = Math.ulp(1.0f);  // FLT_EPSILON

    static {
        for (int i = 0; i < JANELA; i++) POVEY[i] = Math.pow(0.5 - 0.5 * Math.cos(2 * Math.PI * i / (JANELA - 1)), 0.85);
        double ml = mel(LOW), mh = mel(HIGH), d = (mh - ml) / (BANDAS + 1);
        for (int b = 0; b < BANDAS; b++) {
            double l = ml + b * d, c = ml + (b + 1) * d, r = ml + (b + 2) * d;
            INI[b] = -1;
            for (int i = 0; i < FFT / 2; i++) {
                double m = mel((double) TAXA * i / FFT);
                if (m > l && m < r) {
                    PESOS[b][i] = m <= c ? (m - l) / (c - l) : (r - m) / (r - c);
                    if (INI[b] < 0) INI[b] = i;
                    FIM[b] = i;
                }
            }
            if (INI[b] < 0) { INI[b] = 0; FIM[b] = -1; }
        }
    }

    private Fbank() { }

    static double mel(double f) { return 1127.0 * Math.log(1.0 + f / 700.0); }

    /** Áudio PCM 16 bits a 16 kHz -> quadros x 80, já com a média de cada banda subtraída. */
    public static float[][] calcular(short[] pcm) {
        int n = pcm.length;
        int q = (n + PASSO / 2) / PASSO;
        float[][] out = new float[q][BANDAS];
        double[] re = new double[FFT], im = new double[FFT];
        double[] media = new double[BANDAS];
        for (int f = 0; f < q; f++) {
            int ini = f * PASSO + PASSO / 2 - JANELA / 2;
            double soma = 0;
            for (int i = 0; i < JANELA; i++) {
                int s = ini + i;
                if (s < 0) s = -s - 1;
                if (s >= n) s = 2 * n - 1 - s;
                s = Math.max(0, Math.min(n - 1, s));
                re[i] = pcm[s];
                soma += re[i];
            }
            double m = soma / JANELA;
            for (int i = 0; i < JANELA; i++) re[i] -= m;
            for (int i = JANELA - 1; i > 0; i--) re[i] -= 0.97 * re[i - 1];
            re[0] -= 0.97 * re[0];
            for (int i = 0; i < JANELA; i++) re[i] *= POVEY[i];
            for (int i = JANELA; i < FFT; i++) re[i] = 0;
            java.util.Arrays.fill(im, 0);
            fft(re, im);
            for (int b = 0; b < BANDAS; b++) {
                double e = 0;
                for (int i = INI[b]; i <= FIM[b]; i++) e += PESOS[b][i] * (re[i] * re[i] + im[i] * im[i]);
                double v = Math.log(Math.max(e, EPS));
                out[f][b] = (float) v;
                media[b] += v;
            }
        }
        if (q > 0) for (int b = 0; b < BANDAS; b++) {
            float mb = (float) (media[b] / q);
            for (int f = 0; f < q; f++) out[f][b] -= mb;
        }
        return out;
    }

    /** FFT radix-2 no lugar (FFT = 512). */
    static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; t = im[i]; im[i] = im[j]; im[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double ang = -2 * Math.PI / len, wr = Math.cos(ang), wi = Math.sin(ang);
            for (int i = 0; i < n; i += len) {
                double cr = 1, ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci, xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr; im[b] = im[a] - xi;
                    re[a] += xr; im[a] += xi;
                    double t = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = t;
                }
            }
        }
    }
}
