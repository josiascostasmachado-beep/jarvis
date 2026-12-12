package com.josias.jarvis.cerebro;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Conversa: monta o prompt, escolhe quem responde (API ou modelo local) e fatia a fala em trechos.
 *  Porta de core/conversa.py + core/provedor.py + o stream de core/llm_client.py. */
public final class Conversa {
    private Conversa() { }

    public interface Pedacos { void pedaco(String texto); }

    static final String SISTEMA =
            "Você é o Jarvis, assistente pessoal de voz de Josias. Responda em português do Brasil, "
            + "em 1 a 3 frases curtas, próprias para serem faladas: sem listas, sem marcação e sem emojis. "
            + "Seja direto e prático. Se algo parecer arriscado ou mal pensado, diga isso. "
            + "Se não souber, diga que não sabe.";
    static final int LIMITE_MEMORIA = 1500;  // caracteres, cerca de 500 tokens
    static final int PORTA_LOCAL = 8081;
    static final int TIMEOUT_MS = 30000;

    /** Quem respondeu a última conversa (vai para o histórico). */
    public static volatile String ultimo = "local";

    private static final Pattern FALA_DE_MENSAGENS = Pattern.compile(
            "\\b(?:whatsapp|zap|email|mensage\\w*|recado\\w*|notificac\\w*|me mandou|mandaram)\\b");

    public static List<JSONObject> mensagens(String pergunta) {
        return mensagens(pergunta, Memoria.ultimasTrocas(2), Memoria.perfil());
    }

    /** Sistema fixo, depois as últimas trocas (até ~500 tokens), depois a pergunta com o perfil. */
    static List<JSONObject> mensagens(String pergunta, List<Memoria.Troca> trocas, String perfil) {
        int resto = LIMITE_MEMORIA - perfil.length();
        List<JSONObject> historico = new ArrayList<>();
        for (int i = trocas.size() - 1; i >= 0; i--) {  // as mais recentes têm prioridade
            Memoria.Troca t = trocas.get(i);
            int tamanho = t.pergunta.length() + t.resposta.length();
            if (tamanho > resto) break;
            resto -= tamanho;
            historico.add(0, msg("assistant", t.resposta));
            historico.add(0, msg("user", t.pergunta));
        }
        String atual = perfil.isEmpty() ? pergunta : "(Sobre Josias: " + perfil + ")\n" + pergunta;
        if (FALA_DE_MENSAGENS.matcher(Texto.normalizar(pergunta)).find()) {
            String coletado = Tarefas.resumoColetas();
            if (!coletado.isEmpty()) atual = "(Últimas notificações coletadas: " + coletado + ")\n" + atual;
        }
        List<JSONObject> out = new ArrayList<>();
        out.add(msg("system", SISTEMA));
        out.addAll(historico);
        out.add(msg("user", atual));
        return out;
    }

    static JSONObject msg(String papel, String conteudo) {
        try { return new JSONObject().put("role", papel).put("content", conteudo); }
        catch (org.json.JSONException e) { throw new IllegalStateException(e); }
    }

    // ---------------------------------------------------------------- fatiar em trechos falados
    private static final Pattern FIM_DE_FRASE = Pattern.compile("[.!?…]+[\"')\\]]*\\s+|\\n+");
    private static final Pattern PAUSA = Pattern.compile("[,;:]\\s+");  // só no primeiro trecho
    private static final int MINIMO_PRIMEIRO = 8;

    /** Junta os pedaços do streaming e entrega cada trecho assim que fecha. */
    public static final class Fatiador {
        private final StringBuilder acumulado = new StringBuilder();
        private boolean primeiro = true;
        private final Pedacos saida;

        public Fatiador(Pedacos saida) { this.saida = saida; }

        public void add(String pedaco) {
            acumulado.append(pedaco);
            int fim;
            while ((fim = corte(acumulado.toString(), primeiro)) >= 0) {
                String trecho = acumulado.substring(0, fim).trim();
                acumulado.delete(0, fim);
                if (!trecho.isEmpty()) { primeiro = false; saida.pedaco(trecho); }
            }
        }

        public void fim() {
            String resto = acumulado.toString().trim();
            acumulado.setLength(0);
            if (!resto.isEmpty()) saida.pedaco(resto);
        }
    }

    /** Posição onde o trecho já pode ser falado, ou -1. */
    static int corte(String texto, boolean primeiro) {
        int melhor = -1;
        Matcher m = FIM_DE_FRASE.matcher(texto);
        while (m.find()) if (m.end() > 3 && (melhor < 0 || m.end() < melhor)) melhor = m.end();
        if (primeiro) {
            Matcher p = PAUSA.matcher(texto);
            while (p.find()) if (p.start() >= MINIMO_PRIMEIRO && (melhor < 0 || p.end() < melhor)) melhor = p.end();
        }
        return melhor;
    }

    // ---------------------------------------------------------------- quem responde
    private static SharedPreferences prefs() {
        return Armazem.contexto().getSharedPreferences("api", Context.MODE_PRIVATE);
    }

    /** Streaming da resposta: da API escolhida no app ou do modelo local (também quando a API falha). */
    public static void stream(List<JSONObject> mensagens, boolean complexa, Pedacos saida) {
        SharedPreferences a = prefs();
        String uso = a.getString("uso", "local"), url = a.getString("url", ""), modelo = a.getString("modelo", "");
        String nome = a.getString("nome", ""), chave = a.getString("chave", "");
        boolean temApi = !url.isEmpty() && !modelo.isEmpty();
        boolean quer = temApi && ("nuvem".equals(uso) || ("complexas".equals(uso) && complexa));
        String erroApi = null;
        if (quer || (temApi && !LlmLocal.disponivel())) {  // sem modelo no celular, a API responde mesmo no modo "local"
            String falha = streamApi(url, modelo, chave, mensagens, 1024, 0.7, saida);
            if (falha == null) { ultimo = "api:" + (nome.isEmpty() ? modelo : nome); return; }
            erroApi = "Erro da API " + (nome.isEmpty() ? url : nome) + ": " + falha;
        }
        if (LlmLocal.disponivel()) {
            ultimo = "1_5b";
            LlmLocal.stream(mensagens, 120, 0.7, saida);
            return;
        }
        ultimo = "erro";
        saida.pedaco(erroApi != null ? "Não consegui falar com a API." :
                "Escolha uma API na tela do Jarvis para eu conseguir conversar.");
    }

    /** Só para os testes: responde no lugar da API. */
    static java.util.function.Function<List<JSONObject>, String> apiTeste;

    /** Resposta inteira (sem falar em trechos), para resumos e rascunhos. Usa a API da conversa e, se ela falhar,
     *  o modelo do celular. null se nenhum dos dois respondeu. */
    public static String completar(List<JSONObject> mensagens, int maxTokens) {
        if (apiTeste != null) return apiTeste.apply(mensagens);
        if (Armazem.contexto() == null) return null;
        SharedPreferences a = prefs();
        String url = a.getString("url", ""), modelo = a.getString("modelo", ""), chave = a.getString("chave", "");
        StringBuilder sb = new StringBuilder();
        if (!url.isEmpty() && !modelo.isEmpty()) {
            String falha = streamApi(url, modelo, chave, mensagens, maxTokens, 0.3, sb::append);
            if (falha == null && sb.toString().trim().length() > 0) return sb.toString().trim();
            sb.setLength(0);
        }
        if (LlmLocal.disponivel()) {
            LlmLocal.stream(mensagens, maxTokens, 0.3, sb::append);
            if (sb.toString().trim().length() > 0) return sb.toString().trim();
        }
        return null;
    }

    /** Streaming OpenAI-compatível (/chat/completions). Devolve null se deu certo, ou a mensagem de erro. */
    static String streamApi(String url, String modelo, String chave, List<JSONObject> mensagens, int maxTokens,
                            double temperatura, Pedacos saida) {
        boolean entregou = false;
        HttpURLConnection c = null;
        try {
            JSONObject corpo = new JSONObject().put("model", modelo).put("messages", new JSONArray(mensagens))
                    .put("max_tokens", maxTokens).put("temperature", temperatura).put("stream", true);
            c = (HttpURLConnection) new URL(url.replaceAll("/+$", "") + "/chat/completions").openConnection();
            c.setConnectTimeout(TIMEOUT_MS); c.setReadTimeout(TIMEOUT_MS);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            if (!chave.isEmpty()) c.setRequestProperty("Authorization", "Bearer " + chave);
            try (OutputStream o = c.getOutputStream()) { o.write(corpo.toString().getBytes(StandardCharsets.UTF_8)); }
            if (c.getResponseCode() / 100 != 2) return "HTTP " + c.getResponseCode();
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
            return null;
        } catch (IOException | org.json.JSONException e) {
            return entregou ? null : String.valueOf(e.getMessage() != null ? e.getMessage() : e);
        } finally { if (c != null) c.disconnect(); }
    }
}
