package com.josias.jarvis.cerebro;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** Teste fora do celular das lembranças da Safira (o que Josias contou). Rodar: app/testes/teste_caixa.sh. */
public class TesteLembrancas {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static boolean tem(List<String[]> fatos, String tipo, String texto) {
        for (String[] f : fatos) if (f[0].equals(tipo) && f[1].equals(texto)) return true;
        System.out.print("   faltou " + tipo + ": " + texto + " em");
        for (String[] f : fatos) System.out.print(" [" + f[0] + ": " + f[1] + "]");
        System.out.println();
        return false;
    }

    static boolean temIlegivel(File arq) {
        String[] l = arq.getParentFile().list((d, n) -> n.startsWith(arq.getName() + ".ilegivel"));
        return l != null && l.length > 0;
    }

    public static void main(String[] a) throws Exception {
        // cofre de teste: AES-GCM com chave em memória (no celular a chave fica no Android Keystore)
        KeyGenerator g = KeyGenerator.getInstance("AES");
        g.init(256);
        SecretKey k = g.generateKey();
        Lembrancas.cofre = new Lembrancas.Cofre() {
            public byte[] fechar(byte[] c) throws Exception { return Lembrancas.fechar(k, c); }
            public byte[] abrir(byte[] c) throws Exception { return Lembrancas.abrir(k, c); }
        };
        File pasta = Files.createTempDirectory("lembrancas").toFile();
        Lembrancas.arquivoTeste = new File(pasta, Lembrancas.ARQUIVO);
        long hoje = 20437;  // 15/12/2025... só um dia qualquer

        // extração simples (modelos do celular)
        List<String[]> f = Lembrancas.extrairSimples("Eu adoro Arctic Monkeys e café sem açúcar. Minha irmã se chama Júlia. "
                + "Amanhã eu tenho prova de cálculo, tô meio ansioso.");
        confere(tem(f, "gosto", "Josias adora Arctic Monkeys"), "gosto");
        confere(tem(f, "pessoa", "A irmã do Josias se chama Júlia"), "pessoa com nome");
        confere(tem(f, "plano", "Josias tem prova de cálculo amanhã"), "plano");
        boolean semMomento = true;
        for (String[] x : f) if (x[0].equals("sentimento")) semMomento = false;
        confere(semMomento, "\"tô ansioso\" (sentimento do momento) não vira lembrança");
        confere(tem(Lembrancas.extrairSimples("meu cachorro se chama Thor"), "pessoa", "O cachorro do Josias se chama Thor"), "meu/minha certo");
        confere(tem(Lembrancas.extrairSimples("eu não gosto de calor"), "gosto", "Josias não gosta de calor"), "não gosta");
        confere(tem(Lembrancas.extrairSimples("eu moro em Içara e trabalho numa loja"), "rotina", "Josias mora em Içara"), "onde mora");
        confere(Lembrancas.extrairSimples("eu te amo demais, Safira").isEmpty(), "\"te amo\" é sobre ela, não vira fato");
        confere(Lembrancas.extrairSimples("você gosta de rock?").isEmpty(), "pergunta não vira fato");
        confere(Lembrancas.extrairSimples("e se eu gostasse de pagode").isEmpty(), "hipótese não vira fato");
        confere(Lembrancas.extrairSimples("o gosto do café tá estranho").isEmpty(), "\"o gosto\" (substantivo) não conta");

        // aprender sem API: guarda, não duplica, e a nova conta
        confere(Lembrancas.aprender("Eu adoro Arctic Monkeys. Minha irmã se chama Júlia.", "Que legal!", false, hoje) == 2, "duas lembranças novas");
        confere(Lembrancas.aprender("eu ADORO arctic monkeys!!", "", false, hoje + 1) == 0, "repetida não entra de novo");
        confere(Lembrancas.aprender("oi", "", false, hoje) == 0, "fala curta: nada");
        byte[] cru = Files.readAllBytes(Lembrancas.arquivoTeste.toPath());
        confere(!new String(cru, StandardCharsets.ISO_8859_1).contains("Monkeys") && cru[0] == 'J', "arquivo cifrado (sem texto claro)");
        confere(Lembrancas.todas().size() == 2, "duas no caderno");

        // aprender com a API: o modelo separa os fatos; muda N atualiza; duvida N guarda a dúvida; lixo cai na regra simples
        List<List<org.json.JSONObject>> pedidos = new ArrayList<>();
        Lembrancas.modelo = msgs -> { pedidos.add(msgs); return "gosto: Josias toca violão desde os 15 anos\n- pessoa: O melhor amigo do Josias é o Caio\nNADA"; };
        confere(Lembrancas.aprender("toco violão desde os 15, meu melhor amigo é o Caio", "massa", true, hoje + 2) == 2, "API: dois fatos");
        String pedido = pedidos.get(0).get(1).getString("content");
        confere(pedido.contains("Hoje é ") && pedido.contains("Josias disse: toco violão") && pedido.contains("Lembranças:\n1. "), "pedido leva data, fala e lembranças numeradas");
        Lembrancas.modelo = msgs -> "NADA";
        confere(Lembrancas.aprender("me conta uma piada aí, rapidinho", "", true, hoje + 2) == 0, "API: NADA");
        Lembrancas.modelo = msgs -> "não sei do que você está falando";
        confere(Lembrancas.aprender("eu odeio segunda-feira de manhã", "", true, hoje + 2) == 1, "API fora do formato: vale a regra simples");
        Lembrancas.modelo = msgs -> null;
        confere(Lembrancas.aprender("eu curto muito ficção científica", "", true, hoje + 2) == 1, "API falhou: vale a regra simples");

        // contradição: mudança de vida atualiza, contradição clara vira dúvida (sem acusar)
        Lembrancas.modelo = msgs -> {
            String u = msgs.get(1).optString("content");
            int i = u.indexOf(". A irmã do Josias");
            String n = i > 0 ? u.substring(i - 1, i) : "9";
            return "duvida " + n + ": Josias disse que não tem irmã";
        };
        Lembrancas.aprender("eu não tenho irmã nenhuma, sou filho único", "", true, hoje + 3);
        Lembrancas.Caderno c = Lembrancas.carregar();
        confere(c.duvidas.size() == 1 && c.duvidas.get(0).antes.equals("A irmã do Josias se chama Júlia")
                && c.duvidas.get(0).agora.equals("Josias disse que não tem irmã"), "dúvida guardada com antes e agora");
        String txt = Lembrancas.texto(new ArrayList<>(), Lembrancas.duvidasVivas(c, hoje + 4), hoje + 4);
        confere(txt.contains("pergunte com jeito, sem acusar"), "dúvida vai como pergunta, não acusação");
        confere(Lembrancas.duvidasVivas(c, hoje + 3 + Lembrancas.DIAS_DUVIDA + 1).isEmpty(), "dúvida some depois de uns dias");
        Lembrancas.modelo = msgs -> {
            String u = msgs.get(1).optString("content");
            int i = u.indexOf(". Josias adora Arctic");
            return "muda " + u.substring(i - 1, i) + ": Josias enjoou de Arctic Monkeys";
        };
        int antes = Lembrancas.todas().size();
        Lembrancas.aprender("enjoei de Arctic Monkeys, não aguento mais", "", true, hoje + 5);
        boolean mudou = false;
        for (Lembrancas.Lembranca l : Lembrancas.todas()) if (l.texto.equals("Josias enjoou de Arctic Monkeys.") && l.dia == hoje + 5) mudou = true;
        confere(mudou && Lembrancas.todas().size() == antes, "mudança de vida troca a lembrança, sem duplicar");

        // usar: só o que interessa ao assunto, e mais quanto maior a intimidade
        c = Lembrancas.carregar();
        List<Lembrancas.Lembranca> sobreViolao = Lembrancas.escolher(c, "bora tocar um violão hoje?", 0, false, hoje + 6);
        confere(!sobreViolao.isEmpty() && sobreViolao.get(0).texto.contains("violão"), "assunto violão: a do violão vem primeiro");
        List<Lembrancas.Lembranca> deCabeca = Lembrancas.escolher(c, "qual a capital da França", 0, false, hoje + 6);
        confere(!deCabeca.isEmpty() && deCabeca.size() <= Lembrancas.maxItens(0) && deCabeca.get(0).tipo.equals("pessoa"),
                "fora do assunto e pouca intimidade: umas poucas de cabeça, pessoa primeiro");
        confere(Lembrancas.escolher(c, "qual a capital da França", -250, false, hoje + 6).isEmpty(), "com ódio: nada de cabeça");
        confere(Lembrancas.escolher(c, "qual a capital da França", 600, false, hoje + 6).size() >= 3, "com intimidade ela lembra da vida dele mesmo fora do assunto");
        confere(Lembrancas.orcamento(900, false) > Lembrancas.orcamento(0, false) && Lembrancas.orcamento(0, false) > Lembrancas.orcamento(-300, false),
                "mais intimidade, mais lembrança no prompt");
        confere(Lembrancas.orcamento(1000, true) <= 300, "modelos do celular: no máximo 300 caracteres");
        Lembrancas.Caderno muitas = new Lembrancas.Caderno();
        for (int i = 0; i < 80; i++) Lembrancas.juntar(muitas, "gosto", "Josias gosta da banda número " + i + " " + Integer.toString(i * 7919, 36), hoje);
        int total = 0;
        for (Lembrancas.Lembranca l : Lembrancas.escolher(muitas, "banda", 1000, false, hoje)) total += l.texto.length() + 16;
        confere(total <= Lembrancas.orcamento(1000, false) && total > 0, "respeita o limite de tamanho: " + total);
        Lembrancas.Caderno plano = new Lembrancas.Caderno();
        Lembrancas.juntar(plano, "plano", "Josias tem prova de cálculo amanhã", hoje);
        confere(Lembrancas.escolher(plano, "oi, tudo bem?", 0, false, hoje + 1).size() == 1, "plano recente: no dia seguinte ela lembra");
        confere(Lembrancas.escolher(plano, "oi, tudo bem?", 0, false, hoje + Lembrancas.DIAS_PLANO + 1).isEmpty(), "plano de \"amanhã\" vencido: some");
        confere(Lembrancas.texto(Lembrancas.escolher(plano, "oi", 0, false, hoje + 1), new ArrayList<>(), hoje + 1).contains("(contou ontem)"), "com quando ele contou");

        Lembrancas.Caderno vida = new Lembrancas.Caderno();
        String[][] dele = {{"vida", "Josias tem 18 anos"}, {"vida", "Faz aniversário em 27 de setembro"},
                {"gosto", "Prefere Evangelion (1995) a Demon Slayer, que acha paia"}, {"pessoa", "A irmã do Josias se chama Júlia"},
                {"rotina", "Josias trabalha numa loja de materiais de construção"}, {"gosto", "Josias gosta de rock dos anos 2000"}};
        for (String[] x : dele) Lembrancas.juntar(vida, x[0], x[1], hoje);
        List<Lembrancas.Lembranca> sabe = Lembrancas.escolher(vida, "o que você sabe de mim?", 0, false, hoje + 10);
        confere(sabe.size() == dele.length, "\"o que você sabe de mim\": vão todas as principais, mesmo com pouca intimidade: " + sabe.size());
        confere(Lembrancas.escolher(vida, "quantos anos eu tenho?", 0, false, hoje + 10).get(0).texto.contains("18 anos"), "idade dele");
        List<Lembrancas.Lembranca> anime = Lembrancas.escolher(vida, "me indica um anime bom", 0, false, hoje + 10);
        boolean temEva = false;
        for (Lembrancas.Lembranca x : anime) if (x.texto.contains("Evangelion")) temEva = true;
        confere(temEva, "conversa de anime: o gosto de anime dele vai junto");
        String instr = Lembrancas.texto(sabe, new ArrayList<>(), hoje + 10);
        confere(instr.contains("traga isso naturalmente") && instr.contains("Nunca recite"), "instrução: usar com naturalidade, sem recitar");

        // vai no prompt, antes das regras de fala
        String bloco = Lembrancas.texto(sobreViolao, new ArrayList<>(), hoje + 6);
        String sistema = Personalidade.sistema("Você é a Safira.", 50, 100, bloco);
        confere(sistema.contains("O que você sabe do Josias") && sistema.contains("violão") && sistema.endsWith(Personalidade.FALA + " " + Personalidade.MARCA),
                "lembranças no prompt, regras no fim");
        confere(Personalidade.sistema("Você é a Safira.", 50, 100).equals(Personalidade.sistema("Você é a Safira.", 50, 100, "")), "sem lembrança, prompt igual");
        confere(!Personalidade.MARCA.contains("[conheci]") && Personalidade.MARCA.contains("pergunte"), "mentira com cuidado; sem marca [conheci]");

        // intimidade: lembrança nova sobe, dentro do teto do dia
        Personalidade.Laco l = new Personalidade.Laco();
        for (int i = 0; i < 10; i++) Personalidade.conhecer(l, 1);
        confere(l.intimidade == Personalidade.I_TETO_DIA, "conhecer tem teto por dia: " + l.intimidade);
        Personalidade.viver(l, 2, "oi", 1, false, false);
        Personalidade.conhecer(l, 2);
        confere(l.intimidade == Personalidade.I_TETO_DIA + Personalidade.I_DIA + Personalidade.I_CONHECER, "conversa do dia e fato novo somam");

        // tela: corrigir, apagar, anotar, esquecer
        Lembrancas.Lembranca primeira = Lembrancas.todas().get(0);
        confere(Lembrancas.editar(primeira.id, "  josias ama café forte  ") && Lembrancas.carregar().achar(primeira.id).texto.equals("Josias ama café forte."), "editar");
        confere(Lembrancas.apagar(primeira.id) && Lembrancas.carregar().achar(primeira.id) == null, "apagar");
        confere(Lembrancas.anotar("Josias joga futebol às quintas") && !Lembrancas.anotar("josias joga futebol as quintas"), "anotar à mão, sem duplicar");
        Lembrancas.esquecerTudo();
        confere(Lembrancas.todas().isEmpty(), "esquecer tudo");

        // só fato duradouro e frase inteira (os do print do Josias, 28/12)
        String[] ruins = {"Josias não está fazendo nada agora.", "Josias gosta de coisas que eu é sempre tão fofo.",
                "Josias gosta de e tá sempre junto.", "Josias estava apaixonado.", "Josias e Safira se desentenderam um.",
                "Josias gosta de tudo nele.", "Josias tá com sono", "Josias pediu para abrir o YouTube", "Josias tá vendo um filme hoje"};
        for (String r : ruins) confere(!Lembrancas.fatoBom("vida", r), "não guarda: " + r);
        String[] bons = {"Josias tem 18 anos.", "Faz aniversário em 27 de setembro.", "Prefere Evangelion (1995) a Demon Slayer, que acha paia.",
                "Josias acha bom ter alguém por perto para conversar sempre.", "A irmã do Josias se chama Júlia", "Josias mora em Içara",
                "Josias está namorando a Ana", "Josias anda de skate nos fins de semana", "Josias não gosta de calor"};
        for (String b : bons) confere(Lembrancas.fatoBom("gosto", b), "guarda: " + b);
        confere(Lembrancas.fatoBom("plano", "Josias tem prova de cálculo amanhã"), "plano com dia relativo vale");

        // faxina: o que já estava guardado errado sai, a escrita por ele fica, repetida vira uma
        File arqF = Lembrancas.arquivoTeste;
        Lembrancas.esquecerTudo();
        Lembrancas.Caderno velho = new Lembrancas.Caderno();
        for (String r : ruins) Lembrancas.juntar(velho, "vida", r, hoje);
        for (String b : bons) Lembrancas.juntar(velho, "gosto", b, hoje);
        Lembrancas.Lembranca dele1 = Lembrancas.juntar(velho, "vida", "Josias tá com saudade da vó Maria", hoje);
        dele1.manual = true;
        Lembrancas.Lembranca rep = new Lembrancas.Lembranca(velho.proximo++, "vida", "Josias mora em Içara, SC.", hoje + 1);
        velho.itens.add(rep);  // repetida (a regra antiga deixava passar pela ordem)
        Lembrancas.Lembranca planoVelho = Lembrancas.juntar(velho, "plano", "Josias tem prova de física amanhã", hoje - 20);
        velho.faxina = 0;  // caderno de antes desta versão
        Lembrancas.guardar(velho);
        List<Lembrancas.Lembranca> limpas = Lembrancas.todas();
        boolean semRuim = true, temDele = false;
        int idade = 0;  // quantas falam de Içara
        for (Lembrancas.Lembranca x : limpas) {
            for (String r : ruins) if (x.texto.equals(Lembrancas.limparFato(r))) semRuim = false;
            if (x.texto.contains("vó Maria")) temDele = true;
            if (x.texto.contains("Içara")) idade++;
            if (x.texto.contains("física")) semRuim = false;
        }
        confere(semRuim, "faxina tira as momentâneas, as quebradas e o plano vencido");
        confere(temDele, "faxina não mexe na que ele escreveu na tela");
        confere(idade == 1, "faxina junta repetidas: " + idade);
        confere(limpas.size() == bons.length + 1, "sobram as boas: " + limpas.size());
        confere(Lembrancas.carregar().faxina == Lembrancas.FAXINA, "faxina marcada (não roda de novo)");
        confere(planoVelho != null, "plano velho foi guardado antes da faxina");
        Lembrancas.esquecerTudo();

        // aprender com a API: o que vier do momento ou quebrado não entra; "muda" não passa por cima do que ele escreveu
        Lembrancas.modelo = msgs -> "vida: Josias não está fazendo nada agora\nsentimento: Josias estava apaixonado\ngosto: Josias gosta de e tá sempre junto\ngosto: Josias gosta de lasanha";
        confere(Lembrancas.aprender("tô de boa aqui, sem fazer nada, adoro lasanha", "", true, hoje) == 1, "API: só o fato duradouro entra");
        confere(Lembrancas.anotar("Josias torce para o Criciúma"), "anotar à mão");
        Lembrancas.modelo = msgs -> {
            String u = msgs.get(1).optString("content");
            int i = u.indexOf(". Josias torce");
            return "muda " + u.substring(i - 1, i) + ": Josias torce para o Avaí";
        };
        Lembrancas.aprender("eu torço pro time da cidade, o Criciúma não", "", true, hoje + 1);
        boolean ficouDele = false;
        for (Lembrancas.Lembranca x : Lembrancas.todas()) if (x.texto.equals("Josias torce para o Criciúma.") && x.manual) ficouDele = true;
        confere(ficouDele, "\"muda\" do modelo não troca a que ele escreveu");
        Lembrancas.esquecerTudo();
        Lembrancas.arquivoTeste = arqF;

        // poda: no máximo MAXIMO
        Lembrancas.Caderno cheio = new Lembrancas.Caderno();
        for (int i = 0; i < Lembrancas.MAXIMO + 20; i++) Lembrancas.juntar(cheio, "vida", "Fato " + Integer.toString(i * 104729 + 7, 36) + " xq" + i, hoje + i);
        confere(cheio.itens.size() == Lembrancas.MAXIMO && cheio.achar(1) == null, "guarda no máximo " + Lembrancas.MAXIMO + ", sai a mais velha");
        confere(Lembrancas.Caderno.de(cheio.json()).itens.size() == Lembrancas.MAXIMO, "caderno ida e volta em JSON");
        confere(Lembrancas.quando(10, 10).equals("hoje") && Lembrancas.quando(9, 10).equals("ontem") && Lembrancas.quando(0, 90).equals("há 3 meses"), "quando");
        confere(Lembrancas.data(20437).startsWith("15/12/2025, segunda"), "data com dia da semana: " + Lembrancas.data(20437));

        // arquivo corrompido: o caderno vem vazio, mas o arquivo ilegível é guardado e não some na próxima gravação
        File arq = Lembrancas.arquivoTeste;
        Files.write(arq.toPath(), new byte[]{1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20});
        confere(Lembrancas.todas().isEmpty(), "arquivo corrompido: caderno vazio, sem travar");
        confere(temIlegivel(arq), "arquivo corrompido fica guardado (.ilegivel)");
        confere(Lembrancas.aprender("eu adoro pizza de calabresa", "", false, hoje + 3) == 1, "depois do corrompido, volta a guardar");
        confere(temIlegivel(arq), "o ilegível continua lá depois de gravar");

        System.out.println(falhas == 0 ? "TesteLembrancas: tudo certo" : "TesteLembrancas: " + falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }
}
