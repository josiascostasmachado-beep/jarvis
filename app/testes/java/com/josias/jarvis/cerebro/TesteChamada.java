package com.josias.jarvis.cerebro;

import java.util.Arrays;
import java.util.regex.Matcher;

/** Teste fora do celular da palavra de chamada "Safira": tirar o nome do começo da fala (com as grafias que o
 *  reconhecedor escreve), os comandos que aceitam o nome na frente e o ajuste do filtro pelas gravações. */
public class TesteChamada {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static String semChamada(String t) {
        Matcher m = Cerebro.CHAMADA.matcher(t);
        return m.find() ? t.substring(m.end()).trim() : t.trim();
    }

    public static void main(String[] a) throws Exception {
        String[][] casos = {
                {"Safira, abre o WhatsApp", "abre o WhatsApp"},
                {"safira abre o WhatsApp", "abre o WhatsApp"},
                {"Sáfira, que horas são?", "que horas são?"},
                {"Zafira liga o wifi", "liga o wifi"},
                {"Saphira, atualiza", "atualiza"},
                {"Ei Safira, toca música", "toca música"},
                {"oi safira tudo bem", "tudo bem"},
                {"Safira", ""},
                {"Jarvis, abre o YouTube", "abre o YouTube"},
                {"Jarves abre o YouTube", "abre o YouTube"},
                {"abre o WhatsApp", "abre o WhatsApp"},
                {"a safira azul é bonita", "azul é bonita"},
                {"safiras", ""},
        };
        for (String[] c : casos) confere(semChamada(c[0]).equals(c[1]), "\"" + c[0] + "\" -> \"" + semChamada(c[0]) + "\"");
        confere(semChamada("Safirando por aí").equals("Safirando por aí"), "palavra que só começa com Safira não é chamada");
        confere(semChamada("safiraaa").equals("safiraaa"), "safiraaa não é chamada");

        confere(Cerebro.ehParar("Safira, para!") && Cerebro.ehParar("Zafira pare") && Cerebro.ehParar("Jarvis, para"), "\"Safira, para\" para o agente");
        confere(!Cerebro.ehParar("Safira, abre o WhatsApp"), "\"Safira, abre...\" não é parar");
        confere(Router.ehAtualizacao(Texto.normalizar("Safira, atualiza")) && Router.ehAtualizacao(Texto.normalizar("atualiza a Safira"))
                && Router.ehAtualizacao(Texto.normalizar("Jarvis atualiza")), "\"Safira, atualiza\" vai para a atualização");
        confere(Cerebro.SIM_POR_VOZ.matcher(Texto.normalizar("Safira, pode")).find(), "\"Safira, pode\" é sim");
        confere(Desbloqueio.ehPedido("Safira desbloqueia o celular"), "\"Safira desbloqueia o celular\" é pedido de desbloqueio");

        // filtro de antes do pipeline: abre para caber as gravações, nunca fecha além do padrão
        float[] padrao = {0.3f, 1.5f, 0.03f, 0.35f};
        float[] g = com.josias.jarvis.PalavraAtivacao.gateDasAmostras(Arrays.asList(0.56f, 0.72f, 1.4f), Arrays.asList(0.12f, 0.41f), padrao);
        confere(g[0] == 0.3f && g[1] > 1.9f && g[1] <= 2.5f, "duração máxima cresce para caber a gravação longa (" + g[1] + ")");
        confere(g[2] == 0.03f && g[3] > 0.5f && g[3] <= 0.6f, "timbre máximo cresce para caber o \"S\" chiado (" + g[3] + ")");
        float[] g2 = com.josias.jarvis.PalavraAtivacao.gateDasAmostras(Arrays.asList(0.6f), Arrays.asList(0.15f), padrao);
        confere(Arrays.equals(g2, padrao), "gravações dentro do padrão não mudam o filtro");
        float[] g3 = com.josias.jarvis.PalavraAtivacao.gateDasAmostras(Arrays.asList(), Arrays.asList(), padrao);
        confere(Arrays.equals(g3, padrao), "sem gravações, filtro padrão");

        System.out.println(falhas == 0 ? "TUDO CERTO (chamada)" : falhas + " FALHA(S) (chamada)");
        if (falhas > 0) System.exit(1);
    }
}
