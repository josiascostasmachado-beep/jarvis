package com.josias.jarvis;

import android.app.Notification;
import android.content.pm.PackageManager;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import com.josias.jarvis.cerebro.Armazem;
import com.josias.jarvis.cerebro.Caixa;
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
        // o que chegou enquanto o leitor estava desligado e ainda está na barra
        List<JSONObject> pendentes = atuais();
        gravador.execute(() -> gravar(pendentes));
    }

    @Override public void onListenerDisconnected() {
        Notificacoes.definir(null);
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
            try { if (Caixa.registrar(i)) novos++; }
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
}
