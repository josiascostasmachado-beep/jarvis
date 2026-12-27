package com.josias.jarvis.cerebro;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Teste fora do celular dos padrões (pedido do Jorge 25/12): o pedido de sempre roda por uma sequência fixa, sem IA,
 *  confere a tela no fim, e se parar anota onde e por quê e o agente continua dali. Também o "abre o Brave" no meio do
 *  trabalho (que virou Mercado Livre) e a autoanálise criando padrão dos pedidos repetidos. Rodar: app/testes/teste_caixa.sh. */
public class TestePadroes {
    static int falhas = 0;

    static void confere(boolean ok, String o) {
        System.out.println((ok ? "ok    " : "FALHOU ") + o);
        if (!ok) falhas++;
    }

    /** Brave com o YouTube Music: biblioteca com as playlists, e a playlist "rock" aberta. */
    static class Celular extends TesteAgente.Celular {
        final List<String> urls = new ArrayList<>();
        boolean semRock;
        @Override public boolean abrirUrl(String url, String pacote) {
            urls.add(url + " @" + pacote);
            this.pacote = pacote == null ? "com.brave.browser" : pacote;
            atual = semRock ? "vazia" : "biblioteca";
            return true;
        }
    }

    static Celular celular() {
        Celular c = new Celular();
        c.telas.put("home", new ArrayList<>(Arrays.asList(TesteAgente.no("botao", "Brave", 300, 1500))));
        c.telas.put("biblioteca", new ArrayList<>(Arrays.asList(
                TesteAgente.no("texto", "Biblioteca", 500, 150), TesteAgente.no("botao", "Rock Clássico", 500, 600),
                TesteAgente.no("botao", "rock", 500, 800), TesteAgente.no("texto", "Playlist • Jorge", 500, 840))));
        c.telas.put("playlist", new ArrayList<>(Arrays.asList(
                TesteAgente.no("texto", "rock", 500, 300), TesteAgente.no("botao", "Ordem aleatória", 300, 700), TesteAgente.no("botao", "Reproduzir", 700, 700))));
        c.telas.put("vazia", new ArrayList<>(Arrays.asList(TesteAgente.no("texto", "Faça login", 500, 500), TesteAgente.no("botao", "Fazer login", 500, 700))));
        c.vai.put("biblioteca|rock", "playlist");
        return c;
    }

    public static void main(String[] a) throws Exception {
        File pad = File.createTempFile("padroes", ".json"); pad.delete();
        File fal = File.createTempFile("padroes_falhas", ".json"); fal.delete();
        File cam = File.createTempFile("caminhos", ".json"); cam.delete();
        File ata = File.createTempFile("padroes_atalhos", ".json"); ata.delete();
        Padroes.arquivoTeste = pad; Padroes.arquivoFalhasTeste = fal; Caminhos.arquivoTeste = cam; Padroes.arquivoAtalhosTeste = ata;
        try {
            reconhecer();
            rodar();
            noMeio();
            aprender();
            braveSemConteudo();
        } finally {
            pad.delete(); fal.delete(); cam.delete();
            Padroes.arquivoTeste = null; Padroes.arquivoFalhasTeste = null; Caminhos.arquivoTeste = null; Padroes.arquivoAtalhosTeste = null;
        }
        System.out.println(falhas == 0 ? "TUDO CERTO" : falhas + " FALHA(S)");
        if (falhas > 0) System.exit(1);
    }

    static void reconhecer() {
        String[] sim = {"abre minha playlist de rock", "Sexta-feira, abro minha playlist de rock", "Safira, toca a playlist de rock",
                "coloca minhas playlists de rock pra mim", "abre a lista de rock no YouTube Music", "Abre minha playlist de rock?"};
        for (String s : sim) { Padroes.Padrao p = Padroes.achar(s); confere(p != null && p.id.equals("playlist_rock"), "reconhece: " + s); }
        String[] nao = {"me lembra de abrir a playlist de rock amanhã", "não abre a playlist de rock", "abre o Mercado Livre",
                "toca um rock aí", "qual música de rock você gosta", "fecha a playlist de rock"};
        for (String s : nao) confere(Padroes.achar(s) == null, "não é o padrão: " + s);
    }

    /** Caso real 27/12: no Brave a acessibilidade só trazia a barra do navegador, sem a página. O agente chega pela imagem;
     *  ela guarda o link da playlist (lido na barra) e da próxima vez abre direto, sem precisar ver a página. */
    static void braveSemConteudo() {
        Padroes.esquecerAtalho("playlist_rock");
        Celular cel = celular();
        final String link = "music.youtube.com/playlist?list=PLrockDoJorge12345";
        cel.telas.put("biblioteca", new ArrayList<>(Arrays.asList(TesteAgente.no("texto", "A conexão é segura", 300, 100),
                TesteAgente.no("texto", "music.youtube.com/library/playlists", 500, 100), TesteAgente.no("botao", "Habilitar/Desabilitar Brave Shields", 900, 100))));
        cel.telas.put("playlist", new ArrayList<>(Arrays.asList(TesteAgente.no("texto", link, 500, 100), TesteAgente.no("botao", "Ver 2 guias", 900, 100))));
        final List<Boolean> web = new ArrayList<>();
        Controle comWeb = new Celular() {
            { telas.putAll(cel.telas); vai.putAll(cel.vai); }
            @Override public void webCompleto(boolean sim) { web.add(sim); }
        };
        Celular c2 = (Celular) comWeb;
        TesteAgente.Amb amb = new TesteAgente.Amb();
        TesteAgente.Roteiro m = new TesteAgente.Roteiro() {
            @Override public String responder(String sistema, String usuario, String imagem) {
                c2.atual = "playlist";  // o agente chegou pela imagem
                return "{\"acao\":\"concluir\",\"resposta\":\"Abri sua playlist de rock.\",\"sucesso\":true}";
            }
        };
        Cerebro cb = new Cerebro(amb, c2, null, m); cb.agente().ritmoPct = 0; cb.padroes().ritmoPct = 0;
        String r = cb.processar("abre minha playlist de rock");
        confere(r.contains("Guardei o link direto") && ("https://" + link).equals(Padroes.atalho("playlist_rock")), "aprende o link da playlist pela barra: " + r);
        confere(web.size() >= 2 && web.get(0) && !web.get(web.size() - 1), "pede a árvore completa da web e volta ao modo leve: " + web);

        // da próxima vez: abre o link direto e confere pela barra, sem ver a página e sem o modelo
        c2.urls.clear(); c2.feito.clear(); c2.atual = "home";
        m.recebido.clear();
        Celular c3 = new Celular() {
            @Override public boolean abrirUrl(String url, String pacote) { urls.add(url); this.pacote = "com.brave.browser"; atual = url.contains("list=") ? "playlist" : "biblioteca"; return true; }
        };
        c3.telas.putAll(c2.telas);
        TesteAgente.Roteiro m3 = new TesteAgente.Roteiro();
        cb = new Cerebro(new TesteAgente.Amb(), c3, null, m3); cb.padroes().ritmoPct = 0;
        r = cb.processar("Safira, abre minha playlist de rock");
        confere(r.startsWith("Pronto") && c3.urls.equals(Arrays.asList("https://" + link)) && m3.recebido.isEmpty() && c3.feito.isEmpty(),
                "com o link: abre direto, sem IA: " + r + " " + c3.urls);

        // link que não abre mais a playlist: esquece e faz o caminho de sempre
        Celular c4 = new Celular() {
            @Override public boolean abrirUrl(String url, String pacote) { urls.add(url); this.pacote = "com.brave.browser"; atual = url.contains("list=") ? "vazia" : "biblioteca"; return true; }
        };
        c4.telas.putAll(celular().telas); c4.vai.putAll(celular().vai);
        cb = new Cerebro(new TesteAgente.Amb(), c4, null, new TesteAgente.Roteiro()); cb.padroes().ritmoPct = 0;
        r = cb.processar("abre minha playlist de rock");
        confere(r.startsWith("Pronto") && c4.urls.size() == 2 && Padroes.atalho("playlist_rock") == null, "link velho: esquece e vai pela biblioteca: " + c4.urls);
    }

    static void rodar() {
        // dá certo: Brave na biblioteca, toca em "rock" (não em "Rock Clássico"), confere; sem perguntar ao modelo
        Celular cel = celular(); TesteAgente.Amb amb = new TesteAgente.Amb(); TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        Cerebro cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0; cb.padroes().ritmoPct = 0;
        String r = cb.processar("Sexta-feira, abro minha playlist de rock");
        confere(r.equals("Pronto, abri sua playlist de rock no YouTube Music."), "padrão deu certo: " + r);
        confere(cel.urls.size() == 1 && cel.urls.get(0).startsWith("https://music.youtube.com/library/playlists"), "abre a biblioteca do YouTube Music: " + cel.urls);
        confere(cel.feito.equals(Arrays.asList("tocar 500,800")), "toca em \"rock\" e não em \"Rock Clássico\" nem em Reproduzir: " + cel.feito);
        confere(m.recebido.isEmpty(), "sem IA: o modelo nem é chamado");
        confere(amb.passos.size() == 1 && amb.passos.get(0).contains("jeito de sempre") && amb.terminou, "a bolha mostra o padrão e volta ao normal");

        // "toca": também aperta Reproduzir
        cel = celular(); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        cb = new Cerebro(amb, cel, null, m); cb.padroes().ritmoPct = 0;
        r = cb.processar("toca minha playlist de rock");
        confere(cel.feito.equals(Arrays.asList("tocar 500,800", "tocar 700,700")) && m.recebido.isEmpty(), "\"toca\" aperta Reproduzir: " + cel.feito);

        // parou: sem a playlist na tela, anota onde e por quê e o agente continua com o contexto
        cel = celular(); cel.semRock = true; amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.add("{\"acao\":\"concluir\",\"resposta\":\"O YouTube Music pediu login.\",\"sucesso\":false}");
        cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0; cb.padroes().ritmoPct = 0;
        r = cb.processar("abre minha playlist de rock");
        confere(r.startsWith("O jeito de sempre parou no passo 2") && r.contains("não apareceu \"rock\"") && r.contains("pediu login"),
                "parou: diz o passo, o motivo e o que o agente fez: " + r);
        confere(m.recebido.size() == 1 && m.recebido.get(0).contains("Ele parou no passo 2") && m.recebido.get(0).contains("não abra outro app"),
                "o agente recebe o caminho fixo e onde parou");
        List<String> f = Padroes.falhasRecentes(System.currentTimeMillis(), 60_000);
        confere(f.size() == 1 && f.get(0).contains("playlist_rock") && f.get(0).contains("Faça login"), "a falha fica anotada com a tela: " + f);

        // o que o padrão não cobre continua como antes
        confere(Padroes.achar("abre o YouTube") == null, "pedido sem padrão segue o caminho de sempre");
    }

    static void noMeio() {
        confere(!AgenteTela.SISTEMA.contains("\"app\":\"Mercado Livre\""), "o exemplo do prompt não é mais o Mercado Livre");
        TesteAgente.Celular cel = TesteAgente.celularML(); TesteAgente.Amb amb = new TesteAgente.Amb(); TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        Cerebro cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        confere("youtube".equals(cb.agente().abrirDireto("Safira, abre o YouTube")) && cel.feito.contains("abrir com.google.android.youtube"),
                "\"abre o YouTube\" no meio: abre direto, sem o modelo: " + cel.feito);
        confere(cb.agente().abrirDireto("abre o Brave e entra no YouTube Music e procura rock") == null, "instrução comprida fica com o modelo");
        confere(cb.agente().abrirDireto("clica no carrinho") == null, "outra instrução fica com o modelo");

        // o modelo que copia o exemplo do prompt não abre nada
        cel = TesteAgente.celularML(); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList("{\"acao\":\"abrir_app\",\"app\":\"<nome do app que o pedido ou o usuário citou>\"}",
                "{\"acao\":\"concluir\",\"resposta\":\"ok\",\"sucesso\":false}"));
        cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        cb.processar("procura algo na tela");
        confere(cel.feito.isEmpty() && m.recebido.size() == 2 && m.recebido.get(1).contains("nome de verdade"), "exemplo copiado não abre app");
    }

    static void aprender() {
        // o agente já acertou 2 vezes o mesmo caminho; o pedido se repetiu no dia: vira padrão sem IA
        Caminhos.Passo abrir = Caminhos.abrirApp("YouTube");
        Caminhos.Passo bib = new Caminhos.Passo(); bib.acao = Acao.TOCAR; bib.texto = "Biblioteca";
        Caminhos.Caminho c = Caminhos.novo("abre a biblioteca do youtube", "com.launcher", new ArrayList<>(Arrays.asList(abrir, bib)), "", 1);
        c.usos = 3;
        Caminhos.Lista l = Caminhos.carregar(); l.itens.add(c); Caminhos.guardar(l);
        Padroes.Padrao p = Padroes.deCaminho(c, "abre a biblioteca do youtube");
        confere(p != null && p.passos.size() == 3 && p.passos.get(0).acao.equals("app") && p.passos.get(2).alvo.equals("biblioteca"), "caminho vira passos fixos");
        Caminhos.Passo lac = new Caminhos.Passo(); lac.acao = Acao.DIGITAR; lac.lacuna = true;
        Caminhos.Caminho comLacuna = Caminhos.novo("procura x", "", new ArrayList<>(Arrays.asList(lac)), "", 1);
        confere(Padroes.deCaminho(comLacuna, "procura x") == null, "caminho com texto que muda não vira padrão");

        Autoanalise.Dia d = new Autoanalise.Dia();
        d.repetidos.add(new Autoanalise.Repeticao("abre a biblioteca do youtube", 4));
        List<String> novos = Autoanalise.aprenderPadroes(d);
        confere(novos.size() == 1 && Padroes.achar("Safira, abre minha biblioteca do YouTube") != null, "autoanálise cria o padrão: " + novos);
        confere(Autoanalise.aprenderPadroes(d).isEmpty(), "não cria duas vezes");

        // o padrão aprendido roda sem IA
        TesteAgente.Celular cel = new TesteAgente.Celular();
        cel.telas.put("ml", new ArrayList<>(Arrays.asList(TesteAgente.no("botao", "Início", 200, 1900), TesteAgente.no("botao", "Biblioteca", 800, 1900))));
        TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        Cerebro cb = new Cerebro(new TesteAgente.Amb(), cel, null, m); cb.padroes().ritmoPct = 0;
        String r = cb.processar("abre a biblioteca do youtube");
        confere(r.startsWith("Pronto") && cel.feito.equals(Arrays.asList("abrir com.google.android.youtube", "tocar 800,1900")) && m.recebido.isEmpty(),
                "padrão aprendido roda sem o modelo: " + r + " " + cel.feito);
    }
}
