package com.josias.jarvis.cerebro;

import java.io.File;
import java.nio.file.Files;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/** Teste fora do celular do chat por texto: o que a tela mostra (voz e texto juntos, em ordem, com o dia e a hora),
 *  o "via" gravado no histórico, as mensagens ainda sem resposta e o código de voz escondido.
 *  Rodar: app/testes/teste_caixa.sh. */
public class TesteChat {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final long MIN = 60_000L;

    public static void main(String[] a) throws Exception {
        File pasta = Files.createTempDirectory("chat").toFile();
        Memoria.arquivoTeste = new File(pasta, "historico.jsonl");
        ZoneId fuso = ZoneId.of("America/Sao_Paulo");
        long agora = ZonedDateTime.of(2026, 12, 17, 20, 30, 0, 0, fuso).toInstant().toEpochMilli();

        // ontem por voz; hoje uma ação por voz, uma conversa escrita e uma rotina sozinha
        Memoria.salvarTroca("bom dia", "Bom dia, Josiazinho!", "api:Luna", agora - 24 * 60 * MIN, "");
        Memoria.salvarTroca("abre o spotify", "Abrindo o Spotify.", "acao:abrir_app", agora - 40 * MIN, "");
        Memoria.salvarTroca("tô numa reunião, me lembra do Enem amanhã", "Marquei pra amanhã às 9h.", "acao:lembrete",
                agora - 20 * MIN, Cerebro.CANAL_TEXTO);
        Memoria.salvarTroca("conferir preço", "Nada mudou.", "rotina:conversa", agora - 10 * MIN, "");
        Memoria.salvarTroca("(falei o código de voz)", "Confirmado, mandei.", "acao:confirmacao", agora - 5 * MIN, "");

        List<Memoria.Troca> trocas = Memoria.trocas(Chat.MOSTRAR);
        confere(trocas.size() == 5, "lê as 5 trocas: " + trocas.size());
        confere(Cerebro.CANAL_TEXTO.equals(trocas.get(2).via) && trocas.get(1).via.isEmpty(), "via gravado só no texto");
        String linha = new String(Files.readAllBytes(Memoria.arquivoTeste.toPath()), "UTF-8").split("\n")[1];
        confere(!linha.contains("\"via\""), "voz não grava o campo via: " + linha);

        // uma enviada agora, ainda pensando; outra respondida que não foi para o histórico (demorou)
        List<Chat.Enviada> env = new ArrayList<>();
        Chat.Enviada demorou = new Chat.Enviada("me conta uma piada", agora - 3 * MIN);
        demorou.resposta = Cerebro.AVISO_DEMOROU;
        env.add(demorou);
        Chat.Enviada pensando = new Chat.Enviada("Safira, qual a previsão pra amanhã?", agora - 10_000);
        env.add(pensando);
        // a escrita há 20 min já está no histórico: não aparece duas vezes
        Chat.Enviada jaGuardada = new Chat.Enviada("Safira, tô numa reunião, me lembra do Enem amanhã", agora - 20 * MIN - 3000);
        jaGuardada.resposta = "Marquei pra amanhã às 9h.";
        env.add(jaGuardada);

        List<Chat.Item> it = Chat.montar(trocas, env, agora, fuso);
        StringBuilder sb = new StringBuilder();
        for (Chat.Item i : it) sb.append(i).append('\n');
        String tudo = sb.toString();
        System.out.println(tudo);

        confere(it.get(0).tipo == Chat.Tipo.DIA && it.get(0).texto.equals("Ontem"), "começa com Ontem");
        confere(tudo.contains("ELE|bom dia|20:30 · por voz"), "voz marcada \"por voz\" com a hora");
        confere(tudo.contains("DIA|Hoje|"), "separador de hoje");
        confere(tudo.contains("ELA|Abrindo o Spotify.|fez no celular"), "ação marcada");
        confere(tudo.contains("ELE|tô numa reunião, me lembra do Enem amanhã|20:10\n"), "texto sem \"por voz\"");
        confere(!tudo.contains("conferir preço") && !tudo.contains("Nada mudou"), "rotina sozinha fica de fora");
        confere(tudo.contains("ELE|" + Chat.CODIGO_ESCONDIDO + "|"), "código de voz escondido");
        confere(tudo.indexOf("Enem") == tudo.lastIndexOf("Enem"), "enviada já guardada não repete");
        confere(tudo.contains("ELE|me conta uma piada|20:27\nELA|" + Cerebro.AVISO_DEMOROU), "resposta não guardada aparece");
        Chat.Item ultimo = it.get(it.size() - 1);
        confere(ultimo.tipo == Chat.Tipo.PENSANDO && it.get(it.size() - 2).texto.startsWith("Safira, qual a previsão"),
                "a última espera resposta");
        // ordem: código (há 5 min) antes da piada (há 3 min)
        confere(tudo.indexOf(Chat.CODIGO_ESCONDIDO) < tudo.indexOf("piada"), "em ordem de hora");

        // código digitado no chat: escondido enquanto pensa, e casa com a linha do histórico
        Chat.Enviada cod = new Chat.Enviada("código abacaxi azul", agora - 5 * MIN - 1000);
        List<Chat.Enviada> soCod = new ArrayList<>();
        soCod.add(cod);
        confere(Chat.noHistorico(cod, trocas), "código casa com \"(falei o código de voz)\"");
        confere(!Chat.montar(new ArrayList<>(), soCod, agora, fuso).toString().contains("abacaxi"), "código nunca aparece");

        confere(Chat.dia(agora - 3 * 24 * 60 * MIN, agora, fuso).equals("14/12"), "dia antigo");
        confere(Chat.dia(ZonedDateTime.of(2025, 12, 31, 10, 0, 0, 0, fuso).toInstant().toEpochMilli(), agora, fuso).equals("31/12/2025"),
                "outro ano");
        confere(Chat.montar(new ArrayList<>(), new ArrayList<>(), agora, fuso).isEmpty(), "sem nada: lista vazia");

        System.out.println(falhas == 0 ? "TesteChat: tudo certo" : "TesteChat: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
