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
        confere(tem(f, "sentimento", "Josias estava ansioso"), "sentimento");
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
        confere(sobreViolao.size() == 1 && sobreViolao.get(0).texto.contains("violão"), "assunto violão: só a do violão");
        confere(Lembrancas.escolher(c, "qual a capital da França", 0, false, hoje + 6).isEmpty(), "assunto sem relação e pouca intimidade: nenhuma");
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
        confere(Lembrancas.texto(Lembrancas.escolher(plano, "oi", 0, false, hoje + 1), new ArrayList<>(), hoje + 1).contains("(contou ontem)"), "com quando ele contou");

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
