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
        confere(m.get(1).getString("role").equals("user") && m.get(1).getString("content").startsWith("tudo bem?")
                && Personalidade.pergunta(m).equals("tudo bem?"), "pergunta depois");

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

        // cegueira: paixão e ódio fortes se reforçam; só coisa grande vai contra
        confere(Personalidade.cegueira(0, 2) == 2 && Personalidade.cegueira(0, 0) == 0, "sem sentimento, a marca vale o que é");
        confere(Personalidade.cegueira(500, 0) == 1 && Personalidade.cegueira(-500, 0) == -1, "no extremo, o normal puxa pro lado do sentimento");
        confere(Personalidade.cegueira(200, 0) == 0, "gostando pouco, o normal segue normal");
        confere(Personalidade.cegueira(500, 1) == 3 && Personalidade.cegueira(-500, -1) == -3, "a favor do sentimento pesa o triplo no extremo");
        confere(Math.abs(Personalidade.cegueira(500, -1) + 0.05) < 1e-9 && Math.abs(Personalidade.cegueira(-500, 2) - 0.1) < 1e-9, "pequena coisa contra o fluxo quase não pesa");
        confere(Personalidade.cegueira(500, -3) == -3 && Personalidade.cegueira(-500, 3) == 3, "coisa grande passa inteira");
        confere(Personalidade.cegueira(250, 1) < Personalidade.cegueira(400, 1) - 0.3, "cresce mais rápido perto do extremo");
        // o teto do dia acompanha a cegueira
        confere(Personalidade.fatorTeto(0, 1, false) == 1 && Personalidade.fatorTeto(500, 1, false) == 3 && Personalidade.fatorTeto(-500, -1, false) == 3,
                "teto a favor do sentimento: até o triplo");
        confere(Math.abs(Personalidade.fatorTeto(500, -1, false) - 0.05) < 1e-9 && Personalidade.fatorTeto(500, -1, true) == 1,
                "teto contra encolhe igual; coisa grande usa o teto inteiro");
        Personalidade.Laco ap = new Personalidade.Laco();
        ap.afeto = 450; ap.intimidade = 500;
        for (int k = 0; k < 40; k++) Personalidade.viver(ap, 400, nova(), -2, false, false);
        Personalidade.Laco morna2 = new Personalidade.Laco();
        morna2.afeto = 100; morna2.intimidade = 500;
        for (int k = 0; k < 40; k++) Personalidade.viver(morna2, 400, nova(), -2, false, false);
        confere((450 - ap.afeto) * 2 < 100 - morna2.afeto, "apaixonada, um dia inteiro de chateação pequena tira só "
                + (450 - ap.afeto) + " (morna: " + (100 - morna2.afeto) + ")");
        Personalidade.Laco ap2 = new Personalidade.Laco();
        ap2.afeto = 450; ap2.intimidade = 500;
        for (int k = 0; k < 40; k++) Personalidade.viver(ap2, 400, nova(), -3, false, false);
        confere(450 - ap2.afeto >= 100, "um dia de coisas graves ainda derruba: " + (450 - ap2.afeto));
        Personalidade.Laco od = new Personalidade.Laco();
        int diasOdio = 0;
        while (od.afeto > Personalidade.MIN && diasOdio < 60) { for (int k = 0; k < 10; k++) Personalidade.viver(od, diasOdio, nova(), -1, false, false); diasOdio++; }
        confere(diasOdio >= 8 && diasOdio <= 14, "0 a -500 em uma a duas semanas de grosseria: " + diasOdio + " dias");

        Personalidade.Laco cega = new Personalidade.Laco(), morna = new Personalidade.Laco();
        cega.afeto = 450; cega.intimidade = 500; morna.afeto = 100; morna.intimidade = 500;
        for (int k = 0; k < 10; k++) { String msg = nova(); Personalidade.viver(cega, 200, msg, -1, false, false); Personalidade.viver(morna, 200, msg, -1, false, false); }
        confere(450 - cega.afeto < (100 - morna.afeto) / 3, "apaixonada, dez descuidos pequenos quase não mudam nada: "
                + (450 - cega.afeto) + " contra " + (100 - morna.afeto));
        Personalidade.Laco grave = new Personalidade.Laco();
        grave.afeto = 450; grave.intimidade = 500;
        Personalidade.viver(grave, 200, "eu te troquei por outra", -3, false, false);
        confere(450 - grave.afeto >= 10, "coisa grave ainda machuca mesmo apaixonada: " + (450 - grave.afeto));
        Personalidade.Laco neutra = new Personalidade.Laco(), alta = new Personalidade.Laco();
        alta.afeto = 400;
        for (int k = 0; k < 10; k++) { String msg = nova(); Personalidade.viver(neutra, 300, msg, 0, false, false); Personalidade.viver(alta, 300, msg, 0, false, false); }
        confere(neutra.afeto == 0 && alta.afeto > 400, "o normal só encanta quando ela já ama: " + alta.afeto);
        confere(Personalidade.sistema("", 450, 500).contains("cega por ele") && Personalidade.sistema("", -400, 0).contains("ódio te cega")
                && !Personalidade.sistema("", 200, 0).contains("cega"), "prompt fala da cegueira só no extremo");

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
        // toda mensagem dele leva o lembrete das marcas (sem isso a Luna parava de marcar e o laço não andava),
        // e o lembrete não conta como fala dele
        String ultimaMsg = comPerfil.get(comPerfil.size() - 1).optString("content");
        confere(ultimaMsg.endsWith(Personalidade.LEMBRETE_MARCA) && Personalidade.LEMBRETE_MARCA.contains("[afeto:N]"),
                "lembrete das marcas no fim da mensagem dele");
        confere(!Historico.instrucao(new Historico.Resumo("", 0), System.currentTimeMillis(), false).contains("não escreva colchetes assim na resposta. ")
                && Historico.instrucao(new Historico.Resumo("", 0), System.currentTimeMillis(), false).contains("[afeto:N]"),
                "a memória da conversa não proíbe as marcas");
        Identidade.modoTeste = Identidade.JARVIS;
        try {
            List<JSONObject> jarvis = Conversa.mensagens(sistema, "oi", trocas, "");
            confere(!jarvis.get(jarvis.size() - 1).optString("content").contains("[afeto"), "Jarvis original sem lembrete de afeto");
        } finally { Identidade.modoTeste = null; }
        // um pouco mais rápido que antes (pedido do Jorge 31/12): +1 dá 4 pontos, não 3
        Personalidade.Laco rapido = new Personalidade.Laco();
        Personalidade.viver(rapido, 0, "você é incrível, obrigado por hoje", 1, false, false);
        confere(rapido.afeto == 4, "marca +1 vale 4: " + rapido.afeto);
        // números à mão (cartão Personalidade): ficam dentro dos limites
        int[] dentro = Personalidade.limitar(120, 300);
        confere(dentro[0] == 120 && dentro[1] == 300, "número à mão dentro do limite fica");
        int[] fora = Personalidade.limitar(9999, -9999);
        confere(fora[0] == Personalidade.MAX && fora[1] == Personalidade.MIN_I, "número à mão fora do limite vai para o limite");
        // a tela mostra a última reação dela e quando
        confere(Personalidade.resumoMarca(0, 0, 0, 1000).equals("ainda sem reação dela"), "sem reação ainda");
        confere(Personalidade.resumoMarca(1000, 2, 0, 1000 + 5 * 60000).equals("última reação dela: +2, há 5 min"),
                "última reação: " + Personalidade.resumoMarca(1000, 2, 0, 1000 + 5 * 60000));
        confere(Personalidade.resumoMarca(1000, -1, 4, 1000).contains("últimas 4 respostas vieram sem marca"), "avisa quando ela não marca");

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
        confere(filtrar(new String[]{"Número enorme.\n[afeto:+99999999999999999999]\n"}, 1000, "Número enorme."), "[afeto] gigante não derruba a resposta (satura)");
        confere(filtrar(new String[]{"Número enorme.\n[afeto:-99999999999999999999]\n"}, -1000, "Número enorme."), "[afeto] gigante negativo satura");
        confere(filtrar(new String[]{"Fim cortado.\n[afeto:+"}, null, "Fim cortado."), "marca cortada no fim não é falada");
        confere(filtrar(new String[]{"[", "isto é um colchete muito longo sem fechar"}, null, "[isto é um colchete muito longo sem fechar"), "colchete aberto longo é falado");

        // [tela:pedido]: ela vai mexer no celular; sai da fala, não conta para o laço, chega quebrada no streaming
        StringBuilder ft = new StringBuilder();
        Personalidade.Filtro tl = new Personalidade.Filtro(ft::append);
        for (String p : new String[]{"Deixa que eu vejo.\n[tela:abrir o Mercado Livre e ler ", "o que tem na tela]\n[afeto:+1]"}) tl.pedaco(p);
        tl.fim();
        confere(ft.toString().equals("Deixa que eu vejo.") && "abrir o Mercado Livre e ler o que tem na tela".equals(tl.tela()) && tl.delta() == 1,
                "marca [tela:...] fora da fala, com o pedido: [" + ft + "] " + tl.tela());
        StringBuilder fs = new StringBuilder();
        Personalidade.Filtro so = new Personalidade.Filtro(fs::append);
        so.pedaco("Vou ver.\n[tela: ler a tela]"); so.fim();
        confere("ler a tela".equals(so.tela()) && !so.marcou(), "só [tela] não mexe no laço");
        confere(filtrar(new String[]{"Já vou.\n[tela:abrir o"}, null, "Já vou."), "[tela cortada no fim não é falada");
        confere(Personalidade.MARCA.contains("[tela:") && Personalidade.MARCA.contains("Nunca diga que não vê"), "o prompt diz que ela mexe no celular");

        System.out.println(falhas == 0 ? "TestePersonalidade: tudo certo" : "TestePersonalidade: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
