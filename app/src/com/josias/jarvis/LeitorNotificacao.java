package com.josias.jarvis;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;

import com.josias.jarvis.cerebro.Caixa;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** Transforma uma notificação em itens para a caixa do Jarvis (ver cerebro/Caixa.java): uma mensagem por item
 *  no WhatsApp e em outros apps de conversa (MessagingStyle), um e-mail por item no Gmail/Outlook e um item
 *  simples para o resto. Não guarda nada: só lê os campos da notificação. */
final class LeitorNotificacao {
    private LeitorNotificacao() { }

    /** "Família (5 mensagens)", "Família (5 messages)": a contagem não faz parte do nome da conversa. */
    private static final Pattern CONTAGEM = Pattern.compile("\\s*[(\\[]\\d+ (?:mensage\\w*|messages?|novas?|new)[)\\]]\\s*$", Pattern.CASE_INSENSITIVE);
    /** Avisos do próprio WhatsApp que não são mensagens de ninguém. */
    private static final Pattern RUIDO_WHATSAPP = Pattern.compile(
            "verificando (?:novas )?mensagens|checking for new messages|\\d+ mensage\\w* de \\d+ conversas|\\d+ messages from \\d+ chats|"
            + "fazendo (?:o )?backup|backup em andamento|backing up|whatsapp web (?:est[aá] )?(?:ativo|currently active)", Pattern.CASE_INSENSITIVE);

    /** Itens da notificação. Lista vazia quando ela não interessa (fixa, de progresso, resumo de grupo, do próprio Jarvis). */
    static List<JSONObject> extrair(String pacote, String chave, long postada, int flags, String categoria,
                                    Bundle extras, String nomeDoApp, String meuPacote) {
        List<JSONObject> out = new ArrayList<>();
        if (pacote == null || extras == null || pacote.equals(meuPacote)) return out;
        if ((flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE | Notification.FLAG_GROUP_SUMMARY)) != 0) return out;
        if (Notification.CATEGORY_PROGRESS.equals(categoria) || Notification.CATEGORY_TRANSPORT.equals(categoria)
                || Notification.CATEGORY_SERVICE.equals(categoria)) return out;
        String fonte = Caixa.fonteDoPacote(pacote);
        String titulo = texto(extras.getCharSequence(Notification.EXTRA_TITLE));
        String conteudo = texto(extras.getCharSequence(Notification.EXTRA_TEXT));
        try {
            Parcelable[] mensagens = extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (mensagens != null && mensagens.length > 0) {
                String conversa = texto(extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE));
                boolean grupo = extras.getBoolean("android.isGroupConversation", !conversa.isEmpty());
                if (conversa.isEmpty()) conversa = titulo;
                conversa = CONTAGEM.matcher(conversa).replaceAll("").trim();
                for (Parcelable p : mensagens) {
                    if (!(p instanceof Bundle)) continue;
                    Bundle m = (Bundle) p;
                    String t = texto(m.getCharSequence("text"));
                    if (t.isEmpty()) continue;
                    String remetente = remetente(m);
                    long quando = m.getLong("time", postada);
                    out.add(item(fonte, pacote, nomeDoApp, chave, conversa, grupo, remetente.isEmpty() ? Caixa.VOCE : remetente, t, quando));
                }
                return out;
            }
            if (fonte.equals("email")) {
                CharSequence[] linhas = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
                String conta = texto(extras.getCharSequence(Notification.EXTRA_SUB_TEXT));
                if (linhas != null && linhas.length > 0) {  // caixa com vários e-mails: uma linha por e-mail ("Remetente  Assunto")
                    for (CharSequence l : linhas) {
                        String t = texto(l);
                        if (!t.isEmpty()) out.add(item(fonte, pacote, nomeDoApp, chave, conta.isEmpty() ? "caixa de entrada" : conta, false, "", t, postada));
                    }
                    return out;
                }
                String corpo = texto(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
                if (titulo.isEmpty() && conteudo.isEmpty()) return out;
                JSONObject e = item(fonte, pacote, nomeDoApp, chave, conta.isEmpty() ? "caixa de entrada" : conta, false, titulo,
                        corpo.isEmpty() ? conteudo : corpo, postada);
                e.put("assunto", conteudo);
                out.add(e);
                return out;
            }
            String grande = texto(extras.getCharSequence(Notification.EXTRA_BIG_TEXT));
            String t = grande.isEmpty() ? conteudo : grande;
            if (titulo.isEmpty() && t.isEmpty()) return out;
            if (fonte.equals("whatsapp") && RUIDO_WHATSAPP.matcher(titulo + " " + t).find()) return out;
            out.add(item(fonte, pacote, nomeDoApp, chave, titulo.isEmpty() ? nomeDoApp : CONTAGEM.matcher(titulo).replaceAll("").trim(),
                    false, "", t, postada));
        } catch (JSONException | RuntimeException e) {
            android.util.Log.w("LeitorNotificacao", pacote + ": " + e);
        }
        return out;
    }

    private static String remetente(Bundle m) {
        String s = texto(m.getCharSequence("sender"));
        if (!s.isEmpty()) return s;
        // android.app.Person só existe a partir do Android 9: lê por reflexão para não quebrar nos anteriores
        Object p = m.getParcelable("sender_person");
        if (p == null) return "";
        try { return texto((CharSequence) p.getClass().getMethod("getName").invoke(p)); }
        catch (Exception e) { return ""; }
    }

    private static JSONObject item(String fonte, String pacote, String nomeDoApp, String chave, String conversa, boolean grupo,
                                   String remetente, String texto, long quando) throws JSONException {
        return new JSONObject().put("fonte", fonte).put("app", pacote).put("app_nome", nomeDoApp).put("key", chave)
                .put("conversa", conversa).put("grupo", grupo).put("remetente", remetente)
                .put("texto", texto).put("quando", quando);
    }

    static String texto(CharSequence c) { return c == null ? "" : c.toString().trim(); }
}
