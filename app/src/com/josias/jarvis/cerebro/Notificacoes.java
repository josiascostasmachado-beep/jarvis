package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.util.List;

/** Ponte para o NotificationListenerService (ver ../JarvisNotificacoes.java). */
public final class Notificacoes {
    private Notificacoes() { }

    public interface Fonte { List<JSONObject> atuais(); }

    /** Responder pela própria notificação (o campo "Responder" do WhatsApp), sem abrir o app. */
    public interface Resposta {
        /** Tem notificação na barra dessa conversa com o campo de responder? */
        boolean pode(String pacote, String conversa);
        /** Manda o texto pela notificação. Devolve a frase para falar (deu certo ou o motivo). */
        String enviar(String pacote, String conversa, String texto);
    }

    private static volatile Fonte fonte;
    private static volatile Resposta resposta;

    public static void definir(Fonte f) { fonte = f; }

    public static void definirResposta(Resposta r) { resposta = r; }

    /** null sem o acesso às notificações liberado. */
    public static Resposta resposta() { return resposta; }

    /** Itens das notificações na barra agora, no formato da caixa ({fonte, app, conversa, remetente, texto, quando...}).
     *  Sem o acesso liberado, falha com uma mensagem clara. */
    public static List<JSONObject> atuais() {
        Fonte f = fonte;
        if (f == null) throw new IllegalStateException("acesso a notificações não liberado para o Jarvis");
        return f.atuais();
    }
}
