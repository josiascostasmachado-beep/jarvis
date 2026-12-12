package com.josias.jarvis.cerebro;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Base64;
import java.util.Collections;
import java.util.List;

/**
 * Verificação de locutor ("é a voz do Jorge?") no próprio celular, sem internet e sem custo.
 * Modelo CAM++ do WeSpeaker (VoxCeleb, ONNX, o mesmo que o sherpa-onnx distribui): fbank de 80 bandas
 * -> embedding de 512 números. Duas falas da mesma pessoa dão cosseno alto; de pessoas diferentes, baixo.
 * O modelo vem em assets/voz_dono.onnx (baixado na compilação). Nenhum áudio é guardado: só o embedding médio.
 */
public final class VozDono {
    public static final String ARQUIVO = "voz_dono.onnx";
    private static OrtEnvironment env;
    private static OrtSession sessao;
    private static String entrada;

    private VozDono() { }

    public static synchronized boolean carregado() { return sessao != null; }

    /** Carrega o modelo dos assets do app (uma vez). Devolve null se deu certo, ou o motivo. */
    public static synchronized String garantir(Context ctx) {
        if (sessao != null) return null;
        if (ctx == null) return "sem contexto";
        try (InputStream in = ctx.getAssets().open(ARQUIVO)) {
            carregar(ler(in));
            return null;
        } catch (java.io.FileNotFoundException e) {
            return "o modelo de voz não veio no APK";
        } catch (Throwable e) {
            return "modelo de voz não carregou: " + e.getMessage();
        }
    }

    public static synchronized void carregar(byte[] modelo) throws Exception {
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions so = new OrtSession.SessionOptions();
        so.setIntraOpNumThreads(2);
        so.setInterOpNumThreads(1);
        sessao = env.createSession(modelo, so);
        entrada = sessao.getInputNames().iterator().next();
    }

    /** Embedding normalizado (norma 1) de um trecho de fala PCM 16 kHz. */
    public static synchronized float[] embedding(short[] pcm) throws Exception {
        if (sessao == null) throw new IllegalStateException("modelo de voz não carregado");
        float[][] f = Fbank.calcular(pcm);
        if (f.length < 50) throw new IllegalArgumentException("fala curta demais");
        try (OnnxTensor t = OnnxTensor.createTensor(env, new float[][][]{f});
             OrtSession.Result r = sessao.run(Collections.singletonMap(entrada, t))) {
            float[][] e = (float[][]) r.get(0).getValue();
            return normalizar(e[0]);
        }
    }

    public static float[] normalizar(float[] v) {
        double n = 0;
        for (float x : v) n += x * x;
        n = Math.sqrt(n);
        float[] o = new float[v.length];
        if (n > 0) for (int i = 0; i < v.length; i++) o[i] = (float) (v[i] / n);
        return o;
    }

    public static float cosseno(float[] a, float[] b) {
        if (a == null || b == null || a.length != b.length) return Float.NaN;
        double s = 0, na = 0, nb = 0;
        for (int i = 0; i < a.length; i++) { s += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i]; }
        return na == 0 || nb == 0 ? Float.NaN : (float) (s / Math.sqrt(na * nb));
    }

    /** Média normalizada dos embeddings do cadastro. */
    public static float[] media(List<float[]> lista) {
        float[] m = new float[lista.get(0).length];
        for (float[] e : lista) for (int i = 0; i < m.length; i++) m[i] += e[i];
        return normalizar(m);
    }

    static String codificar(float[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float x : v) b.putFloat(x);
        return Base64.getEncoder().encodeToString(b.array());
    }

    static float[] decodificar(String s) {
        if (s == null) return null;
        try {
            ByteBuffer b = ByteBuffer.wrap(Base64.getDecoder().decode(s)).order(ByteOrder.LITTLE_ENDIAN);
            float[] v = new float[b.remaining() / 4];
            for (int i = 0; i < v.length; i++) v[i] = b.getFloat();
            return v;
        } catch (RuntimeException e) { return null; }
    }

    static byte[] ler(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[65536];
        for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
        return o.toByteArray();
    }
}
