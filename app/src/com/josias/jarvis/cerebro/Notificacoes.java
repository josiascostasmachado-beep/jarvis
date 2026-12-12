package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.util.List;

/** Ponte para o NotificationListenerService (ver ../JarvisNotificacoes.java). */
public final class Notificacoes {
    private Notificacoes() { }

    public interface Fonte { List<JSONObject> atuais(); }

    private static volatile Fonte fonte;

    public static void definir(Fonte f) { fonte = f; }

    /** Itens das notificações na barra agora, no formato da caixa ({fonte, app, conversa, remetente, texto, quando...}).
     *  Sem o acesso liberado, falha com uma mensagem clara. */
    public static List<JSONObject> atuais() {
        Fonte f = fonte;
        if (f == null) throw new IllegalStateException("acesso a notificações não liberado para o Jarvis");
        return f.atuais();
    }
}
