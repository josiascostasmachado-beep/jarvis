package com.josias.jarvis.cerebro;

import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.List;

/**
 * Qualquer provedor de IA, mesmo um pouco conhecido: o que vem da tela do app é usado como está, sem lista
 * de provedores aceitos. URL, chave e modelo são livres (chave e modelo podem ficar vazios).
 *
 * - URL: a base (…/v1) ou o endereço completo (…/chat/completions, …/api/chat, …/generate, …/messages).
 * - Como mandar a chave: vazio = "Authorization: Bearer CHAVE"; "x-api-key" = cabeçalho com a chave;
 *   "Authorization: Token {chave}" = modelo livre; "?key" = na URL; "nenhum" = não manda.
 * - Cabeçalhos extras: um por linha, "Nome: valor" ({chave} vira a chave).
 * - Corpo extra: JSON juntado ao corpo do pedido (por exemplo {"top_p": 0.9}).
 * A resposta é lida em qualquer formato comum: streaming SSE da OpenAI, JSON inteiro, linhas JSON (Ollama),
 * eventos da Anthropic ou texto puro. Se o provedor recusar max_tokens/temperature/stream, tenta de novo sem eles.
 */
public final class Provedor {
    public final String nome, url, modelo, chave, comoChave, extras, corpoExtra;
    static final int TIMEOUT_MS = 30000;
    /** Tempo máximo para conectar (o de leitura segue {@link #TIMEOUT_MS}): servidor fora não prende a conversa 30 s. */
    static final int CONEXAO_MAX_MS = 10000;
    static final int CORPO_MAX = 1 << 20;

    public Provedor(String nome, String url, String modelo, String chave, String comoChave, String extras, String corpoExtra) {
        this.nome = s(nome); this.url = s(url); this.modelo = s(modelo); this.chave = s(chave);
        this.comoChave = s(comoChave); this.extras = extras == null ? "" : extras.trim(); this.corpoExtra = s(corpoExtra);
    }

    private static String s(String v) { return v == null ? "" : v.trim(); }

    /** A API da conversa, das preferências "api". */
    public static Provedor de(SharedPreferences a) {
        return new Provedor(a.getString("nome", ""), a.getString("url", ""), a.getString("modelo", ""), Segredo.abrir(a.getString("chave", "")),
                a.getString("como_chave", ""), a.getString("extras", ""), a.getString("corpo_extra", ""));
    }

    /** Um perfil salvo (JSON da tela do app). */
    public static Provedor de(String nome, JSONObject p) {
        return new Provedor(nome, p.optString("url"), p.optString("modelo"), Segredo.abrir(p.optString("chave")),
                p.optString("como_chave"), p.optString("extras"), p.optString("corpo_extra"));
    }

    public JSONObject comoJson() throws JSONException {
        return new JSONObject().put("url", url).put("modelo", modelo).put("chave", Segredo.fechar(chave))
                .put("como_chave", comoChave).put("extras", extras).put("corpo_extra", corpoExtra);
    }

    /** Basta a URL: chave e modelo podem ficar vazios. */
    public boolean pronto() { return !url.isEmpty(); }

    // ------------------------------------------------------------------ aquecer a conexão
    private static volatile long aquecidoEm;
    static final long AQUECER_A_CADA_MS = 20_000;

    /** A origem (https://host[:porta]) da API, sem caminho nem chave, ou null (sem URL ou não é http/https). */
    static String origem(String url) {
        try {
            java.net.URL u = new java.net.URL(url);
            String p = u.getProtocol();
            if (!"https".equals(p) && !"http".equals(p)) return null;
            return p + "://" + u.getHost() + (u.getPort() > 0 ? ":" + u.getPort() : "");
        } catch (java.net.MalformedURLException | RuntimeException e) { return null; }
    }

    /** Já vale aquecer? No máximo uma vez a cada {@link #AQUECER_A_CADA_MS}. */
    static synchronized boolean podeAquecer(long agora) {
        if (agora - aquecidoEm < AQUECER_A_CADA_MS) return false;
        aquecidoEm = agora;
        return true;
    }

    /** Abre (e deixa no pool) a conexão TCP+TLS com o servidor da API enquanto ela ouve o pedido: a primeira frase da
     *  resposta não espera o aperto de mão. Vai sem chave nem corpo (só um GET na raiz, que pode até dar 404). Em
     *  segundo plano; qualquer falha é ignorada. */
    public void aquecer() {
        final String o = pronto() ? origem(url) : null;
        if (o == null || !podeAquecer(System.currentTimeMillis())) return;
        Thread t = new Thread(() -> {
            try {  // sem disconnect(): fechar o socket jogaria fora a conexão que acabou de abrir
                HttpURLConnection c = (HttpURLConnection) new URL(o + "/").openConnection();
                c.setConnectTimeout(3000); c.setReadTimeout(3000);
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");
                try (java.io.InputStream in = c.getResponseCode() < 400 ? c.getInputStream() : c.getErrorStream()) {
                    if (in != null) { byte[] lixo = new byte[2048]; int n = 0; while (in.read(lixo) >= 0 && ++n < 64) { /* esvazia: a conexão volta ao pool */ } }
                }
            } catch (Exception e) { /* só um aquecimento */ }
        }, "jarvis-aquecer");
        t.setDaemon(true); t.start();
    }

    public String rotulo() { return !nome.isEmpty() ? nome : !modelo.isEmpty() ? modelo : url; }

    // ------------------------------------------------------------------ endereço
    private static final String[] FINAIS_CHAT = {"/chat/completions", "/completions", "/api/chat", "/chat", "/api/generate",
            "/generate", "/messages"};

    /** Endereço do pedido de conversa: a URL como está se já terminar num caminho de conversa, senão base + /chat/completions. */
    public static String enderecoChat(String url) {
        String[] uq = separar(url);
        for (String f : FINAIS_CHAT) if (uq[0].endsWith(f)) return uq[0] + uq[1];
        return uq[0] + "/chat/completions" + uq[1];
    }

    /** Endereço de um outro serviço (por exemplo /audio/transcriptions), a partir da mesma base. */
    public static String endereco(String url, String caminho) {
        String[] uq = separar(url);
        String u = uq[0];
        if (u.endsWith(caminho)) return u + uq[1];
        for (String f : FINAIS_CHAT) if (u.endsWith(f)) { u = u.substring(0, u.length() - f.length()); break; }
        return u.replaceAll("/+$", "") + caminho + uq[1];
    }

    /** [sem query e sem barra no fim, query (com "?") ou ""]. */
    private static String[] separar(String url) {
        String u = s(url), q = "";
        int i = u.indexOf('?');
        if (i >= 0) { q = u.substring(i); u = u.substring(0, i); }
        return new String[]{u.replaceAll("/+$", ""), q};
    }

    /** Tira a chave de uma mensagem de erro (a chave pode estar na URL, e a mensagem de rede costuma repetir a URL). */
    static String semChave(String texto, String chave) {
        if (texto == null || chave == null || chave.isEmpty()) return texto;
        String r = texto.replace(chave, "***");
        try { r = r.replace(URLEncoder.encode(chave, "UTF-8"), "***"); } catch (java.io.UnsupportedEncodingException e) { /* UTF-8 existe */ }
        return r;
    }

    /** A URL final, com a chave na query quando "Como mandar a chave" pede (?key). */
    String comChaveNaUrl(String endereco) {
        if (chave.isEmpty() || !comoChave.startsWith("?")) return endereco;
        String param = comoChave.substring(1).replaceAll("[=&?\\s].*$", "");
        if (param.isEmpty()) param = "key";
        try {
            return endereco + (endereco.contains("?") ? "&" : "?") + URLEncoder.encode(param, "UTF-8") + "=" + URLEncoder.encode(chave, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) { return endereco; }
    }

    // ------------------------------------------------------------------ cabeçalhos
    /** Abre a conexão com a chave e os cabeçalhos extras. */
    public HttpURLConnection abrir(String endereco, String contentType, int timeoutMs) throws IOException {
        HttpURLConnection c;
        try { c = (HttpURLConnection) new URL(comChaveNaUrl(endereco)).openConnection(); }
        catch (java.net.MalformedURLException e) { throw new IOException("endereço da API inválido (confira se começa com https://)"); }  // sem e.getMessage(): a URL pode levar a chave
        c.setConnectTimeout(Math.min(timeoutMs, CONEXAO_MAX_MS)); c.setReadTimeout(timeoutMs);  // servidor fora: desiste logo
        Conversa.abriu(c);  // quem desistir de esperar pode fechar ({@link Conversa#cancelar})
        c.setInstanceFollowRedirects(false);  // um redirecionamento levaria a chave (cabeçalho ou ?key) para outro endereço
        c.setRequestMethod("POST"); c.setDoOutput(true);
        c.setRequestProperty("Content-Type", contentType);
        c.setRequestProperty("Accept", "application/json, text/event-stream, */*");
        String[] auth = cabecalhoChave(comoChave, chave);
        if (auth != null) c.setRequestProperty(auth[0], auth[1]);
        for (String[] h : cabecalhosExtras(extras, chave)) c.setRequestProperty(h[0], h[1]);
        return c;
    }

    /** [nome, valor] do cabeçalho da chave, ou null (sem chave, "nenhum" ou chave na URL). */
    static String[] cabecalhoChave(String como, String chave) {
        como = s(como);
        if (s(chave).isEmpty() || como.startsWith("?")) return null;
        String low = como.toLowerCase(java.util.Locale.ROOT);
        if (low.equals("nenhum") || low.equals("nenhuma") || low.equals("-") || low.equals("none")) return null;
        if (como.isEmpty()) return new String[]{"Authorization", "Bearer " + chave};
        int i = como.indexOf(':');
        if (i < 0) return valido(como) ? new String[]{como, chave} : new String[]{"Authorization", "Bearer " + chave};
        String nome = como.substring(0, i).trim(), valor = como.substring(i + 1).trim();
        if (!valido(nome)) return new String[]{"Authorization", "Bearer " + chave};
        if (valor.contains("{chave}")) valor = valor.replace("{chave}", chave);
        else valor = valor.isEmpty() ? chave : valor + " " + chave;
        return new String[]{nome, valor};
    }

    /** Linhas "Nome: valor" (ou "Nome=valor"); as que não forem cabeçalho válido ficam de fora. */
    static java.util.List<String[]> cabecalhosExtras(String texto, String chave) {
        java.util.List<String[]> r = new java.util.ArrayList<>();
        if (texto == null) return r;
        for (String linha : texto.split("[\\r\\n]+")) {
            linha = linha.trim();
            if (linha.isEmpty() || linha.startsWith("#")) continue;
            int i = linha.indexOf(':');
            if (i < 0) i = linha.indexOf('=');
            if (i <= 0) continue;
            String nome = linha.substring(0, i).trim(), valor = linha.substring(i + 1).trim().replace("{chave}", s(chave));
            if (valido(nome) && valor.indexOf('\n') < 0 && valor.indexOf('\r') < 0) r.add(new String[]{nome, valor});
        }
        return r;
    }

    /** Nome de cabeçalho HTTP (token). */
    private static boolean valido(String nome) { return nome.matches("[!#$%&'*+.^_`|~0-9A-Za-z-]+"); }

    /** Erro no texto do corpo extra, ou null se está vazio ou é um JSON válido. */
    public static String erroCorpoExtra(String texto) {
        if (s(texto).isEmpty()) return null;
        try { new JSONObject(texto.trim()); return null; } catch (JSONException e) { return "O corpo extra precisa ser um JSON, por exemplo {\"top_p\": 0.9}."; }
    }

    /** Como veio a última resposta da conversa (para o diagnóstico: streaming ou tudo junto). */
    public static volatile String ultimoFormato = "";

    // ------------------------------------------------------------------ conversa
    /** Começo da mensagem de erro quando a API falhou DEPOIS de já ter entregado parte do texto. */
    public static final String PARCIAL = "resposta incompleta";

    static String parcial(String detalhe) { return PARCIAL + (detalhe == null || detalhe.isEmpty() ? "" : ": " + detalhe); }

    /** " (espere N s)" a partir do cabeçalho Retry-After em segundos (1 a 600); "" se não veio ou veio como data. */
    static String esperaPedida(String retryAfter) {
        try {
            int s = Integer.parseInt(retryAfter == null ? "" : retryAfter.trim());
            return s >= 1 && s <= 600 ? " (espere " + s + " s)" : "";
        } catch (NumberFormatException e) { return ""; }
    }

    private static final java.util.regex.Pattern ESPERE = java.util.regex.Pattern.compile("^HTTP 429 \\(espere (\\d+) s\\)");

    /** Quantos segundos esperar antes de tentar de novo: o que o provedor pediu no 429, 10 se ele não disse, 0 se não é limite. */
    public static int segundosDeEspera(String falha) {
        if (falha == null || !falha.startsWith("HTTP 429")) return 0;
        java.util.regex.Matcher m = ESPERE.matcher(falha);
        return m.find() ? Integer.parseInt(m.group(1)) : 10;
    }

    /** A falha veio com o texto já entregue pela metade? */
    public static boolean ehParcial(String falha) { return falha != null && falha.startsWith(PARCIAL); }

    /** Começo da falha quando o próprio provedor barrou a resposta pelo filtro de conteúdo dele (o app não tem filtro). */
    static final String FILTRO = "filtro de conteúdo do provedor";

    /** O provedor barrou (inteira ou no meio)? */
    public static boolean ehFiltro(String falha) { return falha != null && falha.contains(FILTRO); }

    /** Sinais de filtro do provedor num pedaço ou numa resposta inteira: "refusal" e finish_reason "content_filter"
     *  (OpenAI/Azure e compatíveis), stop_reason "refusal" (Anthropic), blockReason e finishReason de segurança (Gemini). */
    static void anotarFiltro(JSONObject o, StringBuilder recusa, String[] filtro) {
        JSONArray cs = o.optJSONArray("choices");
        if (cs != null && cs.length() > 0 && cs.optJSONObject(0) != null) {
            JSONObject c0 = cs.optJSONObject(0);
            String fr = c0.optString("finish_reason", "");
            if (fr.equalsIgnoreCase("content_filter") || fr.equalsIgnoreCase("safety")) filtro[0] = "finish_reason " + fr;
            for (String k : new String[]{"delta", "message"}) {
                JSONObject d = c0.optJSONObject(k);
                Object r = d == null ? null : d.opt("refusal");
                if (r instanceof String && !((String) r).isEmpty()) recusa.append((String) r);
            }
        }
        JSONObject d = o.optJSONObject("delta");  // Anthropic: message_delta
        String sr = d != null ? d.optString("stop_reason", "") : o.optString("stop_reason", "");
        if ("refusal".equalsIgnoreCase(sr)) filtro[0] = "stop_reason refusal";
        JSONObject pf = o.optJSONObject("promptFeedback");  // Gemini
        if (pf != null && !pf.optString("blockReason", "").isEmpty()) filtro[0] = "blockReason " + pf.optString("blockReason");
        JSONArray cands = o.optJSONArray("candidates");
        if (cands != null && cands.length() > 0 && cands.optJSONObject(0) != null) {
            String f = cands.optJSONObject(0).optString("finishReason", "");
            if (f.matches("(?i)SAFETY|PROHIBITED_CONTENT|BLOCKLIST|SPII|RECITATION")) filtro[0] = "finishReason " + f;
        }
    }

    /** Conversa com o provedor, entregando o texto aos pedaços. Devolve null se deu certo, ou a mensagem de erro
     *  (começando por {@link #PARCIAL} se parte do texto já tinha sido entregue). */
    public String conversar(List<JSONObject> mensagens, int maxTokens, double temperatura, Conversa.Pedacos saida) {
        long t0 = System.currentTimeMillis();
        int voo = EM_VOO.incrementAndGet();
        String falha = null;
        try { return falha = conversarSemRegistro(mensagens, maxTokens, temperatura, saida); }
        finally { EM_VOO.decrementAndGet(); registrar(t0, voo, tamanho(mensagens), falha, System.currentTimeMillis() - t0); }
    }

    // ------------------------------------------------------------------ registro das chamadas (diagnóstico)
    /** Pedidos à API em andamento agora (de qualquer parte: conversa, agente de tela, lembranças, resumo). */
    static final java.util.concurrent.atomic.AtomicInteger EM_VOO = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.ArrayDeque<String> REGISTRO = new java.util.ArrayDeque<>();
    private static final java.util.ArrayDeque<Long> INICIOS = new java.util.ArrayDeque<>();
    static final int REGISTRO_MAX = 25;

    static int tamanho(List<JSONObject> mensagens) {
        int n = 0;
        for (JSONObject m : mensagens) n += String.valueOf(m.opt("content")).length();
        return n;
    }

    /** Quem pediu, pelo nome da thread. */
    static String quem(String thread) {
        if (thread == null) return "?";
        if (thread.startsWith("jarvis-conversa")) return "conversa";
        if (thread.startsWith("jarvis-agente")) return "agente de tela";
        if (thread.startsWith("jarvis-lembrancas")) return "lembranças";
        if (thread.startsWith("jarvis-historico")) return "resumo do histórico";
        return thread;
    }

    static String segundos(long ms) { return String.format(java.util.Locale.ROOT, "%.1f", ms / 1000.0).replace('.', ',') + " s"; }

    /** Uma linha por pedido: quem pediu, quantos estavam no ar junto, quantos no último minuto, o tamanho e o que voltou. */
    static void registrar(long t0, int emVoo, int letras, String falha, long ms) {
        String quem = quem(Thread.currentThread().getName());
        boolean cancelou = falha != null && Thread.currentThread().isInterrupted();
        String hora = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(new java.util.Date(t0));
        synchronized (REGISTRO) {
            INICIOS.addLast(t0);
            while (!INICIOS.isEmpty() && INICIOS.peekFirst() < t0 - 60_000L) INICIOS.pollFirst();
            String l = hora + "  " + quem + " · " + emVoo + " no ar · " + INICIOS.size() + " no último min · " + letras + " letras · "
                    + (falha == null ? "respondeu em " + segundos(ms)
                       : cancelou ? "cancelado depois de " + segundos(ms)
                       : "falhou em " + segundos(ms) + ": " + Texto.cortar(falha.replaceAll("\\s+", " "), 90));
            REGISTRO.addLast(l);
            while (REGISTRO.size() > REGISTRO_MAX) REGISTRO.pollFirst();
        }
    }

    /** O registro das últimas chamadas, a mais nova embaixo (vai no "Copiar diagnóstico"). */
    public static String registro() {
        synchronized (REGISTRO) {
            if (REGISTRO.isEmpty()) return "(nenhum pedido à API ainda)";
            return String.join("\n", REGISTRO);
        }
    }

    private String conversarSemRegistro(List<JSONObject> mensagens, int maxTokens, double temperatura, Conversa.Pedacos saida) {
        boolean[] entregou = {false};
        Conversa.Pedacos marca = p -> { entregou[0] = true; saida.pedaco(p); };
        String falha = tentar(mensagens, maxTokens, temperatura, true, marca);
        // provedor que não aceita max_tokens/temperature/stream: de novo, só com o essencial
        if (falha != null && !entregou[0] && falha.matches("HTTP (400|415|422|501)\\b.*")) {
            String outra = tentar(mensagens, maxTokens, temperatura, false, marca);
            if (outra == null) return null;
            falha = falha + " / sem extras: " + outra;
        }
        return falha;
    }

    private String tentar(List<JSONObject> mensagens, int maxTokens, double temperatura, boolean completo, Conversa.Pedacos saida) {
        boolean[] entregou = {false};
        Conversa.Pedacos marca = p -> { entregou[0] = true; saida.pedaco(p); };
        HttpURLConnection c = null;
        try {
            JSONObject corpo = new JSONObject();
            if (!modelo.isEmpty()) corpo.put("model", modelo);
            String endereco = enderecoChat(url);
            colocarMensagens(corpo, endereco, mensagens);
            if (completo) corpo.put("max_tokens", maxTokens).put("temperature", temperatura).put("stream", true);
            else corpo.put("stream", false);
            if (formato(endereco) == ANTHROPIC && !corpo.has("max_tokens")) corpo.put("max_tokens", maxTokens);  // obrigatório lá
            if (!corpoExtra.isEmpty()) {
                JSONObject extra = new JSONObject(corpoExtra);
                for (Iterator<String> k = extra.keys(); k.hasNext(); ) { String n = k.next(); corpo.put(n, extra.get(n)); }
            }
            c = abrir(endereco, "application/json", TIMEOUT_MS);
            try (OutputStream o = c.getOutputStream()) { o.write(corpo.toString().getBytes(StandardCharsets.UTF_8)); }
            int cod = c.getResponseCode();
            if (cod / 100 == 3) return "HTTP " + cod + ": a API redirecionou para outro endereço; confira o endereço nas configurações (a chave não é enviada para outro lugar)";
            if (cod / 100 != 2) {
                String erro = lerTudo(c.getErrorStream());
                String espera = cod == 429 ? esperaPedida(c.getHeaderField("Retry-After")) : "";
                return "HTTP " + cod + espera + (erro.isEmpty() ? "" : ": " + Texto.cortar(erro.replaceAll("\\s+", " "), 200));
            }
            String tipo = String.valueOf(c.getContentType()).toLowerCase(java.util.Locale.ROOT);
            ultimoFormato = !completo ? "pedido sem stream (o provedor recusou o stream)"
                    : tipo.contains("event-stream") ? "a API respondeu em streaming (SSE)"
                    : "pedi streaming, a API respondeu tudo junto (" + Texto.cortar(tipo, 40) + ")";
            StringBuilder bruto = new StringBuilder();
            StringBuilder recusa = new StringBuilder();  // texto de "refusal" (OpenAI): a recusa vem do provedor, não do app
            String[] filtro = {null};
            try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
                for (String linha; (linha = r.readLine()) != null; ) {
                    if (bruto.length() < CORPO_MAX) bruto.append(linha).append('\n');
                    String t = linha.trim();
                    if (t.startsWith("data:")) t = t.substring(5).trim();
                    if (t.isEmpty() || t.equals("[DONE]") || !t.startsWith("{")) continue;
                    try {
                        JSONObject o = new JSONObject(t);
                        String p = textoDe(o);
                        if (p != null && !p.isEmpty()) marca.pedaco(p);
                        anotarFiltro(o, recusa, filtro);
                    } catch (ErroDoProvedor e) { throw e;
                    } catch (JSONException e) { /* linha que não é JSON inteiro (JSON quebrado em várias linhas) */ }
                }
            }
            if (!entregou[0]) {
                String tudo = bruto.toString().trim();
                if (tudo.startsWith("{")) {
                    try {
                        JSONObject o = new JSONObject(tudo);
                        String p = textoDe(o); if (p != null && !p.isEmpty()) marca.pedaco(p);
                        if (recusa.length() == 0 && filtro[0] == null) anotarFiltro(o, recusa, filtro);  // a linha única já foi lida acima
                    }
                    catch (ErroDoProvedor e) { throw e; }
                    catch (JSONException e) { /* não é JSON */ }
                } else if (!tudo.isEmpty() && tipo.startsWith("text/plain")) {
                    marca.pedaco(tudo);
                }
            }
            if (filtro[0] != null || recusa.length() > 0) {
                String motivo = FILTRO + " (" + (filtro[0] != null ? filtro[0] : "refusal") + ")"
                        + (recusa.length() == 0 ? "" : ": \"" + Texto.cortar(recusa.toString().trim(), 300) + "\"");
                return entregou[0] ? parcial(motivo) : motivo;
            }
            return entregou[0] ? null : "a resposta veio sem texto" + (bruto.length() == 0 ? "" : ": " + Texto.cortar(bruto.toString().replaceAll("\\s+", " "), 200));
        } catch (ErroDoProvedor e) {
            return entregou[0] ? parcial(e.getMessage()) : e.getMessage();
        } catch (IOException | JSONException e) {
            String m = semChave(String.valueOf(e.getMessage() != null ? e.getMessage() : e), chave);
            return entregou[0] ? parcial(m) : m;
        } finally { if (c != null) { Conversa.fechou(c); c.disconnect(); } }
    }

    // ------------------------------------------------------------------ prompt de sistema (a personalidade)
    static final int OPENAI = 0, ANTHROPIC = 1, GERAR = 2;

    /** Formato do pedido pelo fim do endereço: …/messages (Anthropic), …/generate (Ollama generate) ou o resto (messages). */
    static int formato(String endereco) {
        String u = separar(endereco)[0];
        if (u.endsWith("/messages")) return ANTHROPIC;
        if (u.endsWith("/generate")) return GERAR;
        return OPENAI;
    }

    /** Põe a conversa no corpo do jeito que o provedor entende, sem perder o prompt de sistema:
     *  messages com role "system" (OpenAI, Ollama /api/chat e afins); "system" à parte (Anthropic);
     *  ou "system" + "prompt" em texto corrido (Ollama /api/generate). */
    static void colocarMensagens(JSONObject corpo, String endereco, List<JSONObject> mensagens) throws JSONException {
        int f = formato(endereco);
        if (f == OPENAI) { corpo.put("messages", new JSONArray(mensagens)); return; }
        StringBuilder sistema = new StringBuilder();
        JSONArray resto = new JSONArray();
        for (JSONObject m : mensagens) {
            if ("system".equals(m.optString("role"))) {
                if (sistema.length() > 0) sistema.append("\n\n");
                sistema.append(m.optString("content"));
            } else resto.put(m);
        }
        if (sistema.length() > 0) corpo.put("system", sistema.toString());
        if (f == ANTHROPIC) { corpo.put("messages", resto); return; }
        StringBuilder prompt = new StringBuilder();
        for (int i = 0; i < resto.length(); i++) {
            JSONObject m = resto.getJSONObject(i);
            boolean ultima = i == resto.length() - 1;
            String quem = "assistant".equals(m.optString("role")) ? "Assistente: " : ultima && i == 0 ? "" : Identidade.rotuloDono() + ": ";
            if (prompt.length() > 0) prompt.append('\n');
            prompt.append(quem).append(m.optString("content"));
        }
        corpo.put("prompt", prompt.toString());
    }

    static final class ErroDoProvedor extends JSONException {
        ErroDoProvedor(String m) { super(m); }
    }

    /** O texto de um pedaço ou de uma resposta inteira, nos formatos mais comuns. "" se não tiver texto. */
    static String textoDe(JSONObject o) throws ErroDoProvedor {
        Object erro = o.opt("error");
        if (erro != null && !JSONObject.NULL.equals(erro) && !o.has("choices")) {
            String m = erro instanceof JSONObject ? ((JSONObject) erro).optString("message", erro.toString()) : erro.toString();
            throw new ErroDoProvedor("erro do provedor: " + Texto.cortar(m, 200));
        }
        JSONArray cs = o.optJSONArray("choices");
        if (cs != null) {
            if (cs.length() == 0) return "";
            JSONObject c0 = cs.optJSONObject(0);
            if (c0 == null) return "";
            JSONObject d = c0.optJSONObject("delta");
            if (d != null && d.has("content")) return conteudo(d.opt("content"));
            JSONObject m = c0.optJSONObject("message");
            if (m != null && m.has("content")) return conteudo(m.opt("content"));
            return c0.has("text") ? conteudo(c0.opt("text")) : "";
        }
        JSONObject m = o.optJSONObject("message");               // Ollama /api/chat
        if (m != null && m.has("content")) return conteudo(m.opt("content"));
        JSONObject d = o.optJSONObject("delta");                 // Anthropic (content_block_delta)
        if (d != null && d.has("text")) return conteudo(d.opt("text"));
        for (String k : new String[]{"response", "output_text", "text", "content", "answer", "reply", "result", "output", "generated_text"}) {
            if (o.has(k)) return conteudo(o.opt(k));
        }
        return "";
    }

    /** Texto de "content": string, lista de partes ({"text": …}) ou null. */
    static String conteudo(Object c) {
        if (c == null || JSONObject.NULL.equals(c)) return "";
        if (c instanceof JSONArray) {
            StringBuilder sb = new StringBuilder();
            JSONArray a = (JSONArray) c;
            for (int i = 0; i < a.length(); i++) {
                Object p = a.opt(i);
                if (p instanceof JSONObject) sb.append(((JSONObject) p).optString("text", ""));
                else if (p instanceof String) sb.append(p);
            }
            return sb.toString();
        }
        if (c instanceof JSONObject) return ((JSONObject) c).optString("text", "");
        return c.toString();
    }

    static String lerTudo(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream i = in) {
            java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = i.read(buf)) > 0 && b.size() < 65536; ) b.write(buf, 0, n);
            return b.toString("UTF-8");
        }
    }
}
