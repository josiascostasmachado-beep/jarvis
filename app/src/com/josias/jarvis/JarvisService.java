package com.josias.jarvis;

import com.josias.jarvis.cerebro.Identidade;
import android.animation.ValueAnimator;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.content.ComponentName;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.ArrayList;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Bolha flutuante do Jarvis: overlay com view nativa (Canvas) + servidor HTTP local protegido por token. */
public class JarvisService extends Service {
    static final String TAG = "JarvisBolha";
    static final int PORT = 8765;
    static final List<String> ESTADOS = Arrays.asList("espera", "ouvindo", "pensando", "falando", "executando");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private float dens;

    // estado compartilhado (lido pela thread HTTP)
    private volatile String token = "";
    private volatile String estado = "espera";
    private volatile String modoAtual = "app";   // modo realmente aplicado
    private volatile String modoForcado = null;  // null = segue "expandida"
    private volatile boolean expandida = false;  // true após tocar na bolha: tela grande no centro
    private volatile boolean quer = true;        // mostrar()/esconder()
    private volatile boolean bloqueado = false;
    private volatile boolean visivel = false;
    private volatile String fgPkg = "";
    private volatile long trocaModoMs = 0;
    private final ArrayDeque<String> eventos = new ArrayDeque<>();

    // overlay
    private BolhaView raiz;
    private WindowManager.LayoutParams lp;
    private ValueAnimator anim;
    private int appY = -1;            // altura lembrada no modo app
    private boolean ladoDireito = true;

    // contexto
    private String launcher = "";
    private long ultimaConsulta = 0;
    private UsageStatsManager usm;
    private KeyguardManager km;

    private boolean micFgs = false;
    private Notification notificacao;
    // ---- palavra de ativação
    private volatile PalavraAtivacao palavra;
    private volatile boolean escutaPausada = false;   // pausa MANUAL (toque longo, "para de ouvir", /escuta); persiste
    // heartbeat: o Python chama /eventos pelo menos a cada 2 s; sem isso por 5 s o app solta o microfone ("sem_python")
    static final long HEARTBEAT_MS = 5000;
    /** O Jarvis roda sozinho no app (sem Termux/Python). false só para depurar com o Python antigo. */
    static final boolean AUTONOMO = true;
    private volatile long ultimoEventos = 0;
    private volatile boolean semPython = true;
    // /eventos?espera=1 (espera longa): enquanto houver uma chamada pendente, o Python está vivo; vivo=0 derruba na hora
    private final java.util.concurrent.atomic.AtomicInteger esperando = new java.util.concurrent.atomic.AtomicInteger();
    private volatile boolean saiu = false;
    static final long ESPERA_LONGA_MS = 10000;
    /** O serviço em execução (null se parado): as telas do app (ChatActivity e ConfiguracaoActivity) lê o estado por aqui. */
    static volatile JarvisService instancia;
    boolean pythonConectado() { return pythonVivo(); }
    boolean escutaEstaPausada() { return escutaPausada; }
    /** "espera", "ouvindo", "pensando", "falando" ou "executando" (o chat mostra embaixo do nome dela). */
    String estadoAtual() { return estado; }

    // ------------------------------------------------------------------ diagnóstico da chamada (tela do app)
    private final ArrayDeque<String> diag = new ArrayDeque<>();
    /** Uma linha no diagnóstico da tela do app (e no logcat, tag JarvisBolha, com "diag:"). */
    void anotarDiag(String linha) {
        Log.i(TAG, "diag: " + linha);
        String l = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + "  " + linha;
        synchronized (diag) { diag.addLast(l); while (diag.size() > 40) diag.pollFirst(); }
    }
    /** O que aconteceu depois de chamar (reconhecedor do pedido), à parte: a escuta do nome enche o diagnóstico normal. */
    private final ArrayDeque<String> diagPedido = new ArrayDeque<>();

    void anotarPedido(String linha) {
        anotarDiag(linha);
        String l = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date()) + "  " + linha;
        synchronized (diagPedido) { diagPedido.addLast(l); while (diagPedido.size() > 40) diagPedido.pollFirst(); }
    }

    /** Para copiar: o que aconteceu depois das últimas chamadas e, embaixo, a escuta do nome. */
    String diagnosticoCompleto() {
        StringBuilder sb = new StringBuilder("— depois de chamar (reconhecimento do pedido) —");
        synchronized (diagPedido) { if (diagPedido.isEmpty()) sb.append("\n(nada ainda)"); for (String l : diagPedido) sb.append('\n').append(l); }
        sb.append("\n— modelo do celular —\n").append(com.josias.jarvis.cerebro.ModeloLocal.diagnostico(this));
        sb.append("\n— pedidos à API (quem pediu · quantos no ar juntos · no último minuto · tamanho · resultado) —\n")
                .append(com.josias.jarvis.cerebro.Provedor.registro());
        return sb.append("\n— escuta do nome —\n").append(diagnostico(40)).toString();
    }

    /** As últimas linhas do diagnóstico, a mais nova embaixo. */
    String diagnostico(int n) {
        synchronized (diag) {
            StringBuilder sb = new StringBuilder();
            int pular = Math.max(0, diag.size() - n), i = 0;
            for (String l : diag) if (i++ >= pular) sb.append(sb.length() > 0 ? "\n" : "").append(l);
            return sb.toString();
        }
    }
    /** Resumo da escuta para a tela: microfone, gravações e exigência. */
    String estadoChamada() {
        PalavraAtivacao pa = palavra;
        if (pa == null) return palavraErro.isEmpty() ? "Carregando a escuta…" : "A escuta não carregou: " + palavraErro;
        int n = pa.numModelos();
        String mic = gravandoChamada ? "gravando" : pa.escutando() ? "ouvindo" : escutaPausada ? "pausado" : "desligado";
        String r = (n == 0 ? "○ Falta gravar \"" + Identidade.nome() + "\"" : "● " + n + " gravações de \"" + Identidade.nome() + "\"")
                + String.format(java.util.Locale.ROOT, " · exigência %.2f", pa.limiar) + " · microfone " + mic;
        if (pa.ultimaDeteccaoEm > 0)
            r += "\nÚltima chamada às " + new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(pa.ultimaDeteccaoEm));
        return r;
    }
    boolean temGravacaoChamada() { PalavraAtivacao pa = palavra; return pa != null && pa.numModelos() > 0; }

    public static final int GRAVACOES_CHAMADA = 8;
    public static final int NEGATIVO_MS = 8000;
    private volatile boolean gravandoChamada = false;
    public interface Progresso { void passo(String msg); }

    /** Grava o Jorge dizendo "Safira" (8 vezes, uma pausa entre elas), depois uma frase qualquer (para saber o que NÃO é
     *  a palavra), e calibra a exigência e o filtro de duração/timbre. Bloqueia: chamar fora da thread principal.
     *  Devolve o resumo para a tela, ou o motivo de não ter dado certo. */
    String gravarChamada(Progresso p) {
        PalavraAtivacao pa = palavra;
        if (pa == null) return palavraErro.isEmpty() ? "A escuta ainda está carregando. Tente de novo em alguns segundos." : "A escuta não carregou: " + palavraErro;
        if (gravandoChamada) return "Já estou gravando.";
        gravandoChamada = true;
        try {
            java.util.concurrent.CountDownLatch pronto = new java.util.concurrent.CountDownLatch(1);
            ui.post(() -> {
                if (recAtivo) { recAtivo = false; recSessao++; try { if (sr != null) { sr.cancel(); sr.destroy(); } } catch (Exception e) { } sr = null; }
                pa.ignorar(false);
                if (!pa.escutando()) pa.iniciar();
                pronto.countDown();
            });
            try { pronto.await(3, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { }
            if (!pa.escutando()) { anotarDiag("gravação: o microfone não abriu"); return "Não consegui abrir o microfone. Confira a permissão do microfone."; }
            anotarDiag("gravação da palavra começou");
            pa.limparModelos();
            pa.iniciarCadastro();
            long fim = SystemClock.elapsedRealtime() + 75_000;
            int mostrado = -1, descartadoMostrado = 0;
            while (pa.numModelos() < GRAVACOES_CHAMADA && SystemClock.elapsedRealtime() < fim) {
                int n = pa.numModelos(), desc = pa.rejeitadas;
                if (n != mostrado || desc != descartadoMostrado) {
                    mostrado = n; descartadoMostrado = desc;
                    p.passo("Diga \"" + Identidade.nome() + "\" (" + (n + 1) + " de " + GRAVACOES_CHAMADA + "), em voz normal, e espere 1 segundo."
                            + (desc > 0 ? "\n" + desc + " ficou de fora (curta, longa ou com barulho junto)." : ""));
                }
                SystemClock.sleep(200);
            }
            pa.fimCadastro();
            int n = pa.numModelos();
            anotarDiag("gravação: " + n + " amostras, " + pa.rejeitadas + " descartadas");
            if (n < 3) { pa.limparModelos(); return "Só peguei " + n + " gravações. Tente num lugar mais quieto, falando \"" + Identidade.nome() + "\" e parando 1 segundo entre cada vez."; }
            pa.zerarNegativo();
            pa.negativo = true;
            for (int s = NEGATIVO_MS / 1000; s > 0; s--) {
                p.passo("Agora fale qualquer coisa SEM dizer " + Identidade.nome() + ", por " + s + " s (por exemplo, conte o que fez hoje).");
                SystemClock.sleep(1000);
            }
            pa.negativo = false;
            String r = pa.calibrar();
            float[] g = pa.ajustarGate();
            prefs.edit().putFloat("dist", pa.limiar).putFloat("dur_min", g[0]).putFloat("dur_max", g[1])
                    .putFloat("zcr_min", g[2]).putFloat("zcr_max", g[3]).apply();
            Log.i(TAG, "gravação da palavra: " + r + String.format(java.util.Locale.ROOT, " filtro dur %.2f-%.2f timbre %.2f-%.2f", g[0], g[1], g[2], g[3]));
            String acerto = "";
            try { org.json.JSONObject j = new org.json.JSONObject(r); acerto = j.optInt("acerto_loo", -1) + " de " + j.optInt("amostras", n); } catch (Exception e) { }
            anotarDiag(String.format(java.util.Locale.ROOT, "gravação pronta: exigência %.2f, acerto %s", pa.limiar, acerto));
            return "Pronto: " + n + " gravações. Ela se reconheceu em " + acerto + String.format(java.util.Locale.ROOT, " (exigência %.2f).", pa.limiar)
                    + " Agora diga \"" + Identidade.nome() + "\", espere vibrar e fale o pedido.";
        } catch (Throwable t) {
            Log.w(TAG, "gravação da palavra: " + t, t);
            return "A gravação falhou: " + t.getMessage();
        } finally {
            if (pa.cadastrando) pa.fimCadastro();
            pa.negativo = false;
            gravandoChamada = false;
            ui.post(() -> { if (escutaPausada || semPython || desbloqueando) pa.parar(); else tentarEscuta(); });
        }
    }
    void definirEscuta(boolean ativa) { ui.post(() -> pausarEscuta(!ativa)); }

    private boolean pythonVivo() {
        if (AUTONOMO) return true;   // o cérebro roda aqui dentro (cerebro/Cerebro.java): não há mais Python para esperar
        if (saiu) return false;
        return esperando.get() > 0 || (ultimoEventos > 0 && SystemClock.elapsedRealtime() - ultimoEventos <= HEARTBEAT_MS);
    }
    // registro dos estados aplicados na bolha (para medir latência): t = quando a bolha mudou, rec = quando o pedido chegou
    private final ArrayList<String> logEstados = new ArrayList<>();
    private volatile String origemEstado = "?";
    private volatile long recebidoEstado = 0;
    private String ultimoVisual = "";
    private void logEstado(String vis) {
        if (vis.equals(ultimoVisual)) return;
        ultimoVisual = vis;
        long agora = System.currentTimeMillis();
        long rec = recebidoEstado > 0 ? recebidoEstado : agora;
        recebidoEstado = 0;
        synchronized (logEstados) {
            if (logEstados.size() >= 300) logEstados.remove(0);
            logEstados.add("{\"t\":" + agora + ",\"rec\":" + rec + ",\"e\":\"" + vis + "\",\"estado\":\"" + estado + "\",\"origem\":\"" + origemEstado + "\"}");
        }
    }
    private volatile long tDet = 0, tIniRec = 0, tPronto = 0, tIniFala = 0, tFimFala = 0;
    private volatile boolean aguardandoPython = false, houveEstadoPython = false;
    private SharedPreferences prefs;
    private Vibrator vibrador;
    private boolean longoDisparou = false;

    private ServerSocket servidor;
    private View toastView;
    private volatile String palavraErro = "";  // modelos da palavra não carregaram (vai no /status)
    private boolean avisouPalavra = false;

    // ------------------------------------------------------------------ log de erros em arquivo (rota /log)
    private static final long LOG_MAX = 200_000;
    private java.io.File arqLog() { return new java.io.File(getFilesDir(), "jarvis.log"); }

    /** Erro que precisa ser diagnosticado depois: vai para o logcat e para o arquivo (com uma rotação). */
    synchronized void registrarErro(String msg) {
        Log.w(TAG, msg);
        try {
            java.io.File f = arqLog();
            if (f.length() > LOG_MAX) f.renameTo(new java.io.File(getFilesDir(), "jarvis.log.1"));
            String linha = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date())
                    + " " + msg.replace('\n', ' ') + "\n";
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(f, true)) { o.write(linha.getBytes(StandardCharsets.UTF_8)); }
        } catch (Exception e) { Log.w(TAG, "log em arquivo: " + e); }
    }

    private synchronized String ultimasLinhas(int n) {
        ArrayDeque<String> ult = new ArrayDeque<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new java.io.FileInputStream(arqLog()), StandardCharsets.UTF_8))) {
            String l;
            while ((l = r.readLine()) != null) { if (ult.size() >= n) ult.pollFirst(); ult.addLast(l); }
        } catch (java.io.FileNotFoundException e) { /* nada registrado ainda */ }
        catch (IOException e) { Log.w(TAG, "ler log: " + e); }
        StringBuilder sb = new StringBuilder("{\"linhas\":[");
        for (String l : ult) { if (sb.charAt(sb.length() - 1) != '[') sb.append(','); sb.append(org.json.JSONObject.quote(l)); }
        return sb.append("]}").toString();
    }

    // ------------------------------------------------------------------ ciclo de vida
    @Override
    public void onCreate() {
        super.onCreate();
        // o Android dá poucos segundos para o startForeground depois do startForegroundService: vem antes de qualquer trabalho pesado
        if (!iniciarForeground()) { stopSelf(); return; }
        instancia = this;
        com.josias.jarvis.cerebro.Armazem.iniciar(this);
        com.josias.jarvis.cerebro.CodigoVoz.usar(this);
        CofrePin.usar(this);  // desbloqueio por voz: PIN cifrado + código da vez
        JarvisNotificacoes.prepararOrdens(this);  // ordens do Claude por notificação (desligadas por padrão)
        new Thread(() -> com.josias.jarvis.cerebro.ModeloLocal.ligar(this), "liga-modelo").start();  // modelo do celular (se baixado e ligado)
        Atualizacao.ligar(this);  // "Jarvis, atualiza" e a verificação a cada 6 h (só avisa; instala só com o toque do Jorge)
        cerebro = new com.josias.jarvis.cerebro.Cerebro(ambiente, new ControleAcessibilidade(), new CapturaTela(this),
                com.josias.jarvis.cerebro.Conversa::completarAgente);
        cerebro.iniciarAgendador();
        AutoanaliseNoite.agendar(this);  // autoanálise todo dia às 01:30
        com.josias.jarvis.cerebro.Avisos.usar(saidaAvisos);
        // rosto anime da Safira (cartão "Rosto da Safira"): troca o orbe pelo rosto e reage à marca de cada resposta dela
        com.josias.jarvis.cerebro.RostoSafira.aoMudar = this::aplicarRosto;
        com.josias.jarvis.cerebro.Roupas.aoMudar.add(aoMudarRoupa);  // corpo inteiro na bolha grande
        com.josias.jarvis.cerebro.Personalidade.aoReagir = m -> ui.post(() -> {
            if (raiz != null && raiz.temRosto()) { raiz.reagir(m); raiz.setAfeto(com.josias.jarvis.cerebro.Personalidade.afeto()); }
        });
        com.josias.jarvis.cerebro.Personalidade.aoGesto = g -> ui.post(() -> { if (raiz != null) raiz.gesto(g); });  // o gesto que ela escolheu
        Despertador.reagendarTudo(this);  // lembretes e alarmes por voz (marca de novo, caso o Android tenha esquecido)
        iniciarTts();
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        dens = getResources().getDisplayMetrics().density;
        usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        km = (KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        launcher = achaLauncher();
        prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
        com.josias.jarvis.cerebro.Segredo.migrar(getSharedPreferences(ConfiguracaoActivity.PREFS_API, MODE_PRIVATE));  // chave da API cifrada
        prefs.edit().putBoolean("ligado", true).apply();  // depois de reiniciar o celular, o Jarvis oferece ligar de novo
        vibrador = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(telaReceiver, f);
        ui.postDelayed(verificarPython, 1000);
        abrirServidor();
        ui.post(this::criarJanela);
        new Thread(() -> {  // carrega os 3 modelos fora da thread principal
            try {
                palavra = new PalavraAtivacao(this, score -> ui.post(() -> aoDetectar(score)));
                palavra.diag = this::anotarDiag;
                palavra.limiar = prefs.getFloat("dist", 0.2f);
                palavra.vadFator = prefs.getFloat("vad_fator", 2.5f);
                palavra.vadMinimo = prefs.getFloat("vad_min", 250f);
                palavra.gate = prefs.getBoolean("gate", true);
                palavra.durMin = prefs.getFloat("dur_min", 0.3f);
                palavra.durMax = prefs.getFloat("dur_max", 1.5f);
                palavra.zcrMin = prefs.getFloat("zcr_min", 0.03f);
                palavra.zcrMax = prefs.getFloat("zcr_max", 0.35f);
                Log.i(TAG, "modelos da palavra carregados em " + palavra.carregar() + " ms");
                if (instancia != this) { palavra.fechar(); palavra = null; return; }  // o serviço morreu durante o carregamento
                anotarDiag(palavra.numModelos() == 0 ? "escuta carregada, mas falta gravar \"" + Identidade.nome() + "\" (tela do app)"
                        : "escuta carregada com " + palavra.numModelos() + " gravações");
                escutaPausada = prefs.getBoolean("pausada", false);
                ui.post(() -> { if (instancia != this) return; aplicarVisual(); tentarEscuta(); });
            } catch (Throwable e) {
                palavra = null;
                palavraErro = String.valueOf(e);
                registrarErro("palavra de ativação indisponível: " + e);
                anotarDiag("a escuta não carregou: " + e);
            }
        }, "carregar-modelos").start();
        ui.postDelayed(ciclo, 1000);
        vigiarDepuracao();
        VigiaJob.agendar(this);  // se o sistema matar o processo, o vigia religa (ou avisa)
        Log.i(TAG, "serviço criado, launcher=" + launcher);
    }

    @Override
    public int onStartCommand(Intent it, int flags, int startId) {
        if (it != null && it.hasExtra("token")) {
            token = it.getStringExtra("token");
            Log.i(TAG, "token recebido");
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public void onDestroy() {
        com.josias.jarvis.cerebro.Confirmacao.cancelar();
        com.josias.jarvis.cerebro.Avisos.usar(null);
        com.josias.jarvis.cerebro.RostoSafira.aoMudar = null;
        com.josias.jarvis.cerebro.Roupas.aoMudar.remove(aoMudarRoupa);
        if (volumeFala != null) { volumeFala.liberar(); volumeFala = null; }
        com.josias.jarvis.cerebro.Personalidade.aoReagir = null;
        com.josias.jarvis.cerebro.Personalidade.aoGesto = null;
        fecharCartao();  // direto: o removeCallbacksAndMessages abaixo apagaria um post e o cartão ficaria na tela
        instancia = null;
        if (cerebro != null) { cerebro.parar(); cerebro.fila.shutdownNow(); }
        com.josias.jarvis.cerebro.ModeloLocal.desligar();  // o servidor do modelo não fica rodando com o Jarvis desligado
        ui.removeCallbacksAndMessages(null);
        try { unregisterReceiver(telaReceiver); } catch (Exception e) { }
        try { if (sr != null) { sr.destroy(); sr = null; } } catch (Exception e) { }
        try { synchronized (motivosBaixo) { motivosBaixo.clear(); } focoAudio(false); } catch (Exception e) { }
        try { if (redeWifi != null) ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).unregisterNetworkCallback(redeWifi); } catch (Exception e) { }
        try { if (servidor != null) servidor.close(); } catch (IOException e) { }
        pool.shutdownNow();
        if (palavra != null) palavra.fechar();
        try { if (tts != null) tts.shutdown(); } catch (Exception e) { }
        tirarJanela();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ depuração sem fio (shell sem Shizuku)
    private android.net.ConnectivityManager.NetworkCallback redeWifi;

    /** Pareado pela depuração sem fio: ao conectar no Wi-Fi (e a cada 10 min) religa ela, a acessibilidade e as
     *  notificações se o Android/HyperOS desligou alguma. */
    private void vigiarDepuracao() {
        final android.content.Context app = getApplicationContext();
        redeWifi = new android.net.ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(android.net.Network n) { com.josias.jarvis.adb.DepuracaoSemFio.restaurar(app, null); }
        };
        try {
            ((android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE)).registerNetworkCallback(
                    new android.net.NetworkRequest.Builder().addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI).build(), redeWifi);
        } catch (RuntimeException e) { redeWifi = null; Log.w(TAG, "sem aviso de Wi-Fi: " + e); }
        ui.postDelayed(new Runnable() {
            public void run() {
                if (com.josias.jarvis.adb.DepuracaoSemFio.pareado(app)
                        && (!com.josias.jarvis.adb.DepuracaoSemFio.conectado() || JarvisAcessibilidade.instancia == null))
                    com.josias.jarvis.adb.DepuracaoSemFio.restaurar(app, null);
                ui.postDelayed(this, 10 * 60 * 1000);
            }
        }, 10 * 60 * 1000);
    }

    /** Sobe o serviço em primeiro plano. Falso se o Android recusou (aí o serviço deve parar, sem abrir microfone nem servidor). */
    private boolean iniciarForeground() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("jarvis", "Jarvis", NotificationManager.IMPORTANCE_MIN));
        Bitmap b = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        c.drawCircle(24, 24, 20, p);
        Notification n = new Notification.Builder(this, "jarvis")
                .setSmallIcon(Icon.createWithBitmap(b))
                .setContentTitle("Jarvis")
                .setContentIntent(android.app.PendingIntent.getActivity(this, 0, new Intent(this, ChatActivity.class),
                        android.app.PendingIntent.FLAG_IMMUTABLE))  // tocar na notificação abre o chat com a Safira
                .setOngoing(true)
                .build();
        // com microfone; se o Android recusar (início em segundo plano pelo shell, Android 12+ lança também
        // ForegroundServiceStartNotAllowedException), tenta só com SPECIAL_USE; se recusar de novo, desiste sem derrubar o app
        try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            micFgs = true;
        } catch (RuntimeException e) {
            Log.w(TAG, "startForeground com microfone recusado: " + e);
            try { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE); }
            catch (RuntimeException e2) { Log.w(TAG, "startForeground recusado: " + e2); return false; }
        }
        notificacao = n;
        return true;
    }

    private String achaLauncher() {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = getPackageManager().resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null ? ri.activityInfo.packageName : "";
    }

    // ------------------------------------------------------------------ tela / bloqueio
    private final BroadcastReceiver telaReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_SCREEN_OFF.equals(a)) { bloqueado = true; esconderCodigo(); }
            else if (Intent.ACTION_USER_PRESENT.equals(a)) { bloqueado = false; com.josias.jarvis.cerebro.Avisos.momentoLivre(); mostrarCodigoNovo(); }
            else if (Intent.ACTION_SCREEN_ON.equals(a)) bloqueado = km.isKeyguardLocked();
            ui.post(JarvisService.this::reconciliar);
        }
    };

    // ------------------------------------------------------------------ ciclo de 1 s: contexto
    private final Runnable ciclo = new Runnable() {
        @Override public void run() {
            long proximo = 1000;
            try {
                boolean interativo = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
                bloqueado = km.isKeyguardLocked() || !interativo;
                proximo = periodoDoCiclo(interativo);
                reconciliar();
                vigiarEscuta();
                if (!palavraErro.isEmpty() && !avisouPalavra && !bloqueado) {  // com a tela bloqueada o aviso espera
                    avisouPalavra = true;
                    toast("Palavra '" + Identidade.nome() + "' indisponível");
                    Log.i(TAG, "aviso mostrado: palavra indisponível");
                }
            } catch (Exception e) {
                Log.w(TAG, "ciclo: " + e);
            }
            ui.postDelayed(this, proximo);
        }
    };

    /** Tela acesa: a cada 1 s. Tela apagada: a cada 5 s (o receiver da tela já reconcilia na hora quando ela acende), para o
     *  processo não acordar a CPU toda hora. */
    static long periodoDoCiclo(boolean telaInterativa) { return telaInterativa ? 1000 : 5000; }
    // vigia da escuta: se o microfone caiu (ligação, outro app, erro de leitura) ou o iniciar() falhou, a palavra ficava
    // morta até algum evento religar; agora o ciclo tenta de novo, com espera crescente (2, 4, 8... até 30 s)
    private int escutaFalhas = 0;
    private long escutaProxima = 0;

    private void vigiarEscuta() {
        PalavraAtivacao p = palavra;
        if (p == null || p.escutando()) { escutaFalhas = 0; return; }
        long agora = SystemClock.elapsedRealtime();
        if (agora < escutaProxima) return;
        tentarEscuta();
        escutaProxima = agora + PalavraAtivacao.esperaReligar(escutaFalhas);
    }

    private void consultarPrimeiroPlano() {
        long agora = System.currentTimeMillis();
        long ini = ultimaConsulta == 0 ? agora - 6 * 3600_000L : ultimaConsulta - 2000;
        UsageEvents ev = usm.queryEvents(ini, agora);
        UsageEvents.Event e = new UsageEvents.Event();
        while (ev != null && ev.hasNextEvent()) {
            ev.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.ACTIVITY_RESUMED) fgPkg = e.getPackageName();
        }
        ultimaConsulta = agora;
    }

    /** Aplica visibilidade e modo conforme o contexto atual. Só mexe na janela quando algo mudou. */
    /** O chat do app está na frente: a bolha some para não cobrir as mensagens (o cabeçalho do chat mostra o estado). */
    private volatile boolean chatNaFrente = false;

    static void chatNaFrente(boolean frente) {
        JarvisService s = instancia;
        if (s == null) return;
        s.ui.post(() -> { s.chatNaFrente = frente; s.reconciliar(); });
    }

    private void reconciliar() {
        boolean deve = quer && !bloqueado && !chatNaFrente;
        if (deve && !visivel) mostrarJanela();
        else if (!deve && visivel) esconderJanela();
        String alvo = modoForcado != null ? modoForcado : (expandida ? "home" : "app");
        if (!alvo.equals(modoAtual)) trocarModo(alvo);
    }

    // ------------------------------------------------------------------ janela
    private int dp(float v) { return Math.round(v * dens); }
    private int telaL() { return wm.getCurrentWindowMetrics().getBounds().width(); }
    private int telaA() { return wm.getCurrentWindowMetrics().getBounds().height(); }
    // Janela do modo app = anéis (raio 32*ANEL_MAX) em volta do orbe; home = tudo na escala 2,6.
    static final float APP_L = 92, APP_A = 106, APP_CY = 46;
    static final float HOME_L = 240, HOME_A = 246, HOME_CY = 120;
    static final float ORBE = 64, BORDA_DP = 4;  // distância orbe-borda da tela no encaixe
    /** Bolha grande com o corpo inteiro da Safira (roupas do cartão "Rosto da Safira"): janela alta, em pé. */
    static final float CORPO_L = 250, CORPO_A = 500;
    private boolean corpoNaBolha() { return raiz != null && raiz.temCorpo(); }
    private int larg(String m) { return "home".equals(m) ? dp(corpoNaBolha() ? CORPO_L : HOME_L) : dp(APP_L); }
    private int alt(String m) {
        if (!"home".equals(m)) return dp(APP_A);
        return corpoNaBolha() ? Math.min(dp(CORPO_A), Math.round(telaA() * 0.75f)) : dp(HOME_A);
    }

    /** A roupa ou a lista mudou (voz, cartão, ela mesma): a bolha grande redesenha e acerta o tamanho. */
    private final Runnable aoMudarRoupa = () -> ui.post(() -> {
        if (raiz == null) return;
        raiz.setCorpo(com.josias.jarvis.cerebro.RostoSafira.aparece());
        if (visivel && "home".equals(modoAtual)) {
            int[] p = new int[2];
            alvoPosicao(modoAtual, p);
            if (lp.width != larg(modoAtual) || lp.height != alt(modoAtual)) animarJanela(p[0], p[1], larg(modoAtual), alt(modoAtual), 250);
        }
    });
    /** x da janela (px) para o orbe ficar a BORDA_DP da borda; a janela passa da tela (FLAG_LAYOUT_NO_LIMITS). */
    private int xMin() { return dp(BORDA_DP) - dp((APP_L - ORBE) / 2); }
    private int xMax() { return telaL() - dp(BORDA_DP) - dp((APP_L - ORBE) / 2) - dp(ORBE); }

    private void alvoPosicao(String m, int[] out) {
        int w = larg(m), h = alt(m);
        if ("home".equals(m)) { out[0] = (telaL() - w) / 2; out[1] = (telaA() - h) / 2; }
        else {
            if (appY < 0) appY = (int) (telaA() * 0.4f);
            out[0] = ladoDireito ? xMax() : xMin();
            out[1] = Math.max(0, Math.min(appY, telaA() - h));
        }
    }

    /** Orbe ou rosto anime da Safira, conforme o cartão "Rosto da Safira" (e só com a Safira). */
    /** O volume da voz dela, para a boca do rosto (só com o rosto ligado). */
    private volatile VolumeDaFala volumeFala;

    /** Põe a fala na sessão de áudio que o rosto mede (se o rosto está ligado e o aparelho deixou). */
    private void naSessaoDoRosto(Bundle p) {
        VolumeDaFala v = volumeFala;
        if (v != null && v.sessao() != 0) p.putInt(TextToSpeech.Engine.KEY_PARAM_SESSION_ID, v.sessao());
    }

    void aplicarRosto() {
        ui.post(() -> {
            if (raiz == null) return;
            Log.i(TAG, "rosto: cartão " + (com.josias.jarvis.cerebro.RostoSafira.ligado() ? "ligado" : "desligado")
                    + ", " + (Identidade.safira() ? "Safira" : "Jarvis original"));
            if (com.josias.jarvis.cerebro.RostoSafira.aparece()) {
                raiz.setRosto(com.josias.jarvis.cerebro.RostoSafira.aparencia());
                raiz.setAfeto(com.josias.jarvis.cerebro.Personalidade.afeto());
                raiz.setCorpo(true);
                if (volumeFala == null) volumeFala = new VolumeDaFala(this, n -> ui.post(() -> { if (raiz != null) raiz.volumeFala(n); }));
            } else {
                raiz.setRosto(null);
                raiz.setCorpo(false);
                if (volumeFala != null) { volumeFala.liberar(); volumeFala = null; }
            }
        });
    }

    private void criarJanela() {
        raiz = new BolhaView(this, APP_CY / APP_A, HOME_CY / HOME_A);
        raiz.setToque(this::tratarToque);
        raiz.setEstado(escutaPausada ? "pausado" : semPython ? "semPython" : estado);
        raiz.setModo("home".equals(modoAtual), false);
        aplicarRosto();

        lp = new WindowManager.LayoutParams(larg(modoAtual), alt(modoAtual),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        int[] p = new int[2];
        alvoPosicao(modoAtual, p);
        lp.x = p[0]; lp.y = p[1];
        reconciliar();
    }

    private boolean semSobreposicaoAvisada = false;

    private void mostrarJanela() {
        if (visivel || raiz == null) return;
        if (!android.provider.Settings.canDrawOverlays(this)) {  // sem a permissão o addView lança a cada tentativa (1 por segundo)
            if (!semSobreposicaoAvisada) {
                semSobreposicaoAvisada = true;
                Log.w(TAG, "sem permissão de sobreposição: a bolha não aparece");
                anotarDiag("a bolha não aparece: falta a permissão \"aparecer sobre outros apps\" (tela do app)");
            }
            return;
        }
        semSobreposicaoAvisada = false;
        try {
            int[] p = new int[2];
            alvoPosicao(modoAtual, p);
            lp.width = larg(modoAtual); lp.height = alt(modoAtual); lp.x = p[0]; lp.y = p[1];
            wm.addView(raiz, lp);
            visivel = true;
            Log.i(TAG, "bolha visível (" + modoAtual + ") em " + lp.x + "," + lp.y + " " + lp.width + "x" + lp.height);
            if (!micFgs && notificacao != null) {  // janela de sobreposição visível = exceção para FGS de microfone
                try {
                    startForeground(1, notificacao, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
                    micFgs = true;
                    Log.i(TAG, "FGS com microfone ativo");
                } catch (SecurityException e) { Log.w(TAG, "FGS microfone recusado: " + e.getMessage()); }
            }
        } catch (Exception e) {
            Log.e(TAG, "addView falhou: " + e);
        }
    }

    private void esconderJanela() {
        if (!visivel) return;
        if (anim != null) anim.cancel();
        tirarJanela();
        Log.i(TAG, "bolha escondida");
    }

    private void tirarJanela() {
        if (visivel && raiz != null) {
            try { wm.removeView(raiz); } catch (Exception e) { }
        }
        visivel = false;
    }

    private void trocarModo(String novo) {
        String antigo = modoAtual;
        modoAtual = novo;
        trocaModoMs = SystemClock.elapsedRealtime();
        Log.i(TAG, "modo " + antigo + " -> " + novo);
        if (raiz != null) raiz.setModo("home".equals(novo), visivel);
        if (!visivel) return;
        int[] p = new int[2];
        alvoPosicao(novo, p);
        animarJanela(p[0], p[1], larg(novo), alt(novo), 300);
    }

    private void animarJanela(int x, int y, int w, int h, long ms) {
        if (anim != null) anim.cancel();
        final int x0 = lp.x, y0 = lp.y, w0 = lp.width, h0 = lp.height;
        anim = ValueAnimator.ofFloat(0f, 1f);
        anim.setDuration(ms);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            lp.x = (int) (x0 + (x - x0) * f); lp.y = (int) (y0 + (y - y0) * f);
            lp.width = (int) (w0 + (w - w0) * f); lp.height = (int) (h0 + (h - h0) * f);
            if (visivel) { try { wm.updateViewLayout(raiz, lp); } catch (Exception e) { } }
        });
        anim.start();
    }

    // ------------------------------------------------------------------ toque nativo: arrastar e encaixar
    private float downX, downY; private int iniX, iniY; private boolean arrastando;

    private boolean tratarToque(MotionEvent e) {
        boolean app = "app".equals(modoAtual);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (anim != null) anim.cancel();
                downX = e.getRawX(); downY = e.getRawY(); iniX = lp.x; iniY = lp.y; arrastando = false;
                longoDisparou = false;
                ui.postDelayed(toqueLongo, 600);
                return true;
            case MotionEvent.ACTION_MOVE: {
                if (!app) return true;
                float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                if (!arrastando && Math.hypot(dx, dy) > ViewConfiguration.get(this).getScaledTouchSlop()) { arrastando = true; ui.removeCallbacks(toqueLongo); }
                if (arrastando) {
                    lp.x = Math.max(xMin(), Math.min((int) (iniX + dx), xMax()));
                    lp.y = Math.max(0, Math.min((int) (iniY + dy), telaA() - lp.height));
                    try { wm.updateViewLayout(raiz, lp); } catch (Exception ex) { }
                }
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                ui.removeCallbacks(toqueLongo);
                if (longoDisparou) { longoDisparou = false; arrastando = false; return true; }
                if (arrastando) {
                    ladoDireito = lp.x + lp.width / 2 > telaL() / 2;  // centro da janela = centro do orbe
                    appY = lp.y;
                    int[] p = new int[2];
                    alvoPosicao("app", p);
                    animarJanela(p[0], p[1], lp.width, lp.height, 250);
                    enfileirar("{\"tipo\":\"arraste\",\"fim\":true,\"lado\":\"" + (ladoDireito ? "direita" : "esquerda")
                            + "\",\"y\":" + appY + "}");
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                    enfileirar("{\"tipo\":\"toque\"}");
                    expandida = !expandida;  // toque: abre/fecha a bolha grande
                    reconciliar();
                }
                arrastando = false;
                return true;
        }
        return true;
    }

    private void enfileirar(String json) {
        if (AUTONOMO) return;   // ninguém lê a fila: o cérebro está no próprio app
        synchronized (eventos) {
            if (eventos.size() >= 100) eventos.pollFirst();
            eventos.addLast(json);
            eventos.notifyAll();
        }
    }

    // ------------------------------------------------------------------ reconhecimento do comando (Google, pt-BR)
    private SpeechRecognizer sr;
    private String srModo = "", srEfetivo = "";
    private boolean srOndeviceDisp = false;
    private long srFimFalaMs = 0;
    private volatile boolean recAtivo = false;
    private int recSessao = 0;

    /** O que ele já falou nesta fala (trechos juntados) e quantas vezes o microfone reabriu esperando ele continuar. */
    private String recAcumulado = "";
    private int recContinuacoes = 0;
    /** Já reabriu uma vez nesta fala porque o reconhecedor falhou antes de ouvir (ocupado, desconectou...). */
    private boolean recRetentou = false;
    /** Na conversa seguida, já reabriu uma vez esperando ele começar a responder. */
    private boolean recEsperouMais = false;
    /** Quando o reconhecedor local (no celular) travou por último; por 2 h a escuta usa o do Google online. */
    private long localTravouEm = 0;
    static final long LOCAL_PAUSA_MS = 2 * 60 * 60_000;  // 2 h

    /** Quanto esperar ele voltar a falar depois que o reconhecedor fecha a frase (cartão Chamar a Safira; 0 desliga). */
    private long esperaFalaMs() { return prefs.getLong("espera_fala_ms", com.josias.jarvis.cerebro.FimDaFala.JANELA_PADRAO_MS); }

    /** modo: "ondevice" (reconhecedor local do Google), "aiai" (Android System Intelligence explícito), "padrao" (serviço do sistema). */
    private void escutarComando(String modo) {
        if (recAtivo) return;
        if (vozPeloPedido()) {  // celular bloqueado: a voz do pedido também é conferida
            if (!"0".equals(getSharedPreferences("seguranca", MODE_PRIVATE).getString("desb_junto", ""))) {
                // o reconhecedor do Google entende o texto e, ao mesmo tempo, ela grava o mesmo áudio para medir a voz
                if (palavra != null && palavra.escutando()) palavra.parar();
                if (tee != null) tee.parar();
                tee = Gravador.Continuo.iniciar(15000);
                if (tee != null) anotarPedido("celular bloqueado: gravando junto com o reconhecedor para medir sua voz");
            } else if (pedidoBloqueadoComVozPropria()) return;  // aqui o Android não deixa gravar junto: grava ela mesma
        }
        recAtivo = true;
        recAcumulado = "";
        recContinuacoes = 0;
        recRetentou = false;
        recEsperouMais = false;
        abaixarMidia(true);
        boolean localTravado = localTravouEm > 0 && SystemClock.elapsedRealtime() - localTravouEm < LOCAL_PAUSA_MS;
        abrirReconhecedor(localTravado && !"padrao".equals(modo) ? "padrao" : modo, 0);  // o local travou há pouco: usa o do Google
    }

    /** Abre o reconhecedor. {@code janela} > 0: é a continuação de uma fala (ele parou um instante); se ele não voltar a
     *  falar nesse tempo depois do microfone abrir, a fala acaba com o que já tinha (ver FimDaFala). */
    private void abrirReconhecedor(String modo, long janela) {
        final boolean continuacao = janela > 0;
        final int minha = ++recSessao;
        final long t0 = SystemClock.elapsedRealtime();
        // o microfone é de um só: com a escuta do nome aberta (por exemplo a do corte durante a fala), o reconhecedor
        // do Google recebe silêncio e a fala some
        if (palavra != null && palavra.escutando()) { Log.i(TAG, "rec: soltei a escuta do nome antes de ouvir o pedido"); palavra.parar(); }
        try {
            if (sr != null) { try { sr.destroy(); } catch (Exception e) { } sr = null; }
            // política: ondevice quando disponível; senão o reconhecedor padrão do Google (aceito pelo Josias)
            srOndeviceDisp = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(this);
            if ("ondevice".equals(modo) && srOndeviceDisp) {
                sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
                srEfetivo = "ondevice";
            } else if ("aiai".equals(modo)) {
                sr = SpeechRecognizer.createSpeechRecognizer(this, new ComponentName("com.google.android.as",
                        "com.google.android.apps.miphone.aiai.app.AiAiSpeechRecognitionService"));
                srEfetivo = "aiai";
            } else {
                sr = SpeechRecognizer.createSpeechRecognizer(this);
                srEfetivo = "padrao";
            }
            srModo = modo;
            recParcial = ""; recParciais = 0;
            if (!continuacao) { srFimFalaMs = 0; tPronto = tIniFala = tFimFala = 0; tIniRec = System.currentTimeMillis(); }
            Log.i(TAG, "rec: pedido=" + modo + " efetivo=" + srEfetivo + " ondevice_disponivel=" + srOndeviceDisp);
            if (!continuacao) anotarPedido("abri o reconhecedor " + nomeMotor(srEfetivo) + (srOndeviceDisp ? "" : " (o do celular não está disponível)"));
            if (!SpeechRecognizer.isRecognitionAvailable(this) && !srOndeviceDisp) anotarDiag("o celular não tem reconhecedor de voz (instale/ative o app Google)");
            sr.setRecognitionListener(new RecognitionListener() {
                String parcial = "";
                boolean falou = false, fechouCedo = false, fimAnotado = false;
                final com.josias.jarvis.cerebro.FimDaFala.Medidor med = new com.josias.jarvis.cerebro.FimDaFala.Medidor();
                /** Voltou a falar de verdade: texto novo, ou voz contínua pelo volume (só o "começou" do reconhecedor
                 *  dispara com barulho e segurava a escuta até o tempo esgotar). Sem medida de volume, vale o "começou". */
                boolean voltou() { return !parcial.isEmpty() || (med.temMedida() ? med.falou() : falou); }
                public void onReadyForSpeech(Bundle b) {
                    recProntoSessao = minha;
                    if (!continuacao) tPronto = System.currentTimeMillis();
                    Log.i(TAG, "rec(" + modo + (continuacao ? ", continuação" : "") + ") pronto +" + (SystemClock.elapsedRealtime() - t0) + " ms");
                    if (!continuacao) anotarPedido("microfone do pedido aberto em " + (SystemClock.elapsedRealtime() - t0) + " ms");
                    if (continuacao) {
                        ui.postDelayed(() -> { if (!voltou()) acabarFala(minha, "parou de falar"); }, janela);
                        // barulho segurando a continuação sem virar texto: não espera o tempo esgotar
                        ui.postDelayed(() -> { if (parcial.isEmpty()) acabarFala(minha, "só barulho depois da pausa"); }, janela + 2000);
                    }
                }
                public void onBeginningOfSpeech() {
                    falou = true;
                    recFalouSessao = minha;
                    // som que não vira nenhuma palavra (barulho, música, a própria voz dela): o reconhecedor segurava
                    // até 8 s; fala de verdade dá o primeiro pedaço de texto em menos de 1 s
                    ui.postDelayed(() -> {
                        // com voz contínua (ele está falando e a primeira palavra só atrasou) espera até o dobro
                        if (parcial.isEmpty() && !fechouCedo && recAtivo && recSessao == minha && med.temMedida() && med.falou()) {
                            ui.postDelayed(() -> {
                                if (parcial.isEmpty() && !fechouCedo && recAtivo && recSessao == minha) {
                                    fechouCedo = true;
                                    anotarPedido("ouvi voz, mas nenhuma palavra em " + (2 * SOM_SEM_PALAVRA_MS / 1000) + " s: fechei");
                                    try { if (sr != null) sr.stopListening(); } catch (Exception e) { }
                                }
                            }, SOM_SEM_PALAVRA_MS);
                        } else if (parcial.isEmpty() && !fechouCedo && recAtivo && recSessao == minha) {
                            fechouCedo = true;
                            anotarPedido("ouvi som, mas nenhuma palavra em " + (SOM_SEM_PALAVRA_MS / 1000) + " s: fechei");
                            try { if (sr != null) sr.stopListening(); } catch (Exception e) { }
                        }
                    }, SOM_SEM_PALAVRA_MS);
                    if (!continuacao) { tIniFala = System.currentTimeMillis(); anotarPedido("ouvi você começar a falar"); }
                    Log.i(TAG, continuacao ? "rec: ele voltou a falar" : "rec fala começou");
                }
                public void onRmsChanged(float v) {
                    long agora = SystemClock.elapsedRealtime();
                    med.rms(v, agora);
                    // ele calou e o texto já veio: fecha agora, sem esperar o silêncio longo do reconhecedor
                    if (!fechouCedo && recAtivo && recSessao == minha && med.acabou(agora, parcial)) {
                        fechouCedo = true;
                        recFechouCedoSessao = minha;
                        Log.i(TAG, "rec: silêncio depois da fala, fechei o pedido");
                        anotarPedido("você parou de falar (silêncio pelo volume): fechei o pedido sem esperar o reconhecedor");
                        try { if (sr != null) sr.stopListening(); } catch (Exception e) { }
                    }
                }
                public void onBufferReceived(byte[] b) { }
                public void onEndOfSpeech() {
                    srFimFalaMs = System.currentTimeMillis(); Log.i(TAG, "rec fim da fala");
                    if (!continuacao && !fimAnotado) anotarPedido("fim da fala (" + recParciais + (recParciais == 1 ? " pedaço de texto" : " pedaços de texto") + " até aqui)");
                    fimAnotado = true;  // alguns reconhecedores avisam o fim duas vezes
                }
                public void onPartialResults(Bundle b) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (r != null && !r.isEmpty() && !r.get(0).isEmpty()) { parcial = r.get(0); recParcial = parcial; recParciais++; Log.i(TAG, "rec parcial: " + com.josias.jarvis.cerebro.Texto.paraLog(parcial, true)); }
                }
                public void onResults(Bundle b) {
                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    // das alternativas, a com os nomes dele (Safira, Luna...); sem a censura do Google
                    String t = (r != null && !r.isEmpty()) ? com.josias.jarvis.cerebro.Transcricao.escolher(r) : null;
                    if (t == null || t.isEmpty()) t = com.josias.jarvis.cerebro.Transcricao.corrigir(parcial);
                    Log.i(TAG, "rec resultado (" + (SystemClock.elapsedRealtime() - t0) + " ms): " + com.josias.jarvis.cerebro.Texto.paraLog(t, true));
                    if (!continuacao)  // na continuação, o diagnóstico sai em fimDoTrecho (com os trechos juntos)
                        anotarPedido(t == null || t.trim().isEmpty() ? "pedido: o reconhecedor devolveu vazio"
                                : com.josias.jarvis.cerebro.Texto.sensivel(t) ? "pedido entendido (tem código ou senha: escondido aqui)"
                                : "pedido entendido: \"" + t + "\"");
                    fimDoTrecho(minha, modo, t, 0, continuacao);
                }
                public void onError(int e) {
                    Log.i(TAG, "rec erro " + e + " (" + (SystemClock.elapsedRealtime() - t0) + " ms), parcial=" + com.josias.jarvis.cerebro.Texto.paraLog(parcial, true));
                    boolean semNovidade = continuacao && parcial.isEmpty() && (e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || e == SpeechRecognizer.ERROR_NO_MATCH);
                    if (!semNovidade)  // na continuação, "não ouvi fala" só quer dizer que ele já tinha terminado
                        anotarPedido("pedido: erro " + e + " do reconhecedor (" + erroRec(e) + ")" + (parcial.isEmpty() || com.josias.jarvis.cerebro.Texto.sensivel(parcial) ? "" : ", parcial \"" + parcial + "\""));
                    fimDoTrecho(minha, modo, com.josias.jarvis.cerebro.Transcricao.corrigir(parcial), e, continuacao);
                }
                public void onEvent(int t, Bundle b) { }
            });
            Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
            it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5);  // alternativas: Transcricao.escolher fica com a que tem o nome de chamada
            semCensuraComVocabulario(it);
            it.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L);
            it.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 800L);
            it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
            sr.startListening(it);
            // fala comprida: antes cortava em 12 s no meio da frase; agora 30 s por trecho (e o trecho seguinte continua)
            ui.postDelayed(() -> { if (recAtivo && recSessao == minha) {
                Log.i(TAG, "rec: tempo esgotado");
                if (!continuacao) anotarPedido("o reconhecedor não terminou em " + (TRECHO_MAX_MS / 1000) + " s (" + recParciais + " pedaços de texto): fechei");
                try { sr.stopListening(); } catch (Exception e) { }
                ui.postDelayed(() -> fimDoTrecho(minha, modo, com.josias.jarvis.cerebro.Transcricao.corrigir(recParcial), -1, continuacao), 2500); } }, continuacao ? CONTINUACAO_MAX_MS : TRECHO_MAX_MS);
            // continuação que nem abriu o microfone a tempo: fica com o que ele já tinha falado
            if (continuacao) ui.postDelayed(() -> { if (recProntoSessao != minha) acabarFala(minha, "o microfone demorou a reabrir"); }, 2500);
        } catch (Throwable e) {
            Log.w(TAG, "rec falhou ao iniciar: " + e);
            anotarDiag("o reconhecedor de voz não abriu: " + e);
            fimDoTrecho(minha, modo, "", -2, continuacao);
        }
    }

    // ------------------------------------------------------------------ música baixa enquanto ouve o pedido
    private android.media.AudioFocusRequest focoEscuta;

    /** Por que a música dos outros apps está baixa agora ("ouvindo" o pedido, "falando"): só volta quando não sobra nenhum. */
    private final java.util.Set<String> motivosBaixo = new java.util.HashSet<>();

    /** Enquanto ouve o pedido, pede ao Android para abaixar a música (volta sozinha ao terminar), como os assistentes. */
    private void abaixarMidia(boolean abaixar) { abaixarPor("ouvindo", abaixar); }

    /** Abaixa (ou devolve) o som dos outros apps por um motivo; o foco de áudio é pedido no primeiro e solto no último. */
    private void abaixarPor(String motivo, boolean abaixar) {
        boolean pedir, soltar;
        synchronized (motivosBaixo) {
            boolean antes = !motivosBaixo.isEmpty();
            if (abaixar) motivosBaixo.add(motivo); else motivosBaixo.remove(motivo);
            boolean depois = !motivosBaixo.isEmpty();
            pedir = !antes && depois; soltar = antes && !depois;
        }
        if (pedir) focoAudio(true); else if (soltar) focoAudio(false);
    }

    private void focoAudio(boolean abaixar) {
        try {
            android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
            if (abaixar) {
                if (focoEscuta == null) focoEscuta = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                        .setAudioAttributes(new android.media.AudioAttributes.Builder()
                                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
                                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .build();
                am.requestAudioFocus(focoEscuta);
            } else if (focoEscuta != null) am.abandonAudioFocusRequest(focoEscuta);
        } catch (RuntimeException e) { Log.w(TAG, "foco de áudio: " + e); }
    }

    static final long TRECHO_MAX_MS = 20_000;
    /** Começou a "ouvir fala" e nenhuma palavra veio nesse tempo: é barulho, fecha. */
    static final long SOM_SEM_PALAVRA_MS = 5_000;  // reconhecedor online em rede lenta demora para o primeiro texto parcial: 3 s cortava pedido de verdade
    /** Depois de ela terminar, quanto até a escuta do nome voltar (eram 3 s: chamadas nesse meio se perdiam). */
    static final long VOLTA_A_ESCUTAR_MS = 600;
    /** Continuação: música ou TV no fundo fazem o reconhecedor achar que ele ainda fala; não segura mais que isso. */
    static final long CONTINUACAO_MAX_MS = 10_000;

    /** Última sessão do reconhecedor que abriu o microfone (onReadyForSpeech) / que ouviu ele começar a falar. */
    private int recProntoSessao = 0, recFalouSessao = 0;
    /** Sessão que o app fechou por ter medido o silêncio depois da fala: aí não reabre para esperar mais. */
    private int recFechouCedoSessao = 0;
    /** Último texto parcial da sessão aberta e quantos chegaram (para o diagnóstico e o tempo esgotado). */
    private String recParcial = "";
    private int recParciais = 0;

    static String nomeMotor(String efetivo) {
        return "padrao".equals(efetivo) ? "do Google (online)" : "aiai".equals(efetivo) ? "do sistema (AiAi)" : "do celular (offline)";
    }

    /** Um trecho acabou (a frase fechou, ou deu erro): se ele pode estar no meio da fala, reabre o microfone um instante
     *  para ouvir o resto; se não, a fala inteira (todos os trechos juntos) vai para o cérebro. */
    private void fimDoTrecho(int sessao, String modo, String texto, int erro, boolean continuacao) {
        if (!recAtivo || recSessao != sessao) return;
        String novo = texto == null ? "" : texto.trim();
        // só depois de ele chamar pelo nome: na conversa seguida (ela acabou de falar), som sem palavra é barulho
        // e a conversa termina calada, sem "Não peguei"
        if (!continuacao && novo.isEmpty() && recAcumulado.isEmpty() && seguindo > 0 && !recEsperouMais
                && erro == SpeechRecognizer.ERROR_SPEECH_TIMEOUT && recFalouSessao != sessao) {
            // conversa seguida e ele ainda não começou a responder (o Google desiste em ~5 s): espera mais uma vez
            recEsperouMais = true;
            anotarPedido("conversa seguida: você ainda não tinha falado; continuei ouvindo");
            try { if (sr != null) sr.destroy(); } catch (Exception e) { }
            sr = null;
            ui.postDelayed(() -> { if (recAtivo && recSessao == sessao) abrirReconhecedor(modo, 0); }, 150);
            return;
        }
        boolean ouviuSemTexto = seguindo == 0 && recFalouSessao == sessao && (erro == 0 || erro == -1 || erro == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || erro == SpeechRecognizer.ERROR_NO_MATCH);
        if (!continuacao && novo.isEmpty() && recAcumulado.isEmpty() && !recRetentou && ouviuSemTexto) {
            // ele falou (o reconhecedor ouviu) e não voltou texto nenhum: antes virava "Não entendi, pode repetir?"
            // calado de causa. Troca de reconhecedor (o do celular pelo do Google online, ou o contrário) e pede de novo
            recRetentou = true;
            if (!"padrao".equals(srEfetivo)) localTravouEm = SystemClock.elapsedRealtime();
            String outro = !"padrao".equals(srEfetivo) ? "padrao" : srOndeviceDisp ? "ondevice" : "padrao";
            anotarPedido("ouvi você falar, mas o reconhecedor " + nomeMotor(srEfetivo) + " não devolveu texto (erro " + erro + "): troquei pelo " + nomeMotor(outro) + " e pedi para repetir");
            try { if (sr != null) sr.destroy(); } catch (Exception e) { }
            sr = null;
            vibrarDuplo();
            toast("Não peguei. Fala de novo.");
            ui.postDelayed(() -> { if (recAtivo && recSessao == sessao) abrirReconhecedor(outro, 0); }, 400);
            return;
        }
        if (!continuacao && novo.isEmpty() && recAcumulado.isEmpty() && !recRetentou && (travou(erro) || erro == -1)) {
            // o reconhecedor falhou sem ouvir nada (fica "ocupado" depois de abrir e fechar seguido): abre de novo, e o
            // do Google (online) no lugar do local se foi o local que travou; antes a chamada sumia calada
            recRetentou = true;
            if (!"padrao".equals(srEfetivo)) localTravouEm = SystemClock.elapsedRealtime();
            String outro = "ondevice".equals(srEfetivo) || "aiai".equals(srEfetivo) ? "padrao" : modo;
            anotarPedido("o reconhecedor falhou antes de ouvir (erro " + erro + ", " + erroRec(erro) + "): abri de novo" + ("padrao".equals(outro) && !"padrao".equals(srEfetivo) ? " com o do Google online" : ""));
            try { if (sr != null) sr.destroy(); } catch (Exception e) { }
            sr = null;
            ui.postDelayed(() -> { if (recAtivo && recSessao == sessao) abrirReconhecedor(outro, 0); }, 400);
            return;
        }
        String total = com.josias.jarvis.cerebro.FimDaFala.juntar(recAcumulado, novo);
        long janela = com.josias.jarvis.cerebro.FimDaFala.janela(total, esperaFalaMs());
        boolean errou = !(erro == 0 || erro == SpeechRecognizer.ERROR_SPEECH_TIMEOUT || erro == SpeechRecognizer.ERROR_NO_MATCH);
        boolean continuar = !novo.isEmpty() && janela > 0 && !errou && !agenteAtivo && !escutaDeParada
                && recFechouCedoSessao != sessao  // o silêncio já foi medido: ele terminou
                && recContinuacoes < com.josias.jarvis.cerebro.FimDaFala.MAX_CONTINUACOES;
        if (continuacao && !novo.isEmpty()) {
            Log.i(TAG, "rec: juntei o trecho; até agora: " + com.josias.jarvis.cerebro.Texto.paraLog(total, true));
            anotarDiag(com.josias.jarvis.cerebro.Texto.sensivel(total) ? "você continuou falando: juntei os trechos" : "você continuou falando, juntei: \"" + total + "\"");
        }
        if (!continuar) { terminarRec(sessao, total, continuacao && novo.isEmpty() ? 0 : erro); return; }
        recAcumulado = total;
        recContinuacoes++;
        try { if (sr != null) sr.destroy(); } catch (Exception e) { }
        sr = null;
        // um instante para o serviço de voz soltar o microfone (abrir colado deixava o reconhecedor "ocupado")
        ui.postDelayed(() -> { if (recAtivo && recSessao == sessao) abrirReconhecedor(modo, janela); }, 150);
    }

    /** Erros em que o reconhecedor nem chegou a ouvir: vale abrir de novo. */
    static boolean travou(int erro) {
        return erro == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || erro == SpeechRecognizer.ERROR_CLIENT
                || erro == 10 /* muitos pedidos */ || erro == 11 /* servidor desconectou */ || erro == SpeechRecognizer.ERROR_AUDIO
                || erro == -2 /* não abriu */;
    }

    /** Ele não voltou a falar na janela: a fala acaba com o que já tinha. */
    private void acabarFala(int sessao, String porque) {
        if (!recAtivo || recSessao != sessao) return;
        Log.i(TAG, "rec: fim da fala (" + porque + ")");
        terminarRec(sessao, recAcumulado, 0);  // terminarRec fecha com destroy (sem cancel antes: podia deixar o serviço ocupado)
    }

    /** Android 13+: pede ao reconhecedor para não mascarar palavrão (EXTRA_MASK_OFFENSIVE_WORDS) e puxar para os nomes
     *  que ele usa (EXTRA_BIASING_STRINGS). Quem ignora os extras ainda passa por Transcricao.corrigir. */
    static void semCensuraComVocabulario(Intent it) {
        it.putExtra("android.speech.extra.MASK_OFFENSIVE_WORDS", false);
        it.putStringArrayListExtra("android.speech.extra.BIASING_STRINGS", com.josias.jarvis.cerebro.Transcricao.vocabulario());
    }

    /** Códigos do SpeechRecognizer em palavras (para o diagnóstico). */
    static String erroRec(int e) {
        switch (e) {
            case 1: case 2: return "sem internet";
            case 3: return "áudio: microfone ocupado";
            case 4: return "servidor";
            case 5: return "cliente";
            case 6: return "não ouvi fala";
            case 7: return "não reconheceu";
            case 8: return "reconhecedor ocupado";
            case 9: return "sem permissão do microfone para o Google";
            case 10: return "muitos pedidos";
            case 11: return "servidor desconectou";
            case 12: case 13: return "português não instalado no reconhecedor offline";
            default: return "desconhecido";
        }
    }

    private void terminarRec(int sessao, String texto, int erro) {
        if (!recAtivo || recSessao != sessao) return;
        recAtivo = false;
        if (tee != null) { pcmPedido = tee.parar(); pcmPedidoEm = SystemClock.elapsedRealtime(); tee = null; }
        abaixarMidia(false);
        try { if (sr != null) sr.destroy(); } catch (Exception e) { }
        sr = null;
        if (agenteAtivo || escutaDeParada) { falaDuranteAgente(texto); return; }
        if (AUTONOMO) {
            boolean vazio = texto == null || texto.trim().isEmpty();
            if (vazio && seguindo == 0 && tIniFala == 0) {  // ninguém falou depois do nome: alarme falso ou desistiu
                if (travou(erro)) {  // não foi silêncio: o reconhecedor falhou duas vezes; avisa em vez de sumir calada
                    vibrarDuplo();
                    toast("Não consegui te ouvir: o reconhecimento de voz falhou. Chama de novo.");
                    anotarPedido("o reconhecedor falhou de novo (erro " + erro + "): não ouvi o pedido");
                    voltarAEscutarJa();
                    return;
                }
                anotarDiag("ninguém falou depois do nome: voltei a escutar (se o celular estava parado, foi alarme falso)");
                voltarAEscutarJa();
                return;
            }
            atenderAutonomo(texto == null ? "" : texto);
            return;
        }
        enfileirar("{\"tipo\":\"fala\",\"texto\":\"" + esc(texto == null ? "" : texto) + "\",\"erro\":" + erro + ",\"motor\":\"" + srModo + "\",\"motor_efetivo\":\"" + srEfetivo + "\",\"ondevice_disponivel\":" + srOndeviceDisp
                + ",\"fim_fala_ms\":" + srFimFalaMs
                + ",\"t_det\":" + tDet + ",\"t_inicio_rec\":" + tIniRec + ",\"t_pronto\":" + tPronto + ",\"t_inicio_fala\":" + tIniFala
                + ",\"t_fim_fala\":" + srFimFalaMs + ",\"t_resultado\":" + System.currentTimeMillis() + "}");
    }

    // ------------------------------------------------------------------ desbloqueio por voz (ver cerebro/Desbloqueio.java)
    static final int NOTIF_CODIGO = 77;
    private volatile boolean desbloqueando = false;

    /** Pedido por voz com o celular bloqueado (ver Cerebro.executarAtivacao): abre o celular (rosto já liberado, ou o
     *  código da vez) e o cérebro segue o pedido. null se o desbloqueio por voz nem foi configurado. Roda na fila do cérebro. */
    private Boolean desbloquearParaPedido() {
        if (!com.josias.jarvis.cerebro.Desbloqueio.temPin() && !com.josias.jarvis.cerebro.Desbloqueio.temVoz()) return null;
        if (desbloqueando) return false;
        desbloqueando = true;
        try {
            return abrirPorVoz();
        } catch (Throwable t) {
            Log.w(TAG, "desbloqueio: " + t, t);
            anotarDiag("desbloqueio por voz: erro " + t);
            return false;
        } finally {
            desbloqueando = false;
            aplicarEstado("pensando", "cerebro");
        }
    }

    /** A voz da fala (embedding), ou null sem cadastro ou se o modelo não carregou. */
    private float[] vozDaFala(short[] pcm) {
        if (pcm == null || com.josias.jarvis.cerebro.Desbloqueio.voz() == null || com.josias.jarvis.cerebro.VozDono.garantir(this) != null) return null;
        try { return com.josias.jarvis.cerebro.VozDono.embedding(pcm); }
        catch (Exception e) { Log.w(TAG, "desbloqueio: voz não medida: " + e); return null; }
    }

    /** Nota da voz contra o cadastro (NaN sem medida). */
    private static float nota(float[] fala) {
        float[] voz = com.josias.jarvis.cerebro.Desbloqueio.voz();
        return fala == null || voz == null ? Float.NaN : com.josias.jarvis.cerebro.VozDono.cosseno(fala, voz);
    }

    // a voz do último pedido gravado com o celular bloqueado (ver pedidoBloqueadoComVozPropria)
    private volatile float[] vozPedido;
    private volatile long vozPedidoEm;

    /**
     * Celular bloqueado e desbloqueio por voz pronto: em vez do reconhecedor do Google (que não entrega o áudio), ela
     * mesma grava o pedido, mede a voz dele e manda o mesmo áudio para virar texto. Assim a voz é conferida no próprio
     * pedido, sem frase extra. Devolve false para seguir pelo reconhecedor normal.
     */
    /** Celular bloqueado com o desbloqueio pela voz do pedido ligado (e o microfone permitido). */
    private boolean vozPeloPedido() {
        if (!bloqueado || km == null || !km.isKeyguardLocked()) return false;
        if (!com.josias.jarvis.cerebro.Desbloqueio.ativo() || !com.josias.jarvis.cerebro.Desbloqueio.diretoLigado()) return false;
        return checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    // gravação feita junto com o reconhecedor (ver escutarComando); a voz é medida só se precisar abrir
    private Gravador.Continuo tee;
    private volatile short[] pcmPedido;
    private volatile long pcmPedidoEm;

    /** A voz do último pedido feito com o celular bloqueado, se for recente (vale para um desbloqueio só). */
    private float[] vozDoUltimoPedido() {
        long agora = SystemClock.elapsedRealtime();
        float[] v = agora - vozPedidoEm < 60_000 ? vozPedido : null;
        vozPedido = null;
        short[] p = agora - pcmPedidoEm < 60_000 ? pcmPedido : null;
        pcmPedido = null;
        if (v != null || p == null) return v;
        SharedPreferences seg = getSharedPreferences("seguranca", MODE_PRIVATE);
        if (Gravador.silenciada(p)) {  // o Android deu o microfone só ao reconhecedor
            seg.edit().putString("desb_junto", "0").apply();
            anotarDiag("gravar junto com o reconhecedor não deu (veio silêncio); da próxima vez eu mesma gravo o pedido");
            return null;
        }
        seg.edit().putString("desb_junto", "1").apply();
        v = vozDaFala(Gravador.recortarFala(p));
        anotarDiag(String.format(java.util.Locale.ROOT, "voz do pedido (gravada junto com o reconhecedor): %.2f", nota(v)));
        return v;
    }

    private boolean pedidoBloqueadoComVozPropria() {
        if (!vozPeloPedido()) return false;
        boolean nuvem = getSharedPreferences("seguranca", MODE_PRIVATE).getBoolean("desb_nuvem", true);
        if (Build.VERSION.SDK_INT < 33 && !nuvem) return false;  // sem como transcrever o áudio gravado
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false;
        recAtivo = true;
        final int minha = ++recSessao;
        if (palavra != null && palavra.escutando()) palavra.parar();
        tIniRec = System.currentTimeMillis(); tIniFala = 0;
        anotarPedido("celular bloqueado: eu mesma gravei o pedido para medir sua voz");
        new Thread(() -> {
            String texto = "";
            boolean falou = false;
            try {
                short[] pcm = Gravador.gravarFala(10000, 1000, 300);
                if (pcm != null) {
                    falou = true;
                    tIniFala = System.currentTimeMillis();  // houve fala: texto vazio não é alarme falso
                    float[] v = vozDaFala(pcm);
                    vozPedido = v; vozPedidoEm = SystemClock.elapsedRealtime();
                    String t = transcreverPedido(pcm);
                    texto = t == null ? "" : com.josias.jarvis.cerebro.Transcricao.corrigir(t);
                    anotarDiag(String.format(java.util.Locale.ROOT, "pedido com o celular bloqueado: voz %.2f, %s", nota(v),
                            texto.isEmpty() ? "não virou texto: vou abrir primeiro e perguntar de novo" : "virou texto"));
                } else anotarDiag("pedido com o celular bloqueado: não ouvi fala");
            } catch (Throwable t) { Log.w(TAG, "pedido bloqueado: " + t, t); }
            if (falou && texto.isEmpty()) { abrirEPerguntar(minha); return; }
            final String f = texto;
            ui.post(() -> terminarRec(minha, f, f.isEmpty() ? 7 : -1));
        }, "pedido-bloqueado").start();
        return true;
    }

    /** Ele falou com o celular bloqueado, mas a gravação não virou texto: abre primeiro (rosto, a voz do pedido ou o
     *  código) e, aberto, pergunta e ouve de novo pelo reconhecedor normal. Roda na thread do pedido. */
    private void abrirEPerguntar(int minha) {
        boolean abriu = false;
        desbloqueando = true;
        try { abriu = abrirPorVoz(); }
        catch (Throwable t) { Log.w(TAG, "desbloqueio: " + t, t); anotarDiag("desbloqueio por voz: erro " + t); }
        finally { desbloqueando = false; }
        if (abriu) falarEsperar("Abri. Quer mais alguma coisa?");
        final boolean ab = abriu;
        ui.post(() -> {
            if (recSessao != minha) return;
            recAtivo = false;
            if (ab && !escutaPausada) {  // aberto: o pedido (se houver) vai pelo reconhecedor normal
                seguindo = 1;
                aplicarEstado("ouvindo", "desbloqueio");
                escutarComando(prefs.getString("rec", "ondevice"));
            } else {
                seguindo = 0;
                aplicarEstado("espera", "desbloqueio");
            }
        });
    }

    /** O código falado pelo reconhecedor normal do Google, ao vivo (o mesmo que entende os pedidos dele). Até 8 s. */
    private String ouvirAoVivo() {
        final String[] out = {null};
        final java.util.concurrent.CountDownLatch fim = new java.util.concurrent.CountDownLatch(1);
        final SpeechRecognizer[] rec = {null};
        ui.post(() -> {
            try {
                rec[0] = SpeechRecognizer.createSpeechRecognizer(this);
                rec[0].setRecognitionListener(new RecognitionListener() {
                    public void onReadyForSpeech(Bundle b) { }
                    public void onBeginningOfSpeech() { }
                    public void onRmsChanged(float v) { }
                    public void onBufferReceived(byte[] b) { }
                    public void onEndOfSpeech() { }
                    public void onEvent(int t, Bundle b) { }
                    public void onPartialResults(Bundle b) {
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) out[0] = r.get(0);
                    }
                    public void onResults(Bundle b) {
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) out[0] = r.get(0);
                        fim.countDown();
                    }
                    public void onError(int e) { anotarDiag("código ao vivo: erro " + e + " (" + erroRec(e) + ")"); fim.countDown(); }
                });
                Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
                it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                it.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
                it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
                semCensuraComVocabulario(it);
                rec[0].startListening(it);
            } catch (Throwable e) { Log.w(TAG, "código ao vivo: " + e); fim.countDown(); }
        });
        try { fim.await(8, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        ui.post(() -> { try { if (rec[0] != null) rec[0].destroy(); } catch (Exception e) { } });
        SystemClock.sleep(200);  // o microfone volta antes de qualquer outra gravação
        return out[0];
    }

    /** O texto do pedido gravado: Google (online primeiro), depois o do aparelho, e a API de áudio se permitido. */
    private String transcreverPedido(short[] pcm) {
        String t = Build.VERSION.SDK_INT >= 33 ? reconhecerPcm(pcm, true) : null;
        if (t == null || t.trim().isEmpty()) t = Build.VERSION.SDK_INT >= 33 ? reconhecerPcm(pcm, false) : null;
        if ((t == null || t.trim().isEmpty()) && getSharedPreferences("seguranca", MODE_PRIVATE).getBoolean("desb_nuvem", true)) {
            java.io.File wav = new java.io.File(getCacheDir(), "pedido.wav");
            try { Gravador.escreverWav(pcm, wav); t = com.josias.jarvis.cerebro.Desbloqueio.transcreverNaNuvem(wav); }
            catch (Exception e) { Log.w(TAG, "pedido bloqueado: transcrição pela API falhou: " + e); anotarDiag("transcrever a gravação pela API de áudio: " + e.getMessage()); }
            finally { wav.delete(); }
        }
        return t;
    }

    /** O rosto (ou outro desbloqueio do próprio Android, como o Smart Lock) já liberou: a tela de bloqueio ainda está
     *  lá, mas o Android não exige mais o PIN (no Xiaomi aparece o "V" ao lado da câmera). Acende a tela e espera até
     *  {@code esperaMs} o reconhecimento facial, que costuma rodar ao acender. */
    private boolean rostoLiberou(long esperaMs) {
        PowerManager.WakeLock wl = null;
        try {
            wl = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "jarvis:rosto");
            wl.acquire(esperaMs + 1000);
        } catch (RuntimeException e) { Log.w(TAG, "acender a tela: " + e); }
        try {
            long fim = SystemClock.elapsedRealtime() + esperaMs;
            do {
                if (!km.isKeyguardLocked() || !km.isDeviceLocked()) return true;
                SystemClock.sleep(150);
            } while (SystemClock.elapsedRealtime() < fim);
            return false;
        } finally {
            if (wl != null && wl.isHeld()) try { wl.release(); } catch (RuntimeException e) { }
        }
    }

    /** Abre o celular: rosto já liberado só desliza; senão pede o código de 3 dígitos (e confere a voz, se o Jorge ligou
     *  "exigir a voz"). true se o celular ficou aberto. */
    private boolean abrirPorVoz() {
        if (!km.isKeyguardLocked()) return abrirComPin();  // só a tela apagada (sem bloqueio ainda): basta acender
        float[] doPedido = vozDoUltimoPedido();
        if (rostoLiberou(1800)) {
            anotarDiag("desbloqueio: o rosto já tinha liberado, abri sem código");
            return abrirComPin();
        }
        if (doPedido != null && com.josias.jarvis.cerebro.Desbloqueio.vozDoPedidoAbre(nota(doPedido))) {
            anotarDiag(String.format(java.util.Locale.ROOT, "desbloqueio: a voz do pedido (%.2f) abriu sem código", nota(doPedido)));
            return abrirComPin();
        }
        String fora = com.josias.jarvis.cerebro.Desbloqueio.motivoIndisponivel();
        if (fora == null && JarvisAcessibilidade.instancia == null) fora = "Preciso da acessibilidade do Jarvis ligada para digitar o PIN.";
        if (fora == null && com.josias.jarvis.cerebro.Desbloqueio.exigeVoz()) fora = com.josias.jarvis.cerebro.VozDono.garantir(this);
        if (fora != null) { anotarDiag("desbloqueio por voz não pronto: " + fora); falarEsperar(fora); return false; }
        anotarDiag("desbloqueio por voz: pedindo o código");
        aplicarEstado("ouvindo", "desbloqueio");
        falarEsperar("Fala o código.");
        SystemClock.sleep(150);  // não grava o fim da própria fala
        aplicarEstado("ouvindo", "desbloqueio");
        boolean comVoz = com.josias.jarvis.cerebro.Desbloqueio.exigeVoz();
        // sem exigir a voz, o código vai pelo reconhecedor ao vivo (a gravação própria nem sempre vira texto)
        short[] pcm = comVoz ? Gravador.gravarFala(5000, 700, 300) : null;
        String texto = comVoz ? null : ouvirAoVivo();
        if (!km.isDeviceLocked()) {  // o rosto liberou enquanto ele falava
            anotarDiag("desbloqueio: o rosto liberou durante o código, abri sem conferir");
            return abrirComPin();
        }
        if (comVoz ? pcm == null : texto == null) { falarEsperar("Não ouvi o código. Desbloqueie normal ou tente de novo."); return false; }
        aplicarEstado("pensando", "desbloqueio");
        float[] vozCodigo = vozDaFala(pcm);
        float nota = nota(vozCodigo);
        if (comVoz) texto = transcreverCodigo(pcm);
        com.josias.jarvis.cerebro.Desbloqueio.Resultado r = com.josias.jarvis.cerebro.Desbloqueio.conferir(texto, nota);
        if (r == com.josias.jarvis.cerebro.Desbloqueio.Resultado.CERTO) {  // o código provou que é ele: a voz aprende
            com.josias.jarvis.cerebro.Desbloqueio.aprenderVoz(vozCodigo);
            com.josias.jarvis.cerebro.Desbloqueio.aprenderVoz(doPedido);
        }
        Log.i(TAG, "desbloqueio por voz: " + r + " (nota da voz " + nota + ")");  // nem o código nem o texto vão para o log
        anotarDiag("desbloqueio por voz: " + r + String.format(java.util.Locale.ROOT, " (voz %.2f%s)", nota,
                com.josias.jarvis.cerebro.Desbloqueio.exigeVoz() ? "" : ", não exigida"));
        if (r == com.josias.jarvis.cerebro.Desbloqueio.Resultado.CERTO) return abrirComPin();
        falarResultado(r);
        return false;
    }

    private void falarResultado(com.josias.jarvis.cerebro.Desbloqueio.Resultado r) {
        switch (r) {
            case NAO_ENTENDI: falarEsperar("Não entendi os três números. Tente de novo ou desbloqueie normal."); break;
            case TRAVADO: falarEsperar("Errou três vezes. O desbloqueio por voz travou até você desbloquear normal."); break;
            case INDISPONIVEL: falarEsperar("O desbloqueio por voz não está pronto."); break;
            default: {
                int n = com.josias.jarvis.cerebro.Desbloqueio.restantes();
                falarEsperar("Não deu. " + (n == 1 ? "Resta uma tentativa." : "Restam " + n + " tentativas."));
            }
        }
    }

    /** Acende a tela, pede o teclado do PIN e a acessibilidade digita. Se continuar bloqueado, desliga o recurso
     *  (PIN trocado?) para não gastar as tentativas do bloqueio do celular. true se ficou aberto. */
    private boolean abrirComPin() {
        PowerManager.WakeLock wl = null;
        try {
            wl = ((PowerManager) getSystemService(POWER_SERVICE)).newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP, "jarvis:desbloqueio");
            wl.acquire(15000);
        } catch (RuntimeException e) { Log.w(TAG, "acender a tela: " + e); }
        try {
            if (!km.isKeyguardLocked()) { SystemClock.sleep(400); bloqueado = false; anotarDiag("desbloqueio: só acendi a tela (não estava bloqueado)"); return true; }
            try {
                startActivity(new Intent(this, DesbloqueioActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION));
            } catch (RuntimeException e) { Log.w(TAG, "tela do desbloqueio: " + e); anotarDiag("desbloqueio: tela do teclado não abriu: " + e); }
            SystemClock.sleep(700);
            JarvisAcessibilidade a = JarvisAcessibilidade.instancia;
            if (!km.isDeviceLocked()) {  // rosto já liberou: não digita PIN, só desliza se a tela de bloqueio ficou
                for (int i = 0; i < 8 && km.isKeyguardLocked(); i++) SystemClock.sleep(150);
                if (km.isKeyguardLocked() && a != null) {
                    int[] tam = a.tamanho();
                    a.deslizar(tam[0] / 2, tam[1] * 4 / 5, tam[0] / 2, tam[1] / 5, 250);
                    for (int i = 0; i < 12 && km.isKeyguardLocked(); i++) SystemClock.sleep(150);
                }
                if (!km.isKeyguardLocked()) { bloqueado = false; anotarDiag("desbloqueio: aberto sem PIN (rosto)"); return true; }
                anotarDiag("desbloqueio: rosto liberou mas a tela de bloqueio não saiu");
                falarEsperar("Seu rosto já liberou, mas não consegui tirar a tela de bloqueio. Desliza pra cima.");
                return false;
            }
            String erro;
            try {
                String pin = com.josias.jarvis.cerebro.Desbloqueio.pin();
                erro = pin == null ? "sem PIN" : a == null ? "sem acessibilidade" : a.digitarPin(pin, km);
            } catch (Exception e) { erro = "PIN não abriu do cofre: " + e.getMessage(); }
            for (int i = 0; i < 12 && km.isKeyguardLocked(); i++) SystemClock.sleep(250);
            if (!km.isKeyguardLocked()) { bloqueado = false; anotarDiag("desbloqueio: aberto"); return true; }
            Log.w(TAG, "desbloqueio: continua bloqueado (" + erro + ")");
            anotarDiag("desbloqueio: continua bloqueado (" + (erro == null ? "digitei o PIN todo" : erro) + ")");
            if (erro == null) {  // digitou tudo e não abriu: o PIN guardado deve estar errado
                com.josias.jarvis.cerebro.Desbloqueio.marcarPinFalhou();
                falarEsperar("O PIN guardado não abriu. Desliguei o desbloqueio por voz até você guardar o PIN de novo.");
            } else {
                falarEsperar("Sua voz bateu, mas não consegui digitar o PIN. Desbloqueie normal.");
            }
            return false;
        } finally {
            if (wl != null && wl.isHeld()) try { wl.release(); } catch (RuntimeException e) { }
        }
    }

    /** Autoanálise da madrugada abrindo o celular: o desbloqueio não fala (nem para avisar que falhou). */
    private volatile boolean quieto;

    private void falarEsperar(String texto) {
        if (quieto) { anotarDiag("(calada na autoanálise) " + texto); return; }
        aplicarEstado("falando", "desbloqueio");
        falarFila(texto);
        aguardarFalaTerminar(8000);
    }

    /** O texto do código: reconhecedor do aparelho lendo o próprio áudio gravado; se falhar, a API (Groq), se permitido. */
    private String transcreverCodigo(short[] pcm) {
        String t = Build.VERSION.SDK_INT >= 33 ? reconhecerPcm(pcm) : null;
        if (com.josias.jarvis.cerebro.Desbloqueio.digitos(t).length() == 3) return t;
        if (!getSharedPreferences("seguranca", MODE_PRIVATE).getBoolean("desb_nuvem", true)) return t;
        java.io.File wav = new java.io.File(getCacheDir(), "codigo.wav");
        try {
            Gravador.escreverWav(pcm, wav);
            String n = com.josias.jarvis.cerebro.Desbloqueio.transcreverNaNuvem(wav);
            return n != null && !n.isEmpty() ? n : t;
        } catch (Exception e) {
            Log.w(TAG, "desbloqueio: transcrição pela API falhou: " + e);
            return t;
        } finally { wav.delete(); }
    }

    /** SpeechRecognizer lendo o PCM gravado (EXTRA_AUDIO_SOURCE, Android 13+). Espera até 8 s. */
    private String reconhecerPcm(short[] pcm) { return reconhecerPcm(pcm, false); }

    /** {@code online}: o reconhecedor padrão do Google primeiro (no Jorge o do aparelho às vezes não transcreve). */
    private String reconhecerPcm(short[] pcm, boolean online) {
        final String[] out = {null};
        final java.util.concurrent.CountDownLatch fim = new java.util.concurrent.CountDownLatch(1);
        final SpeechRecognizer[] rec = {null};
        android.os.ParcelFileDescriptor[] cano;
        try { cano = android.os.ParcelFileDescriptor.createPipe(); } catch (IOException e) { return null; }
        final android.os.ParcelFileDescriptor leitura = cano[0], escrita = cano[1];
        ui.post(() -> {
            try {
                rec[0] = !online && SpeechRecognizer.isOnDeviceRecognitionAvailable(this)
                        ? SpeechRecognizer.createOnDeviceSpeechRecognizer(this) : SpeechRecognizer.createSpeechRecognizer(this);
                rec[0].setRecognitionListener(new RecognitionListener() {
                    public void onReadyForSpeech(Bundle b) { }
                    public void onBeginningOfSpeech() { }
                    public void onRmsChanged(float v) { }
                    public void onBufferReceived(byte[] b) { }
                    public void onEndOfSpeech() { }
                    public void onPartialResults(Bundle b) { }
                    public void onEvent(int t, Bundle b) { }
                    public void onResults(Bundle b) {
                        ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (r != null && !r.isEmpty()) out[0] = r.get(0);
                        fim.countDown();
                    }
                    public void onError(int e) {
                        Log.i(TAG, "desbloqueio: reconhecedor erro " + e);
                        anotarDiag("transcrever a gravação (" + (online ? "Google online" : "do celular") + "): erro " + e + " (" + erroRec(e) + ")");
                        fim.countDown();
                    }
                });
                Intent it = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                it.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                it.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
                it.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                it.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
                semCensuraComVocabulario(it);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, leitura);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT);
                it.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Gravador.TAXA);
                rec[0].startListening(it);
            } catch (Throwable e) { Log.w(TAG, "desbloqueio: reconhecedor: " + e); fim.countDown(); }
        });
        new Thread(() -> {  // o áudio + 1 s de silêncio, em pedaços de 20 ms no dobro da velocidade (como um microfone)
            try (java.io.OutputStream o = new android.os.ParcelFileDescriptor.AutoCloseOutputStream(escrita)) {
                java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate((pcm.length + Gravador.TAXA) * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
                for (short x : pcm) b.putShort(x);
                byte[] tudo = b.array();
                int pedaco = Gravador.PEDACO * 2;
                for (int i = 0; i < tudo.length; i += pedaco) {
                    o.write(tudo, i, Math.min(pedaco, tudo.length - i));
                    o.flush();
                    SystemClock.sleep(10);
                }
            } catch (IOException e) { /* o reconhecedor fechou o cano */ }
        }, "codigo-pcm").start();
        long espera = 7000 + pcm.length * 1000L / Gravador.TAXA / 2;
        try { fim.await(espera, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        ui.post(() -> { try { if (rec[0] != null) rec[0].destroy(); } catch (Exception e) { } });
        try { leitura.close(); } catch (IOException e) { }
        return out[0];
    }

    /** Celular aberto (qualquer desbloqueio): código novo numa notificação que não aparece na tela de bloqueio. */
    private void mostrarCodigoNovo() {
        if (!com.josias.jarvis.cerebro.Desbloqueio.ativo()) return;
        String c = com.josias.jarvis.cerebro.Desbloqueio.novoCodigo();
        if (c == null) return;
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            NotificationChannel ch = new NotificationChannel("codigo_desbloqueio", "Código do desbloqueio por voz", NotificationManager.IMPORTANCE_HIGH);
            ch.setLockscreenVisibility(Notification.VISIBILITY_SECRET);
            ch.setSound(null, null);
            ch.enableVibration(false);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
            Notification n = new Notification.Builder(this, "codigo_desbloqueio")
                    .setSmallIcon(notificacao != null ? notificacao.getSmallIcon() : Icon.createWithResource(this, android.R.drawable.ic_lock_lock))
                    .setContentTitle("Próximo desbloqueio por voz")
                    .setContentText("Código: " + c.charAt(0) + " " + c.charAt(1) + " " + c.charAt(2))
                    .setVisibility(Notification.VISIBILITY_SECRET)
                    .setCategory(Notification.CATEGORY_STATUS)
                    .setOnlyAlertOnce(true)
                    .setAutoCancel(true)
                    .setTimeoutAfter(10 * 60_000L)
                    .build();
            nm.notify(NOTIF_CODIGO, n);
        } catch (RuntimeException e) { Log.w(TAG, "notificação do código: " + e); }
    }

    /** Tela apagou: o código some da barra (nunca fica para quem pega o celular bloqueado). */
    private void esconderCodigo() {
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).cancel(NOTIF_CODIGO); } catch (RuntimeException e) { }
    }

    /** Cadastro da voz na tela do app: solta o microfone da palavra de ativação enquanto grava. */
    void soltarMicrofone(boolean soltar) {
        ui.post(() -> {
            if (soltar) { desbloqueando = true; if (palavra != null) palavra.parar(); }
            else { desbloqueando = false; tentarEscuta(); }
        });
    }

    // ------------------------------------------------------------------ palavra de ativação: fluxo
    /** A cada 1 s: sem Python por mais de 5 s, solta o microfone; com o Python de volta, retoma (a menos que a pausa seja manual). */
    private final Runnable verificarPython = new Runnable() {
        public void run() {
            boolean vivo = pythonVivo();
            if (!vivo && !semPython) {
                entrarSemPython("app:sem_python");
                Log.i(TAG, "sem Python há mais de " + HEARTBEAT_MS + " ms: microfone solto (sem_python)");
            } else if (vivo && semPython) {
                semPython = false; origemEstado = "app:python_voltou";
                aplicarVisual();
                Log.i(TAG, "Python voltou" + (escutaPausada ? " (pausa manual mantida)" : ": retomando a escuta"));
                tentarEscuta();
            }
            ui.postDelayed(this, 1000);
        }
    };

    private final Runnable verificarPythonAgora = () -> {
        if (!pythonVivo() && !semPython) {
            entrarSemPython("app:sem_python");
            Log.i(TAG, "Python avisou que saiu: microfone solto (sem_python)");
        }
    };

    /** Python sumiu: solta o microfone, cancela o reconhecimento em andamento e tira a bolha de "ouvindo"
     *  (fica "pausado" se a pausa for manual, senão "semPython"). Sem evento "fala": ninguém está lendo a fila. */
    private void entrarSemPython(String origem) {
        semPython = true; origemEstado = origem;
        aguardandoPython = false; houveEstadoPython = false;
        if (recAtivo) {
            recAtivo = false; recSessao++;  // invalida callbacks atrasados do reconhecedor
            try { if (sr != null) { sr.cancel(); sr.destroy(); } } catch (Exception e) { }
            sr = null;
        }
        estado = "espera";
        if (palavra != null) palavra.parar();
        aplicarVisual();
    }

    /** Estados em que a escuta da palavra fica desligada (o microfone já foi solto antes de qualquer reconhecimento). */
    private static boolean escutaSuspensa(String e) { return "pensando".equals(e) || "falando".equals(e); }

    private boolean escutaAnotada = false;  // "ouvindo" vai uma vez no diagnóstico (a escuta liga e desliga a toda fala)

    private void tentarEscuta() {
        if (instancia != this) return;
        if (palavra == null || escutaPausada || semPython || aguardandoPython || recAtivo || desbloqueando || escutaSuspensa(estado)) return;  // recAtivo: o reconhecimento do comando está com o microfone
        if (gravandoChamada) return;
        if (!palavra.escutando()) {
            boolean ok = palavra.iniciar();
            Log.i(TAG, ok ? "escuta da palavra ligada" : "escuta da palavra NÃO iniciou (microfone)");
            if (!ok) { escutaFalhas++; anotarDiag("o microfone NÃO abriu (permissão, ou outro app usando)"); }
            else if (!escutaAnotada) { escutaFalhas = 0; escutaAnotada = true; anotarDiag("ouvindo \"" + Identidade.nome() + "\"" + (palavra.numModelos() == 0 ? " (sem gravação: não vai disparar)" : "")); }
        }
    }

    private void aplicarVisual() {
        String vis = escutaPausada ? "pausado" : semPython ? "semPython" : estado;
        logEstado(vis);
        if (raiz != null) raiz.setEstado(vis);
    }

    private void vibrarDuplo() {
        try { vibrador.vibrate(VibrationEffect.createWaveform(new long[]{0, 50, 90, 50}, -1)); } catch (Exception e) { }
    }

    private void vibrar(int ms) {
        try { vibrador.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)); } catch (Exception e) { }
    }

    // ------------------------------------------------------------------ agente de tela: "Jarvis, para"
    /** O agente de tela está rodando: a escuta da palavra fica ligada só para ouvir "Jarvis, para". */
    private volatile boolean agenteAtivo;
    /** Há um reconhecimento de voz aberto que começou com o agente rodando (mesmo que o agente acabe antes). */
    private volatile boolean escutaDeParada;

    private void ouvirParaDuranteAgente() {
        if (palavra != null && agenteAtivo && !escutaPausada && !recAtivo && !palavra.escutando()) {
            palavra.ignorar(false);
            palavra.iniciar();
        }
    }

    /** Fala ouvida com o agente rodando (depois do nome, que já segurou o agente): "para"/"cancela" interrompe na hora;
     *  "espera"/"calma" segura até ele falar de novo; outra frase vira instrução que corrige o rumo no próximo passo;
     *  nada (só o nome, ou o reconhecedor não entendeu) solta o agente de volta. Pedido do Jorge 22/12: ela fazia coisa
     *  errada e não dava para corrigir nem parar no meio. */
    private void falaDuranteAgente(String texto) {
        String t = texto == null ? "" : texto.trim();
        java.util.regex.Matcher m = com.josias.jarvis.cerebro.Cerebro.CHAMADA.matcher(t);
        String semChamada = m.find() ? t.substring(m.end()).trim() : t;
        Log.i(TAG, "durante o agente ouviu: " + com.josias.jarvis.cerebro.Texto.paraLog(t, true));
        escutaDeParada = false;
        if (com.josias.jarvis.cerebro.Cerebro.ehParar(semChamada.isEmpty() ? t : semChamada)) {
            cerebro.pararAgente();
            vibrar(80);
            toast("Parando…");
            anotarDiag("durante o agente: parou (\"" + curto(t, 40) + "\")");
            return;
        }
        if (com.josias.jarvis.cerebro.AgenteTela.ehEspera(semChamada.isEmpty() ? t : semChamada)) {
            com.josias.jarvis.cerebro.AgenteTela.segurar(com.josias.jarvis.cerebro.AgenteTela.ESPERAR_MS);
            toast("Esperando você…");
            anotarDiag("durante o agente: esperando ele");
        } else if (!semChamada.isEmpty()) {
            com.josias.jarvis.cerebro.AgenteTela.instruir(semChamada);
            vibrar(40);
            toast("Entendi: " + curto(semChamada, 40));
            anotarDiag("durante o agente: instrução \"" + curto(semChamada, 60) + "\"");
        } else {
            com.josias.jarvis.cerebro.AgenteTela.soltar();
            anotarDiag("durante o agente: só o nome, seguiu");
        }
        if (agenteAtivo) ouvirParaDuranteAgente(); else ui.post(this::tentarEscuta);
    }

    /** Palavra detectada: bolha em 'ouvindo', vibração curta, evento, e o microfone é liberado na hora. */
    private void aquecerApi() {
        try {
            android.content.SharedPreferences a = getSharedPreferences("api", MODE_PRIVATE);
            if (!"local".equals(a.getString("uso", "local"))) com.josias.jarvis.cerebro.Provedor.de(a).aquecer();
        } catch (RuntimeException e) { Log.w(TAG, "aquecer API: " + e); }
    }

    private void aoDetectar(float score) {
        Log.i(TAG, "aoDetectar score=" + score + " aguardando=" + aguardandoPython + " pausada=" + escutaPausada + " estado=" + estado);
        if (agenteAtivo) {  // agente de tela rodando: segura o agente na hora e ouve o que ele quer (parar, esperar ou corrigir)
            if (recAtivo || escutaPausada) return;
            com.josias.jarvis.cerebro.AgenteTela.segurar();
            if (palavra != null) palavra.parar();
            vibrar(40);
            escutaDeParada = true;
            escutarComando(prefs.getString("rec", "ondevice"));
            return;
        }
        if ("falando".equals(estado) && palavra != null && palavra.duranteFala()) { cortarFala(); return; }
        if (aguardandoPython || escutaPausada || escutaSuspensa(estado)) {
            anotarDiag("chamada ignorada: " + (aguardandoPython ? "ainda atendendo a anterior" : escutaPausada ? "escuta pausada" : "ela está " + estado));
            return;
        }
        aquecerApi();  // abre a conexão com a API enquanto ela ouve o pedido
        if (semPython || !pythonVivo()) { if (palavra != null) palavra.parar(); Log.i(TAG, "detecção ignorada: sem Python (heartbeat)"); return; }
        conferirBolso(noBolso -> {
            if (noBolso) { anotarDiag("chamada ignorada: tela apagada e sensor de proximidade coberto (no bolso ou na bolsa)"); return; }
            if (aguardandoPython || escutaPausada || escutaSuspensa(estado) || recAtivo) return;  // mudou enquanto olhava o sensor
            atenderChamada(score);
        });
    }

    private boolean semSensorAnotado = false;

    /** Tela apagada e sensor de proximidade coberto = celular no bolso/bolsa: aí a "chamada" é barulho de pano, não ele.
     *  Responde na thread principal em até 400 ms; sem sensor (ou sem resposta dele) conta como fora do bolso. */
    private void conferirBolso(java.util.function.Consumer<Boolean> volta) {
        boolean telaLigada = ((PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
        final android.hardware.SensorManager sm = (android.hardware.SensorManager) getSystemService(SENSOR_SERVICE);
        final android.hardware.Sensor s = sm == null ? null : sm.getDefaultSensor(android.hardware.Sensor.TYPE_PROXIMITY);
        if (s == null && !telaLigada && !semSensorAnotado) { semSensorAnotado = true; anotarDiag("este celular não tem sensor de proximidade: não dá para saber se está no bolso"); }
        if (telaLigada || s == null || !prefs.getBoolean("ignorar_bolso", true)) { volta.accept(false); return; }
        final boolean[] feito = {false};
        final android.hardware.SensorEventListener l = new android.hardware.SensorEventListener() {
            @Override public void onSensorChanged(android.hardware.SensorEvent e) {
                if (feito[0]) return;
                feito[0] = true;
                sm.unregisterListener(this);
                volta.accept(pertoNoSensor(e.values[0], s.getMaximumRange()));
            }
            @Override public void onAccuracyChanged(android.hardware.Sensor x, int a) { }
        };
        try { sm.registerListener(l, s, android.hardware.SensorManager.SENSOR_DELAY_FASTEST, ui); }
        catch (RuntimeException e) { volta.accept(false); return; }
        ui.postDelayed(() -> {
            if (feito[0]) return;
            feito[0] = true; sm.unregisterListener(l);
            anotarDiag("o sensor de proximidade não respondeu com a tela apagada (não dá para saber se está no bolso)");
            volta.accept(false);
        }, 400);
    }

    /** Sensor de proximidade: quase todo celular só diz "perto" (0) ou "longe" (o alcance máximo). */
    static boolean pertoNoSensor(float valor, float alcance) { return valor < Math.min(alcance, 5f); }

    private void atenderChamada(float score) {
        long t0 = SystemClock.elapsedRealtime();
        tDet = System.currentTimeMillis(); tIniRec = tPronto = tIniFala = tFimFala = 0;
        origemEstado = "app:deteccao";
        short[] frase = palavra != null ? palavra.pegarFrase() : null;  // "Safira, que horas são" dito de uma vez
        if (palavra != null) palavra.parar();
        vibrar(40);
        estado = "ouvindo";
        aplicarVisual();
        aguardandoPython = true;
        houveEstadoPython = AUTONOMO;   // sem Python: quem assume é o cérebro do app (não precisa do timeout de 8 s)
        seguindo = 0;
        enfileirar("{\"tipo\":\"ativacao\",\"ts\":" + tDet + ",\"score\":" + score + ",\"auto\":true}");
        // com o celular bloqueado o pedido passa pelo desbloqueio (mede a voz na gravação dele): aí segue o caminho de sempre
        if (frase != null && AUTONOMO && !bloqueado && Build.VERSION.SDK_INT >= 33) atenderFrase(frase);
        else escutarComando(prefs.getString("rec", "ondevice"));  // o app ouve o comando já, sem passar o microfone adiante
        Log.i(TAG, "ATIVAÇÃO score=" + score + " (liberou o microfone em " + (SystemClock.elapsedRealtime() - t0) + " ms)");
        anotarDiag("chamada aceita: ouvindo o pedido");
        ui.postDelayed(() -> {  // ninguém assumiu em 8 s: volta a escutar
            if (aguardandoPython && !houveEstadoPython) { aguardandoPython = false; estado = "espera"; origemEstado = "app:timeout_8s"; aplicarVisual(); tentarEscuta(); }
        }, 8000);
        ui.postDelayed(() -> {  // trava de segurança
            if (aguardandoPython) { aguardandoPython = false; estado = "espera"; origemEstado = "app:trava_120s"; aplicarVisual(); tentarEscuta(); }
        }, 120000);
    }

    /** Nome e pedido vieram no mesmo som: transcreve a gravação (nome + pedido) e atende; se depois do nome não sobrar
     *  pedido (era só o nome com barulho, ou a transcrição falhou), ouve o pedido como sempre. */
    private void atenderFrase(short[] frase) {
        final String modo = prefs.getString("rec", "ondevice");
        final int sessaoChamada = ++fraseSessao;
        new Thread(() -> {
            String t = reconhecerPcm(frase, "padrao".equals(modo));
            if ((t == null || t.trim().isEmpty()) && !"padrao".equals(modo)) t = reconhecerPcm(frase, true);  // o do celular às vezes não transcreve
            final String texto = t == null ? "" : com.josias.jarvis.cerebro.Transcricao.corrigir(t).trim();
            java.util.regex.Matcher m = com.josias.jarvis.cerebro.Cerebro.CHAMADA.matcher(texto);
            // sem o nome no texto não atende: pode ter sido a TV falando, e aí ela faria o que a TV disse
            final String pedido = m.find() ? texto.substring(m.end()).replaceFirst("^[\\s,.!?:;-]+", "").trim() : "";
            ui.post(() -> {
                if (sessaoChamada != fraseSessao || !aguardandoPython || recAtivo || escutaPausada) return;  // outra chamada assumiu
                if (pedido.length() >= 2) {
                    anotarPedido(com.josias.jarvis.cerebro.Texto.sensivel(pedido) ? "pedido junto com o nome (tem código ou senha: escondido aqui)"
                            : "pedido junto com o nome: \"" + texto + "\"");
                    tIniFala = System.currentTimeMillis();
                    atenderAutonomo(texto);
                } else {
                    anotarDiag(texto.isEmpty() ? "chamada com fala junto: não consegui transcrever, ouvindo o pedido"
                            : "chamada com fala junto: não achei pedido depois do nome no texto, ouvindo o pedido");
                    escutarComando(modo);
                }
            });
        }, "frase-chamada").start();
    }

    private int fraseSessao = 0;

    private void pausarEscuta(boolean pausar) {
        escutaPausada = pausar;
        origemEstado = "app:pausa";
        prefs.edit().putBoolean("pausada", pausar).apply();
        if (pausar) { if (palavra != null) palavra.parar(); } else tentarEscuta();
        aplicarVisual();
        Log.i(TAG, pausar ? "escuta pausada" : "escuta retomada");
        anotarDiag(pausar ? "escuta pausada" : "escuta retomada");
    }

    private final Runnable toqueLongo = () -> {
        if (!arrastando) {  // qualquer modo da bolha
            longoDisparou = true;
            if (semPython) {  // ninguém atenderia: não retoma; a pausa manual, se houver, continua valendo
                vibrarDuplo();
                toast("Jarvis desligado");
                Log.i(TAG, "toque longo (" + modoAtual + "): sem Python, não retoma (manual=" + escutaPausada + ")");
            } else {
                vibrar(60);
                pausarEscuta(!escutaPausada);
                toast(escutaPausada ? "Escuta pausada" : "Escuta retomada");
                Log.i(TAG, "toque longo (" + modoAtual + "): " + (escutaPausada ? "pausou" : "retomou"));
            }
        }
    };

    // ------------------------------------------------------------------ fala da resposta (TextToSpeech do sistema)
    // Motor e voz PADRÃO do sistema (sem setLanguage/setVoice), como o termux-tts-speak; stream de música (-s MUSIC).
    private TextToSpeech tts;
    private volatile boolean ttsPronto = false;
    private volatile String ttsInfo = "";
    private final java.util.concurrent.atomic.AtomicInteger ttsSeq = new java.util.concurrent.atomic.AtomicInteger();
    private final java.util.concurrent.ConcurrentHashMap<String, Long> ttsInicio = new java.util.concurrent.ConcurrentHashMap<>();

    private void iniciarTts() {
        try {
            tts = new TextToSpeech(this, status -> {
                if (status != TextToSpeech.SUCCESS || tts == null) { Log.w(TAG, "tts: init falhou (" + status + ")"); return; }
                tts.setSpeechRate(1.0f); tts.setPitch(1.0f);  // igual ao termux-tts-speak (ele usa 1.0; o app herdaria a velocidade 1,18 do sistema)
                tts.setAudioAttributes(new android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    public void onStart(String id) {
                        ttsInicio.put(id, System.currentTimeMillis());
                        falandoAgora.incrementAndGet();
                        abaixarPor("falando", true);  // a música dos outros apps abaixa enquanto ela fala
                        VolumeDaFala vf = volumeFala; if (vf != null) vf.ligar(true);
                        String t = ttsTexto.get(id);
                        ttsComNome = t != null && com.josias.jarvis.cerebro.FimDaFala.temNome(t, Identidade.nome());
                        enfileirar("{\"tipo\":\"inicio_fala\",\"id\":\"" + id + "\",\"t\":" + System.currentTimeMillis() + "}");
                    }
                    /** A palavra que vai sair agora (o Google TTS avisa): a boca do rosto acompanha. */
                    @Override public void onRangeStart(String id, int ini, int fim, int quadro) {
                        String t = ttsFrases.get(id);
                        if (t == null) return;
                        int a = Math.max(0, Math.min(ini, t.length())), b = Math.max(a, Math.min(fim, t.length()));
                        String w = t.substring(a, b);
                        ui.post(() -> { if (raiz != null) raiz.falarPalavra(w); });
                    }
                    public void onDone(String id) { fimTts(id, 0); }
                    public void onError(String id) { fimTts(id, -1); }
                    public void onError(String id, int code) { fimTts(id, code); }
                    public void onStop(String id, boolean interrompida) { fimTts(id, interrompida ? -2 : 0); }
                });
                android.speech.tts.Voice v = null; try { v = tts.getVoice(); } catch (Exception e) { }
                ttsInfo = "motor=" + tts.getDefaultEngine() + " voz=" + (v != null ? v.getName() : "?") + " locale=" + (v != null ? v.getLocale() : "?");
                ttsPronto = true;
                Log.i(TAG, "tts pronto: " + ttsInfo);
            });
        } catch (Throwable e) { Log.w(TAG, "tts: " + e); }
    }

    /** Falas que começaram e ainda não terminaram (para devolver o som dos outros apps no fim). */
    private final java.util.concurrent.atomic.AtomicInteger falandoAgora = new java.util.concurrent.atomic.AtomicInteger();
    static final long VOLTA_MUSICA_MS = 1500;

    private void fimTts(String id, int erro) {
        if (id != null && ttsTexto.remove(id) != null) ttsComNome = false;
        if (id != null && id.startsWith("c")) {  // fala do cérebro
            if (ttsPendentes.decrementAndGet() <= 0) { ttsPendentes.set(0); synchronized (ttsMonitor) { ttsMonitor.notifyAll(); } }
        }
        if (id != null) ttsFrases.remove(id);
        Long ini = ttsInicio.remove(id);
        if (ini != null && falandoAgora.decrementAndGet() <= 0) {
            falandoAgora.set(0);
            VolumeDaFala vf = volumeFala; if (vf != null) vf.ligar(false);
            // espera um pouco: entre uma frase e outra da resposta a música não sobe e desce
            ui.postDelayed(() -> { if (falandoAgora.get() == 0 && (tts == null || !tts.isSpeaking())) abaixarPor("falando", false); }, VOLTA_MUSICA_MS);
        }
        enfileirar("{\"tipo\":\"fim_fala\",\"id\":\"" + id + "\",\"erro\":" + erro + ",\"t_inicio\":" + (ini == null ? 0 : ini) + ",\"t\":" + System.currentTimeMillis() + "}");
    }

    /** Fala o texto; devolve o id da fala, ou null se o TTS não está pronto. */
    private String falarTexto(String texto) {
        if (!ttsPronto || tts == null) return null;
        String id = "f" + ttsSeq.incrementAndGet();
        ttsFrases.put(id, texto);
        Bundle p = new Bundle();
        p.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_MUSIC);
        naSessaoDoRosto(p);
        int r = tts.speak(texto, TextToSpeech.QUEUE_FLUSH, p, id);
        return r == TextToSpeech.SUCCESS ? id : null;
    }

    // ------------------------------------------------------------------ cérebro dentro do app (sem Python)
    private com.josias.jarvis.cerebro.Cerebro cerebro;
    private int seguindo = 0;  // falas seguidas sem a palavra de ativação nesta ativação

    /** Aplica o estado da bolha (ouvindo/pensando/falando/espera); vem do cérebro (ou do Python antigo). */
    private void aplicarEstado(String nome, String origem) {
        estado = nome;
        recebidoEstado = System.currentTimeMillis();
        origemEstado = origem;
        ui.post(() -> {
            aplicarVisual();
            if ("falando".equals(nome) && podeCortarFala()) {  // ouve o nome dele para cortar a fala (ver cortarFala)
                if (palavra.escutando() && !palavra.duranteFala()) palavra.parar();
                palavra.ignorar(false);
                if (!palavra.escutando() && !palavra.iniciarDuranteFala()) Log.i(TAG, "escuta durante a fala NÃO iniciou (microfone)");
            } else {
                if (palavra != null && palavra.duranteFala()) palavra.parar();  // saiu da fala: a escuta normal (com o filtro) volta depois
                if (palavra != null) palavra.ignorar("falando".equals(nome));  // não se ativa com a própria voz
                if (escutaSuspensa(nome) && palavra != null) palavra.parar();  // pensando/falando: microfone solto, sem escuta da palavra
            }
            if (aguardandoPython) {
                houveEstadoPython = true;
                if ("espera".equals(nome)) {  // terminou: volta a escutar o nome logo (a fala dela já acabou)
                    aguardandoPython = false;
                    ui.postDelayed(this::tentarEscuta, VOLTA_A_ESCUTAR_MS);
                }
            } else if ("espera".equals(nome)) {  // sem ativação em curso: volta já
                ui.post(this::tentarEscuta);
            }
            if ("espera".equals(nome)) com.josias.jarvis.cerebro.Avisos.momentoLivre();  // aviso que esperava o Jarvis ficar livre
        });
    }

    // ------------------------------------------------------------------ avisos sozinhos (ver cerebro/Avisos.java)
    private final com.josias.jarvis.cerebro.Avisos.Saida saidaAvisos = new com.josias.jarvis.cerebro.Avisos.Saida() {
        public Boolean bloqueado() { return bloqueado; }

        public boolean emChamada() {
            try {
                int m = ((android.media.AudioManager) getSystemService(AUDIO_SERVICE)).getMode();
                return m == android.media.AudioManager.MODE_IN_CALL || m == android.media.AudioManager.MODE_IN_COMMUNICATION
                        || m == android.media.AudioManager.MODE_RINGTONE;
            } catch (RuntimeException e) { return false; }
        }

        public String appEmFrente() {
            JarvisAcessibilidade a = JarvisAcessibilidade.instancia;
            return a == null ? "" : a.pacoteEmFrente();
        }

        public boolean ocupado() {
            return !"espera".equals(estado) || recAtivo || aguardandoPython || cerebro.ocupado.isLocked()
                    || com.josias.jarvis.cerebro.Confirmacao.pendente(System.currentTimeMillis()) != null
                    || (tts != null && tts.isSpeaking());
        }

        public void avisar(String frase) { cerebro.fila.execute(() -> falarAviso(frase)); }
    };

    /** Fala o aviso pela bolha (estado "falando" e o texto embaixo) e, se combinado, já ouve a resposta sem "Jarvis". */
    /** Lembrete na hora (ou bom dia ao desligar o alarme): a Safira fala, se o serviço estiver ligado. */
    static void falarLembrete(String frase) {
        JarvisService s = instancia;
        if (s == null || s.cerebro == null || frase == null || frase.isEmpty()) return;
        s.cerebro.fila.execute(() -> s.falarAviso(frase));
    }

    private void falarAviso(String frase) {
        final int gen;
        cerebro.ocupado.lock();
        try {
            gen = novaFala();
            Log.i(TAG, "aviso: " + com.josias.jarvis.cerebro.Texto.paraLog(frase, false));  // pode ser mensagem de outra pessoa
            ui.post(() -> { vibrar(60); toast(frase); });
            aplicarEstado("falando", "aviso");
            falarFila(frase);
            aguardarFalaTerminar(45_000);
        } finally { cerebro.ocupado.unlock(); }
        boolean ouvir = com.josias.jarvis.cerebro.Avisos.config().optBoolean("ouvir_depois", true);
        ui.post(() -> {
            if (geracaoCortada == gen) return;  // ele cortou o aviso dizendo o nome: já está ouvindo
            if (ouvir && !bloqueado && !escutaPausada && !recAtivo) {  // "responde que já vou", "lê a conversa"...
                seguindo = 1;
                aplicarEstado("ouvindo", "aviso");
                if (palavra != null) palavra.parar();
                escutarComando(prefs.getString("rec", "ondevice"));
            } else aplicarEstado("espera", "aviso");
        });
    }

    /** Volta a esperar o nome sem a pausa de 3 s (que existe para não ouvir a própria fala; aqui ela não falou). */
    private void voltarAEscutarJa() {
        aguardandoPython = false;
        seguindo = 0;
        estado = "espera"; origemEstado = "app:sem_pedido";
        aplicarVisual();
        tentarEscuta();
    }

    /** Chegou o texto do comando (ou vazio): o cérebro executa e fala; depois a conversa segue sem "Jarvis" ou volta a esperar. */
    private void atenderAutonomo(String texto) {
        final boolean seg = seguindo > 0;
        final String limpo = texto.trim();
        cerebro.fila.execute(() -> {
            final int gen = novaFala();
            com.josias.jarvis.cerebro.Cerebro.Resultado r = null;
            try {
                java.util.regex.Matcher m = com.josias.jarvis.cerebro.Cerebro.CHAMADA.matcher(limpo);
                String semChamada = m.find() ? limpo.substring(m.end()).trim() : limpo;
                if (seg && com.josias.jarvis.cerebro.Cerebro.ENCERRAR_CONVERSA.matcher(semChamada.isEmpty() ? limpo : semChamada).find()) {
                    Log.i(TAG, "conversa encerrada: " + limpo);
                } else {
                    r = cerebro.atenderPorVoz(limpo, seg);
                }
            } catch (Throwable t) {
                Log.w(TAG, "atender: " + t, t);
            }
            final com.josias.jarvis.cerebro.Cerebro.Resultado res = r;
            ui.post(() -> { if (geracaoCortada != gen) depoisDoAtendimento(res); });  // cortada: a escuta do pedido novo já abriu
        });
    }

    private void depoisDoAtendimento(com.josias.jarvis.cerebro.Cerebro.Resultado r) {
        boolean seguir = r != null && r.texto != null && !r.parouDeOuvir && seguindo < com.josias.jarvis.cerebro.Cerebro.SEGUIR_MAX
                && !escutaPausada && !bloqueado;
        if (seguir) {
            seguindo++;
            aplicarEstado("ouvindo", "cerebro");
            if (palavra != null) palavra.parar();
            escutarComando(prefs.getString("rec", "ondevice"));
        } else {
            seguindo = 0;
            aplicarEstado("espera", "cerebro");
        }
    }

    /** Mensagem escrita no chat do app (ChatActivity): o cérebro atende na mesma fila da voz e devolve só o texto, sem
     *  falar. Se for "para" com o agente de tela trabalhando, para o agente na hora (a fila está ocupada com ele).
     *  {@code volta} é chamado na thread principal. */
    void atenderTexto(String texto, java.util.function.Consumer<String> volta) {
        if (cerebro == null) { volta.accept(null); return; }
        if (com.josias.jarvis.cerebro.AgenteTela.rodando() && com.josias.jarvis.cerebro.Cerebro.ehParar(texto)) {
            cerebro.pararAgente();
            volta.accept("Tá, parei o que eu estava fazendo na tela.");
            return;
        }
        // escrito no chat com o agente trabalhando: vira instrução no meio (a fila está ocupada com ele)
        if (com.josias.jarvis.cerebro.AgenteTela.rodando()) {
            if (com.josias.jarvis.cerebro.AgenteTela.ehEspera(texto)) {
                com.josias.jarvis.cerebro.AgenteTela.segurar(com.josias.jarvis.cerebro.AgenteTela.ESPERAR_MS);
                volta.accept("Tá, esperei. Me diz o que fazer.");
            } else {
                com.josias.jarvis.cerebro.AgenteTela.instruir(texto);
                volta.accept("Tá, vou seguir isso agora.");
            }
            return;
        }
        cerebro.fila.execute(() -> {
            String r;
            try { r = cerebro.atenderPorTexto(texto); }
            catch (Throwable t) { Log.w(TAG, "atender texto: " + t, t); r = "Deu um erro ao executar o comando."; }
            final String res = r;
            ui.post(() -> volta.accept(res));
        });
    }

    // ------------------------------------------------------------------ autoanálise da madrugada (AutoanaliseNoite)
    /** Roda na fila do cérebro (um atendimento por vez). {@code peloBotao}: o Jorge tocou em "Rodar agora". */
    void rodarAutoanalise(boolean peloBotao) {
        if (cerebro == null) return;
        try { cerebro.fila.submit(() -> AutoanaliseNoite.rodar(this, peloBotao)); }
        catch (RuntimeException e) { registrarErro("autoanálise: " + e); }
    }

    /** O que a autoanálise usa do celular: abrir com o PIN (calada, volume da mídia zerado), testar, travar de novo. */
    com.josias.jarvis.cerebro.Autoanalise.Celular celularDaAutoanalise(boolean peloBotao) {
        return new com.josias.jarvis.cerebro.Autoanalise.Celular() {
            int volume = -1;
            boolean abriEu;

            @Override public boolean abrir() {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm.isInteractive() && !km.isKeyguardLocked()) {
                    if (peloBotao) { volume = AutoanaliseNoite.silenciar(JarvisService.this); return true; }  // ele tocou em Rodar agora
                    anotarDiag("autoanálise: celular em uso, não testei de novo");  // ele está usando o celular: não mexe
                    return false;
                }
                if (!com.josias.jarvis.cerebro.Desbloqueio.temPin() || com.josias.jarvis.cerebro.Desbloqueio.pinFalhou()) {
                    anotarDiag("autoanálise: sem o PIN no cartão Desbloqueio por voz, não testei de novo");
                    return false;
                }
                volume = AutoanaliseNoite.silenciar(JarvisService.this);
                quieto = true;
                try { return abriEu = abrirComPin(); } finally { quieto = false; }
            }

            @Override public void fechar(boolean abriu) {
                if (abriu && abriEu) {
                    JarvisAcessibilidade a = JarvisAcessibilidade.instancia;
                    if (a == null || !a.travarTela()) anotarDiag("autoanálise: não consegui travar o celular de novo");
                }
                AutoanaliseNoite.devolverVolume(JarvisService.this, volume);
                volume = -1;
            }

            @Override public String ensaiar(String pedido) { return cerebro.ensaiar(pedido); }

            @Override public String diagnostico() {
                StringBuilder sb = new StringBuilder();
                sb.append("versão ").append(Atualizacao.instalada(JarvisService.this).curto());
                sb.append("; acessibilidade ").append(JarvisAcessibilidade.instancia != null ? "ligada" : "DESLIGADA");
                sb.append("; API ").append(com.josias.jarvis.cerebro.Provedor.de(getSharedPreferences(ConfiguracaoActivity.PREFS_API, MODE_PRIVATE)).pronto() ? "configurada" : "SEM CHAVE");
                sb.append("; escuta ").append(escutaPausada ? "pausada" : "ligada").append(" (").append(estadoChamada()).append(')');
                String erros = ultimasLinhas(12);
                if (erros != null && !erros.trim().isEmpty()) sb.append("\nÚltimos erros:\n").append(erros);
                return sb.toString();
            }
        };
    }

    // ------------------------------------------------------------------ ordens do Claude por notificação (cerebro/OrdensClaude.java)
    /** Uma notificação do Claude com a marca da Safira chegou (ver JarvisNotificacoes.ordemDoClaude): o cérebro cumpre
     *  como se fosse escrito no chat (mesmas confirmações no cartão), e ela responde na mesma conversa do Claude com
     *  "[Safira]" na frente. Com o celular bloqueado, só cumpre se o Jorge ligou "pode desbloquear" (PIN guardado, sem
     *  voz) e trava de novo ao terminar. Tudo vai para o diagnóstico e para a lista do cartão. */
    void cumprirOrdemClaude(String ordem, String pacote, android.app.PendingIntent conversa) {
        if (cerebro == null) { registrarOrdem(ordem, "não cumpri: o cérebro ainda não carregou"); return; }
        anotarDiag("ordem do Claude recebida: " + curto(ordem, 80));
        cerebro.fila.execute(() -> {
            boolean abri = false;
            String fim;
            try {
                boolean travado = km.isKeyguardLocked();
                boolean apagada = !((PowerManager) getSystemService(POWER_SERVICE)).isInteractive();
                if (travado && !com.josias.jarvis.cerebro.OrdensClaude.podeDesbloquear()) {
                    fim = "não cumpri: celular bloqueado e \"pode desbloquear\" está desligado";
                    anotarDiag("ordem do Claude: " + fim);
                    registrarOrdem(ordem, fim);
                    return;
                }
                if (travado || apagada) {
                    if (travado && (!com.josias.jarvis.cerebro.Desbloqueio.temPin() || com.josias.jarvis.cerebro.Desbloqueio.pinFalhou())) {
                        fim = "não cumpri: celular bloqueado e sem PIN que funcione (cartão Desbloqueio por voz)";
                        anotarDiag("ordem do Claude: " + fim);
                        registrarOrdem(ordem, fim);
                        return;
                    }
                    if (desbloqueando) { registrarOrdem(ordem, "não cumpri: outro desbloqueio em andamento"); return; }
                    desbloqueando = true;
                    try { abri = abrirComPin(); } finally { desbloqueando = false; }
                    anotarDiag("ordem do Claude: " + (travado ? "desbloqueio com o PIN " : "acendi a tela ") + (abri ? "deu certo" : "falhou"));
                    if (!abri) { registrarOrdem(ordem, "não cumpri: o desbloqueio falhou"); return; }
                }
                String r;
                try { r = cerebro.atenderOrdemClaude(ordem); }
                catch (Throwable t) { Log.w(TAG, "ordem do Claude: " + t, t); r = "Deu um erro ao executar o comando."; }
                String envio = responderNoClaude(pacote, conversa, com.josias.jarvis.cerebro.OrdensClaude.resposta(r));
                fim = curto(r == null ? "(sem resposta)" : r, 120) + (envio == null ? " · respondi no chat" : " · não respondi no chat: " + envio);
                anotarDiag("ordem do Claude cumprida; " + (envio == null ? "respondi no chat" : "não respondi no chat: " + envio));
                registrarOrdem(ordem, fim);
            } finally {
                if (abri) {
                    JarvisAcessibilidade a = JarvisAcessibilidade.instancia;
                    boolean ok = a != null && a.travarTela();
                    anotarDiag("ordem do Claude: " + (ok ? "travei a tela de novo" : "não consegui travar a tela de novo"));
                }
            }
        });
    }

    private static void registrarOrdem(String ordem, String fim) {
        com.josias.jarvis.cerebro.OrdensClaude.registrar(curto(ordem, 80) + " → " + fim, System.currentTimeMillis());
    }

    private static String curto(String s, int n) { String t = s == null ? "" : s.replaceAll("\\s+", " ").trim(); return t.length() > n ? t.substring(0, n) + "…" : t; }

    /** Abre a conversa do Claude de onde veio a ordem (o toque da própria notificação) e escreve a resposta. null se enviou. */
    private String responderNoClaude(String pacote, android.app.PendingIntent conversa, String texto) {
        JarvisAcessibilidade a = JarvisAcessibilidade.instancia;
        if (a == null) return "acessibilidade desligada";
        if (km.isKeyguardLocked()) return "celular bloqueado";
        if (conversa == null) {
            // ordem lida na tela: a conversa é a que estava aberta; se ela saiu do app para cumprir, volta para ele
            if (!pacote.equals(a.pacoteEmFrente()) && !abrirApp(pacote)) return "não consegui voltar para o app do Claude";
        } else try {
            Bundle op = null;
            if (Build.VERSION.SDK_INT >= 34)
                op = android.app.ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle();
            conversa.send(this, 0, null, null, null, null, op);
        } catch (android.app.PendingIntent.CanceledException e) { return "a notificação já tinha saído; não abri a conversa"; }
        for (int i = 0; i < 24 && !pacote.equals(a.pacoteEmFrente()); i++) SystemClock.sleep(250);
        if (!pacote.equals(a.pacoteEmFrente())) return "o app do Claude não abriu na frente";
        SystemClock.sleep(900);  // a conversa termina de carregar
        // com uma confirmação esperando no cartão, só ações nos campos do app do Claude (nenhum toque na tela, que
        // poderia cair no cartão)
        return a.responderNoChat(pacote, texto, com.josias.jarvis.cerebro.Confirmacao.bloqueiaTela());
    }

    // ------------------------------------------------------------------ cortar a fala dela dizendo o nome
    /** Cada resposta falada (atendimento por voz ou aviso) tem um número; o corte vale só para a que estava falando. */
    private volatile int falaGeracao = 0, geracaoCortada = -1;
    /** Texto de cada fala na fila do TTS e se a que toca agora tem o nome dela (aí "Safira" é ela mesma, não ele). */
    private final java.util.concurrent.ConcurrentHashMap<String, String> ttsTexto = new java.util.concurrent.ConcurrentHashMap<>();
    /** O texto de cada fala, para a boca do rosto achar a palavra do onRangeStart (sai no fim da fala). */
    private final java.util.concurrent.ConcurrentHashMap<String, String> ttsFrases = new java.util.concurrent.ConcurrentHashMap<>();
    private volatile boolean ttsComNome = false;

    private int novaFala() { return ++falaGeracao; }

    private boolean falaCortada() { return geracaoCortada == falaGeracao; }

    /** Cartão Chamar a Safira: dizer o nome enquanto ela fala corta a fala (ligado por padrão). */
    private boolean podeCortarFala() {
        return palavra != null && prefs.getBoolean("cortar_com_nome", true) && !agenteAtivo && !escutaPausada
                && !recAtivo && !desbloqueando && !gravandoChamada && palavra.numModelos() > 0;
    }

    /** Ele disse o nome no meio da fala dela: ela para de falar na hora (o resto da resposta é descartado) e já ouve
     *  o pedido novo, como numa conversa seguida. */
    private void cortarFala() {
        if (ttsComNome) { anotarDiag("ouvi o nome, mas era ela falando o próprio nome: segui falando"); return; }
        if (recAtivo) return;
        geracaoCortada = falaGeracao;
        try { if (tts != null) tts.stop(); } catch (Exception e) { }
        ttsTexto.clear(); ttsFrases.clear(); ttsComNome = false;
        ttsPendentes.set(0);
        synchronized (ttsMonitor) { ttsMonitor.notifyAll(); }
        if (palavra != null) palavra.parar();
        vibrar(40);
        anotarDiag("você chamou no meio da fala: parei de falar e estou ouvindo");
        Log.i(TAG, "fala cortada pelo nome");
        aguardandoPython = true;
        seguindo = 1;
        estado = "ouvindo"; origemEstado = "app:corte";
        aplicarVisual();
        escutarComando(prefs.getString("rec", "ondevice"));
    }

    /** Fala sem cortar o que já está falando (o cérebro manda a resposta em trechos). */
    private final java.util.concurrent.atomic.AtomicInteger ttsPendentes = new java.util.concurrent.atomic.AtomicInteger();
    private final Object ttsMonitor = new Object();

    private void falarFila(String texto) {
        if (!ttsPronto || tts == null || texto == null || texto.trim().isEmpty()) return;
        if (falaCortada()) return;  // ele cortou: o resto desta resposta não é falado
        String id = "c" + ttsSeq.incrementAndGet();
        ttsTexto.put(id, texto);
        ttsFrases.put(id, texto);
        Bundle p = new Bundle();
        p.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, android.media.AudioManager.STREAM_MUSIC);
        naSessaoDoRosto(p);
        ttsPendentes.incrementAndGet();
        if (tts.speak(texto, TextToSpeech.QUEUE_ADD, p, id) != TextToSpeech.SUCCESS) ttsPendentes.decrementAndGet();
    }

    private void aguardarFalaTerminar(long limiteMs) {
        if (falaCortada()) return;
        long fim = SystemClock.elapsedRealtime() + limiteMs;
        synchronized (ttsMonitor) {
            while (ttsPendentes.get() > 0) {
                long resta = fim - SystemClock.elapsedRealtime();
                if (resta <= 0) { ttsPendentes.set(0); break; }
                try { ttsMonitor.wait(Math.min(resta, 500)); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            }
        }
    }

    /** Intent para abrir um link https no navegador {@code pacote} (null = o padrão). Só https: o Jarvis não abre outros esquemas. */
    static Intent intentUrl(String url, String pacote) {
        if (url == null || !url.startsWith("https://")) throw new IllegalArgumentException("só https");
        Intent it = new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        if (pacote != null) it.setPackage(pacote);
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return it;
    }

    /** Abre um link (reserva da acessibilidade). */
    boolean abrirUrl(String url, String pacote) {
        try { startActivity(intentUrl(url, pacote)); return true; }
        catch (RuntimeException e) { Log.w(TAG, "abrirUrl " + pacote + ": " + e); return false; }
    }

    /** Abre um app pelo pacote (reserva da acessibilidade). */
    boolean abrirApp(String pacote) {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(pacote);
            if (it == null) return false;
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(it);
            return true;
        } catch (RuntimeException e) { Log.w(TAG, "abrirApp " + pacote + ": " + e); return false; }
    }

    private final com.josias.jarvis.cerebro.Ambiente ambiente = new com.josias.jarvis.cerebro.Ambiente() {
        public Context contexto() { return JarvisService.this; }
        public Boolean bloqueado() { return bloqueado; }
        public void estado(String nome) { if (!falaCortada()) aplicarEstado(nome, "cerebro"); }
        public void falar(String texto) { falarFila(texto); }
        public void aguardarFala(long limiteMs) { aguardarFalaTerminar(limiteMs); }
        public boolean cortada() { return falaCortada(); }
        public void executado(String mensagem) { ui.post(() -> toast(mensagem)); }
        public void pausarEscuta() { ui.post(() -> JarvisService.this.pausarEscuta(true)); }
        public void diag(String linha) { anotarDiag(linha); }
        public Boolean desbloquearPorVoz() { return desbloquearParaPedido(); }
        public void passo(String texto) {
            boolean primeiro = !agenteAtivo;
            agenteAtivo = true;
            if (primeiro) aplicarEstado("executando", "agente");
            ui.post(() -> { if (raiz != null) raiz.setDetalhe(texto); if (primeiro) ouvirParaDuranteAgente(); });
        }
        public void agenteTerminou() {
            agenteAtivo = false;
            ui.post(() -> { if (raiz != null) raiz.setDetalhe(null); });
        }
        public void pedirConfirmacao(com.josias.jarvis.cerebro.Confirmacao.Pedido p) { ui.post(() -> mostrarCartao(p)); }
    };

    // ------------------------------------------------------------------ cartão de confirmação
    private View cartaoView;

    private void fecharCartao() {
        if (cartaoView == null) return;
        try { wm.removeView(cartaoView); } catch (Exception e) { }
        cartaoView = null;
    }

    /**
     * Cartão "Confirmar / Cancelar" para o que manda, paga ou apaga. Só o dedo do Jorge confirma:
     * enquanto o cartão está aberto o Jarvis não toca na tela (Confirmacao.bloqueiaTela), o botão
     * ignora toques com outra janela por cima, e o cartão some sozinho quando o pedido vence.
     */
    private void mostrarCartao(com.josias.jarvis.cerebro.Confirmacao.Pedido p) {
        fecharCartao();
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(16));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#141B26"));
        bg.setCornerRadius(dp(20));
        bg.setStroke(dp(1), Color.parseColor("#33FFFFFF"));
        card.setBackground(bg);
        card.setElevation(dp(8));

        TextView titulo = new TextView(this);
        titulo.setText("Confirmar?");
        titulo.setTextColor(Color.parseColor("#EAF2FA"));
        titulo.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        titulo.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(titulo);

        TextView desc = new TextView(this);
        desc.setText(p.descricao);
        desc.setTextColor(Color.parseColor("#B8C4D2"));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, -2);
        dl.topMargin = dp(6);
        card.addView(desc, dl);
        if (p.porCodigo && com.josias.jarvis.cerebro.CodigoVoz.ativo()) {
            TextView dica = new TextView(this);
            dica.setText("Ou diga \"código\" e a sua senha.");
            dica.setTextColor(Color.parseColor("#7F8FA3"));
            dica.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(-1, -2);
            il.topMargin = dp(6);
            card.addView(dica, il);
        }

        LinearLayout botoes = new LinearLayout(this);
        botoes.setOrientation(LinearLayout.HORIZONTAL);
        botoes.setGravity(Gravity.END);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(-1, -2);
        bl.topMargin = dp(16);
        card.addView(botoes, bl);

        TextView cancelar = botaoCartao("Cancelar", "#00000000", "#EAF2FA", "#40FFFFFF");
        TextView confirmar = botaoCartao("Confirmar", "#7CF0B0", "#0B1A12", "#7CF0B0");
        confirmar.setFilterTouchesWhenObscured(true);  // ignora toque se outra janela estiver por cima
        botoes.addView(cancelar);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-2, -2);
        cl.leftMargin = dp(10);
        botoes.addView(confirmar, cl);

        final boolean[] respondido = {false};
        cancelar.setOnClickListener(v -> {
            if (respondido[0]) return;
            respondido[0] = true;
            com.josias.jarvis.cerebro.Confirmacao.cancelar();
            fecharCartao();
            toast("Cancelado");
        });
        confirmar.setOnClickListener(v -> {
            if (respondido[0]) return;
            respondido[0] = true;
            fecharCartao();
            // espera o cartão sair da frente antes de tocar no botão do app
            ui.postDelayed(() -> cerebro.fila.execute(() -> {
                String r = cerebro.confirmarPeloCartao(p.id);
                falarFila(r);
            }), 300);
        });

        WindowManager.LayoutParams cp = new WindowManager.LayoutParams(dp(320), -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        cp.gravity = Gravity.CENTER;
        try {
            wm.addView(card, cp);
        } catch (Exception e) { registrarErro("cartao: " + e); com.josias.jarvis.cerebro.Confirmacao.cancelar(); return; }
        cartaoView = card;
        vigiarCartao(card, p.id);
    }

    /** Fecha o cartão quando o pedido vence ou é cancelado por voz. */
    private void vigiarCartao(View card, long id) {
        ui.postDelayed(() -> {
            if (cartaoView != card) return;
            com.josias.jarvis.cerebro.Confirmacao.Pedido atual = com.josias.jarvis.cerebro.Confirmacao.pendente(System.currentTimeMillis());
            if (atual == null || atual.id != id) { fecharCartao(); return; }
            vigiarCartao(card, id);
        }, 1000);
    }

    private TextView botaoCartao(String texto, String fundo, String cor, String borda) {
        TextView b = new TextView(this);
        b.setText(texto);
        b.setTextColor(Color.parseColor(cor));
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(18), dp(10), dp(18), dp(10));
        b.setMinWidth(dp(96));
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor(fundo));
        g.setCornerRadius(dp(40));
        g.setStroke(dp(1), Color.parseColor(borda));
        b.setBackground(g);
        b.setClickable(true);
        return b;
    }

    // ------------------------------------------------------------------ toast
    private void toast(String texto) {
        if (bloqueado) return;
        if (toastView != null) { try { wm.removeView(toastView); } catch (Exception e) { } toastView = null; }
        LinearLayout pill = new LinearLayout(this);
        pill.setOrientation(LinearLayout.HORIZONTAL);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(14), dp(10), dp(18), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.parseColor("#141B26"));
        bg.setCornerRadius(dp(40));
        bg.setStroke(dp(1), Color.parseColor("#26FFFFFF"));
        pill.setBackground(bg);
        View check = new View(this) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas c) {
                float w = getWidth(), h = getHeight();
                p.setColor(Color.parseColor("#7CF0B0"));
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(dp(2));
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeJoin(Paint.Join.ROUND);
                Path pa = new Path();
                pa.moveTo(w * 0.2f, h * 0.55f); pa.lineTo(w * 0.42f, h * 0.75f); pa.lineTo(w * 0.8f, h * 0.28f);
                c.drawPath(pa, p);
            }
        };
        pill.addView(check, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView t = new TextView(this);
        t.setText(texto);
        t.setTextColor(Color.parseColor("#EAF2FA"));
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        t.setMaxLines(2);
        t.setMaxWidth(dp(280));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(-2, -2);
        tl.leftMargin = dp(10);
        pill.addView(t, tl);
        WindowManager.LayoutParams tp = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
                PixelFormat.TRANSLUCENT);
        tp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        tp.y = dp(96);
        pill.setAlpha(0f);
        try {
            wm.addView(pill, tp);
        } catch (Exception e) { registrarErro("toast: " + e); return; }
        toastView = pill;
        pill.animate().alpha(1f).setDuration(150).start();
        ui.postDelayed(() -> {
            if (toastView != pill) return;
            pill.animate().alpha(0f).setDuration(200).withEndAction(() -> {
                try { wm.removeView(pill); } catch (Exception e) { }
                if (toastView == pill) toastView = null;
            }).start();
        }, 1800);  // 150 ms entrada + 1800 + 200 saída ≈ 2 s na tela
    }

    // ------------------------------------------------------------------ servidor HTTP local
    // limites do servidor HTTP local
    private static final int MAX_CONEXOES = 4, MAX_LINHA_REQ = 2048, MAX_CABECALHOS = 40, MAX_CABECALHO = 1024, LEITURA_MS = 2000;
    private final java.util.concurrent.Semaphore vagas = new java.util.concurrent.Semaphore(MAX_CONEXOES);
    private final java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(MAX_CONEXOES);

    /** Lê uma linha com teto de tamanho e prazo total de leitura (contra linhas enormes e conexões que pingam devagar). */
    /** Relógio dos prazos de leitura (o teste troca, porque o SystemClock não roda fora do celular). */
    static java.util.function.LongSupplier relogio = SystemClock::elapsedRealtime;

    static String lerLinha(BufferedReader in, int max, long prazo) throws IOException {
        StringBuilder sb = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (relogio.getAsLong() > prazo) throw new java.net.SocketTimeoutException("leitura lenta");
            if (c == '\n') { int n = sb.length(); if (n > 0 && sb.charAt(n - 1) == '\r') sb.setLength(n - 1); return sb.toString(); }
            if (sb.length() >= max) throw new IOException("linha maior que " + max);
            sb.append((char) c);
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private void abrirServidor() {
        new Thread(() -> {
            try {
                servidor = new ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1"));
                servidor.setReuseAddress(true);
                Log.i(TAG, "HTTP em 127.0.0.1:" + PORT);
                while (!servidor.isClosed()) {
                    Socket s = servidor.accept();
                    if (!vagas.tryAcquire()) {  // já há MAX_CONEXOES em atendimento: recusa o resto na hora
                        try { s.close(); } catch (IOException e) { }
                        continue;
                    }
                    try {
                        pool.execute(() -> { try { atender(s); } finally { vagas.release(); } });
                    } catch (RuntimeException e) { vagas.release(); try { s.close(); } catch (IOException e2) { } }
                }
            } catch (IOException e) {
                if (servidor == null || !servidor.isClosed()) registrarErro("servidor HTTP: " + e);  // fechado = serviço parando
            }
        }, "http-accept").start();
    }

    private static String decod(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    private boolean tokenOk(String dado) { return tokenConfere(token, dado); }

    /** O token do cliente local bate com o do serviço? Token curto (menos de 16) ou ausente nunca vale; comparação em tempo constante. */
    static boolean tokenConfere(String esperado, String dado) {
        if (esperado == null || esperado.length() < 16 || dado == null) return false;
        return MessageDigest.isEqual(esperado.getBytes(StandardCharsets.UTF_8), dado.getBytes(StandardCharsets.UTF_8));
    }

    private final ThreadLocal<BufferedReader> leitorAtual = new ThreadLocal<>();
    private final ThreadLocal<Socket> sockAtual = new ThreadLocal<>();

    /** Espera longa: o cliente (Python) fechou a conexão? Morte brusca do Python é percebida sem esperar os 10 s. */
    private boolean clienteFechou() {
        Socket sk = sockAtual.get(); BufferedReader br = leitorAtual.get();
        if (sk == null || br == null) return false;
        try {
            sk.setSoTimeout(30);
            return br.read() == -1;
        } catch (java.net.SocketTimeoutException e) { return false; }
        catch (Exception e) { return true; }
    }

    private void atender(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(LEITURA_MS);
            long prazo = SystemClock.elapsedRealtime() + LEITURA_MS;
            BufferedReader in = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String linha = lerLinha(in, MAX_LINHA_REQ, prazo);
            if (linha == null) return;
            leitorAtual.set(in); sockAtual.set(sock);
            String[] partes = linha.split(" ");
            if (partes.length < 2) return;
            String alvo = partes[1];
            String caminho = alvo, query = "";
            int q = alvo.indexOf('?');
            if (q >= 0) { caminho = alvo.substring(0, q); query = alvo.substring(q + 1); }
            Map<String, String> par = new HashMap<>();
            for (String kv : query.split("&")) {
                int i = kv.indexOf('=');
                if (i > 0) par.put(decod(kv.substring(0, i)), decod(kv.substring(i + 1)));
            }
            String tokenRecebido = null;  // só pelo cabeçalho X-Jarvis-Token (nunca pela URL)
            String h; int n = 0;
            while ((h = lerLinha(in, MAX_CABECALHO, prazo)) != null && !h.isEmpty()) {
                if (++n > MAX_CABECALHOS) throw new IOException("cabeçalhos demais");
                if (h.regionMatches(true, 0, "X-Jarvis-Token:", 0, 15)) tokenRecebido = h.substring(15).trim();
            }
            String corpo; int codigo = 200;
            if (!tokenOk(tokenRecebido)) {
                codigo = 403; corpo = "{\"erro\":\"token invalido\"}";
            } else {
                corpo = rota(caminho, par);
                if (corpo == null) { codigo = 404; corpo = "{\"erro\":\"rota\"}"; }
            }
            byte[] b = corpo.getBytes(StandardCharsets.UTF_8);
            OutputStream out = sock.getOutputStream();
            out.write(("HTTP/1.1 " + codigo + (codigo == 200 ? " OK" : " ERR") + "\r\nContent-Type: application/json; charset=utf-8\r\n"
                    + "Content-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(b);
            out.flush();
        } catch (Exception e) {
            registrarErro("http: " + e);
        }
    }

    private static String esc(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }

    private String rota(String caminho, Map<String, String> par) {
        switch (caminho) {
            case "/ping":
                return "{\"ok\":true}";
            case "/estado": {
                String nome = par.get("nome");
                if (nome == null || !ESTADOS.contains(nome)) return "{\"erro\":\"estado invalido\"}";
                if (AUTONOMO) return "{\"ok\":true}";  // o Python antigo não manda mais no app
                aplicarEstado(nome, "python");
                return "{\"ok\":true}";
            }
            case "/modo": {
                String nome = par.get("nome");
                if ("home".equals(nome) || "app".equals(nome)) modoForcado = nome;
                else if ("auto".equals(nome)) modoForcado = null;
                else return "{\"erro\":\"modo invalido\"}";
                ui.post(this::reconciliar);
                return "{\"ok\":true}";
            }
            case "/mostrar": quer = true; ui.post(this::reconciliar); return "{\"ok\":true}";
            case "/esconder": quer = false; ui.post(this::reconciliar); return "{\"ok\":true}";
            case "/toast": {
                String texto = par.get("texto");
                if (texto == null) return "{\"erro\":\"sem texto\"}";
                if (texto.length() > 200) texto = texto.substring(0, 200);
                final String tt = texto;
                ui.post(() -> toast(tt));
                return "{\"ok\":true}";
            }
            case "/eventos": {
                ultimoEventos = SystemClock.elapsedRealtime();   // heartbeat do Python
                saiu = false;
                if ("1".equals(par.get("espera"))) {  // espera longa: responde ao primeiro evento, ou vazio após 10 s
                    esperando.incrementAndGet();
                    boolean fechou = false;
                    try {
                        long fim = SystemClock.elapsedRealtime() + ESPERA_LONGA_MS;
                        synchronized (eventos) {
                            while (eventos.isEmpty() && !saiu) {
                                long resta = fim - SystemClock.elapsedRealtime();
                                if (resta <= 0) break;
                                try { eventos.wait(Math.min(resta, 400)); } catch (InterruptedException ie) { break; }
                                if (eventos.isEmpty() && clienteFechou()) { fechou = true; break; }
                            }
                        }
                    } finally {
                        esperando.decrementAndGet();
                        if (!saiu && !fechou) ultimoEventos = SystemClock.elapsedRealtime();
                    }
                }
                StringBuilder sb = new StringBuilder("[");
                synchronized (eventos) {
                    while (!eventos.isEmpty()) { sb.append(eventos.pollFirst()); if (!eventos.isEmpty()) sb.append(','); }
                }
                return sb.append(']').toString();
            }
            case "/status":
                return "{\"modo\":\"" + modoAtual + "\",\"estado\":\"" + estado + "\",\"visivel\":" + visivel
                        + ",\"bloqueado\":" + bloqueado + ",\"fg\":\"" + esc(fgPkg) + "\",\"escuta\":" + (palavra != null && palavra.escutando()) + ",\"pausada\":" + (escutaPausada || semPython) + ",\"motivo\":\"" + (escutaPausada ? "manual" : semPython ? "sem_python" : "") + "\",\"launcher\":\"" + esc(launcher)
                        + "\",\"troca_modo_ms\":" + trocaModoMs + ",\"agora_ms\":" + SystemClock.elapsedRealtime()
                        + ",\"palavra_erro\":" + org.json.JSONObject.quote(palavraErro) + "}";
            case "/log": {  // últimas n linhas do log de erros
                int n = 50;
                try { n = Math.max(1, Math.min(500, Integer.parseInt(par.get("n")))); } catch (Exception e) { }
                return ultimasLinhas(n);
            }
            case "/falar": {  // fala pelo TextToSpeech do app; o fim vem como evento "fim_fala" (e "inicio_fala")
                if ("1".equals(par.get("parar"))) { try { if (tts != null) tts.stop(); } catch (Exception e) { } return "{\"ok\":true}"; }
                String texto = par.get("texto");
                if (texto == null || texto.isEmpty()) return "{\"erro\":\"sem texto\"}";
                if (texto.length() > 1000) texto = texto.substring(0, 1000);
                String id = falarTexto(texto);
                if (id == null) return "{\"erro\":\"tts indisponivel\"}";
                return "{\"ok\":true,\"id\":\"" + id + "\",\"voz\":\"" + esc(ttsInfo) + "\",\"t\":" + System.currentTimeMillis() + "}";
            }
            case "/estados": {  // estados aplicados na bolha desde o instante "desde" (epoch ms)
                long desde = 0;
                try { desde = Long.parseLong(par.get("desde")); } catch (Exception e) { }
                StringBuilder sb = new StringBuilder("[");
                synchronized (logEstados) {
                    for (String l : logEstados) {
                        int i = l.indexOf("\"t\":") + 4;
                        long t = Long.parseLong(l.substring(i, l.indexOf(',', i)));
                        if (t >= desde) { if (sb.length() > 1) sb.append(','); sb.append(l); }
                    }
                }
                return sb.append(']').toString();
            }
            case "/escutar": {
                String m = par.containsKey("modo") ? par.get("modo") : prefs.getString("rec", "ondevice");
                if (par.containsKey("modo") && "1".equals(par.get("fixar"))) prefs.edit().putString("rec", m).apply();
                ui.post(() -> { if (palavra != null) palavra.parar(); escutarComando(m); });  // solta o microfone da palavra antes (conversa seguida / Enter)
                return "{\"ok\":true,\"modo\":\"" + m + "\"}";
            }
            case "/escuta": {
                String a = par.get("ativa");
                if (!"0".equals(a) && !"1".equals(a)) return "{\"erro\":\"use ativa=0|1\"}";
                ui.post(() -> pausarEscuta("0".equals(a)));
                return "{\"ok\":true}";
            }
            case "/config": {
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                SharedPreferences.Editor ed = prefs.edit();
                try {
                    if (par.containsKey("limiar")) { pa.limiar = Float.parseFloat(par.get("limiar")); ed.putFloat("dist", pa.limiar); }
                    if (par.containsKey("vad_fator")) { pa.vadFator = Float.parseFloat(par.get("vad_fator")); ed.putFloat("vad_fator", pa.vadFator); }
                    if (par.containsKey("vad_min")) { pa.vadMinimo = Float.parseFloat(par.get("vad_min")); ed.putFloat("vad_min", pa.vadMinimo); }
                    if (par.containsKey("gate")) { pa.gate = "1".equals(par.get("gate")); ed.putBoolean("gate", pa.gate); }
                    if (par.containsKey("dur_min")) { pa.durMin = Float.parseFloat(par.get("dur_min")); ed.putFloat("dur_min", pa.durMin); }
                    if (par.containsKey("dur_max")) { pa.durMax = Float.parseFloat(par.get("dur_max")); ed.putFloat("dur_max", pa.durMax); }
                    if (par.containsKey("zcr_min")) { pa.zcrMin = Float.parseFloat(par.get("zcr_min")); ed.putFloat("zcr_min", pa.zcrMin); }
                    if (par.containsKey("zcr_max")) { pa.zcrMax = Float.parseFloat(par.get("zcr_max")); ed.putFloat("zcr_max", pa.zcrMax); }
                } catch (NumberFormatException e) { return "{\"erro\":\"numero invalido\"}"; }
                if (par.containsKey("calibracao")) pa.calibracao = "1".equals(par.get("calibracao"));  // não persiste
                ed.apply();
                return "{\"limiar\":" + pa.limiar + ",\"vad_fator\":" + pa.vadFator + ",\"vad_min\":" + pa.vadMinimo + ",\"calibracao\":" + pa.calibracao
                        + ",\"gate\":" + pa.gate + ",\"dur_min\":" + pa.durMin + ",\"dur_max\":" + pa.durMax + ",\"zcr_min\":" + pa.zcrMin + ",\"zcr_max\":" + pa.zcrMax + "}";
            }
            case "/scores": {  // medições: menor distância e detecções por limiar (0,15/0,2/0,25/0,3), CPU do pipeline
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                String r = "{\"min\":" + pa.menorDist + ",\"chunks\":" + pa.quadrosTotal + ",\"chunks_ativos\":" + pa.quadrosAtivos
                        + ",\"cpu_pipeline_ms\":" + (pa.cpuNs / 1000000) + ",\"modelos\":" + pa.numModelos()
                        + ",\"gate\":{\"passou\":" + pa.passouGate + ",\"rej_dur\":" + pa.rejDur + ",\"rej_esp\":" + pa.rejEsp + ",\"ult_dur\":" + pa.ultDur + ",\"ult_zcr\":" + pa.ultZcr + "}"
                        + ",\"abaixo\":[" + pa.acimaDe[0] + "," + pa.acimaDe[1] + "," + pa.acimaDe[2] + "," + pa.acimaDe[3] + "]}";
                if ("1".equals(par.get("reset"))) pa.zerarMedicoes();
                return r;
            }
            case "/cadastro/iniciar": {
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                if ("1".equals(par.get("limpar"))) pa.limparModelos();
                pa.iniciarCadastro();
                ui.post(this::tentarEscuta);
                return "{\"ok\":true,\"modelos\":" + pa.numModelos() + "}";
            }
            case "/cadastro/fim": {
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                pa.fimCadastro();
                return "{\"ok\":true,\"modelos\":" + pa.numModelos() + ",\"rejeitadas\":" + pa.rejeitadas + ",\"curtas\":" + pa.rejCurto + ",\"cortadas\":" + pa.cortadas + "}";
            }
            case "/cadastro/status": {
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                return "{\"cadastrando\":" + pa.cadastrando + ",\"modelos\":" + pa.numModelos() + ",\"rejeitadas\":" + pa.rejeitadas + ",\"curtas\":" + pa.rejCurto + ",\"cortadas\":" + pa.cortadas
                        + ",\"negativo\":" + pa.negativo + ",\"neg_trechos\":" + pa.negMins.size() + "}";
            }
            case "/cadastro/negativo": {
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                pa.negativo = !"0".equals(par.get("ativa"));
                if ("1".equals(par.get("zerar"))) pa.zerarNegativo();
                return "{\"ok\":true,\"negativo\":" + pa.negativo + "}";
            }
            case "/cadastro/calibrar": {
                PalavraAtivacao pa = palavra;
                if (pa == null) return "{\"erro\":\"palavra indisponivel\"}";
                String r = pa.calibrar();
                prefs.edit().putFloat("dist", pa.limiar).apply();
                return r;
            }
            case "/parar":  // parar de propósito: o vigia não religa
                prefs.edit().putBoolean("ligado", false).apply();
                ui.post(this::stopSelf);
                return "{\"ok\":true}";
            default:
                return null;
        }
    }
}
