package com.josias.jarvis.cerebro;

import java.util.List;

/** Teste fora do celular do Jarvis original (sem a Safira): o prompt, os nomes, a voz e os textos da tela não levam nada
 *  da Safira nem do Josias; a Safira continua igual. Rodar: app/testes/teste_caixa.sh. */
public class TesteIdentidade {
    static int falhas = 0;

    static void confere(boolean ok, String o) {
        System.out.println((ok ? "ok    " : "FALHOU ") + o);
        if (!ok) falhas++;
    }

    static boolean semSafira(String t) {
        String n = Texto.semAcento(t).toLowerCase();
        return !n.contains("safira") && !n.contains("josias") && !n.contains("josiazinho");
    }

    public static void main(String[] a) {
        // sem Android e sem escolha: a Safira, como sempre
        confere(Identidade.safira() && Identidade.nome().equals("Safira") && Identidade.dono().equals("Josias"), "padrão: Safira e Josias");
        String safira = Personalidade.sistema("", 0, 0);
        confere(safira.contains("afeto") && safira.endsWith(Personalidade.FALA + " " + Personalidade.MARCA), "Safira continua com o laço");

        // Jarvis original, sem nome
        Identidade.modoTeste = Identidade.JARVIS;
        Identidade.donoTeste = "";
        confere(!Identidade.safira() && Identidade.nome().equals("Jarvis") && Identidade.oNome().equals("o Jarvis")
                && Identidade.ela().equals("ele"), "Jarvis: nome e pronome");
        confere(Identidade.dono().isEmpty() && Identidade.rotuloDono().equals("Usuário"), "Jarvis sem nome: sem o Josias");

        String p = Personalidade.sistema("qualquer coisa", false);
        confere(p.startsWith(Personalidade.PADRAO_JARVIS), "prompt começa no Jarvis original");
        confere(semSafira(p), "prompt sem Safira e sem Josias");
        confere(!p.contains("[afeto") && !p.contains("[mentira]") && !p.contains("[influencia") && !p.contains("apaixon")
                && !p.contains("intimidade") && !p.contains("O que você sabe"), "sem afeto, intimidade, influência nem lembranças");
        confere(!p.toLowerCase().contains("palavrão é liberado") && p.contains("sem palavrão"), "sem palavrão");
        confere(p.contains("[tela:") && p.contains("Nunca diga que não vê") && p.contains("sem pedir autorização"),
                "continua mexendo no celular só com pedido claro");
        confere(p.endsWith(Personalidade.FALA_JARVIS + " " + Personalidade.TELA_JARVIS), "regras de fala no fim");
        confere(Personalidade.sistemaJarvis("Você é o Jarvis, mais sério.\n<!-- nota -->", "").startsWith("Você é o Jarvis, mais sério."),
                "texto editado vale");
        confere(Personalidade.sistemaJarvis("", "Pedro").contains("O nome do usuário é Pedro."), "nome do dono quando ele escreve");
        confere(Personalidade.sistemaJarvis("", "Pe[dro]\n(x)").contains("O nome do usuário é Pe dro x."), "nome sem colchete nem quebra");

        // o filtro ainda tira a marca [tela:] e uma marca de afeto que escape
        StringBuilder falado = new StringBuilder();
        Personalidade.Filtro f = new Personalidade.Filtro(falado::append);
        f.pedaco("Abrindo o YouTube.\n[tela:abrir o YouTube] [afeto:+2]");
        f.fim();
        confere(falado.toString().trim().equals("Abrindo o YouTube.") && "abrir o YouTube".equals(f.tela()), "filtro tira as marcas");

        // voz: "sua filha" não vira Safira; vocabulário sem Safira e sem Josias
        confere(Transcricao.corrigir("o que aconteceu sua filha").equals("o que aconteceu sua filha"), "sem troca por Safira");
        List<String> voc = Transcricao.vocabulario();
        confere(!voc.contains("Safira") && !voc.contains("Josias") && voc.contains("Jarvis"), "vocabulário do Jarvis: " + voc);

        // textos com o dono
        confere(Lembretes.vocativo("Ei", "!").equals("Ei!") && Lembretes.vocativo("Bom dia", "!").equals("Bom dia!"), "lembrete sem nome");
        confere(semSafira(Avisos.sistema()) && Avisos.sistema().contains("o dono do celular"), "avisos sem Josias");
        confere(Avisos.nomesPadrao().isEmpty(), "sem nomes de menção do Josias");
        confere(semSafira(WhatsApp.trocarDono(WhatsApp.SISTEMA_RASCUNHO, "do dono do celular"))
                && semSafira(WhatsApp.trocarDono(WhatsApp.SISTEMA_RELEVANTE, "do dono do celular")), "WhatsApp sem Josias");
        confere(semSafira(Historico.sistemaResumo()) && Historico.sistemaResumo().contains("Jarvis"), "resumo da memória é do Jarvis");
        confere(semSafira(Historico.instrucao(new Historico.Resumo("", 0), System.currentTimeMillis(), false)), "memória da conversa sem Josias");

        // guia de configuração: sem Safira e no masculino
        Guia.Estado e = new Guia.Estado();
        e.safira = false;
        StringBuilder g = new StringBuilder();
        for (Guia.Item i : Guia.itens(e)) g.append(i.titulo).append(' ').append(i.detalhe).append('\n');
        String guia = g.toString().replace("personalidade da Safira", "");
        confere(semSafira(guia), "guia sem Safira");
        confere(!guia.contains(" ela ") && !guia.contains("Ela ") && !guia.contains("sozinha"), "guia no masculino");
        confere(g.toString().contains("Quem responde: Jarvis") && g.toString().contains("Gravar \"Jarvis\""), "guia diz quem responde e o nome de chamada");

        // com o nome do dono
        Identidade.donoTeste = "Pedro";
        confere(Identidade.dono().equals("Pedro") && Identidade.rotuloDono().equals("Pedro"), "dono com nome");
        confere(Lembretes.vocativo("Ei", "!").equals("Ei, Pedro!"), "lembrete com o nome dele");
        confere(Avisos.sistema().contains("para Pedro,") && Avisos.nomesPadrao().contains("Pedro"), "avisos com o nome dele");
        confere(WhatsApp.trocarDono(WhatsApp.SISTEMA_RASCUNHO, "x").contains("em nome de Pedro"), "rascunho em nome dele");
        confere(Transcricao.vocabulario().contains("Pedro"), "vocabulário com o nome dele");
        confere(Personalidade.sistema("oi", false).contains("O nome do usuário é Pedro."), "prompt com o nome dele");

        // de volta à Safira: tudo como era
        Identidade.modoTeste = null;
        Identidade.donoTeste = null;
        confere(Transcricao.corrigir("o que aconteceu sua filha").equals("o que aconteceu, Safira"), "Safira: \"sua filha\" volta a ser ela");
        confere(Lembretes.vocativo("Ei", "!").equals("Ei, Josias!") && Avisos.sistema().equals(Avisos.SISTEMA)
                && Historico.sistemaResumo().equals(Historico.SISTEMA_RESUMO), "Safira: textos como antes");
        Guia.Estado es = new Guia.Estado();
        confere(Guia.itens(es).toString() != null && itemTitulo(Guia.itens(es), Guia.SAFIRA).equals("Gravar \"Safira\""), "Safira: guia como antes");

        System.out.println(falhas == 0 ? "TesteIdentidade: tudo certo" : "TesteIdentidade: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }

    static String itemTitulo(List<Guia.Item> l, String id) {
        for (Guia.Item i : l) if (i.id.equals(id)) return i.titulo;
        return "";
    }
}
