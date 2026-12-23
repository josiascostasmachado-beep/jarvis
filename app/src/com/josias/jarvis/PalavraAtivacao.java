package com.josias.jarvis;

import com.josias.jarvis.cerebro.Identidade;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;

/**
 * Palavra de ativação offline ("Safira") com o pipeline do openWakeWord, sem transcrição:
 * melspectrograma -> embedding (96) -> comparação (DTW) com as gravações do próprio Jorge dizendo a palavra.
 * Sem gravações não há com o que comparar e nada dispara: a tela do app grava (JarvisService.gravarChamada). Quadros de 80 ms (1280 amostras a 16 kHz).
 * Um VAD de energia barra o pipeline em silêncio. Nada de áudio vai a disco ou à rede; os últimos 2 s
 * de cada ativação ficam num buffer circular em memória (para a futura verificação de voz).
 */
public class PalavraAtivacao {
    public interface Ouvinte { void aoDetectar(float pontuacao); }
    /** Linhas curtas para o diagnóstico na tela do app (o que ouviu e por que disparou ou não). */
    public interface Diag { void anotar(String linha); }
    public volatile Diag diag;
    private void anotar(String s) { Diag d = diag; if (d != null) d.anotar(s); else Log.i(JarvisService.TAG, "diag: " + s); }
    public volatile float ultimaDistancia = Float.NaN;
    public volatile long ultimaDeteccaoEm = 0;  // System.currentTimeMillis()

    static final int TAXA = 16000, QUADRO = 1280, CONTEXTO = 480;
    static final int HANGOVER = 20;  // quadros (1,6 s) mantidos ligados depois da última energia

    // ---- configuração (rota /config)
    public volatile float limiar = 0.2f;      // distância máxima aos modelos (menor = mais parecido)
    public volatile float vadFator = 2.5f;    // energia > piso * fator liga o pipeline
    public volatile float vadMinimo = 250f;   // RMS mínimo (escala int16)
    // segundo critério (antes do pipeline): duração da fala e ZCR médio (taxa de cruzamentos por zero ≈ centroide espectral simples)
    public volatile boolean gate = true;
    public volatile float durMin = 0.3f, durMax = 1.5f;     // segundos de fala (do início ao último pedaço acima do limite)
    public volatile float zcrMin = 0.03f, zcrMax = 0.35f;   // ZCR médio por amostra dos pedaços de fala (0,03≈480 Hz; 0,35≈5,6 kHz)
    public volatile int rejDur = 0, rejEsp = 0, passouGate = 0;
    public volatile float ultDur = 0, ultZcr = 0;
    public volatile boolean calibracao = false;  // só mede pontuações; não dispara o fluxo

    // ---- medições (rota /scores)
    public volatile float maxJanela = 0;
    public volatile int quadrosTotal = 0, quadrosAtivos = 0;
    public final int[] acimaDe = new int[4];      // detecções distintas por limiar 0.3 / 0.5 / 0.7 / 0.9
    private final float[] LIMS = {0.1f, 0.2f, 0.3f, 0.4f};
    private final boolean[] armado = {true, true, true, true};

    private final Context ctx;
    private final Ouvinte ouvinte;
    private OrtEnvironment env;
    private OrtSession mel, emb;
    private String nMel, nEmb;

    private Thread fio;
    private volatile boolean rodando = false;
    private AudioRecord rec;

    // pipeline
    private final float[] bruto = new float[QUADRO + CONTEXTO];
    private final ArrayDeque<float[]> melQuadros = new ArrayDeque<>();
    private final ArrayDeque<float[]> embQuadros = new ArrayDeque<>();
    private long ultimaDeteccao = 0;
    private volatile boolean ignorar = false;

    // buffer circular de 2 s (memória), copiado a cada ativação
    private final short[] anel = new short[TAXA * 2];
    private int anelPos = 0;
    private volatile short[] ultimoTrecho = null;

    public PalavraAtivacao(Context c, Ouvinte o) { ctx = c; ouvinte = o; }

    public short[] ultimoTrecho() { return ultimoTrecho; }

    /** "Safira, que horas são" de uma vez: quando o nome vem num som comprido, a detecção espera a frase acabar e
     *  guarda o áudio inteiro (nome + pedido) para o serviço transcrever, em vez de perder o pedido. */
    static final float DUR_FRASE = 1.0f;     // som acima disto pode ter o pedido junto do nome
    static final int FRASE_SIL = 35;         // 0,7 s de silêncio fecham a frase
    static final int FRASE_MAX = 300;        // 6 s de frase no máximo
    private volatile boolean emFrase = false;
    private float detFrase = -1f;
    private volatile short[] frase = null;

    /** Áudio da última chamada que veio com o pedido junto (ou null); só pode ser lido uma vez. */
    public short[] pegarFrase() { short[] f = frase; frase = null; return f; }

    /** Carrega os 3 modelos (assets). Devolve o tempo gasto em ms. */
    public long carregar() throws Exception {
        long t0 = SystemClock.elapsedRealtime();
        env = OrtEnvironment.getEnvironment();
        OrtSession.SessionOptions so = new OrtSession.SessionOptions();
        so.setIntraOpNumThreads(1);
        so.setInterOpNumThreads(1);
        mel = env.createSession(ler("melspectrogram.onnx"), so);
        emb = env.createSession(ler("embedding_model.onnx"), so);
        nMel = mel.getInputNames().iterator().next();
        nEmb = emb.getInputNames().iterator().next();
        carregarModelos();
        return SystemClock.elapsedRealtime() - t0;
    }

    private byte[] ler(String nome) throws Exception {
        try (InputStream in = ctx.getAssets().open(nome); ByteArrayOutputStream o = new ByteArrayOutputStream()) {
            byte[] b = new byte[65536]; int n;
            while ((n = in.read(b)) > 0) o.write(b, 0, n);
            return o.toByteArray();
        }
    }

    public boolean escutando() { return rodando; }

    /** Espera (ms) antes de tentar religar a escuta depois de {@code falhas} tentativas seguidas que falharam: 2 s, 4 s, 8 s... até 30 s. */
    public static long esperaReligar(int falhas) {
        return Math.min(30_000L, 2_000L << Math.max(0, Math.min(falhas, 10)));
    }

    /** Escuta aberta enquanto ela fala (para ele cortar a fala dizendo o nome): sem o filtro de duração (a voz dela
     *  emenda com a dele), sem descanso depois de som comprido e com o cancelador de eco do celular, quando existe. */
    private volatile boolean duranteFala = false;
    private android.media.audiofx.AcousticEchoCanceler eco;

    public boolean duranteFala() { return rodando && duranteFala; }

    /** Abre o microfone para ouvir o nome enquanto ela fala (ver {@link #duranteFala}). */
    public synchronized boolean iniciarDuranteFala() {
        if (rodando) return duranteFala;
        duranteFala = true;
        boolean ok = abrir();
        if (!ok) duranteFala = false;
        return ok;
    }

    /** Abre o microfone e começa a escutar. */
    public synchronized boolean iniciar() {
        if (rodando) return true;
        duranteFala = false;
        return abrir();
    }

    private boolean abrir() {
        if (mel == null) return false;
        int min = AudioRecord.getMinBufferSize(TAXA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        falhou = false;
        soltarMicrofone();  // sobra de uma escuta que morreu: não deixa o AudioRecord antigo vazar
        try {
            rec = new AudioRecord(MediaRecorder.AudioSource.MIC, TAXA, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, Math.max(min, TAXA * 2 * 2));  // 2 s: o gate processa a fala inteira (ONNX + DTW) de uma vez e o buffer curto estourava
            if (rec.getState() != AudioRecord.STATE_INITIALIZED) { rec.release(); rec = null; return false; }
            rec.startRecording();
            // microfone ocupado (ligação, outro app): o startRecording não lança, só deixa de gravar
            if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { Log.w(JarvisService.TAG, "AudioRecord não começou a gravar"); soltarMicrofone(); return false; }
            if (duranteFala && android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                try { eco = android.media.audiofx.AcousticEchoCanceler.create(rec.getAudioSessionId()); if (eco != null) eco.setEnabled(true); }
                catch (RuntimeException e) { eco = null; }
            }
        } catch (Exception e) {
            Log.w(JarvisService.TAG, "AudioRecord: " + e);
            soltarMicrofone();
            return false;
        }
        resetarPipeline();
        rodando = true;
        fio = new Thread(this::laco, "palavra");
        fio.start();
        return true;
    }

    /** Libera o microfone na hora. */
    public synchronized void parar() {
        rodando = false;
        soltarMicrofone();
        if (fio != null) { try { fio.join(500); } catch (InterruptedException e) { } fio = null; }
    }

    /** Solta o AudioRecord e o cancelador de eco (se houver). Chamar com o monitor da instância. */
    private void soltarMicrofone() {
        if (eco != null) { try { eco.release(); } catch (Exception e) { } eco = null; }
        if (rec != null) {
            try { rec.stop(); } catch (Exception e) { }
            try { rec.release(); } catch (Exception e) { }
            rec = null;
        }
    }

    public void ignorar(boolean v) { ignorar = v; }

    public void zerarMedicoes() {
        rejDur = 0; rejEsp = 0; passouGate = 0; maxJanela = 0; menorDist = 9f; cpuNs = 0; quadrosTotal = 0; quadrosAtivos = 0;
        for (int i = 0; i < acimaDe.length; i++) { acimaDe[i] = 0; armado[i] = true; }
    }

    private void resetarPipeline() {
        melQuadros.clear(); embQuadros.clear();
        java.util.Arrays.fill(bruto, 0f);
    }

    // ------------------------------------------------------------------ laço de áudio
    static final int CHUNK = 320;            // 20 ms: única coisa que roda em silêncio (RMS)
    static final int PREROLL = 12;           // quadros de 80 ms reaproveitados no início da fala (aquecem o embedding)
    static final int FIM_SIL = 30;           // chunks (600 ms) de silêncio encerram o trecho
    static final int MAX_ATIVO = 200;        // 4 s: trecho mais longo (TV/conversa) é cortado e o pipeline descansa
    private final short[] pre = new short[PREROLL * QUADRO];
    private int prePos = 0;
    private final ArrayList<float[]> seq = new ArrayList<>();
    private final ArrayList<Boolean> voz = new ArrayList<>();
    private final ArrayList<Float> nivel = new ArrayList<>();
    public volatile int rejCurto = 0, rejLongo = 0, cortadas = 0;
    private float minTrecho = 9f;
    public volatile long cpuNs = 0;
    public volatile float menorDist = 9f;

    private volatile float pisoSalvo = 0;
    private long ultimoLongo = 0;
    private float capRms = 0;
    private int capRmsN = 0;  // ruído de fundo da última escuta (a escuta desliga e religa a cada pedido)

    /** Corpo do laço de áudio protegido: qualquer erro (inclusive OutOfMemoryError) é registrado e libera o microfone,
     *  em vez de a thread morrer calada com {@link #escutando()} dizendo que ainda escuta. */
    private volatile boolean falhou = false;

    private void laco() {
        final AudioRecord meu = rec;
        try {
            lacoDeAudio();
        } catch (Throwable t) {
            falhou = true;
            registrar("a escuta da palavra caiu: " + t);
        } finally {
            rodando = false;
            // só no erro: no parar() normal quem solta é o próprio parar(), que segura o monitor enquanto espera esta thread
            if (falhou) synchronized (this) { if (rec == meu) soltarMicrofone(); }  // se já houve parar() + iniciar(), o microfone novo não é deste laço
        }
    }

    private void lacoDeAudio() {
        short[] c = new short[CHUNK];
        short[] pend = new short[QUADRO];
        int npend = 0;
        float piso = pisoSalvo > 0 ? pisoSalvo : 150f;
        int calibrando = pisoSalvo > 0 ? 3 : 60, acima = 0, silencio = 0, ativoChunks = 0;  // com o ruído já medido: 0,2 s, não 1,2 s
        boolean ativo = false;
        long descansoAte = 0;
        // gate: o áudio da fala fica em memória até a fala acabar; só então o pipeline roda (se passar nos dois critérios)
        final int GATE_SIL = 12;   // 240 ms de silêncio encerram a fala do gate
        short[] cap = new short[TAXA * 8];
        int ncap = 0, tch = 0, lastV = 0, silG = 0, zn = 0;
        double zsum = 0;
        boolean capt = false, rejeitando = false, fraseCapt = false;
        int fraseChunks = 0;
        int zeros = 0;
        while (rodando) {
            AudioRecord r = rec;
            if (r == null) break;
            int lidas = 0;
            while (lidas < CHUNK && rodando) {
                int n = r.read(c, lidas, CHUNK - lidas);
                if (n < 0) { falhou = true; rodando = false; break; }  // erro de leitura (microfone tomado por outro app): sai e o laço() solta tudo
                if (n == 0) { if (++zeros > 50) { falhou = true; rodando = false; break; } try { Thread.sleep(5); } catch (InterruptedException e) { rodando = false; } continue; }
                zeros = 0;
                lidas += n;
            }
            if (lidas < CHUNK) continue;
            quadrosTotal++;
            for (int i = 0; i < CHUNK; i++) { anel[anelPos] = c[i]; anelPos = (anelPos + 1) % anel.length; }
            for (int i = 0; i < CHUNK; i++) { pre[prePos] = c[i]; prePos = (prePos + 1) % pre.length; }
            double soma = 0;
            for (int i = 0; i < CHUNK; i++) soma += (double) c[i] * c[i];
            float rms = (float) Math.sqrt(soma / CHUNK);
            float lim = Math.max(vadMinimo, piso * vadFator);
            boolean forte = rms > lim && calibrando == 0;
            if (calibrando > 0) { piso = (piso * (60 - calibrando) + rms) / (61 - calibrando); calibrando--; }
            else if (rms < piso) piso = 0.975f * piso + 0.025f * rms; else piso = Math.min(piso * 1.001f, rms);
            if (calibrando == 0) pisoSalvo = piso;
            long agora = SystemClock.elapsedRealtime();
            if (capt) {
                if (ncap + CHUNK <= cap.length) { System.arraycopy(c, 0, cap, ncap, CHUNK); ncap += CHUNK; }
                tch++;
                if (forte) {
                    lastV = tch; silG = 0; capRms += rms; capRmsN++;
                    int cz = 0; for (int i = 1; i < CHUNK; i++) if ((c[i] >= 0) != (c[i - 1] >= 0)) cz++;
                    zsum += cz / (double) (CHUNK - 1); zn++;
                } else silG++;
                boolean longo = lastV * 0.02f > durMax;
                if (longo || silG >= GATE_SIL || ncap + CHUNK > cap.length) {
                    capt = false; acima = 0;
                    float dur = lastV * 0.02f, z = zn > 0 ? (float) (zsum / zn) : 0f;
                    ultDur = dur; ultZcr = z;
                    boolean okDur = dur >= durMin && dur <= durMax, okEsp = z >= zcrMin && z <= zcrMax;
                    // som comprido: ou ele falou "Safira, abre..." sem pausa, ou tem barulho/música constante. Confere o
                    // começo (o nome vem primeiro) em vez de descartar; antes toda chamada com música no fundo sumia
                    boolean confereComeco = longo && okEsp;
                    if (longo) {
                        if (agora - ultimoLongo < 15_000 && capRmsN > 0) {  // dois seguidos: é o ambiente, sobe o piso até ele
                            float novo = (capRms / capRmsN) / vadFator * 1.15f;
                            if (novo > piso) { piso = novo; pisoSalvo = piso; anotar("barulho constante no fundo: subi o volume mínimo para ouvir o nome"); }
                        }
                        ultimoLongo = agora;
                    }
                    capRms = 0; capRmsN = 0;
                    if ((!okDur || !okEsp) && !confereComeco) anotar(String.format(java.util.Locale.ROOT, "som de %.1f s (timbre %.2f): ignorado, %s", dur, z,
                            !okDur ? (dur < durMin ? "curto demais" : "longo demais (diga só o nome e espere vibrar)") : "timbre fora da faixa"));
                    if (okDur && okEsp || confereComeco) {
                        passouGate++;
                        if (confereComeco) { rejeitando = true; silG = 0; }  // o resto do som não é chamada nova
                        long t0 = System.nanoTime();
                        resetarPipeline(); seq.clear(); voz.clear(); nivel.clear(); minTrecho = 9f;
                        emFrase = confereComeco || dur >= DUR_FRASE; detFrase = -1f; frase = null;
                        short[] blk = new short[QUADRO];
                        for (int off = 0; off + QUADRO <= ncap && rodando; off += QUADRO) { System.arraycopy(cap, off, blk, 0, QUADRO); quadro(blk, lim); }
                        cpuNs += System.nanoTime() - t0;
                        fimDoTrecho();
                        emFrase = false;
                        if (detFrase >= 0) {  // ouviu o nome num som comprido: segue gravando até ele calar
                            rejeitando = false; fraseCapt = true; fraseChunks = 0;
                            if (silG >= GATE_SIL) silG = GATE_SIL;  // já houve uma pausa curta: conta a partir dela
                            anotar("ouvi o nome com mais fala junto: gravando o pedido até você calar");
                        }
                    } else {
                        if (!okDur) rejDur++; else rejEsp++;
                        if (longo) { rejeitando = true; silG = 0; }
                    }
                }
                continue;
            }
            if (fraseCapt) {  // nome + pedido de uma vez: grava até 0,7 s de silêncio (ou 6 s) e só então avisa
                if (ncap + CHUNK <= cap.length) { System.arraycopy(c, 0, cap, ncap, CHUNK); ncap += CHUNK; }
                fraseChunks++;
                if (forte) silG = 0; else silG++;
                if (silG >= FRASE_SIL || fraseChunks >= FRASE_MAX || ncap + CHUNK > cap.length) {
                    fraseCapt = false;
                    frase = java.util.Arrays.copyOf(cap, ncap);
                    float sc = detFrase; detFrase = -1f;
                    ouvinte.aoDetectar(sc);
                }
                continue;
            }
            if (rejeitando) {  // fala longa demais: espera ela acabar antes de ouvir de novo
                if (forte) silG = 0; else if (++silG >= GATE_SIL) rejeitando = false;
                continue;
            }
            if (!ativo) {
                acima = forte ? acima + 1 : 0;
                if (acima >= 2 && agora >= descansoAte && gate && !duranteFala && !cadastrando && !negativo) {
                    capt = true; ncap = 0; tch = 2; lastV = 2; silG = 0; zn = 0; zsum = 0;
                    for (int k = 0; k < pre.length; k++) cap[ncap++] = pre[(prePos + k) % pre.length];  // pré-rolo (≈1 s) como antes
                } else if (acima >= 2 && agora >= descansoAte) {
                    ativo = true; silencio = 0; ativoChunks = 0; npend = 0;
                    resetarPipeline(); seq.clear(); voz.clear(); nivel.clear(); minTrecho = 9f;
                    long t0 = System.nanoTime();
                    short[] blk = new short[QUADRO];
                    for (int f = 0; f < PREROLL; f++) {
                        for (int i = 0; i < QUADRO; i++) blk[i] = pre[(prePos + f * QUADRO + i) % pre.length];
                        quadro(blk, lim);
                    }
                    cpuNs += System.nanoTime() - t0;
                }
                continue;
            }
            quadrosAtivos++;
            ativoChunks++;
            silencio = forte ? 0 : silencio + 1;
            if (cadastrando && forte) {
                int cz = 0; for (int i = 1; i < CHUNK; i++) if ((c[i] >= 0) != (c[i - 1] >= 0)) cz++;
                cadZsum += cz / (double) (CHUNK - 1); cadZn++;
            }
            System.arraycopy(c, 0, pend, npend, CHUNK); npend += CHUNK;
            if (npend >= QUADRO) {
                long t0 = System.nanoTime();
                quadro(pend, lim);
                cpuNs += System.nanoTime() - t0;
                npend = 0;
            }
            if (silencio >= FIM_SIL || ativoChunks >= MAX_ATIVO) {
                fimDoTrecho();
                ativo = false; acima = 0;
                if (ativoChunks >= MAX_ATIVO && !duranteFala) descansoAte = agora + 2000;
            }
        }
    }

    private void quadro(short[] q, float lim) {
        try {
            double soma = 0;
            for (int i = 0; i < QUADRO; i++) soma += (double) q[i] * q[i];
            float rq = (float) Math.sqrt(soma / QUADRO);
            boolean vz = rq > lim;
            float[] e = embedding(q);
            if (e == null) return;
            seq.add(e); voz.add(vz); nivel.add(rq);
            if (!cadastrando && !negativo) avaliarJanela();
        } catch (Exception ex) {
            Log.w(JarvisService.TAG, "pipeline: " + ex);
        }
    }

    // ------------------------------------------------------------------ modelos (embeddings do Josias) e DTW
    private final ArrayList<float[][]> modelos = new ArrayList<>();
    public volatile boolean cadastrando = false, negativo = false;
    public volatile int rejeitadas = 0;
    public final java.util.List<Float> negMins = new java.util.concurrent.CopyOnWriteArrayList<>();  // a thread de áudio escreve enquanto calibrar() lê
    // duração e timbre (ZCR) de cada gravação: ajustam o filtro de antes do pipeline à voz dele dizendo a palavra
    private final ArrayList<Float> cadDur = new ArrayList<>(), cadZcr = new ArrayList<>();
    private double cadZsum = 0; private int cadZn = 0;
    private java.io.File arqModelos() { return new java.io.File(ctx.getFilesDir(), "jarvis_modelos.bin"); }

    private final float[] mu = new float[96], sg = new float[96];
    private boolean temStats = false;
    private final java.util.List<float[][]> negSeqs = new java.util.concurrent.CopyOnWriteArrayList<>();   // só em memória, só embeddings (nunca áudio)
    private volatile ArrayList<float[][]> modelosT = new ArrayList<>();

    private float[] feat(float[] e) {
        float[] o = new float[96]; double n = 0;
        for (int i = 0; i < 96; i++) { o[i] = (e[i] - mu[i]) / sg[i]; n += o[i] * o[i]; }
        float inv = (float) (1.0 / Math.sqrt(n + 1e-9));
        for (int i = 0; i < 96; i++) o[i] *= inv;
        return o;
    }

    private float[][] featSeq(float[][] a) { float[][] o = new float[a.length][]; for (int i = 0; i < a.length; i++) o[i] = feat(a[i]); return o; }

    private void recalcT() {
        ArrayList<float[][]> t = new ArrayList<>();
        if (temStats) for (float[][] m : modelos) t.add(featSeq(m));
        modelosT = t;
    }

    public int negTrechos() { return negSeqs.size(); }
    public void zerarNegativo() { negSeqs.clear(); negMins.clear(); }

    public int numModelos() { return modelos.size(); }

    void registrar(String msg) {  // visível ao teste, que troca por um coletor (o Log do Android não roda fora do celular)
        if (ctx instanceof JarvisService) ((JarvisService) ctx).registrarErro(msg);
        else Log.w(JarvisService.TAG, msg);
    }

    public synchronized void carregarModelos() {
        modelos.clear();
        java.io.File f = arqModelos();
        if (!f.exists()) return;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.BufferedInputStream(new java.io.FileInputStream(f)))) {
            int n = in.readInt();
            if (n < 0 || n > 200) throw new java.io.IOException("arquivo de modelos corrompido (n=" + n + ")");
            for (int k = 0; k < n; k++) {
                int len = in.readInt();
                if (len <= 0 || len > 200) throw new java.io.IOException("arquivo de modelos corrompido (len=" + len + ")");
                float[][] m = new float[len][96];
                for (int i = 0; i < len; i++) for (int j = 0; j < 96; j++) m[i][j] = in.readFloat();
                modelos.add(m);
            }
            if (in.available() > 0) { for (int j = 0; j < 96; j++) mu[j] = in.readFloat(); for (int j = 0; j < 96; j++) sg[j] = in.readFloat(); temStats = true; }
            recalcT();
        } catch (Exception e) { registrar("modelos do cadastro: " + e); modelos.clear(); temStats = false; }
    }

    private synchronized void salvarModelos() {
        // grava num temporário e troca: um crash no meio não deixa o arquivo dos modelos truncado
        java.io.File alvo = arqModelos(), tmp = new java.io.File(alvo.getPath() + ".tmp");
        try (java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(new java.io.FileOutputStream(tmp)))) {
            o.writeInt(modelos.size());
            for (float[][] m : modelos) { o.writeInt(m.length); for (float[] v : m) for (float x : v) o.writeFloat(x); }
            if (temStats) { for (float x : mu) o.writeFloat(x); for (float x : sg) o.writeFloat(x); }
            o.flush();
        } catch (Exception e) { Log.w(JarvisService.TAG, "salvar: " + e); tmp.delete(); return; }
        if (!tmp.renameTo(alvo)) { Log.w(JarvisService.TAG, "salvar: não consegui trocar o arquivo"); tmp.delete(); }
    }

    public synchronized void limparModelos() { cadDur.clear(); cadZcr.clear(); modelos.clear(); negMins.clear(); negSeqs.clear(); temStats = false; modelosT = new ArrayList<>(); rejeitadas = 0; arqModelos().delete(); }

    private float[] embedding(short[] q) throws Exception {
        float[] e = processarQuadro(q);
        if (e == null) return null;
        return e;
    }

    private float melhorDistancia() {
        int n = seq.size();
        float best = 9f;
        for (float[][] m : modelosT) {
            int L = m.length;
            for (int d : new int[]{-2, 0, 2}) {
                int w = L + d;
                if (w < 3 || w > n) continue;
                float dist = dtw(featSeq(seq.subList(n - w, n).toArray(new float[0][])), m);
                if (dist < best) best = dist;
            }
        }
        return best;
    }

    static float dtw(float[][] a, float[][] b) {
        int n = a.length, m = b.length;
        float[][] D = new float[n + 1][m + 1];
        for (float[] r : D) java.util.Arrays.fill(r, 1e9f);
        D[0][0] = 0;
        for (int i = 1; i <= n; i++) for (int j = 1; j <= m; j++) {
            float dot = 0; for (int k = 0; k < 96; k++) dot += a[i - 1][k] * b[j - 1][k];
            D[i][j] = (1f - dot) + Math.min(D[i - 1][j - 1], Math.min(D[i - 1][j], D[i][j - 1]));
        }
        return D[n][m] / (n + m);
    }

    private void avaliarJanela() {
        if (modelosT.isEmpty()) return;
        float d = melhorDistancia();
        if (d < minTrecho) minTrecho = d;
        if (d < menorDist) menorDist = d;
        avaliar(d);
    }

    private void fimDoTrecho() {
        if (cadastrando) {
            int a = -1, b = -1;
            for (int i = 0; i < voz.size(); i++) if (voz.get(i)) { if (a < 0) a = i; b = i; }
            if (a >= 0) {
                a = Math.max(0, a - 1); b = Math.min(seq.size() - 1, b + 2);
                int len = b - a + 1;
                if (len > 24) {  // trecho longo (ruído/fala colada): janela de 14 quadros em torno do pico de energia
                    int pk = a; for (int i = a; i <= b; i++) if (nivel.get(i) > nivel.get(pk)) pk = i;
                    a = Math.max(0, Math.min(pk - 7, seq.size() - 14)); b = Math.min(seq.size() - 1, a + 13);
                    len = b - a + 1; cortadas++;
                }
                if (len < 4) rejCurto++;
                if (len >= 4 && len <= 24) {
                    cadDur.add((b - a + 1) * 0.08f);
                    if (cadZn > 0) cadZcr.add((float) (cadZsum / cadZn));
                    float[][] m = new float[len][];
                    for (int i = 0; i < len; i++) m[i] = seq.get(a + i);
                    synchronized (this) { modelos.add(m); }
                    Log.i(JarvisService.TAG, "cadastro: amostra " + modelos.size() + " (" + len + " quadros)");
                } else { rejeitadas++; Log.i(JarvisService.TAG, "cadastro: amostra rejeitada (" + len + " quadros)"); }
            }
        } else if (negativo && seq.size() >= 4) {
            negSeqs.add(seq.toArray(new float[0][]));
        } else if (!negativo && !calibracao && !ignorar && !duranteFala) {  // durante a fala dela, os trechos são a voz dela
            if (modelosT.isEmpty()) anotar("ouvi um som, mas a palavra não foi gravada: toque em Gravar \"" + Identidade.nome() + "\" no app");
            else if (minTrecho >= 9f) anotar("som curto demais para conferir");
            else if (minTrecho > limiar) anotar(String.format(java.util.Locale.ROOT, "não era a palavra: distância %.2f (precisa até %.2f)", minTrecho, limiar));
        }
        cadZsum = 0; cadZn = 0;
        seq.clear(); voz.clear(); nivel.clear(); minTrecho = 9f;
        resetarPipeline();
    }

    public void iniciarCadastro() { rejeitadas = 0; rejCurto = 0; rejLongo = 0; cortadas = 0; cadDur.clear(); cadZcr.clear(); cadZsum = 0; cadZn = 0; cadastrando = true; }

    /** Abre o filtro de duração/timbre para caber as gravações dele (com folga); nunca fecha além do padrão.
     *  Devolve {durMin, durMax, zcrMin, zcrMax}. */
    public synchronized float[] ajustarGate() {
        float[] g = gateDasAmostras(cadDur, cadZcr, new float[]{durMin, durMax, zcrMin, zcrMax});
        durMin = g[0]; durMax = g[1]; zcrMin = g[2]; zcrMax = g[3];
        return g;
    }

    public static float[] gateDasAmostras(java.util.List<Float> durs, java.util.List<Float> zcrs, float[] atual) {
        float[] g = atual.clone();
        if (!durs.isEmpty()) {
            float mn = Collections.min(durs), mx = Collections.max(durs);
            g[0] = Math.max(0.15f, Math.min(g[0], mn * 0.7f));
            g[1] = Math.min(2.5f, Math.max(g[1], mx * 1.3f + 0.1f));
        }
        if (!zcrs.isEmpty()) {
            float mn = Collections.min(zcrs), mx = Collections.max(zcrs);
            g[2] = Math.max(0.01f, Math.min(g[2], mn * 0.75f));
            g[3] = Math.min(0.6f, Math.max(g[3], mx * 1.25f));
        }
        return g;
    }
    public void fimCadastro() { cadastrando = false; salvarModelos(); }

    /** Padroniza com a fala vista (positivos + negativos), faz leave-one-out e mede o negativo offline. */
    public synchronized String calibrar() {
        int n = modelos.size();
        if (n < 3) return "{\"erro\":\"poucas amostras (" + n + ")\"}";
        // média/desvio por dimensão sobre todos os quadros de fala
        double[] sm = new double[96], sq = new double[96]; long cnt = 0;
        for (float[][] m : modelos) for (float[] v : m) { for (int j = 0; j < 96; j++) { sm[j] += v[j]; sq[j] += (double) v[j] * v[j]; } cnt++; }
        for (float[][] m : negSeqs) for (float[] v : m) { for (int j = 0; j < 96; j++) { sm[j] += v[j]; sq[j] += (double) v[j] * v[j]; } cnt++; }
        for (int j = 0; j < 96; j++) { mu[j] = (float) (sm[j] / cnt); sg[j] = (float) Math.sqrt(Math.max(1e-8, sq[j] / cnt - (double) mu[j] * mu[j])); }
        temStats = true; recalcT(); salvarModelos();
        float[] pos = new float[n];
        for (int i = 0; i < n; i++) {
            float best = 9f;
            for (int j = 0; j < n; j++) if (j != i) best = Math.min(best, dtw(modelosT.get(i), modelosT.get(j)));
            pos[i] = best;
        }
        // negativo: para cada trecho, menor distância entre todas as janelas finais (como na detecção)
        negMins.clear();
        for (float[][] sq2 : negSeqs) {
            float[][] t = featSeq(sq2); float mn = 9f;
            for (int end = 4; end <= t.length; end++) {
                for (float[][] m : modelosT) for (int d : new int[]{-2, 0, 2}) {
                    int w = m.length + d; if (w < 3 || w > end) continue;
                    mn = Math.min(mn, dtw(java.util.Arrays.copyOfRange(t, end - w, end), m));
                }
            }
            negMins.add(mn);
        }
        float[] ps = pos.clone(); java.util.Arrays.sort(ps);
        float[] ns = new float[negMins.size()]; for (int i = 0; i < ns.length; i++) ns[i] = negMins.get(i);
        java.util.Arrays.sort(ns);
        float negMin = ns.length > 0 ? ns[0] : 9f;
        float p90 = ps[Math.min(n - 1, (int) Math.ceil(0.9 * n) - 1)];
        float thr;
        if (ns.length == 0) thr = p90;
        else if (p90 < negMin) thr = (p90 + negMin) / 2f;
        else thr = negMin * 0.97f;
        int acertos = 0; for (float f : pos) if (f < thr) acertos++;
        limiar = thr;
        StringBuilder sb = new StringBuilder("{\"limiar\":" + thr + ",\"amostras\":" + n + ",\"acerto_loo\":" + acertos + ",\"neg_trechos\":" + ns.length
                + ",\"neg_min\":" + (ns.length == 0 ? "null" : String.valueOf(negMin)) + ",\"pos\":[");
        for (int i = 0; i < ps.length; i++) sb.append(i > 0 ? "," : "").append(String.format(java.util.Locale.US, "%.3f", ps[i]));
        sb.append("],\"neg_menores\":[");
        for (int i = 0; i < Math.min(8, ns.length); i++) sb.append(i > 0 ? "," : "").append(String.format(java.util.Locale.US, "%.3f", ns[i]));
        return sb.append("]}").toString();
    }

    private void avaliar(float d) {
        for (int i = 0; i < LIMS.length; i++) {
            if (d <= LIMS[i]) { if (armado[i]) { acimaDe[i]++; armado[i] = false; } }
            else if (d > LIMS[i] * 1.3f) armado[i] = true;
        }
        long agora = SystemClock.elapsedRealtime();
        if (d <= limiar && !ignorar && agora - ultimaDeteccao > 3000) {
            ultimaDeteccao = agora;
            short[] c = new short[anel.length];  // últimos 2 s só em memória (futura verificação de voz)
            for (int i = 0; i < c.length; i++) c[i] = anel[(anelPos + i) % anel.length];
            ultimoTrecho = c;
            ultimaDistancia = d; ultimaDeteccaoEm = System.currentTimeMillis();
            Log.i(JarvisService.TAG, "palavra: distância " + d + (calibracao ? " (calibração)" : ""));
            anotar(String.format(java.util.Locale.ROOT, "ouvi a palavra (distância %.2f, até %.2f)", d, limiar) + (calibracao ? " [calibração]" : duranteFala ? " enquanto ela falava" : ""));
            if (calibracao) return;
            if (emFrase) detFrase = 1f - d;  // o aviso sai quando a frase acabar (lacoDeAudio)
            else { frase = null; ouvinte.aoDetectar(1f - d); }
        }
    }

    /** Alimenta o pipeline com um quadro de 80 ms; devolve o embedding (96) ou null enquanto aquece. */
    private float[] processarQuadro(short[] q) throws Exception {
        System.arraycopy(bruto, QUADRO, bruto, 0, CONTEXTO);
        for (int i = 0; i < QUADRO; i++) bruto[CONTEXTO + i] = q[i];
        float[] m;
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(bruto), new long[]{1, bruto.length});
             OrtSession.Result r = mel.run(Collections.singletonMap(nMel, t))) {
            FloatBuffer fb = ((OnnxTensor) r.get(0)).getFloatBuffer();
            m = new float[fb.remaining()];
            fb.get(m);
        }
        int quadros = m.length / 32;
        for (int i = 0; i < quadros; i++) {
            float[] f = new float[32];
            for (int j = 0; j < 32; j++) f[j] = m[i * 32 + j] / 10f + 2f;
            melQuadros.addLast(f);
        }
        while (melQuadros.size() > 76) melQuadros.pollFirst();
        if (melQuadros.size() < 76) return null;
        float[] entrada = new float[76 * 32];
        int k = 0;
        for (float[] f : melQuadros) { System.arraycopy(f, 0, entrada, k, 32); k += 32; }
        float[] e = new float[96];
        try (OnnxTensor t = OnnxTensor.createTensor(env, FloatBuffer.wrap(entrada), new long[]{1, 76, 32, 1});
             OrtSession.Result r = emb.run(Collections.singletonMap(nEmb, t))) {
            ((OnnxTensor) r.get(0)).getFloatBuffer().get(e);
        }
        return e;
    }

    public void fechar() {
        parar();
        try { if (mel != null) mel.close(); } catch (Exception e) { }
        try { if (emb != null) emb.close(); } catch (Exception e) { }
    }
}
