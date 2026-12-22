package com.josias.jarvis;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.content.pm.PackageManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import com.josias.jarvis.cerebro.Armazem;
import com.josias.jarvis.cerebro.Avisos;
import com.josias.jarvis.cerebro.Caixa;
import com.josias.jarvis.cerebro.MidiaWhatsApp;
import com.josias.jarvis.cerebro.Notificacoes;
import com.josias.jarvis.cerebro.OrdensClaude;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Acesso às notificações: cada mensagem do WhatsApp, cada e-mail e cada aviso dos outros apps vai para a caixa do
 *  Jarvis assim que chega (ver cerebro/Caixa.java). De quebra, dá a permissão para ler a sessão de mídia ativa.
 *  Substitui o termux-notification-list do Termux:API. */
public class JarvisNotificacoes extends NotificationListenerService {
    /** Grava fora da thread principal, uma notificação por vez. */
    private final ExecutorService gravador = Executors.newSingleThreadExecutor(r -> new Thread(r, "jarvis-caixa"));
    private final Map<String, String> nomes = new ConcurrentHashMap<>();

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        Armazem.iniciar(this);
        prepararOrdens(this);
        Notificacoes.definir(this::atuais);
        Notificacoes.definirResposta(resposta);
        // o que chegou enquanto o leitor estava desligado e ainda está na barra
        List<JSONObject> pendentes = atuais();
        executar(() -> gravar(pendentes));
    }

    @Override public void onListenerDisconnected() {
        Notificacoes.definir(null);
        Notificacoes.definirResposta(null);
        super.onListenerDisconnected();
        // o HyperOS derruba o leitor com frequência: pede ao Android para reconectar (vale se o acesso ainda está ligado)
        try { requestRebind(new android.content.ComponentName(this, JarvisNotificacoes.class)); }
        catch (RuntimeException e) { Log.w("JarvisNotif", "religar o leitor: " + e); }
    }

    @Override public void onDestroy() {
        Notificacoes.definir(null);
        Notificacoes.definirResposta(null);
        gravador.shutdown();
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification s) {
        if (s == null) return;
        try { ordemDoClaude(s); } catch (RuntimeException e) { Log.w("JarvisNotif", "ordem do Claude: " + e); }
        List<JSONObject> itens = extrair(s);
        if (!itens.isEmpty()) executar(() -> gravar(itens));
    }

    /** Agenda a gravação; depois do onDestroy o executor está fechado e um aviso atrasado não pode derrubar o app. */
    private void executar(Runnable r) {
        try { gravador.execute(r); } catch (java.util.concurrent.RejectedExecutionException e) { Log.w("JarvisNotif", "leitor já fechado, aviso descartado"); }
    }

    private static void gravar(List<JSONObject> itens) {
        int novos = 0;
        for (JSONObject i : itens) {
            try {
                if (Caixa.registrar(i)) {
                    novos++;
                    MidiaWhatsApp.chegou(i);  // áudio ou foto de conversa particular: já entende em segundo plano
                    Avisos.chegou(i);         // importante? avisa sozinho pela bolha e por voz
                }
            }
            catch (RuntimeException e) { Log.w("JarvisNotif", "gravar: " + e); }
        }
        if (novos > 0) Log.i("JarvisNotif", novos + " novas na caixa");
    }

    // ------------------------------------------------------------------ ordens do Claude (cerebro/OrdensClaude.java)
    /** Liga as ordens do Claude às preferências privadas "seguranca" (a marca e as chaves não são segredo). */
    static void prepararOrdens(android.content.Context ctx) {
        final android.content.SharedPreferences p = ctx.getSharedPreferences("seguranca", MODE_PRIVATE);
        OrdensClaude.usar(new com.josias.jarvis.cerebro.CodigoVoz.Guarda() {
            public String ler(String k) { return p.getString(k, null); }
            public void gravar(String k, String v) { if (v == null) p.edit().remove(k).commit(); else p.edit().putString(k, v).commit(); }
        });
    }

    /** Notificação de app do Claude que começa com a marca da Safira: ela cumpre (ver JarvisService.cumprirOrdemClaude).
     *  Sem a marca, ou de qualquer outro app, segue só para a caixa e os avisos, como sempre. */
    private void ordemDoClaude(StatusBarNotification s) {
        Notification n = s.getNotification();
        if (n == null || n.extras == null) return;
        String pacote = s.getPackageName();
        List<OrdensClaude.Trecho> trechos = trechos(n.extras, s.getPostTime());
        boolean marca = false;
        for (OrdensClaude.Trecho t : trechos) if (OrdensClaude.temMarca(t.texto)) { marca = true; break; }
        if (!marca) return;
        OrdensClaude.Resultado r = OrdensClaude.conferir(pacote, trechos, System.currentTimeMillis());
        JarvisService j = JarvisService.instancia;
        if (r.situacao == OrdensClaude.Situacao.ORDEM) {
            if (j != null) { j.cumprirOrdemClaude(r.ordem, pacote, n.contentIntent); return; }
            OrdensClaude.registrar(r.ordem + " → não cumpri: o Jarvis estava desligado", System.currentTimeMillis());
            return;
        }
        if (r.situacao == OrdensClaude.Situacao.PROPRIA || r.situacao == OrdensClaude.Situacao.REPETIDA) return;
        String linha = "ordem do Claude " + OrdensClaude.explicar(r.situacao)
                + (r.situacao == OrdensClaude.Situacao.OUTRO_APP ? " (" + pacote + ")" : "");
        Log.i("JarvisNotif", linha);
        if (j != null) j.anotarDiag(linha);
    }

    /** Os textos da notificação com a hora de cada um: as mensagens da conversa, o texto expandido (BIG_TEXT, que não
     *  vem cortado como o da prévia), o texto curto e as linhas da caixa. */
    static List<OrdensClaude.Trecho> trechos(Bundle extras, long postada) {
        List<OrdensClaude.Trecho> out = new ArrayList<>();
        try {
            android.os.Parcelable[] msgs = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (msgs != null) for (android.os.Parcelable p : msgs) {
                if (!(p instanceof Bundle)) continue;
                Bundle m = (Bundle) p;
                CharSequence t = m.getCharSequence("text");
                if (t != null) out.add(new OrdensClaude.Trecho(t.toString(), m.getLong("time", postada)));
            }
        } catch (RuntimeException e) { Log.w("JarvisNotif", "mensagens: " + e); }
        CharSequence big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT), txt = extras.getCharSequence(Notification.EXTRA_TEXT);
        if (big != null) out.add(new OrdensClaude.Trecho(big.toString(), postada));
        if (txt != null && (big == null || !big.toString().equals(txt.toString()))) out.add(new OrdensClaude.Trecho(txt.toString(), postada));
        CharSequence[] linhas = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (linhas != null) for (CharSequence l : linhas) if (l != null) out.add(new OrdensClaude.Trecho(l.toString(), postada));
        return out;
    }

    private List<JSONObject> extrair(StatusBarNotification s) {
        Notification n = s.getNotification();
        if (n == null) return new ArrayList<>();
        return LeitorNotificacao.extrair(s.getPackageName(), s.getKey(), s.getPostTime(), n.flags, n.category, n.extras,
                nomeDoApp(s.getPackageName()), getPackageName());
    }

    private String nomeDoApp(String pacote) {
        String nome = nomes.get(pacote);
        if (nome != null) return nome;
        try {
            PackageManager pm = getPackageManager();
            nome = pm.getApplicationLabel(pm.getApplicationInfo(pacote, 0)).toString();
        } catch (Exception e) { nome = pacote; }
        nomes.put(pacote, nome);
        return nome;
    }

    /** Itens das notificações que estão na barra agora (mesmo formato da caixa). */
    private List<JSONObject> atuais() {
        List<JSONObject> out = new ArrayList<>();
        StatusBarNotification[] ativas;
        try { ativas = getActiveNotifications(); } catch (RuntimeException e) { return out; }
        if (ativas == null) return out;
        for (StatusBarNotification s : ativas) out.addAll(extrair(s));
        return out;
    }

    // ------------------------------------------------------------------ responder pela notificação
    /** A notificação dessa conversa que está na barra agora, com a ação de responder. null se não houver. */
    private Object[] acharResposta(String pacote, String conversa) {
        StatusBarNotification[] ativas;
        try { ativas = getActiveNotifications(); } catch (RuntimeException e) { return null; }
        if (ativas == null) return null;
        StatusBarNotification melhor = null; Notification.Action acao = null;
        for (StatusBarNotification s : ativas) {
            if (!s.getPackageName().equals(pacote)) continue;
            boolean daConversa = false;
            for (JSONObject i : extrair(s)) if (conversa.equals(i.optString("conversa"))) { daConversa = true; break; }
            if (!daConversa) continue;
            Notification.Action a = acaoDeResponder(s.getNotification());
            if (a != null && (melhor == null || s.getPostTime() > melhor.getPostTime())) { melhor = s; acao = a; }
        }
        return melhor == null ? null : new Object[]{melhor, acao};
    }

    private static Notification.Action acaoDeResponder(Notification n) {
        if (n == null || n.actions == null) return null;
        Notification.Action reserva = null;
        for (Notification.Action a : n.actions) {
            RemoteInput[] ri = a.getRemoteInputs();
            if (ri == null || ri.length == 0 || a.actionIntent == null) continue;
            if (android.os.Build.VERSION.SDK_INT >= 28 && a.getSemanticAction() == Notification.Action.SEMANTIC_ACTION_REPLY) return a;
            String t = a.title == null ? "" : a.title.toString().toLowerCase();
            if (t.contains("respond") || t.contains("reply")) return a;
            if (reserva == null) reserva = a;
        }
        return reserva;
    }

    private final Notificacoes.Resposta resposta = new Notificacoes.Resposta() {
        @Override public boolean pode(String pacote, String conversa) { return acharResposta(pacote, conversa) != null; }

        @Override public String enviar(String pacote, String conversa, String texto) {
            Object[] r = acharResposta(pacote, conversa);
            if (r == null) return "A notificação de " + conversa + " saiu da barra; não mandei nada. Pede de novo.";
            Notification.Action a = (Notification.Action) r[1];
            Intent dados = new Intent();
            Bundle valores = new Bundle();
            for (RemoteInput ri : a.getRemoteInputs()) valores.putCharSequence(ri.getResultKey(), texto);
            RemoteInput.addResultsToIntent(a.getRemoteInputs(), dados, valores);
            try { a.actionIntent.send(JarvisNotificacoes.this, 0, dados); }
            catch (PendingIntent.CanceledException e) { return "O WhatsApp recusou a resposta pela notificação; não foi enviada."; }
            // o WhatsApp atualiza a notificação com a mensagem mandada: é a confirmação de que saiu
            for (int k = 0; k < 12; k++) {
                try { Thread.sleep(250); } catch (InterruptedException e) { Thread.currentThread().interrupt(); break; }
                if (apareceuEnviada(pacote, conversa, texto)) return "Pronto, mandei para " + conversa + " no WhatsApp.";
            }
            return "Mandei para " + conversa + " pela notificação, mas não consegui confirmar se saiu. Confere no WhatsApp.";
        }
    };

    private boolean apareceuEnviada(String pacote, String conversa, String texto) {
        StatusBarNotification[] ativas;
        try { ativas = getActiveNotifications(); } catch (RuntimeException e) { return false; }
        if (ativas == null) return false;
        for (StatusBarNotification s : ativas) {
            if (!s.getPackageName().equals(pacote)) continue;
            for (JSONObject i : extrair(s))
                if (conversa.equals(i.optString("conversa")) && Caixa.VOCE.equals(i.optString("remetente")) && texto.trim().equals(i.optString("texto")))
                    return true;
        }
        return false;
    }
}
