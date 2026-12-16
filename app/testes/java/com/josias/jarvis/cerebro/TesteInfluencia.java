package com.josias.jarvis.cerebro;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

/** Teste fora do celular da influência do Josias nos gostos e no jeito da Safira. Rodar: app/testes/teste_caixa.sh. */
public class TesteInfluencia {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static String arquivo;

    /** Ele defende a coisa um dia sim, outro não seria mais lento; aqui todo dia. Devolve o dia em que chegou em alvo (ou -1). */
    static int diasAte(String tema, int sinal, int afeto, int intimidade, double alvo, int limite) {
        Influencia.Estado e = new Influencia.Estado();
        for (int d = 1; d <= limite; d++) {
            Influencia.viver(e, d, tema, sinal, afeto, intimidade, false, arquivo);
            Influencia.Tema t = Influencia.achar(e, Texto.normalizar(tema));
            if (t != null && (alvo > 0 ? t.valor(d) >= alvo : t.valor(d) <= alvo)) return d;
        }
        return -1;
    }

    static double depois(String tema, int sinal, int afeto, int intimidade, int dias) {
        Influencia.Estado e = new Influencia.Estado();
        for (int d = 1; d <= dias; d++) Influencia.viver(e, d, tema, sinal, afeto, intimidade, false, arquivo);
        Influencia.Tema t = Influencia.achar(e, Texto.normalizar(tema));
        return t == null ? 0 : t.valor(dias);
    }

    static boolean filtrar(String[] pedacos, String falado, String sinal, String coisa) {
        StringBuilder sb = new StringBuilder();
        Personalidade.Filtro f = new Personalidade.Filtro(sb::append);
        for (String p : pedacos) f.pedaco(p);
        f.fim();
        boolean ok = sb.toString().equals(falado);
        if (coisa == null) ok &= f.influencias().isEmpty();
        else ok &= f.influencias().size() == 1 && f.influencias().get(0)[0].equals(sinal) && f.influencias().get(0)[1].equals(coisa) && f.marcou();
        if (!ok) System.out.println("   falado=[" + sb + "] influencias=" + f.influencias().size());
        return ok;
    }

    public static void main(String[] a) throws Exception {
        arquivo = new String(Files.readAllBytes(Paths.get("../memory/personalidade.md")), StandardCharsets.UTF_8);

        // sem afeto e intimidade, ela ouve mas não muda
        confere(depois("pagode", 1, 100, 100, 90) == 0, "afeto e intimidade baixos: 3 meses defendendo e nada muda");
        confere(depois("pagode", 1, 500, 100, 90) == 0, "apaixonada mas sem intimidade: nada muda");
        confere(depois("pagode", 1, 100, 900, 90) == 0, "íntima mas sem gostar dele: nada muda");

        // no máximo dos dois: semanas
        int nova = diasAte("pagode", 1, 500, 1000, 60, 400);
        System.out.println("   coisa nova, afeto e intimidade no máximo: " + nova + " dias até gostar");
        confere(nova >= 20 && nova <= 40, "coisa nova no máximo: 3 a 6 semanas defendendo todo dia");
        int comeco = diasAte("pagode", 1, 500, 1000, Influencia.APARECE, 400);
        confere(comeco >= 5 && comeco <= 10, "começa a ceder depois de uma semana ou mais (" + comeco + " dias)");

        // gosto que está no jeito dela resiste mais; o coração dela, meses
        confere(Influencia.resistencia(Texto.normalizar("Queen"), arquivo) == Influencia.RES_JEITO, "Queen está no jeito dela: resiste mais");
        confere(Influencia.resistencia(Texto.normalizar("pagode"), arquivo) == Influencia.RES_NOVA, "pagode é coisa nova");
        confere(Influencia.resistencia(Texto.normalizar("in"), arquivo) != Influencia.RES_CORACAO, "\"in\" não é o coração dela (só palavra inteira)");
        confere(Influencia.resistencia(Texto.normalizar("rock"), arquivo) != Influencia.RES_CORACAO, "rock não vira coração por estar perto de Linkin Park");
        confere(Influencia.resistencia(Texto.normalizar("a música Despacito"), arquivo) == Influencia.RES_CORACAO, "Despacito dito com mais palavras continua coração");
        confere(Influencia.resistencia(Texto.normalizar("Linkin"), arquivo) == Influencia.RES_CORACAO, "só \"Linkin\" ainda é Linkin Park");
        int jeito = diasAte("funk de hoje", 1, 500, 1000, 60, 400);
        confere(jeito >= 2 * nova, "funk de hoje (no jeito dela) leva bem mais que coisa nova (" + jeito + " dias)");
        int coracao = diasAte("Despacito", 1, 500, 1000, 60, 400);
        System.out.println("   nojo de Despacito no máximo: " + coracao + " dias até gostar");
        confere(coracao >= 100, "o nojo de Despacito leva meses para virar gosto");
        int favorita = diasAte("Healing Foot", -1, 500, 1000, -60, 400);
        confere(favorita >= 100, "largar Healing Foot leva meses");

        // no meio do caminho: devagar demais
        double meio = depois("pagode", 1, 300, 400, 30);
        confere(meio > 0 && meio < Influencia.APARECE, "gosta e conhece o básico: um mês e ainda não aparece (" + Math.round(meio) + ")");

        // paixão ou ódio cegos levam ela mais fácil
        confere(Influencia.cego(500) == 1 && Influencia.cego(-500) == 1 && Influencia.cego(250) < Influencia.cego(450) - 0.2,
                "quanto mais forte o sentimento, mais fácil ele leva ela");
        confere(depois("pagode", 1, 450, 900, 30) > 2 * depois("pagode", 1, 250, 900, 30), "apaixonada cede bem mais rápido que só gostando");

        // com ódio, o contrário
        double odio = depois("pagode", 1, -400, 300, 20);
        confere(odio <= -10, "com ódio, defender pagode faz ela pegar ranço (" + Math.round(odio) + ")");
        confere(depois("Despacito", -1, -500, 0, 60) > 0, "com ódio, atacar Despacito faz ela se apegar");

        // um passo por coisa por dia, três coisas por dia, repetição não conta
        Influencia.Estado e = new Influencia.Estado();
        for (int k = 0; k < 5; k++) Influencia.viver(e, 1, "pagode", 1, 500, 1000, false, arquivo);
        double umDia = Influencia.achar(e, "pagode").valor(1);
        confere(Math.abs(umDia - Influencia.PASSO_DIA) < 0.01, "defender 5 vezes no mesmo dia anda um passo só");
        Influencia.viver(e, 1, "sushi", 1, 500, 1000, false, arquivo);
        Influencia.viver(e, 1, "acordar cedo", 1, 500, 1000, false, arquivo);
        Influencia.viver(e, 1, "futebol", 1, 500, 1000, false, arquivo);
        confere(e.temas.size() == 3 && Influencia.achar(e, "futebol") == null, "no máximo três coisas por dia");
        Influencia.viver(e, 2, "futebol", 1, 500, 1000, true, arquivo);
        confere(Influencia.achar(e, "futebol") == null, "mensagem repetida não influencia");
        Influencia.viver(e, 2, "o pagode", 1, 500, 1000, false, arquivo);
        confere(e.temas.size() == 3 && Influencia.achar(e, "pagode").valor(2) > umDia, "a mesma coisa dita de outro jeito soma na mesma");

        // pela metade e largada, volta devagar; firme, fica
        Influencia.Estado v = new Influencia.Estado();
        for (int d = 1; d <= 12; d++) Influencia.viver(v, d, "pagode", 1, 500, 1000, false, arquivo);
        Influencia.Tema meioT = Influencia.achar(v, "pagode");
        double antes = meioT.valor(12);
        confere(meioT.valor(12 + 20) == antes, "três semanas sem tocar no assunto: nada volta ainda");
        confere(meioT.valor(12 + 60) < antes, "mudança pela metade largada volta devagar");
        Influencia.Estado f = new Influencia.Estado();
        for (int d = 1; d <= 60; d++) Influencia.viver(f, d, "pagode", 1, 500, 1000, false, arquivo);
        Influencia.Tema firme = Influencia.achar(f, "pagode");
        confere(firme.valor(60 + 400) == firme.valor(60), "mudança firme fica");

        // o que vai no prompt
        String t = Influencia.texto(f, 60, false);
        confere(t.contains("pagode: passou a gostar") && t.contains("culpa dele"), "prompt: passou a gostar, culpa dele");
        Influencia.Estado g = new Influencia.Estado();
        for (int d = 1; d <= 10; d++) Influencia.viver(g, d, "pagode", 1, 500, 1000, false, arquivo);
        confere(Influencia.texto(g, 10, false).contains("começando a curtir"), "prompt: começando a curtir");
        confere(Influencia.texto(new Influencia.Estado(), 1, false).isEmpty(), "sem mudança, nada no prompt");
        Influencia.Estado muitos = new Influencia.Estado();
        String[] coisas = {"pagode", "sushi", "acordar cedo", "futebol", "praia", "café doce"};
        for (int d = 1; d <= 120; d++) for (int k = 0; k < 3; k++) Influencia.viver(muitos, d, coisas[(d + k) % coisas.length], 1, 500, 1000, false, arquivo);
        confere(Influencia.texto(muitos, 120, true).split(";").length == 2, "modelo do celular: só as duas maiores");
        confere(Influencia.texto(muitos, 120, false).split(";").length == 4, "API: as quatro maiores");
        confere(Influencia.texto(muitos, 120, false).length() < 400, "texto curto no prompt");

        // guardar e ler
        Influencia.Estado volta = Influencia.de(Influencia.json(f));
        confere(volta.temas.size() == 1 && Math.abs(volta.temas.get(0).valor - firme.valor) < 0.01
                && volta.temas.get(0).resistencia == firme.resistencia, "guarda e lê de volta");
        confere(Influencia.de("lixo{").temas.isEmpty(), "dado estragado começa do zero");

        // marcas
        confere(Personalidade.MARCA.contains("[influencia:+coisa]"), "o prompt explica a marca de influência");
        confere(filtrar(new String[]{"Pagode? Sei não.\n[afeto:+1] [influencia:+pagode]"}, "Pagode? Sei não.", "+", "pagode"), "marca de influência sai da fala");
        confere(filtrar(new String[]{"Aff.\n[influ", "ência: - Healing ", "Foot]"}, "Aff.", "-", "Healing Foot"), "marca quebrada e com acento");
        confere(filtrar(new String[]{"Tá bom.\n[influencia:+funk de h"}, "Tá bom.", null, null), "marca cortada no fim não é falada");
        confere(filtrar(new String[]{"Olha [influencia] solto"}, "Olha [influencia] solto", null, null), "colchete sem sinal fica");

        System.out.println(falhas == 0 ? "TesteInfluencia: tudo certo" : "TesteInfluencia: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
