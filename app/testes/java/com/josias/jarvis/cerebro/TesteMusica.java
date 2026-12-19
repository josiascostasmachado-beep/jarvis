package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Teste fora do celular: perguntando da música, a conversa leva a faixa que toca agora, lida na hora (caso real: ela
 *  falou da faixa que tinha posto minutos antes e prometeu conferir a atual umas 7 vezes sem conferir). E a permissão
 *  que ele dá ("te dou qualquer permissão") deixa ela mexer no celular para cumprir a meta, por 30 minutos.
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteMusica {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static String ultima(List<JSONObject> ms) { return ms.get(ms.size() - 1).optString("content"); }

    public static void main(String[] a) {
        // a linha da música
        String l = Midia.descrever("Numb", "Linkin Park", "PLAYING", "YouTube Music");
        confere(l.contains("\"Numb\" de Linkin Park, tocando no YouTube Music") && l.contains("faixa atual"), "descreve a faixa tocando: " + l);
        confere(Midia.descrever("Numb", null, "PAUSED", "Spotify").contains("\"Numb\", pausada no Spotify"), "pausada");
        confere(Midia.descrever(null, null, null, null).contains("nada tocando"), "sem sessão: nada tocando");
        confere(Midia.SEM_ACESSO.contains("acesso às notificações") && Midia.SEM_ACESSO.contains("sem prometer"), "sem acesso: diz a verdade");

        long agora = 1_800_000_000_000L;
        Conversa.leitorMidia = () -> Midia.descrever("Numb", "Linkin Park", "PLAYING", "YouTube Music");
        List<Memoria.Troca> antes = new ArrayList<>(Arrays.asList(
                new Memoria.Troca("coloca Healing Foot", "Pronto, tocando Healing Foot.", agora - 8 * 60_000L, "acao:agente")));
        List<JSONObject> ms = Conversa.mensagens("sys", "o que você acha dessa música que tá tocando?", antes, "", agora, 400);
        confere(ultima(ms).contains("\"Numb\"") && ultima(ms).contains("lida agora"), "pergunta da música leva a faixa de agora");
        confere(ultima(ms).indexOf("Numb") < ultima(ms).indexOf("o que você acha"), "a faixa vem antes da pergunta");
        List<Memoria.Troca> insistiu = new ArrayList<>(Arrays.asList(new Memoria.Troca("olha a faixa atual", "Vou ver.", agora - 60_000L, "api:Luna")));
        confere(ultima(Conversa.mensagens("sys", "e aí?", insistiu, "", agora, 400)).contains("Numb"), "seguindo o assunto da música também lê");
        confere(!ultima(Conversa.mensagens("sys", "nossa, que dia cansativo", new ArrayList<>(), "", agora, 400)).contains("lida agora"),
                "conversa sem música não lê nada");
        Conversa.leitorMidia = () -> Midia.SEM_ACESSO;
        confere(ultima(Conversa.mensagens("sys", "qual música tá tocando?", new ArrayList<>(), "", agora, 400)).contains("não consigo ler"),
                "sem acesso, ela sabe que não consegue");
        Conversa.leitorMidia = () -> null;

        // permissão para mexer no celular
        String[] da = {"te dou qualquer permissão para você alcançar sua meta", "pode mexer em qualquer coisa necessária no celular",
                "faz o que for preciso", "você tem minha permissão", "eu autorizo", "pode fazer o que for necessário"};
        for (String t : da) confere(Permissao.fala(t) == 1, "dá permissão: " + t);
        String[] tira = {"não mexe no meu celular", "para de mexer", "não pode mexer em nada", "tiro a sua permissão"};
        for (String t : tira) confere(Permissao.fala(t) == -1, "tira a permissão: " + t);
        String[] nada = {"gosto dessa música", "o que você acha dessa faixa?", "minha mãe mexe no celular toda hora"};
        for (String t : nada) confere(Permissao.fala(t) == 0, "não é permissão: " + t);

        List<Memoria.Troca> deu = new ArrayList<>(Arrays.asList(
                new Memoria.Troca("descobre a faixa, te dou qualquer permissão", "Tá.", agora - 10 * 60_000L, "api:Luna"),
                new Memoria.Troca("e aí, qual é?", "Hmm.", agora - 5 * 60_000L, "api:Luna")));
        confere(Permissao.autorizado(deu, "olha a faixa atual", agora), "permissão de 10 min atrás vale");
        confere(!Permissao.autorizado(deu, "olha a faixa atual", agora + 31 * 60_000L), "depois de 30 min não vale mais");
        confere(!Permissao.autorizado(deu, "não mexe no celular", agora), "tirar na hora vale");
        List<Memoria.Troca> tirou = new ArrayList<>(deu);
        tirou.add(new Memoria.Troca("para de mexer", "Parei.", agora - 60_000L, "api:Luna"));
        confere(!Permissao.autorizado(tirou, "e a música?", agora), "tirou depois de dar: não vale");
        List<Memoria.Troca> rotina = new ArrayList<>(Arrays.asList(
                new Memoria.Troca("te dou qualquer permissão", "ok", agora - 60_000L, "rotina:conversa")));
        confere(!Permissao.autorizado(rotina, "olha", agora), "rotina não dá permissão por ele");
        confere(ultima(Conversa.mensagens("sys", "olha a faixa atual", deu, "", agora, 400)).contains("permissão há pouco"),
                "o prompt avisa que ele deu permissão");
        confere(!ultima(Conversa.mensagens("sys", "olha a faixa atual", new ArrayList<>(), "", agora, 400)).contains("permissão há pouco"),
                "sem permissão, sem aviso");
        confere(Cerebro.marcaValida("acao", "te dou qualquer permissão, descobre a faixa"), "[tela:] vale com permissão na mensagem");
        confere(!Cerebro.marcaValida("acao", "gosto de tudo nele"), "conversa solta continua sem [tela:]");

        // sem promessa vazia, para a Safira e o Jarvis original
        confere(Personalidade.FALA.contains(Personalidade.SEM_PROMESSA) && Personalidade.FALA_JARVIS.contains(Personalidade.SEM_PROMESSA),
                "regra de não prometer depois nas duas personalidades");
        confere(Personalidade.MARCA.contains(Personalidade.COM_PERMISSAO) && Personalidade.TELA_JARVIS.contains(Personalidade.COM_PERMISSAO),
                "com permissão ela age");
        confere(!Cerebro.SEM_PEDIDO.contains("você não pediu"), "não diz mais \"você não pediu\"");

        System.out.println(falhas == 0 ? "TesteMusica: tudo certo" : "TesteMusica: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
