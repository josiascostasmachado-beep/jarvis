package com.josias.jarvis;

import com.josias.jarvis.cerebro.Identidade;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.josias.jarvis.cerebro.Chat;
import com.josias.jarvis.cerebro.Memoria;

import java.io.File;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Tela que abre pelo ícone: chat por texto com a Safira, para quando o Jorge não pode falar. Usa o mesmo cérebro da voz
 * (ações, agente de tela, lembretes, memória e personalidade), mas a resposta vem só escrita, sem falar. Mostra também
 * as conversas por voz (marcadas "por voz"). A engrenagem no canto abre a configuração (ConfiguracaoActivity, os cartões).
 */
public class ChatActivity extends Activity {
    private static final int FUNDO = 0xFF060B14, CARTAO = 0xFF0E1A2A, CIAN = 0xFF3DD9FF, TEXTO = 0xFFE6EEF6,
            SUAVE = 0xFFA9BDD1, AMBAR = 0xFFFFB547, VERDE = 0xFF7CF0B0, BALAO_DELE = 0xFF123A4D;
    private static final long OLHAR_MS = 1500;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService leitor = Executors.newSingleThreadExecutor(r -> new Thread(r, "chat-historico"));
    /** Mensagens escritas nesta tela que ainda não aparecem no histórico (ou cuja resposta não é guardada). */
    private final List<Chat.Enviada> enviadas = new ArrayList<>();

    private LinearLayout lista, aviso;
    private CorpoView corpo;
    private ScrollView rolagem;
    private TextView estado, vazio;
    private EditText campo;
    private Button enviar;
    private String assinatura = "";
    private boolean noFim = true;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        com.josias.jarvis.cerebro.Armazem.iniciar(this);   // o histórico aparece mesmo com o serviço desligado
        getWindow().setStatusBarColor(FUNDO);
        getWindow().setNavigationBarColor(FUNDO);

        LinearLayout raiz = new LinearLayout(this);
        raiz.setOrientation(LinearLayout.VERTICAL);
        raiz.setBackgroundColor(FUNDO);
        ajustarAoTeclado(raiz);
        setContentView(raiz);

        // ---- topo: nome, estado e a engrenagem da configuração
        LinearLayout topo = new LinearLayout(this);
        topo.setOrientation(LinearLayout.HORIZONTAL);
        topo.setGravity(Gravity.CENTER_VERTICAL);
        topo.setPadding(dp(18), dp(12), dp(8), dp(10));
        LinearLayout nome = new LinearLayout(this);
        nome.setOrientation(LinearLayout.VERTICAL);
        TextView titulo = texto(Identidade.nome(), 22, TEXTO);
        titulo.setTypeface(Typeface.DEFAULT_BOLD);
        nome.addView(titulo);
        estado = texto("", 13, SUAVE);
        nome.addView(estado);
        topo.addView(nome, new LinearLayout.LayoutParams(0, -2, 1));
        TextView engrenagem = texto("⚙", 26, CIAN);
        engrenagem.setPadding(dp(14), dp(6), dp(14), dp(6));
        engrenagem.setContentDescription("Configuração");
        engrenagem.setOnClickListener(v -> startActivity(new Intent(this, ConfiguracaoActivity.class)));
        topo.addView(engrenagem);
        raiz.addView(topo);

        // ---- a afinidade dela (afeto e intimidade), só da Safira: anda quando o número muda
        barraAfinidade = new BarraAfinidade(this);
        barraAfinidade.setVisibility(Identidade.safira() ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams lpBarra = new LinearLayout.LayoutParams(-1, -2);
        lpBarra.setMargins(dp(18), 0, dp(18), dp(6));
        raiz.addView(barraAfinidade, lpBarra);

        // ---- aviso quando o serviço está desligado
        aviso = new LinearLayout(this);
        aviso.setOrientation(LinearLayout.HORIZONTAL);
        aviso.setGravity(Gravity.CENTER_VERTICAL);
        aviso.setPadding(dp(16), dp(10), dp(10), dp(10));
        aviso.setBackground(fundo(CARTAO, 14));
        aviso.addView(texto(Identidade.ONome() + (Identidade.safira() ? " está desligada" : " está desligado") + ". Ligue para conversar.", 14, AMBAR), new LinearLayout.LayoutParams(0, -2, 1));
        Button ligar = botao("Ligar", true);
        ligar.setOnClickListener(v -> startActivity(new Intent(this, ConfiguracaoActivity.class).putExtra("ligar", true)));
        aviso.addView(ligar);
        LinearLayout.LayoutParams lpAviso = new LinearLayout.LayoutParams(-1, -2);
        lpAviso.setMargins(dp(12), 0, dp(12), dp(6));
        raiz.addView(aviso, lpAviso);

        // ---- o corpo inteiro da Safira na roupa atual (cartão "Rosto da Safira"); some sem roupa ou com o rosto desligado
        corpo = new CorpoView(this, 220);
        corpo.setVisibility(com.josias.jarvis.cerebro.RostoSafira.aparece() ? View.VISIBLE : View.GONE);
        corpo.setContentDescription("Corpo de " + Identidade.oNome());
        raiz.addView(corpo, new LinearLayout.LayoutParams(-1, -2));

        // ---- conversa
        lista = new LinearLayout(this);
        lista.setOrientation(LinearLayout.VERTICAL);
        lista.setPadding(dp(12), dp(4), dp(12), dp(12));
        vazio = texto("Escreva aqui quando não puder falar. Ela responde só por escrito, sem falar, e faz o mesmo que "
                + "pela voz: abrir apps, mexer na tela, marcar lembretes e conversar.", 14, SUAVE);
        vazio.setGravity(Gravity.CENTER);
        vazio.setPadding(dp(24), dp(40), dp(24), 0);
        rolagem = new ScrollView(this);
        rolagem.setFillViewport(true);
        rolagem.addView(lista);
        rolagem.setOnScrollChangeListener((v, x, y, ox, oy) -> noFim = !rolagem.canScrollVertically(1));
        // teclado abrindo (a tela encolhe): continua mostrando a última mensagem
        rolagem.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> { if (noFim && bt != ob) rolarAoFim(); });
        raiz.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1));

        // ---- campo e enviar
        LinearLayout barra = new LinearLayout(this);
        barra.setOrientation(LinearLayout.HORIZONTAL);
        barra.setGravity(Gravity.BOTTOM);
        barra.setPadding(dp(10), dp(6), dp(10), dp(10));
        campo = new EditText(this);
        campo.setHint("Escreva para " + Identidade.oNome() + "…");
        campo.setHintTextColor(0xFF6F8399);
        campo.setTextColor(TEXTO);
        campo.setTextSize(16);
        campo.setMaxLines(5);
        campo.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        campo.setBackground(fundo(CARTAO, 22));
        campo.setPadding(dp(16), dp(10), dp(16), dp(10));
        campo.setContentDescription("Mensagem para " + Identidade.oNome());
        barra.addView(campo, new LinearLayout.LayoutParams(0, -2, 1));
        enviar = botao("Enviar", true);
        enviar.setContentDescription("Enviar");
        enviar.setOnClickListener(v -> enviarMensagem());
        LinearLayout.LayoutParams lpEnviar = new LinearLayout.LayoutParams(-2, dp(46));
        lpEnviar.setMargins(dp(8), 0, 0, 0);
        barra.addView(enviar, lpEnviar);
        raiz.addView(barra);

        mostrarEstado();
    }

    /** O teclado não cobre o campo: do Android 11 em diante a tela recebe as margens do teclado e das barras e se
     *  ajusta sozinha (vale também no 15, que força a tela de ponta a ponta); antes disso, o "adjustResize" clássico. */
    private void ajustarAoTeclado(View raiz) {
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE | WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            raiz.setOnApplyWindowInsetsListener((v, ins) -> {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.ime()
                        | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, i.bottom);
                return WindowInsets.CONSUMED;
            });
        } else {
            raiz.setFitsSystemWindows(true);
        }
    }

    @Override
    protected void onNewIntent(Intent it) {
        super.onNewIntent(it);
        setIntent(it);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ativa = true;
        assinatura = "";
        if (corpo != null) { corpo.setVisibility(com.josias.jarvis.cerebro.RostoSafira.aparece() ? View.VISIBLE : View.GONE); corpo.recarregar(); }
        ui.removeCallbacks(olhar);
        ui.post(olhar);
        JarvisService.chatNaFrente(true);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ativa = false;
        ui.removeCallbacks(olhar);
        JarvisService.chatNaFrente(false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        ativa = false;
        ui.removeCallbacksAndMessages(null);
        leitor.shutdownNow();
    }

    /** Só com a tela na frente: a resposta pode chegar depois de ela sair do chat, e o laço de olhar não pode voltar sozinho. */
    private volatile boolean ativa = false;

    /** A cada 1,5 s: estado dela e, se o histórico mudou (por exemplo uma conversa por voz), redesenha. */
    private final Runnable olhar = new Runnable() {
        public void run() {
            if (!ativa) return;
            mostrarEstado();
            mostrarAfinidade();
            File f = Memoria.arquivo();
            String a = (f == null ? "" : f.lastModified() + ":" + f.length()) + "/" + versaoEnviadas();
            if (!a.equals(assinatura)) { assinatura = a; recarregar(); }
            ui.postDelayed(this, OLHAR_MS);
        }
    };

    private String versaoEnviadas() {
        StringBuilder sb = new StringBuilder();
        for (Chat.Enviada e : enviadas) sb.append(e.quando).append(e.resposta == null ? "?" : "!");
        return sb.toString();
    }

    private BarraAfinidade barraAfinidade;

    private void mostrarAfinidade() {
        if (barraAfinidade == null) return;
        boolean safira = Identidade.safira();
        barraAfinidade.setVisibility(safira ? View.VISIBLE : View.GONE);
        if (safira) barraAfinidade.mostrar(com.josias.jarvis.cerebro.Personalidade.afeto(), com.josias.jarvis.cerebro.Personalidade.intimidade());
    }

    private void mostrarEstado() {
        JarvisService s = JarvisService.instancia;
        boolean ligado = s != null;
        aviso.setVisibility(ligado ? View.GONE : View.VISIBLE);
        enviar.setEnabled(ligado);
        enviar.setAlpha(ligado ? 1f : 0.4f);
        if (!ligado) { estado.setText("desligada"); estado.setTextColor(SUAVE); return; }
        String e = s.estadoAtual();
        boolean esperando = false;
        for (Chat.Enviada x : enviadas) if (x.resposta == null) { esperando = true; break; }
        String t;
        switch (e == null ? "" : e) {
            case "ouvindo": t = "ouvindo você"; break;
            case "pensando": t = "pensando…"; break;
            case "falando": t = "falando"; break;
            case "executando": t = "mexendo no celular…"; break;
            default: t = esperando ? "escrevendo…" : "online";
        }
        estado.setText(t);
        estado.setTextColor("online".equals(t) ? VERDE : CIAN);
    }

    private void recarregar() {
        if (leitor.isShutdown()) return;
        final List<Chat.Enviada> copia = new ArrayList<>(enviadas);
        leitor.execute(() -> {
            List<Memoria.Troca> trocas = Memoria.trocas(Chat.MOSTRAR);
            List<Chat.Item> itens = Chat.montar(trocas, copia, System.currentTimeMillis(), ZoneId.systemDefault());
            ui.post(() -> { if (!isFinishing()) desenhar(itens); });
        });
    }

    private void enviarMensagem() {
        String t = campo.getText().toString().trim();
        if (t.isEmpty()) return;
        JarvisService s = JarvisService.instancia;
        if (s == null) { mostrarEstado(); return; }
        Chat.Enviada e = new Chat.Enviada(t, System.currentTimeMillis());
        enviadas.add(e);
        campo.setText("");
        noFim = true;
        assinatura = "";
        ui.removeCallbacks(olhar);
        ui.post(olhar);
        s.atenderTexto(t, r -> {
            e.resposta = r == null ? "Estou desligada agora. Ligue na configuração e me escreve de novo." : r;
            e.respondidaEm = System.currentTimeMillis();
            if (isDestroyed() || !ativa) return;  // fora da tela: o onResume refaz tudo
            noFim = true;
            ui.removeCallbacks(olhar);
            ui.post(olhar);
        });
    }

    private void desenhar(List<Chat.Item> itens) {
        lista.removeAllViews();
        if (itens.isEmpty()) { lista.addView(vazio, new LinearLayout.LayoutParams(-1, -2)); return; }
        int largura = (int) (getResources().getDisplayMetrics().widthPixels * 0.78f);
        for (Chat.Item i : itens) {
            switch (i.tipo) {
                case DIA: {
                    TextView d = texto(i.texto, 12, SUAVE);
                    d.setGravity(Gravity.CENTER);
                    d.setPadding(0, dp(14), 0, dp(6));
                    lista.addView(d, new LinearLayout.LayoutParams(-1, -2));
                    break;
                }
                case ELE: lista.addView(balao(i, true, largura)); break;
                case ELA: lista.addView(balao(i, false, largura)); break;
                case PENSANDO: {
                    TextView p = texto(i.texto, 14, SUAVE);
                    p.setTypeface(Typeface.defaultFromStyle(Typeface.ITALIC));
                    p.setPadding(dp(6), dp(4), 0, dp(4));
                    lista.addView(p);
                    break;
                }
            }
        }
        if (noFim) rolarAoFim();
    }

    private View balao(Chat.Item i, boolean dele, int largura) {
        LinearLayout linha = new LinearLayout(this);
        linha.setOrientation(LinearLayout.VERTICAL);
        linha.setGravity(dele ? Gravity.END : Gravity.START);
        linha.setPadding(0, dp(3), 0, dp(3));
        TextView t = texto(i.texto, 16, TEXTO);
        t.setMaxWidth(largura);
        t.setTextIsSelectable(true);   // segurar para copiar
        t.setPadding(dp(14), dp(9), dp(14), dp(9));
        t.setBackground(fundo(dele ? BALAO_DELE : CARTAO, 18));
        linha.addView(t, new LinearLayout.LayoutParams(-2, -2));
        if (!i.rotulo.isEmpty()) {
            TextView r = texto(i.rotulo, 11, SUAVE);
            r.setPadding(dp(6), dp(2), dp(6), 0);
            linha.addView(r, new LinearLayout.LayoutParams(-2, -2));
        }
        return linha;
    }

    /** Rola até a última mensagem sem tirar o foco do campo (fullScroll mudaria o foco). */
    private void rolarAoFim() {
        rolagem.post(() -> rolagem.scrollTo(0, Math.max(0, lista.getHeight() - rolagem.getHeight() + rolagem.getPaddingBottom())));
    }

    // ------------------------------------------------------------------ visual
    private int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }

    private TextView texto(String t, float sp, int cor) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(cor);
        return v;
    }

    private GradientDrawable fundo(int cor, float raio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(cor);
        g.setCornerRadius(dp(raio));
        return g;
    }

    private Button botao(String t, boolean principal) {
        Button b = new Button(this);
        b.setText(t);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(principal ? FUNDO : CIAN);
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(24));
        if (principal) g.setColor(CIAN); else { g.setColor(Color.TRANSPARENT); g.setStroke(dp(1), CIAN); }
        b.setBackground(g);
        b.setPadding(dp(16), dp(4), dp(16), dp(4));
        b.setGravity(Gravity.CENTER);
        return b;
    }
}
