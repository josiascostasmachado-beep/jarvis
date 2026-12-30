package com.josias.jarvis.cerebro;

/** Teste fora do celular da "API fora do ar": quando a conversa pula a API e vai direto ao modelo do celular.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteQueda {
    /** API falsa: o código que ela devolve agora (200 responde "Oi da Luna"). */
    static volatile int codigo = 200;
    static volatile String retryAfter = null;
    static final java.util.concurrent.atomic.AtomicInteger pedidosApi = new java.util.concurrent.atomic.AtomicInteger();

    /** Modelo do celular falso: guarda o que recebeu. */
    static volatile boolean celularLigado = true, celularResponde = true;
    static volatile java.util.List<org.json.JSONObject> recebidoCelular;
    /** Erro do celular falso; "contexto": recusa pedido maior que {@link #cabeCelular} letras. */
    static volatile String erroCelular = "", modoCelular = "";
    static volatile int cabeCelular = Integer.MAX_VALUE, pedidosCelular = 0;

    static String conversar(Provedor api, java.util.List<org.json.JSONObject> m, java.util.List<org.json.JSONObject> curtas) {
        StringBuilder sb = new StringBuilder();
        Conversa.responder(api, true, m, () -> curtas, sb::append);
        return sb.toString();
    }

    static java.util.List<org.json.JSONObject> lista(String sistema, int trocas, String pergunta) {
        java.util.List<org.json.JSONObject> m = new java.util.ArrayList<>();
        m.add(Conversa.msg("system", sistema));
        for (int i = 0; i < trocas; i++) { m.add(Conversa.msg("user", "pergunta " + i + " " + "x".repeat(300))); m.add(Conversa.msg("assistant", "resposta " + i + " " + "y".repeat(300))); }
        m.add(Conversa.msg("user", pergunta));
        return m;
    }
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    public static void main(String[] a) {
        // o que conta como "caiu"
        confere(Conversa.contaComoQueda("timeout"), "tempo esgotado: caiu");
        confere(Conversa.contaComoQueda("Unable to resolve host \"api.experientiallabs.ai\": No address associated with hostname"), "sem internet: caiu");
        confere(Conversa.contaComoQueda("failed to connect to api.x/1.2.3.4 (port 443) after 10000ms"), "não conectou: caiu");
        confere(Conversa.contaComoQueda("HTTP 502: Bad Gateway"), "HTTP 502: caiu");
        confere(Conversa.contaComoQueda("HTTP 503"), "HTTP 503: caiu");
        confere(Conversa.contaComoQueda("HTTP 429 (espere 20 s)"), "HTTP 429: limite, conta");
        confere(!Conversa.contaComoQueda("HTTP 401: {\"error\":\"chave ruim\"}"), "chave errada (401): não é queda, tenta de novo na próxima");
        confere(!Conversa.contaComoQueda("HTTP 400 / sem extras: HTTP 400"), "pedido recusado (400): não é queda");
        confere(!Conversa.contaComoQueda(Provedor.PARCIAL + "timeout"), "resposta cortada no meio: não é queda");
        confere(!Conversa.contaComoQueda("a resposta veio sem texto"), "resposta sem texto: não é queda");
        confere(!Conversa.contaComoQueda("endereço da API inválido (confira se começa com https://)"), "URL errada: não é queda");
        confere(!Conversa.contaComoQueda(null), "deu certo: não é queda");

        // quanto tempo pula a API
        Conversa.Queda q = new Conversa.Queda();
        String u = "https://api.experientiallabs.ai/v1";
        long t = 1_000_000L, min = 60_000L;
        confere(!q.ativa(u, t), "sem falha: usa a API");
        q.falhou(u, "HTTP 401", t);
        confere(!q.ativa(u, t + 1), "chave errada não liga a queda");
        q.falhou(u, "timeout", t);
        confere(q.ativa(u, t + 1) && q.ativa(u, t + 2 * min - 1) && !q.ativa(u, t + 2 * min), "1ª queda: pula a API por 2 min");
        confere(!q.ativa("https://outra/v1", t + 1), "outra API (trocou na tela): tenta ela");
        q.falhou(u, "timeout", t + 2 * min);
        confere(q.ativa(u, t + 2 * min + 4 * min - 1) && !q.ativa(u, t + 6 * min), "2ª queda seguida: 4 min");
        for (int i = 0; i < 6; i++) q.falhou(u, "HTTP 503", t);
        confere(q.ativa(u, t + 10 * min - 1) && !q.ativa(u, t + 10 * min), "quedas seguidas param em 10 min");
        q.deuCerto(u);
        confere(!q.ativa(u, t + 1), "respondeu de novo: volta para a API na hora");
        q.falhou(u, "timeout", t);
        confere(!q.ativa(u, t + 2 * min), "depois de voltar, a próxima queda começa de novo em 2 min");
        q.limpar();
        q.falhou(u, "HTTP 429 (espere 45 s)", t);
        confere(q.ativa(u, t + 44_000) && !q.ativa(u, t + 45_000), "429: pula pelo tempo que ela pediu");
        q.limpar();
        q.falhou(u, "HTTP 429 (espere 5 s)", t);
        confere(q.ativa(u, t + 29_000) && !q.ativa(u, t + 30_000), "429 curto: pelo menos 30 s");
        q.falhou(u, "timeout", t);
        q.limpar();
        confere(!q.ativa(u, t + 1), "salvou a API de novo na tela: tenta já");

        confere(Provedor.CONEXAO_MAX_MS <= 10000 && Provedor.CONEXAO_MAX_MS < Provedor.TIMEOUT_MS, "conectar desiste em até 10 s (antes 30)");

        // o que cabe no contexto do modelo do celular (2048 tokens)
        java.util.List<org.json.JSONObject> pequena = lista("Você é a Safira.", 2, "oi");
        confere(Conversa.caberNoCelular(pequena, 120) == pequena, "prompt curto: vai como está");
        java.util.List<org.json.JSONObject> grande = lista("Você é a Safira.", 20, "e agora?");
        java.util.List<org.json.JSONObject> cabe = Conversa.caberNoCelular(grande, 120);
        int limite = Conversa.limiteCelular(120, 1.0), soma = 0;
        for (org.json.JSONObject m : cabe) soma += m.optString("content").length();
        confere(soma <= limite && cabe.size() < grande.size(), "histórico da API grande: corta para caber (" + soma + " <= " + limite + ")");
        confere(cabe.get(0).optString("content").equals("Você é a Safira.") && cabe.get(cabe.size() - 1).optString("content").equals("e agora?"),
                "fica o sistema e a pergunta");
        confere(cabe.get(1).optString("content").startsWith("pergunta 1"), "saem as trocas mais antigas primeiro");
        confere(grande.size() == 42, "a lista da API não muda");
        String sistemaEnorme = "COMECO " + "a".repeat(9000) + " REGRAS DE FALA";
        java.util.List<org.json.JSONObject> s2 = Conversa.caberNoCelular(lista(sistemaEnorme, 3, "oi"), 120);
        String sis = s2.get(0).optString("content");
        confere(s2.size() == 2 && sis.startsWith("COMECO") && sis.endsWith("REGRAS DE FALA") && sis.length() + 2 <= limite,
                "sistema enorme: fica o começo e as regras do fim");

        // conversa de verdade com uma API falsa (servidor no 127.0.0.1) e o modelo do celular falso
        com.sun.net.httpserver.HttpServer srv = null;
        try {
            srv = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
            srv.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> { Thread th = new Thread(r); th.setDaemon(true); return th; }));
            srv.createContext("/v1/chat/completions", h -> {
                h.getRequestBody().readAllBytes();
                pedidosApi.incrementAndGet();
                int c = codigo;
                if (c == -1) { try { Thread.sleep(8000); } catch (InterruptedException e) { } c = 200; }  // Luna travada
                String r = c == 200 ? "{\"choices\":[{\"message\":{\"content\":\"Oi da Luna\"}}]}" : "{\"error\":\"fora\"}";
                byte[] b = r.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                h.getResponseHeaders().add("Content-Type", "application/json");
                if (c == 429 && retryAfter != null) h.getResponseHeaders().add("Retry-After", retryAfter);
                h.sendResponseHeaders(c, b.length);
                try (java.io.OutputStream o = h.getResponseBody()) { o.write(b); }
            });
            srv.start();
            final long[] agora = {5_000_000L};
            Conversa.relogio = () -> agora[0];
            Conversa.celular = new Conversa.Celular() {
                public boolean disponivel() { return celularLigado; }
                public String erro() { return erroCelular; }
                public boolean tentar(java.util.List<org.json.JSONObject> m, int max, double t, Conversa.Pedacos s) {
                    recebidoCelular = m;
                    pedidosCelular++;
                    if (!celularResponde) { erroCelular = "ConnectException: Connection refused"; return false; }
                    if (Provedor.tamanho(m) > cabeCelular) {
                        erroCelular = "HTTP 400: {\"error\":{\"code\":400,\"message\":\"the request exceeds the available context size, try increasing it\",\"type\":\"exceed_context_size_error\"}}";
                        return false;
                    }
                    erroCelular = "";
                    s.pedaco("Oi do celular");
                    return true;
                }
            };
            Conversa.QUEDA.limpar();
            final int porta = srv.getAddress().getPort();
            Provedor luna = new Provedor("Luna", "http://127.0.0.1:" + porta + "/v1", "gpt-6-luna", "xpl_teste", "", "", "");
            java.util.List<org.json.JSONObject> daApi = lista("prompt grande da API", 10, "oi"), curtas = lista("prompt curto", 1, "oi");

            codigo = 200;
            confere(conversar(luna, daApi, curtas).equals("Oi da Luna") && Conversa.ultimo.startsWith("api:"), "Luna no ar: ela responde");

            codigo = 503;
            String r1 = conversar(luna, daApi, curtas);
            confere(r1.equals("A Luna não respondeu, então vou pelo modelo do celular. Oi do celular"), "Luna caiu (503): avisa e o celular responde [" + r1 + "]");
            confere(recebidoCelular == curtas, "o celular recebe o prompt curto, não o da API");
            int antes = pedidosApi.get();
            String r2 = conversar(luna, daApi, curtas);
            confere(r2.equals("Oi do celular") && pedidosApi.get() == antes, "logo depois: direto ao celular, sem esperar a Luna e sem repetir o aviso");

            codigo = 200;
            agora[0] += 2 * 60_000L;
            confere(conversar(luna, daApi, curtas).equals("Oi da Luna") && pedidosApi.get() == antes + 1, "2 min depois: volta à Luna sozinha");

            codigo = 429; retryAfter = "45";
            String r3 = conversar(luna, daApi, curtas);
            confere(r3.equals("A Luna pediu um tempo, então vou pelo modelo do celular. Oi do celular"), "limite (429): avisa de novo, já que a Luna tinha voltado [" + r3 + "]");
            antes = pedidosApi.get();
            agora[0] += 44_000L;
            confere(conversar(luna, daApi, curtas).equals("Oi do celular") && pedidosApi.get() == antes, "429: espera os 45 s que ela pediu");
            codigo = 200; agora[0] += 1_000L;
            confere(conversar(luna, daApi, curtas).equals("Oi da Luna"), "passou o tempo do 429: Luna de novo");

            codigo = 503; celularResponde = false;
            String r4 = conversar(luna, daApi, curtas);
            confere(r4.equals("A API não respondeu e não consegui falar com o modelo do celular: o servidor dele não está aceitando conexão."),
                    "os dois falharam: diz o motivo e não diz que vai pelo celular [" + r4 + "]");
            celularResponde = true;
            confere(conversar(luna, daApi, curtas).startsWith("A Luna não respondeu"), "o aviso fica para quando o celular responder de fato");

            // o servidor do celular recusa por contexto: corta pela metade e tenta de novo
            Conversa.QUEDA.limpar(); codigo = 503; pedidosCelular = 0;
            java.util.List<org.json.JSONObject> longa = lista("Você é a Safira. " + "p".repeat(4000), 8, "oi");
            cabeCelular = Conversa.limiteCelular(120, 1.0) - 200;
            String r6 = conversar(luna, daApi, Conversa.caberNoCelular(longa, 120));
            confere(r6.endsWith("Oi do celular") && pedidosCelular == 2, "não coube no celular: tenta mais curto e responde [" + r6 + "]");
            cabeCelular = 10; pedidosCelular = 0;
            String r7 = conversar(luna, daApi, curtas);
            confere(r7.contains("a conversa ficou grande demais para ele") && pedidosCelular == 2, "nem curto coube: diz o motivo [" + r7 + "]");
            cabeCelular = Integer.MAX_VALUE;
            confere(LlmLocal.motivo("HTTP 401: Invalid API Key").startsWith("a chave do servidor"), "motivo: chave errada");
            confere(LlmLocal.motivo("SocketTimeoutException: timeout").startsWith("ele demorou"), "motivo: tempo esgotado");

            Conversa.QUEDA.limpar(); celularLigado = false; codigo = 429; retryAfter = "20";
            String r5 = conversar(luna, daApi, curtas);
            confere(r5.contains("daqui a 20 segundos"), "sem modelo no celular e com limite: pede para perguntar daqui a pouco [" + r5 + "]");
            // Luna travada (depois de uma tarefa): quem esperava desiste e cancela; não fica preso nem conta como queda
            Conversa.QUEDA.limpar(); celularLigado = true; codigo = -1; recebidoCelular = null;
            final StringBuilder travada = new StringBuilder();
            Thread conversa = new Thread(() -> Conversa.responder(luna, true, daApi, () -> curtas, travada::append));
            long t0 = System.currentTimeMillis();
            conversa.start();
            Thread.sleep(500);
            Conversa.cancelar(conversa);
            conversa.join(5000);
            long levou = System.currentTimeMillis() - t0;
            confere(!conversa.isAlive() && levou < 4000, "Luna travada: cancelar solta a conversa na hora (" + levou + " ms)");
            confere(recebidoCelular == null && travada.length() == 0, "cancelada: ninguém fala nada depois");
            confere(!Conversa.QUEDA.ativa(luna.url, agora[0]), "cancelar não conta como Luna fora do ar");
            String reg = Provedor.registro();
            confere(reg.contains("falhou em") && reg.contains("HTTP 503") && reg.contains("HTTP 429") && reg.contains("respondeu em")
                    && reg.contains("cancelado depois de") && reg.contains("no último min"), "diagnóstico registra cada pedido à API");
            confere(Provedor.EM_VOO.get() == 0, "nenhum pedido fica contado como no ar");
            System.out.println(reg);
        } catch (Throwable e) { e.printStackTrace(); confere(false, "API falsa: " + e);
        } finally { if (srv != null) srv.stop(0); }
        Conversa.relogio = System::currentTimeMillis;

        System.out.println(falhas == 0 ? "TesteQueda: tudo certo" : "TesteQueda: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
