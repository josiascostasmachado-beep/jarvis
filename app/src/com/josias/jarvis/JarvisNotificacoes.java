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
        Notificacoes.definir(this::atuais);
        Notificacoes.definirResposta(resposta);
        // o que chegou enquanto o leitor estava desligado e ainda está na barra
        List<JSONObject> pendentes = atuais();
        gravador.execute(() -> gravar(pendentes));
    }

    @Override public void onListenerDisconnected() {
        Notificacoes.definir(null);
        Notificacoes.definirResposta(null);
        super.onListenerDisconnected();
    }

    @Override public void onDestroy() {
        gravador.shutdown();
        super.onDestroy();
    }

    @Override public void onNotificationPosted(StatusBarNotification s) {
        if (s == null) return;
        List<JSONObject> itens = extrair(s);
        if (!itens.isEmpty()) gravador.execute(() -> gravar(itens));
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
