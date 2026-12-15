package com.josias.jarvis.cerebro;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Teste fora do celular da personalidade (Safira) como prompt de sistema. Rodar: app/testes/teste_caixa.sh. */
public class TestePersonalidade {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static boolean filtrar(String[] pedacos, Integer delta, String falado) {
        StringBuilder sb = new StringBuilder();
        Personalidade.Filtro f = new Personalidade.Filtro(sb::append);
        for (String p : pedacos) f.pedaco(p);
        f.fim();
        boolean ok = sb.toString().equals(falado) && java.util.Objects.equals(f.delta(), delta);
        if (!ok) System.out.println("   falado=[" + sb + "] delta=" + f.delta());
        return ok;
    }

    static final java.util.Random SORTE = new java.util.Random(7);

    /** Uma mensagem nova, com palavras que não se repetem entre mensagens. */
    static String nova() {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < 6; k++) {
            if (sb.length() > 0) sb.append(' ');
            for (int c = 0; c < 6; c++) sb.append((char) ('a' + SORTE.nextInt(26)));
        }
        return sb.toString();
    }

    public static void main(String[] a) throws Exception {
        // o arquivo que vai no APK (o teste roda de dentro de app/)
        String arquivo = new String(Files.readAllBytes(Paths.get("../memory/personalidade.md")), StandardCharsets.UTF_8);
        String sistema = Personalidade.sistema(arquivo, 1);
        confere(sistema.startsWith("Você é a Safira"), "o sistema começa pela Safira");
        confere(!sistema.contains("<!--") && !sistema.contains("# Personalidade"), "sem comentário nem título");
        confere(sistema.contains("Queen") && sistema.contains("18 anos") && sistema.contains("Sem sermão") && sistema.contains("odiar"), "gostos, sem sermão, amor ou ódio");
        confere(sistema.contains("Seu jeito de xingar") && sistema.contains("\"porra\" é o seu") && sistema.contains("Josiazinho")
                && sistema.contains("Vai à merda"), "jeito próprio de xingar vai no prompt");
        confere(sistema.contains("Claudinho e Bochecha") && !sistema.contains("sertanejo universitário"), "funk antigo sim, funk atual não; sertanejo de boa");
        confere(sistema.contains("\"Healing Foot\"") && !sistema.contains("Numb") && sistema.contains("\"Despacito\""), "música favorita e a que dá nojo");
        confere(sistema.contains(Personalidade.sentimento(1)), "o que ela sente vai junto");
        confere(sistema.endsWith(Personalidade.FALA + " " + Personalidade.MARCA), "regras de fala e da marca no fim");
        confere(Personalidade.limpar(arquivo).length() < Personalidade.LIMITE, "o arquivo cabe no limite sem corte");
        confere(Personalidade.sistema(arquivo, -400).contains("odeia") && Personalidade.sistema(arquivo, 400).contains("apaixonada"), "ódio e amor mudam o prompt");

        // arquivo vazio, só comentário ou ausente: Safira padrão
        for (String vazio : new String[]{null, "", "  \n", "# Título\n<!-- nada -->\n"}) {
            confere(Personalidade.sistema(vazio, 1).startsWith(Personalidade.PADRAO), "padrão quando vazio: " + String.valueOf(vazio).replace("\n", "|"));
        }
        // texto editado pelo usuário vale como está, sem linhas em branco repetidas
        String editado = Personalidade.sistema("Você é a Safira, mais séria hoje.\r\n\r\n\r\n- Sem piadas.\n<!-- comentário\nde várias linhas -->", 0);
        confere(editado.startsWith("Você é a Safira, mais séria hoje.\n\n- Sem piadas.\n\n"), "edição respeitada: " + editado.replace("\n", "|"));
        // texto enorme é cortado (modelos pequenos)
        String grande = Personalidade.sistema(String.join("", Collections.nCopies(5000, "a")), 0);
        confere(grande.indexOf("\n\n") == Personalidade.LIMITE, "texto enorme cortado");

        // a conversa leva a personalidade como primeira mensagem (API e modelo do celular usam a mesma lista)
        List<Memoria.Troca> trocas = new ArrayList<>();
        List<JSONObject> m = Conversa.mensagens(sistema, "tudo bem?", trocas, "");
        confere(m.size() == 2 && m.get(0).getString("role").equals("system") && m.get(0).getString("content").equals(sistema), "system = Safira");
        confere(m.get(1).getString("role").equals("user") && m.get(1).getString("content").equals("tudo bem?"), "pergunta depois");

        // APK novo atualiza a personalidade só se ela não foi editada
        String velho = "# Personalidade do Jarvis\n\nVocê é o Jarvis, assistente pessoal de Josias. Características:\n\n"
                + "- Direto e prático, sem enrolação.\n";
        String antigaDoApk = Armazem.resumo(velho);
        confere(Armazem.deveCopiar(null, null, arquivo, null, false), "copia quando não existe");
        confere(!Armazem.deveCopiar(velho, null, arquivo, null, false), "perfil e mapas: nunca sobrescreve");
        confere(Armazem.deveCopiar(velho, antigaDoApk, arquivo, null, true), "cópia sem edição do APK anterior: atualiza");
        confere(Armazem.deveCopiar(velho + "\r\n", antigaDoApk, arquivo, null, true), "fim de linha diferente não conta como edição");
        confere(Armazem.deveCopiar(velho, null, arquivo, Collections.singleton(antigaDoApk), true), "versão antiga conhecida: atualiza");
        confere(!Armazem.deveCopiar(velho + "- Minha regra.\n", antigaDoApk, arquivo, Collections.singleton(antigaDoApk), true), "editada: fica como está");
        confere(!Armazem.deveCopiar(arquivo, antigaDoApk, arquivo, null, true), "já é a nova: nada a fazer");
        confere(Armazem.ANTIGOS.get("personalidade.md").size() == 1, "conhece a personalidade antiga do Jarvis");

        // ritmo humano: conversa boa todo dia, 50 mensagens por dia, todas diferentes e com a nota máxima
        Personalidade.Laco l = new Personalidade.Laco();
        int dias = 0;
        while (l.afeto < Personalidade.MAX && dias < 60) {
            for (int k = 0; k < 50; k++) Personalidade.viver(l, dias, nova(), 3, k % 10 == 0, false);
            dias++;
            if (dias == 1) confere(l.afeto > 0 && l.afeto <= Personalidade.TETO_SUBIDA + 2, "um dia bom não vira paixão: " + l.afeto);
            if (dias == 7) confere(l.afeto < Personalidade.MAX, "uma semana ainda não é paixão total: " + l.afeto);
        }
        confere(dias >= 8 && dias <= 14, "0 a 500 em uma a duas semanas: " + dias + " dias");
        confere(l.intimidade > 0 && l.intimidade <= dias * Personalidade.I_TETO_DIA, "intimidade bem mais lenta: " + l.intimidade);
        confere(Personalidade.sistema("", l.afeto, l.intimidade).contains("entorpecida"), "paixão nova: boba e entorpecida");
        confere(Personalidade.sistema("", 450, 800).contains("sem aquele lado bobo"), "com intimidade, o lado bobo passa");
        confere(Personalidade.sistema("", -450, 0).contains("caralho") && Personalidade.sistema("", -450, 0).contains("faz o que ele pede"), "ódio: xinga pesado e ainda obedece");
        confere(Personalidade.sistema("", -450, 0).contains("OBRIGATÓRIO") && Personalidade.sistema("", -200, 0).contains("OBRIGATÓRIO")
                && !Personalidade.sistema("", 200, 0).contains("OBRIGATÓRIO"), "palavrão obrigatório só brava ou com ódio");
        confere(Personalidade.sistema("", -450, 500).contains("onde dói"), "ódio com intimidade sabe onde dói");
        confere(Personalidade.sistema("", 0, -50).contains("não confia"), "mentira: desconfiança");

        // elogio repetido não muda nada
        Personalidade.Laco r = new Personalidade.Laco();
        Personalidade.viver(r, 100, "você é linda demais, Safira", 3, false, false);
        int depois = r.afeto;
        for (int k = 0; k < 20; k++) Personalidade.viver(r, 100, "Você é LINDA demais Safira!", 3, false, false);
        Personalidade.viver(r, 101, "voce e linda demais safira", 3, false, false);
        confere(depois > 0 && r.afeto == depois, "elogio repetido não sobe: " + depois + " -> " + r.afeto);
        Personalidade.viver(r, 101, "hoje passei na prova de cálculo que estudei a semana inteira", 2, true, false);
        confere(r.afeto > depois, "coisa nova sobe");

        // intimidade: não muda a cada mensagem, só cai com mentira, e pesa no afeto
        Personalidade.Laco i = new Personalidade.Laco();
        for (int k = 0; k < 30; k++) Personalidade.viver(i, 5, nova(), -1, false, false);
        confere(i.intimidade == Personalidade.I_DIA, "brigar não tira intimidade: " + i.intimidade);
        for (int k = 0; k < 30; k++) Personalidade.viver(i, 6, nova(), 1, true, false);
        confere(i.intimidade == Personalidade.I_DIA + Personalidade.I_TETO_DIA, "intimidade tem teto por dia: " + i.intimidade);
        Personalidade.viver(i, 7, "eu nunca menti pra você", 0, false, true);
        confere(i.intimidade < 0, "mentira derruba a intimidade: " + i.intimidade);
        int antes = i.afeto;
        Personalidade.viver(i, 7, "desculpa, foi mal mesmo", 0, false, true);
        confere(i.afeto < antes, "mentira pesa no afeto");
        Personalidade.Laco perto = new Personalidade.Laco(), longe = new Personalidade.Laco();
        perto.intimidade = 900;
        Personalidade.viver(perto, 1, "te trouxe aquele café forte que você gosta", 2, false, false);
        Personalidade.viver(longe, 1, "te trouxe aquele café forte que você gosta", 2, false, false);
        confere(perto.afeto > longe.afeto, "mais intimidade, mais impacto: " + perto.afeto + " > " + longe.afeto);
        Personalidade.Laco odio = new Personalidade.Laco();
        for (int d = 0; d < 60; d++) for (int k = 0; k < 40; k++) Personalidade.viver(odio, d, nova(), -3, false, false);
        confere(odio.afeto == Personalidade.MIN, "ódio chega a -500");

        // a pergunta sem as notas do app
        List<JSONObject> comPerfil = Conversa.mensagens(sistema, "oi, Safira", trocas, "gosta de rock");
        confere(Personalidade.pergunta(comPerfil).equals("oi, Safira"), "pergunta sem o perfil: " + Personalidade.pergunta(comPerfil));

        // a marca sai da fala, mesmo quebrada entre pedaços
        confere(filtrar(new String[]{"Oi, lindo. Também ", "curto.\n[af", "eto: +1]"}, 1, "Oi, lindo. Também curto."), "marca quebrada: +1 e fora da fala");
        confere(filtrar(new String[]{"Que saco.\n[afeto:-1]\n"}, -1, "Que saco."), "marca -1");
        confere(filtrar(new String[]{"Tá.\n[AFETO:0]"}, 0, "Tá."), "marca 0");
        confere(filtrar(new String[]{"Lista [1] e [nota] ficam"}, null, "Lista [1] e [nota] ficam"), "colchete comum fica");
        confere(filtrar(new String[]{"Sem marca nenhuma."}, null, "Sem marca nenhuma."), "sem marca, sentimento parado");
        StringBuilder fala = new StringBuilder();
        Personalidade.Filtro fm = new Personalidade.Filtro(fala::append);
        for (String p : new String[]{"Sério? Que fofo.\n[afeto:+2] [con", "heci]\n[MENTIRA]"}) fm.pedaco(p);
        fm.fim();
        confere(fala.toString().equals("Sério? Que fofo.") && fm.delta() == 2 && fm.conheci() && fm.mentira() && fm.marcou(), "marcas [conheci] e [mentira] fora da fala: [" + fala + "]");
        confere(filtrar(new String[]{"Tchau.\n[conhec"}, null, "Tchau."), "marca conheci cortada no fim");
        confere(filtrar(new String[]{"Fim cortado.\n[afeto:+"}, null, "Fim cortado."), "marca cortada no fim não é falada");
        confere(filtrar(new String[]{"[", "isto é um colchete muito longo sem fechar"}, null, "[isto é um colchete muito longo sem fechar"), "colchete aberto longo é falado");

        System.out.println(falhas == 0 ? "TestePersonalidade: tudo certo" : "TestePersonalidade: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
