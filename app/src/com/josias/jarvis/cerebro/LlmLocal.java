package com.josias.jarvis.cerebro;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Modelo local (llama-server em 127.0.0.1:8081). O próprio app liga o servidor que vem no APK ({@link ModeloLocal});
 *  não precisa de Termux. */
public final class LlmLocal {
    private LlmLocal() { }

    private static volatile long ultimaChecagem;
    private static volatile boolean ultimoEstado;

    /** Responde /health (cache de 5 s). */
    public static boolean disponivel() {
        long agora = System.currentTimeMillis();
        if (agora - ultimaChecagem < 5000) return ultimoEstado;
        boolean ok = false;
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://127.0.0.1:" + Conversa.PORTA_LOCAL + "/health").openConnection();
            c.setConnectTimeout(400); c.setReadTimeout(800);
            ok = c.getResponseCode() == 200;
        } catch (IOException e) { ok = false; }
        finally { if (c != null) c.disconnect(); }
        ultimaChecagem = agora; ultimoEstado = ok;
        if (!ok) ModeloLocal.garantir();  // ligado no app mas parado (o Android fechou, por exemplo): religa
        return ok;
    }

    /** O último resultado de {@link #disponivel}, sem ir à rede (para a tela do app). */
    public static boolean ultimoEstado() { return ultimoEstado; }

    /** Fala com o modelo do celular; se ele não responder, diz isso em voz ({@link #tentar} não diz). */
    public static void stream(List<JSONObject> mensagens, int maxTokens, double temperatura, Conversa.Pedacos saida) {
        if (!tentar(mensagens, maxTokens, temperatura, saida)) saida.pedaco("Não consegui falar com o modelo do celular: " + motivoFalha() + ".");
    }

    /** O que deu errado no último pedido ("" se deu certo): código HTTP e o texto do servidor, ou a exceção. */
    static volatile String ultimoErro = "";

    /** O servidor recusou porque o pedido passou do contexto dele? */
    static boolean estourouContexto(String erro) {
        String e = erro == null ? "" : erro.toLowerCase(java.util.Locale.ROOT);
        return e.contains("context") && (e.contains("exceed") || e.contains("size") || e.contains("too long") || e.contains("n_ctx"));
    }

    /** O motivo do último erro em português, para falar. */
    public static String motivoFalha() { return motivo(ultimoErro); }

    static String motivo(String erro) {
        String e = erro == null ? "" : erro;
        String m = e.toLowerCase(java.util.Locale.ROOT);
        if (e.isEmpty()) return "ele não mandou nenhum texto";
        if (estourouContexto(e)) return "a conversa ficou grande demais para ele";
        if (m.startsWith("http 401") || m.startsWith("http 403")) return "a chave do servidor não confere; desliga e liga o modelo no cartão";
        if (m.startsWith("http 503")) return "ele ainda está carregando; tenta de novo daqui a pouco";
        if (m.contains("connectexception") || m.contains("refused")) return "o servidor dele não está aceitando conexão";
        if (m.contains("timeout")) return "ele demorou demais para responder";
        return Texto.cortar(e, 120);
    }

    /** Fala com o modelo do celular. true se entregou algum texto; a falha não vira texto (quem chama decide o que dizer),
     *  para que um resumo, um rascunho ou o agente de tela nunca recebam a frase de erro como se fosse a resposta. */
    public static boolean tentar(List<JSONObject> mensagens, int maxTokens, double temperatura, Conversa.Pedacos saida) {
        HttpURLConnection c = null;
        boolean entregou = false;
        try {
            JSONObject corpo = new JSONObject().put("messages", new JSONArray(mensagens)).put("max_tokens", maxTokens)
                    .put("temperature", temperatura).put("stream", true).put("cache_prompt", true);
            c = (HttpURLConnection) new URL("http://127.0.0.1:" + Conversa.PORTA_LOCAL + "/v1/chat/completions").openConnection();
            c.setConnectTimeout(3000); c.setReadTimeout(120000);
            Conversa.abriu(c);  // conversa abandonada: fecha, e o servidor do celular (uma vaga só) fica livre
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            String k = ModeloLocal.chave;
            if (k != null) c.setRequestProperty("Authorization", "Bearer " + k);
            try (OutputStream o = c.getOutputStream()) { o.write(corpo.toString().getBytes(StandardCharsets.UTF_8)); }
            int cod = c.getResponseCode();
            if (cod / 100 != 2) {  // o servidor diz o motivo no corpo (ex.: "the request exceeds the available context size")
                String corpoErro = "";
                java.io.InputStream es = c.getErrorStream();
                if (es != null) try (java.io.InputStream in = es) {
                    byte[] b = new byte[600]; int n = 0;
                    for (int lidos; n < b.length && (lidos = in.read(b, n, b.length - n)) > 0; ) n += lidos;
                    corpoErro = new String(b, 0, n, StandardCharsets.UTF_8).replaceAll("\\s+", " ").trim();
                }
                ultimoErro = "HTTP " + cod + (corpoErro.isEmpty() ? "" : ": " + corpoErro);
                Conversa.log("modelo do celular: " + ultimoErro);
                return false;
            }
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                for (String linha; (linha = r.readLine()) != null; ) {
                    if (!linha.startsWith("data: ") || linha.trim().equals("data: [DONE]")) continue;
                    JSONArray escolhas = new JSONObject(linha.substring(6)).optJSONArray("choices");
                    if (escolhas == null || escolhas.length() == 0) continue;
                    JSONObject delta = escolhas.getJSONObject(0).optJSONObject("delta");
                    String pedaco = delta == null ? null : delta.optString("content", null);
                    if (pedaco != null && !pedaco.isEmpty() && !"null".equals(pedaco)) { entregou = true; saida.pedaco(pedaco); }
                }
            }
        } catch (IOException | org.json.JSONException e) {
            ultimoErro = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + Texto.cortar(e.getMessage(), 200));
            Conversa.log("modelo do celular: " + ultimoErro);
            return entregou;
        } finally { if (c != null) { Conversa.fechou(c); c.disconnect(); } }
        ultimoErro = entregou ? "" : "a resposta veio sem texto";
        return entregou;
    }
}
