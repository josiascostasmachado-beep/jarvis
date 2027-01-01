package com.josias.jarvis.cerebro;

import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Teste fora do celular do {@link Provedor}: qualquer provedor, com um servidor de mentira em 127.0.0.1.
 *  Rodar: app/testes/teste_caixa.sh (roda este também). */
public class TesteProvedor {
    static int falhas = 0;
    static void confere(boolean ok, String o) { System.out.println((ok ? "ok    " : "FALHOU ") + o); if (!ok) falhas++; }

    static final Map<String, String> ultimoCabecalho = new ConcurrentHashMap<>();
    static volatile String ultimoCorpo = "", ultimaQuery = "";

    static void rota(HttpServer s, String caminho, int codigo, String tipo, String resposta, boolean recusaExtras) {
        s.createContext(caminho, h -> {
            String corpo = new String(h.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            ultimoCorpo = corpo;
            ultimaQuery = String.valueOf(h.getRequestURI().getQuery());
            ultimoCabecalho.clear();
            h.getRequestHeaders().forEach((k, v) -> ultimoCabecalho.put(k.toLowerCase(), v.get(0)));
            int cod = codigo;
            String r = resposta;
            if (recusaExtras && corpo.contains("max_tokens")) { cod = 400; r = "{\"error\":{\"message\":\"max_tokens nao suportado\"}}"; }
            byte[] b = r.getBytes(StandardCharsets.UTF_8);
            h.getResponseHeaders().add("Content-Type", tipo);
            h.sendResponseHeaders(cod, b.length);
            try (OutputStream o = h.getResponseBody()) { o.write(b); }
        });
    }

    static String pergunta(Provedor p) throws Exception {
        List<JSONObject> m = new ArrayList<>();
        m.add(new JSONObject().put("role", "user").put("content", "oi"));
        StringBuilder sb = new StringBuilder();
        String falha = p.conversar(m, 50, 0.5, sb::append);
        return falha == null ? sb.toString() : "ERRO " + falha;
    }

    /** Conversa como a do app: personalidade no system, uma troca anterior e a pergunta. */
    static String comSafira(Provedor p) throws Exception {
        List<JSONObject> m = new ArrayList<>();
        m.add(new JSONObject().put("role", "system").put("content", "Você é a Safira."));
        m.add(new JSONObject().put("role", "user").put("content", "oi"));
        m.add(new JSONObject().put("role", "assistant").put("content", "Oi, Josias."));
        m.add(new JSONObject().put("role", "user").put("content", "tudo bem?"));
        StringBuilder sb = new StringBuilder();
        String falha = p.conversar(m, 50, 0.5, sb::append);
        return falha == null ? sb.toString() : "ERRO " + falha;
    }

    public static void main(String[] a) throws Exception {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        rota(s, "/v1/chat/completions", 200, "text/event-stream",
                "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\",\"content\":null}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"Ola\"}}]}\n\ndata:{\"choices\":[{\"delta\":{\"content\":\" mundo\"}}]}\n\ndata: [DONE]\n\n", false);
        rota(s, "/json/chat/completions", 200, "application/json",
                "{\n  \"choices\": [ { \"message\": { \"content\": \"inteiro\" } } ]\n}", false);
        rota(s, "/api/chat", 200, "application/x-ndjson",
                "{\"message\":{\"content\":\"lha\"},\"done\":false}\n{\"message\":{\"content\":\"ma\"},\"done\":true}\n", false);
        rota(s, "/anthropic/v1/messages", 200, "text/event-stream",
                "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{\"content\":[]}}\n\n"
                + "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"claude\"}}\n\n", false);
        rota(s, "/ollama/api/generate", 200, "application/x-ndjson",
                "{\"response\":\"ger\",\"done\":false}\n{\"response\":\"ado\",\"done\":true}\n", false);
        rota(s, "/texto/chat/completions", 200, "text/plain; charset=utf-8", "so texto", false);
        rota(s, "/exigente/chat/completions", 200, "application/json", "{\"choices\":[{\"message\":{\"content\":\"sem extras\"}}]}", true);
        rota(s, "/erro/chat/completions", 200, "application/json", "{\"error\":{\"message\":\"modelo nao existe\"}}", false);
        // filtro do próprio provedor: o app não tem filtro, então mostra quem barrou
        rota(s, "/filtro/chat/completions", 200, "text/event-stream",
                "data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"},\"finish_reason\":null}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\"}]}\n\ndata: [DONE]\n\n", false);
        rota(s, "/recusa/chat/completions", 200, "application/json",
                "{\"choices\":[{\"message\":{\"content\":null,\"refusal\":\"I can't help with that.\"},\"finish_reason\":\"stop\"}]}", false);
        rota(s, "/metade/chat/completions", 200, "text/event-stream",
                "data: {\"choices\":[{\"delta\":{\"content\":\"Comecei \"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"content_filter\"}]}\n\ndata: [DONE]\n\n", false);
        rota(s, "/recusaant/v1/messages", 200, "text/event-stream",
                "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"refusal\"}}\n\n", false);
        rota(s, "/proibido/chat/completions", 401, "application/json", "{\"error\":\"chave ruim\"}", false);
        java.util.concurrent.atomic.AtomicInteger visitouAlvo = new java.util.concurrent.atomic.AtomicInteger();
        s.createContext("/redir/chat/completions", h -> {
            h.getRequestBody().readAllBytes();
            h.getResponseHeaders().add("Location", "/alvo/chat/completions");
            h.sendResponseHeaders(307, -1); h.close();
        });
        s.createContext("/alvo/chat/completions", h -> {
            visitouAlvo.incrementAndGet(); h.getRequestBody().readAllBytes();
            byte[] b = "{\"choices\":[{\"message\":{\"content\":\"alvo\"}}]}".getBytes(StandardCharsets.UTF_8);
            h.getResponseHeaders().add("Content-Type", "application/json"); h.sendResponseHeaders(200, b.length);
            try (OutputStream o = h.getResponseBody()) { o.write(b); }
        });
        s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort();

        // endereço
        confere(Provedor.enderecoChat("https://x.io/v1/").equals("https://x.io/v1/chat/completions"), "base + /chat/completions");
        confere(Provedor.enderecoChat("https://x.io/v1/chat/completions").equals("https://x.io/v1/chat/completions"), "endereço completo fica como está");
        confere(Provedor.enderecoChat("https://x.io/v1?api-version=2").equals("https://x.io/v1/chat/completions?api-version=2"), "query preservada");
        confere(Provedor.endereco("https://x.io/v1/chat/completions", "/audio/transcriptions").equals("https://x.io/v1/audio/transcriptions"), "áudio pela mesma base");

        // chave
        String[] h = Provedor.cabecalhoChave("", "k1");
        confere(h[0].equals("Authorization") && h[1].equals("Bearer k1"), "padrão Bearer");
        h = Provedor.cabecalhoChave("x-api-key", "k1");
        confere(h[0].equals("x-api-key") && h[1].equals("k1"), "cabeçalho só com o nome");
        h = Provedor.cabecalhoChave("Authorization: Token", "k1");
        confere(h[1].equals("Token k1"), "prefixo livre");
        h = Provedor.cabecalhoChave("X-Auth: chave={chave};", "k1");
        confere(h[1].equals("chave=k1;"), "modelo com {chave}");
        confere(Provedor.cabecalhoChave("nenhum", "k1") == null && Provedor.cabecalhoChave("", "") == null, "sem chave ou nenhum");
        confere(Provedor.cabecalhosExtras("HTTP-Referer: https://x\nlixo\nX-Org=abc", "k").size() == 2, "cabeçalhos extras");

        // respostas
        Provedor p = new Provedor("Meu", base + "/v1", "modelo-x", "seg", "", "X-Teste: 1\nX-Chave: {chave}", "{\"top_p\":0.9}");
        confere(pergunta(p).equals("Ola mundo"), "SSE da OpenAI");
        confere("Bearer seg".equals(ultimoCabecalho.get("authorization")) && "1".equals(ultimoCabecalho.get("x-teste"))
                && "seg".equals(ultimoCabecalho.get("x-chave")), "chave e cabeçalhos extras enviados");
        JSONObject corpo = new JSONObject(ultimoCorpo);
        confere(corpo.optDouble("top_p") == 0.9 && corpo.optString("model").equals("modelo-x"), "corpo extra e modelo");

        Provedor semModelo = new Provedor("", base + "/json", "", "", "", "", "");
        confere(pergunta(semModelo).equals("inteiro"), "JSON inteiro em várias linhas, sem chave");
        confere(!new JSONObject(ultimoCorpo).has("model") && !ultimoCabecalho.containsKey("authorization"), "sem modelo nem chave no pedido");

        confere(pergunta(new Provedor("", base + "/api/chat", "llama", "", "", "", "")).equals("lhama"), "linhas JSON (Ollama)");
        confere(pergunta(new Provedor("", base + "/anthropic/v1/messages", "c", "k", "x-api-key", "anthropic-version: 2023-06-01", ""))
                .equals("claude"), "eventos da Anthropic");
        confere("k".equals(ultimoCabecalho.get("x-api-key")) && "2023-06-01".equals(ultimoCabecalho.get("anthropic-version")), "x-api-key");
        confere(pergunta(new Provedor("", base + "/texto", "m", "", "", "", "")).equals("so texto"), "texto puro");
        confere(pergunta(new Provedor("", base + "/exigente", "m", "", "", "", "")).equals("sem extras"), "tenta de novo sem max_tokens");
        String redir = pergunta(new Provedor("", base + "/redir", "m", "segredo123", "", "", ""));
        confere(redir.startsWith("ERRO") && redir.contains("redirecionou") && visitouAlvo.get() == 0 && !redir.contains("segredo123"),
                "redirecionamento: não segue (a chave não vai para outro endereço): " + redir);
        confere(Provedor.semChave("falhou https://x/v1?key=ab%2Bc&z=1", "ab+c").equals("falhou https://x/v1?key=***&z=1")
                && Provedor.semChave("sem chave aqui", "").equals("sem chave aqui") && Provedor.semChave(null, "k") == null,
                "chave sai da mensagem de erro (como veio e codificada na URL)");
        String r = pergunta(new Provedor("", base + "/erro", "m", "", "", "", ""));
        confere(r.startsWith("ERRO") && r.contains("modelo nao existe"), "erro do provedor vira mensagem: " + r);
        // a conexão cai no meio do streaming: servidor cru que manda um pedaço (chunked) e fecha sem terminar
        java.net.ServerSocket cru = new java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"));
        Thread queda = new Thread(() -> {
            try (java.net.Socket k = cru.accept()) {
                byte[] buf = new byte[8192]; k.getInputStream().read(buf);
                String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"Ola, tudo\"}}]}\n\n";
                String resp = "HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n"
                        + Integer.toHexString(sse.length()) + "\r\n" + sse + "\r\n";
                k.getOutputStream().write(resp.getBytes(StandardCharsets.UTF_8)); k.getOutputStream().flush();
                Thread.sleep(200);
            } catch (Exception e) { /* o teste verifica o resultado */ }
        });
        queda.setDaemon(true); queda.start();
        // erro depois de já ter entregue parte do texto: o texto fica e a falha vem marcada como parcial
        List<JSONObject> mc = new ArrayList<>(); mc.add(new JSONObject().put("role", "user").put("content", "oi"));
        StringBuilder parte = new StringBuilder();
        String fp = new Provedor("", "http://127.0.0.1:" + cru.getLocalPort() + "/corta", "m", "k", "", "", "").conversar(mc, 50, 0.5, parte::append);
        confere(parte.toString().equals("Ola, tudo"), "queda no meio: o texto que chegou é entregue (" + parte + ")");
        confere(Provedor.ehParcial(fp), "queda no meio: a falha vem como parcial (" + fp + ")");
        confere(!Provedor.ehParcial(new Provedor("", base + "/proibido", "m", "k", "", "", "").conversar(mc, 50, 0.5, x -> { })), "erro sem texto entregue não é parcial");
        r = pergunta(new Provedor("", base + "/proibido", "m", "k", "", "", ""));
        confere(r.startsWith("ERRO HTTP 401") && r.contains("chave ruim"), "HTTP 401 com o corpo: " + r);
        pergunta(new Provedor("", base + "/v1", "m", "k9", "?key", "", ""));
        confere("key=k9".equals(ultimaQuery) && !ultimoCabecalho.containsKey("authorization"), "chave na URL (?key)");
        confere(Provedor.erroCorpoExtra("{oi") != null && Provedor.erroCorpoExtra("") == null, "corpo extra inválido é avisado");

        String f1 = pergunta(new Provedor("", base + "/filtro", "m", "", "", "", ""));
        confere(f1.startsWith("ERRO ") && Provedor.ehFiltro(f1) && f1.contains("content_filter") && !Provedor.ehParcial(f1.substring(5)),
                "finish_reason content_filter vira filtro do provedor: " + f1);
        String f2 = pergunta(new Provedor("", base + "/recusa", "m", "", "", "", ""));
        confere(f2.equals("ERRO filtro de conteúdo do provedor (refusal): \"I can't help with that.\""), "campo refusal aparece com o texto: " + f2);
        String f3 = pergunta(new Provedor("", base + "/metade", "m", "", "", "", ""));
        confere(Provedor.ehFiltro(f3) && Provedor.ehParcial(f3.substring(5)), "filtro no meio da resposta: cortado: " + f3);
        String f4 = pergunta(new Provedor("", base + "/recusaant/v1/messages", "c", "k", "x-api-key", "", ""));
        confere(Provedor.ehFiltro(f4) && f4.contains("stop_reason refusal"), "Anthropic stop_reason refusal: " + f4);
        confere(!Provedor.ehFiltro(pergunta(new Provedor("", base + "/v1", "m", "", "", "", ""))), "resposta normal não é filtro");
        String aviso = Conversa.avisoFiltro(new Provedor("Luna", base + "/filtro", "m", "", "", "", ""), f2.substring(5));
        confere(aviso.equals("Quem barrou foi a Luna, pelo filtro de conteúdo dela, não o app (sinal: refusal). Resposta dela: \"I can't help with that.\""),
                "aviso diz que foi o provedor: " + aviso);

        // a personalidade (Safira) chega como prompt de sistema em todo formato
        comSafira(new Provedor("", base + "/v1", "gpt-6-luna", "k", "", "", ""));
        JSONObject c1 = new JSONObject(ultimoCorpo);
        confere(c1.getJSONArray("messages").length() == 4 && c1.getJSONArray("messages").getJSONObject(0).getString("role").equals("system")
                && c1.getJSONArray("messages").getJSONObject(0).getString("content").equals("Você é a Safira."), "OpenAI/Luna: system em messages");
        confere(comSafira(new Provedor("", base + "/anthropic/v1/messages", "c", "k", "x-api-key", "", "")).equals("claude"), "Anthropic com Safira responde");
        JSONObject c2 = new JSONObject(ultimoCorpo);
        confere(c2.getString("system").equals("Você é a Safira.") && c2.getJSONArray("messages").length() == 3
                && c2.getJSONArray("messages").getJSONObject(0).getString("role").equals("user") && c2.has("max_tokens"),
                "Anthropic: system à parte, sem role system em messages");
        confere(comSafira(new Provedor("", base + "/ollama/api/generate", "qwen", "", "", "", "")).equals("gerado"), "Ollama generate responde");
        JSONObject c3 = new JSONObject(ultimoCorpo);
        confere(c3.getString("system").equals("Você é a Safira.") && !c3.has("messages")
                && c3.getString("prompt").equals("Josias: oi\nAssistente: Oi, Josias.\nJosias: tudo bem?"), "Ollama generate: system + prompt: " + c3.optString("prompt"));
        pergunta(new Provedor("", base + "/ollama/api/generate", "qwen", "", "", "", ""));
        confere(new JSONObject(ultimoCorpo).getString("prompt").equals("oi") && !new JSONObject(ultimoCorpo).has("system"), "generate sem system: só a pergunta");

        // aquecer a conexão: só a origem (sem caminho, sem chave), no máximo a cada 20 s
        confere("https://api.exemplo.com".equals(Provedor.origem("https://api.exemplo.com/v1/chat/completions?key=SEGREDO")), "origem sem caminho nem chave");
        confere("http://10.0.0.5:8080".equals(Provedor.origem("http://10.0.0.5:8080/v1/chat")), "origem mantém a porta");
        confere(Provedor.origem("ftp://x/y") == null && Provedor.origem("lixo") == null && Provedor.origem("") == null, "origem inválida dá null");
        confere(Provedor.podeAquecer(1_000_000L) && !Provedor.podeAquecer(1_005_000L) && Provedor.podeAquecer(1_000_000L + Provedor.AQUECER_A_CADA_MS), "aquecer: uma vez a cada 20 s");

        s.stop(0);
        System.out.println(falhas == 0 ? "TesteProvedor: tudo certo" : "TesteProvedor: " + falhas + " falha(s)");
        if (falhas > 0) System.exit(1);
    }
}
