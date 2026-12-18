package com.josias.jarvis.cerebro;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;

/** Teste fora do celular dos caminhos aprendidos: guardar o que deu certo (sem as voltas erradas), repetir direto na
 *  segunda vez, voltar a explorar quando a tela mudou, aprender com as correções, lacuna da busca, privacidade e o
 *  "abre o Brave e o YouTube Music" indo direto para o site. Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteCaminhos {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static Controle.No no(String tipo, String texto, int x, int y) { return new Controle.No(tipo, texto, x, y, false, false, false); }
    static Controle.No campoVazio(String texto, int x, int y) { return new Controle.No("campo", texto, x, y, true, false, false); }

    /** Celular de mentira com pacote por tela e "voltar" de verdade. */
    static class Celular extends TesteAgente.Celular {
        final java.util.Map<String, String> pacoteDaTela = new java.util.HashMap<>();
        final Deque<String> pilha = new ArrayDeque<>();
        void ir(String tela) { if (!tela.equals(atual)) pilha.push(atual); atual = tela; pacote = pacoteDaTela.getOrDefault(tela, pacote); }
        @Override public boolean tocar(int x, int y) {
            feito.add("tocar " + x + "," + y);
            for (Controle.No n : lerNos()) if (Math.abs(n.x - x) <= 5 && Math.abs(n.y - y) <= 5) {
                String prox = vai.get(atual + "|" + n.texto);
                if (prox != null) ir(prox);
                return true;
            }
            return true;
        }
        @Override public boolean digitar(String t) { feito.add("digitar " + t); String p = vai.get(atual + "|digitar"); if (p != null) ir(p); return true; }
        @Override public boolean voltar() { feito.add("voltar"); if (!pilha.isEmpty()) { atual = pilha.pop(); pacote = pacoteDaTela.getOrDefault(atual, pacote); } return true; }
        @Override public boolean home() { feito.add("home"); ir("home"); return true; }
        @Override public boolean abrir(String p) { feito.add("abrir " + p); for (java.util.Map.Entry<String, String> e : pacoteDaTela.entrySet()) if (e.getValue().equals(p) && vai.containsKey("abrir|" + p)) { ir(vai.get("abrir|" + p)); return true; } pacote = p; return true; }
    }

    static Celular celularBrave(boolean sugestaoNova) {
        Celular c = new Celular();
        c.pacoteDaTela.put("home", "com.miui.home");
        c.pacoteDaTela.put("brave", "com.brave.browser");
        c.pacoteDaTela.put("favoritos", "com.brave.browser");
        c.pacoteDaTela.put("busca", "com.brave.browser");
        c.pacoteDaTela.put("ytm", "com.brave.browser");
        c.pacote = "com.miui.home";
        c.telas.put("home", new ArrayList<>(Arrays.asList(no("botao", "Brave", 200, 1500), no("botao", "Câmera", 800, 1500), no("texto", "12:30", 500, 50))));
        c.telas.put("brave", new ArrayList<>(Arrays.asList(campoVazio("Pesquisar ou digitar endereço", 500, 150), no("botao", "Favoritos", 300, 800), no("botao", "Abas", 900, 150))));
        c.telas.put("favoritos", new ArrayList<>(Arrays.asList(no("texto", "Nenhum favorito ainda", 500, 500), no("botao", "Organizar", 900, 100))));
        c.telas.put("busca", new ArrayList<>(Arrays.asList(no("campo", "music.youtube.com", 500, 150),
                sugestaoNova ? no("botao", "Ir", 900, 1900) : no("botao", "music.youtube.com - YouTube Music", 500, 300))));
        c.telas.put("ytm", new ArrayList<>(Arrays.asList(no("texto", "YouTube Music", 500, 100), no("botao", "Início", 200, 1900), no("botao", "Explorar", 500, 1900))));
        c.vai.put("home|Brave", "brave");
        c.vai.put("brave|Favoritos", "favoritos");
        c.vai.put("brave|digitar", "busca");
        c.vai.put("busca|music.youtube.com - YouTube Music", "ytm");
        c.vai.put("busca|Ir", "ytm");
        c.atual = "home";
        return c;
    }

    static Cerebro cerebro(Celular cel, TesteAgente.Amb amb, TesteAgente.Roteiro m) {
        Cerebro cb = new Cerebro(amb, cel, null, m);
        cb.agente().ritmoPct = 0;
        return cb;
    }

    public static void main(String[] a) throws Exception {
        File arq = File.createTempFile("caminhos", ".json");
        arq.delete();
        Caminhos.arquivoTeste = arq;
        try {
            aprenderERepetir(arq);
            telaMudou();
            correcoes();
            lacuna();
            privacidade(arq);
            falhasEsquecem();
            parecidos();
            rotaBrave();
            comandosDeVoz();
        } finally {
            arq.delete();
            Caminhos.arquivoTeste = null;
        }
        System.out.println(falhas == 0 ? "TUDO CERTO (caminhos)" : falhas + " FALHA(S) (caminhos)");
        if (falhas > 0) System.exit(1);
    }

    static final String PEDIDO = "agente: entra no YouTube Music pelo Brave";

    /** 1ª vez explora (com uma volta errada); 2ª vez repete direto, sem perguntar ao modelo a cada tela. */
    static void aprenderERepetir(File arq) {
        Caminhos.esquecerTudo();
        Celular cel = celularBrave(false);
        TesteAgente.Amb amb = new TesteAgente.Amb();
        TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList(
                "{\"acao\":\"tocar\",\"indice\":1}",                                   // Brave
                "{\"acao\":\"tocar\",\"indice\":2}",                                   // Favoritos (errado)
                "{\"acao\":\"voltar\"}",
                "{\"acao\":\"digitar\",\"texto\":\"music.youtube.com\",\"indice\":1}",
                "{\"acao\":\"tocar\",\"indice\":2}",                                   // a sugestão
                "{\"acao\":\"concluir\",\"resposta\":\"Abri o YouTube Music no Brave.\",\"sucesso\":true}"));
        Cerebro cb = cerebro(cel, amb, m);
        String r = cb.agente().executar(PEDIDO);
        confere(r.startsWith("Abri o YouTube Music no Brave.") && r.contains("Guardei o caminho"), "1ª vez: explora, conclui e avisa que guardou: " + r);
        confere(m.recebido.size() == 6, "1ª vez: 6 perguntas ao modelo (" + m.recebido.size() + ")");
        Caminhos.Achado g = Caminhos.achar(PEDIDO);
        confere(g != null, "o caminho ficou guardado");
        List<String> desc = new ArrayList<>();
        if (g != null) for (Caminhos.Passo p : g.caminho.passos) desc.add(p.descrever());
        confere(desc.equals(Arrays.asList("tocar em \"Brave\"", "digitar \"music.youtube.com\" no campo \"Pesquisar ou digitar endereço\"",
                "tocar em \"music.youtube.com - YouTube Music\"")), "sem a volta errada pelos Favoritos: " + desc);
        confere(arq.exists(), "gravou o arquivo dos caminhos");

        // 2ª vez: mesmo pedido, dito de outro jeito
        cel = celularBrave(false);
        amb = new TesteAgente.Amb();
        m = new TesteAgente.Roteiro();
        m.respostas.add("{\"acao\":\"concluir\",\"resposta\":\"Pronto, YouTube Music aberto.\",\"sucesso\":true}");
        cb = cerebro(cel, amb, m);
        r = cb.agente().executar("Safira, agente: entra no YouTube Music pelo Brave por favor");
        confere(r.equals("Pronto, YouTube Music aberto."), "2ª vez conclui (sem avisar de novo): " + r);
        confere(m.recebido.size() == 1, "2ª vez: uma pergunta só ao modelo, no fim (" + m.recebido.size() + ")");
        confere(cel.feito.equals(Arrays.asList("tocar 200,1500", "tocar 500,150", "digitar music.youtube.com", "tocar 500,300")),
                "2ª vez: os passos certos direto, sem Favoritos: " + cel.feito);
        confere(m.recebido.size() == 1 && m.recebido.get(0).contains("Você já repetiu todos os passos") && m.recebido.get(0).contains("YouTube Music"),
                "o modelo só confere a tela final");
        Caminhos.Caminho c = Caminhos.achar(PEDIDO).caminho;
        confere(c.usos == 2, "contou mais um uso (" + c.usos + ")");
    }

    /** A sugestão mudou de nome: repete até onde dá e o modelo segue com o caminho como guia; o caminho novo fica guardado. */
    static void telaMudou() {
        Celular cel = celularBrave(true);
        TesteAgente.Amb amb = new TesteAgente.Amb();
        TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList("{\"acao\":\"tocar\",\"indice\":2}", "{\"acao\":\"concluir\",\"resposta\":\"Abri.\",\"sucesso\":true}"));
        Cerebro cb = cerebro(cel, amb, m);
        String r = cb.agente().executar(PEDIDO);
        confere(r.startsWith("Abri."), "tela mudou: conclui com a ajuda do modelo: " + r);
        confere(cel.feito.equals(Arrays.asList("tocar 200,1500", "tocar 500,150", "digitar music.youtube.com", "tocar 900,1900")), "repetiu 3 passos e o modelo tocou em Ir: " + cel.feito);
        confere(m.recebido.size() == 2 && m.recebido.get(0).contains("não deu para fazer nesta tela") && m.recebido.get(0).contains("CAMINHO QUE JÁ DEU CERTO"),
                "o modelo recebe o aviso e o caminho como guia");
        Caminhos.Caminho c = Caminhos.achar(PEDIDO).caminho;
        confere(c.passos.size() == 3 && c.passos.get(2).texto.equals("Ir"), "o caminho foi atualizado (último passo: " + c.passos.get(c.passos.size() - 1).texto + ")");
    }

    /** Ela não conseguiu; ele ensinou por voz ("toca em Favoritos") e disse "deu certo": o caminho fica no pedido original. */
    static void correcoes() {
        Caminhos.esquecerTudo();
        Celular cel = celularBrave(false);
        TesteAgente.Amb amb = new TesteAgente.Amb();
        TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList("{\"acao\":\"tocar\",\"indice\":1}", "{\"acao\":\"concluir\",\"resposta\":\"Não achei os favoritos.\",\"sucesso\":false}"));
        Cerebro cb = cerebro(cel, amb, m);
        String original = "agente: abre os favoritos do Brave";
        String r = cb.agente().executar(original);
        confere(r.equals("Não achei os favoritos.") && Caminhos.achar(original) == null, "não deu certo: nada guardado ainda");
        r = cb.processar("toca em Favoritos");
        confere(r.startsWith("Pronto"), "correção por voz: " + r);
        r = cb.processar("Safira, deu certo");
        confere(r.startsWith("Guardei o caminho") && r.contains("2 passos"), "\"deu certo\" guarda: " + r);
        Caminhos.Achado g = Caminhos.achar(original);
        confere(g != null && g.caminho.passos.size() == 2 && g.caminho.passos.get(1).texto.equals("Favoritos"), "o caminho do pedido original tem a correção");
        confere(cb.comandoDeCaminho("deu certo") == null, "\"deu certo\" sem nada sendo ensinado vai para a conversa");

        // correção que é outro pedido do agente: entra na mesma tentativa
        Caminhos.esquecerTudo();
        cel = celularBrave(false); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList(
                "{\"acao\":\"tocar\",\"indice\":1}", "{\"acao\":\"concluir\",\"resposta\":\"Travei.\",\"sucesso\":false}",
                "{\"acao\":\"digitar\",\"texto\":\"music.youtube.com\",\"indice\":1}", "{\"acao\":\"tocar\",\"indice\":2}",
                "{\"acao\":\"concluir\",\"resposta\":\"Agora foi.\",\"sucesso\":true}"));
        cb = cerebro(cel, amb, m);
        cb.agente().executar("agente: coloca o YouTube Music no Brave");
        r = cb.agente().executar("agente: digita music.youtube.com na barra e entra");
        confere(m.recebido.get(2).contains("CORRIGE OU CONTINUA O ANTERIOR") && m.recebido.get(2).contains("coloca o YouTube Music no Brave"), "o modelo sabe que é correção do pedido anterior");
        g = Caminhos.achar("agente: coloca o YouTube Music no Brave");
        confere(g != null && g.caminho.passos.size() == 3, "o pedido original aprendeu os 3 passos (" + (g == null ? 0 : g.caminho.passos.size()) + ")");

        // pedido de outro app logo depois não é correção
        Caminhos.Tentativa t1 = Caminhos.comecar("agente: abre o Brave e procura receita", "x", 1000);
        Caminhos.falhou(t1, 1000);
        Caminhos.Tentativa t2 = Caminhos.comecar("agente: abre o WhatsApp e lê a última mensagem", "x", 2000);
        confere(t1 != t2, "pedido de outro app começa outra tentativa");
        Caminhos.Tentativa t3 = Caminhos.comecar("agente: toca em enviar", "x", 2000 + Caminhos.JANELA_CORRECAO_MS + 1);
        confere(t3 != t2, "depois de 5 minutos não é mais correção");
        Caminhos.fechar();
    }

    /** "procura furadeira" ensina "procura parafuso": o texto da busca vem do pedido novo. */
    static void lacuna() {
        Caminhos.esquecerTudo();
        TesteAgente.Celular cel = TesteAgente.celularML();
        TesteAgente.Amb amb = new TesteAgente.Amb();
        TesteAgente.Roteiro m = new TesteAgente.Roteiro();
        m.respostas.addAll(Arrays.asList("{\"acao\":\"abrir_app\",\"app\":\"Mercado Livre\"}", "{\"acao\":\"digitar\",\"texto\":\"furadeira\",\"indice\":1}",
                "{\"acao\":\"concluir\",\"resposta\":\"Achei furadeiras.\",\"sucesso\":true}"));
        Cerebro cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        cb.agente().executar("procura furadeira no mercado livre");
        cel = TesteAgente.celularML(); amb = new TesteAgente.Amb(); m = new TesteAgente.Roteiro();
        m.respostas.add("{\"acao\":\"concluir\",\"resposta\":\"Achei parafusos.\",\"sucesso\":true}");
        cb = new Cerebro(amb, cel, null, m); cb.agente().ritmoPct = 0;
        String r = cb.agente().executar("procura parafuso no mercado livre");
        confere(r.equals("Achei parafusos.") && cel.feito.equals(Arrays.asList("abrir com.mercadolibre", "tocar 500,200", "digitar parafuso")) && m.recebido.size() == 1,
                "o caminho da furadeira serve para o parafuso: " + cel.feito);
        Caminhos.Achado g = Caminhos.achar("procura parafuso no mercado livre");
        confere(g != null && "parafuso".equals(g.lacuna), "a lacuna vem do pedido novo");
        confere(Caminhos.achar("procura parafuso na shopee") == null, "outro app não usa esse caminho");
    }

    /** Texto de mensagem e conteúdo de campo preenchido não ficam guardados; senha nunca vira passo. */
    static void privacidade(File arq) throws Exception {
        Caminhos.esquecerTudo();
        Caminhos.Tentativa t = Caminhos.comecar("manda oi pro João no zap", "com.whatsapp", 5000);
        Caminhos.Passo p = Caminhos.digitacao(t, "oi meu amor, tudo bem com você?", campoVazio("Mensagem", 400, 1900), false);
        confere("livre".equals(p.acao) && p.digitado.isEmpty() && !p.lacuna, "texto de mensagem não fica guardado");
        Controle.No preenchido = new Controle.No("campo", "meu endereço é rua tal 123", 500, 500, false, false, false);
        confere(Caminhos.toque(Acao.TOCAR, preenchido, 1000, 2000).texto.isEmpty(), "tocar num campo preenchido não guarda o conteúdo");
        Controle.No senha = new Controle.No("campo", "Senha", 500, 600, true, false, true);
        confere(Caminhos.toque(Acao.TOCAR, senha, 1000, 2000) == null && Caminhos.digitacao(t, "x", senha, false) == null, "campo de senha nunca vira passo");
        t.anotar(1, p, 5000);
        t.anotar(2, Caminhos.toque(Acao.TOCAR, preenchido, 1000, 2000), 5000);
        Caminhos.acertou(t, null, 5000);
        String gravado = new String(Files.readAllBytes(arq.toPath()), "UTF-8");
        confere(!gravado.contains("oi meu amor") && !gravado.contains("rua tal"), "o arquivo não tem a mensagem nem o campo");
        Caminhos.Passo url = Caminhos.digitacao(null, "Music.YouTube.com", null, false);
        confere("music.youtube.com".equals(url.digitado), "endereço de site fica guardado");
    }

    /** Um caminho que falha duas vezes seguidas é esquecido. */
    static void falhasEsquecem() {
        Caminhos.esquecerTudo();
        Caminhos.Tentativa t = Caminhos.comecar("agente: abre a câmera frontal", "com.miui.home", 1);
        t.anotar(1, Caminhos.abrirApp("Câmera"), 1);
        Caminhos.acertou(t, null, 1);
        for (int i = 0; i < 2; i++) {
            Caminhos.Tentativa u = Caminhos.comecar("agente: abre a câmera frontal", "com.miui.home", 10 + i);
            u.guia = Caminhos.achar("agente: abre a câmera frontal").caminho;
            Caminhos.falhou(u, 10 + i);
            Caminhos.fechar();
        }
        confere(Caminhos.achar("agente: abre a câmera frontal") == null, "duas falhas seguidas apagam o caminho");
        Caminhos.Tentativa v = Caminhos.comecar("agente: abre a câmera frontal", "com.miui.home", 20);
        v.anotar(1, Caminhos.abrirApp("Câmera"), 20);
        Caminhos.acertou(v, null, 20);
        confere(Caminhos.quantos() == 1, "guardado de novo");
        String r = new Cerebro(new TesteAgente.Amb(), new TesteAgente.Celular(), null, new TesteAgente.Roteiro()).processar("Safira, esquece os caminhos que você aprendeu");
        confere(r.contains("esqueci os 1 caminhos") || r.contains("esqueci"), "\"esquece os caminhos\": " + r);
        confere(Caminhos.quantos() == 0, "apagou tudo");
    }

    static void parecidos() {
        confere(Caminhos.parecidos("abre o YouTube Music no Brave", "Safira, pode abrir o youtube music dentro do Brave por favor"), "mesmo pedido dito de outro jeito");
        confere(!Caminhos.parecidos("abre o WhatsApp e lê a última mensagem", "abre o Instagram e lê a última mensagem"), "outro app não é parecido");
        confere(Caminhos.limpo("Safira, você pode abrir o Brave por favor").equals("abre o brave"), "limpa nome, cortesia e o \"pode\": " + Caminhos.limpo("Safira, você pode abrir o Brave por favor"));
    }

    /** "abre o Brave e o YouTube Music dentro do Brave" agora abre o site direto, sem o agente procurar na tela inicial. */
    static void rotaBrave() {
        String[][] casos = {
                {"abre o Brave e o YouTube Music dentro do Brave", "https://music.youtube.com"},
                {"Safira, abrir o Brave e o YouTube Music dentro do Brave", "https://music.youtube.com"},
                {"abre o Brave e entra no YouTube Music", "https://music.youtube.com"},
                {"pode abrir o Brave e depois o YouTube Music", "https://music.youtube.com"},
                {"abre o Brave e entra no g1.globo.com", "https://g1.globo.com"},
                {"abre o YouTube Music dentro do Brave", "https://music.youtube.com"},
        };
        for (String[] c : casos) {
            Router.Rota r = Router.classificar(c[0]);
            String nome = r.parametros.containsKey("nome_app") ? r.parametros.get("nome_app") : c[0].replaceFirst("(?i)^abre ", "");
            Abertura.Pedido p = Abertura.interpretar(nome);
            confere(r.nome.equals("acao:abrir_app") && p.site && p.url.equals(c[1]) && p.navegador.equals("brave"), c[0] + " -> " + r.nome + " " + p);
        }
        confere(Router.classificar("abre o Brave e procura furadeira").nome.equals("acao:agente"), "\"abre o Brave e procura X\" continua no agente");
        confere(Router.classificar("abre o Brave").nome.equals("acao:abrir_app") && !Abertura.interpretar("o Brave").site, "\"abre o Brave\" continua abrindo o app");
    }

    static void comandosDeVoz() {
        String[] aprende = {"deu certo", "Safira, deu certo", "isso, aprende esse caminho", "guarda esse caminho", "funcionou", "pronto, aprende isso"};
        for (String s : aprende) confere(Cerebro.APRENDE_CAMINHO.matcher(Texto.normalizar(s)).find(), "aprende: " + s);
        String[] nao = {"deu certo a viagem?", "me lembra de comprar pão", "aprende inglês comigo"};
        for (String s : nao) confere(!Cerebro.APRENDE_CAMINHO.matcher(Texto.normalizar(s)).find(), "não é aprender caminho: " + s);
        confere(Cerebro.ESQUECE_CAMINHOS.matcher(Texto.normalizar("esquece os caminhos")).find(), "esquece os caminhos");
    }
}
