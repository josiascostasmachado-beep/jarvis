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
        if (!tentar(mensagens, maxTokens, temperatura, saida)) saida.pedaco("Erro ao falar com o modelo do celular.");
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
            return entregou;
        } finally { if (c != null) { Conversa.fechou(c); c.disconnect(); } }
        return entregou;
    }
}
