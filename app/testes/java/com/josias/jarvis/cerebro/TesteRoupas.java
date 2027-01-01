package com.josias.jarvis.cerebro;

import java.io.File;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.util.List;

/** Teste fora do celular: as roupas do corpo inteiro da Safira. Adicionar, renomear, apagar, nomes sem repetir; pedido
 *  por voz ("põe o pijama", "troca de roupa", "quais roupas você tem?") sem pegar frases comuns; [roupa:nome] na fala
 *  dela; pijama sozinho à noite e a escolha dele valendo; o recorte do fundo liso. Rodar: app/testes/teste_caixa.sh. */
public class TesteRoupas {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) throws Exception {
        File pasta = Files.createTempDirectory("roupas").toFile();
        Roupas.pastaTeste = pasta;
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 30, 15, 0);
        Identidade.modoTeste = Identidade.SAFIRA;
        byte[] png = {1, 2, 3};

        confere(Roupas.atual() == null && !Roupas.temAlguma(), "sem roupas: nada aparece");
        confere(Roupas.atenderPedido("põe o pijama") != null && Roupas.atenderPedido("põe o pijama").contains("Adicionar roupa"),
                "pedir roupa sem nenhuma: ela explica onde pôr");
        String dia = Roupas.adicionar("Dia a dia", png);
        String praia = Roupas.adicionar("Biquíni de praia", png);
        String pij = Roupas.adicionar("Pijama", png);
        confere("Pijama".equals(Roupas.atual().nome), "a última adicionada fica vestida");
        String rep = Roupas.adicionar("pijama", png);
        confere("Dia a dia".equals(dia) && "pijama 2".equals(rep), "nomes não repetem: " + rep);
        confere(Roupas.lista().size() == 4, "4 roupas guardadas");
        confere(Roupas.apagar("pijama 2") && Roupas.lista().size() == 3, "apagar tira da lista");
        confere("Biquíni de praia".equals(Roupas.atual().nome), "apagar a vestida volta para a última de dia: " + Roupas.atual().nome);

        // de dia, o pijama escolhido agora vale; na noite seguinte entra o pijama; de manhã, a de dia
        confere(Roupas.vestir("Dia a dia") && "Dia a dia".equals(Roupas.atual().nome), "vestir pelo nome");
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 30, 23, 0);
        confere("Pijama".equals(Roupas.atual().nome), "à noite o pijama entra sozinho");
        Roupas.vestir("Biquíni de praia");
        confere("Biquíni de praia".equals(Roupas.atual().nome), "à noite, a escolha dele vale");
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 31, 2, 0);
        confere("Biquíni de praia".equals(Roupas.atual().nome), "madrugada é a mesma noite");
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 31, 9, 0);
        confere("Biquíni de praia".equals(Roupas.atual().nome), "de manhã volta a última de dia");
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 31, 22, 30);
        Roupas.setPijamaANoite(false);
        confere("Biquíni de praia".equals(Roupas.atual().nome), "com o pijama à noite desligado, não troca");
        Roupas.setPijamaANoite(true);
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 31, 15, 0);

        // pela voz
        String r = Roupas.atenderPedido("Safira, põe o pijama");
        confere(r != null && r.contains("Pijama") && "Pijama".equals(Roupas.atual().nome), "\"põe o pijama\": " + r);
        r = Roupas.atenderPedido("veste o biquíni");
        confere(r != null && "Biquíni de praia".equals(Roupas.atual().nome), "\"veste o biquíni\" acha \"Biquíni de praia\"");
        r = Roupas.atenderPedido("troca de roupa");
        confere(r != null && !"Biquíni de praia".equals(Roupas.atual().nome), "\"troca de roupa\" passa para outra: " + r);
        r = Roupas.atenderPedido("quais roupas você tem?");
        confere(r != null && r.contains("Dia a dia") && r.contains("Pijama"), "lista as roupas: " + r);
        r = Roupas.atenderPedido("que roupa você tá usando?");
        confere(r != null && r.startsWith("Tô de"), "diz a roupa de agora: " + r);
        confere(Roupas.atenderPedido("coloca música") == null && Roupas.atenderPedido("abre o whatsapp") == null
                && Roupas.atenderPedido("muda o volume") == null && Roupas.atenderPedido("tira um print") == null,
                "frases comuns não viram troca de roupa");
        Roupas.renomear("Dia a dia", "Casual");
        confere(Roupas.lista().stream().anyMatch(x -> x.nome.equals("Casual")), "renomear");
        Roupas.atenderPedido("põe a casual");
        confere("Casual".equals(Roupas.atual().nome), "o nome novo vale por voz");

        // a marca dela
        Roupas.escolhaDela("pijama");
        confere("Pijama".equals(Roupas.atual().nome), "[roupa:pijama] troca");
        Roupas.escolhaDela("vestido de festa");
        confere("Pijama".equals(Roupas.atual().nome), "roupa que não existe é ignorada");
        confere(Roupas.noSistema().contains("[roupa:"), "ela sabe das roupas no sistema");

        // o arquivo some ao apagar
        List<Roupas.Roupa> l = Roupas.lista();
        File img = Roupas.imagem(l.get(0));
        Roupas.apagar(l.get(0).nome);
        confere(!img.exists(), "apagar tira a imagem");

        // recorte do fundo liso: figura escura no meio de um fundo cinza
        int w = 60, h = 90; int[] px = new int[w * h];
        for (int i = 0; i < px.length; i++) px[i] = 0xFFDDDDDD;
        for (int y = 20; y < 80; y++) for (int x = 20; x < 40; x++) px[y * w + x] = 0xFF223366;
        int n = RecorteFundo.recortar(px, w, h);
        confere(n > 0 && (px[0] >>> 24) == 0 && (px[50 * w + 30] >>> 24) == 255, "o fundo liso fica transparente e a figura fica");
        int[] cx = RecorteFundo.caixa(px, w, h);
        confere(cx[0] <= 20 && cx[2] >= 40 && cx[0] >= 15 && cx[2] <= 45, "corta as sobras em volta: " + java.util.Arrays.toString(cx));
        int[] ruido = new int[w * h];
        java.util.Random rnd = new java.util.Random(1);
        for (int i = 0; i < ruido.length; i++) ruido[i] = 0xFF000000 | rnd.nextInt(0xFFFFFF);
        confere(RecorteFundo.recortar(ruido, w, h) == 0, "fundo que não é liso: não mexe");
        int[] trans = new int[w * h];
        confere(RecorteFundo.recortar(trans, w, h) == 0, "já transparente: não mexe");

        // as roupas que vêm com o app: entram uma vez, com o dia a dia vestido; apagada não volta
        File p2 = Files.createTempDirectory("roupas2").toFile();
        Roupas.pastaTeste = p2;
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 30, 15, 0);
        java.util.function.Function<String, byte[]> assets = c -> c.startsWith("corpo/") ? new byte[]{9} : null;
        confere(Roupas.instalarPadrao(assets) == 3 && Roupas.lista().size() == 3, "três roupas do app instaladas");
        confere("Dia a dia".equals(Roupas.atual().nome), "o dia a dia vem vestido");
        confere(Roupas.lista().get(0).rosa != null && Roupas.imagem(Roupas.atual()).getName().equals("padrao_dia_a_dia.webp"),
                "tem a versão rosa, e o cabelo azul usa a azul");
        Roupas.agoraTeste = LocalDateTime.of(2026, 12, 30, 23, 0);
        confere("Pijama".equals(Roupas.atual().nome), "à noite, o pijama do app");
        Roupas.apagar("Biquíni");
        confere(!new File(p2, "padrao_biquini.webp").exists() && !new File(p2, "padrao_biquini_rosa.webp").exists(), "apagar tira azul e rosa");
        confere(Roupas.instalarPadrao(assets) == 0 && Roupas.lista().size() == 2, "a apagada não volta");
        confere(Roupas.atenderPedido("põe o biquíni") == null || !"Biquíni".equals(Roupas.atual().nome), "sem o biquíni, não veste");

        // a troca de cor no celular: cabelo azul vira rosa; a roupa da mesma cor acompanha; olhos, pele e jeans ficam
        int W = 40, H = 100; int[] fig = new int[W * H];
        java.util.function.BiConsumer<int[], Integer> pinta = (q, cor) -> { for (int y = q[1]; y < q[3]; y++) for (int x = q[0]; x < q[2]; x++) fig[y * W + x] = cor; };
        pinta.accept(new int[]{5, 0, 35, 38}, 0xFF1E3CC8);   // cabelo azul (com o contorno escuro separando do biquíni)
        pinta.accept(new int[]{12, 4, 28, 15}, 0xFFF0C8AA);  // rosto
        pinta.accept(new int[]{15, 9, 18, 11}, 0xFF2850DC);  // olho azul
        pinta.accept(new int[]{12, 15, 28, 40}, 0xFFF0C8AA); // corpo
        pinta.accept(new int[]{12, 40, 28, 50}, 0xFF23468E); // biquíni azul
        pinta.accept(new int[]{12, 60, 28, 90}, 0xFF3D4E73); // jeans
        confere("azul".equals(CorCabelo.corDoCabelo(fig, W, H)), "acha o cabelo azul");
        int[] rosa = CorCabelo.trocar(fig, W, H, "rosa", true);
        float hc = CorCabelo.hsv(rosa[20 * W + 8])[0], hb = CorCabelo.hsv(rosa[45 * W + 20])[0];
        confere(CorCabelo.dif(hc, CorCabelo.ROSA) < 0.05f && CorCabelo.dif(hb, CorCabelo.ROSA) < 0.05f, "cabelo e biquíni ficam rosa");
        confere(rosa[10 * W + 16] == fig[10 * W + 16] && rosa[20 * W + 20] == fig[20 * W + 20] && rosa[70 * W + 20] == fig[70 * W + 20],
                "olho, pele e jeans ficam como estão");
        int[] soCabelo = CorCabelo.trocar(fig, W, H, "rosa", false);
        confere(soCabelo[45 * W + 20] == fig[45 * W + 20], "com a roupa fora, o biquíni fica azul");
        confere("rosa".equals(CorCabelo.corDoCabelo(rosa, W, H)), "a versão rosa é vista como rosa");
        int[] volta = CorCabelo.trocar(rosa, W, H, "azul", true);
        confere(CorCabelo.dif(CorCabelo.hsv(volta[20 * W + 8])[0], CorCabelo.AZUL) < 0.05f, "e volta para azul");
        int[] semCor = new int[W * H];
        for (int i = 0; i < semCor.length; i++) semCor[i] = (i % W > 5 && i % W < 35) ? 0xFF2A2A2A : 0;
        confere(CorCabelo.corDoCabelo(semCor, W, H) == null, "cabelo preto: sem troca");

        // toda imagem nova ganha as duas versões
        File p3 = Files.createTempDirectory("roupas3").toFile();
        Roupas.pastaTeste = p3;
        Roupas.preparar = (b, junto) -> new byte[][]{b, new byte[]{7}};
        Roupas.adicionar("Praia", new byte[]{1});
        Roupas.Roupa pr = Roupas.lista().get(0);
        confere(pr.rosa != null && new File(p3, pr.rosa).exists(), "roupa nova já vem com a versão rosa");
        Roupas.preparar = null;
        Roupas.adicionar("Antiga", new byte[]{1});
        Roupas.preparar = (b, junto) -> new byte[][]{b, new byte[]{8}};
        confere(Roupas.completarVariantes() == 1 && Roupas.lista().stream().allMatch(x -> x.rosa != null), "as antigas ganham a rosa que faltava");
        Roupas.preparar = (b, junto) -> new byte[][]{b, null};
        Roupas.adicionar("Preto", new byte[]{1});
        confere(Roupas.completarVariantes() == 0 && Roupas.completarVariantes() == 0, "sem cabelo colorido: tenta uma vez só");
        Roupas.preparar = null;

        // o que ela está vestindo: descrição guardada, usada na resposta e no sistema; as do app já sabem
        File p4 = Files.createTempDirectory("roupas4").toFile();
        Roupas.pastaTeste = p4;
        Roupas.instalarPadrao(c -> c.startsWith("corpo/") ? new byte[]{9} : null);
        Roupas.vestir("Dia a dia");
        String qual = Roupas.atenderPedido("o que você está vestindo?");
        confere(qual != null && qual.contains("jaqueta preta") && qual.contains("jeans"), "diz a roupa de verdade: " + qual);
        confere(Roupas.noSistema().contains("jaqueta preta de capuz") && Roupas.noSistema().contains("de verdade"), "o sistema diz o que ela veste");
        Roupas.descrever = f -> "Estou usando: vestido vermelho de alcinha e sandália.";
        Roupas.adicionar("Festa", new byte[]{1});
        confere(Roupas.completarDescricoes() >= 0 && "vestido vermelho de alcinha e sandália".equals(Roupas.atual().descricao),
                "imagem nova é olhada e a descrição fica limpa: " + Roupas.atual().descricao);
        Roupas.descrever = null;
        Roupas.setDescricao("Festa", "vestido preto");
        confere("vestido preto".equals(Roupas.atual().descricao), "ele corrige a descrição");
        {
            Roupas.Roupa rr = new Roupas.Roupa("X", "x.png", "x_rosa.png", "biquíni azul e chinelo azul", true);
            confere("biquíni azul e chinelo azul".equals(Roupas.descricaoAgora(rr)), "cabelo azul: descrição como está");
        }
        confere("azul".equals(CorCabelo.coresDaRoupa(fig, W, H)) || CorCabelo.coresDaRoupa(fig, W, H).startsWith("azul"),
                "sem modelo que veja, as cores da roupa: " + CorCabelo.coresDaRoupa(fig, W, H));

        // a descrição dele vence a que ela olha; a roupa do app tem descrição mesmo antes da abertura; a visão vira fato
        Roupas.descrever = f -> "vestido verde";
        confere(Roupas.completarDescricoes(true) >= 0 && "vestido preto".equals(Roupas.lista().stream().filter(x -> x.nome.equals("Festa")).findFirst().get().descricao),
                "olhar de novo não troca a descrição que ele escreveu");
        Roupas.descrever = null;
        confere(Roupas.descricaoAgora(new Roupas.Roupa("Pijama", "padrao_pijama.webp", null)).contains("estrelinhas"), "roupa do app: descrição sem esperar");
        confere("jaqueta preta aberta, camiseta branca".equals(CorAndroid.roupaDaVisao("TELA: ilustração\n500,500 | imagem | moça anime\nROUPA: jaqueta preta aberta, camiseta branca")),
                "da resposta da visão sai a linha ROUPA");
        confere("moça de biquíni rosa".equals(CorAndroid.roupaDaVisao("TELA: x\n500,500 | imagem | moça de biquíni rosa")), "sem ROUPA, o item da imagem");

        // o ruivo: terceira cor, igual às outras
        int[] ruiva = CorCabelo.trocar(fig, W, H, "ruivo", true);
        confere(CorCabelo.dif(CorCabelo.hsv(ruiva[20 * W + 8])[0], CorCabelo.RUIVO) < 0.05f && "ruivo".equals(CorCabelo.corDoCabelo(ruiva, W, H)),
                "cabelo ruivo e reconhecido como ruivo");
        confere(CorCabelo.dif(CorCabelo.hsv(CorCabelo.trocar(ruiva, W, H, "rosa", true)[20 * W + 8])[0], CorCabelo.ROSA) < 0.05f, "do ruivo vai para rosa");
        confere(ruiva[10 * W + 16] == fig[10 * W + 16] && ruiva[70 * W + 20] == fig[70 * W + 20], "olho e jeans ficam no ruivo");
        confere("ruivo".equals(RostoSafira.corPedida("muda seu cabelo para ruivo")) && "ruivo".equals(RostoSafira.corPedida("fica ruiva"))
                && "rosa".equals(RostoSafira.corPedida("cabelo rosa")) && "azul".equals(RostoSafira.corPedida("volta pro azul")), "acha a cor pedida");
        File p5 = Files.createTempDirectory("roupas5").toFile();
        Roupas.pastaTeste = p5;
        Roupas.preparar = (b, junto) -> new byte[][]{b, new byte[]{7}, new byte[]{8}};
        Roupas.adicionar("Ruiva", new byte[]{1});
        Roupas.Roupa rv = Roupas.lista().get(0);
        confere(rv.ruivo != null && new File(p5, rv.ruivo).exists() && rv.rosa != null, "roupa nova vem com rosa e ruivo");
        Roupas.preparar = (b, junto) -> new byte[][]{b, new byte[]{7}};
        Roupas.adicionar("Velha", new byte[]{1});  // como as de antes: só azul e rosa
        Roupas.preparar = (b, junto) -> new byte[][]{b, new byte[]{7}, new byte[]{8}};
        confere(Roupas.completarVariantes() == 1 && Roupas.lista().stream().allMatch(x -> x.ruivo != null), "as de antes ganham o ruivo");
        Roupas.preparar = null;
        // as do app de antes do ruivo (padrao 1) ganham o ruivo dos assets
        File p6 = Files.createTempDirectory("roupas6").toFile();
        Roupas.pastaTeste = p6;
        Files.write(new File(p6, "padrao_biquini.webp").toPath(), new byte[]{9});
        Files.write(new File(p6, "roupas.json").toPath(), "{\"padrao\":1,\"lista\":[{\"nome\":\"Biquíni\",\"arquivo\":\"padrao_biquini.webp\"}]}".getBytes("UTF-8"));
        Roupas.instalarPadrao(c -> c.startsWith("corpo/") ? new byte[]{9} : null);
        confere(Roupas.lista().get(0).ruivo != null && Roupas.lista().size() == 1, "as do app ganham o ruivo sem voltar as apagadas");

        // enquanto ela olha uma imagem nova (a API pode levar 90 s), a lista e a troca de roupa não esperam
        {
            File p7 = Files.createTempDirectory("roupas7").toFile();
            Roupas.pastaTeste = p7;
            Roupas.adicionar("Antiga", new byte[]{1});
            java.util.concurrent.CountDownLatch solta = new java.util.concurrent.CountDownLatch(1), entrou = new java.util.concurrent.CountDownLatch(1);
            Roupas.descrever = f -> { entrou.countDown(); try { solta.await(); } catch (InterruptedException e) { } return "vestido amarelo"; };
            Roupas.preparar = (b, junto) -> { try { solta.await(); } catch (InterruptedException e) { } return new byte[][]{b, new byte[]{7}, new byte[]{8}}; };
            Thread nova = new Thread(() -> Roupas.adicionar("Nova", new byte[]{1}));
            nova.start();
            Thread olhar = new Thread(() -> Roupas.completarDescricoes(true));
            olhar.start();
            entrou.await(5, java.util.concurrent.TimeUnit.SECONDS);  // ela está olhando a "Antiga" (a API demora)
            Thread.sleep(300);
            long t0 = System.nanoTime();
            boolean vestiu = Roupas.vestir("Antiga");
            int qtd = Roupas.lista().size();
            String atual = Roupas.atual() == null ? null : Roupas.atual().nome;
            long ms = (System.nanoTime() - t0) / 1_000_000;
            confere(ms < 500 && vestiu && "Antiga".equals(atual) && qtd == 1, "lista e vestir não travam enquanto a imagem nova é preparada e olhada (" + ms + " ms)");
            solta.countDown();
            nova.join(5000); olhar.join(5000);
            confere(Roupas.lista().size() == 2 && Roupas.lista().stream().anyMatch(x -> x.nome.equals("Nova") && x.ruivo != null),
                    "depois a roupa nova entra com as cores");
            Roupas.descrever = null; Roupas.preparar = null;
        }

        // o rosto e o corpo são o corpo dela: nada de "imagem", "tela" ou "desenho" no que ela lê de si
        {
            String t = (RostoSafira.ilustracao() + Roupas.noSistema() + RostoSafira.CORPO_REAL_CURTO).toLowerCase(java.util.Locale.ROOT);
            String semRegra = t.replace(RostoSafira.CORPO_REAL.toLowerCase(java.util.Locale.ROOT), "").replace(RostoSafira.CORPO_REAL_CURTO.toLowerCase(java.util.Locale.ROOT), "");
            confere(t.contains("corpo de verdade") && t.contains("nunca diga") && !semRegra.contains("ilustra") && !semRegra.contains("imagem do seu corpo")
                    && !semRegra.contains("na tela do josias ("), "ela trata o rosto e o corpo como o corpo dela");
        }

        Identidade.modoTeste = null;
        System.out.println(falhas == 0 ? "TesteRoupas: tudo certo" : "TesteRoupas: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
