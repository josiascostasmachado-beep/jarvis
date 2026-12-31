package com.josias.jarvis;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.josias.jarvis.cerebro.Controle;
import com.josias.jarvis.cerebro.Texto;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Serviço de acessibilidade: os olhos e as mãos do Jarvis na tela (lê a árvore de views, toca, desliza, volta).
 *  Substitui o Shizuku (uiautomator dump / input tap / input swipe / dumpsys window). */
public class JarvisAcessibilidade extends AccessibilityService {
    static final String TAG = "JarvisAcess";

    /** O serviço conectado (null se a acessibilidade do Jarvis está desligada). */
    static volatile JarvisAcessibilidade instancia;

    private volatile String focoPacote = "", focoClasse = "";

    @Override protected void onServiceConnected() {
        super.onServiceConnected();
        instancia = this;
        ajustarEventos();
        Log.i(TAG, "acessibilidade conectada");
    }

    /** Só a troca de janela (foco do app) vale o tempo todo; mudança de conteúdo e rolagem de TODOS os apps só são pedidas
     *  ao Android com as ordens do Claude ligadas (senão o processo acordava a cada pixel mexido em qualquer app). */
    static final int EVENTOS_BASE = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED;
    static final int EVENTOS_ORDENS = EVENTOS_BASE | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED | AccessibilityEvent.TYPE_VIEW_SCROLLED;

    static int eventosPara(boolean ordensLigadas) { return ordensLigadas ? EVENTOS_ORDENS : EVENTOS_BASE; }

    /** Enquanto o agente ou um padrão trabalha: todos os eventos e os ids das views. O Chromium (Chrome, Brave) só monta o
     *  conteúdo das páginas para um serviço assim; com o modo leve a tela do Brave vinha só com a barra (caso de 27/12). */
    private static volatile boolean web;

    static void modoWeb(boolean sim) {
        web = sim;
        JarvisAcessibilidade a = instancia;
        if (a != null) a.mao.post(a::ajustarEventos);
    }

    /** Chamada ao conectar e quando o Jorge liga ou desliga as ordens do Claude. */
    static void ordensMudaram() {
        JarvisAcessibilidade a = instancia;
        if (a != null) a.ajustarEventos();
    }

    private void ajustarEventos() {
        try {
            android.accessibilityservice.AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            int quer = web ? AccessibilityEvent.TYPES_ALL_MASK : eventosPara(com.josias.jarvis.cerebro.OrdensClaude.ligado());
            int flags = web ? info.flags | android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    : info.flags & ~android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS;
            if (info.eventTypes == quer && info.flags == flags) return;
            info.eventTypes = quer;
            info.flags = flags;
            setServiceInfo(info);
        } catch (RuntimeException e) { Log.w(TAG, "ajustar eventos: " + e); }
    }

    @Override public boolean onUnbind(Intent intent) {
        if (instancia == this) instancia = null;
        mao.removeCallbacksAndMessages(null);
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        if (instancia == this) instancia = null;
        mao.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onInterrupt() { }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        if (e == null) return;
        ordensNaTela(e);
        if (e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName(), cls = e.getClassName();
        if (pkg == null || pkg.toString().equals(getPackageName())) return;  // a bolha do próprio Jarvis não conta
        String c = cls == null ? "" : cls.toString();
        // janelas de popup/teclado/menu não são o "foco" do app: guarda só a classe de atividade/diálogo de verdade
        if (!c.startsWith("android.") && !c.startsWith("androidx.")) { focoPacote = pkg.toString(); focoClasse = c; }
        else if (!pkg.toString().equals(focoPacote)) { focoPacote = pkg.toString(); focoClasse = ""; }
    }

    // ------------------------------------------------------------------ ordens do Claude lidas na tela (cerebro/OrdensClaude.java)
    private final android.os.Handler mao = new android.os.Handler(android.os.Looper.getMainLooper());
    private volatile long ultimaRolagem = 0;
    private static final int MAX_NOS = 800;
    private boolean claudeNaFrente = false;

    /** Com o chat do Claude aberto a notificação da ordem não vem: a cada mudança na tela do app do Claude (só dele),
     *  confere a tela um pouco depois. Sair do app zera o que já foi visto. Nada roda com as ordens desligadas. */
    private void ordensNaTela(AccessibilityEvent e) {
        CharSequence p = e.getPackageName();
        String pkg = p == null ? "" : p.toString();
        boolean claude = com.josias.jarvis.cerebro.OrdensClaude.doClaude(pkg);
        if (e.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !claude && claudeNaFrente
                && !pkg.equals(getPackageName()) && !pkg.equals("com.android.systemui") && !claudeAtivo()) {
            claudeNaFrente = false;
            mao.removeCallbacks(conferirTela);
            com.josias.jarvis.cerebro.OrdensClaude.conferirTela(pkg, java.util.Collections.emptyList(), false, System.currentTimeMillis());
            return;
        }
        if (!claude || !com.josias.jarvis.cerebro.OrdensClaude.ligado()) return;
        claudeNaFrente = true;
        if (e.getEventType() == AccessibilityEvent.TYPE_VIEW_SCROLLED) ultimaRolagem = System.currentTimeMillis();
        mao.removeCallbacks(conferirTela);
        mao.postDelayed(conferirTela, 700);
    }

    /** A janela ativa ainda é do Claude (o teclado abrindo, por exemplo, não é sair do app)? */
    private boolean claudeAtivo() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        return r != null && r.getPackageName() != null && com.josias.jarvis.cerebro.OrdensClaude.doClaude(r.getPackageName().toString());
    }

    private final Runnable conferirTela = new Runnable() {
        public void run() {
            try {
                AccessibilityNodeInfo r = getRootInActiveWindow();
                String pkg = r == null || r.getPackageName() == null ? "" : r.getPackageName().toString();
                if (!com.josias.jarvis.cerebro.OrdensClaude.doClaude(pkg)) return;
                List<Object[]> achados = new ArrayList<>();  // {texto, topo}
                textosDoChat(r, achados, 0, new int[]{0});
                achados.sort((a, b) -> Integer.compare((Integer) a[1], (Integer) b[1]));
                List<String> textos = new ArrayList<>();
                for (Object[] a : achados) textos.add((String) a[0]);
                long agora = System.currentTimeMillis();
                com.josias.jarvis.cerebro.OrdensClaude.Resultado res =
                        com.josias.jarvis.cerebro.OrdensClaude.conferirTela(pkg, textos, agora - ultimaRolagem < 1500, agora);
                if (com.josias.jarvis.cerebro.OrdensClaude.telaEsperando()) mao.postDelayed(this, 1000);
                if (res == null) return;
                JarvisService j = JarvisService.instancia;
                if (res.situacao == com.josias.jarvis.cerebro.OrdensClaude.Situacao.ORDEM) {
                    if (j != null) j.cumprirOrdemClaude(res.ordem, pkg, null);
                    else com.josias.jarvis.cerebro.OrdensClaude.registrar(res.ordem + " → não cumpri: o Jarvis estava desligado", agora);
                } else if (j != null) {
                    j.anotarDiag("ordem do Claude na tela " + com.josias.jarvis.cerebro.OrdensClaude.explicar(res.situacao));
                }
            } catch (RuntimeException ex) { Log.w(TAG, "ordens na tela: " + ex); }
        }
    };

    /** Os textos visíveis do chat (sem campos de digitar nem de senha), com a altura de cada um. */
    private void textosDoChat(AccessibilityNodeInfo n, List<Object[]> out, int prof, int[] visitados) {
        if (n == null || prof > 60 || ++visitados[0] > MAX_NOS) return;  // cada getChild é uma chamada Binder: tem teto
        if (n.isVisibleToUser() && !n.isEditable() && !n.isPassword() && n.getText() != null) {
            String t = n.getText().toString().trim();
            if (!t.isEmpty()) {
                Rect b = new Rect();
                n.getBoundsInScreen(b);
                out.add(new Object[]{t, b.top});
            }
        }
        for (int i = 0; i < n.getChildCount() && visitados[0] <= MAX_NOS; i++) textosDoChat(n.getChild(i), out, prof + 1, visitados);
    }

    // ------------------------------------------------------------------ leitura
    private AccessibilityNodeInfo raiz() {
        for (int i = 0; i < 4; i++) {
            AccessibilityNodeInfo r = getRootInActiveWindow();
            if (r != null) return r;
            try { Thread.sleep(150); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return null; }
        }
        return null;
    }

    /** Pacote do app na frente ("" se não sabe). */
    String pacoteEmFrente() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r != null && r.getPackageName() != null && !r.getPackageName().toString().equals(getPackageName())) return r.getPackageName().toString();
        return focoPacote;
    }

    String foco() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        String pkg = r != null && r.getPackageName() != null ? r.getPackageName().toString() : "";
        if (pkg.isEmpty()) return focoPacote.isEmpty() ? "" : focoPacote + "/" + focoClasse;
        if (pkg.equals(focoPacote)) return pkg + "/" + focoClasse;
        return pkg + "/";
    }

    List<Controle.Elemento> lerTela() {
        AccessibilityNodeInfo r = raiz();
        if (r == null) throw new RuntimeException("sem janela ativa para ler");
        List<Controle.Elemento> out = new ArrayList<>();
        coletar(r, out, 0);
        return out;
    }

    private void coletar(AccessibilityNodeInfo n, List<Controle.Elemento> out, int prof) {
        if (n == null || prof > 60) return;
        if (n.isVisibleToUser() && !n.isPassword()) {  // nunca devolve o que está num campo de senha
            CharSequence t = n.getText(), d = n.getContentDescription();
            String texto = t != null ? t.toString().trim() : "";
            String origem = "text";
            if (texto.isEmpty()) { texto = d != null ? d.toString().trim() : ""; origem = "content-desc"; }
            if (!texto.isEmpty()) {
                Rect b = new Rect();
                n.getBoundsInScreen(b);
                if (b.right > b.left && b.bottom > b.top) out.add(new Controle.Elemento(texto, (b.left + b.right) / 2, (b.top + b.bottom) / 2, origem));
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) coletar(n.getChild(i), out, prof + 1);
    }

    /** Árvore para o agente de tela: texto, tipo (botão, campo, interruptor, texto) e onde tocar. Sem janela ativa (o
     *  Android às vezes devolve null) ou com ela sem nada, tenta as outras janelas de app na tela, a maior primeiro. */
    List<Controle.No> lerNos() {
        AccessibilityNodeInfo r = raiz();
        List<Controle.No> out = new ArrayList<>();
        if (r != null) coletarNos(r, out, 0, 0);
        if (!out.isEmpty()) return out;
        for (AccessibilityNodeInfo w : janelasDeApp()) {
            if (r != null && w.equals(r)) continue;
            coletarNos(w, out, 0, 0);
            if (!out.isEmpty()) return out;
        }
        if (r == null && out.isEmpty()) throw new RuntimeException("sem janela ativa para ler");
        return out;
    }

    /** As raízes das janelas de app na tela (não teclado nem sobreposições), a focada primeiro, depois da maior para a menor. */
    private List<AccessibilityNodeInfo> janelasDeApp() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        try {
            List<android.view.accessibility.AccessibilityWindowInfo> ws = new ArrayList<>(getWindows());
            ws.removeIf(w -> w.getType() != android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION);
            ws.sort((a, b) -> {
                if (a.isFocused() != b.isFocused()) return a.isFocused() ? -1 : 1;
                Rect ra = new Rect(), rb = new Rect();
                a.getBoundsInScreen(ra); b.getBoundsInScreen(rb);
                return Long.compare((long) rb.width() * rb.height(), (long) ra.width() * ra.height());
            });
            for (android.view.accessibility.AccessibilityWindowInfo w : ws) {
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null) out.add(r);
            }
        } catch (RuntimeException e) { Log.w(TAG, "janelas de app: " + e); }
        return out;
    }

    /** "com.whatsapp:id/menuitem_search" -> "menuitem search"; vazio se não tem id. */
    static String idLegivel(String id) {
        if (id == null) return "";
        int i = id.lastIndexOf('/');
        String s = (i >= 0 ? id.substring(i + 1) : id).replace('_', ' ').replaceAll("([a-z])([A-Z])", "$1 $2").trim();
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    /** {@code clicRestante}: quantos níveis abaixo de um nó clicável ainda contam como "botão" (o texto dentro de uma linha clicável). */
    private void coletarNos(AccessibilityNodeInfo n, List<Controle.No> out, int prof, int clicRestante) {
        if (n == null || prof > 60) return;
        int clic = n.isClickable() ? 3 : Math.max(0, clicRestante - 1);
        if (n.isVisibleToUser()) {
            CharSequence t = n.getText(), d = n.getContentDescription();
            String texto = t != null ? t.toString().trim() : "";
            if (texto.isEmpty() && d != null) texto = d.toString().trim();
            boolean editavel = n.isEditable(), vazio = false;
            if (editavel) {
                vazio = texto.isEmpty() || n.isShowingHintText();
                if (vazio) { CharSequence h = n.getHintText(); texto = h != null ? h.toString().trim() : texto; }
            } else if (texto.isEmpty()) {
                // sem texto nem descrição: a dica, a legenda de toque longo ou, num botão, o id que o app deu a ele
                CharSequence h = n.getHintText();
                if (h != null) texto = h.toString().trim();
                if (texto.isEmpty() && android.os.Build.VERSION.SDK_INT >= 28 && n.getTooltipText() != null) texto = n.getTooltipText().toString().trim();
                CharSequence cls = n.getClassName();
                boolean folha = n.getChildCount() == 0 || (cls != null && cls.toString().contains("Image"));
                if (texto.isEmpty() && n.isClickable() && folha && !n.isPassword()) {
                    String id = idLegivel(n.getViewIdResourceName());
                    if (!id.isEmpty()) texto = "ícone sem nome (" + id + ")";
                }
            }
            boolean senha = n.isPassword();
            if (senha) texto = "";  // nunca devolve o que está num campo de senha
            if (!texto.isEmpty() || editavel) {
                Rect b = new Rect();
                n.getBoundsInScreen(b);
                if (b.right > b.left && b.bottom > b.top) {
                    String tipo = editavel ? "campo" : n.isCheckable() ? "interruptor" : clic > 0 ? "botao" : "texto";
                    out.add(new Controle.No(tipo, texto, (b.left + b.right) / 2, (b.top + b.bottom) / 2, vazio, n.isChecked(), senha));
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) coletarNos(n.getChild(i), out, prof + 1, clic);
    }

    /** "Enter"/buscar do teclado no campo em foco (Android 11+). */
    boolean enter() {
        if (android.os.Build.VERSION.SDK_INT < 30) return false;
        AccessibilityNodeInfo r = raiz();
        if (r == null) return false;
        AccessibilityNodeInfo campo = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return campo != null && campo.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
    }

    // ------------------------------------------------------------------ gestos
    private boolean gesto(Path p, long ms) {
        CountDownLatch l = new CountDownLatch(1);
        boolean[] ok = {false};
        GestureDescription g = new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, Math.max(1, ms))).build();
        boolean enviou = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { ok[0] = true; l.countDown(); }
            @Override public void onCancelled(GestureDescription d) { l.countDown(); }
        }, null);
        if (!enviou) return false;
        try { l.await(ms + 2000, TimeUnit.MILLISECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        return ok[0];
    }

    boolean tocar(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        return gesto(p, 60);
    }

    /** Toque longo: o dedo parado no ponto por 700 ms. */
    boolean segurar(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        return gesto(p, 700);
    }

    boolean deslizar(int x1, int y1, int x2, int y2, int ms) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return gesto(p, ms);
    }

    // ------------------------------------------------------------------ texto, interruptores
    boolean digitar(String texto) { return escreverCampo(texto, false); }

    /** Escreve no campo em foco (ou no primeiro editável): acrescenta, ou troca tudo com {@code substituir}. Campo de senha: só
     *  num pedido dele (o agente só digita senha que ele mesmo falou); o Entrar depois fica no cartão. */
    boolean escreverCampo(String texto, boolean substituir) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return false;
        AccessibilityNodeInfo campo = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (campo == null || !campo.isEditable()) campo = primeiroEditavel(r, 0);
        if (campo == null) return false;
        if (campo.isPassword() && !com.josias.jarvis.cerebro.Confirmacao.podeDigitarSenha()) return false;
        CharSequence atual = campo.getText();
        String novo = (!substituir && atual != null && !campo.isShowingHintText() ? atual.toString() : "") + texto;
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, novo);
        return campo.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
    }

    // ------------------------------------------------------------------ resposta no chat do Claude (ordens do Claude)
    private static final java.util.regex.Pattern ENVIAR = java.util.regex.Pattern.compile(
            "^(send|send message|enviar|enviar mensagem|mandar|mandar mensagem)$|(^|[/_:])(send|enviar)([_ ]?(button|botao|message|mensagem))?$",
            java.util.regex.Pattern.CASE_INSENSITIVE);

    /** Escreve {@code texto} no campo de mensagem do app {@code pacote} (que tem que estar na frente) e toca em enviar.
     *  null se enviou; senão o motivo. Não mexe se o campo já tiver um rascunho (do Jorge) nem em campo de senha.
     *  {@code semToque}: só ações nos nós do app (com um cartão de confirmação na tela, um toque poderia cair nele). */
    String responderNoChat(String pacote, String texto, boolean semToque) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return "sem janela ativa";
        if (r.getPackageName() == null || !pacote.equals(r.getPackageName().toString())) return "o app do Claude não está na frente";
        AccessibilityNodeInfo campo = r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        if (campo == null || !campo.isEditable()) campo = primeiroEditavel(r, 0);
        if (campo == null) return "não achei o campo de mensagem";
        if (campo.isPassword()) return "o campo é de senha";
        CharSequence atual = campo.getText();
        if (atual != null && atual.toString().trim().length() > 0 && !campo.isShowingHintText()) return "tinha um rascunho no campo; não mexi";
        campo.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texto);
        if (!campo.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return "não consegui escrever no campo";
        try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        r = raiz();
        if (r == null) return "a tela sumiu antes de enviar";
        android.graphics.Rect onde = new android.graphics.Rect();
        campo.refresh();
        campo.getBoundsInScreen(onde);
        AccessibilityNodeInfo botao = acharEnviar(r, onde, 0, new AccessibilityNodeInfo[1], new int[]{Integer.MAX_VALUE});
        if (botao == null) return "escrevi, mas não achei o botão de enviar";
        AccessibilityNodeInfo clicavel = botao;
        for (int i = 0; i < 4 && clicavel != null && !clicavel.isClickable(); i++) clicavel = clicavel.getParent();
        boolean ok = clicavel != null && clicavel.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        if (!ok && !semToque) {
            android.graphics.Rect b = new android.graphics.Rect();
            botao.getBoundsInScreen(b);
            ok = tocar(b.centerX(), b.centerY());
        }
        if (!ok) return "escrevi, mas o toque em enviar falhou";
        for (int i = 0; i < 8; i++) {  // enviada: o campo volta vazio
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
            campo.refresh();
            CharSequence t = campo.getText();
            if (t == null || t.length() == 0 || campo.isShowingHintText() || !t.toString().contains(texto.substring(0, Math.min(20, texto.length())))) return null;
        }
        return "toquei em enviar, mas o texto continuou no campo";
    }

    /** O botão de enviar mais perto do campo (pelo nome, pela descrição ou pelo id). */
    private AccessibilityNodeInfo acharEnviar(AccessibilityNodeInfo n, android.graphics.Rect campo, int prof, AccessibilityNodeInfo[] melhor, int[] dist) {
        if (n == null || prof > 60) return melhor[0];
        if (n.isVisibleToUser() && n.isEnabled()) {
            String[] nomes = {n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim(),
                    n.getText() == null || n.isEditable() ? "" : n.getText().toString().trim(),
                    n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName()};
            for (String nome : nomes) {
                if (nome.isEmpty() || !ENVIAR.matcher(chave(nome)).find()) continue;
                android.graphics.Rect b = new android.graphics.Rect();
                n.getBoundsInScreen(b);
                int d = Math.abs(b.centerY() - campo.centerY()) + Math.abs(b.centerX() - campo.right) / 4;
                if (d < dist[0]) { dist[0] = d; melhor[0] = n; }
                break;
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) acharEnviar(n.getChild(i), campo, prof + 1, melhor, dist);
        return melhor[0];
    }

    /** Trava a tela de novo (Android 9+), depois de cumprir uma ordem com o celular desbloqueado por ela. */
    boolean travarTela() { return android.os.Build.VERSION.SDK_INT >= 28 && performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN); }

    private AccessibilityNodeInfo primeiroEditavel(AccessibilityNodeInfo n, int prof) {
        if (n == null || prof > 60) return null;
        if (n.isEditable()) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo a = primeiroEditavel(n.getChild(i), prof + 1);
            if (a != null) return a;
        }
        return null;
    }

    private static String textoDe(AccessibilityNodeInfo n, int prof) {
        if (n == null || prof > 4) return "";
        StringBuilder sb = new StringBuilder();
        if (n.getText() != null) sb.append(n.getText()).append(' ');
        if (n.getContentDescription() != null) sb.append(n.getContentDescription()).append(' ');
        for (int i = 0; i < n.getChildCount(); i++) sb.append(textoDe(n.getChild(i), prof + 1));
        return sb.toString();
    }

    private static String chave(String s) { return Texto.semAcento(s).replace("-", "").replace("‑", ""); }

    int alternarSwitch(String contem, boolean ligar) {
        AccessibilityNodeInfo r = raiz();
        if (r == null) return -1;
        return alternar(r, chave(contem), ligar, 0);
    }

    private int alternar(AccessibilityNodeInfo n, String contem, boolean ligar, int prof) {
        if (n == null || prof > 60) return -1;
        if (n.isCheckable()) {
            AccessibilityNodeInfo pai = n.getParent();
            String nome = chave(textoDe(n, 3) + " " + textoDe(pai, 0) + " " + (pai != null ? textoDe(pai, 1) : ""));
            if (nome.contains(contem)) {
                if (n.isChecked() == ligar) return 0;
                AccessibilityNodeInfo alvo = n;
                for (int i = 0; i < 4 && alvo != null && !alvo.isClickable(); i++) alvo = alvo.getParent();
                return (alvo != null && alvo.performAction(AccessibilityNodeInfo.ACTION_CLICK)) ? 1 : -1;
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            int x = alternar(n.getChild(i), contem, ligar, prof + 1);
            if (x >= 0) return x;
        }
        return -1;
    }

    // ------------------------------------------------------------------ apps e telas do sistema
    boolean abrir(String pacote) {
        try {
            Intent it = getPackageManager().getLaunchIntentForPackage(pacote);
            if (it == null) return false;
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
            startActivity(it);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "abrir " + pacote + ": " + e);
            return false;
        }
    }

    /** Abre um link https; com {@code pacote}, nesse navegador (senão o Android escolhe). */
    boolean abrirUrl(String url, String pacote) {
        try {
            startActivity(JarvisService.intentUrl(url, pacote));
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "abrir url no " + pacote + ": " + e);
            return false;
        }
    }

    boolean abrirPainelWifi() {
        try {
            Intent it = new Intent(Settings.Panel.ACTION_WIFI).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(it);
            return true;
        } catch (RuntimeException e) {
            Log.w(TAG, "painel wifi: " + e);
            return false;
        }
    }

    boolean global(int acao) { return performGlobalAction(acao); }

    // ------------------------------------------------------------------ aba de configurações rápidas
    /** Último recurso dos ajustes rápidos ({@link com.josias.jarvis.cerebro.Ajustes}): abre a aba que desce no canto superior
     *  direito (no HyperOS, a central de controle), acha o botão por um dos nomes, toca se precisar e fecha a aba.
     *  -1 não achou, 0 já estava assim, 1 tocou. */
    int blocoRapido(String[] nomes, boolean ligar) {
        String[] chaves = new String[nomes.length];
        for (int i = 0; i < nomes.length; i++) chaves[i] = chave(nomes[i]).trim();
        boolean abriu = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
        if (!abriu && JarvisService.instancia != null)  // reserva: o shell abre a aba
            abriu = com.josias.jarvis.adb.DepuracaoSemFio.shell(JarvisService.instancia, "cmd statusbar expand-settings", 4000) != null;
        if (!abriu) return -1;
        try {
            for (int t = 0; t < 4; t++) {
                try { Thread.sleep(t == 0 ? 800 : 500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return -1; }
                AccessibilityNodeInfo b = acharBloco(chaves);
                if (b == null) { if (t >= 1) rolarAba(); continue; }
                Boolean estado = estadoBloco(b);
                if (estado != null && estado == ligar) return 0;
                AccessibilityNodeInfo alvo = b;
                for (int i = 0; i < 4 && alvo != null && !alvo.isClickable(); i++) alvo = alvo.getParent();
                boolean ok = alvo != null && alvo.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (!ok) {  // sem clique pela árvore: toca no meio do botão
                    Rect r = new Rect(); b.getBoundsInScreen(r);
                    ok = !r.isEmpty() && tocar(r.centerX(), r.centerY());
                }
                try { Thread.sleep(600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                return ok ? 1 : -1;
            }
            return -1;
        } finally {
            if (android.os.Build.VERSION.SDK_INT >= 31) performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE);
            else performGlobalAction(GLOBAL_ACTION_BACK);
        }
    }

    private List<AccessibilityNodeInfo> raizesDoSistema() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && (r.getPackageName() == null || !r.getPackageName().toString().equals(getPackageName()))) out.add(r);
            }
        } catch (RuntimeException e) { Log.w(TAG, "janelas: " + e); }
        return out;
    }

    /** O botão cujo nome (texto ou descrição) é um dos nomes; o nome exato antes do que só começa igual ("Bluetooth, ligado"). */
    private AccessibilityNodeInfo acharBloco(String[] chaves) {
        AccessibilityNodeInfo[] melhor = new AccessibilityNodeInfo[2];
        for (AccessibilityNodeInfo r : raizesDoSistema()) procurarBloco(r, chaves, melhor, 0);
        return melhor[0] != null ? melhor[0] : melhor[1];
    }

    private static String rotulo(AccessibilityNodeInfo n) {
        CharSequence t = n.getText(), d = n.getContentDescription();
        String s = (t != null ? t : d != null ? d : "").toString();
        return chave(s).replaceAll("[,.;:]", " ").replaceAll("\\s+", " ").trim();
    }

    private void procurarBloco(AccessibilityNodeInfo n, String[] chaves, AccessibilityNodeInfo[] melhor, int prof) {
        if (n == null || prof > 40 || melhor[0] != null) return;
        if (n.isVisibleToUser()) {
            String r = rotulo(n);
            if (!r.isEmpty() && r.length() <= 50) {
                for (String c : chaves) {
                    if (r.equals(c)) { melhor[0] = n; return; }
                    if (melhor[1] == null && r.startsWith(c + " ")) melhor[1] = n;
                }
            }
        }
        for (int i = 0; i < n.getChildCount(); i++) procurarBloco(n.getChild(i), chaves, melhor, prof + 1);
    }

    /** Ligado, desligado ou null: pelo interruptor (checkable) ou pelas palavras do estado ("Desativado", "Ativado"). */
    private static Boolean estadoBloco(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo a = n;
        StringBuilder palavras = new StringBuilder();
        for (int i = 0; i < 4 && a != null; i++, a = a.getParent()) {
            if (a.isCheckable()) return a.isChecked();
            if (android.os.Build.VERSION.SDK_INT >= 30 && a.getStateDescription() != null) palavras.append(' ').append(a.getStateDescription());
            if (a.getContentDescription() != null) palavras.append(' ').append(a.getContentDescription());
            if (a.getText() != null) palavras.append(' ').append(a.getText());
        }
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = n.getChild(i);
            if (f == null) continue;
            if (f.isCheckable()) return f.isChecked();
            if (f.getText() != null) palavras.append(' ').append(f.getText());
        }
        String p = " " + chave(palavras.toString()).replaceAll("[,.;:]", " ") + " ";
        if (p.matches("(?s).*\\b(?:desativad[oa]|desligad[oa]|desativ\\w*|off|inativ[oa])\\b.*")) return false;
        if (p.matches("(?s).*\\b(?:ativad[oa]|ligad[oa]|ativ[oa]|on)\\b.*")) return true;
        return null;
    }

    /** Passa a aba para o lado ou para baixo (botões que ficam na segunda página). */
    private void rolarAba() {
        for (AccessibilityNodeInfo r : raizesDoSistema()) {
            AccessibilityNodeInfo s = rolavel(r, 0);
            if (s != null && s.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)) return;
        }
    }

    private static AccessibilityNodeInfo rolavel(AccessibilityNodeInfo n, int prof) {
        if (n == null || prof > 30) return null;
        if (n.isScrollable() && n.isVisibleToUser()) return n;
        for (int i = 0; i < n.getChildCount(); i++) { AccessibilityNodeInfo x = rolavel(n.getChild(i), prof + 1); if (x != null) return x; }
        return null;
    }

    // ------------------------------------------------------------------ teclado do bloqueio (desbloqueio por voz)
    /** Acha as teclas 0-9 do teclado do PIN do bloqueio em qualquer janela (a do bloqueio é do SystemUI). */
    private AccessibilityNodeInfo[] teclado(AccessibilityNodeInfo[] confirmar) {
        AccessibilityNodeInfo[] teclas = new AccessibilityNodeInfo[10];
        List<AccessibilityNodeInfo> raizes = new ArrayList<>();
        try {
            for (android.view.accessibility.AccessibilityWindowInfo w : getWindows()) {
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null) raizes.add(r);
            }
        } catch (RuntimeException e) { Log.w(TAG, "janelas: " + e); }
        AccessibilityNodeInfo ativa = getRootInActiveWindow();
        if (ativa != null) raizes.add(ativa);
        for (AccessibilityNodeInfo r : raizes) {
            if (r.getPackageName() != null && r.getPackageName().toString().equals(getPackageName())) continue;
            procurarTeclas(r, teclas, confirmar, 0);
            int achadas = 0;
            for (AccessibilityNodeInfo t : teclas) if (t != null) achadas++;
            if (achadas == 10) break;
        }
        return teclas;
    }

    private void procurarTeclas(AccessibilityNodeInfo n, AccessibilityNodeInfo[] teclas, AccessibilityNodeInfo[] confirmar, int prof) {
        if (n == null || prof > 40) return;
        if (n.isVisibleToUser()) {
            String rot = (n.getText() != null ? n.getText().toString() : "");
            if (rot.trim().isEmpty() && n.getContentDescription() != null) rot = n.getContentDescription().toString();
            int d = com.josias.jarvis.cerebro.Desbloqueio.teclaDigito(rot);
            if (d >= 0 && teclas[d] == null) teclas[d] = n;
            else if (confirmar[0] == null && com.josias.jarvis.cerebro.Desbloqueio.teclaConfirmar(rot + " " + n.getViewIdResourceName()))
                confirmar[0] = n;
        }
        for (int i = 0; i < n.getChildCount(); i++) procurarTeclas(n.getChild(i), teclas, confirmar, prof + 1);
    }

    private boolean apertar(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo alvo = n;
        for (int i = 0; i < 3 && alvo != null && !alvo.isClickable(); i++) alvo = alvo.getParent();
        if (alvo != null && alvo.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
        Rect b = new Rect();
        n.getBoundsInScreen(b);
        return b.width() > 0 && tocar(b.centerX(), b.centerY());
    }

    /**
     * Digita o PIN no teclado do bloqueio (que a DesbloqueioActivity pediu para aparecer). Espera o teclado até 4 s;
     * sem teclado, desliza para cima uma vez (alguns bloqueios só mostram o teclado assim). O PIN não vai para o log.
     * Devolve null se digitou tudo, ou o motivo.
     */
    String digitarPin(String pin, android.app.KeyguardManager km) {
        AccessibilityNodeInfo[] conf = new AccessibilityNodeInfo[1];
        AccessibilityNodeInfo[] teclas = null;
        boolean deslizou = false;
        for (int t = 0; t < 16; t++) {
            conf[0] = null;
            teclas = teclado(conf);
            boolean todas = true;
            for (char c : pin.toCharArray()) if (teclas[c - '0'] == null) todas = false;
            if (todas) break;
            teclas = null;
            if (t == 6 && !deslizou) {  // ~1,5 s sem teclado: desliza para cima no meio da tela
                int[] tam = tamanho();
                deslizar(tam[0] / 2, tam[1] * 4 / 5, tam[0] / 2, tam[1] / 5, 250);
                deslizou = true;
            }
            try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return "interrompido"; }
        }
        if (teclas == null) return "não achei o teclado do PIN na tela de bloqueio";
        for (char c : pin.toCharArray()) {
            if (!apertar(teclas[c - '0'])) return "uma tecla do PIN não respondeu";
            try { Thread.sleep(90); } catch (InterruptedException e) { Thread.currentThread().interrupt(); return "interrompido"; }
        }
        try { Thread.sleep(600); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (km != null && km.isKeyguardLocked() && conf[0] != null) apertar(conf[0]);  // bloqueios que não confirmam sozinhos
        Log.i(TAG, "PIN digitado (" + pin.length() + " dígitos)");
        return null;
    }

    int[] tamanho() {
        android.graphics.Rect b = ((WindowManager) getSystemService(WINDOW_SERVICE)).getMaximumWindowMetrics().getBounds();
        return new int[]{b.width(), b.height()};
    }
}
