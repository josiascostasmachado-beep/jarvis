package com.josias.jarvis;

import android.app.Notification;
import android.os.Bundle;
import android.os.Parcelable;

import com.josias.jarvis.cerebro.Caixa;

import org.json.JSONObject;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** Teste fora do celular do leitor de notificações e da caixa (WhatsApp, e-mail, resumo por voz).
 *  Rodar: app/testes/teste_caixa.sh (precisa do android-all do Robolectric, que tem as classes do Android em Java). */
public class TesteCaixa {
    static int falhas = 0;

    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static Bundle msg(String texto, long quando, String remetente) {
        Bundle b = new Bundle();
        b.putCharSequence("text", texto);
        b.putLong("time", quando);
        if (remetente != null) b.putCharSequence("sender", remetente);
        return b;
    }

    static Bundle conversa(String titulo, String conv, boolean grupo, Bundle... ms) {
        Bundle e = new Bundle();
        e.putCharSequence(Notification.EXTRA_TITLE, titulo);
        if (conv != null) e.putCharSequence(Notification.EXTRA_CONVERSATION_TITLE, conv);
        e.putBoolean("android.isGroupConversation", grupo);
        e.putParcelableArray(Notification.EXTRA_MESSAGES, (Parcelable[]) ms);
        return e;
    }

    static List<JSONObject> ler(String pacote, Bundle extras, int flags, String nome) {
        return LeitorNotificacao.extrair(pacote, "k-" + pacote, System.currentTimeMillis() - 5000, flags, null, extras, nome, "com.josias.jarvis");
    }

    static int gravar(List<JSONObject> itens) { int n = 0; for (JSONObject i : itens) if (Caixa.registrar(i)) n++; return n; }

    public static void main(String[] a) throws Exception {
        File dir = new File(a.length > 0 ? a[0] : "/tmp/teste-caixa");
        for (File f : dir.listFiles() == null ? new File[0] : dir.listFiles()) f.delete();
        Field d = Caixa.class.getDeclaredField("dirTeste"); d.setAccessible(true); d.set(null, dir);
        long agora = System.currentTimeMillis();

        // grupo com 3 mensagens, título com contagem
        Bundle g = conversa("Família (3 mensagens): Maria", "Família (3 mensagens)", true,
                msg("Bom dia", agora - 50000, "Maria"), msg("Chego às 8", agora - 40000, "João"), msg("ok", agora - 30000, null));
        List<JSONObject> it = ler("com.whatsapp", g, 0, "WhatsApp");
        confere(it.size() == 3 && it.get(0).getString("conversa").equals("Família") && it.get(0).getBoolean("grupo"), "grupo: 3 mensagens, nome sem contagem");
        confere(it.get(2).getString("remetente").equals(Caixa.VOCE), "mensagem sem remetente é sua");
        confere(gravar(it) == 3, "grava 3 novas");
        // a mesma notificação repostada com uma mensagem a mais: só 1 nova
        Bundle g2 = conversa("Família", "Família", true, msg("Bom dia", agora - 50000, "Maria"), msg("Chego às 8", agora - 40000, "João"),
                msg("ok", agora - 30000, null), msg("Traz pão", agora - 20000, "Maria"));
        confere(gravar(ler("com.whatsapp", g2, 0, "WhatsApp")) == 1, "repostada: só a mensagem nova entra");
        // conversa individual
        confere(gravar(ler("com.whatsapp", conversa("Pedro", null, false, msg("Me liga quando puder", agora - 10000, "Pedro")), 0, "WhatsApp")) == 1, "conversa individual");
        // resumo de grupo do WhatsApp e aviso do próprio app: ignorados
        confere(ler("com.whatsapp", conversa("x", "x", true, msg("y", 1, "z")), Notification.FLAG_GROUP_SUMMARY, "WhatsApp").isEmpty(), "resumo de grupo ignorado");
        Bundle ruido = new Bundle(); ruido.putCharSequence(Notification.EXTRA_TITLE, "WhatsApp"); ruido.putCharSequence(Notification.EXTRA_TEXT, "Verificando novas mensagens");
        confere(ler("com.whatsapp", ruido, 0, "WhatsApp").isEmpty(), "aviso 'verificando novas mensagens' ignorado");
        Bundle fixa = new Bundle(); fixa.putCharSequence(Notification.EXTRA_TITLE, "Jarvis ativo");
        confere(ler("com.spotify.music", fixa, Notification.FLAG_ONGOING_EVENT, "Spotify").isEmpty(), "notificação fixa ignorada");
        // e-mail
        Bundle em = new Bundle(); em.putCharSequence(Notification.EXTRA_TITLE, "Banco X"); em.putCharSequence(Notification.EXTRA_TEXT, "Sua fatura fechou");
        em.putCharSequence(Notification.EXTRA_BIG_TEXT, "Sua fatura fechou\nValor e vencimento no app"); em.putCharSequence(Notification.EXTRA_SUB_TEXT, "jorge@exemplo.com");
        List<JSONObject> e1 = ler("com.google.android.gm", em, 0, "Gmail");
        confere(e1.size() == 1 && e1.get(0).getString("fonte").equals("email") && e1.get(0).getString("remetente").equals("Banco X"), "e-mail com remetente");
        confere(gravar(e1) == 1 && gravar(ler("com.google.android.gm", em, 0, "Gmail")) == 0, "e-mail repostado não duplica");
        // outro app
        Bundle ml = new Bundle(); ml.putCharSequence(Notification.EXTRA_TITLE, "Seu pedido saiu"); ml.putCharSequence(Notification.EXTRA_TEXT, "Chega amanhã");
        confere(gravar(ler("com.mercadolibre", ml, 0, "Mercado Livre")) == 1, "aviso de outro app");

        String r = Caixa.resumo("whatsapp", agora);
        System.out.println("  > " + r);
        confere(r.startsWith("No WhatsApp: 4 mensagens novas em 2 conversas") && r.contains("Família, 3 mensagens de Maria, João") && r.contains("Pedro: Me liga"), "resumo do WhatsApp");
        confere(Caixa.resumo("whatsapp", agora + 1).startsWith("Nada novo no WhatsApp"), "segundo resumo: nada novo");
        confere(Caixa.resumo("grupos", agora + 2).startsWith("Nada novo nos grupos"), "grupos já vistos pelo resumo do WhatsApp");
        gravar(ler("com.whatsapp", conversa("Família", "Família", true, msg("Cheguei", agora + 5000, "João")), 0, "WhatsApp"));
        String rg = Caixa.resumo("grupos", agora + 6000);
        System.out.println("  > " + rg);
        confere(rg.startsWith("Nos grupos do WhatsApp: 1 mensagem nova") && rg.contains("Cheguei"), "resumo dos grupos");
        String re = Caixa.resumo("email", agora + 7000);
        System.out.println("  > " + re);
        confere(re.contains("Banco X: Sua fatura fechou"), "resumo do e-mail");
        gravar(ler("com.whatsapp", conversa("Pedro", null, false, msg("Tô chegando", agora + 8000, "Pedro")), 0, "WhatsApp"));
        String rc = Caixa.resumo("celular", agora + 9000);
        System.out.println("  > " + rc);
        confere(rc.startsWith("No WhatsApp: 1 mensagem nova") && !rc.contains("e-mail") && rc.contains("Mercado Livre: Seu pedido saiu"), "resumo do celular sem repetir o que já foi contado");
        System.out.println("  > contexto: " + Caixa.contexto(400));

        // comandos de voz
        Class<?> t = Class.forName("com.josias.jarvis.cerebro.Tarefas");
        Method interp = t.getDeclaredMethod("interpretar", String.class); interp.setAccessible(true);
        String[][] casos = {
                {"o que aconteceu no WhatsApp", "whatsapp"}, {"Jarvis, o que rolou nos grupos?", "grupos"},
                {"o que chegou no e-mail", "email"}, {"tem novidades do zap?", "whatsapp"},
                {"quem me mandou mensagem no WhatsApp", "whatsapp"}, {"o que aconteceu no celular", "celular"},
                {"abre o WhatsApp", null}, {"qual a última versão do Android no celular", null},
        };
        for (String[] c : casos) {
            Object cmd = interp.invoke(null, c[0]);
            String tipo = null;
            if (cmd != null) {
                Field nome = cmd.getClass().getDeclaredField("nome"); nome.setAccessible(true);
                Field tp = cmd.getClass().getDeclaredField("tipo"); tp.setAccessible(true);
                tipo = "coleta".equals(nome.get(cmd)) ? (String) tp.get(cmd) : "outro:" + nome.get(cmd);
            }
            confere(c[1] == null ? tipo == null : c[1].equals(tipo), "voz: \"" + c[0] + "\" -> " + tipo);
        }
        System.out.println(falhas == 0 ? "TUDO OK" : falhas + " FALHA(S)");
        System.exit(falhas == 0 ? 0 : 1);
    }
}
