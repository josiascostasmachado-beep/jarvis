package com.josias.jarvis.cerebro;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Teste fora do celular: o gerador de poses da Safira. Catálogo do Hugging Face, linha de comando do sd-cli (img2img
 *  com LCM e TAESD), prompt com a aparência dela e a descrição dela, progresso dos passos, a marca [pose:nome|descrição]
 *  tirada da fala (mesmo quebrada no streaming) e o pedido dele reconhecido. Rodar: app/testes/teste_caixa.sh. */
public class TesteGeradorImagem {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        long total = 0;
        for (GeradorImagem.Arquivo f : GeradorImagem.ARQUIVOS) {
            confere(ModeloLocal.urlConfiavel(f.url) && f.sha256.length() == 64 && f.bytes > 0, "arquivo do Hugging Face com sha256: " + f.id);
            total += f.bytes;
        }
        confere("1,9 GB".equals(GeradorImagem.tamanho()), "tamanho do download: " + GeradorImagem.tamanho());

        String p = GeradorImagem.prompt("azul", "sitting on the bed, pajamas, smiling");
        confere(p.contains("navy blue hair") && p.contains("sitting on the bed, pajamas, smiling") && p.endsWith("<lora:lcm-lora-sdv1-5:1>"),
                "prompt: aparência + descrição dela + LCM");
        confere(GeradorImagem.prompt("rosa", "x").contains("pink hair"), "prompt com o cabelo rosa");
        confere(!GeradorImagem.prompt("azul", "a <lora:outro:1> b").contains("<lora:outro"), "descrição não injeta outro LoRA");

        File pasta = new File("/dados/gerador");
        List<String> args = GeradorImagem.argumentos("/lib/libsd_cli.so", pasta, "P", new File(pasta, "base.png"), new File(pasta, "saida.png"),
                512, 768, 0.6f, 42, 4);
        String l = String.join(" ", args);
        confere(args.get(0).equals("/lib/libsd_cli.so") && l.contains("-i /dados/gerador/base.png") && l.contains("--strength 0.60")
                && l.contains("--sampling-method lcm") && l.contains("--taesd /dados/gerador/taesd.safetensors")
                && l.contains("-m /dados/gerador/anything-v5.q8_0.gguf") && l.contains("-W 512 -H 768") && l.contains("-o /dados/gerador/saida.png"),
                "argumentos do sd-cli: " + l);
        confere(args.get(args.indexOf("-p") + 1).equals("P"), "prompt vai num argumento só (sem shell)");

        int[] ps = GeradorImagem.passo("  |==========>                     | 3/8 - 12.34s/it");
        confere(ps != null && ps[0] == 3 && ps[1] == 8, "progresso do passo");
        confere(GeradorImagem.passo("loading model from anything-v5.q8_0.gguf") == null, "linha comum não é passo");

        String[] nd = GeradorImagem.lerMarca("Na cama|sitting on the bed, pajamas");
        confere("Na cama".equals(nd[0]) && "sitting on the bed, pajamas".equals(nd[1]), "marca com nome e descrição");
        nd = GeradorImagem.lerMarca("waving, smiling");
        confere("Pose nova".equals(nd[0]) && "waving, smiling".equals(nd[1]), "marca só com a descrição");

        confere(GeradorImagem.pedidoDeCriar("faz uma pose sentada de pijama"), "pedido: faz uma pose");
        confere(GeradorImagem.pedidoDeCriar("cria uma foto sua na praia"), "pedido: cria uma foto");
        confere(GeradorImagem.pedidoDeCriar("quero uma pose nova"), "pedido: pose nova");
        confere(!GeradorImagem.pedidoDeCriar("põe o pijama"), "trocar de roupa não é criar");
        confere(!GeradorImagem.pedidoDeCriar("faz um café"), "frase comum não é pedido");

        // a marca sai da fala (mesmo quebrada em pedaços) e vira pedido; pedido dele conta como dele, sem pedido é dela
        List<String[]> pedidos = new ArrayList<>();
        List<Boolean> delas = new ArrayList<>();
        GeradorImagem.aoPedirTeste = (x, dela) -> { pedidos.add(x); delas.add(dela); };
        StringBuilder fala = new StringBuilder();
        Personalidade.Filtro f = new Personalidade.Filtro(fala::append);
        GeradorImagem.ouviu("faz uma pose sentada na cama");
        for (String pedaco : new String[]{"Tá bom, já vou desenhar ", "[pose:Na cama|sitting on the be", "d, pajamas, smiling, soft light]", " Espera um pouquinho."})
            f.pedaco(pedaco);
        f.fim();
        confere(!fala.toString().contains("[") && !fala.toString().contains("pajamas") && fala.toString().contains("Espera um pouquinho"),
                "a marca não é falada: " + fala);
        confere(pedidos.size() == 1 && "Na cama".equals(pedidos.get(0)[0]) && pedidos.get(0)[1].equals("sitting on the bed, pajamas, smiling, soft light"),
                "a marca vira pedido de pose");
        confere(pedidos.size() == 1 && !delas.get(0), "depois do pedido dele, a pose é dele");
        GeradorImagem.aoPedirTeste = null;

        System.out.println(falhas == 0 ? "TesteGeradorImagem: tudo certo" : "TesteGeradorImagem: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
